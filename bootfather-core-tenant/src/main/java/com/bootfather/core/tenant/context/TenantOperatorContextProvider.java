package com.bootfather.core.tenant.context;

import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.tenant.config.TenantProperties;
import java.util.Optional;

/**
 * 租户感知的操作人上下文提供器（优先遵循 {@link TenantContext}，保障审计与自动填充租户一致性）。
 *
 * <p>当后台任务或集成测试通过 {@link TenantContext#executeAsTenant} 切换租户写入数据时，
 * {@code AuditableMetaObjectHandler} 将自动填充对应的活跃租户 ID。</p>
 */
public class TenantOperatorContextProvider implements OperatorContextProvider {

    private final TenantProperties properties;

    public TenantOperatorContextProvider(TenantProperties properties) {
        this.properties = properties;
    }

    @Override
    public Optional<Long> currentUserId() {
        return AuthContextHelper.currentSubject().map(AuthSubject::userId);
    }

    @Override
    public Optional<String> currentUsername() {
        return AuthContextHelper.currentSubject().map(AuthSubject::username);
    }

    @Override
    public Long currentTenantId() {
        Long explicit = TenantContext.getExplicitTenantId();
        if (explicit != null) {
            return explicit;
        }
        return AuthContextHelper.currentSubject()
                .map(AuthSubject::tenantId)
                .orElse(properties.getDefaultTenantId());
    }

    @Override
    public Optional<Long> currentDepartmentId() {
        return AuthContextHelper.currentSubject().map(AuthSubject::departmentId);
    }
}
