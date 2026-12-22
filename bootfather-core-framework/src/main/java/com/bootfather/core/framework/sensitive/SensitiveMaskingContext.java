package com.bootfather.core.framework.sensitive;

import java.util.Collections;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 敏感字段脱敏豁免角色解析上下文（解耦 {@code core-framework} 与 {@code core-auth}）。
 *
 * <p>认证模块启动时可注册全局角色提供器；单元测试亦可直接通过 {@link #executeWithRoles(Set, Supplier)} 局部绑定。</p>
 */
public final class SensitiveMaskingContext {

    private static final ThreadLocal<Set<String>> THREAD_ROLES = new ThreadLocal<>();
    private static final ThreadLocal<Long> THREAD_TENANT_ID = new ThreadLocal<>();
    private static volatile Supplier<Set<String>> globalRolesSupplier = Collections::emptySet;
    private static volatile Supplier<Long> globalTenantIdSupplier = () -> 0L;

    private SensitiveMaskingContext() {
    }

    /**
     * 注册全局当前用户角色提供器（由 {@code core-auth} 自动装配注入）。
     *
     * @param supplier 角色集合提供器
     */
    public static void registerGlobalRolesSupplier(Supplier<Set<String>> supplier) {
        globalRolesSupplier = supplier == null ? Collections::emptySet : supplier;
    }

    /**
     * 注册全局当前主体所属租户提供器（用于验证 {@code SUPER_ADMIN} 脱敏豁免仅限平台租户 0）。
     *
     * @param supplier 租户 ID 提供器
     */
    public static void registerGlobalTenantIdSupplier(Supplier<Long> supplier) {
        globalTenantIdSupplier = supplier == null ? () -> 0L : supplier;
    }

    /**
     * 获取当前请求上下文拥有的角色编码集合。
     *
     * @return 角色编码集合（永不为 {@code null}）
     */
    public static Set<String> currentRoles() {
        Set<String> local = THREAD_ROLES.get();
        if (local != null) {
            return local;
        }
        try {
            Set<String> supplied = globalRolesSupplier.get();
            return supplied == null ? Collections.emptySet() : supplied;
        } catch (Exception ignored) {
            return Collections.emptySet();
        }
    }

    /**
     * 获取当前请求主体所属租户 ID（用于区分平台级 {@code SUPER_ADMIN} 与子租户伪造角色）。
     *
     * @return 主体所属租户 ID（默认 {@code 0L}）
     */
    public static Long currentTenantId() {
        Long local = THREAD_TENANT_ID.get();
        if (local != null) {
            return local;
        }
        try {
            Long supplied = globalTenantIdSupplier.get();
            return supplied == null ? 0L : supplied;
        } catch (Exception ignored) {
            return 0L;
        }
    }

    /**
     * 在当前线程临时绑定指定角色集合执行目标逻辑，结束后自动恢复先前状态。
     *
     * @param roles  临时角色集合
     * @param action 目标操作
     * @param <T>    返回值类型
     * @return 执行结果
     */
    public static <T> T executeWithRoles(Set<String> roles, Supplier<T> action) {
        return executeWithContext(0L, roles, action);
    }

    /**
     * 在当前线程临时绑定指定租户 ID 与角色集合执行目标逻辑，结束后自动恢复先前状态。
     *
     * @param tenantId 临时租户 ID
     * @param roles    临时角色集合
     * @param action   目标操作
     * @param <T>      返回值类型
     * @return 执行结果
     */
    public static <T> T executeWithContext(Long tenantId, Set<String> roles, Supplier<T> action) {
        Set<String> previousRoles = THREAD_ROLES.get();
        Long previousTenant = THREAD_TENANT_ID.get();
        if (roles == null) {
            THREAD_ROLES.remove();
        } else {
            THREAD_ROLES.set(Set.copyOf(roles));
        }
        if (tenantId == null) {
            THREAD_TENANT_ID.remove();
        } else {
            THREAD_TENANT_ID.set(tenantId);
        }
        try {
            return action.get();
        } finally {
            if (previousRoles == null) {
                THREAD_ROLES.remove();
            } else {
                THREAD_ROLES.set(previousRoles);
            }
            if (previousTenant == null) {
                THREAD_TENANT_ID.remove();
            } else {
                THREAD_TENANT_ID.set(previousTenant);
            }
        }
    }
}
