package com.bootfather.core.framework.config;

import com.bootfather.core.framework.cache.BootFatherRedisProperties;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.event.DomainEventPublisher;
import com.bootfather.core.framework.exception.GlobalExceptionHandler;
import com.bootfather.core.framework.json.JsSafeLongSerializer;
import com.bootfather.core.framework.monitor.ApiPerformanceTrackingFilter;
import com.bootfather.core.framework.monitor.RuntimePerformanceTracker;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.framework.security.OutboundUrlProperties;
import com.bootfather.core.framework.trace.TraceIdFilter;
import com.bootfather.core.framework.web.guard.BootFatherWebGuardInterceptor;
import com.bootfather.core.framework.web.guard.CachedBodyRequestFilter;
import com.bootfather.core.framework.web.guard.OperationLogRecorder;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.module.SimpleModule;

/**
 * BootFather 核心框架基础能力自动装配入口。
 */
@AutoConfiguration
@EnableConfigurationProperties({
        BrandProperties.class,
        TelemetryProperties.class,
        OutboundUrlProperties.class
})
public class BootFatherFrameworkAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public OutboundUrlGuard outboundUrlGuard(OutboundUrlProperties properties) {
        return new OutboundUrlGuard(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public TraceIdFilter traceIdFilter() {
        return new TraceIdFilter();
    }

    @Bean
    @ConditionalOnMissingBean
    public RuntimePerformanceTracker runtimePerformanceTracker() {
        return new RuntimePerformanceTracker();
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    public ApiPerformanceTrackingFilter apiPerformanceTrackingFilter(RuntimePerformanceTracker tracker) {
        return new ApiPerformanceTrackingFilter(tracker);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    public CachedBodyRequestFilter cachedBodyRequestFilter() {
        return new CachedBodyRequestFilter();
    }

    @Bean
    @ConditionalOnMissingBean
    public GlobalExceptionHandler globalExceptionHandler() {
        return new GlobalExceptionHandler();
    }

    @Bean
    @ConditionalOnMissingBean
    public DomainEventPublisher domainEventPublisher(ApplicationEventPublisher publisher) {
        return new DomainEventPublisher(publisher);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    public BootFatherWebGuardInterceptor bootFatherWebGuardInterceptor(
            ObjectProvider<RedissonClient> redissonProvider,
            ObjectProvider<OperatorContextProvider> operatorProvider,
            ObjectProvider<OperationLogRecorder> logRecorderProvider,
            ObjectProvider<BootFatherRedisProperties> redisPropertiesProvider,
            @Value("${bootfather.security.trust-forward-headers:false}") boolean trustForwardHeaders) {
        String keyPrefix = redisPropertiesProvider.getIfAvailable() != null
                ? redisPropertiesProvider.getIfAvailable().getKeyPrefix()
                : "bootfather";
        return new BootFatherWebGuardInterceptor(
                redissonProvider.getIfAvailable(),
                operatorProvider.getIfAvailable(),
                logRecorderProvider.getIfAvailable(),
                keyPrefix,
                trustForwardHeaders);
    }

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    public WebMvcConfigurer bootFatherWebGuardMvcConfigurer(BootFatherWebGuardInterceptor interceptor) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                // 显式排在 SaInterceptor（HIGHEST_PRECEDENCE + 100）之后，确保未登录 401 不会误消费防重放锁或写入匿名审计日志
                registry.addInterceptor(interceptor)
                        .addPathPatterns("/api/**")
                        .order(Ordered.HIGHEST_PRECEDENCE + 200);
            }
        };
    }

    /**
     * 为 Spring Boot 4 全局 Jackson 3 {@code JsonMapper} 注册 64 位雪花主键防丢精度模块。
     *
     * @return JsonMapper 构建定制器
     */
    @Bean
    @ConditionalOnClass(JsonMapperBuilderCustomizer.class)
    public JsonMapperBuilderCustomizer bootFatherJsSafeLongCustomizer() {
        return builder -> {
            SimpleModule safeLongModule = new SimpleModule("BootFatherJsSafeLongModule");
            safeLongModule.addSerializer(Long.class, JsSafeLongSerializer.INSTANCE);
            safeLongModule.addSerializer(Long.TYPE, JsSafeLongSerializer.INSTANCE);
            builder.addModule(safeLongModule);
        };
    }
}
