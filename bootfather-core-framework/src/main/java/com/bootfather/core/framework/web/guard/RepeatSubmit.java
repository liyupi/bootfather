package com.bootfather.core.framework.web.guard;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明式接口防重提交注解（基于操作人 + 请求路径 + 查询指纹的短窗口幂等互斥）。
 *
 * <p>在设定时间窗口内拦截同一主体重复提交写请求，直接返回 HTTP 409 ({@code B0409})。</p>
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RepeatSubmit {

    /**
     * 防重窗口时长（单位：毫秒，默认 2000ms）。
     *
     * @return 防重窗口毫秒数
     */
    long intervalMs() default 2000L;

    /**
     * 命中重复提交时的提示文案。
     *
     * @return 提示文案
     */
    String message() default "操作过于频繁，请勿重复提交";
}
