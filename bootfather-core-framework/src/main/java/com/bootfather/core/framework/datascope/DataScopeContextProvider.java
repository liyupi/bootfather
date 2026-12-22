package com.bootfather.core.framework.datascope;

import java.util.Optional;

/**
 * 行级数据权限主体提供能力缝隙（Capability Seam）。
 *
 * <p>由 {@code bootfather-core-auth} 自动注册实现，将 Sa-Token 会话中的 {@code AuthSubject}
 * 无缝桥接至 {@code bootfather-core-framework} 的 MyBatis-Plus 数据权限拦截器，避免框架反向依赖认证模块。</p>
 */
@FunctionalInterface
public interface DataScopeContextProvider {

    /**
     * 读取当前请求操作人的行级数据权限快照（匿名请求或后台非认证任务返回空）。
     *
     * @return 行级数据权限快照
     */
    Optional<DataScopeContext.ScopeSnapshot> currentScope();
}
