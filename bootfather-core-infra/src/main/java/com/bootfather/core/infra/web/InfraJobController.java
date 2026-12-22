package com.bootfather.core.infra.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.web.guard.OperationLog;
import com.bootfather.core.framework.web.guard.RepeatSubmit;
import com.bootfather.core.infra.service.InfraJobService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 集群安全定时任务配置与手动触发 REST 接口。
 */
@Tag(name = "Infra Jobs", description = "分布式锁定时任务定义、手动触发与执行历史")
@RestController
@RequestMapping("/api/v1/infra/jobs")
public class InfraJobController {

    private final InfraJobService jobService;

    public InfraJobController(InfraJobService jobService) {
        this.jobService = jobService;
    }

    @Operation(summary = "查询当前租户定时任务列表")
    @SaCheckPermission("infra:job:read")
    @GetMapping
    public ApiResponse<List<InfraJobService.JobSummary>> listJobs() {
        return ApiResponse.ok(jobService.listJobs());
    }

    @Operation(summary = "查询平台已注册的定时任务处理器编码列表")
    @SaCheckPermission("infra:job:read")
    @GetMapping("/handlers")
    public ApiResponse<List<String>> listHandlers() {
        return ApiResponse.ok(jobService.listRegisteredHandlers());
    }

    @Operation(summary = "预演指定 Cron 表达式未来 N 次执行时间点")
    @SaCheckPermission("infra:job:read")
    @GetMapping("/preview-cron")
    public ApiResponse<List<LocalDateTime>> previewCron(
            @RequestParam String expression,
            @RequestParam(defaultValue = "5") int count) {
        return ApiResponse.ok(jobService.previewCron(expression, count));
    }

    @Operation(summary = "创建定时任务定义并实时生效 Cron 调度")
    @SaCheckPermission("infra:job:write")
    @RepeatSubmit(intervalMs = 2000L)
    @OperationLog(module = "INFRA_JOB", action = "CREATE_JOB", description = "创建定时任务")
    @PostMapping
    public ApiResponse<InfraJobService.JobSummary> createJob(@Valid @RequestBody CreateJobRequest request) {
        return ApiResponse.ok(jobService.createJob(new InfraJobService.SaveJobCommand(
                request.jobCode(), request.jobName(), request.handlerCode(),
                request.cronExpression(), request.jobParams(), request.status())));
    }

    @Operation(summary = "更新定时任务定义并实时热更新 Cron 调度")
    @SaCheckPermission("infra:job:write")
    @OperationLog(module = "INFRA_JOB", action = "UPDATE_JOB", description = "更新定时任务")
    @PutMapping("/{id}")
    public ApiResponse<InfraJobService.JobSummary> updateJob(
            @PathVariable Long id,
            @Valid @RequestBody UpdateJobRequest request) {
        return ApiResponse.ok(jobService.updateJob(id, new InfraJobService.SaveJobCommand(
                request.jobCode(), request.jobName(), request.handlerCode(),
                request.cronExpression(), request.jobParams(), request.status())));
    }

    @Operation(summary = "逻辑删除定时任务定义并取消调度")
    @SaCheckPermission("infra:job:write")
    @OperationLog(module = "INFRA_JOB", action = "DELETE_JOB", description = "删除定时任务")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteJob(@PathVariable Long id) {
        jobService.deleteJob(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "暂停定时任务并实时取消集群 Cron 调度")
    @SaCheckPermission("infra:job:write")
    @OperationLog(module = "INFRA_JOB", action = "PAUSE_JOB", description = "暂停定时任务")
    @PostMapping("/{id}/pause")
    public ApiResponse<InfraJobService.JobSummary> pauseJob(@PathVariable Long id) {
        return ApiResponse.ok(jobService.pauseJob(id));
    }

    @Operation(summary = "恢复定时任务并实时生效集群 Cron 调度")
    @SaCheckPermission("infra:job:write")
    @OperationLog(module = "INFRA_JOB", action = "RESUME_JOB", description = "恢复定时任务")
    @PostMapping("/{id}/resume")
    public ApiResponse<InfraJobService.JobSummary> resumeJob(@PathVariable Long id) {
        return ApiResponse.ok(jobService.resumeJob(id));
    }

    @Operation(summary = "立即在分布式锁保护下手动触发一次任务")
    @SaCheckPermission("infra:job:write")
    @RepeatSubmit(intervalMs = 1500L)
    @OperationLog(module = "INFRA_JOB", action = "TRIGGER_JOB", description = "手动触发定时任务")
    @PostMapping("/{id}/trigger")
    public ApiResponse<InfraJobService.JobExecutionSummary> triggerNow(@PathVariable Long id) {
        return ApiResponse.ok(jobService.triggerNow(id));
    }

    @Operation(summary = "查询指定任务最近执行历史流水")
    @SaCheckPermission("infra:job:read")
    @GetMapping("/{id}/executions")
    public ApiResponse<List<InfraJobService.JobExecutionSummary>> listExecutions(
            @PathVariable Long id,
            @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(jobService.listExecutions(id, limit));
    }

    @Operation(summary = "清理指定定时任务的历史执行日志")
    @SaCheckPermission("infra:job:write")
    @OperationLog(module = "INFRA_JOB", action = "CLEAR_JOB_EXECUTIONS", description = "清理定时任务执行日志")
    @DeleteMapping("/{id}/executions")
    public ApiResponse<Integer> clearExecutions(@PathVariable Long id) {
        return ApiResponse.ok(jobService.clearExecutions(id));
    }

    public record CreateJobRequest(
            @NotBlank(message = "任务编码不能为空") String jobCode,
            @NotBlank(message = "任务名称不能为空") String jobName,
            @NotBlank(message = "处理器编码不能为空") String handlerCode,
            @NotBlank(message = "Cron 表达式不能为空") String cronExpression,
            String jobParams,
            String status
    ) {
    }

    public record UpdateJobRequest(
            String jobCode,
            @NotBlank(message = "任务名称不能为空") String jobName,
            String handlerCode,
            String cronExpression,
            String jobParams,
            String status
    ) {
    }
}
