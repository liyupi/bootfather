package com.bootfather.core.auth.config;

import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.stp.StpInterface;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.satoken.AuthExceptionHandler;
import com.bootfather.core.auth.satoken.BootFatherStpInterface;
import com.bootfather.core.auth.satoken.RedissonSaTokenDao;
import com.bootfather.core.auth.satoken.SaTokenOperatorContextProvider;
import com.bootfather.core.auth.satoken.SaTokenWebConfiguration;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.auth.security.LoginAttemptGuard;
import com.bootfather.core.auth.security.LoginCaptchaService;
import com.bootfather.core.auth.security.PasswordPolicyValidator;
import com.bootfather.core.auth.security.PathNormalizationSecurityFilter;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.auth.security.Sm4KeySecurityGuard;
import com.bootfather.core.auth.service.AuthService;
import com.bootfather.core.auth.web.AuthController;
import com.bootfather.core.framework.cache.BootFatherCacheLockAutoConfiguration;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.datascope.DataScopeContext;
import com.bootfather.core.framework.datascope.DataScopeContextProvider;
import com.bootfather.core.framework.seam.RuntimeParamSeam;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.framework.sensitive.SensitiveMaskingContext;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import tools.jackson.databind.ObjectMapper;

/**
 * BootFather 认证、安全基线与 Sa-Token 自动装配。
 */
@AutoConfiguration(after = BootFatherCacheLockAutoConfiguration.class)
@EnableConfigurationProperties(SecurityBaselineProperties.class)
public class BootFatherAuthAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public PasswordPolicyValidator passwordPolicyValidator(SecurityBaselineProperties properties) {
        return new PasswordPolicyValidator(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public LoginAttemptGuard loginAttemptGuard(MultiLevelCacheService cacheService,
                                               SecurityBaselineProperties properties) {
        return new LoginAttemptGuard(cacheService, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public PathNormalizationSecurityFilter pathNormalizationSecurityFilter(
            SecurityBaselineProperties properties,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        return new PathNormalizationSecurityFilter(properties, objectMapperProvider.getIfAvailable(ObjectMapper::new));
    }

    @Bean
    @ConditionalOnBean(RedissonClient.class)
    @ConditionalOnMissingBean(SaTokenDao.class)
    public SaTokenDao redissonSaTokenDao(RedissonClient redissonClient) {
        return new RedissonSaTokenDao(redissonClient);
    }

    @Bean
    @ConditionalOnMissingBean(StpInterface.class)
    public StpInterface bootFatherStpInterface(ObjectProvider<IdentityDirectorySeam> directoryProvider) {
        return new BootFatherStpInterface(directoryProvider);
    }

    @Bean
    @ConditionalOnMissingBean(OperatorContextProvider.class)
    public OperatorContextProvider operatorContextProvider() {
        return new SaTokenOperatorContextProvider();
    }

    @Bean
    @ConditionalOnMissingBean(DataScopeContextProvider.class)
    public DataScopeContextProvider dataScopeContextProvider() {
        return () -> AuthContextHelper.currentSubject().map(subject -> new DataScopeContext.ScopeSnapshot(
                subject.dataScope() == null ? "SELF_ONLY" : subject.dataScope().name(),
                subject.userId(),
                subject.username(),
                subject.departmentId(),
                subject.accessibleDeptIds()
        ));
    }

    /**
     * 独立注册 {@code @Sensitive} 脱敏豁免角色提供器，与 {@link DataScopeContextProvider} 解耦，
     * 确保业务项目自定义覆盖 {@code DataScopeContextProvider} 时不会破坏全局 DTO 脱敏上下文。
     */
    @Bean
    @ConditionalOnMissingBean(name = "sensitiveMaskingRolesInitializer")
    public SmartInitializingSingleton sensitiveMaskingRolesInitializer() {
        return () -> {
            SensitiveMaskingContext.registerGlobalTenantIdSupplier(() -> AuthContextHelper.currentSubject()
                    .map(s -> s.tenantId() == null ? 0L : s.tenantId())
                    .orElse(0L));
            SensitiveMaskingContext.registerGlobalRolesSupplier(() -> AuthContextHelper.currentSubject()
                    .map(s -> {
                        if (s.roles() == null || s.roles().isEmpty()) {
                            return Collections.<String>emptySet();
                        }
                        if (s.isPlatformSuperAdmin()) {
                            return Set.copyOf(s.roles());
                        }
                        // 非平台租户剥离任何伪造 SUPER_ADMIN 角色，防止绕过 @Sensitive 脱敏
                        Set<String> filtered = new HashSet<>(s.roles());
                        filtered.removeIf(r -> "SUPER_ADMIN".equalsIgnoreCase(r));
                        return Set.copyOf(filtered);
                    })
                    .orElseGet(Collections::emptySet));
        };
    }

    @Bean
    @ConditionalOnMissingBean
    public Sm4KeySecurityGuard sm4KeySecurityGuard(SecurityBaselineProperties properties, Environment environment) {
        return new Sm4KeySecurityGuard(properties, environment);
    }

    @Bean
    @ConditionalOnMissingBean
    public AuthExceptionHandler authExceptionHandler() {
        return new AuthExceptionHandler();
    }

    @Bean
    @ConditionalOnMissingBean
    public SaTokenWebConfiguration saTokenWebConfiguration(SecurityBaselineProperties properties) {
        return new SaTokenWebConfiguration(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public LoginCaptchaService loginCaptchaService(MultiLevelCacheService cacheService,
                                                   SecurityBaselineProperties properties,
                                                   ObjectProvider<RuntimeParamSeam> runtimeParamSeamProvider) {
        return new LoginCaptchaService(cacheService, properties, runtimeParamSeamProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public AuthService authService(ObjectProvider<IdentityDirectorySeam> directoryProvider,
                                   LoginAttemptGuard loginAttemptGuard,
                                   PasswordPolicyValidator passwordPolicyValidator,
                                   LoginCaptchaService captchaService,
                                   ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider) {
        return new AuthService(directoryProvider, loginAttemptGuard, passwordPolicyValidator,
                captchaService, tenantLifecycleProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public AuthController authController(AuthService authService,
                                         LoginCaptchaService captchaService,
                                         SecurityBaselineProperties properties) {
        return new AuthController(authService, captchaService, properties.isTrustForwardHeaders());
    }
}
