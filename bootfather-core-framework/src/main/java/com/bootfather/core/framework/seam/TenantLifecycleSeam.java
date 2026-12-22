package com.bootfather.core.framework.seam;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 多租户生命周期与配额治理能力缝隙（解耦框架/认证/IAM 与可开关多租户模块）。
 *
 * <p>使 {@code core-auth}、{@code core-system} 在不直接强依赖 {@code core-tenant} 的前提下，
 * 能够统一校验租户启用态、到期时间、用户席位上限及套餐菜单边界；同时在新建租户时触发 IAM 自动初始化。</p>
 */
public interface TenantLifecycleSeam {

    /**
     * 校验目标租户当前是否允许登录与访问（检查存在性、ACTIVE 状态与到期时间）；
     * 若非法则抛出标准业务异常。
     *
     * @param tenantId 租户主键
     */
    void assertTenantActive(Long tenantId);

    /**
     * 读取目标租户允许的最大用户席位数（为空表示不限制）。
     *
     * @param tenantId 租户主键
     * @return 席位上限
     */
    Optional<Integer> getMaxUsersQuota(Long tenantId);

    /**
     * 读取目标租户所属套餐允许的全部菜单/权限主键集合（为空表示不限制，如平台默认租户 0）。
     *
     * @param tenantId 租户主键
     * @return 允许的权限 ID 列表
     */
    Optional<List<Long>> getPackagePermissionIds(Long tenantId);

    /**
     * 在临时切换至指定租户的隔离窗口内执行目标操作（多租户模块未启用时直接原样执行）。
     *
     * @param tenantId 目标租户主键
     * @param action   目标操作
     * @param <T>      返回值类型
     * @return 执行结果
     */
    default <T> T executeAsTenant(Long tenantId, Supplier<T> action) {
        return action.get();
    }

    /**
     * 在临时豁免多租户 SQL 隔离的受控窗口内执行目标操作（多租户模块未启用时直接原样执行）。
     *
     * @param action 目标操作
     * @param <T>    返回值类型
     * @return 执行结果
     */
    default <T> T executeIgnoringTenant(Supplier<T> action) {
        return action.get();
    }

    /**
     * 读取当前线程显式绑定的目标租户 ID（例如平台超管通过 {@code X-Tenant-Id} 切换后的活跃租户）。
     *
     * @return 当前线程显式绑定的租户 ID；未绑定或单租户模式返回空
     */
    default Optional<Long> currentExplicitTenantId() {
        return Optional.empty();
    }

    /**
     * 新建租户初始化回调缝隙（由 {@code core-system} 实现，负责初始化根部门、租户管理员角色与初始管理员账号）。
     */
    interface TenantBootstrapCallback {

        /**
         * 为新建租户初始化默认组织、角色与管理员账号。
         *
         * @param tenantId      新建租户主键
         * @param tenantCode    租户编码
         * @param tenantName    租户名称
         * @param adminUsername 期望的管理员账号（留空自动生成）
         * @param adminPassword 期望的初始密码（留空使用安全默认强口令）
         * @param permissionIds 租户套餐允许的权限 ID 集合
         * @return 初始化结果摘要
         */
        BootstrapResult provisionTenantAdmin(Long tenantId,
                                             String tenantCode,
                                             String tenantName,
                                             String adminUsername,
                                             String adminPassword,
                                             List<Long> permissionIds);

        /**
         * 当租户套餐权限变更时，回收超范围的租户角色权限。
         *
         * @param tenantId             受影响租户主键
         * @param allowedPermissionIds 新的套餐权限白名单
         */
        default void syncTenantPackagePermissions(Long tenantId, List<Long> allowedPermissionIds) {
        }
    }

    /**
     * 新租户初始化摘要值对象。
     */
    record BootstrapResult(
            Long rootDepartmentId,
            Long adminRoleId,
            Long adminUserId,
            String adminUsername,
            String initialPasswordHint
    ) {
    }
}
