package com.bootfather.core.framework;

import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.config.TelemetryProperties;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.exception.GlobalExceptionHandler;
import com.bootfather.core.framework.json.JsSafeLongSerializer;
import com.bootfather.core.framework.lock.LocalFallbackLockService;
import com.bootfather.core.framework.persistence.DatabaseDialectDetector;
import com.bootfather.core.framework.persistence.DatabaseVendor;
import com.bootfather.core.framework.trace.TraceContext;
import com.bootfather.core.framework.trace.TraceIdFilter;
import jakarta.servlet.FilterChain;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RBucket;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.api.listener.MessageListener;
import org.redisson.client.codec.StringCodec;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 核心框架层单元测试：验证统一契约、异常转换、TraceId 防日志注入、多数据库方言探测、本地降级锁与多级缓存。
 */
class CoreFrameworkContractTest {

    @Test
    @DisplayName("ApiResponse binds active TraceId and produces standard success/failure payloads")
    void apiResponseBindsTraceId() {
        TraceContext.bind("trace-unit-0001");
        try {
            ApiResponse<String> ok = ApiResponse.ok("hello");
            assertThat(ok.isSuccess()).isTrue();
            assertThat(ok.code()).isEqualTo("0");
            assertThat(ok.data()).isEqualTo("hello");
            assertThat(ok.traceId()).isEqualTo("trace-unit-0001");

            ApiResponse<Void> fail = ApiResponse.fail(StandardErrorCode.AUTH_FORBIDDEN, "无权操作");
            assertThat(fail.isSuccess()).isFalse();
            assertThat(fail.code()).isEqualTo("A0101");
            assertThat(fail.message()).isEqualTo("无权操作");
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    @DisplayName("PageResult computes totalPages cleanly across edge cases")
    void pageResultComputesTotalPages() {
        PageResult<String> p1 = PageResult.of(List.of("a", "b"), 21L, 1L, 10L);
        assertThat(p1.totalPages()).isEqualTo(3L);
        assertThat(p1.items()).containsExactly("a", "b");

        PageResult<String> empty = PageResult.empty(1L, 20L);
        assertThat(empty.total()).isZero();
        assertThat(empty.totalPages()).isZero();
    }

    @Test
    @DisplayName("DatabaseDialectDetector accurately identifies MySQL, PostgreSQL, DM8, Kingbase, OceanBase, H2")
    void dialectDetectorRecognizesAllVendors() {
        assertThat(DatabaseDialectDetector.detectFromJdbcUrl("jdbc:mysql://127.0.0.1:13306/bootfather"))
                .isEqualTo(DatabaseVendor.MYSQL);
        assertThat(DatabaseDialectDetector.detectFromJdbcUrl("jdbc:postgresql://127.0.0.1:15432/bootfather"))
                .isEqualTo(DatabaseVendor.POSTGRESQL);
        assertThat(DatabaseDialectDetector.detectFromJdbcUrl("jdbc:dm://127.0.0.1:5236/BOOTFATHER"))
                .isEqualTo(DatabaseVendor.DM8);
        assertThat(DatabaseDialectDetector.detectFromJdbcUrl("jdbc:kingbase8://127.0.0.1:54321/bootfather"))
                .isEqualTo(DatabaseVendor.KINGBASE);
        assertThat(DatabaseDialectDetector.detectFromJdbcUrl("jdbc:oceanbase://127.0.0.1:2881/bootfather"))
                .isEqualTo(DatabaseVendor.OCEANBASE);
        assertThat(DatabaseDialectDetector.detectFromJdbcUrl("jdbc:h2:mem:test"))
                .isEqualTo(DatabaseVendor.H2);

        assertThat(DatabaseVendor.POSTGRESQL.supportsNativePgVector()).isTrue();
        assertThat(DatabaseVendor.MYSQL.supportsNativePgVector()).isFalse();
        assertThat(DatabaseVendor.DM8.quoteIdentifier("bf_iam_user")).isEqualTo("\"bf_iam_user\"");
    }

    @Test
    @DisplayName("TraceIdFilter sanitizes malicious CRLF headers and clears MDC after request")
    void traceIdFilterRejectsLogForging() throws Exception {
        TraceIdFilter filter = new TraceIdFilter();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceContext.HEADER_TRACE_ID, "evil\r\nINJECTED");
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain chain = (req, res) -> assertThat(TraceContext.currentTraceId())
                .isNotNull()
                .doesNotContain("\r", "\n");

        filter.doFilter(request, response, chain);
        assertThat(response.getHeader(TraceContext.HEADER_TRACE_ID)).matches("^[a-f0-9]{16}$");
        assertThat(TraceContext.currentTraceId()).isNull();
    }

    @Test
    @DisplayName("GlobalExceptionHandler translates business exception without leaking internals")
    void globalExceptionHandlerTranslatesErrors() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ResponseEntity<ApiResponse<Void>> bizResp = handler.handleBusinessException(
                new BootFatherException(StandardErrorCode.AI_GUARD_BLOCKED, "检测到注入攻击"));
        assertThat(bizResp.getStatusCode().value()).isEqualTo(400);
        assertThat(bizResp.getBody()).isNotNull();
        assertThat(bizResp.getBody().code()).isEqualTo("AI0100");

        ResponseEntity<ApiResponse<Void>> sysResp = handler.handleUnhandledException(
                new RuntimeException("secret-db-password-leak"));
        assertThat(sysResp.getStatusCode().value()).isEqualTo(500);
        assertThat(sysResp.getBody()).isNotNull();
        assertThat(sysResp.getBody().message()).doesNotContain("secret-db-password-leak");
    }

