package com.bootfather.core.infra.service;

import com.bootfather.core.auth.service.AuthService;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.config.TelemetryProperties;
import com.bootfather.core.framework.monitor.RuntimePerformanceTracker;
import com.bootfather.core.framework.persistence.DatabaseDialectDetector;
import com.bootfather.core.infra.job.InfraCronJobScheduler;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.io.File;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.OperatingSystemMXBean;
import java.lang.management.RuntimeMXBean;
import java.lang.management.ThreadMXBean;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.sql.DataSource;
import org.redisson.api.RedissonClient;
import org.redisson.api.redisnode.RedisNode;
import org.redisson.api.redisnode.RedisNodes;
import org.redisson.api.redisnode.RedisSingle;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 平台实时运维指标采集服务（JVM 堆内存 / 虚拟线程 / 宿主 CPU 与磁盘 / HikariCP 连接池 / Redis INFO / 在线会话）。
 *
 * <p>严格遵循零静默遥测原则：所有指标仅响应管理员主动查询并停留在企业内网控制台，绝不外发。</p>
 */
@Service
public class InfraMonitorService {

    private static final double BYTES_PER_MB = 1024.0 * 1024.0;
    private static final double BYTES_PER_GB = 1024.0 * 1024.0 * 1024.0;

    private final MultiLevelCacheService cacheService;
    private final DatabaseDialectDetector dialectDetector;
    private final TelemetryProperties telemetryProperties;
    private final ObjectProvider<InfraCronJobScheduler> cronSchedulerProvider;
    private final ObjectProvider<RedissonClient> redissonClientProvider;
    private final ObjectProvider<DataSource> dataSourceProvider;
    private final ObjectProvider<AuthService> authServiceProvider;
    private final ObjectProvider<RuntimePerformanceTracker> performanceTrackerProvider;

    /**
     * 单元测试便捷构造器（兼容既有测试）。
     *
     * @param cacheService          多级缓存服务
     * @param dialectDetector       数据库方言探测器
     * @param telemetryProperties   遥测配置
     * @param cronSchedulerProvider 定时调度器提供器
     */
    public InfraMonitorService(
            MultiLevelCacheService cacheService,
            DatabaseDialectDetector dialectDetector,
            TelemetryProperties telemetryProperties,
            ObjectProvider<InfraCronJobScheduler> cronSchedulerProvider) {
        this(cacheService, dialectDetector, telemetryProperties, cronSchedulerProvider, null, null, null, null);
    }

    /**
     * 单元测试便捷 7 参数构造器（兼容既有 Wave 1B 测试）。
     */
    public InfraMonitorService(
            MultiLevelCacheService cacheService,
            DatabaseDialectDetector dialectDetector,
            TelemetryProperties telemetryProperties,
            ObjectProvider<InfraCronJobScheduler> cronSchedulerProvider,
            ObjectProvider<RedissonClient> redissonClientProvider,
            ObjectProvider<DataSource> dataSourceProvider,
            ObjectProvider<AuthService> authServiceProvider) {
        this(cacheService, dialectDetector, telemetryProperties, cronSchedulerProvider,
                redissonClientProvider, dataSourceProvider, authServiceProvider, null);
    }

    /**
     * Spring 自动装配全量构造器。
     *
     * @param cacheService               多级缓存服务
     * @param dialectDetector            数据库方言探测器
     * @param telemetryProperties        遥测配置
     * @param cronSchedulerProvider      定时调度器提供器
     * @param redissonClientProvider     可选 Redisson 客户端提供器
     * @param dataSourceProvider         可选数据源提供器（用于采集 HikariCP 连接池实时状态）
     * @param authServiceProvider        可选认证会话服务提供器
     * @param performanceTrackerProvider 可选运行时慢接口与慢 SQL 追踪器提供器
     */
    @Autowired
    public InfraMonitorService(
            MultiLevelCacheService cacheService,
            DatabaseDialectDetector dialectDetector,
            TelemetryProperties telemetryProperties,
            ObjectProvider<InfraCronJobScheduler> cronSchedulerProvider,
            ObjectProvider<RedissonClient> redissonClientProvider,
            ObjectProvider<DataSource> dataSourceProvider,
            ObjectProvider<AuthService> authServiceProvider,
            ObjectProvider<RuntimePerformanceTracker> performanceTrackerProvider) {
        this.cacheService = cacheService;
        this.dialectDetector = dialectDetector;
        this.telemetryProperties = telemetryProperties;
        this.cronSchedulerProvider = cronSchedulerProvider;
        this.redissonClientProvider = redissonClientProvider;
        this.dataSourceProvider = dataSourceProvider;
        this.authServiceProvider = authServiceProvider;
        this.performanceTrackerProvider = performanceTrackerProvider;
    }

