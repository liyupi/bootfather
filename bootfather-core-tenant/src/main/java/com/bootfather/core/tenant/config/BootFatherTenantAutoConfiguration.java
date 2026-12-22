package com.bootfather.core.tenant.config;

import cn.dev33.satoken.stp.StpInterface;
import com.bootfather.core.auth.config.BootFatherAuthAutoConfiguration;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.persistence.BootFatherPersistenceAutoConfiguration;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.tenant.context.TenantAwareStpInterface;
import com.bootfather.core.tenant.context.TenantOperatorContextProvider;
import com.bootfather.core.tenant.filter.TenantResolutionFilter;
import com.bootfather.core.tenant.mapper.TenantAccountMapper;
import com.bootfather.core.tenant.persistence.TenantLineInterceptorCustomizer;
import com.bootfather.core.tenant.service.DefaultTenantLifecycleAdapter;
import com.bootfather.core.tenant.service.TenantPackageService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import tools.jackson.databind.ObjectMapper;

/**
 * BootFather 可开关多租户隔离模块自动装配入口。
 *
 * <p>为何声明在 {@link BootFatherAuthAutoConfiguration} 与 {@link BootFatherPersistenceAutoConfiguration} 之前：
 * 当 {@code bootfather.tenant.enabled=true} 时，优先注册租户感知的 {@link OperatorContextProvider}、
 * {@link StpInterface} 与 {@link TenantLineInterceptorCustomizer}；当开关设为 {@code false} 时，
 * 上述多租户拦截与解析 Bean 均不装载，零残留退回单租户模式。</p>
 */
@AutoConfiguration(before = {BootFatherAuthAutoConfiguration.class, BootFatherPersistenceAutoConfiguration.class})
@EnableConfigurationProperties(TenantProperties.class)
@MapperScan("com.bootfather.core.tenant.mapper")
@ComponentScan("com.bootfather.core.tenant")
public class BootFatherTenantAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "bootfather.tenant", name = "enabled", havingValue = "true", matchIfMissing = true)
    public TenantResolutionFilter tenantResolutionFilter(
            TenantProperties properties,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider) {
        return new TenantResolutionFilter(
                properties,
                objectMapperProvider.getIfAvailable(ObjectMapper::new),
                tenantLifecycleProvider);
    }

    @Bean
    @ConditionalOnMissingBean(TenantLifecycleSeam.class)
    @ConditionalOnProperty(prefix = "bootfather.tenant", name = "enabled", havingValue = "true", matchIfMissing = true)
    public TenantLifecycleSeam tenantLifecycleSeam(TenantAccountMapper tenantAccountMapper,
                                                   TenantPackageService tenantPackageService,
                                                   ObjectProvider<MultiLevelCacheService> cacheServiceProvider) {
        return new DefaultTenantLifecycleAdapter(
                tenantAccountMapper, tenantPackageService, cacheServiceProvider.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "bootfather.tenant", name = "enabled", havingValue = "true", matchIfMissing = true)
    public TenantLineInterceptorCustomizer tenantLineInterceptorCustomizer(TenantProperties properties) {
        return new TenantLineInterceptorCustomizer(properties);
    }

    @Bean
    @ConditionalOnMissingBean(OperatorContextProvider.class)
    @ConditionalOnProperty(prefix = "bootfather.tenant", name = "enabled", havingValue = "true", matchIfMissing = true)
    public OperatorContextProvider tenantOperatorContextProvider(TenantProperties properties) {
        return new TenantOperatorContextProvider(properties);
    }

    @Bean
    @ConditionalOnMissingBean(StpInterface.class)
    @ConditionalOnProperty(prefix = "bootfather.tenant", name = "enabled", havingValue = "true", matchIfMissing = true)
    public StpInterface tenantAwareStpInterface(ObjectProvider<IdentityDirectorySeam> directoryProvider) {
        return new TenantAwareStpInterface(directoryProvider);
    }
}
