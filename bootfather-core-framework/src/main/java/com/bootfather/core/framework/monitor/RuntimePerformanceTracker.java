package com.bootfather.core.framework.monitor;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * 轻量级线程安全运行时性能观测追踪器（零外部依赖、零静默遥测）。
 *
 * <p>采用有界环形缓冲区 + 端点聚合桶，确保长期运行内存绝对恒定：
 * ① 保留最近 200 条耗时超过阈值的慢 HTTP 请求（默认 > 100ms）；
 * ② 保留最近 100 条耗时超过阈值的慢 SQL 执行模板（默认 > 100ms，仅保留脱敏占位符 SQL，绝不采集参数明文）；
 * ③ 按归一化端点聚合调用次数、平均耗时、最大耗时与错误次数（上限 500 个端点桶，防止高基数路径泄漏堆内存）。
 * 采用 {@link ReentrantLock} 替代 {@code synchronized}，完全适配 JDK 21 虚拟线程无钉死特性。</p>
 */
public class RuntimePerformanceTracker {

    /** 默认慢接口记录阈值（毫秒）。 */
    public static final long DEFAULT_SLOW_API_THRESHOLD_MS = 100L;

    /** 默认慢 SQL 记录阈值（毫秒）。 */
    public static final long DEFAULT_SLOW_SQL_THRESHOLD_MS = 100L;

    /** 慢接口环形缓冲区容量上限。 */
    public static final int DEFAULT_MAX_SLOW_APIS = 200;

    /** 慢 SQL 环形缓冲区容量上限。 */
    public static final int DEFAULT_MAX_SLOW_SQLS = 100;

    private static final int MAX_ENDPOINT_BUCKETS = 500;
    private static final int MAX_SQL_PREVIEW_LENGTH = 320;
    private static final int TOP_ENDPOINTS_LIMIT = 30;
    private static final Pattern NUMERIC_SEGMENT = Pattern.compile("/\\d+(?=/|$)");
    private static final Pattern UUID_SEGMENT = Pattern.compile(
            "/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}(?=/|$)");
    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");

    private final long slowApiThresholdMs;
    private final long slowSqlThresholdMs;
    private final int maxSlowApis;
    private final int maxSlowSqls;

    private final ReentrantLock apiRingLock = new ReentrantLock();
    private final Deque<SlowApiRecord> slowApiRing;

    private final ReentrantLock sqlRingLock = new ReentrantLock();
    private final Deque<SlowSqlRecord> slowSqlRing;

    private final ConcurrentHashMap<String, EndpointAccumulator> endpointStats = new ConcurrentHashMap<>();

    public RuntimePerformanceTracker() {
        this(DEFAULT_SLOW_API_THRESHOLD_MS, DEFAULT_SLOW_SQL_THRESHOLD_MS,
                DEFAULT_MAX_SLOW_APIS, DEFAULT_MAX_SLOW_SQLS);
    }

    public RuntimePerformanceTracker(long slowApiThresholdMs,
                                     long slowSqlThresholdMs,
                                     int maxSlowApis,
                                     int maxSlowSqls) {
        this.slowApiThresholdMs = Math.max(0L, slowApiThresholdMs);
        this.slowSqlThresholdMs = Math.max(0L, slowSqlThresholdMs);
        this.maxSlowApis = Math.max(1, maxSlowApis);
        this.maxSlowSqls = Math.max(1, maxSlowSqls);
        this.slowApiRing = new ArrayDeque<>(this.maxSlowApis);
        this.slowSqlRing = new ArrayDeque<>(this.maxSlowSqls);
    }

