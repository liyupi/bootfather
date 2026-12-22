package com.bootfather.core.framework.web.guard;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.exception.BootFatherException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 声明式 {@link RateLimit}、{@link RepeatSubmit} 与 {@link OperationLog} 拦截器单元测试。
 */
class WebGuardInterceptorTest {

    static class SampleController {

        @RateLimit(maxRequests = 2, windowSeconds = 60, keyScope = RateLimit.KeyScope.USER)
        public void rateLimitedEndpoint() {
        }

        @RepeatSubmit(intervalMs = 1500L)
        public void repeatGuardedEndpoint() {
        }

        @OperationLog(module = "INFRA", action = "CLEAR_CACHE", description = "清空本地缓存")
        public void auditedEndpoint() {
        }
    }

    private final OperatorContextProvider operator = new OperatorContextProvider() {
        @Override
        public Optional<Long> currentUserId() {
            return Optional.of(400L);
        }

        @Override
        public Optional<String> currentUsername() {
            return Optional.of("admin");
        }

        @Override
        public Long currentTenantId() {
            return 0L;
        }
    };

    @Test
    @DisplayName("@RateLimit allows up to maxRequests and rejects overflow with RATE_LIMITED (429)")
    void rateLimitBlocksExcessRequests() throws Exception {
        BootFatherWebGuardInterceptor interceptor = new BootFatherWebGuardInterceptor(
                null, operator, null, "test-rl");
        Method method = SampleController.class.getMethod("rateLimitedEndpoint");
        HandlerMethod handler = new HandlerMethod(new SampleController(), method);

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/test/rl");
        MockHttpServletResponse res = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(req, res, handler)).isTrue();
        assertThat(interceptor.preHandle(req, res, handler)).isTrue();
        assertThatThrownBy(() -> interceptor.preHandle(req, res, handler))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.RATE_LIMITED));
    }

    @Test
    @DisplayName("@RepeatSubmit blocks duplicate invocation within configured window with RESOURCE_CONFLICT (409)")
    void repeatSubmitBlocksDuplicateWithinWindow() throws Exception {
        BootFatherWebGuardInterceptor interceptor = new BootFatherWebGuardInterceptor(
                null, operator, null, "test-rs");
        Method method = SampleController.class.getMethod("repeatGuardedEndpoint");
        HandlerMethod handler = new HandlerMethod(new SampleController(), method);

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/test/submit");
        req.setQueryString("id=99");
        MockHttpServletResponse res = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(req, res, handler)).isTrue();
        assertThatThrownBy(() -> interceptor.preHandle(req, res, handler))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.RESOURCE_CONFLICT));
    }

    @Test
    @DisplayName("@RepeatSubmit distinguishes different JSON payloads via CachedBodyRequestFilter while blocking identical ones")
    void repeatSubmitAllowsDifferentJsonPayloadsAndBlocksIdenticalPayload() throws Exception {
        BootFatherWebGuardInterceptor interceptor = new BootFatherWebGuardInterceptor(
                null, operator, null, "test-rs-body");
        CachedBodyRequestFilter filter = new CachedBodyRequestFilter();
        Method method = SampleController.class.getMethod("repeatGuardedEndpoint");
        HandlerMethod handler = new HandlerMethod(new SampleController(), method);

        MockHttpServletRequest rawReq1 = new MockHttpServletRequest("POST", "/api/v1/system/users");
        rawReq1.setContentType("application/json");
        rawReq1.setContent("{\"username\":\"alice\"}".getBytes(StandardCharsets.UTF_8));

        MockHttpServletRequest rawReq2 = new MockHttpServletRequest("POST", "/api/v1/system/users");
        rawReq2.setContentType("application/json");
        rawReq2.setContent("{\"username\":\"bob\"}".getBytes(StandardCharsets.UTF_8));

        MockHttpServletRequest rawReq1Dup = new MockHttpServletRequest("POST", "/api/v1/system/users");
        rawReq1Dup.setContentType("application/json");
        rawReq1Dup.setContent("{\"username\":\"alice\"}".getBytes(StandardCharsets.UTF_8));

        AtomicReference<String> downstreamRead = new AtomicReference<>();
        filter.doFilter(rawReq1, new MockHttpServletResponse(), (req, res) -> {
            assertThat(interceptor.preHandle((jakarta.servlet.http.HttpServletRequest) req,
                    (jakarta.servlet.http.HttpServletResponse) res, handler)).isTrue();
            // Confirm downstream @RequestBody reader still reads intact JSON payload
            downstreamRead.set(new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        });
        assertThat(downstreamRead.get()).isEqualTo("{\"username\":\"alice\"}");

        // Submitting a DIFFERENT JSON payload to the same POST endpoint within intervalMs must succeed
        filter.doFilter(rawReq2, new MockHttpServletResponse(), (req, res) ->
                assertThat(interceptor.preHandle((jakarta.servlet.http.HttpServletRequest) req,
                        (jakarta.servlet.http.HttpServletResponse) res, handler)).isTrue());

        // Submitting the IDENTICAL JSON payload within intervalMs must be rejected
        filter.doFilter(rawReq1Dup, new MockHttpServletResponse(), (req, res) ->
                assertThatThrownBy(() -> interceptor.preHandle((jakarta.servlet.http.HttpServletRequest) req,
                        (jakarta.servlet.http.HttpServletResponse) res, handler))
                        .isInstanceOf(BootFatherException.class)
                        .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                                .isEqualTo(StandardErrorCode.RESOURCE_CONFLICT)));
    }

    @Test
    @DisplayName("@OperationLog ignores spoofed X-Forwarded-For by default and trusts it only when explicitly enabled")
    void operationLogDelegatesToRecorderSeam() throws Exception {
        List<OperationLogRecorder.OperationLogRecord> captured = new ArrayList<>();
        BootFatherWebGuardInterceptor defaultInterceptor = new BootFatherWebGuardInterceptor(
                null, operator, captured::add, "test-audit");
        Method method = SampleController.class.getMethod("auditedEndpoint");
        HandlerMethod handler = new HandlerMethod(new SampleController(), method);

        MockHttpServletRequest req = new MockHttpServletRequest("DELETE", "/api/v1/infra/monitor/cache/l1");
        req.setRemoteAddr("192.168.10.5");
        req.addHeader("X-Forwarded-For", "10.0.0.8");
        MockHttpServletResponse res = new MockHttpServletResponse();
        res.setStatus(200);

        defaultInterceptor.preHandle(req, res, handler);
        defaultInterceptor.afterCompletion(req, res, handler, null);

        assertThat(captured).hasSize(1);
        OperationLogRecorder.OperationLogRecord rec = captured.get(0);
        assertThat(rec.module()).isEqualTo("INFRA");
        assertThat(rec.action()).isEqualTo("CLEAR_CACHE");
        assertThat(rec.operatorId()).isEqualTo(400L);
        assertThat(rec.operatorName()).isEqualTo("admin");
        // Default trustForwardHeaders=false must ignore spoofed X-Forwarded-For and use remoteAddr
        assertThat(rec.clientIp()).isEqualTo("192.168.10.5");
        assertThat(rec.success()).isTrue();
        assertThat(rec.detail()).contains("清空本地缓存");

        // Explicit trustForwardHeaders=true trusts X-Forwarded-For from trusted reverse proxy
        List<OperationLogRecorder.OperationLogRecord> trustedCaptured = new ArrayList<>();
        BootFatherWebGuardInterceptor trustedInterceptor = new BootFatherWebGuardInterceptor(
                null, operator, trustedCaptured::add, "test-audit-trusted", true);
        trustedInterceptor.preHandle(req, res, handler);
        trustedInterceptor.afterCompletion(req, res, handler, null);
        assertThat(trustedCaptured).hasSize(1);
        assertThat(trustedCaptured.get(0).clientIp()).isEqualTo("10.0.0.8");
    }

    @Test
    @DisplayName("CachedBodyRequestFilter skips application/x-www-form-urlencoded so Tomcat form parameters stay intact")
    void cachedBodyFilterSkipsFormUrlEncodedStream() throws Exception {
        CachedBodyRequestFilter filter = new CachedBodyRequestFilter();
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/pay/webhooks/alipay");
        req.setContentType("application/x-www-form-urlencoded;charset=UTF-8");
        req.setContent("out_trade_no=BF123&trade_status=TRADE_SUCCESS".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        MockHttpServletResponse res = new MockHttpServletResponse();

        final jakarta.servlet.ServletRequest[] forwarded = new jakarta.servlet.ServletRequest[1];
        filter.doFilter(req, res, (request, response) -> forwarded[0] = request);
        assertThat(forwarded[0]).isNotInstanceOf(CachedBodyHttpServletRequest.class);
        assertThat(forwarded[0].getInputStream().readAllBytes())
                .asString(java.nio.charset.StandardCharsets.UTF_8)
                .isEqualTo("out_trade_no=BF123&trade_status=TRADE_SUCCESS");
    }
}