    /**
     * 采集当前节点实时服务器、JVM、HikariCP 连接池与 Redis 运行时指标快照。
     *
     * @return 服务器运维指标视图
     */
    public ServerMetricsView getServerMetrics() {
        RuntimeMXBean runtimeBean = ManagementFactory.getRuntimeMXBean();
        MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
        OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();
        ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();

        MemoryUsage heap = memoryBean.getHeapMemoryUsage();
        MemoryUsage nonHeap = memoryBean.getNonHeapMemoryUsage();
        double heapUsedMb = round2(heap.getUsed() / BYTES_PER_MB);
        long rawHeapMax = heap.getMax() > 0 ? heap.getMax() : Runtime.getRuntime().maxMemory();
        double heapMaxMb = round2(rawHeapMax / BYTES_PER_MB);
        double heapUsagePercent = rawHeapMax > 0 ? round2((heap.getUsed() * 100.0) / rawHeapMax) : 0.0;
        double nonHeapUsedMb = round2(Math.max(0L, nonHeap.getUsed()) / BYTES_PER_MB);

        long gcCount = 0L;
        long gcTimeMs = 0L;
        List<GarbageCollectorMXBean> gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
        for (GarbageCollectorMXBean gc : gcBeans) {
            if (gc.getCollectionCount() > 0) {
                gcCount += gc.getCollectionCount();
            }
            if (gc.getCollectionTime() > 0) {
                gcTimeMs += gc.getCollectionTime();
            }
        }

        File root = new File(".");
        long totalDisk = root.getTotalSpace();
        long freeDisk = root.getUsableSpace();
        long usedDisk = Math.max(0L, totalDisk - freeDisk);
        double diskTotalGb = round2(totalDisk / BYTES_PER_GB);
        double diskFreeGb = round2(freeDisk / BYTES_PER_GB);
        double diskUsagePercent = totalDisk > 0 ? round2((usedDisk * 100.0) / totalDisk) : 0.0;

        InfraCronJobScheduler scheduler = cronSchedulerProvider != null
                ? cronSchedulerProvider.getIfAvailable() : null;

        return new ServerMetricsView(
                System.getProperty("java.vm.name", "OpenJDK"),
                System.getProperty("java.version", "21"),
                System.getProperty("java.vendor", "Unknown"),
                Math.max(0L, runtimeBean.getUptime() / 1000L),
                Instant.ofEpochMilli(runtimeBean.getStartTime()).toString(),
                heapUsedMb,
                heapMaxMb,
                heapUsagePercent,
                nonHeapUsedMb,
                threadBean.getThreadCount(),
                threadBean.getDaemonThreadCount(),
                Runtime.version().feature() >= 21,
                gcCount,
                gcTimeMs,
                osBean.getName(),
                osBean.getArch(),
                osBean.getVersion(),
                osBean.getAvailableProcessors(),
                round2(Math.max(0.0, osBean.getSystemLoadAverage())),
                diskTotalGb,
                diskFreeGb,
                diskUsagePercent,
                dialectDetector.getActiveVendor().name(),
                dialectDetector.getActiveVendor().supportsNativePgVector(),
                !telemetryProperties.isEnabled(),
                scheduler != null ? scheduler.activeScheduledCount() : 0,
                getDatasourceMetrics(),
                getRedisInfo()
        );
    }

