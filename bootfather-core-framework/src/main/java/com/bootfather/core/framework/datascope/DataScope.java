package com.bootfather.core.framework.datascope;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明式行级数据权限 SQL 自动过滤注解（驱动 MyBatis-Plus {@link BootFatherDataScopeHandler}）。
 *
 * <p>可标注于 MyBatis Mapper 接口/查询方法，或配合 {@link DataScopeContext} 在服务/控制器层启用；
 * 仅对显式标注且 {@link #enabled()} 为 {@code true} 的查询生效，避免误伤登录认证与基础元数据查询。</p>
 */
@Documented
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface DataScope {

    /**
     * 业务表中表示部门归属的物理列名（默认 {@code department_id}）。
     *
     * @return 部门列名
     */
    String deptColumn() default "department_id";

    /**
     * 业务表中表示数据归属人（用于 {@code SELF_ONLY} 过滤）的物理列名（默认 {@code user_id}；
     * 若配置为 {@code created_by} 则自动按当前登录账号名匹配）。
     *
     * @return 用户归属列名
     */
    String userColumn() default "user_id";

    /**
     * 可选目标物理表名过滤（设置后仅对该物理表生效，绝不误伤同线程内触发的关联表或审计日志查询；
     * 留空时默认对当前映射语句的主表生效）。
     *
     * @return 目标物理表名（如 {@code bf_iam_user}）
     */
    String tableName() default "";

    /**
     * 可选 SQL 表别名过滤（多表 JOIN 时仅向指定别名的表追加行级条件；留空表示作用于主表）。
     *
     * @return 目标表别名
     */
    String tableAlias() default "";

    /**
     * 是否启用行级数据权限过滤（设为 {@code false} 可在特定 Mapper 方法上显式关闭类级注解继承）。
     *
     * @return 启用返回 {@code true}
     */
    boolean enabled() default true;
}
