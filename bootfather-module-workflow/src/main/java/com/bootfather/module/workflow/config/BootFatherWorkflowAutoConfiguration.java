package com.bootfather.module.workflow.config;

import com.bootfather.core.ai.config.BootFatherAiAutoConfiguration;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.ComponentScan;

/**
 * BootFather 轻量级审批流与高危 AI 工具人工介入（HITL）审批插件自动装配入口。
 *
 * <p>为何声明在 {@link BootFatherAiAutoConfiguration} 之前：当 {@code bootfather.plugins.workflow.enabled=true}
 * 时，优先注册 {@code WorkflowHighRiskToolApprovalAdapter} 覆盖 {@code core-ai} 默认记录态缝隙实现；
 * 当关闭开关或卸载本模块时，{@code core-ai} 无缝退回默认 {@code DefaultHighRiskToolApprovalSeam}。</p>
 */
@AutoConfiguration(before = BootFatherAiAutoConfiguration.class)
@ConditionalOnProperty(prefix = "bootfather.plugins.workflow", name = "enabled", havingValue = "true", matchIfMissing = true)
@MapperScan("com.bootfather.module.workflow.mapper")
@ComponentScan("com.bootfather.module.workflow")
public class BootFatherWorkflowAutoConfiguration {
}
