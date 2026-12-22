package com.bootfather.ai.adapter.springai;

import com.alibaba.cloud.ai.dashscope.api.DashScopeApi;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.bootfather.core.ai.seam.LlmChatProvider;
import com.bootfather.core.ai.seam.LlmCompletionRequest;
import com.bootfather.core.ai.seam.LlmCompletionResponse;
import com.bootfather.core.ai.seam.LlmMessage;
import com.bootfather.core.ai.seam.LlmProviderConfig;
import com.bootfather.core.ai.seam.LlmStreamChunk;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.framework.security.SafeOutboundHttpFactory;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.openai.client.OpenAIClient;
import com.openai.client.OpenAIClientImpl;
import com.openai.core.ClientOptions;
import io.netty.channel.ChannelOption;
import io.netty.resolver.AbstractAddressResolver;
import io.netty.resolver.AddressResolver;
import io.netty.resolver.AddressResolverGroup;
import io.netty.util.concurrent.EventExecutor;
import io.netty.util.concurrent.Promise;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.deepseek.DeepSeekAssistantMessage;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.netty.http.client.HttpClient;

/**
 * Spring AI 2.1.0 与 Spring AI Alibaba 2.1.0.1 多模型防腐适配器实现。
 *
 * <p>为何将全部模型 SDK 调用收敛于本类：
 * <ul>
 *   <li>满足 ArchUnit 架构铁律，全仓仅本包允许导入 {@code org.springframework.ai.*} 与 {@code com.alibaba.cloud.ai.*}；</li>
 *   <li>按单次请求的动态 {@link LlmProviderConfig}（含多租户动态 {@code baseUrl} 与解密后的 {@code apiKey}）按需构建模型客户端，
 *       避免全局静态 Starter 在无 API Key 时启动崩溃；</li>
 *   <li>统一关闭底层 SDK 自动重试（{@code maxRetries=0}），将故障降级控制权确定性交回网关层 {@code AiGatewayService}。</li>
 * </ul>
 * </p>
 */
public class SpringAiMultiModelProvider implements LlmChatProvider {

    private static final Set<String> OPENAI_COMPATIBLE_TYPES = Set.of(
            "OPENAI_COMPATIBLE", "VOLCENGINE", "ZHIPU", "KIMI");

    private static final Set<String> SUPPORTED_TYPES = Set.of(
            "OPENAI_COMPATIBLE", "VOLCENGINE", "ZHIPU", "KIMI",
            "DEEPSEEK", "DASHSCOPE", "OLLAMA");

    /** 网关层统一负责主备降级，底层适配器关闭隐式重试以保证快速失败切换。 */
    private static final RetryTemplate NO_RETRY_TEMPLATE = new RetryTemplate(RetryPolicy.withMaxRetries(0));

    private final OutboundUrlGuard outboundUrlGuard;

    /**
     * 使用严格默认防 SSRF 守卫构造多模型适配器。
     */
    public SpringAiMultiModelProvider() {
        this(OutboundUrlGuard.strictDefault());
    }

    /**
     * 使用显式注入的 {@link OutboundUrlGuard} 构造多模型适配器（生产读取白名单配置，测试可放行 WireMock 回环）。
     *
     * @param outboundUrlGuard 统一出站防 SSRF 守卫
     */
    public SpringAiMultiModelProvider(OutboundUrlGuard outboundUrlGuard) {
        this.outboundUrlGuard = outboundUrlGuard == null ? OutboundUrlGuard.strictDefault() : outboundUrlGuard;
    }

    /**
     * 按提供方配置哈希缓存 {@link ChatModel}（复用底层 HTTP 连接池与客户端，避免每次请求重复新建 RestClient）。
     * 键包含 {@code providerType + providerCode + baseUrl + modelName + timeout + streaming + apiKeyHash}，
     * 单次请求的 {@code temperature} / {@code maxTokens} 通过 {@link Prompt} 级 {@link ChatOptions} 动态传入。
     */
    private final Cache<String, ChatModel> chatModelCache = Caffeine.newBuilder()
            .maximumSize(128)
            .expireAfterAccess(Duration.ofMinutes(30))
            .build();

