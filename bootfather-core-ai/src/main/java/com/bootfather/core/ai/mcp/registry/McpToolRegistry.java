package com.bootfather.core.ai.mcp.registry;

import com.bootfather.core.ai.mcp.annotation.BootFatherMcpTool;
import com.bootfather.core.ai.mcp.model.McpToolDescriptor;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.ReflectionUtils;

/**
 * 本地受控 MCP 工具注册表。
 *
 * <p>在 Spring 容器所有单例初始化完成后扫描带有 {@link BootFatherMcpTool} 注解的 Bean 方法，
 * 构造统一的 {@link McpToolDescriptor} 与安全反射调用器，彻底避免启动期循环依赖。</p>
 */
@Component
public class McpToolRegistry implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(McpToolRegistry.class);
    private static final String SOURCE_LOCAL = "LOCAL";

    private final ApplicationContext applicationContext;
    private final Map<String, RegisteredTool> tools = new ConcurrentHashMap<>();

    public McpToolRegistry(ApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
    }

    @Override
    public void afterSingletonsInstantiated() {
        String[] beanNames = applicationContext.getBeanDefinitionNames();
        for (String beanName : beanNames) {
            Object bean;
            try {
                bean = applicationContext.getBean(beanName);
            } catch (Exception ignored) {
                // Skip abstract, factory-internal, or prototype definitions that cannot be eagerly instantiated
                continue;
            }
            Class<?> targetClass = AopUtils.getTargetClass(bean);
            if (!targetClass.getName().startsWith("com.bootfather.")) {
                continue;
            }
            for (Method method : ReflectionUtils.getUniqueDeclaredMethods(targetClass)) {
                BootFatherMcpTool annotation = AnnotatedElementUtils.findMergedAnnotation(method, BootFatherMcpTool.class);
                if (annotation == null) {
                    continue;
                }
                registerTool(bean, method, annotation);
            }
        }
        log.info("Registered {} local @BootFatherMcpTool endpoints: {}", tools.size(), tools.keySet());
    }

    /**
     * 按工具名称升序返回全部已注册本地 MCP 工具描述符。
     *
     * @return 本地工具描述符列表
     */
    public List<McpToolDescriptor> listDescriptors() {
        List<McpToolDescriptor> list = new ArrayList<>();
        tools.values().stream()
                .map(RegisteredTool::descriptor)
                .sorted((a, b) -> a.name().compareToIgnoreCase(b.name()))
                .forEach(list::add);
        return list;
    }

    /**
     * 按名称查找已注册的本地工具描述符。
     *
     * @param toolName 工具唯一名称
     * @return 匹配的工具描述符
     */
    public Optional<McpToolDescriptor> findDescriptor(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return Optional.empty();
        }
        RegisteredTool registered = tools.get(toolName.trim());
        return registered == null ? Optional.empty() : Optional.of(registered.descriptor());
    }

    /**
     * 通过安全反射调用指定本地 MCP 工具（调用方 {@code McpService} 必须已完成 RBAC 与审批门禁校验）。
     *
     * @param toolName 工具名称
     * @param args     入参字典
     * @param subject  当前认证主体
     * @return 工具原始返回值
     */
    public Object invoke(String toolName, Map<String, Object> args, AuthSubject subject) {
        RegisteredTool registered = tools.get(toolName);
        if (registered == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "MCP 工具不存在: " + toolName);
        }
        Map<String, Object> safeArgs = args == null ? Collections.emptyMap() : args;
        Method method = registered.method();
        Class<?>[] paramTypes = method.getParameterTypes();
        Object[] callArgs = new Object[paramTypes.length];
        for (int i = 0; i < paramTypes.length; i++) {
            Class<?> type = paramTypes[i];
            if (Map.class.isAssignableFrom(type)) {
                callArgs[i] = safeArgs;
            } else if (AuthSubject.class.isAssignableFrom(type)) {
                callArgs[i] = subject;
            } else {
                callArgs[i] = null;
            }
        }
        try {
            ReflectionUtils.makeAccessible(method);
            return method.invoke(registered.bean(), callArgs);
        } catch (InvocationTargetException ex) {
            Throwable cause = ex.getTargetException();
            if (cause instanceof BootFatherException bfe) {
                throw bfe;
            }
            String message = cause == null ? ex.getMessage() : cause.getMessage();
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "MCP 工具执行失败 [" + toolName + "]: " + message, cause);
        } catch (IllegalAccessException ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "无法反射调用 MCP 工具 [" + toolName + "]", ex);
        }
    }

    private void registerTool(Object bean, Method method, BootFatherMcpTool annotation) {
        String name = annotation.name().trim();
        Map<String, Object> inputSchema = buildDefaultSchema(name);
        McpToolDescriptor descriptor = new McpToolDescriptor(
                name,
                annotation.description(),
                annotation.requiredPermission(),
                annotation.riskLevel(),
                annotation.requireApproval(),
                SOURCE_LOCAL,
                inputSchema
        );
        tools.put(name, new RegisteredTool(descriptor, bean, method));
    }

    private Map<String, Object> buildDefaultSchema(String toolName) {
        Map<String, Object> properties = new LinkedHashMap<>();
        if ("platform.user.lookup".equals(toolName)) {
            properties.put("keyword", Map.of("type", "string", "description", "可选用户检索关键字（自动脱敏）"));
        } else if ("platform.system.reset_cache".equals(toolName)) {
            properties.put("namespace", Map.of("type", "string", "description", "待清理缓存命名空间，默认 all"));
        } else if ("platform.loop.probe".equals(toolName)) {
            properties.put("step", Map.of("type", "integer", "description", "探针步号回显值"));
        }
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("additionalProperties", true);
        return schema;
    }

    private record RegisteredTool(McpToolDescriptor descriptor, Object bean, Method method) {
    }
}
