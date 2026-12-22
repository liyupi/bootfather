package com.bootfather.core.auth.model;

import java.io.Serializable;
import java.util.List;
import java.util.Set;

/**
 * 认证主体快照（缓存在 Sa-Token Session 中，并下发给前端驱动动态菜单与按钮权限）。
 *
 * @param userId             用户主键
 * @param username           登录账号
 * @param displayName        显示昵称
 * @param tenantId           所属租户 ID
 * @param departmentId       所属部门 ID
 * @param accessibleDeptIds  按行级数据权限展开后允许访问的部门集合
 * @param roles              角色编码集合
 * @param permissions        细粒度权限码集合（菜单/按钮/接口）
 * @param dataScope          生效行级数据权限级别
 * @param deviceType         登录终端类型（WEB / APP / MINIAPP）
 * @param email              当前登录用户本人明文电子邮箱（仅对本人会话下发，用于个人资料回显）
 */
public record AuthSubject(
        Long userId,
        String username,
        String displayName,
        Long tenantId,
        Long departmentId,
        Set<Long> accessibleDeptIds,
        List<String> roles,
        List<String> permissions,
        DataScopeLevel dataScope,
        String deviceType,
        String email
) implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 向后兼容的 10 参数构造器（默认邮箱为空字符串）。
     */
    public AuthSubject(Long userId,
                       String username,
                       String displayName,
                       Long tenantId,
                       Long departmentId,
                       Set<Long> accessibleDeptIds,
                       List<String> roles,
                       List<String> permissions,
                       DataScopeLevel dataScope,
                       String deviceType) {
        this(userId, username, displayName, tenantId, departmentId,
                accessibleDeptIds, roles, permissions, dataScope, deviceType, "");
    }

    /**
     * 判断当前认证主体是否为平台级（租户 {@code 0}）超级管理员。
     *
     * <p>为何必须同时校验 {@code tenantId == 0L} 与 {@code SUPER_ADMIN} 角色：
     * 防止子租户内同名或伪造的 {@code SUPER_ADMIN} 角色绕过平台级安全守卫与脱敏策略。</p>
     *
     * @return 是平台级超级管理员返回 {@code true}
     */
    public boolean isPlatformSuperAdmin() {
        Long resolvedTenant = tenantId == null ? 0L : tenantId;
        return Long.valueOf(0L).equals(resolvedTenant)
                && roles != null
                && roles.contains("SUPER_ADMIN");
    }
}
