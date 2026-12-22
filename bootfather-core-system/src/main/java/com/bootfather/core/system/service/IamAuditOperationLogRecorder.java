package com.bootfather.core.system.service;

import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.framework.web.guard.OperationLogRecorder;
import org.springframework.stereotype.Component;

/**
 * 声明式 {@code @OperationLog} 默认实现：将拦截器采集的接口审计事件写入不可篡改表 {@code bf_iam_audit_log}。
 */
@Component
public class IamAuditOperationLogRecorder implements OperationLogRecorder {

    private final IdentityDirectorySeam identityDirectory;

    public IamAuditOperationLogRecorder(IdentityDirectorySeam identityDirectory) {
        this.identityDirectory = identityDirectory;
    }

    @Override
    public void record(OperationLogRecord record) {
        if (record == null) {
            return;
        }
        identityDirectory.recordOperationAudit(new IdentityDirectorySeam.OperationAuditEvent(
                record.tenantId() == null ? 0L : record.tenantId(),
                record.operatorId(),
                record.operatorName(),
                record.module(),
                record.action(),
                record.httpMethod(),
                record.requestPath(),
                record.clientIp(),
                record.success(),
                record.durationMs(),
                record.detail()
        ));
    }
}
