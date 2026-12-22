package com.bootfather.server;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * JDK 21 虚拟线程高并发压力与 MDC 链路上下文隔离集成测试（真实内嵌 Tomcat + MySQL 8 + Redis 7）。
 *
 * <p>同时发射 200 路真实虚拟线程 HTTP 并发请求，覆盖公开元信息、鉴权会话读取与 AI 离线演示对话，
 * 验证 100% HTTP 200 成功率、服务端真实运行于 JDK 21 虚拟线程（{@code virtualThreadActive == true}）、
 * 200 路独立 {@code X-Trace-Id} 零跨线程 MDC 串流，并输出实测吞吐与延迟分位基准数据。</p>
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.threads.virtual.enabled=true"
)
@ActiveProfiles("mysql")
class VirtualThreadConcurrencyTest {

    private static final Logger log = LoggerFactory.getLogger(VirtualThreadConcurrencyTest.class);
    private static final int CONCURRENT_REQUESTS = 200;

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("200 concurrent JDK 21 virtual-thread HTTP requests achieve 100% 200 OK, virtualThreadActive=true, and zero MDC contamination")
    void twoHundredConcurrentVirtualThreadRequestsMaintainFullIsolation() throws Exception {
        String baseUrl = "http://127.0.0.1:" + port;
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(15))
                .build();

        // Warm up embedded Tomcat, Sa-Token/Redis, and HikariCP via real admin login
        String accessToken = loginAndGetToken(httpClient, baseUrl, "admin", "Admin@2026!");
        assertThat(accessToken).isNotBlank();

        // Snapshot existing offline-mock usage ledger rows for surgical post-test cleanup
        Set<Long> existingLedgerIds = new HashSet<>(jdbcTemplate.queryForList(
                "SELECT id FROM bf_ai_usage_ledger WHERE provider_code = 'offline-mock'", Long.class));

        String runTag = "vt" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ConcurrentLinkedQueue<Long> createdConversationIds = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<String> failureMessages = new ConcurrentLinkedQueue<>();
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger metaVirtualThreadTrueCount = new AtomicInteger(0);
        AtomicInteger authMeSuccessCount = new AtomicInteger(0);
        AtomicInteger aiChatSuccessCount = new AtomicInteger(0);
        AtomicInteger traceMatchCount = new AtomicInteger(0);
        long[] latenciesNs = new long[CONCURRENT_REQUESTS];

        CountDownLatch readyLatch = new CountDownLatch(CONCURRENT_REQUESTS);
        CountDownLatch startGate = new CountDownLatch(1);

