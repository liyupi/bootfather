package com.bootfather.core.infra.excel;

import cn.idev.excel.annotation.ExcelProperty;

/**
 * 系统参数 FastExcel 导入导出数据行映射模型。
 */
public class InfraParamExcelRow {

    @ExcelProperty("参数键")
    private String paramKey;

    @ExcelProperty("参数名称")
    private String paramName;

    @ExcelProperty("参数值")
    private String paramValue;

    @ExcelProperty("参数分类")
    private String category;

    @ExcelProperty("备注")
    private String remark;

    public InfraParamExcelRow() {
    }

    public InfraParamExcelRow(String paramKey, String paramName, String paramValue, String category, String remark) {
        this.paramKey = paramKey;
        this.paramName = paramName;
        this.paramValue = paramValue;
        this.category = category;
        this.remark = remark;
    }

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

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
