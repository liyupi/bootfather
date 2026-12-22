package com.bootfather.core.infra.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.infra.domain.InfraJobEntity;
import com.bootfather.core.infra.mapper.InfraJobMapper;
import com.bootfather.core.infra.service.InfraJobService;
import com.bootfather.core.tenant.context.TenantContext;
import jakarta.annotation.PreDestroy;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;

/**
 * 动态数据库驱动的集群安全多租户 Cron 定时任务调度引擎。
 *
 * <p>应用就绪后在租户豁免窗口内装载全部租户的 {@code ACTIVE} 任务并注册 {@link CronTrigger}；
 * 每次 Cron 触发时显式切换至目标任务所属租户上下文执行，防止后台线程跨租户串数。
 * 集群多节点部署下，通过 Redisson {@code RTopic("bf:cluster:job:sync")} 广播变更通知，
 * 节点 A 创建/修改/暂停/恢复/删除任务后，节点 B 立即热重排调度器；Redis 关闭时自动退化为本地调度。</p>
 */
@Component
public class InfraCronJobScheduler {

    /** 集群定时任务热同步 Redis Pub/Sub 通道名。 */
    public static final String CLUSTER_JOB_SYNC_TOPIC = "bf:cluster:job:sync";

    private static final Logger log = LoggerFactory.getLogger(InfraCronJobScheduler.class);

    private final InfraJobMapper jobMapper;
    private final InfraJobService jobService;
    private final boolean schedulerEnabled;
    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider;
    private final String nodeId = UUID.randomUUID().toString();
    private final ThreadPoolTaskScheduler taskScheduler;
    private final Map<Long, ScheduledFuture<?>> activeFutures = new ConcurrentHashMap<>();
    private volatile Integer clusterListenerId;

    /**
     * 单机或单元测试便捷构造器（不启用 Redisson 集群同步）。
     *
     * @param jobMapper        任务定义 Mapper
     * @param jobService       任务执行服务
     * @param schedulerEnabled 是否启用后台 Cron 调度
     */
    public InfraCronJobScheduler(
            InfraJobMapper jobMapper,
            InfraJobService jobService,
            boolean schedulerEnabled) {
        this(jobMapper, jobService, schedulerEnabled, null, null, null);
    }

    public InfraCronJobScheduler(
            InfraJobMapper jobMapper,
            InfraJobService jobService,
            boolean schedulerEnabled,
            ObjectProvider<RedissonClient> redissonProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        this(jobMapper, jobService, schedulerEnabled, redissonProvider, objectMapperProvider, null);
    }

    /**
     * Spring 自动装配构造器，支持可选 Redisson 集群热同步与租户生命周期守卫。
     */
    @Autowired
    public InfraCronJobScheduler(
            InfraJobMapper jobMapper,
            InfraJobService jobService,
            @Value("${bootfather.infra.job.scheduler-enabled:true}") boolean schedulerEnabled,
            ObjectProvider<RedissonClient> redissonProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider) {
        this.jobMapper = jobMapper;
        this.jobService = jobService;
        this.schedulerEnabled = schedulerEnabled;
        this.redissonClient = redissonProvider != null ? redissonProvider.getIfAvailable() : null;
        this.objectMapper = objectMapperProvider != null
                ? objectMapperProvider.getIfAvailable(ObjectMapper::new)
                : new ObjectMapper();
        this.tenantLifecycleProvider = tenantLifecycleProvider;
        this.taskScheduler = new ThreadPoolTaskScheduler();
        this.taskScheduler.setPoolSize(4);
        this.taskScheduler.setThreadNamePrefix("bf-cron-");
        this.taskScheduler.setDaemon(true);
        this.taskScheduler.setWaitForTasksToCompleteOnShutdown(false);
        this.taskScheduler.initialize();
        subscribeClusterSync();
    }

