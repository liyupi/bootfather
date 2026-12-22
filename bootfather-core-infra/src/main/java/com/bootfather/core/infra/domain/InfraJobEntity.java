package com.bootfather.core.infra.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 分布式定时任务定义实体（按租户隔离，对应表 {@code bf_infra_job_definition}）。
 */
@TableName("bf_infra_job_definition")
public class InfraJobEntity extends AuditableEntity {

    /** 任务唯一编码。 */
    private String jobCode;

    /** 任务可读名称。 */
    private String jobName;

    /** 绑定的 {@code JobHandlerSeam} 处理器编码。 */
    private String handlerCode;

    /** Cron 调度表达式。 */
    private String cronExpression;

    /** 传递给处理器的 JSON/文本参数。 */
    private String jobParams;

    /** 任务状态（ACTIVE / PAUSED）。 */
    private String status;

    public String getJobCode() {
        return jobCode;
    }

    public void setJobCode(String jobCode) {
        this.jobCode = jobCode;
    }

    public String getJobName() {
        return jobName;
    }

    public void setJobName(String jobName) {
        this.jobName = jobName;
    }

    public String getHandlerCode() {
        return handlerCode;
    }

    public void setHandlerCode(String handlerCode) {
        this.handlerCode = handlerCode;
    }

    public String getCronExpression() {
        return cronExpression;
    }

    public void setCronExpression(String cronExpression) {
        this.cronExpression = cronExpression;
    }

    public String getJobParams() {
        return jobParams;
    }

    public void setJobParams(String jobParams) {
        this.jobParams = jobParams;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
