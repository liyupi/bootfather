package com.bootfather.core.framework.monitor;

import com.bootfather.core.framework.trace.TraceContext;
import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.springframework.beans.factory.ObjectProvider;

/**
 * MyBatis 慢 SQL 实时监控拦截器（拦截 {@link Executor#query} 与 {@link Executor#update}）。
 *
 * <p>仅采集预编译 SQL 占位符模板与执行耗时，绝不读取或记录任何参数明文（避免口令/手机号/密钥落入监控内存）；
 * 监控采集全流程异常隔离，绝不影响业务 SQL 正常执行。</p>
 */
@Intercepts({
    @Signature(type = Executor.class, method = "query",
            args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
    @Signature(type = Executor.class, method = "query",
            args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class,
                    CacheKey.class, BoundSql.class}),
    @Signature(type = Executor.class, method = "update",
            args = {MappedStatement.class, Object.class})
})
public class SlowSqlMonitorInterceptor implements Interceptor {

    private final RuntimePerformanceTracker directTracker;
    private final ObjectProvider<RuntimePerformanceTracker> trackerProvider;

    public SlowSqlMonitorInterceptor(RuntimePerformanceTracker tracker) {
        this.directTracker = tracker;
        this.trackerProvider = null;
    }

    public SlowSqlMonitorInterceptor(ObjectProvider<RuntimePerformanceTracker> trackerProvider) {
        this.directTracker = null;
        this.trackerProvider = trackerProvider;
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        RuntimePerformanceTracker tracker = resolveTracker();
        if (tracker == null) {
            return invocation.proceed();
        }
        long startNanos = System.nanoTime();
        boolean success = true;
        try {
            return invocation.proceed();
        } catch (Throwable ex) {
            success = false;
            throw ex;
        } finally {
            long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            recordSafely(tracker, invocation.getArgs(), durationMs, success);
        }
    }

    private RuntimePerformanceTracker resolveTracker() {
        if (directTracker != null) {
            return directTracker;
        }
        return trackerProvider != null ? trackerProvider.getIfAvailable() : null;
    }

    private void recordSafely(RuntimePerformanceTracker tracker, Object[] args, long durationMs, boolean success) {
        try {
            if (!tracker.isSlowSql(durationMs)) {
                return;
            }
            if (args == null || args.length == 0 || !(args[0] instanceof MappedStatement ms)) {
                return;
            }
            String sql = extractSqlTemplate(ms, args);
            tracker.recordSql(ms.getId(), sql, durationMs, success, TraceContext.currentTraceId());
        } catch (Exception ignored) {
            // 观测采集异常绝不干扰业务 SQL 返回
        }
    }

    private String extractSqlTemplate(MappedStatement ms, Object[] args) {
        if (args.length >= 6 && args[5] instanceof BoundSql boundSql && boundSql.getSql() != null) {
            return boundSql.getSql();
        }
        Object parameter = args.length >= 2 ? args[1] : null;
        BoundSql boundSql = ms.getBoundSql(parameter);
        return boundSql != null && boundSql.getSql() != null ? boundSql.getSql() : "";
    }
}
