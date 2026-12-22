package com.bootfather.core.infra.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 定时任务不可变执行流水实体（仅追加写入，按租户隔离，对应表 {@code bf_infra_job_execution}）。
 */
@TableName("bf_infra_job_execution")
public class InfraJobExecutionEntity {

    /** 雪花主键。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 所属租户 ID。 */
    @TableField(fill = FieldFill.INSERT)
    private Long tenantId;

    /** 关联任务定义主键。 */
    private Long jobId;

    /** 任务编码快照。 */
    private String jobCode;

    /** 本次执行状态（SUCCESS / FAILED）。 */
    private String status;

    /** 执行耗时（毫秒）。 */
    private Long durationMs;

    /** 处理器返回摘要或错误原因。 */
    private String outputMessage;

    /** 执行触发时间。 */
    private LocalDateTime executedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getJobId() {
        return jobId;
    }

    public void setJobId(Long jobId) {
        this.jobId = jobId;
    }

    public String getJobCode() {
        return jobCode;
    }

    public void setJobCode(String jobCode) {
        this.jobCode = jobCode;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Long getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(Long durationMs) {
        this.durationMs = durationMs;
    }

    public String getOutputMessage() {
        return outputMessage;
    }

    public void setOutputMessage(String outputMessage) {
        this.outputMessage = outputMessage;
    }

    public LocalDateTime getExecutedAt() {
        return executedAt;
    }

    public void setExecutedAt(LocalDateTime executedAt) {
        this.executedAt = executedAt;
    }
}