    /**
     * 记录一次 HTTP API 请求耗时与状态，并在超过慢接口阈值时写入有界环形缓冲区。
     *
     * @param method     HTTP 方法（GET/POST/...）
     * @param path       请求路由或归一化 URI
     * @param status     HTTP 状态码
     * @param durationMs 耗时（毫秒）
     * @param traceId    当前链路 TraceId
     */
    public void recordApi(String method, String path, int status, long durationMs, String traceId) {
        String safeMethod = (method == null || method.isBlank())
                ? "UNKNOWN" : method.trim().toUpperCase(Locale.ROOT);
        String normalizedPath = normalizeEndpointPath(path);
        long safeDuration = Math.max(0L, durationMs);
        boolean isError = status >= 400;
        LocalDateTime now = LocalDateTime.now();

        String bucketKey = safeMethod + " " + normalizedPath;
        EndpointAccumulator acc = endpointStats.get(bucketKey);
        if (acc == null && endpointStats.size() < MAX_ENDPOINT_BUCKETS) {
            acc = endpointStats.computeIfAbsent(bucketKey, k -> new EndpointAccumulator(safeMethod, normalizedPath));
        }
        if (acc != null) {
            acc.record(safeDuration, isError, now);
        }

        if (safeDuration > slowApiThresholdMs) {
            SlowApiRecord record = new SlowApiRecord(
                    safeMethod,
                    normalizedPath,
                    status,
                    safeDuration,
                    traceId == null ? "" : traceId,
                    now);
            apiRingLock.lock();
            try {
                slowApiRing.addFirst(record);
                while (slowApiRing.size() > maxSlowApis) {
                    slowApiRing.removeLast();
                }
            } finally {
                apiRingLock.unlock();
            }
        }
    }

    /**
     * 判断 SQL 执行耗时是否超过慢 SQL 阈值（供拦截器快速短路，避免快查询重复计算 BoundSql）。
     *
     * @param durationMs 执行耗时（毫秒）
     * @return 超过阈值返回 {@code true}
     */
    public boolean isSlowSql(long durationMs) {
        return Math.max(0L, durationMs) > slowSqlThresholdMs;
    }

    /**
     * 记录一次 SQL 语句执行耗时，超过慢 SQL 阈值时写入有界环形缓冲区。
     *
     * @param statementId MyBatis MappedStatement 全限定 ID
     * @param sql         预编译 SQL 模板（仅含 {@code ?} 占位符，不含敏感参数字面量）
     * @param durationMs  执行耗时（毫秒）
     * @param success     是否成功执行
     * @param traceId     当前链路 TraceId
     */
    public void recordSql(String statementId, String sql, long durationMs, boolean success, String traceId) {
        long safeDuration = Math.max(0L, durationMs);
        if (safeDuration <= slowSqlThresholdMs) {
            return;
        }
        SlowSqlRecord record = new SlowSqlRecord(
                statementId == null ? "unknown" : statementId,
                sanitizeSqlPreview(sql),
                safeDuration,
                success,
                traceId == null ? "" : traceId,
                LocalDateTime.now());
        sqlRingLock.lock();
        try {
            slowSqlRing.addFirst(record);
            while (slowSqlRing.size() > maxSlowSqls) {
                slowSqlRing.removeLast();
            }
        } finally {
            sqlRingLock.unlock();
        }
    }

    /**
     * 采集当前节点的慢接口、慢 SQL 与热点接口性能统计只读快照。
     *
     * @return 运行时性能观测快照
     */
    public PerformanceSnapshot snapshot() {
        List<SlowApiRecord> slowApis;
        apiRingLock.lock();
        try {
            slowApis = new ArrayList<>(slowApiRing);
        } finally {
            apiRingLock.unlock();
        }

        List<SlowSqlRecord> slowSqls;
        sqlRingLock.lock();
        try {
            slowSqls = new ArrayList<>(slowSqlRing);
        } finally {
            sqlRingLock.unlock();
        }

        List<EndpointStat> topEndpoints = endpointStats.values().stream()
                .map(EndpointAccumulator::toStat)
                .sorted(Comparator.comparingDouble(EndpointStat::avgDurationMs).reversed()
                        .thenComparing(Comparator.comparingLong(EndpointStat::maxDurationMs).reversed())
                        .thenComparing(Comparator.comparingLong(EndpointStat::count).reversed()))
                .limit(TOP_ENDPOINTS_LIMIT)
                .toList();

        return new PerformanceSnapshot(
                slowApiThresholdMs,
                slowSqlThresholdMs,
                slowApis,
                slowSqls,
                topEndpoints);
    }

