package com.bootfather.core.infra.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 系统动态参数实体（按租户隔离，对应表 {@code bf_infra_param}）。
 */
@TableName("bf_infra_param")
public class InfraParamEntity extends AuditableEntity {

    /** 参数键（同租户内唯一，如 {@code ai.default.temperature}）。 */
    private String paramKey;

    /** 参数可读名称。 */
    private String paramName;

    /** 参数配置值。 */
    private String paramValue;

    /** 参数分组分类（PLATFORM / SYSTEM / AI 等）。 */
    private String category;

    /** 是否平台内置参数（1=内置不可删除，0=用户自定义）。 */
    private Integer builtIn;

    /** 备注说明。 */
    private String remark;

    public String getParamKey() {
        return paramKey;
    }

    public void setParamKey(String paramKey) {
        this.paramKey = paramKey;
    }

    public String getParamName() {
        return paramName;
    }

    public void setParamName(String paramName) {
        this.paramName = paramName;
    }

    public String getParamValue() {
        return paramValue;
    }

    public void setParamValue(String paramValue) {
        this.paramValue = paramValue;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public Integer getBuiltIn() {
        return builtIn;
    }

    public void setBuiltIn(Integer builtIn) {
        this.builtIn = builtIn;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
