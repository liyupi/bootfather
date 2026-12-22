package com.bootfather.core.auth.model;

/**
 * 行级数据权限范围枚举（按权限宽窄排序，多角色叠加时取并集/最宽权限）。
 */
public enum DataScopeLevel {

    /** 全部数据权限（如超级管理员）。 */
    ALL(5),

    /** 本部门及以下所有子部门数据权限。 */
    DEPT_AND_CHILDREN(4),

    /** 自定义部门数据权限（通过 {@code bf_iam_role_dept} 显式勾选授权部门集合）。 */
    CUSTOM(3),

    /** 仅本部门数据权限。 */
    DEPT_ONLY(2),

    /** 仅本人创建或归属的数据权限。 */
    SELF_ONLY(1);

    private final int weight;

    DataScopeLevel(int weight) {
        this.weight = weight;
    }

    /**
     * 获取当前数据权限范围的权重值（数值越大表示可见范围越宽）。
     *
     * @return 范围权重
     */
    public int weight() {
        return weight;
    }

    /**
     * 判断当前数据权限范围是否严格宽于目标范围（用于垂直提权校验）。
     *
     * @param other 对照数据权限范围
     * @return 严格更宽返回 {@code true}
     */
    public boolean isBroaderThan(DataScopeLevel other) {
        if (other == null) {
            return true;
        }
        return this.weight > other.weight;
    }

    /**
     * 当用户拥有多个角色时，返回更宽的数据权限级别。
     *
     * @param a 级别 A
     * @param b 级别 B
     * @return 较宽级别
     */
    public static DataScopeLevel widest(DataScopeLevel a, DataScopeLevel b) {
        if (a == null) {
            return b == null ? SELF_ONLY : b;
        }
        if (b == null) {
            return a;
        }
        return a.weight >= b.weight ? a : b;
    }
}
