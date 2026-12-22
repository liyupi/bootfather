package com.bootfather.core.framework.datascope;

import java.util.Collections;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 当前线程行级数据权限上下文持有器（支持显式覆盖主体范围与声明式规则栈）。
 *
 * <p>为何严格在 {@code finally} 恢复先前快照：配合 JDK 21 虚拟线程与池化线程复用，
 * 杜绝数据权限上下文跨请求残留或越权泄漏。</p>
 */
public final class DataScopeContext {

    private static final ThreadLocal<ScopeSnapshot> SCOPE_HOLDER = new ThreadLocal<>();
    private static final ThreadLocal<DataScopeRule> RULE_HOLDER = new ThreadLocal<>();

    private DataScopeContext() {
    }

    /**
     * 读取当前线程显式绑定的行级数据权限主体快照。
     *
     * @return 主体范围快照，未显式绑定返回 {@code null}
     */
    public static ScopeSnapshot get() {
        return SCOPE_HOLDER.get();
    }

    /**
     * 设置当前线程显式行级数据权限主体快照（传 {@code null} 清除）。
     *
     * @param snapshot 主体范围快照
     */
    public static void set(ScopeSnapshot snapshot) {
        if (snapshot == null) {
            SCOPE_HOLDER.remove();
        } else {
            SCOPE_HOLDER.set(snapshot);
        }
    }

    /**
     * 读取当前线程激活的显式列过滤规则（如由控制器/服务层 {@link DataScope} 绑定）。
     *
     * @return 数据权限规则，未绑定返回 {@code null}
     */
    public static DataScopeRule getActiveRule() {
        return RULE_HOLDER.get();
    }

    /**
     * 绑定当前线程的数据权限列过滤规则（传 {@code null} 清除）。
     *
     * @param rule 列过滤规则
     */
    public static void setActiveRule(DataScopeRule rule) {
        if (rule == null) {
            RULE_HOLDER.remove();
        } else {
            RULE_HOLDER.set(rule);
        }
    }

    /**
     * 清理当前线程的全部数据权限上下文与规则。
     */
    public static void clear() {
        SCOPE_HOLDER.remove();
        RULE_HOLDER.remove();
    }

    /**
     * 在临时绑定的主体数据权限上下文中执行受控操作，结束后强制恢复先前状态。
     *
     * @param snapshot 主体范围快照
     * @param action   目标操作
     * @param <T>      返回值类型
     * @return 执行结果
     */
    public static <T> T executeWith(ScopeSnapshot snapshot, Supplier<T> action) {
        ScopeSnapshot previous = SCOPE_HOLDER.get();
        set(snapshot);
        try {
            return action.get();
        } finally {
            set(previous);
        }
    }

    /**
     * 在临时绑定的列过滤规则窗口内执行受控查询，结束后强制恢复先前状态。
     *
     * @param rule   列过滤规则
     * @param action 目标查询
     * @param <T>    返回值类型
     * @return 查询结果
     */
    public static <T> T executeWithRule(DataScopeRule rule, Supplier<T> action) {
        DataScopeRule previous = RULE_HOLDER.get();
        setActiveRule(rule);
        try {
            return action.get();
        } finally {
            setActiveRule(previous);
        }
    }

    /**
     * 在表级限定的行级数据权限规则窗口内执行受控业务查询（规避 Spring AOP 自调用代理陷阱）。
     *
     * <p>为何要求传入 {@code tableName}：业务服务方法内常伴随角色关联、岗位映射或审计日志等次级 SQL 查询，
     * 指定目标物理表后拦截器仅对目标表追加 WHERE 条件，彻底避免误伤其他表引发 SQL 列不存在错误。</p>
     *
     * @param tableName  目标物理表名（如 {@code bf_iam_user}）
     * @param tableAlias 可选 SQL 表别名（可为空）
     * @param deptColumn 部门归属列名（空时默认 {@code department_id}）
     * @param userColumn 用户归属列名（空时默认 {@code user_id}）
     * @param action     目标业务查询
     * @param <T>        返回值类型
     * @return 查询结果
     */
    public static <T> T executeWithScope(String tableName,
                                         String tableAlias,
                                         String deptColumn,
                                         String userColumn,
                                         Supplier<T> action) {
        String resolvedDept = (deptColumn == null || deptColumn.isBlank()) ? "department_id" : deptColumn.trim();
        String resolvedUser = (userColumn == null || userColumn.isBlank()) ? "user_id" : userColumn.trim();
        DataScopeRule rule = new DataScopeRule(
                tableName == null ? "" : tableName.trim(),
                resolvedDept,
                resolvedUser,
                tableAlias == null ? "" : tableAlias.trim(),
                true);
        return executeWithRule(rule, action);
    }

    /**
     * 当前操作人的行级数据权限快照（纯框架值对象，不反向依赖 {@code core-auth}）。
     *
     * @param scopeLevel        数据权限级别（ALL / CUSTOM / DEPT_AND_CHILDREN / DEPT_ONLY / SELF_ONLY）
     * @param userId            当前用户主键
     * @param username          当前登录账号名（供 {@code created_by} 列匹配）
     * @param departmentId      当前用户所属部门主键
     * @param accessibleDeptIds 已展开的可见部门 ID 集合
     */
    public record ScopeSnapshot(
            String scopeLevel,
            Long userId,
            String username,
            Long departmentId,
            Set<Long> accessibleDeptIds
    ) {
        public ScopeSnapshot {
            accessibleDeptIds = accessibleDeptIds == null
                    ? Collections.emptySet()
                    : Set.copyOf(accessibleDeptIds);
        }
    }

    /**
     * 生效的 SQL 数据权限列规则描述。
     *
     * @param tableName  目标物理表名（空表示不按表名过滤）
     * @param deptColumn 部门列名
     * @param userColumn 用户归属列名
     * @param tableAlias 目标表别名（空表示匹配主表）
     * @param enabled    是否启用
     */
    public record DataScopeRule(
            String tableName,
            String deptColumn,
            String userColumn,
            String tableAlias,
            boolean enabled
    ) {
        /** 向后兼容的 4 参数构造器（不限定物理表名）。 */
        public DataScopeRule(String deptColumn, String userColumn, String tableAlias, boolean enabled) {
            this("", deptColumn, userColumn, tableAlias, enabled);
        }

        public static DataScopeRule fromAnnotation(DataScope annotation) {
            return new DataScopeRule(
                    annotation.tableName(),
                    annotation.deptColumn(),
                    annotation.userColumn(),
                    annotation.tableAlias(),
                    annotation.enabled()
            );
        }
    }
}
