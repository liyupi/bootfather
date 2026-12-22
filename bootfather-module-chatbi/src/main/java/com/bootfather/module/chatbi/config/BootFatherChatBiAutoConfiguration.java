package com.bootfather.module.chatbi.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.ComponentScan;

/**
 * BootFather 安全 ChatBI 业务插件自动装配入口（可插拔可逆装配）。
 *
 * <p>当 {@code bootfather.plugins.chatbi.enabled=false} 或移除本模块依赖时，所有 Mapper、
 * AST 校验器、领域服务与控制器均不装配，主工程零报错运行。</p>
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "bootfather.plugins.chatbi", name = "enabled", havingValue = "true", matchIfMissing = true)
@MapperScan("com.bootfather.module.chatbi.mapper")
@ComponentScan("com.bootfather.module.chatbi")
public class BootFatherChatBiAutoConfiguration {
}
