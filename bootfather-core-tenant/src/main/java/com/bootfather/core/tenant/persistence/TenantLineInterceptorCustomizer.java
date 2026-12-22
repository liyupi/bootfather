package com.bootfather.core.tenant.persistence;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.bootfather.core.framework.persistence.MyBatisPlusInterceptorCustomizer;
import com.bootfather.core.tenant.config.TenantProperties;
import com.bootfather.core.tenant.context.TenantContext;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import org.springframework.core.Ordered;

/**
 * MyBatis-Plus 多租户行级 SQL 拦截器扩展点实现。
 *
 * <p>仅在 {@code bootfather.tenant.enabled=true} 时由自动装配注册，确保在分页插件之前注入
 * {@link TenantLineInnerInterceptor}，避免分页 COUNT 语句漏掉租户过滤条件。</p>
 */
public class TenantLineInterceptorCustomizer implements MyBatisPlusInterceptorCustomizer, Ordered {

    private static final String TENANT_ID_COLUMN = "tenant_id";

    private final TenantProperties properties;

    public TenantLineInterceptorCustomizer(TenantProperties properties) {
        this.properties = properties;
    }

    @Override
    public void customizeBeforePagination(MybatisPlusInterceptor interceptor) {
        interceptor.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantLineHandler() {
            @Override
            public Expression getTenantId() {
                Long activeTenant = TenantContext.getTenantId();
                return new LongValue(activeTenant == null ? properties.getDefaultTenantId() : activeTenant);
            }

            @Override
            public String getTenantIdColumn() {
                return TENANT_ID_COLUMN;
            }

            @Override
            public boolean ignoreTable(String tableName) {
                return TenantContext.isIgnored() || properties.isIgnoredTable(tableName);
            }
        }));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }
}