    /**
     * 清空内存观测缓冲区与端点统计（主要用于测试与运维重置）。
     */
    public void reset() {
        apiRingLock.lock();
        try {
            slowApiRing.clear();
        } finally {
            apiRingLock.unlock();
        }
        sqlRingLock.lock();
        try {
            slowSqlRing.clear();
        } finally {
            sqlRingLock.unlock();
        }
        endpointStats.clear();
    }

    static String normalizeEndpointPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return "/";
        }
        String trimmed = rawPath.trim();
        int queryIdx = trimmed.indexOf('?');
        if (queryIdx >= 0) {
            trimmed = trimmed.substring(0, queryIdx);
        }
        String noUuid = UUID_SEGMENT.matcher(trimmed).replaceAll("/{id}");
        return NUMERIC_SEGMENT.matcher(noUuid).replaceAll("/{id}");
    }

    static String sanitizeSqlPreview(String rawSql) {
        if (rawSql == null || rawSql.isBlank()) {
            return "";
        }
        String collapsed = WHITESPACE_RUN.matcher(rawSql.trim()).replaceAll(" ");
        if (collapsed.length() <= MAX_SQL_PREVIEW_LENGTH) {
            return collapsed;
        }
        return collapsed.substring(0, MAX_SQL_PREVIEW_LENGTH) + "...";
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static final class EndpointAccumulator {
        private final String method;
        private final String path;
        private final LongAdder count = new LongAdder();
        private final LongAdder totalDurationMs = new LongAdder();
        private final LongAdder errorCount = new LongAdder();
        private final AtomicLong maxDurationMs = new AtomicLong(0L);
        private final AtomicReference<LocalDateTime> lastSeenAt = new AtomicReference<>();

        private EndpointAccumulator(String method, String path) {
            this.method = method;
            this.path = path;
        }

        private void record(long durationMs, boolean isError, LocalDateTime at) {
            count.increment();
            totalDurationMs.add(durationMs);
            if (isError) {
                errorCount.increment();
            }
            maxDurationMs.accumulateAndGet(durationMs, Math::max);
            lastSeenAt.set(at);
        }

        private EndpointStat toStat() {
            long totalCount = count.sum();
            long sumMs = totalDurationMs.sum();
            double avg = totalCount > 0 ? round2((double) sumMs / totalCount) : 0.0;
            return new EndpointStat(
                    method,
                    path,
                    totalCount,
                    avg,
                    maxDurationMs.get(),
                    errorCount.sum(),
                    lastSeenAt.get());
        }
    }

    /**
     * 单条慢 HTTP 请求记录。
     */
    public record SlowApiRecord(
            String method,
            String path,
            int status,
            long durationMs,
            String traceId,
            LocalDateTime recordedAt
    ) {
    }

    /**
     * 单条慢 SQL 执行记录（仅含占位符模板，零敏感参数）。
     */
    public record SlowSqlRecord(
            String statementId,
            String sqlPreview,
            long durationMs,
            boolean success,
            String traceId,
            LocalDateTime recordedAt
    ) {
    }

    /**
     * 单个归一化 API 端点累计性能统计。
     */
    public record EndpointStat(
            String method,
            String path,
            long count,
            double avgDurationMs,
            long maxDurationMs,
            long errorCount,
            LocalDateTime lastSeenAt
    ) {
    }

    /**
     * 运维监控性能观测聚合视图。
     */
    public record PerformanceSnapshot(
            long slowApiThresholdMs,
            long slowSqlThresholdMs,
            List<SlowApiRecord> slowApis,
            List<SlowSqlRecord> slowSqls,
            List<EndpointStat> topEndpoints
    ) {
        public static PerformanceSnapshot empty() {
            return new PerformanceSnapshot(
                    DEFAULT_SLOW_API_THRESHOLD_MS,
                    DEFAULT_SLOW_SQL_THRESHOLD_MS,
                    List.of(),
                    List.of(),
                    List.of());
        }
    }
}
