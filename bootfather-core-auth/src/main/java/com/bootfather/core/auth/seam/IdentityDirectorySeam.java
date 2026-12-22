package com.bootfather.core.auth.seam;

import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 身份目录与审计能力缝隙（Capability Seam）。
 *
 * <p>由 {@code bootfather-core-system} 实现并注入，{@code bootfather-core-auth} 仅依赖本接口，
 * 避免认证内核与具体用户表结构紧耦合，亦方便企业后续无痛替换为 LDAP / IAM / OIDC 外部目录。</p>
 */
public interface IdentityDirectorySeam {

    /**
     * 按登录账号查询认证凭证信息。
     *
     * @param username 登录账号
     * @param tenantId 租户 ID
     * @return 账号凭证快照
     */
    Optional<UserCredential> findUserByUsername(String username, Long tenantId);

    /**
     * 按用户 ID 加载完整账号基础信息。
     *
     * @param userId 用户主键
     * @return 账号快照
     */
    Optional<UserCredential> findUserById(Long userId);

    /**
     * 按用户主键查询展示姓名（供审批流、站内信等模块按需展示操作人名称，避免跨表联查）。
     *
     * @param userId 用户主键
     * @return 用户展示姓名
     */
    default Optional<String> findDisplayNameById(Long userId) {
        return Optional.empty();
    }

    /**
     * 按用户主键直接构造完整 {@link AuthSubject} 快照（供社交/政企 SSO 免密签发会话复用）。
     *
     * @param userId 用户主键
     * @return 完整认证主体快照
     */
    default Optional<AuthSubject> loadSubjectByUserId(Long userId) {
        return Optional.empty();
    }

    /**
     * 查询用户拥有的角色编码列表。
     *
     * @param userId 用户主键
     * @return 角色编码列表
     */
    List<String> loadRoleCodes(Long userId);

    /**
     * 查询用户拥有的细粒度权限码列表。
     *
     * @param userId 用户主键
     * @return 权限码列表
     */
    List<String> loadPermissionCodes(Long userId);

    /**
     * 计算用户综合生效的行级数据权限级别。
     *
     * @param userId 用户主键
     * @return 行级数据权限级别
     */
    DataScopeLevel resolveDataScope(Long userId);

    /**
     * 根据部门与数据权限级别展开允许访问的部门 ID 集合。
     *
     * @param departmentId 用户所属部门
     * @param dataScope    行级数据权限级别
     * @return 允许访问的部门 ID 集合
     */
    Set<Long> resolveAccessibleDepartmentIds(Long departmentId, DataScopeLevel dataScope);

    /**
     * 查询用户通过 {@link DataScopeLevel#CUSTOM} 角色显式授权的自定义部门 ID 集合。
     *
     * @param userId 用户主键
     * @return 自定义部门主键集合
     */
    default Set<Long> getCustomDepartmentIds(Long userId) {
        return Collections.emptySet();
    }

    /**
     * 结合用户自定义部门权限与组织树层级，展开用户最终可访问的全部部门 ID 集合。
     *
     * @param userId       用户主键
     * @param departmentId 用户所属部门 ID
     * @param dataScope    综合生效的数据权限级别
     * @return 可访问部门 ID 集合
     */
    default Set<Long> resolveAccessibleDepartmentIds(Long userId, Long departmentId, DataScopeLevel dataScope) {
        if (dataScope == DataScopeLevel.CUSTOM) {
            return getCustomDepartmentIds(userId);
        }
        Set<Long> base = resolveAccessibleDepartmentIds(departmentId, dataScope);
        Set<Long> custom = getCustomDepartmentIds(userId);
        if (custom == null || custom.isEmpty()) {
            return base;
        }
        Set<Long> merged = new HashSet<>(base == null ? Collections.emptySet() : base);
        merged.addAll(custom);
        return merged;
    }

    /**
     * 落库登录审计记录（成功与失败均必须留痕，满足等保要求）。
     *
     * @param record 登录审计事件
     */
    void recordLoginAttempt(LoginAuditEvent record);

    /**
     * 落库关键管理操作审计日志。
     *
     * @param event 管理操作审计事件
     */
    void recordOperationAudit(OperationAuditEvent event);

