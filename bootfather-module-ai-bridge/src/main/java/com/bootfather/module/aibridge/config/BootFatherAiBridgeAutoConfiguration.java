package com.bootfather.module.aibridge.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;

/**
 * BootFather 外部 AI 编排桥接插件自动装配入口（纳管 Dify Workflow / RAGFlow Retriever / 阿里百炼 App）。
 *
 * <p>受 {@code bootfather.plugins.ai-bridge.enabled} 严格门控，关闭或移除依赖后核心服务零报错启动。</p>
 */
@AutoConfiguration
@ConditionalOnProperty(
        prefix = "bootfather.plugins.ai-bridge",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
@EnableConfigurationProperties(AiBridgePluginProperties.class)
@MapperScan("com.bootfather.module.aibridge.mapper")
@ComponentScan("com.bootfather.module.aibridge")
public class BootFatherAiBridgeAutoConfiguration {
}
