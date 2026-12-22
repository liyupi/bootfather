package com.bootfather.core.framework.sensitive;

import com.fasterxml.jackson.annotation.JacksonAnnotationsInside;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import tools.jackson.databind.annotation.JsonSerialize;

/**
 * 声明式 DTO 敏感字段自动脱敏注解（基于 Jackson 3 {@link SensitiveValueSerializer}）。
 *
 * <p>标注于 REST 响应 DTO 字段或 Record 组件上后，JSON 序列化阶段自动按指定 {@link SensitiveStrategy} 脱敏；
 * 默认对所有调用方强制脱敏，仅在显式配置 {@link #bypassRoles()} 且当前操作人命中豁免角色时才输出原文。</p>
 */
@Documented
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@JacksonAnnotationsInside
@JsonSerialize(using = SensitiveValueSerializer.class)
public @interface Sensitive {

    /**
     * 敏感数据脱敏策略类型。
     *
     * @return 脱敏策略
     */
    SensitiveStrategy value();

    /**
     * 可选允许查看原文的角色编码白名单（默认空数组表示对全部角色强制脱敏）。
     *
     * @return 允许豁免脱敏的角色编码列表
     */
    String[] bypassRoles() default {};
}