    /**
     * 更新指定账号的加盐口令哈希（用于自助修改密码与管理员重置密码）。
     *
     * @param userId          用户主键
     * @param newPasswordHash 新口令加盐 SM3 哈希
     */
    default void updatePasswordHash(Long userId, String newPasswordHash) {
        throw new UnsupportedOperationException("IdentityDirectorySeam 未实现 updatePasswordHash");
    }

    /**
     * 更新当前登录用户的个人基础资料（显示姓名与电子邮箱）。
     *
     * @param userId      用户主键
     * @param displayName 显示姓名
     * @param email       电子邮箱
     */
    default void updateOwnProfile(Long userId, String displayName, String email) {
        throw new UnsupportedOperationException("IdentityDirectorySeam 未实现 updateOwnProfile");
    }

    /**
     * 按用户 ID 实时重建最新 {@link AuthSubject} 快照（用于角色/部门/数据范围变更后立即刷新在线 SaSession，
     * 消除被降权用户最长 24 小时的过期权限快照窗口）。
     *
     * @param userId     用户主键
     * @param deviceType 既有会话终端类型（为空时默认 {@code WEB}）
     * @return 用户存在且启用时返回最新主体快照，已删除或停用返回空
     */
    default Optional<AuthSubject> loadSubjectByUserId(Long userId, String deviceType) {
        if (userId == null) {
            return Optional.empty();
        }
        return findUserById(userId)
                .filter(UserCredential::active)
                .map(cred -> {
                    List<String> roles = loadRoleCodes(cred.userId());
                    List<String> permissions = loadPermissionCodes(cred.userId());
                    DataScopeLevel dataScope = resolveDataScope(cred.userId());
                    Set<Long> accessibleDepts = resolveAccessibleDepartmentIds(
                            cred.userId(), cred.departmentId(), dataScope);
                    String resolvedDevice = (deviceType == null || deviceType.isBlank()) ? "WEB" : deviceType;
                    return new AuthSubject(
                            cred.userId(),
                            cred.username(),
                            cred.displayName(),
                            cred.tenantId(),
                            cred.departmentId(),
                            accessibleDepts,
                            roles,
                            permissions,
                            dataScope,
                            resolvedDevice,
                            cred.email() == null ? "" : cred.email()
                    );
                });
    }

    /**
     * 用户认证凭证值对象。
     */
    record UserCredential(
            Long userId,
            String username,
            String passwordHash,
            String displayName,
            Long tenantId,
            Long departmentId,
            boolean active,
            String email
    ) {
        /**
         * 向后兼容的 7 参数构造器（默认邮箱为空字符串）。
         */
        public UserCredential(Long userId,
                              String username,
                              String passwordHash,
                              String displayName,
                              Long tenantId,
                              Long departmentId,
                              boolean active) {
            this(userId, username, passwordHash, displayName, tenantId, departmentId, active, "");
        }
    }

    /**
     * 登录审计事件载荷（含解析后的浏览器与操作系统标识）。
     */
    record LoginAuditEvent(
            Long tenantId,
            String username,
            String deviceType,
            String clientIp,
            String userAgent,
            String browser,
            String osName,
            boolean success,
            String message
    ) {
        /**
         * 向后兼容的 7 参数构造器（默认浏览器与操作系统留空）。
         */
        public LoginAuditEvent(Long tenantId,
                               String username,
                               String deviceType,
                               String clientIp,
                               String userAgent,
                               boolean success,
                               String message) {
            this(tenantId, username, deviceType, clientIp, userAgent, "", "", success, message);
        }
    }

    /**
     * 管理操作审计事件载荷（含接口耗时毫秒数）。
     */
    record OperationAuditEvent(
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
        /**
         * 向后兼容的 10 参数构造器（默认耗时为 0ms）。
         */
        public OperationAuditEvent(Long tenantId,
                                   Long operatorId,
                                   String operatorName,
                                   String module,
                                   String action,
                                   String httpMethod,
                                   String requestPath,
                                   String clientIp,
                                   boolean success,
                                   String detail) {
            this(tenantId, operatorId, operatorName, module, action, httpMethod,
                    requestPath, clientIp, success, 0L, detail);
        }
    }
}
