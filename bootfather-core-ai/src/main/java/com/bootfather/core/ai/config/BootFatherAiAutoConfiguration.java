package com.bootfather.core.ai.config;

import com.bootfather.core.ai.mcp.seam.DefaultHighRiskToolApprovalSeam;
import com.bootfather.core.ai.mcp.seam.HighRiskToolApprovalSeam;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;

/**
 * BootFather AI 治理核心模块自动装配入口（纯净领域契约、安全护栏瀑布流、网关编排、权限感知 RAG、
 * 双向受控 MCP 与 Agent 工作流编排）。
 */
@AutoConfiguration
@MapperScan({
        "com.bootfather.core.ai.mapper",
        "com.bootfather.core.ai.rag.mapper",
        "com.bootfather.core.ai.mcp.mapper",
        "com.bootfather.core.ai.agent.mapper"
})
@ComponentScan("com.bootfather.core.ai")
public class BootFatherAiAutoConfiguration {

    /**
     * 默认高危 MCP 工具审批能力缝隙实现（待 Stage 8 审批工作流插件按需覆盖替换）。
     *
     * @return 默认记录态 {@link HighRiskToolApprovalSeam}
     */
    @Bean
    @ConditionalOnMissingBean(HighRiskToolApprovalSeam.class)
    public HighRiskToolApprovalSeam highRiskToolApprovalSeam() {
        return new DefaultHighRiskToolApprovalSeam();
    }
}