    /**
     * 采集真实 HikariCP 数据源连接池运行时指标（非 HikariCP 或未初始化时返回安全降级快照）。
     *
     * @return HikariCP 连接池实时状态
     */
    public DatasourcePoolMetrics getDatasourceMetrics() {
        DataSource dataSource = dataSourceProvider != null ? dataSourceProvider.getIfAvailable() : null;
        if (dataSource == null) {
            return DatasourcePoolMetrics.unavailable();
        }
        HikariDataSource hikari = unwrapHikariDataSource(dataSource);
        if (hikari == null) {
            return DatasourcePoolMetrics.unavailable();
        }
        String poolName = hikari.getPoolName() != null ? hikari.getPoolName() : "HikariPool";
        int maxPoolSize = hikari.getMaximumPoolSize();
        HikariPoolMXBean poolBean = hikari.getHikariPoolMXBean();
        if (poolBean == null) {
            return new DatasourcePoolMetrics(poolName, true, 0, 0, 0, 0, maxPoolSize);
        }
        return new DatasourcePoolMetrics(
                poolName,
                true,
                poolBean.getActiveConnections(),
                poolBean.getIdleConnections(),
                poolBean.getTotalConnections(),
                poolBean.getThreadsAwaitingConnection(),
                maxPoolSize
        );
    }

    /**
     * 通过 Redisson {@link RedisNodes} 实时采集 Redis 服务端 {@code INFO} 关键运维指标；
     * 若 Redis 未启用或离线则安全降级返回 {@code connected=false}，绝不抛异常阻断监控面板。
     *
     * @return Redis 运行时指标快照
     */
    public RedisServerInfo getRedisInfo() {
        RedissonClient client = redissonClientProvider != null ? redissonClientProvider.getIfAvailable() : null;
        if (client == null || client.isShutdown()) {
            return RedisServerInfo.unavailable();
        }
        Map<String, String> info = fetchRedisInfoMap(client);
        if (info == null || info.isEmpty()) {
            return RedisServerInfo.unavailable();
        }
        String version = info.getOrDefault("redis_version", "unknown");
        String mode = info.getOrDefault("redis_mode", "standalone");
        String usedMemoryHuman = info.getOrDefault("used_memory_human", "0B");
        long usedMemoryBytes = parseLongSafe(info.get("used_memory"), 0L);
        int connectedClients = (int) parseLongSafe(info.get("connected_clients"), 0L);
        long uptimeSeconds = parseLongSafe(info.get("uptime_in_seconds"), 0L);
        long keyspaceHits = parseLongSafe(info.get("keyspace_hits"), 0L);
        long keyspaceMisses = parseLongSafe(info.get("keyspace_misses"), 0L);
        long totalLookups = keyspaceHits + keyspaceMisses;
        double hitRatePercent = totalLookups > 0 ? round2((keyspaceHits * 100.0) / totalLookups) : 0.0;
        return new RedisServerInfo(
                true,
                version,
                mode,
                usedMemoryHuman,
                usedMemoryBytes,
                connectedClients,
                uptimeSeconds,
                keyspaceHits,
                keyspaceMisses,
                hitRatePercent
        );
    }

    /**
     * 查询当前活跃在线会话列表，支持按用户名、显示昵称、终端类型或用户 ID 关键词过滤。
     *
     * @param keyword 可选过滤关键词
     * @return 匹配的在线会话列表
     */
    public List<AuthService.OnlineSessionSummary> listOnlineSessions(String keyword) {
        AuthService authService = authServiceProvider != null ? authServiceProvider.getIfAvailable() : null;
        if (authService == null) {
            return List.of();
        }
        List<AuthService.OnlineSessionSummary> all = authService.listOnlineSessions();
        if (keyword == null || keyword.isBlank()) {
            return all;
        }
        String kw = keyword.trim().toLowerCase(Locale.ROOT);
        return all.stream()
                .filter(s -> containsIgnoreCase(s.username(), kw)
                        || containsIgnoreCase(s.displayName(), kw)
                        || containsIgnoreCase(s.deviceType(), kw)
                        || (s.userId() != null && String.valueOf(s.userId()).contains(kw)))
                .toList();
    }

