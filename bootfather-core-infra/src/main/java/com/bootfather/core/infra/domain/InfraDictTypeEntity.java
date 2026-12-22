package com.bootfather.core.infra.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 数据字典类型实体（按租户隔离，对应表 {@code bf_infra_dict_type}）。
 */
@TableName("bf_infra_dict_type")
public class InfraDictTypeEntity extends AuditableEntity {

    /** 字典编码（同租户内唯一，如 {@code common_status}）。 */
    private String dictCode;

    /** 字典显示名称。 */
    private String dictName;

    /** 状态（ACTIVE / DISABLED）。 */
    private String status;

    /** 业务备注。 */
    private String remark;

    public String getDictCode() {
        return dictCode;
    }

    public void setDictCode(String dictCode) {
        this.dictCode = dictCode;
    }

    public String getDictName() {
        return dictName;
    }

    public void setDictName(String dictName) {
        this.dictName = dictName;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