        try {
            long burstStartNs;
            long burstEndNs;
            try (ExecutorService vtExecutor = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<?>> futures = new ArrayList<>(CONCURRENT_REQUESTS);
                for (int i = 0; i < CONCURRENT_REQUESTS; i++) {
                    final int idx = i;
                    final String expectedTraceId = String.format("%s-%03d-%s",
                            runTag, idx, UUID.randomUUID().toString().replace("-", "").substring(0, 8));
                    futures.add(vtExecutor.submit(() -> {
                        readyLatch.countDown();
                        try {
                            startGate.await();
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            failureMessages.add("Interrupted before start gate for idx=" + idx);
                            return;
                        }
                        long reqStart = System.nanoTime();
                        try {
                            int bucket = idx % 3;
                            if (bucket == 0) {
                                executeMetaRequest(httpClient, baseUrl, expectedTraceId,
                                        successCount, metaVirtualThreadTrueCount, traceMatchCount, failureMessages);
                            } else if (bucket == 1) {
                                executeAuthMeRequest(httpClient, baseUrl, accessToken, expectedTraceId,
                                        successCount, authMeSuccessCount, traceMatchCount, failureMessages);
                            } else {
                                executeOfflineAiChatRequest(httpClient, baseUrl, accessToken, runTag, idx,
                                        expectedTraceId, successCount, aiChatSuccessCount, traceMatchCount,
                                        createdConversationIds, failureMessages);
                            }
                        } catch (Exception ex) {
                            failureMessages.add("Request #" + idx + " threw " + ex.getClass().getSimpleName()
                                    + ": " + ex.getMessage());
                        } finally {
                            latenciesNs[idx] = System.nanoTime() - reqStart;
                        }
                    }));
                }

                readyLatch.await();
                burstStartNs = System.nanoTime();
                startGate.countDown();

                for (Future<?> future : futures) {
                    future.get();
                }
                burstEndNs = System.nanoTime();
            }

            double totalElapsedMs = (burstEndNs - burstStartNs) / 1_000_000.0;
            double throughputRps = CONCURRENT_REQUESTS / (totalElapsedMs / 1_000.0);

            double[] latenciesMs = Arrays.stream(latenciesNs)
                    .mapToDouble(ns -> ns / 1_000_000.0)
                    .sorted()
                    .toArray();
            double avgLatencyMs = Arrays.stream(latenciesMs).average().orElse(0.0);
            double p50LatencyMs = latenciesMs[(int) Math.floor(0.50 * (CONCURRENT_REQUESTS - 1))];
            double p95LatencyMs = latenciesMs[(int) Math.ceil(0.95 * CONCURRENT_REQUESTS) - 1];
            double maxLatencyMs = latenciesMs[CONCURRENT_REQUESTS - 1];

            String benchmarkSummary = String.format(
                    Locale.ROOT,
                    "[BootFather VirtualThread Benchmark] requests=%d (meta=%d, authMe=%d, aiOfflineMock=%d) | "
                            + "success=%d/%d | virtualThreadActive=%d/%d | traceIsolation=%d/%d | "
                            + "totalElapsed=%.2f ms | throughput=%.2f req/s | avg=%.2f ms | p50=%.2f ms | "
                            + "p95=%.2f ms | max=%.2f ms",
                    CONCURRENT_REQUESTS,
                    metaVirtualThreadTrueCount.get(),
                    authMeSuccessCount.get(),
                    aiChatSuccessCount.get(),
                    successCount.get(),
                    CONCURRENT_REQUESTS,
                    metaVirtualThreadTrueCount.get(),
                    (CONCURRENT_REQUESTS + 2) / 3,
                    traceMatchCount.get(),
                    CONCURRENT_REQUESTS,
                    totalElapsedMs,
                    throughputRps,
                    avgLatencyMs,
                    p50LatencyMs,
                    p95LatencyMs,
                    maxLatencyMs
            );
            log.info(benchmarkSummary);
            System.out.println(benchmarkSummary);

            assertThat(failureMessages)
                    .as("Zero HTTP or isolation errors expected across 200 concurrent virtual-thread requests")
                    .isEmpty();
            assertThat(successCount.get()).isEqualTo(CONCURRENT_REQUESTS);
            assertThat(metaVirtualThreadTrueCount.get()).isEqualTo((CONCURRENT_REQUESTS + 2) / 3);
            assertThat(authMeSuccessCount.get()).isEqualTo((CONCURRENT_REQUESTS + 1) / 3);
            assertThat(aiChatSuccessCount.get()).isEqualTo(CONCURRENT_REQUESTS / 3);
            assertThat(traceMatchCount.get()).isEqualTo(CONCURRENT_REQUESTS);
        } finally {
            cleanupStressTestData(runTag, createdConversationIds, existingLedgerIds);
        }
    }

    private void executeMetaRequest(HttpClient client,
                                    String baseUrl,
                                    String expectedTraceId,
                                    AtomicInteger successCount,
                                    AtomicInteger metaVirtualThreadTrueCount,
                                    AtomicInteger traceMatchCount,
                                    ConcurrentLinkedQueue<String> failures) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/v1/public/meta"))
                .timeout(Duration.ofSeconds(20))
                .header("X-Trace-Id", expectedTraceId)
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            failures.add("/api/v1/public/meta returned HTTP " + response.statusCode() + ": " + response.body());
            return;
        }
        String headerTrace = response.headers().firstValue("X-Trace-Id").orElse("");
        JsonNode root = objectMapper.readTree(response.body());
        String bodyTrace = root.path("traceId").asString("");
        boolean vtActive = root.path("data").path("virtualThreadActive").asBoolean(false);

        if (!"0".equals(root.path("code").asString())) {
            failures.add("/api/v1/public/meta non-zero code: " + response.body());
            return;
        }
        if (!vtActive) {
            failures.add("/api/v1/public/meta reported virtualThreadActive=false on embedded Tomcat");
            return;
        }
        if (!expectedTraceId.equals(headerTrace) || !expectedTraceId.equals(bodyTrace)) {
            failures.add("TraceId contamination on /meta: expected=" + expectedTraceId
                    + ", header=" + headerTrace + ", body=" + bodyTrace);
            return;
        }
        metaVirtualThreadTrueCount.incrementAndGet();
        traceMatchCount.incrementAndGet();
        successCount.incrementAndGet();
    }

    private void executeAuthMeRequest(HttpClient client,
                                      String baseUrl,
                                      String accessToken,
                                      String expectedTraceId,
                                      AtomicInteger successCount,
                                      AtomicInteger authMeSuccessCount,
                                      AtomicInteger traceMatchCount,
                                      ConcurrentLinkedQueue<String> failures) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/v1/auth/me"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + accessToken)
                .header("X-Trace-Id", expectedTraceId)
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            failures.add("/api/v1/auth/me returned HTTP " + response.statusCode() + ": " + response.body());
            return;
        }
        String headerTrace = response.headers().firstValue("X-Trace-Id").orElse("");
        JsonNode root = objectMapper.readTree(response.body());
        String bodyTrace = root.path("traceId").asString("");
        String username = root.path("data").path("username").asString("");

        if (!"0".equals(root.path("code").asString()) || !"admin".equals(username)) {
            failures.add("/api/v1/auth/me unexpected payload: " + response.body());
            return;
        }
        if (!expectedTraceId.equals(headerTrace) || !expectedTraceId.equals(bodyTrace)) {
            failures.add("TraceId contamination on /auth/me: expected=" + expectedTraceId
                    + ", header=" + headerTrace + ", body=" + bodyTrace);
            return;
        }
        authMeSuccessCount.incrementAndGet();
        traceMatchCount.incrementAndGet();
        successCount.incrementAndGet();
    }

    private void executeOfflineAiChatRequest(HttpClient client,
                                             String baseUrl,
                                             String accessToken,
                                             String runTag,
                                             int idx,
                                             String expectedTraceId,
                                             AtomicInteger successCount,
                                             AtomicInteger aiChatSuccessCount,
                                             AtomicInteger traceMatchCount,
                                             ConcurrentLinkedQueue<Long> createdConversationIds,
                                             ConcurrentLinkedQueue<String> failures) throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of(
                "prompt", "[" + runTag + "] 虚拟线程并发压测请求 #" + idx,
                "providerCode", "offline-mock"
        ));
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/v1/ai/chat/completions"))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + accessToken)
                .header("Content-Type", "application/json")
                .header("X-Trace-Id", expectedTraceId)
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            failures.add("/api/v1/ai/chat/completions returned HTTP " + response.statusCode() + ": " + response.body());
            return;
        }
        String headerTrace = response.headers().firstValue("X-Trace-Id").orElse("");
        JsonNode root = objectMapper.readTree(response.body());
        String bodyTrace = root.path("traceId").asString("");
        JsonNode data = root.path("data");
        String dataTrace = data.path("traceId").asString("");
        long convId = data.path("conversationId").asLong(0L);
        if (convId > 0L) {
            createdConversationIds.add(convId);
        }

        if (!"0".equals(root.path("code").asString()) || !"offline-mock".equals(data.path("providerCode").asString())) {
            failures.add("/api/v1/ai/chat/completions unexpected payload: " + response.body());
            return;
        }
        if (!expectedTraceId.equals(headerTrace)
                || !expectedTraceId.equals(bodyTrace)
                || !expectedTraceId.equals(dataTrace)) {
            failures.add("TraceId contamination on /ai/chat/completions: expected=" + expectedTraceId
                    + ", header=" + headerTrace + ", body=" + bodyTrace + ", data=" + dataTrace);
            return;
        }
        aiChatSuccessCount.incrementAndGet();
        traceMatchCount.incrementAndGet();
        successCount.incrementAndGet();
    }

    private String loginAndGetToken(HttpClient client, String baseUrl, String username, String password) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "username", username,
                "password", password,
                "deviceType", "WEB"
        ));
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/v1/auth/login"))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).isEqualTo(200);
        return objectMapper.readTree(response.body()).path("data").path("accessToken").asString();
    }

    private void cleanupStressTestData(String runTag,
                                       ConcurrentLinkedQueue<Long> conversationIds,
                                       Set<Long> existingLedgerIds) {
        for (Long convId : conversationIds) {
            jdbcTemplate.update("DELETE FROM bf_ai_message WHERE conversation_id = ?", convId);
            jdbcTemplate.update("DELETE FROM bf_ai_event_log WHERE conversation_id = ?", convId);
            jdbcTemplate.update("DELETE FROM bf_ai_conversation WHERE id = ?", convId);
        }
        jdbcTemplate.update("DELETE FROM bf_ai_event_log WHERE trace_id LIKE ?", runTag + "-%");
        List<Long> currentLedgerIds = jdbcTemplate.queryForList(
                "SELECT id FROM bf_ai_usage_ledger WHERE provider_code = 'offline-mock'", Long.class);
        for (Long ledgerId : currentLedgerIds) {
            if (!existingLedgerIds.contains(ledgerId)) {
                jdbcTemplate.update("DELETE FROM bf_ai_usage_ledger WHERE id = ?", ledgerId);
            }
        }
    }
}
