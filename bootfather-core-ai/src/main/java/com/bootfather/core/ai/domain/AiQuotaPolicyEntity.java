package com.bootfather.core.ai.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 部门及租户级 AI Token 配额策略实体（对应表 {@code bf_ai_quota_policy}）。
 *
 * <p>{@code departmentId = 0} 代表租户全局兜底配额策略；大于 0 代表指定部门的独立精细化限额。</p>
 */
@TableName("bf_ai_quota_policy")
public class AiQuotaPolicyEntity extends AuditableEntity {

    /** 目标部门主键（0 表示当前租户全局配额）。 */
    private Long departmentId;

    /** 每日最大 Token 消耗限额（<=0 表示不限制日额度）。 */
    private Long dailyTokenLimit;

    /** 每月最大 Token 消耗限额（<=0 表示不限制月额度）。 */
    private Long monthlyTokenLimit;

    /** 是否生效（1=启用，0=停用）。 */
    private Integer enabled;

    /** 策略说明。 */
    private String remark;

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public Long getDailyTokenLimit() {
        return dailyTokenLimit;
    }

    public void setDailyTokenLimit(Long dailyTokenLimit) {
        this.dailyTokenLimit = dailyTokenLimit;
    }

    public Long getMonthlyTokenLimit() {
        return monthlyTokenLimit;
    }

    public void setMonthlyTokenLimit(Long monthlyTokenLimit) {
        this.monthlyTokenLimit = monthlyTokenLimit;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
