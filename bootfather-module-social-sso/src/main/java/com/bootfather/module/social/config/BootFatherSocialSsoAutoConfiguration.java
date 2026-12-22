package com.bootfather.module.social.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;

/**
 * BootFather 社交 SSO 与企业群机器人通知插件自动装配入口（微信 / 企微 / 钉钉 / 飞书）。
 *
 * <p>受 {@code bootfather.plugins.social-sso.enabled} 严格门控，关闭或移除依赖后核心底座零报错启动。</p>
 */
@AutoConfiguration
@ConditionalOnProperty(
        prefix = "bootfather.plugins.social-sso",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
@EnableConfigurationProperties(SocialSsoPluginProperties.class)
@MapperScan("com.bootfather.module.social.mapper")
@ComponentScan("com.bootfather.module.social")
public class BootFatherSocialSsoAutoConfiguration {
}
