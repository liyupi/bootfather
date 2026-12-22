package com.bootfather.core.infra.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.lock.DistributedLockService;
import com.bootfather.core.infra.domain.InfraJobEntity;
import com.bootfather.core.infra.domain.InfraJobExecutionEntity;
import com.bootfather.core.infra.job.InfraJobChangedEvent;
import com.bootfather.core.infra.job.JobHandlerSeam;
import com.bootfather.core.infra.mapper.InfraJobExecutionMapper;
import com.bootfather.core.infra.mapper.InfraJobMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 集群安全定时任务管理、Cron 合法性校验与执行记录服务。
 *
 * <p>同时服务于 REST 手动触发（{@link #triggerNow(Long)}）与后台真实 Cron 调度器
 * （{@link #executeScheduledJob(InfraJobEntity)}）。每次执行均通过 {@link DistributedLockService}
 * 抢占任务级互斥锁，并在 Cron 触发路径叠加秒级时间槽原子占位（防止多副本集群对短耗时任务重复执行 N 次），
 * 将耗时、触发来源与输出摘要持久化至 {@code bf_infra_job_execution}。</p>
 */
@Service
public class InfraJobService {

    private final InfraJobMapper jobMapper;
    private final InfraJobExecutionMapper executionMapper;
    private final DistributedLockService distributedLockService;
    private final Map<String, JobHandlerSeam> handlerRegistry;
    private final ApplicationEventPublisher eventPublisher;
    private final MultiLevelCacheService cacheService;

    public InfraJobService(InfraJobMapper jobMapper,
                           InfraJobExecutionMapper executionMapper,
                           DistributedLockService distributedLockService,
                           List<JobHandlerSeam> handlers,
                           ObjectProvider<ApplicationEventPublisher> eventPublisherProvider) {
        this(jobMapper, executionMapper, distributedLockService, handlers, eventPublisherProvider, null);
    }

    @Autowired
    public InfraJobService(InfraJobMapper jobMapper,
                           InfraJobExecutionMapper executionMapper,
                           DistributedLockService distributedLockService,
                           List<JobHandlerSeam> handlers,
                           ObjectProvider<ApplicationEventPublisher> eventPublisherProvider,
                           ObjectProvider<MultiLevelCacheService> cacheServiceProvider) {
        this.jobMapper = jobMapper;
        this.executionMapper = executionMapper;
        this.distributedLockService = distributedLockService;
        this.handlerRegistry = handlers.stream()
                .collect(Collectors.toMap(JobHandlerSeam::handlerCode, Function.identity(), (a, b) -> b));
        this.eventPublisher = eventPublisherProvider != null ? eventPublisherProvider.getIfAvailable() : null;
        this.cacheService = cacheServiceProvider != null ? cacheServiceProvider.getIfAvailable() : null;
    }

    public List<JobSummary> listJobs() {
        return jobMapper.selectList(new LambdaQueryWrapper<InfraJobEntity>().orderByAsc(InfraJobEntity::getId))
                .stream()
                .map(this::toJobSummary)
                .toList();
    }

    /**
     * 查询所有已向 Spring 容器注册的任务处理器编码（供控制台下拉选择，免手填出错）。
     *
     * @return 已排序的处理器编码列表
     */
    public List<String> listRegisteredHandlers() {
        return handlerRegistry.keySet().stream().sorted().toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public JobSummary createJob(SaveJobCommand command) {
        String jobCode = command.jobCode().trim();
        Long dup = jobMapper.selectCount(new LambdaQueryWrapper<InfraJobEntity>()
                .eq(InfraJobEntity::getJobCode, jobCode));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "任务编码已存在: " + jobCode);
        }
        String handlerCode = command.handlerCode().trim();
        if (!handlerRegistry.containsKey(handlerCode)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "未注册的任务处理器: " + handlerCode);
        }
        String cron = validateCronExpression(command.cronExpression());

        InfraJobEntity entity = new InfraJobEntity();
        entity.setJobCode(jobCode);
        entity.setJobName(command.jobName().trim());
        entity.setHandlerCode(handlerCode);
        entity.setCronExpression(cron);
        entity.setJobParams(command.jobParams() == null ? "" : command.jobParams().trim());
        entity.setStatus(normalizeStatus(command.status()));
        jobMapper.insert(entity);
        publishJobChanged(entity.getId(), false, entity);
        return toJobSummary(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public JobSummary updateJob(Long id, SaveJobCommand command) {
        InfraJobEntity entity = jobMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "定时任务不存在: " + id);
        }
        entity.setJobName(command.jobName().trim());
        if (command.handlerCode() != null && !command.handlerCode().isBlank()) {
            String handlerCode = command.handlerCode().trim();
            if (!handlerRegistry.containsKey(handlerCode)) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "未注册的任务处理器: " + handlerCode);
            }
            entity.setHandlerCode(handlerCode);
        }
        if (command.cronExpression() != null && !command.cronExpression().isBlank()) {
            entity.setCronExpression(validateCronExpression(command.cronExpression()));
        }
        if (command.jobParams() != null) {
            entity.setJobParams(command.jobParams().trim());
        }
        if (command.status() != null && !command.status().isBlank()) {
            entity.setStatus(normalizeStatus(command.status()));
        }
        jobMapper.updateById(entity);
        publishJobChanged(entity.getId(), false, entity);
        return toJobSummary(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteJob(Long id) {
        InfraJobEntity entity = jobMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "定时任务不存在: " + id);
        }
        jobMapper.deleteById(id);
        publishJobChanged(id, true, null);
    }

    /**
     * 暂停指定定时任务并立即从集群调度器卸载其 Cron 触发句柄。
     *
     * @param id 任务主键
     * @return 更新后的任务摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public JobSummary pauseJob(Long id) {
        InfraJobEntity entity = jobMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "定时任务不存在: " + id);
        }
        entity.setStatus("PAUSED");
        jobMapper.updateById(entity);
        publishJobChanged(entity.getId(), false, entity);
        return toJobSummary(entity);
    }

    /**
     * 恢复指定定时任务并立即在集群调度器重新注册其 Cron 触发计划。
     *
     * @param id 任务主键
     * @return 更新后的任务摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public JobSummary resumeJob(Long id) {
        InfraJobEntity entity = jobMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "定时任务不存在: " + id);
        }
        validateCronExpression(entity.getCronExpression());
        entity.setStatus("ACTIVE");
        jobMapper.updateById(entity);
        publishJobChanged(entity.getId(), false, entity);
        return toJobSummary(entity);
    }

    /**
     * 预演指定 Cron 表达式未来连续 N 次的计划触发时间点。
     *
     * @param expression 6 字段 Spring/Quartz Cron 表达式
     * @param count      预演次数（自动限幅 1..20）
     * @return 未来触发时间戳列表
     */
    public List<LocalDateTime> previewCron(String expression, int count) {
        String validCron = validateCronExpression(expression);
        int safeCount = Math.min(20, Math.max(1, count));
        CronExpression cron = CronExpression.parse(validCron);
        List<LocalDateTime> fireTimes = new ArrayList<>(safeCount);
        LocalDateTime cursor = LocalDateTime.now();
        for (int i = 0; i < safeCount; i++) {
            LocalDateTime next = cron.next(cursor);
            if (next == null) {
                break;
            }
            fireTimes.add(next);
            cursor = next;
        }
        return fireTimes;
    }

    /**
     * 清理指定定时任务的历史执行流水记录。
     *
     * @param jobId 任务主键
     * @return 本次清理的记录条数
     */
    @Transactional(rollbackFor = Exception.class)
    public int clearExecutions(Long jobId) {
        InfraJobEntity entity = jobMapper.selectById(jobId);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "定时任务不存在: " + jobId);
        }
        return executionMapper.delete(new LambdaQueryWrapper<InfraJobExecutionEntity>()
                .eq(InfraJobExecutionEntity::getJobId, jobId));
    }

    /**
     * 在分布式锁保护下立即触发一次目标任务，并持久化执行日志。
     *
     * @param jobId 任务主键
     * @return 本次执行记录摘要
     */
    public JobExecutionSummary triggerNow(Long jobId) {
        InfraJobEntity job = jobMapper.selectById(jobId);
        if (job == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "定时任务不存在: " + jobId);
        }
        return executeJobInternal(job, "MANUAL");
    }

    /**
     * 供后台动态 Cron 调度器调用的集群安全执行入口。
     *
     * @param job 任务定义快照
     * @return 本次执行记录摘要
     */
    public JobExecutionSummary executeScheduledJob(InfraJobEntity job) {
        return executeJobInternal(job, "CRON");
    }

    private JobExecutionSummary executeJobInternal(InfraJobEntity job, String triggerSource) {
        JobHandlerSeam handler = handlerRegistry.get(job.getHandlerCode());
        if (handler == null) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "未找到已注册的任务处理器: " + job.getHandlerCode());
        }

        long tenantId = job.getTenantId() == null ? 0L : job.getTenantId();
        boolean isCron = "CRON".equals(triggerSource);
        if (isCron && cacheService != null) {
            // 多副本集群下各节点在同一触发秒同时唤醒：按秒级时间槽原子占位，未抢到槽位的副本直接静默跳过，
            // 避免短耗时任务（如 2ms）在锁释放后被其余等待中的副本重复执行 N 次。
            String slotKey = "infra:job:slot:" + tenantId + ":" + job.getJobCode() + ":" + Instant.now().getEpochSecond();
            if (!cacheService.setIfAbsent(slotKey, "1", Duration.ofSeconds(2))) {
                return null;
            }
        }

        String lockKey = "infra:job:" + tenantId + ":" + job.getJobCode();
        Duration waitTime = isCron ? Duration.ZERO : Duration.ofSeconds(3);
        return distributedLockService.executeWithLock(lockKey, waitTime, Duration.ofSeconds(60), () -> {
            long startNanos = System.nanoTime();
            String status = "SUCCESS";
            String output;
            try {
                output = "[" + triggerSource + "] " + handler.execute(job.getJobParams());
            } catch (Exception ex) {
                status = "FAILED";
                output = "[" + triggerSource + "] " + ex.getClass().getSimpleName() + ": " + ex.getMessage();
            }
            long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);

            InfraJobExecutionEntity exec = new InfraJobExecutionEntity();
            exec.setTenantId(job.getTenantId() == null ? 0L : job.getTenantId());
            exec.setJobId(job.getId());
            exec.setJobCode(job.getJobCode());
            exec.setStatus(status);
            exec.setDurationMs(durationMs);
            exec.setOutputMessage(truncate(output, 1000));
            exec.setExecutedAt(LocalDateTime.now());
            executionMapper.insert(exec);
            return toExecutionSummary(exec);
        });
    }

    public List<JobExecutionSummary> listExecutions(Long jobId, int limit) {
        int safeLimit = Math.min(200, Math.max(1, limit));
        return executionMapper.selectList(new LambdaQueryWrapper<InfraJobExecutionEntity>()
                        .eq(InfraJobExecutionEntity::getJobId, jobId)
                        .orderByDesc(InfraJobExecutionEntity::getExecutedAt, InfraJobExecutionEntity::getId)
                        .last("LIMIT " + safeLimit))
                .stream()
                .map(this::toExecutionSummary)
                .toList();
    }

    /**
     * 校验 6 字段 Spring/Quartz 兼容 Cron 表达式（支持 {@code ?} 占位符），非法时直接抛出参数错误。
     *
     * @param rawCron 原始 Cron 字符串
     * @return 规整后的 Cron 字符串
     */
    public static String validateCronExpression(String rawCron) {
        if (rawCron == null || rawCron.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "Cron 表达式不能为空");
        }
        String trimmed = rawCron.trim();
        try {
            CronExpression.parse(trimmed);
            return trimmed;
        } catch (IllegalArgumentException ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法 Cron 表达式（需符合 6 字段 Spring/Quartz 语法，如 0 0/30 * * * ?）: " + ex.getMessage());
        }
    }

    /**
     * 计算指定 Cron 表达式的下一次触发时间（仅 {@code ACTIVE} 状态返回非空值）。
     *
     * @param cronExpression Cron 表达式
     * @param status         任务状态
     * @return 下次触发时间
     */
    public static LocalDateTime computeNextFireTime(String cronExpression, String status) {
        if (!"ACTIVE".equalsIgnoreCase(status) || cronExpression == null || cronExpression.isBlank()) {
            return null;
        }
        try {
            return CronExpression.parse(cronExpression.trim()).next(LocalDateTime.now());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private void publishJobChanged(Long jobId, boolean deleted, InfraJobEntity entity) {
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new InfraJobChangedEvent(jobId, deleted, entity));
        }
    }

    private JobSummary toJobSummary(InfraJobEntity e) {
        return new JobSummary(
                e.getId(), e.getJobCode(), e.getJobName(), e.getHandlerCode(),
                e.getCronExpression(), e.getJobParams(), e.getStatus(),
                computeNextFireTime(e.getCronExpression(), e.getStatus()),
                e.getCreatedAt());
    }

    private JobExecutionSummary toExecutionSummary(InfraJobExecutionEntity e) {
        return new JobExecutionSummary(
                e.getId(), e.getJobId(), e.getJobCode(), e.getStatus(),
                e.getDurationMs(), e.getOutputMessage(), e.getExecutedAt());
    }

    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(normalized) && !"PAUSED".equals(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法任务状态（仅支持 ACTIVE / PAUSED）: " + status);
        }
        return normalized;
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    public record JobSummary(
            Long id,
            String jobCode,
            String jobName,
            String handlerCode,
            String cronExpression,
            String jobParams,
            String status,
            LocalDateTime nextFireTime,
            LocalDateTime createdAt
    ) {
    }

    public record JobExecutionSummary(
            Long id,
            Long jobId,
            String jobCode,
            String status,
            Long durationMs,
            String outputMessage,
            LocalDateTime executedAt
    ) {
    }

    public record SaveJobCommand(
            String jobCode,
            String jobName,
            String handlerCode,
            String cronExpression,
            String jobParams,
            String status
    ) {
    }
}
