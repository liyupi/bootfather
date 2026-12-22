package com.bootfather.ai.adapter.springai;

import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.openai.core.RequestOptions;
import com.openai.core.Timeout;
import com.openai.core.http.Headers;
import com.openai.core.http.HttpClient;
import com.openai.core.http.HttpMethod;
import com.openai.core.http.HttpRequest;
import com.openai.core.http.HttpRequestBody;
import com.openai.core.http.HttpResponse;
import com.openai.errors.OpenAIIoException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;

/**
 * 禁用 HTTP/HTTPS 3xx 自动重定向的 OpenAI SDK 传输实现（防 SSRF 重定向绕过 {@code OutboundUrlGuard}）。
 *
 * <p>为何不能使用 Spring AI 默认 {@code SpringAiOpenAiHttpClient}：其底层 OkHttp 默认开启
 * {@code followRedirects=true} 与 {@code followSslRedirects=true}，恶意或被劫持的上游外网域名可返回
 * {@code 302 Location: http://169.254.169.254/...} 触发跨协议 SSRF 绕过。</p>
 */
final class NoRedirectOpenAiHttpClient implements HttpClient {

    /** 共享基础客户端连接池与线程池，经由 {@code newBuilder()} 派生配置，杜绝 Caffeine 淘汰泄漏线程池。 */
    private static final OkHttpClient SHARED_BASE_CLIENT = new OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build();

    private final OkHttpClient okHttpClient;
    private final boolean streaming;

    NoRedirectOpenAiHttpClient(Duration timeout) {
        this(timeout, OutboundUrlGuard.strictDefault(), false);
    }

    NoRedirectOpenAiHttpClient(Duration timeout, OutboundUrlGuard outboundUrlGuard, boolean streaming) {
        this.streaming = streaming;
        Duration safeTimeout = timeout == null ? Duration.ofSeconds(30) : timeout;
        OutboundUrlGuard guard = outboundUrlGuard == null ? OutboundUrlGuard.strictDefault() : outboundUrlGuard;
        // 值语义 Dns 记录，确保共享连接池内针对同一上游主机复用 TCP/TLS Keep-Alive 连接
        Dns safeDns = new PinnedOpenAiDns(guard);
        OkHttpClient.Builder builder = SHARED_BASE_CLIENT.newBuilder()
                .dns(safeDns)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(safeTimeout)
                .readTimeout(safeTimeout)
                .writeTimeout(safeTimeout);
        // 仅对同步调用施加 callTimeout，避免健康的长推理流式响应在总时长超过单次 readTimeout 时被强行掐断
        if (!streaming) {
            builder.callTimeout(safeTimeout);
        }
        this.okHttpClient = builder.build();
    }

    @Override
    public HttpResponse execute(HttpRequest request, RequestOptions requestOptions) {
        try {
            Response response = clientFor(requestOptions).newCall(toOkHttpRequest(request)).execute();
            return toOpenAiResponse(response);
        } catch (IOException ex) {
            throw new OpenAIIoException("OpenAI HTTP execution failed: " + ex.getMessage(), ex);
        } finally {
            closeRequestBodyQuietly(request);
        }
    }

    @Override
    public CompletableFuture<HttpResponse> executeAsync(HttpRequest request, RequestOptions requestOptions) {
        CompletableFuture<HttpResponse> future = new CompletableFuture<>();
        Call call = clientFor(requestOptions).newCall(toOkHttpRequest(request));
        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call c, IOException ex) {
                future.completeExceptionally(new OpenAIIoException("OpenAI async HTTP execution failed: " + ex.getMessage(), ex));
            }

            @Override
            public void onResponse(Call c, Response response) {
                HttpResponse wrapped = toOpenAiResponse(response);
                if (!future.complete(wrapped)) {
                    // 调用方已提前取消 Future 时立即释放 OkHttp 响应流，防止连接泄漏
                    wrapped.close();
                }
            }
        });
        future.whenComplete((res, err) -> {
            if (future.isCancelled()) {
                call.cancel();
            }
            closeRequestBodyQuietly(request);
        });
        return future;
    }

    private OkHttpClient clientFor(RequestOptions requestOptions) {
        if (requestOptions == null || requestOptions.getTimeout() == null) {
            return okHttpClient;
        }
        Timeout timeout = requestOptions.getTimeout();
        OkHttpClient.Builder builder = okHttpClient.newBuilder()
                .connectTimeout(timeout.connect())
                .readTimeout(timeout.read())
                .writeTimeout(timeout.write());
        if (!streaming) {
            builder.callTimeout(timeout.request());
        }
        return builder.build();
    }

    private static void closeRequestBodyQuietly(HttpRequest request) {
        if (request == null || request.body() == null) {
            return;
        }
        try {
            request.body().close();
        } catch (Exception ignored) {
            // Best-effort cleanup of request body stream
        }
    }

    @Override
    public void close() {
        // 复用 SHARED_BASE_CLIENT 连接池与线程池，不关闭共享执行器以免影响活跃并发模型请求
    }

    private static Request toOkHttpRequest(HttpRequest request) {
        Request.Builder builder = new Request.Builder().url(request.url());
        Headers headers = request.headers();
        if (headers != null) {
            for (String name : headers.names()) {
                for (String value : headers.values(name)) {
                    builder.addHeader(name, value);
                }
            }
        }
        HttpMethod method = request.method();
        RequestBody body = toOkHttpRequestBody(request.body(), method);
        builder.method(method.name(), body);
        return builder.build();
    }

    private static RequestBody toOkHttpRequestBody(HttpRequestBody body, HttpMethod method) {
        if (body == null) {
            if (method == HttpMethod.POST || method == HttpMethod.PUT || method == HttpMethod.PATCH) {
                return RequestBody.create(new byte[0]);
            }
            return null;
        }
        MediaType mediaType = body.contentType() == null ? null : MediaType.parse(body.contentType());
        return new RequestBody() {
            @Override
            public MediaType contentType() {
                return mediaType;
            }

            @Override
            public long contentLength() {
                return body.contentLength();
            }

            @Override
            public boolean isOneShot() {
                return !body.repeatable();
            }

            @Override
            public void writeTo(BufferedSink sink) throws IOException {
                body.writeTo(sink.outputStream());
            }
        };
    }

    private static HttpResponse toOpenAiResponse(Response response) {
        Headers.Builder headersBuilder = Headers.builder();
        for (Map.Entry<String, List<String>> entry : response.headers().toMultimap().entrySet()) {
            headersBuilder.put(entry.getKey(), entry.getValue());
        }
        Headers openAiHeaders = headersBuilder.build();
        ResponseBody responseBody = response.body();
        return new HttpResponse() {
            @Override
            public int statusCode() {
                return response.code();
            }

            @Override
            public Headers headers() {
                return openAiHeaders;
            }

            @Override
            public InputStream body() {
                return responseBody == null ? new ByteArrayInputStream(new byte[0]) : responseBody.byteStream();
            }

            @Override
            public void close() {
                response.close();
            }
        };
    }

    /** 值语义 DNS 钉扎记录，避免每次构造客户端产生匿名 Lambda 破坏 OkHttp {@code Address.equals} 连接复用。 */
    private record PinnedOpenAiDns(OutboundUrlGuard guard) implements Dns {
        @Override
        public List<InetAddress> lookup(String hostname) throws UnknownHostException {
            return guard.resolveSafeAddresses(hostname, "AI 模型提供方");
        }
    }
}
