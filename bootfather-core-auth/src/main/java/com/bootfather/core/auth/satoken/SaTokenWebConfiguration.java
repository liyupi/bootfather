package com.bootfather.core.auth.satoken;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.router.SaRouter;
import cn.dev33.satoken.stp.StpUtil;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Sa-Token 默认强鉴权 WebMVC 拦截配置。
 *
 * <p>默认拒绝策略：对所有 {@code /api/v1/**} 强制校验登录态并开启 {@code @SaCheckPermission} / {@code @SaCheckRole}
 * 注解鉴权，仅放行 {@link SecurityBaselineProperties#getPublicPaths()} 中显式声明的最小白名单。</p>
 */
public class SaTokenWebConfiguration implements WebMvcConfigurer {

    private final SecurityBaselineProperties properties;

    public SaTokenWebConfiguration(SecurityBaselineProperties properties) {
        this.properties = properties;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        String[] excludes = properties.getPublicPaths().toArray(String[]::new);
        registry.addInterceptor(new SaInterceptor(handler -> SaRouter
                        .match("/api/v1/**")
                        .notMatch(excludes)
                        .check(r -> StpUtil.checkLogin())))
                .addPathPatterns("/api/v1/**")
                .excludePathPatterns(excludes)
                .order(Ordered.HIGHEST_PRECEDENCE + 100);
    }
}