    long cachedModelCount() {
        chatModelCache.cleanUp();
        return chatModelCache.estimatedSize();
    }

    @Override
    public boolean supports(String providerType) {
        if (providerType == null || providerType.isBlank()) {
            return false;
        }
        return SUPPORTED_TYPES.contains(providerType.trim().toUpperCase(Locale.ROOT));
    }

    @Override
    public LlmCompletionResponse complete(LlmCompletionRequest request) {
        long startNanos = System.nanoTime();
        validateProviderEndpoint(request.provider());
        ChatModel chatModel = getOrBuildChatModel(request, false);
        Prompt prompt = new Prompt(toSpringMessages(request.messages()), buildRuntimeChatOptions(request, false));
        ChatResponse response = chatModel.call(prompt);

        String rawContent = extractText(response);
        String nativeReasoning = extractReasoning(response);
        SplitReasoningResult split = splitThinkTags(rawContent, nativeReasoning);
        String content = split.content();
        String reasoningContent = split.reasoningContent();
        String finishReason = extractFinishReason(response);
        String resolvedModel = extractModelName(response, request.provider().modelName());

        int promptTokens = 0;
        int completionTokens = 0;
        int totalTokens = 0;
        if (response != null && response.getMetadata() != null && response.getMetadata().getUsage() != null) {
            Usage usage = response.getMetadata().getUsage();
            promptTokens = safeInt(usage.getPromptTokens());
            completionTokens = safeInt(usage.getCompletionTokens());
            totalTokens = safeInt(usage.getTotalTokens());
        }
        if (totalTokens < promptTokens + completionTokens) {
            totalTokens = promptTokens + completionTokens;
        }
        if (totalTokens <= 0 && (!content.isEmpty() || (reasoningContent != null && !reasoningContent.isEmpty()))) {
            promptTokens = estimatePromptTokens(request.messages());
            completionTokens = estimateTextTokens(content + (reasoningContent == null ? "" : reasoningContent));
            totalTokens = promptTokens + completionTokens;
        }

        long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new LlmCompletionResponse(
                content,
                promptTokens,
                completionTokens,
                totalTokens,
                request.provider().providerCode(),
                resolvedModel,
                finishReason,
                latencyMs,
                reasoningContent
        );
    }