    /**
     * 采集 L1 本地 Caffeine 与 L2 Redisson 多级缓存实时命中率与键规模。
     *
     * @return 多级缓存统计快照
     */
    public MultiLevelCacheService.CacheRuntimeStats getCacheMetrics() {
        return cacheService.snapshotStats();
    }

    /**
     * 采集当前节点实时慢接口、慢 SQL 环形缓冲区与热点端点延迟统计快照。
     *
     * @return 运行时性能观测快照
     */
    public RuntimePerformanceTracker.PerformanceSnapshot getPerformanceMetrics() {
        RuntimePerformanceTracker tracker = performanceTrackerProvider != null
                ? performanceTrackerProvider.getIfAvailable() : null;
        return tracker != null ? tracker.snapshot() : RuntimePerformanceTracker.PerformanceSnapshot.empty();
    }

    /**
     * 清空本节点 L1 本地堆内缓存。
     */
    public void clearLocalL1Cache() {
        cacheService.clearL1();
    }

    private Map<String, String> fetchRedisInfoMap(RedissonClient client) {
        try {
            RedisSingle single = client.getRedisNodes(RedisNodes.SINGLE);
            if (single != null && single.getInstance() != null) {
                return single.getInstance().info(RedisNode.InfoSection.ALL);
            }
        } catch (Exception ignored) {
            // 非单机拓扑时尝试主从拓扑
        }
        try {
            var masterSlave = client.getRedisNodes(RedisNodes.MASTER_SLAVE);
            if (masterSlave != null && masterSlave.getMaster() != null) {
                return masterSlave.getMaster().info(RedisNode.InfoSection.ALL);
            }
        } catch (Exception ignored) {
            // 离线或集群受限时安全降级
        }
        return Map.of();
    }

    private HikariDataSource unwrapHikariDataSource(DataSource dataSource) {
        if (dataSource instanceof HikariDataSource hikari) {
            return hikari;
        }
        try {
            if (dataSource.isWrapperFor(HikariDataSource.class)) {
                return dataSource.unwrap(HikariDataSource.class);
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private boolean containsIgnoreCase(String value, String lowerKeyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    private long parseLongSafe(String raw, long fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    /**
     * HikariCP 数据库连接池运行时状态指标。
     */
    public record DatasourcePoolMetrics(
            String poolName,
            boolean available,
            int activeConnections,
            int idleConnections,
            int totalConnections,
            int threadsAwaitingConnection,
            int maxPoolSize
    ) {
        public static DatasourcePoolMetrics unavailable() {
            return new DatasourcePoolMetrics("N/A", false, 0, 0, 0, 0, 0);
        }
    }

    /**
     * Redis 服务端 {@code INFO} 关键运维指标视图。
     */
    public record RedisServerInfo(
            boolean connected,
            String version,
            String mode,
            String usedMemoryHuman,
            long usedMemoryBytes,
            int connectedClients,
            long uptimeSeconds,
            long keyspaceHits,
            long keyspaceMisses,
            double hitRatePercent
    ) {
        public static RedisServerInfo unavailable() {
            return new RedisServerInfo(false, "N/A", "offline", "0B", 0L, 0, 0L, 0L, 0L, 0.0);
        }
    }

    /**
     * 服务器、JVM、虚拟线程、HikariCP 连接池、Redis INFO 与平台状态综合指标视图。
     */
    public record ServerMetricsView(
            String jvmName,
            String jvmVersion,
            String jvmVendor,
            long uptimeSeconds,
            String startedAt,
            double heapUsedMb,
            double heapMaxMb,
            double heapUsagePercent,
            double nonHeapUsedMb,
            int threadCount,
            int daemonThreadCount,
            boolean virtualThreadsReady,
            long gcCollectionCount,
            long gcCollectionTimeMs,
            String osName,
            String osArch,
            String osVersion,
            int availableProcessors,
            double systemLoadAverage,
            double diskTotalGb,
            double diskFreeGb,
            double diskUsagePercent,
            String databaseVendor,
            boolean nativePgVector,
            boolean zeroTelemetryActive,
            int activeCronJobs,
            DatasourcePoolMetrics datasourcePool,
            RedisServerInfo redisInfo
    ) {
    }
}
