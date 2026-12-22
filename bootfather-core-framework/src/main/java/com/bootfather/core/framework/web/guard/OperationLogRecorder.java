package com.bootfather.core.framework.web.guard;

/**
 * 声明式操作审计日志落库能力缝隙（Capability Seam #17）。
 *
 * <p>为何定义为缝隙接口：{@code bootfather-core-framework} 严禁反向依赖 {@code bootfather-core-system}；
 * 由 {@code core-system} 模块提供默认实现写入不可篡改表 {@code bf_iam_audit_log}，亦支持企业自定义外发 SIEM。</p>
 */
public interface OperationLogRecorder {

    /**
     * 持久化一条声明式接口操作审计记录（实现类应保证异常隔离，不阻断主业务响应）。
     *
     * @param record 审计事件快照
     */
    void record(OperationLogRecord record);

    /**
     * 不可变声明式操作审计事件载荷。
     */
    record OperationLogRecord(
            Long tenantId,
            Long operatorId,
            String operatorName,
            String module,
            String action,
            String httpMethod,
            String requestPath,
            String clientIp,
            boolean success,
            long durationMs,
            String detail
    ) {
    }
}