    @Override
    public LlmCompletionResponse stream(LlmCompletionRequest request, Consumer<LlmStreamChunk> onChunk) {
        long startNanos = System.nanoTime();
        validateProviderEndpoint(request.provider());
        ChatModel chatModel = getOrBuildChatModel(request, true);
        Prompt prompt = new Prompt(toSpringMessages(request.messages()), buildRuntimeChatOptions(request, true));

        StringBuilder fullContent = new StringBuilder();
        StringBuilder fullReasoning = new StringBuilder();
        ThinkTagStreamSplitter thinkSplitter = new ThinkTagStreamSplitter();
        String resolvedModel = request.provider().modelName();
        String finishReason = "stop";
        int promptTokens = 0;
        int completionTokens = 0;
        int totalTokens = 0;

        int timeoutSec = Math.min(180, resolveTimeoutSeconds(request.provider().timeoutSeconds()));
        Flux<ChatResponse> streamFlux = chatModel.stream(prompt)
                .timeout(Duration.ofSeconds(timeoutSec));
        // 使用 try-with-resources 包装 toStream()：客户端断开或 onChunk 抛异常时自动 dispose 向上游发 cancel，防 Token 与连接泄漏
        try (java.util.stream.Stream<ChatResponse> responseStream = streamFlux.toStream()) {
            java.util.Iterator<ChatResponse> it = responseStream.iterator();
            while (it.hasNext()) {
                ChatResponse chunk = it.next();
                if (chunk == null) {
                    continue;
                }
                String nativeReasoningDelta = extractReasoning(chunk);
                if (!nativeReasoningDelta.isEmpty()) {
                    fullReasoning.append(nativeReasoningDelta);
                    if (onChunk != null) {
                        onChunk.accept(new LlmStreamChunk("", false, null, null, nativeReasoningDelta));
                    }
                }
                String rawDelta = extractText(chunk);
                if (!rawDelta.isEmpty()) {
                    thinkSplitter.accept(rawDelta,
                            rDelta -> {
                                fullReasoning.append(rDelta);
                                if (onChunk != null) {
                                    onChunk.accept(new LlmStreamChunk("", false, null, null, rDelta));
                                }
                            },
                            cDelta -> {
                                fullContent.append(cDelta);
                                if (onChunk != null) {
                                    onChunk.accept(new LlmStreamChunk(cDelta, false, null, null, null));
                                }
                            });
                }
                String chunkFinish = extractFinishReasonOrNull(chunk);
                if (chunkFinish != null && !chunkFinish.isBlank()) {
                    finishReason = chunkFinish.trim().toLowerCase(Locale.ROOT);
                }
                ChatResponseMetadata metadata = chunk.getMetadata();
                if (metadata != null) {
                    if (metadata.getModel() != null && !metadata.getModel().isBlank()) {
                        resolvedModel = metadata.getModel();
                    }
                    Usage usage = metadata.getUsage();
                    if (usage != null) {
                        int p = safeInt(usage.getPromptTokens());
                        int c = safeInt(usage.getCompletionTokens());
                        int t = safeInt(usage.getTotalTokens());
                        if (p > 0) {
                            promptTokens = p;
                        }
                        if (c > 0) {
                            completionTokens = c;
                        }
                        if (t > 0) {
                            totalTokens = t;
                        }
                    }
                }
            }
        }

        thinkSplitter.flush(
                rDelta -> {
                    fullReasoning.append(rDelta);
                    if (onChunk != null) {
                        onChunk.accept(new LlmStreamChunk("", false, null, null, rDelta));
                    }
                },
                cDelta -> {
                    fullContent.append(cDelta);
                    if (onChunk != null) {
                        onChunk.accept(new LlmStreamChunk(cDelta, false, null, null, null));
                    }
                });

        if (totalTokens < promptTokens + completionTokens) {
            totalTokens = promptTokens + completionTokens;
        }
        if (totalTokens <= 0 && (!fullContent.isEmpty() || !fullReasoning.isEmpty())) {
            promptTokens = estimatePromptTokens(request.messages());
            completionTokens = estimateTextTokens(fullContent.toString() + fullReasoning);
            totalTokens = promptTokens + completionTokens;
        }

        if (onChunk != null) {
            onChunk.accept(new LlmStreamChunk("", true, promptTokens, completionTokens, null));
        }

        long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        String resolvedReasoning = fullReasoning.isEmpty() ? null : fullReasoning.toString();
        return new LlmCompletionResponse(
                fullContent.toString(),
                promptTokens,
                completionTokens,
                totalTokens,
                request.provider().providerCode(),
                resolvedModel,
                finishReason,
                latencyMs,
                resolvedReasoning
        );
    }

    private void validateProviderEndpoint(LlmProviderConfig cfg) {
        if (cfg == null) {
            return;
        }
        String type = cfg.providerType() == null ? "" : cfg.providerType().trim().toUpperCase(Locale.ROOT);
        String defaultUrl = switch (type) {
            case "DEEPSEEK" -> "https://api.deepseek.com";
            case "DASHSCOPE" -> "https://dashscope.aliyuncs.com";
            case "OLLAMA" -> "http://127.0.0.1:11434";
            default -> "https://api.openai.com/v1";
        };
        String resolvedUrl = normalizeBaseUrl(cfg.baseUrl(), defaultUrl);
        outboundUrlGuard.validateAndParse(resolvedUrl, "AI 模型提供方[" + cfg.providerCode() + "]");
    }

    private ChatModel getOrBuildChatModel(LlmCompletionRequest request, boolean streaming) {
        String cacheKey = buildModelCacheKey(request.provider(), streaming);
        return chatModelCache.get(cacheKey, k -> buildChatModel(request, streaming));
    }

