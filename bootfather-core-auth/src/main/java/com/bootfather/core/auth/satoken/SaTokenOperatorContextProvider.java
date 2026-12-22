package com.bootfather.core.auth.satoken;

import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.framework.context.OperatorContextProvider;
import java.util.Optional;

/**
 * 基于 Sa-Token 会话的操作人上下文实现，自动向 {@code core-framework} 审计填充器提供当前用户、租户与部门。
 */
public class SaTokenOperatorContextProvider implements OperatorContextProvider {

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
        return AuthContextHelper.currentSubject().map(AuthSubject::tenantId).orElse(0L);
    }

    @Override
    public Optional<Long> currentDepartmentId() {
        return AuthContextHelper.currentSubject().map(AuthSubject::departmentId);
    }
}
