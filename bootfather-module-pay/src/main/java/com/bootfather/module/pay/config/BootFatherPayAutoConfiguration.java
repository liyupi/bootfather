package com.bootfather.module.pay.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;

/**
 * BootFather 统一支付中心插件自动装配入口（微信支付 / 支付宝 / Stripe 下单、HMAC 验签回调、幂等入账与对账）。
 *
 * <p>受 {@code bootfather.plugins.pay.enabled} 严格门控，关闭或移除依赖后核心底座零报错启动。</p>
 */
@AutoConfiguration
@ConditionalOnProperty(
        prefix = "bootfather.plugins.pay",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
@EnableConfigurationProperties(PayPluginProperties.class)
@MapperScan("com.bootfather.module.pay.mapper")
@ComponentScan("com.bootfather.module.pay")
public class BootFatherPayAutoConfiguration {
}
