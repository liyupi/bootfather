package com.bootfather.core.framework.openapi;

import com.bootfather.core.framework.config.BrandProperties;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * OpenAPI 3.1 / Scalar 文档自动装配（统一复用 {@link BrandProperties} 集中品牌配置）。
 */
@AutoConfiguration
public class BootFatherOpenApiConfiguration {

    public static final String SECURITY_SCHEME_NAME = "BearerToken";

    @Bean
    @ConditionalOnMissingBean(OpenAPI.class)
    public OpenAPI bootFatherOpenApi(BrandProperties brand) {
        return new OpenAPI()
                .info(new Info()
                        .title(brand.getName() + " OpenAPI 3.1")
                        .description(brand.getSubtitle() + " — 统一契约驱动的企业级 AI 开发底座 REST API")
                        .version(brand.getSpecVersion())
                        .contact(new Contact().name(brand.getName()).url(brand.getHomepage()))
                        .license(new License().name("MIT").url("https://opensource.org/licenses/MIT")))
                .addSecurityItem(new SecurityRequirement().addList(SECURITY_SCHEME_NAME))
                .components(new Components().addSecuritySchemes(SECURITY_SCHEME_NAME,
                        new SecurityScheme()
                                .name("Authorization")
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("Sa-Token")));
    }
}
