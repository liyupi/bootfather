package com.bootfather.core.framework.security;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.AbstractClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;

/**
 * 统一防 SSRF（DNS 固定解析 + 禁用 3xx 重定向 + 响应体字节上限）的出站 {@link ClientHttpRequestFactory}。
 *
 * <p>为何不能使用 {@code SimpleClientHttpRequestFactory}（底层 {@code HttpURLConnection}）：
 * 仅在连接前调用一次 {@link OutboundUrlGuard#validateAndParse} 存在经典 DNS Rebinding（TOCTOU）时间差；
 * 本工厂通过 OkHttp {@link Dns} 回调将连接阶段的真实解析强绑定到 {@link OutboundUrlGuard#resolveSafeAddresses}，
 * 并共享底层连接池/调度器与响应体大小上限，一次性根治 DNS Rebinding SSRF、跨协议 3xx 重定向绕过与上游大包 OOM。</p>
 */
public final class SafeOutboundHttpFactory {

    /** 默认出站响应体安全读取上限（10 MiB），防止恶意上游返回超大流引发 JVM 堆溢出。 */
    public static final long DEFAULT_MAX_RESPONSE_BYTES = 10L * 1024L * 1024L;

    /** 共享基础 OkHttpClient（复用连接池与线程池，避免每次构建泄漏线程）。 */
    private static final OkHttpClient SHARED_BASE_CLIENT = new OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build();

    private SafeOutboundHttpFactory() {
    }

    /**
     * 创建受 {@link OutboundUrlGuard} 保护的 {@link ClientHttpRequestFactory}（默认 10 MiB 响应上限）。
     *
     * @param guard   出站 URL 守卫（为 {@code null} 时使用严格默认实例）
     * @param purpose 业务场景说明（用于拦截日志与错误提示）
     * @param timeout 连接/读写超时
     * @return 防 SSRF 与防 OOM 的请求工厂
     */
    public static ClientHttpRequestFactory createRequestFactory(
            OutboundUrlGuard guard,
            String purpose,
            Duration timeout) {
        return createRequestFactory(guard, purpose, timeout, DEFAULT_MAX_RESPONSE_BYTES);
    }

    /**
     * 创建受 {@link OutboundUrlGuard} 保护的 {@link ClientHttpRequestFactory}（支持自定义响应字节上限）。
     *
     * @param guard            出站 URL 守卫
     * @param purpose          业务场景说明
     * @param timeout          连接/读写超时
     * @param maxResponseBytes 单次响应体允许读取的最大字节数
     * @return 防 SSRF 与防 OOM 的请求工厂
     */
    public static ClientHttpRequestFactory createRequestFactory(
            OutboundUrlGuard guard,
            String purpose,
            Duration timeout,
            long maxResponseBytes) {
        OutboundUrlGuard safeGuard = guard == null ? OutboundUrlGuard.strictDefault() : guard;
        String safePurpose = (purpose == null || purpose.isBlank()) ? "外部服务" : purpose;
        Duration safeTimeout = (timeout == null || timeout.isNegative() || timeout.isZero())
                ? Duration.ofSeconds(30) : timeout;
        long safeMaxBytes = maxResponseBytes > 0L ? maxResponseBytes : DEFAULT_MAX_RESPONSE_BYTES;
        Dns pinnedDns = new PinnedOutboundDns(safeGuard, safePurpose);
        OkHttpClient client = SHARED_BASE_CLIENT.newBuilder()
                .dns(pinnedDns)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(safeTimeout)
                .readTimeout(safeTimeout)
                .writeTimeout(safeTimeout)
                .callTimeout(safeTimeout)
                .build();
        return (uri, httpMethod) -> new OkHttpClientHttpRequest(
                client, safeGuard, safePurpose, uri, httpMethod, safeMaxBytes);
    }

    /**
     * 创建面向 SSE / 长连接流式出站调用的防 SSRF {@link OkHttpClient}。
     *
     * <p>与同步工厂保持同等安全基线（共享连接池、DNS 固定解析到 {@link OutboundUrlGuard#resolveSafeAddresses}、
     * 禁用 3xx 跨协议重定向与隐式重试），同时不施加全局 {@code callTimeout}，避免健康长流推理在中途被强行掐断；
     * 整体流时长上限由调用方看门狗通过 {@code Call.cancel()} 控制。</p>
     *
     * @param guard          出站 URL 守卫（为 {@code null} 时使用严格默认实例）
     * @param purpose        业务场景说明（用于拦截日志与错误提示）
     * @param connectTimeout 建连超时
     * @param readTimeout    单次读包空闲超时
     * @return 防 DNS Rebinding 与 3xx 重定向的流式 {@link OkHttpClient}
     */
    public static OkHttpClient createStreamingOkHttpClient(
            OutboundUrlGuard guard,
            String purpose,
            Duration connectTimeout,
            Duration readTimeout) {
        OutboundUrlGuard safeGuard = guard == null ? OutboundUrlGuard.strictDefault() : guard;
        String safePurpose = (purpose == null || purpose.isBlank()) ? "外部服务" : purpose;
        Duration safeConnect = (connectTimeout == null || connectTimeout.isNegative() || connectTimeout.isZero())
                ? Duration.ofSeconds(15) : connectTimeout;
        Duration safeRead = (readTimeout == null || readTimeout.isNegative() || readTimeout.isZero())
                ? Duration.ofSeconds(60) : readTimeout;
        Dns pinnedDns = new PinnedOutboundDns(safeGuard, safePurpose);
        return SHARED_BASE_CLIENT.newBuilder()
                .dns(pinnedDns)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(safeConnect)
                .readTimeout(safeRead)
                .writeTimeout(safeConnect)
                .build();
    }

