package com.bootfather.core.tenant.context;

import java.util.function.Supplier;

/**
 * 当前线程租户隔离上下文与受控临时切换器。
 *
 * <p>为何严格在 {@code finally} 中恢复先前快照：
 * 配合 JDK 21 虚拟线程与池化线程复用场景，防止异常中断导致租户上下文或豁免标记泄漏到后续请求，引发严重跨租户越权。</p>
 */
public final class TenantContext {

    private static final long DEFAULT_TENANT_ID = 0L;

    private static final ThreadLocal<Long> TENANT_ID_HOLDER = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> IGNORE_FLAG_HOLDER = new ThreadLocal<>();

    private TenantContext() {
    }

    /**
     * 获取当前生效租户 ID（未显式绑定时回退至默认平台租户 {@code 0L}）。
     *
     * @return 当前租户 ID
     */
    public static Long getTenantId() {
        Long current = TENANT_ID_HOLDER.get();
        return current == null ? DEFAULT_TENANT_ID : current;
    }

    /**
     * 获取当前线程显式绑定的租户 ID（若未绑定返回 {@code null}）。
     *
     * @return 显式绑定的租户 ID，或 {@code null}
     */
    public static Long getExplicitTenantId() {
        return TENANT_ID_HOLDER.get();
    }

    /**
     * 绑定当前线程的租户 ID；传入 {@code null} 等同于清除绑定。
     *
     * @param tenantId 租户 ID
     */
    public static void setTenantId(Long tenantId) {
        if (tenantId == null) {
            TENANT_ID_HOLDER.remove();
        } else {
            TENANT_ID_HOLDER.set(tenantId);
        }
    }

    /**
     * 判断当前线程是否处于显式租户豁免执行窗口。
     *
     * @return 豁免返回 {@code true}
     */
    public static boolean isIgnored() {
        return Boolean.TRUE.equals(IGNORE_FLAG_HOLDER.get());
    }

    /**
     * 清理当前线程的全部租户上下文与豁免标记。
     */
    public static void clear() {
        TENANT_ID_HOLDER.remove();
        IGNORE_FLAG_HOLDER.remove();
    }

    /**
     * 在临时关闭租户 SQL 隔离的窗口内执行受控操作，结束时强制恢复先前状态。
     *
     * @param action 目标操作
     * @param <T>    返回值类型
     * @return 执行结果
     */
    public static <T> T executeIgnoringTenant(Supplier<T> action) {
        Boolean previousIgnore = IGNORE_FLAG_HOLDER.get();
        IGNORE_FLAG_HOLDER.set(Boolean.TRUE);
        try {
            return action.get();
        } finally {
            restoreIgnoreFlag(previousIgnore);
        }
    }

    /**
     * 在临时切换至指定租户（同时显式激活隔离过滤）的窗口内执行操作，结束时强制恢复先前上下文。
     *
     * @param tenantId 目标租户 ID
     * @param action   目标操作
     * @param <T>      返回值类型
     * @return 执行结果
     */
    public static <T> T executeAsTenant(Long tenantId, Supplier<T> action) {
        Long previousTenant = TENANT_ID_HOLDER.get();
        Boolean previousIgnore = IGNORE_FLAG_HOLDER.get();
        setTenantId(tenantId == null ? DEFAULT_TENANT_ID : tenantId);
        IGNORE_FLAG_HOLDER.set(Boolean.FALSE);
        try {
            return action.get();
        } finally {
            setTenantId(previousTenant);
            restoreIgnoreFlag(previousIgnore);
        }
    }

    /**
     * 无返回值的租户切换便捷重载。
     *
     * @param tenantId 目标租户 ID
     * @param action   目标动作
     */
    public static void runAsTenant(Long tenantId, Runnable action) {
        executeAsTenant(tenantId, () -> {
            action.run();
            return null;
        });
    }

    private static void restoreIgnoreFlag(Boolean previous) {
        if (previous == null) {
            IGNORE_FLAG_HOLDER.remove();
        } else {
            IGNORE_FLAG_HOLDER.set(previous);
        }
    }
}
