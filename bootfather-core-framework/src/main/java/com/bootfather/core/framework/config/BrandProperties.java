package com.bootfather.core.framework.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 集中化品牌标识配置。
 *
 * <p>所有后端接口元信息、OpenAPI 文档标题、邮件/通知落款均统一引用本配置类，
 * 避免品牌字符串散落全仓，确保任何时候均可通过配置完成无痛品牌定制。</p>
 */
@Validated
@ConfigurationProperties(prefix = "bootfather.brand")
public class BrandProperties {

    /** 英文主品牌名称。 */
    @NotBlank
    private String name = "BootFather";

    /** 中文定位副标题。 */
    @NotBlank
    private String subtitle = "AI 应用开发底座与模板平台";

    /** 官方站点地址。 */
    @NotBlank
    private String homepage = "https://bootfather.com";

    /** 协议与版权声明。 */
    @NotBlank
    private String copyright = "Copyright (c) 2026 BootFather Contributors";

    /** 平台契约版本号。 */
    @NotBlank
    private String specVersion = "1.0.0";

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSubtitle() {
        return subtitle;
    }

    public void setSubtitle(String subtitle) {
        this.subtitle = subtitle;
    }

    public String getHomepage() {
        return homepage;
    }

    public void setHomepage(String homepage) {
        this.homepage = homepage;
    }

    public String getCopyright() {
        return copyright;
    }

    public void setCopyright(String copyright) {
        this.copyright = copyright;
    }

    public String getSpecVersion() {
        return specVersion;
    }

    public void setSpecVersion(String specVersion) {
        this.specVersion = specVersion;
    }
}
