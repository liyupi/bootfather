package com.bootfather.core.ai.mcp.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明一个受控暴露给本地与远程 MCP Server 的平台工具方法。
 *
 * <p>所有被该注解标记的方法由 {@code McpToolRegistry} 启动时自动扫描注册，每次调用前均强制校验
 * {@link #requiredPermission()}、按 {@link #requireApproval()} 走高危审批缝隙并写入不可篡改的
 * {@code bf_ai_event_log} 审计记录。</p>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface BootFatherMcpTool {

    /**
     * 工具全局唯一标识（推荐采用点分命名，如 {@code platform.health.summary}）。
     *
     * @return 工具名称
     */
    String name();

    /**
     * 工具用途说明（供模型决策与 MCP {@code tools/list} 契约展示）。
     *
     * @return 工具描述
     */
    String description();

    /**
     * 调用该工具所需的细粒度 Sa-Token 权限码（超级管理员自动放行）。
     *
     * @return 所需权限码
     */
    String requiredPermission() default "ai:mcp:use";

    /**
     * 工具风险等级（{@code LOW} / {@code MEDIUM} / {@code HIGH}）。
     *
     * @return 风险等级
     */
    String riskLevel() default "LOW";

    /**
     * 是否需要高危操作审批缝隙介导（默认 {@code false}）。
     *
     * @return 是否要求审批
     */
    boolean requireApproval() default false;
}
