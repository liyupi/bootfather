package com.bootfather.core.infra.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 数据字典明细项实体（按租户隔离，对应表 {@code bf_infra_dict_item}）。
 */
@TableName("bf_infra_dict_item")
public class InfraDictItemEntity extends AuditableEntity {

    /** 所属字典类型编码。 */
    private String dictCode;

    /** 字典项展示标签。 */
    private String itemLabel;

    /** 字典项存储键值。 */
    private String itemValue;

    /** 前端标签配色样式（primary / success / warning / danger / info）。 */
    private String cssTag;

    /** 排序号（升序展示）。 */
    private Integer sortOrder;

    /** 状态（ACTIVE / DISABLED）。 */
    private String status;

    /** 备注说明。 */
    private String remark;

    public String getDictCode() {
        return dictCode;
    }

    public void setDictCode(String dictCode) {
        this.dictCode = dictCode;
    }

    public String getItemLabel() {
        return itemLabel;
    }

    public void setItemLabel(String itemLabel) {
        this.itemLabel = itemLabel;
    }

    public String getItemValue() {
        return itemValue;
    }

    public void setItemValue(String itemValue) {
        this.itemValue = itemValue;
    }

    public String getCssTag() {
        return cssTag;
    }

    public void setCssTag(String cssTag) {
        this.cssTag = cssTag;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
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
