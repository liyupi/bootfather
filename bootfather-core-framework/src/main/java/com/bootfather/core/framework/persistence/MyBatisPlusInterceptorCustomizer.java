package com.bootfather.core.framework.persistence;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;

/**
 * MyBatis-Plus 拦截器扩展点（Capability Seam）。
 *
 * <p>供 {@code core-tenant} 等可选模块在分页拦截器之前注入多租户或数据权限拦截器，
 * 实现“开启模块即自动生效，卸载模块零残余”。</p>
 */
@FunctionalInterface
public interface MyBatisPlusInterceptorCustomizer {

    /**
     * 在分页与乐观锁拦截器之前向主拦截器链注册自定义内部拦截器。
     *
     * @param interceptor MyBatis-Plus 主拦截器
     */
    void customizeBeforePagination(MybatisPlusInterceptor interceptor);
}