    private String buildModelCacheKey(LlmProviderConfig cfg, boolean streaming) {
        String type = cfg.providerType() == null ? "" : cfg.providerType().trim().toUpperCase(Locale.ROOT);
        String code = cfg.providerCode() == null ? "" : cfg.providerCode().trim();
        String baseUrl = cfg.baseUrl() == null ? "" : cfg.baseUrl().trim();
        String model = cfg.modelName() == null ? "" : cfg.modelName().trim();
        int timeoutSec = resolveTimeoutSeconds(cfg.timeoutSeconds());
        String apiKeyHash = sha256Short(cfg.apiKeyPlain() == null ? "" : cfg.apiKeyPlain());
        return type + '|' + code + '|' + baseUrl + '|' + model + '|' + timeoutSec + '|' + streaming + '|' + apiKeyHash;
    }

    private ChatOptions buildRuntimeChatOptions(LlmCompletionRequest request, boolean streaming) {
        LlmProviderConfig cfg = request.provider();
        String type = cfg.providerType().trim().toUpperCase(Locale.ROOT);
        if (OPENAI_COMPATIBLE_TYPES.contains(type)) {
            OpenAiChatOptions.Builder builder = OpenAiChatOptions.builder();
            builder.model(cfg.modelName());
            builder.streamUsage(true);
            applyCompatibleTemperature(builder, cfg.modelName(), request.temperature());
            if (request.maxTokens() != null && request.maxTokens() > 0) {
                builder.maxTokens(request.maxTokens());
            }
            return builder.build();
        }
        return switch (type) {
            case "DEEPSEEK" -> {
                DeepSeekChatOptions.Builder builder = DeepSeekChatOptions.builder();
                builder.model(cfg.modelName());
                if (request.temperature() != null) {
                    builder.temperature(request.temperature());
                }
                if (request.maxTokens() != null && request.maxTokens() > 0) {
                    builder.maxTokens(request.maxTokens());
                }
                yield builder.build();
            }
            case "DASHSCOPE" -> {
                DashScopeChatOptions.Builder builder = DashScopeChatOptions.builder();
                builder.model(cfg.modelName());
                if (streaming) {
                    builder.incrementalOutput(true);
                }
                if (request.temperature() != null) {
                    builder.temperature(request.temperature());
                }
                if (request.maxTokens() != null && request.maxTokens() > 0) {
                    builder.maxTokens(request.maxTokens());
                }
                yield builder.build();
            }
            case "OLLAMA" -> {
                OllamaChatOptions.Builder builder = OllamaChatOptions.builder();
                builder.model(cfg.modelName());
                if (request.temperature() != null) {
                    builder.temperature(request.temperature());
                }
                if (request.maxTokens() != null && request.maxTokens() > 0) {
                    builder.numPredict(request.maxTokens());
                }
                yield builder.build();
            }
            default -> throw new IllegalArgumentException("Unsupported Spring AI providerType: " + type);
        };
    }

    private ChatModel buildChatModel(LlmCompletionRequest request, boolean streaming) {
        LlmProviderConfig cfg = request.provider();
        String type = cfg.providerType().trim().toUpperCase(Locale.ROOT);
        if (OPENAI_COMPATIBLE_TYPES.contains(type)) {
            return buildOpenAiModel(cfg, streaming);
        }
        return switch (type) {
            case "DEEPSEEK" -> buildDeepSeekModel(cfg);
            case "DASHSCOPE" -> buildDashScopeModel(cfg, streaming);
            case "OLLAMA" -> buildOllamaModel(cfg);
            default -> throw new IllegalArgumentException("Unsupported Spring AI providerType: " + type);
        };
    }

