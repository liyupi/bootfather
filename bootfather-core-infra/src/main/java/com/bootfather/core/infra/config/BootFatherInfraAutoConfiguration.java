package com.bootfather.core.infra.config;

import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.infra.notify.AuditingNotificationChannelDecorator;
import com.bootfather.core.infra.notify.LoggingFallbackNotificationProvider;
import com.bootfather.core.infra.notify.NotificationChannelSeam;
import com.bootfather.core.infra.notify.NotificationMailProperties;
import com.bootfather.core.infra.notify.SmtpMailNotificationProvider;
import com.bootfather.core.infra.service.InfraNotifyLogService;
import com.bootfather.core.infra.storage.LocalDiskStorageProvider;
import com.bootfather.core.infra.storage.ObjectStorageProvider;
import com.bootfather.core.infra.storage.S3CompatibleStorageProvider;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;

/**
 * BootFather 通用基础设施模块（字典、参数/FastExcel、对象存储缝隙、公告 SSE、定时任务、SMTP/通知缝隙）自动装配入口。
 */
@AutoConfiguration
@EnableConfigurationProperties({ObjectStorageProperties.class, NotificationMailProperties.class})
@MapperScan("com.bootfather.core.infra.mapper")
@ComponentScan("com.bootfather.core.infra")
public class BootFatherInfraAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ObjectStorageProvider.class)
    @ConditionalOnProperty(prefix = "bootfather.storage", name = "provider", havingValue = "s3")
    public ObjectStorageProvider s3CompatibleStorageProvider(
            ObjectStorageProperties properties,
            ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        return new S3CompatibleStorageProvider(
                properties,
                outboundUrlGuardProvider.getIfAvailable(OutboundUrlGuard::strictDefault));
    }

    @Bean
    @ConditionalOnMissingBean(ObjectStorageProvider.class)
    public ObjectStorageProvider localDiskStorageProvider(ObjectStorageProperties properties) {
        return new LocalDiskStorageProvider(properties);
    }

    @Bean
    @ConditionalOnMissingBean(NotificationChannelSeam.class)
    @ConditionalOnProperty(prefix = "bootfather.notify.mail", name = "enabled", havingValue = "true")
    public NotificationChannelSeam smtpMailNotificationProvider(
            NotificationMailProperties properties,
            ObjectProvider<InfraNotifyLogService> notifyLogServiceProvider) {
        return new AuditingNotificationChannelDecorator(
                new SmtpMailNotificationProvider(properties), notifyLogServiceProvider);
    }

    @Bean
    @ConditionalOnMissingBean(NotificationChannelSeam.class)
    public NotificationChannelSeam loggingFallbackNotificationProvider(
            ObjectProvider<InfraNotifyLogService> notifyLogServiceProvider) {
        return new AuditingNotificationChannelDecorator(
                new LoggingFallbackNotificationProvider(), notifyLogServiceProvider);
    }
}