    /**
     * 应用启动就绪后装载全平台所有租户的 {@code ACTIVE} 状态定时任务。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void loadActiveJobsOnStartup() {
        refreshAllEnabledJobs();
    }

    /**
     * 跨越租户隔离屏障全量扫描 {@code bf_infra_job_definition} 中的活跃任务并重建本地调度计划。
     *
     * <p>为何必须使用 {@link TenantContext#executeIgnoringTenant(java.util.function.Supplier)}：
     * 启动线程无 HTTP 请求头，默认租户上下文仅为 {@code 0L}，若不显式忽略租户过滤将漏掉全部 SaaS 租户的定时任务。</p>
     */
    public void refreshAllEnabledJobs() {
        if (!schedulerEnabled) {
            log.info("BootFather dynamic Cron scheduler is disabled via bootfather.infra.job.scheduler-enabled=false");
            return;
        }
        try {
            List<InfraJobEntity> activeJobs = TenantContext.executeIgnoringTenant(() -> jobMapper.selectList(
                    new LambdaQueryWrapper<InfraJobEntity>().eq(InfraJobEntity::getStatus, "ACTIVE")));
            Set<Long> liveIds = new HashSet<>();
            for (InfraJobEntity job : activeJobs) {
                if (job != null && job.getId() != null) {
                    liveIds.add(job.getId());
                    syncJob(job);
                }
            }
            for (Long existingId : List.copyOf(activeFutures.keySet())) {
                if (!liveIds.contains(existingId)) {
                    cancelJob(existingId);
                }
            }
            log.info("BootFather dynamic Cron scheduler loaded {} active job(s) across all tenants",
                    activeFutures.size());
        } catch (Exception ex) {
            log.warn("Skipped initial Cron job bootstrap (database may not be initialized yet): {}", ex.getMessage());
        }
    }

    /**
     * 监听本节点任务 CRUD 变更事件：在数据库事务提交后（{@code AFTER_COMMIT}）再更新本节点调度表并向集群其他节点广播热同步指令，
     * 彻底杜绝集群对等节点在事务未提交前反查数据库读到脏状态或缺失行的竞态。
     *
     * @param event 任务变更事件
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onJobChanged(InfraJobChangedEvent event) {
        if (!schedulerEnabled || event == null || event.jobId() == null) {
            return;
        }
        if (event.deleted() || event.entity() == null) {
            cancelJob(event.jobId());
        } else {
            syncJob(event.entity());
        }
        publishClusterSync(event.jobId(), event.deleted());
    }

    /**
     * 按任务最新配置注册、重排或取消其 Cron 调度器。
     *
     * @param job 任务定义实体
     */
    public void syncJob(InfraJobEntity job) {
        if (!schedulerEnabled || job == null || job.getId() == null) {
            return;
        }
        activeFutures.compute(job.getId(), (id, existing) -> {
            if (existing != null) {
                existing.cancel(false);
            }
            if (!"ACTIVE".equalsIgnoreCase(job.getStatus())) {
                return null;
            }
            String rawCron = job.getCronExpression();
            if (rawCron == null || rawCron.isBlank()) {
                log.warn("Skipped scheduling job [id={}, code={}] due to blank cron expression",
                        job.getId(), job.getJobCode());
                return null;
            }
            try {
                CronTrigger trigger = new CronTrigger(rawCron.trim());
                ScheduledFuture<?> future = taskScheduler.schedule(() -> runSafely(job), trigger);
                if (future != null) {
                    log.info("Scheduled dynamic Cron job [id={}, tenant={}, code={}, cron={}]",
                            job.getId(), job.getTenantId(), job.getJobCode(), job.getCronExpression());
                }
                return future;
            } catch (IllegalArgumentException ex) {
                log.warn("Skipped scheduling job [id={}, code={}] due to invalid cron [{}]: {}",
                        job.getId(), job.getJobCode(), job.getCronExpression(), ex.getMessage());
                return null;
            }
        });
    }

    /**
     * 取消并移除指定任务的定时调度句柄。
     *
     * @param jobId 任务主键
     */
    public void cancelJob(Long jobId) {
        if (jobId == null) {
            return;
        }
        ScheduledFuture<?> existing = activeFutures.remove(jobId);
        if (existing != null) {
            existing.cancel(false);
        }
    }

