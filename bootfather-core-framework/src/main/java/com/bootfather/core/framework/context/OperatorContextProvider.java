package com.bootfather.core.framework.context;

import java.util.Optional;

/**
 * 当前操作人与租户上下文能力缝隙（Capability Seam）。
 *
 * <p>通过此接口将 {@code core-framework} 的持久化审计字段填充与 {@code core-auth} / {@code core-tenant} 解耦，
 * 使框架核心层无需反向依赖认证与多租户模块。</p>
 */
public interface OperatorContextProvider {

    /**
     * 获取当前登录操作人主键（匿名或系统定时任务返回空）。
     *
     * @return 操作人 ID
     */
    default Optional<Long> currentUserId() {
        return Optional.empty();
    }

    /**
     * 获取当前登录操作人账号名。
     *
     * @return 账号名
     */
    default Optional<String> currentUsername() {
        return Optional.empty();
    }

    /**
     * 获取当前请求所属租户标识（未开启多租户时默认返回 0L）。
     *
     * @return 租户 ID
     */
    default Long currentTenantId() {
        return 0L;
    }

    /**
     * 获取当前操作人所属部门 ID（供行级数据权限与权限感知 RAG 复用）。
     *
     * @return 部门 ID
     */
    default Optional<Long> currentDepartmentId() {
        return Optional.empty();
    }
}
