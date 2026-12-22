package com.bootfather.core.ai.rag.embedding;

import com.bootfather.core.ai.rag.seam.EmbeddingProvider;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.framework.security.SafeOutboundHttpFactory;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * OpenAI 兼容协议真实语义向量化提供者（原生对接阿里云百炼 {@code text-embedding-v3}、智谱、OpenAI 及本地 Ollama）。
 *
 * <p>为何默认不激活：遵循零密钥、零外呼铁律，仅当用户显式开启 {@code bootfather.ai.rag.embedding.enabled=true}
 * 时作为 {@code @Primary} 接管 {@link EmbeddingProvider}；默认维度为 256，与 MySQL JSON 向量列及 PostgreSQL
 * {@code vector(256)} 严格对齐，输出自动执行 L2 单位归一化。</p>
 */
@Component
@Primary
@ConditionalOnProperty(prefix = "bootfather.ai.rag.embedding", name = "enabled", havingValue = "true")
public class OpenAiCompatibleEmbeddingProvider implements EmbeddingProvider {

    public static final String PROVIDER_CODE = "openai-compatible-embedding";

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final int dimensions;
    private final int timeoutSeconds;
    private final ObjectMapper objectMapper;
    private final OutboundUrlGuard outboundUrlGuard;

    public OpenAiCompatibleEmbeddingProvider(
            String baseUrl,
            String apiKey,
            String model,
            int dimensions,
            int timeoutSeconds,
            ObjectMapper objectMapper) {
        this(baseUrl, apiKey, model, dimensions, timeoutSeconds, objectMapper, null);
    }

    @Autowired
    public OpenAiCompatibleEmbeddingProvider(
            @Value("${bootfather.ai.rag.embedding.base-url:https://dashscope.aliyuncs.com/compatible-mode/v1}") String baseUrl,
            @Value("${bootfather.ai.rag.embedding.api-key:}") String apiKey,
            @Value("${bootfather.ai.rag.embedding.model:text-embedding-v3}") String model,
            @Value("${bootfather.ai.rag.embedding.dimensions:256}") int dimensions,
            @Value("${bootfather.ai.rag.embedding.timeout-seconds:20}") int timeoutSeconds,
            ObjectMapper objectMapper,
            ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null || model.isBlank() ? "text-embedding-v3" : model.trim();
        this.dimensions = dimensions > 0 ? dimensions : 256;
        this.timeoutSeconds = Math.min(60, Math.max(3, timeoutSeconds));
        this.objectMapper = objectMapper;
        OutboundUrlGuard resolvedGuard = outboundUrlGuardProvider != null
                ? outboundUrlGuardProvider.getIfAvailable() : null;
        this.outboundUrlGuard = resolvedGuard != null ? resolvedGuard : OutboundUrlGuard.strictDefault();
    }

    @Override
    public String providerCode() {
        return PROVIDER_CODE + ":" + model;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public float[] embed(String text) {
        String safeInput = (text == null || text.isBlank()) ? " " : text.trim();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("input", safeInput);
        payload.put("dimensions", dimensions);

        String targetUrl = baseUrl + "/embeddings";
        outboundUrlGuard.validateAndParse(targetUrl, "RAG Embedding 提供方");

        try {
            RestClient.RequestBodySpec spec = RestClient.builder()
                    .requestFactory(SafeOutboundHttpFactory.createRequestFactory(
                            outboundUrlGuard, "RAG Embedding 提供方", Duration.ofSeconds(timeoutSeconds)))
                    .build()
                    .post()
                    .uri(targetUrl)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON);
            if (!apiKey.isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
            }
            String raw = spec.body(objectMapper.writeValueAsString(payload)).retrieve().body(String.class);
            if (raw == null || raw.isBlank()) {
                throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE, "Embedding 接口返回空响应");
            }
            JsonNode vectorNode = objectMapper.readTree(raw).path("data").path(0).path("embedding");
            if (!vectorNode.isArray() || vectorNode.isEmpty()) {
                throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                        "Embedding 响应缺少有效向量数组");
            }
            float[] vector = new float[dimensions];
            int limit = Math.min(dimensions, vectorNode.size());
            for (int i = 0; i < limit; i++) {
                vector[i] = (float) vectorNode.get(i).asDouble(0.0);
            }
            return VectorMathUtils.l2NormalizeInPlace(vector);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            String safeErr = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            if (!apiKey.isBlank()) {
                safeErr = safeErr.replace(apiKey, "***");
            }
            if (safeErr.length() > 240) {
                safeErr = safeErr.substring(0, 240);
            }
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                    "调用外部语义向量化服务失败: " + safeErr, ex);
        }
    }

    private static String trimTrailingSlash(String raw) {
        if (raw == null || raw.isBlank()) {
            return "https://dashscope.aliyuncs.com/compatible-mode/v1";
        }
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
