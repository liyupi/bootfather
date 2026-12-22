package com.bootfather.core.framework.datascope;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.DataPermissionInterceptor;
import com.bootfather.core.framework.persistence.MyBatisPlusInterceptorCustomizer;
import org.springframework.core.Ordered;

/**
 * 行级数据权限 MyBatis-Plus 拦截器扩展点（排在多租户拦截器 +10 之后、分页拦截器之前）。
 */
public class DataScopeInterceptorCustomizer implements MyBatisPlusInterceptorCustomizer, Ordered {

    private final BootFatherDataScopeHandler dataScopeHandler;

    public DataScopeInterceptorCustomizer(BootFatherDataScopeHandler dataScopeHandler) {
        this.dataScopeHandler = dataScopeHandler;
    }

    @Override
    public void customizeBeforePagination(MybatisPlusInterceptor interceptor) {
        interceptor.addInnerInterceptor(new DataPermissionInterceptor(dataScopeHandler));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 20;
    }
}
