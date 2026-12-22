package com.bootfather.core.framework.web.guard;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明式接口限流注解（支持分布式 Redisson 计数与离线本地 Caffeine 自动降级）。
 *
 * <p>适用于登录、AI 对话、导出、验证码等高频或高成本接口，超出阈值直接返回 HTTP 429 ({@code B0429})。</p>
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimit {

    /**
     * 时间窗口内允许的最大请求数。
     *
     * @return 最大请求数
     */
    int maxRequests() default 60;

    /**
     * 限流统计时间窗口（单位：秒）。
     *
     * @return 窗口秒数
     */
    int windowSeconds() default 60;

    /**
     * 限流隔离维度（IP / 当前登录用户 / 全局）。
     *
     * @return 限流维度
     */
    KeyScope keyScope() default KeyScope.IP;

    /**
     * 触发限流时的自定义提示文案（留空则使用默认错误码文案）。
     *
     * @return 提示文案
     */
    String message() default "";

    /**
     * 限流键隔离维度。
     */
    enum KeyScope {
        /** 按客户端 IP 隔离。 */
        IP,
        /** 按当前登录用户 ID 隔离（未登录回退 IP）。 */
        USER,
        /** 全站点接口级共享配额。 */
        GLOBAL
    }
}