    private ChatModel buildOpenAiModel(LlmProviderConfig cfg, boolean streaming) {
        String baseUrl = normalizeBaseUrl(cfg.baseUrl(), "https://api.openai.com/v1");
        int timeoutSec = resolveTimeoutSeconds(cfg.timeoutSeconds());
        Duration timeout = Duration.ofSeconds(timeoutSec);
        String apiKey = cfg.apiKeyPlain() == null ? "" : cfg.apiKeyPlain();

        OpenAiChatOptions.Builder optionsBuilder = OpenAiChatOptions.builder();
        optionsBuilder.baseUrl(baseUrl);
        optionsBuilder.apiKey(apiKey);
        optionsBuilder.model(cfg.modelName());
        optionsBuilder.timeout(timeout);
        optionsBuilder.maxRetries(0);
        optionsBuilder.streamUsage(true);

        // 使用禁用 3xx 重定向、注入原子防 DNS 重绑定 Dns 且关闭 SDK 遥测的专属 HttpClient
        ClientOptions clientOptions = ClientOptions.builder()
                .httpClient(new NoRedirectOpenAiHttpClient(timeout, outboundUrlGuard, streaming))
                .baseUrl(baseUrl)
                .apiKey(apiKey.isBlank() ? "no-key" : apiKey)
                .timeout(timeout)
                .maxRetries(0)
                .disableTelemetry(true)
                .build();
        OpenAIClient syncClient = new OpenAIClientImpl(clientOptions);

        return OpenAiChatModel.builder()
                .openAiClient(syncClient)
                .openAiClientAsync(syncClient.async())
                .options(optionsBuilder.build())
                .build();
    }

    /**
     * 针对仅允许固定温度或不支持自定义 {@code temperature} 的推理模型做协议自适配。
     *
     * <p>例如 Moonshot Kimi {@code kimi-k2.5/k2.6/k2.7/k3*} 强制要求 {@code temperature=1}，
     * OpenAI {@code o1/o3/o4*} 推理系列拒绝非默认温度；若直接透传常规 0.2/0.7 会触发上游 400。</p>
     */
    static void applyCompatibleTemperature(OpenAiChatOptions.Builder optionsBuilder,
                                           String modelName,
                                           Double requestedTemperature) {
        if (requestedTemperature == null) {
            return;
        }
        String lower = modelName == null ? "" : modelName.trim().toLowerCase(Locale.ROOT);
        if (lower.startsWith("kimi-k2.5") || lower.startsWith("kimi-k2.6")
                || lower.startsWith("kimi-k2.7") || lower.startsWith("kimi-k3")) {
            optionsBuilder.temperature(1.0);
            return;
        }
        if (lower.startsWith("o1") || lower.startsWith("o3") || lower.startsWith("o4")) {
            return;
        }
        optionsBuilder.temperature(requestedTemperature);
    }

    private ChatModel buildDeepSeekModel(LlmProviderConfig cfg) {
        String baseUrl = normalizeBaseUrl(cfg.baseUrl(), "https://api.deepseek.com");
        int timeoutSec = resolveTimeoutSeconds(cfg.timeoutSeconds());
        String apiKey = cfg.apiKeyPlain() == null ? "" : cfg.apiKeyPlain();

        DeepSeekApi deepSeekApi = DeepSeekApi.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .restClientBuilder(buildTimeoutRestClientBuilder(timeoutSec))
                .webClientBuilder(buildTimeoutWebClientBuilder(timeoutSec))
                .build();

        DeepSeekChatOptions.Builder optionsBuilder = DeepSeekChatOptions.builder();
        optionsBuilder.model(cfg.modelName());

        return DeepSeekChatModel.builder()
                .deepSeekApi(deepSeekApi)
                .options(optionsBuilder.build())
                .retryTemplate(NO_RETRY_TEMPLATE)
                .build();
    }