    /**
     * 返回当前正在内存中处于活跃调度状态的 Cron 任务数量。
     *
     * @return 活跃定时任务数
     */
    public int activeScheduledCount() {
        return activeFutures.size();
    }

    /**
     * 优雅释放调度线程池并注销 Redisson 集群同步监听器。
     */
    @PreDestroy
    public void shutdown() {
        if (redissonClient != null && clusterListenerId != null && !redissonClient.isShutdown()) {
            try {
                redissonClient.getTopic(CLUSTER_JOB_SYNC_TOPIC, StringCodec.INSTANCE)
                        .removeListener(clusterListenerId);
            } catch (Exception ignored) {
                // 关闭阶段忽略 Redis 连接释放异常
            }
        }
        activeFutures.values().forEach(f -> f.cancel(false));
        activeFutures.clear();
        taskScheduler.shutdown();
    }

    private void runSafely(InfraJobEntity job) {
        try {
            TenantLifecycleSeam lifecycleSeam = tenantLifecycleProvider != null
                    ? tenantLifecycleProvider.getIfAvailable() : null;
            if (lifecycleSeam != null) {
                lifecycleSeam.assertTenantActive(job.getTenantId());
            }
            TenantContext.executeAsTenant(job.getTenantId(), () -> jobService.executeScheduledJob(job));
        } catch (Exception ex) {
            log.warn("Dynamic Cron job [tenant={}, code={}] execution skipped or failed: {}",
                    job.getTenantId(), job.getJobCode(), ex.getMessage());
        }
    }

    private void subscribeClusterSync() {
        if (!schedulerEnabled || redissonClient == null || redissonClient.isShutdown()) {
            return;
        }
        try {
            RTopic topic = redissonClient.getTopic(CLUSTER_JOB_SYNC_TOPIC, StringCodec.INSTANCE);
            this.clusterListenerId = topic.addListener(String.class, (channel, payload) -> handleClusterSync(payload));
        } catch (Exception ex) {
            log.warn("Failed to subscribe Redisson cluster job sync topic [{}], falling back to local mode: {}",
                    CLUSTER_JOB_SYNC_TOPIC, ex.getMessage());
        }
    }

    private void publishClusterSync(Long jobId, boolean deleted) {
        if (redissonClient == null || redissonClient.isShutdown()) {
            return;
        }
        try {
            String payload = objectMapper.writeValueAsString(new JobSyncSignal(nodeId, jobId, deleted));
            redissonClient.getTopic(CLUSTER_JOB_SYNC_TOPIC, StringCodec.INSTANCE).publish(payload);
        } catch (Exception ex) {
            log.warn("Failed to publish cluster job sync signal [jobId={}]: {}", jobId, ex.getMessage());
        }
    }

    void handleClusterSync(String payload) {
        if (!schedulerEnabled || payload == null || payload.isBlank()) {
            return;
        }
        try {
            JobSyncSignal signal = objectMapper.readValue(payload, JobSyncSignal.class);
            if (signal == null || signal.jobId() == null || nodeId.equals(signal.sourceNodeId())) {
                return;
            }
            if (signal.deleted()) {
                cancelJob(signal.jobId());
                return;
            }
            InfraJobEntity latest = TenantContext.executeIgnoringTenant(() -> jobMapper.selectById(signal.jobId()));
            if (latest == null || !"ACTIVE".equalsIgnoreCase(latest.getStatus())) {
                cancelJob(signal.jobId());
            } else {
                syncJob(latest);
            }
        } catch (Exception ex) {
            log.warn("Ignored malformed cluster job sync payload: {}", ex.getMessage());
        }
    }

    /**
     * 集群节点间定时任务变更同步信号载荷（JSON 序列化，零 JDK 原生反序列化风险）。
     *
     * @param sourceNodeId 发起变更的节点标识（用于忽略自身回环消息）
     * @param jobId        变更任务主键
     * @param deleted      是否为删除事件
     */
    public record JobSyncSignal(String sourceNodeId, Long jobId, boolean deleted) {
    }
}
