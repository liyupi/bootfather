package com.bootfather.core.framework.monitor;

import jakarta.servlet.FilterChain;
import java.lang.reflect.Method;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Invocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link RuntimePerformanceTracker}、{@link ApiPerformanceTrackingFilter} 与 {@link SlowSqlMonitorInterceptor} 单元测试。
 */
class RuntimePerformanceTrackerTest {

    @Test
    @DisplayName("Tracks bounded ring buffers for slow APIs (200) and slow SQLs (100) plus per-endpoint stats")
    void boundedRingBuffersAndEndpointStatsWork() {
        RuntimePerformanceTracker tracker = new RuntimePerformanceTracker();

        // Fast requests are aggregated into topEndpoints but excluded from slowApis
        tracker.recordApi("GET", "/api/v1/system/users/401", 200, 15L, "tr-1");
        tracker.recordApi("GET", "/api/v1/system/users/402", 500, 35L, "tr-2");

        // Record 210 slow API requests (> 100ms) -> bounded to 200
        for (int i = 0; i < 210; i++) {
            tracker.recordApi("POST", "/api/v1/ai/chat", 200, 120L + i, "tr-api-" + i);
        }

        // Record fast SQL (ignored) + 115 slow SQLs (> 100ms) -> bounded to 100
        tracker.recordSql("com.bootfather.Mapper.fast", "SELECT 1", 50L, true, "tr-fast");
        for (int i = 0; i < 115; i++) {
            tracker.recordSql("com.bootfather.Mapper.slow" + i,
                    "SELECT *\n  FROM bf_iam_user\n  WHERE id = ?", 150L + i, true, "tr-sql-" + i);
        }

        RuntimePerformanceTracker.PerformanceSnapshot snap = tracker.snapshot();
        assertThat(snap.slowApis()).hasSize(RuntimePerformanceTracker.DEFAULT_MAX_SLOW_APIS);
        assertThat(snap.slowApis().get(0).traceId()).isEqualTo("tr-api-209");

        assertThat(snap.slowSqls()).hasSize(RuntimePerformanceTracker.DEFAULT_MAX_SLOW_SQLS);
        assertThat(snap.slowSqls().get(0).statementId()).isEqualTo("com.bootfather.Mapper.slow114");
        assertThat(snap.slowSqls().get(0).sqlPreview()).isEqualTo("SELECT * FROM bf_iam_user WHERE id = ?");

        assertThat(snap.topEndpoints()).hasSize(2);
        RuntimePerformanceTracker.EndpointStat userEndpoint = snap.topEndpoints().stream()
                .filter(e -> "/api/v1/system/users/{id}".equals(e.path()))
                .findFirst()
                .orElseThrow();
        assertThat(userEndpoint.count()).isEqualTo(2L);
        assertThat(userEndpoint.avgDurationMs()).isEqualTo(25.0);
        assertThat(userEndpoint.maxDurationMs()).isEqualTo(35L);
        assertThat(userEndpoint.errorCount()).isEqualTo(1L);
    }

    @Test
    @DisplayName("ApiPerformanceTrackingFilter tracks normal /api requests and skips SSE streams")
    void filterTracksNormalApisAndSkipsSse() throws Exception {
        RuntimePerformanceTracker tracker = new RuntimePerformanceTracker(0L, 0L, 10, 10);
        ApiPerformanceTrackingFilter filter = new ApiPerformanceTrackingFilter(tracker);

        MockHttpServletRequest sseReq = new MockHttpServletRequest("GET", "/api/v1/infra/notices/stream");
        MockHttpServletResponse sseRes = new MockHttpServletResponse();
        FilterChain okChain = (req, res) -> ((MockHttpServletResponse) res).setStatus(200);
        filter.doFilter(sseReq, sseRes, okChain);
        assertThat(tracker.snapshot().topEndpoints()).isEmpty();

        MockHttpServletRequest apiReq = new MockHttpServletRequest("GET", "/api/v1/infra/monitor/server");
        MockHttpServletResponse apiRes = new MockHttpServletResponse();
        filter.doFilter(apiReq, apiRes, okChain);
        assertThat(tracker.snapshot().topEndpoints()).hasSize(1);
        assertThat(tracker.snapshot().topEndpoints().get(0).path()).isEqualTo("/api/v1/infra/monitor/server");
    }

    @Test
    @DisplayName("SlowSqlMonitorInterceptor captures SQL template without exposing bound parameter literals")
    void slowSqlInterceptorCapturesTemplateSafely() throws Throwable {
        RuntimePerformanceTracker tracker = new RuntimePerformanceTracker(100L, 0L, 10, 10);
        SlowSqlMonitorInterceptor interceptor = new SlowSqlMonitorInterceptor(tracker);

        MappedStatement ms = mock(MappedStatement.class);
        BoundSql boundSql = mock(BoundSql.class);
        when(ms.getId()).thenReturn("com.bootfather.core.system.mapper.IamUserMapper.selectPage");
        when(ms.getBoundSql("secret-param")).thenReturn(boundSql);
        when(boundSql.getSql()).thenReturn("SELECT id, username FROM bf_iam_user WHERE tenant_id = ?");

        Executor executor = mock(Executor.class);
        when(executor.update(ms, "secret-param")).thenAnswer(inv -> {
            Thread.sleep(5L);
            return 1;
        });
        Method updateMethod = Executor.class.getMethod("update", MappedStatement.class, Object.class);
        Invocation invocation = new Invocation(executor, updateMethod, new Object[]{ms, "secret-param"});

        Object result = interceptor.intercept(invocation);
        assertThat(result).isEqualTo(1);
        assertThat(tracker.snapshot().slowSqls()).hasSize(1);
        assertThat(tracker.snapshot().slowSqls().get(0).sqlPreview())
                .contains("SELECT id, username FROM bf_iam_user WHERE tenant_id = ?")
                .doesNotContain("secret-param");
    }
}