    private ChatModel buildDashScopeModel(LlmProviderConfig cfg, boolean streaming) {
        String baseUrl = normalizeBaseUrl(cfg.baseUrl(), "https://dashscope.aliyuncs.com");
        // 原生 DashScopeApi 会自动拼接 /api/v1/services/aigc/...，剥离误填的 OpenAI /compatible-mode 后缀防 404
        if (baseUrl.endsWith("/compatible-mode/v1")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - "/compatible-mode/v1".length());
        } else if (baseUrl.endsWith("/compatible-mode")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - "/compatible-mode".length());
        }
        int timeoutSec = resolveTimeoutSeconds(cfg.timeoutSeconds());
        String apiKey = cfg.apiKeyPlain() == null ? "" : cfg.apiKeyPlain();

        DashScopeApi dashScopeApi = DashScopeApi.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .restClientBuilder(buildTimeoutRestClientBuilder(timeoutSec))
                .webClientBuilder(buildTimeoutWebClientBuilder(timeoutSec))
                .streamRequestTimeout(Duration.ofSeconds(timeoutSec))
                .build();

        DashScopeChatOptions.Builder optionsBuilder = DashScopeChatOptions.builder();
        optionsBuilder.model(cfg.modelName());
        if (streaming) {
            optionsBuilder.incrementalOutput(true);
        }

        return DashScopeChatModel.builder()
                .dashScopeApi(dashScopeApi)
                .defaultOptions(optionsBuilder.build())
                .retryTemplate(NO_RETRY_TEMPLATE)
                .build();
    }

    private ChatModel buildOllamaModel(LlmProviderConfig cfg) {
        String baseUrl = normalizeBaseUrl(cfg.baseUrl(), "http://127.0.0.1:11434");
        int timeoutSec = resolveTimeoutSeconds(cfg.timeoutSeconds());

        OllamaApi ollamaApi = OllamaApi.builder()
                .baseUrl(baseUrl)
                .restClientBuilder(buildTimeoutRestClientBuilder(timeoutSec))
                .webClientBuilder(buildTimeoutWebClientBuilder(timeoutSec))
                .build();

        OllamaChatOptions.Builder optionsBuilder = OllamaChatOptions.builder();
        optionsBuilder.model(cfg.modelName());

        return OllamaChatModel.builder()
                .ollamaApi(ollamaApi)
                .options(optionsBuilder.build())
                .retryTemplate(NO_RETRY_TEMPLATE)
                .build();
    }

    private static String sha256Short(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 12);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private RestClient.Builder buildTimeoutRestClientBuilder(int timeoutSeconds) {
        return RestClient.builder().requestFactory(SafeOutboundHttpFactory.createRequestFactory(
                outboundUrlGuard, "AI 模型提供方", Duration.ofSeconds(timeoutSeconds)));
    }

    /**
     * 按粗粒度超时分桶（最多 6 个桶）复用 Reactor Netty {@link HttpClient}，
     * 通过自定义 {@link AddressResolverGroup} 将建连阶段 DNS 解析与 IP 字面量强绑定到
     * {@link OutboundUrlGuard#resolveSafeAddresses}，并禁用 3xx 重定向，彻底堵死流式路径 DNS Rebinding SSRF。
     */
    private final ConcurrentHashMap<Integer, HttpClient> sharedWebHttpClients = new ConcurrentHashMap<>();

    private final AddressResolverGroup<InetSocketAddress> safeAddressResolverGroup =
            new AddressResolverGroup<>() {
                @Override
                protected AddressResolver<InetSocketAddress> newResolver(EventExecutor executor) {
                    return new AbstractAddressResolver<>(executor) {
                        @Override
                        protected boolean doIsResolved(InetSocketAddress address) {
                            // 始终返回 false：即便调用方传入已解析 IP 字面量也强制经由 OutboundUrlGuard 复核
                            return false;
                        }

                        @Override
                        protected void doResolve(InetSocketAddress unresolvedAddress,
                                                 Promise<InetSocketAddress> promise) {
                            Thread.ofVirtual().name("bf-ai-dns-guard").start(() -> {
                                try {
                                    List<InetAddress> safe = outboundUrlGuard.resolveSafeAddresses(
                                            unresolvedAddress.getHostString(), "AI 模型提供方");
                                    promise.trySuccess(new InetSocketAddress(safe.get(0), unresolvedAddress.getPort()));
                                } catch (Throwable ex) {
                                    promise.tryFailure(ex);
                                }
                            });
                        }

                        @Override
                        protected void doResolveAll(InetSocketAddress unresolvedAddress,
                                                    Promise<List<InetSocketAddress>> promise) {
                            Thread.ofVirtual().name("bf-ai-dns-guard").start(() -> {
                                try {
                                    List<InetAddress> safe = outboundUrlGuard.resolveSafeAddresses(
                                            unresolvedAddress.getHostString(), "AI 模型提供方");
                                    List<InetSocketAddress> resolved = safe.stream()
                                            .map(addr -> new InetSocketAddress(addr, unresolvedAddress.getPort()))
                                            .toList();
                                    promise.trySuccess(resolved);
                                } catch (Throwable ex) {
                                    promise.tryFailure(ex);
                                }
                            });
                        }
                    };
                }
            };

    private WebClient.Builder buildTimeoutWebClientBuilder(int timeoutSeconds) {
        int bucketedSeconds = bucketTimeoutSeconds(timeoutSeconds);
        HttpClient httpClient = sharedWebHttpClients.computeIfAbsent(bucketedSeconds, seconds ->
                HttpClient.create()
                        .followRedirect(false)
                        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, seconds * 1000)
                        .responseTimeout(Duration.ofSeconds(seconds))
                        .resolver(safeAddressResolverGroup));
        return WebClient.builder().clientConnector(new ReactorClientHttpConnector(httpClient));
    }

    private static int bucketTimeoutSeconds(int timeoutSeconds) {
        if (timeoutSeconds <= 10) {
            return 10;
        }
        if (timeoutSeconds <= 30) {
            return 30;
        }
        if (timeoutSeconds <= 60) {
            return 60;
        }
        if (timeoutSeconds <= 120) {
            return 120;
        }
        if (timeoutSeconds <= 180) {
            return 180;
        }
        return 300;
    }

    private List<Message> toSpringMessages(List<LlmMessage> messages) {
        List<Message> converted = new ArrayList<>();
        if (messages == null) {
            return converted;
        }
        for (LlmMessage msg : messages) {
            if (msg == null || msg.content() == null) {
                continue;
            }
            String role = msg.role() == null ? "user" : msg.role().trim().toLowerCase(Locale.ROOT);
            switch (role) {
                case "system" -> converted.add(new SystemMessage(msg.content()));
                case "assistant" -> converted.add(new AssistantMessage(msg.content()));
                default -> converted.add(new UserMessage(msg.content()));
            }
        }
        return converted;
    }

    private String normalizeBaseUrl(String rawBaseUrl, String fallbackDefault) {
        String resolved = (rawBaseUrl == null || rawBaseUrl.isBlank()) ? fallbackDefault : rawBaseUrl.trim();
        while (resolved.endsWith("/")) {
            resolved = resolved.substring(0, resolved.length() - 1);
        }
        return resolved;
    }

    private int resolveTimeoutSeconds(int timeoutSeconds) {
        return timeoutSeconds > 0 ? timeoutSeconds : 60;
    }

    private String extractText(ChatResponse response) {
        if (response == null) {
            return "";
        }
        Generation generation = response.getResult();
        if (generation == null || generation.getOutput() == null || generation.getOutput().getText() == null) {
            return "";
        }
        return generation.getOutput().getText();
    }

    private String extractReasoning(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        AssistantMessage output = response.getResult().getOutput();
        if (output instanceof DeepSeekAssistantMessage dsMsg
                && dsMsg.getReasoningContent() != null
                && !dsMsg.getReasoningContent().isEmpty()) {
            return dsMsg.getReasoningContent();
        }
        List<ReasoningPart> reasoningParts = output.getReasoning();
        if (reasoningParts != null && !reasoningParts.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (ReasoningPart part : reasoningParts) {
                if (part != null && part.text() != null && !part.text().isEmpty()) {
                    sb.append(part.text());
                }
            }
            if (!sb.isEmpty()) {
                return sb.toString();
            }
        }
        if (output.getMetadata() != null) {
            Object raw = output.getMetadata().get("reasoningContent");
            if (raw == null) {
                raw = output.getMetadata().get("reasoning_content");
            }
            if (raw != null && !String.valueOf(raw).isEmpty()) {
                return String.valueOf(raw);
            }
        }
        return "";
    }

    private SplitReasoningResult splitThinkTags(String rawContent, String nativeReasoning) {
        StringBuilder reasoning = new StringBuilder();
        if (nativeReasoning != null && !nativeReasoning.isEmpty()) {
            reasoning.append(nativeReasoning);
        }
        String safeContent = rawContent == null ? "" : rawContent;
        if (!safeContent.contains("<think>")) {
            return new SplitReasoningResult(safeContent, reasoning.isEmpty() ? null : reasoning.toString());
        }
        StringBuilder cleanContent = new StringBuilder();
        ThinkTagStreamSplitter splitter = new ThinkTagStreamSplitter();
        splitter.accept(safeContent, reasoning::append, cleanContent::append);
        splitter.flush(reasoning::append, cleanContent::append);
        String trimmedContent = cleanContent.toString().stripLeading();
        return new SplitReasoningResult(trimmedContent, reasoning.isEmpty() ? null : reasoning.toString());
    }

    private record SplitReasoningResult(String content, String reasoningContent) {
    }

    /**
     * 增量流式 {@code <think>...</think>} 标签分离器（支持标签跨越多个 SSE 分片边界无缝拆分）。
     */
    private static final class ThinkTagStreamSplitter {

        private static final String OPEN_TAG = "<think>";
        private static final String CLOSE_TAG = "</think>";

        private final StringBuilder buffer = new StringBuilder();
        private boolean insideThink;

        void accept(String chunk, Consumer<String> onReasoning, Consumer<String> onContent) {
            if (chunk == null || chunk.isEmpty()) {
                return;
            }
            buffer.append(chunk);
            drain(false, onReasoning, onContent);
        }

        void flush(Consumer<String> onReasoning, Consumer<String> onContent) {
            drain(true, onReasoning, onContent);
        }

        private void drain(boolean eof, Consumer<String> onReasoning, Consumer<String> onContent) {
            while (!buffer.isEmpty()) {
                String targetTag = insideThink ? CLOSE_TAG : OPEN_TAG;
                int idx = buffer.indexOf(targetTag);
                if (idx >= 0) {
                    if (idx > 0) {
                        emit(buffer.substring(0, idx), onReasoning, onContent);
                    }
                    buffer.delete(0, idx + targetTag.length());
                    insideThink = !insideThink;
                    continue;
                }
                if (eof) {
                    emit(buffer.toString(), onReasoning, onContent);
                    buffer.setLength(0);
                    return;
                }
                int hold = partialTagSuffixLength(buffer, targetTag);
                int safeLen = buffer.length() - hold;
                if (safeLen > 0) {
                    emit(buffer.substring(0, safeLen), onReasoning, onContent);
                    buffer.delete(0, safeLen);
                }
                return;
            }
        }

        private void emit(String text, Consumer<String> onReasoning, Consumer<String> onContent) {
            if (text.isEmpty()) {
                return;
            }
            if (insideThink) {
                onReasoning.accept(text);
            } else {
                onContent.accept(text);
            }
        }

        private int partialTagSuffixLength(StringBuilder buf, String tag) {
            int maxCheck = Math.min(buf.length(), tag.length() - 1);
            for (int len = maxCheck; len >= 1; len--) {
                boolean match = true;
                int start = buf.length() - len;
                for (int i = 0; i < len; i++) {
                    if (buf.charAt(start + i) != tag.charAt(i)) {
                        match = false;
                        break;
                    }
                }
                if (match) {
                    return len;
                }
            }
            return 0;
        }
    }

    private String extractFinishReason(ChatResponse response) {
        String reason = extractFinishReasonOrNull(response);
        return (reason == null || reason.isBlank()) ? "stop" : reason.trim().toLowerCase(Locale.ROOT);
    }

    private String extractFinishReasonOrNull(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getMetadata() == null) {
            return null;
        }
        return response.getResult().getMetadata().getFinishReason();
    }

    private String extractModelName(ChatResponse response, String fallbackModel) {
        if (response != null && response.getMetadata() != null
                && response.getMetadata().getModel() != null
                && !response.getMetadata().getModel().isBlank()) {
            return response.getMetadata().getModel();
        }
        return fallbackModel;
    }

    private int safeInt(Integer value) {
        return value == null ? 0 : Math.max(0, value);
    }

    private int estimatePromptTokens(List<LlmMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return 1;
        }
        int total = 0;
        for (LlmMessage msg : messages) {
            if (msg != null && msg.content() != null) {
                total += estimateTextTokens(msg.content());
            }
        }
        return Math.max(1, total);
    }

    private int estimateTextTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 1;
        }
        return Math.max(1, (text.length() + 1) / 2);
    }
}
