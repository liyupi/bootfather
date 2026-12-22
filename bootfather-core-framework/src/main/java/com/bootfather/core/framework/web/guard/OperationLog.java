package com.bootfather.core.framework.web.guard;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明式操作审计日志注解（二次开发零样板代码即可自动留痕至 {@code bf_iam_audit_log}）。
 *
 * <p>拦截器在请求结束后通过 {@link OperationLogRecorder} 能力缝隙写入审计表，保持框架层与 IAM 模块解耦。</p>
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface OperationLog {

    /**
     * 所属业务模块标识（如 {@code IAM} / {@code INFRA} / {@code AI}）。
     *
     * @return 模块编码
     */
    String module();

    /**
     * 具体业务动作编码（如 {@code EXPORT_USERS} / {@code CLEAR_L1_CACHE}）。
     *
     * @return 动作编码
     */
    String action();

    /**
     * 可选中文操作摘要说明。
     *
     * @return 操作摘要
     */
    String description() default "";
}
