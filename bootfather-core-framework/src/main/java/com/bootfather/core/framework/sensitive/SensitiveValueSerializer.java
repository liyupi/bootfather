package com.bootfather.core.framework.sensitive;

import java.util.Collections;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

/**
 * Jackson 3 敏感字段脱敏序列化器（配合 {@link Sensitive} 注解使用）。
 */
public class SensitiveValueSerializer extends ValueSerializer<String> {

    private final SensitiveStrategy strategy;
    private final Set<String> bypassRoles;

    /**
     * Jackson 反射实例化所需的无参构造器。
     */
    public SensitiveValueSerializer() {
        this(null, Collections.emptySet());
    }

    /**
     * 绑定具体脱敏策略与可选角色白名单的上下文序列化器构造器。
     *
     * @param strategy    脱敏策略
     * @param bypassRoles 允许豁免脱敏的角色集合
     */
    public SensitiveValueSerializer(SensitiveStrategy strategy, Set<String> bypassRoles) {
        this.strategy = strategy;
        this.bypassRoles = bypassRoles == null || bypassRoles.isEmpty()
                ? Collections.emptySet()
                : Set.copyOf(bypassRoles);
    }

    @Override
    public ValueSerializer<?> createContextual(SerializationContext ctxt, BeanProperty property) {
        if (property == null) {
            return this;
        }
        Sensitive annotation = property.getAnnotation(Sensitive.class);
        if (annotation == null) {
            annotation = property.getContextAnnotation(Sensitive.class);
        }
        if (annotation == null) {
            return ctxt.findContentValueSerializer(property.getType(), property);
        }
        Set<String> roles = annotation.bypassRoles().length == 0
                ? Collections.emptySet()
                : Set.of(annotation.bypassRoles());
        return new SensitiveValueSerializer(annotation.value(), roles);
    }

    @Override
    public void serialize(String value, JsonGenerator gen, SerializationContext ctxt) throws JacksonException {
        if (value == null) {
            gen.writeNull();
            return;
        }
        if (strategy == null || value.isBlank() || shouldBypass()) {
            gen.writeString(value);
            return;
        }
        gen.writeString(strategy.mask(value));
    }

    private boolean shouldBypass() {
        if (bypassRoles.isEmpty()) {
            return false;
        }
        Set<String> currentRoles = SensitiveMaskingContext.currentRoles();
        if (currentRoles.isEmpty()) {
            return false;
        }
        Long currentTenantId = SensitiveMaskingContext.currentTenantId();
        boolean isPlatformTenant = Long.valueOf(0L).equals(currentTenantId == null ? 0L : currentTenantId);
        for (String allowed : bypassRoles) {
            // SUPER_ADMIN 脱敏豁免严格限定平台租户 0，杜绝子租户同名伪造角色绕过脱敏
            if ("SUPER_ADMIN".equalsIgnoreCase(allowed) && !isPlatformTenant) {
                continue;
            }
            if (currentRoles.contains(allowed)) {
                return true;
            }
        }
        return false;
    }
}