    /**
     * 有界读取 UTF-8 响应文本（用于错误体摘录等场景，防止上游返回超大错误流引发堆内存溢出）。
     *
     * @param inputStream 响应输入流
     * @param maxBytes    最大读取字节数
     * @return 截断后的 UTF-8 文本（超出上限自动附加截断标记）
     * @throws IOException 读取流异常
     */
    public static String readBoundedUtf8(InputStream inputStream, long maxBytes) throws IOException {
        if (inputStream == null) {
            return "";
        }
        long limit = maxBytes > 0L ? maxBytes : DEFAULT_MAX_RESPONSE_BYTES;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream((int) Math.min(limit, 8192L));
        byte[] chunk = new byte[4096];
        long total = 0L;
        boolean truncated = false;
        int n;
        while ((n = inputStream.read(chunk)) != -1) {
            long remaining = limit - total;
            if (remaining <= 0L) {
                truncated = true;
                break;
            }
            int toWrite = (int) Math.min(n, remaining);
            buffer.write(chunk, 0, toWrite);
            total += toWrite;
            if (toWrite < n) {
                truncated = true;
                break;
            }
        }
        String text = buffer.toString(StandardCharsets.UTF_8);
        return truncated ? text + "...[truncated]" : text;
    }

    /**
     * 值语义 DNS 适配器（替代 lambda），确保相同安全策略与场景的 {@link OkHttpClient} 在 OkHttp 连接池
     * {@code Address.equalsNonHost} 中命中等价键，真正复用底层 TCP/TLS Keep-Alive 连接。
     */
    private record PinnedOutboundDns(OutboundUrlGuard guard, String purpose) implements Dns {

        @Override
        public List<InetAddress> lookup(String hostname) throws UnknownHostException {
            return guard.resolveSafeAddresses(hostname, purpose);
        }
    }

    private static final class OkHttpClientHttpRequest extends AbstractClientHttpRequest {

        private final OkHttpClient client;
        private final OutboundUrlGuard guard;
        private final String purpose;
        private final URI uri;
        private final HttpMethod method;
        private final long maxResponseBytes;
        private final ByteArrayOutputStream bodyBuffer = new ByteArrayOutputStream(256);

        private OkHttpClientHttpRequest(OkHttpClient client,
                                        OutboundUrlGuard guard,
                                        String purpose,
                                        URI uri,
                                        HttpMethod method,
                                        long maxResponseBytes) {
            this.client = client;
            this.guard = guard;
            this.purpose = purpose;
            this.uri = uri;
            this.method = method;
            this.maxResponseBytes = maxResponseBytes;
        }

        @Override
        public HttpMethod getMethod() {
            return method;
        }

        @Override
        public URI getURI() {
            return uri;
        }

        @Override
        protected OutputStream getBodyInternal(HttpHeaders headers) {
            return bodyBuffer;
        }

        @Override
        protected ClientHttpResponse executeInternal(HttpHeaders headers) throws IOException {
            guard.validateAndParse(uri.toString(), purpose);
            Request.Builder builder = new Request.Builder().url(uri.toString());
            headers.forEach((name, values) -> {
                if (values != null) {
                    for (String val : values) {
                        builder.addHeader(name, val);
                    }
                }
            });
            byte[] bytes = bodyBuffer.toByteArray();
            RequestBody requestBody = null;
            if (bytes.length > 0 || requiresBody(method)) {
                String contentType = headers.getFirst(HttpHeaders.CONTENT_TYPE);
                MediaType mediaType = contentType == null ? null : MediaType.parse(contentType);
                requestBody = RequestBody.create(bytes, mediaType);
            }
            builder.method(method.name(), requestBody);
            Response response = client.newCall(builder.build()).execute();
            return new OkHttpClientHttpResponse(response, maxResponseBytes);
        }

        private static boolean requiresBody(HttpMethod method) {
            return HttpMethod.POST.equals(method)
                    || HttpMethod.PUT.equals(method)
                    || HttpMethod.PATCH.equals(method);
        }
    }

    private static final class OkHttpClientHttpResponse implements ClientHttpResponse {

        private final Response response;
        private final HttpHeaders headers;
        private final long maxResponseBytes;
        private InputStream cachedBody;

        private OkHttpClientHttpResponse(Response response, long maxResponseBytes) {
            this.response = response;
            this.maxResponseBytes = maxResponseBytes;
            this.headers = new HttpHeaders();
            for (Map.Entry<String, List<String>> entry : response.headers().toMultimap().entrySet()) {
                this.headers.addAll(entry.getKey(), entry.getValue());
            }
        }

        @Override
        public HttpStatusCode getStatusCode() {
            return HttpStatusCode.valueOf(response.code());
        }

        @Override
        public String getStatusText() {
            return response.message();
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }

        @Override
        public InputStream getBody() {
            if (cachedBody == null) {
                ResponseBody body = response.body();
                cachedBody = body == null
                        ? new ByteArrayInputStream(new byte[0])
                        : new BoundedInputStream(body.byteStream(), maxResponseBytes);
            }
            return cachedBody;
        }

        @Override
        public void close() {
            response.close();
        }
    }

    private static final class BoundedInputStream extends FilterInputStream {

        private final long maxBytes;
        private long readBytes;

        private BoundedInputStream(InputStream in, long maxBytes) {
            super(in);
            this.maxBytes = maxBytes;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) {
                readBytes++;
                if (readBytes > maxBytes) {
                    throw new IOException("出站响应体超过安全读取上限 (" + maxBytes + " bytes)");
                }
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                readBytes += n;
                if (readBytes > maxBytes) {
                    throw new IOException("出站响应体超过安全读取上限 (" + maxBytes + " bytes)");
                }
            }
            return n;
        }
    }
}
