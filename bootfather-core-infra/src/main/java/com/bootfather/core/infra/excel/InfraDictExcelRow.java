package com.bootfather.core.infra.excel;

import cn.idev.excel.annotation.ExcelProperty;

/**
 * 数据字典及字典项 FastExcel 导出数据行映射模型。
 */
public class InfraDictExcelRow {

    @ExcelProperty("字典编码")
    private String dictCode;

    @ExcelProperty("字典名称")
    private String dictName;

    @ExcelProperty("字典项标签")
    private String itemLabel;

    @ExcelProperty("字典项键值")
    private String itemValue;

    @ExcelProperty("标签样式")
    private String cssTag;

    @ExcelProperty("排序号")
    private Integer sortOrder;

    @ExcelProperty("状态")
    private String status;

    @ExcelProperty("备注")
    private String remark;

    public InfraDictExcelRow() {
    }

    public InfraDictExcelRow(
            String dictCode,
            String dictName,
            String itemLabel,
            String itemValue,
            String cssTag,
            Integer sortOrder,
            String status,
            String remark) {
        this.dictCode = dictCode;
        this.dictName = dictName;
        this.itemLabel = itemLabel;
        this.itemValue = itemValue;
        this.cssTag = cssTag;
        this.sortOrder = sortOrder;
        this.status = status;
        this.remark = remark;
    }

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