    @Test
    @DisplayName("Zero telemetry guard fails loud if someone tries to enable silent telemetry")
    void telemetryGuardFailsLoud() {
        TelemetryProperties props = new TelemetryProperties();
        assertThat(props.isEnabled()).isFalse();
        assertThatThrownBy(() -> props.setEnabled(true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Zero Telemetry");
    }

    @Test
    @DisplayName("Local fallback lock and L1 multi-level cache operate deterministically")
    void lockAndCacheWorkInStandaloneMode() {
        LocalFallbackLockService lockService = new LocalFallbackLockService();
        String lockedResult = lockService.executeWithLock("unit:resource:1", () -> "acquired");
        assertThat(lockedResult).isEqualTo("acquired");

        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-test", 100, Duration.ofMinutes(1));
        AtomicInteger loads = new AtomicInteger(0);
        String v1 = cache.getOrLoad("k1", String.class, Duration.ofMinutes(1), () -> "val-" + loads.incrementAndGet());
        String v2 = cache.getOrLoad("k1", String.class, Duration.ofMinutes(1), () -> "val-" + loads.incrementAndGet());
        assertThat(v1).isEqualTo("val-1");
        assertThat(v2).isEqualTo("val-1");
        assertThat(loads.get()).isEqualTo(1);

        cache.evict("k1");
        assertThat(cache.get("k1", String.class)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("MultiLevelCacheService synchronizes L1 evictions across cluster nodes via Redisson RTopic with self-ignore")
    void multiLevelCacheClusterPubSubEvictsRemoteAndIgnoresSelf() {
        RedissonClient redisson = mock(RedissonClient.class);
        RTopic topic = mock(RTopic.class);
        RBucket<Object> bucket = mock(RBucket.class);
        AtomicReference<MessageListener<String>> capturedListener = new AtomicReference<>();

        when(redisson.getTopic(eq(MultiLevelCacheService.CLUSTER_EVICT_TOPIC), eq(StringCodec.INSTANCE)))
                .thenReturn(topic);
        when(topic.addListener(eq(String.class), any(MessageListener.class))).thenAnswer(inv -> {
            capturedListener.set(inv.getArgument(1));
            return 7;
        });
        when(redisson.getBucket(anyString(), eq(StringCodec.INSTANCE))).thenReturn(bucket);
        when(bucket.get()).thenReturn(null);

        MultiLevelCacheService cache = new MultiLevelCacheService(
                redisson, new ObjectMapper(), "bf-cluster", 100, Duration.ofMinutes(5));
        assertThat(capturedListener.get()).isNotNull();

        cache.put("dict:status", "ACTIVE", Duration.ofMinutes(5));
        assertThat(cache.get("dict:status", String.class)).contains("ACTIVE");

        // Self-originated message must be ignored
        capturedListener.get().onMessage(
                MultiLevelCacheService.CLUSTER_EVICT_TOPIC,
                cache.getNodeInstanceId() + "|KEY|bf-cluster:cache:dict:status");
        assertThat(cache.get("dict:status", String.class)).contains("ACTIVE");

        // Remote node evict message clears local L1 immediately
        capturedListener.get().onMessage(
                MultiLevelCacheService.CLUSTER_EVICT_TOPIC,
                "remote-node-2|KEY|bf-cluster:cache:dict:status");
        assertThat(cache.get("dict:status", String.class)).isEmpty();

        // Remote ALL clear invalidates all L1 entries
        cache.put("param:theme", "dark", Duration.ofMinutes(5));
        verify(topic).publish(cache.getNodeInstanceId() + "|KEY|bf-cluster:cache:param:theme");
        capturedListener.get().onMessage(
                MultiLevelCacheService.CLUSTER_EVICT_TOPIC,
                "remote-node-2|ALL|*");
        assertThat(cache.get("param:theme", String.class)).isEmpty();

        // Local evict & clearLocal publish cluster broadcast events (put + evict = 2 broadcasts for param:theme)
        cache.evict("param:theme");
        verify(topic, org.mockito.Mockito.times(2))
                .publish(cache.getNodeInstanceId() + "|KEY|bf-cluster:cache:param:theme");

        cache.clearLocal();
        verify(topic).publish(cache.getNodeInstanceId() + "|ALL|*");

        cache.shutdownListener();
        verify(topic).removeListener(7);
    }

    @Test
    @DisplayName("MultiLevelCacheService honors per-key TTL in local mode and supports atomic getAndDelete / counter")
    void localModeHonorsPerKeyTtlAndAtomicOperations() throws InterruptedException {
        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-local", 100, Duration.ofMillis(80));
        // Longer TTL than l1Ttl must survive beyond default l1Ttl in local mode
        cache.put("long-lock", "LOCKED", Duration.ofSeconds(5));
        // Shorter TTL than l1Ttl must expire promptly
        cache.put("short-key", "EPHEMERAL", Duration.ofMillis(40));
        Thread.sleep(110);
        assertThat(cache.get("long-lock", String.class)).contains("LOCKED");
        assertThat(cache.get("short-key", String.class)).isEmpty();

        // Atomic getAndDelete consumes entry once
        cache.put("once-ticket", "T-1", Duration.ofSeconds(5));
        assertThat(cache.getAndDelete("once-ticket", String.class)).contains("T-1");
        assertThat(cache.getAndDelete("once-ticket", String.class)).isEmpty();

        // Atomic counter
        assertThat(cache.getCounter("fail:u1")).isZero();
        assertThat(cache.incrementAndExpire("fail:u1", Duration.ofSeconds(5))).isEqualTo(1L);
        assertThat(cache.incrementAndExpire("fail:u1", Duration.ofSeconds(5))).isEqualTo(2L);
        assertThat(cache.getCounter("fail:u1")).isEqualTo(2L);
        cache.evictCounter("fail:u1");
        assertThat(cache.getCounter("fail:u1")).isZero();
    }

    @Test
    @DisplayName("JsSafeLongSerializer keeps safe numbers numeric and stringifies 64-bit Snowflake IDs")
    void jsSafeLongSerializerPreservesSnowflakePrecision() {
        SimpleModule module = new SimpleModule("TestSafeLong");
        module.addSerializer(Long.class, JsSafeLongSerializer.INSTANCE);
        module.addSerializer(Long.TYPE, JsSafeLongSerializer.INSTANCE);
        JsonMapper mapper = JsonMapper.builder().addModule(module).build();

        record SamplePayload(Long snowflakeId, long smallTotal, long maxSafe) {
        }

        long snowflake = 2_128_721_541_155_229_698L;
        String json = mapper.writeValueAsString(
                new SamplePayload(snowflake, 42L, JsSafeLongSerializer.JS_MAX_SAFE_INTEGER));
        assertThat(json).contains("\"snowflakeId\":\"2128721541155229698\"");
        assertThat(json).contains("\"smallTotal\":42");
        assertThat(json).contains("\"maxSafe\":9007199254740991");

        SamplePayload roundTrip = mapper.readValue(json, SamplePayload.class);
        assertThat(roundTrip.snowflakeId()).isEqualTo(snowflake);
        assertThat(roundTrip.smallTotal()).isEqualTo(42L);
    }

    @Test
    @DisplayName("GlobalExceptionHandler returns 405 Method Not Allowed instead of 500")
    void globalExceptionHandlerMaps405Cleanly() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ResponseEntity<ApiResponse<Void>> resp = handler.handleMethodNotAllowed(
                new HttpRequestMethodNotSupportedException("GET"));
        assertThat(resp.getStatusCode().value()).isEqualTo(405);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().code()).isEqualTo("B0405");
    }
}
