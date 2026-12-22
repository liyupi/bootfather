package com.bootfather.core.system.service;

import cn.idev.excel.annotation.ExcelProperty;
import cn.idev.excel.annotation.write.style.ColumnWidth;

/**
 * 操作审计日志 FastExcel 导出行契约。
 */
public class IamAuditExcelRow {

    @ColumnWidth(18)
    @ExcelProperty("操作人")
    private String operatorName;

    @ColumnWidth(16)
    @ExcelProperty("业务模块")
    private String module;

    @ColumnWidth(20)
    @ExcelProperty("操作动作")
    private String action;

    @ColumnWidth(10)
    @ExcelProperty("方法")
    private String httpMethod;

    @ColumnWidth(34)
    @ExcelProperty("请求路径")
    private String requestPath;

    @ColumnWidth(18)
    @ExcelProperty("客户端IP")
    private String clientIp;

    @ColumnWidth(10)
    @ExcelProperty("执行结果")
    private String resultStatus;

    @ColumnWidth(12)
    @ExcelProperty("耗时(ms)")
    private Long durationMs;

    @ColumnWidth(42)
    @ExcelProperty("审计详情")
    private String detail;

    @ColumnWidth(22)
    @ExcelProperty("操作时间")
    private String createdAt;

    public IamAuditExcelRow() {
    }

    public IamAuditExcelRow(String operatorName,
                            String module,
                            String action,
                            String httpMethod,
                            String requestPath,
                            String clientIp,
                            String resultStatus,
                            Long durationMs,
                            String detail,
                            String createdAt) {
        this.operatorName = operatorName;
        this.module = module;
        this.action = action;
        this.httpMethod = httpMethod;
        this.requestPath = requestPath;
        this.clientIp = clientIp;
        this.resultStatus = resultStatus;
        this.durationMs = durationMs;
        this.detail = detail;
        this.createdAt = createdAt;
    }

    public String getOperatorName() {
        return operatorName;
    }

    public void setOperatorName(String operatorName) {
        this.operatorName = operatorName;
    }

    public String getModule() {
        return module;
    }

    public void setModule(String module) {
        this.module = module;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getHttpMethod() {
        return httpMethod;
    }

    public void setHttpMethod(String httpMethod) {
        this.httpMethod = httpMethod;
    }

    public String getRequestPath() {
        return requestPath;
    }

    public void setRequestPath(String requestPath) {
        this.requestPath = requestPath;
    }

    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    public String getResultStatus() {
        return resultStatus;
    }

    public void setResultStatus(String resultStatus) {
        this.resultStatus = resultStatus;
    }

    public Long getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(Long durationMs) {
        this.durationMs = durationMs;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail;
    }

    public String getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(String createdAt) {
        this.createdAt = createdAt;
    }
}
