package com.bootfather.core.framework.persistence;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.datascope.BootFatherDataScopeHandler;
import com.bootfather.core.framework.datascope.DataScopeContextProvider;
import com.bootfather.core.framework.datascope.DataScopeInterceptorCustomizer;
import com.bootfather.core.framework.monitor.RuntimePerformanceTracker;
import com.bootfather.core.framework.monitor.SlowSqlMonitorInterceptor;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * MyBatis-Plus Boot 4 双库方言与安全插件自动装配。
 */
@AutoConfiguration
public class BootFatherPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public DatabaseDialectDetector databaseDialectDetector(
            ObjectProvider<DataSource> dataSourceProvider,
            @Value("${spring.datasource.url:}") String datasourceUrl) {
        return new DatabaseDialectDetector(dataSourceProvider.getIfAvailable(), datasourceUrl);
    }

    @Bean
    @ConditionalOnMissingBean
    public AuditableMetaObjectHandler auditableMetaObjectHandler(
            ObjectProvider<OperatorContextProvider> operatorProvider) {
        OperatorContextProvider resolved = operatorProvider.getIfAvailable(() -> new OperatorContextProvider() {
        });
        return new AuditableMetaObjectHandler(resolved);
    }

    @Bean
    @ConditionalOnMissingBean
    public BootFatherDataScopeHandler bootFatherDataScopeHandler(
            ObjectProvider<DataScopeContextProvider> contextProvider) {
        return new BootFatherDataScopeHandler(contextProvider.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public DataScopeInterceptorCustomizer dataScopeInterceptorCustomizer(
            BootFatherDataScopeHandler dataScopeHandler) {
        return new DataScopeInterceptorCustomizer(dataScopeHandler);
    }

    /**
     * 装配 MyBatis-Plus 拦截器链。
     *
     * <p>顺序铁律：租户/数据权限拦截器必须在 {@link PaginationInnerInterceptor} 之前注册，
     * 否则分页 COUNT 语句将漏掉租户隔离条件导致统计越权。</p>
     */
    @Bean
    @ConditionalOnBean(DataSource.class)
    @ConditionalOnMissingBean
    public MybatisPlusInterceptor mybatisPlusInterceptor(
            DatabaseDialectDetector dialectDetector,
            ObjectProvider<MyBatisPlusInterceptorCustomizer> customizers) {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        customizers.orderedStream().forEach(c -> c.customizeBeforePagination(interceptor));

        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(
                dialectDetector.getActiveVendor().mybatisDbType());
        pagination.setMaxLimit(500L);
        interceptor.addInnerInterceptor(pagination);
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        // 阻止误操作引发的全表 UPDATE / DELETE 灾难
        interceptor.addInnerInterceptor(new BlockAttackInnerInterceptor());
        return interceptor;
    }

    @Bean
    @ConditionalOnBean(DataSource.class)
    @ConditionalOnMissingBean
    public SlowSqlMonitorInterceptor slowSqlMonitorInterceptor(
            ObjectProvider<RuntimePerformanceTracker> trackerProvider) {
        return new SlowSqlMonitorInterceptor(trackerProvider);
    }
}
