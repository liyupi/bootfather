package com.bootfather.server.web;

import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.config.BrandProperties;
import com.bootfather.core.framework.persistence.DatabaseDialectDetector;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公开平台元信息接口（显式白名单，仅返回非敏感品牌与运行态探针特征）。
 */
@Tag(name = "Platform Public Meta", description = "平台公开元信息与健康探针接口")
@RestController
@RequestMapping("/api/v1/public")
public class PlatformMetaController {

    private static final String[][] OPTIONAL_PLUGIN_DESCRIPTORS = {
            {"ai-bridge", "bootfather.plugins.ai-bridge.enabled", "com.bootfather.module.aibridge.web.AiBridgeController"},
            {"chatbi", "bootfather.plugins.chatbi.enabled", "com.bootfather.module.chatbi.web.ChatBiController"},
            {"pay", "bootfather.plugins.pay.enabled", "com.bootfather.module.pay.web.PayCenterController"},
            {"social-sso", "bootfather.plugins.social-sso.enabled", "com.bootfather.module.social.web.SocialSsoController"},
            {"workflow", "bootfather.plugins.workflow.enabled", "com.bootfather.module.workflow.web.ApprovalWorkflowController"}
    };

    private final BrandProperties brandProperties;
    private final DatabaseDialectDetector dialectDetector;
    private final MultiLevelCacheService cacheService;
    private final Environment environment;

    public PlatformMetaController(BrandProperties brandProperties,
                                  DatabaseDialectDetector dialectDetector,
                                  MultiLevelCacheService cacheService) {
        this(brandProperties, dialectDetector, cacheService, null);
    }

    @Autowired
    public PlatformMetaController(BrandProperties brandProperties,
                                  DatabaseDialectDetector dialectDetector,
                                  MultiLevelCacheService cacheService,
                                  Environment environment) {
        this.brandProperties = brandProperties;
        this.dialectDetector = dialectDetector;
        this.cacheService = cacheService;
        this.environment = environment;
    }

    /**
     * 获取集中配置的品牌与平台运行态基础信息。
     *
     * @return 标准 {@link ApiResponse} 封装的平台元信息
     */
    @Operation(summary = "获取平台公开元信息", description = "返回品牌标识、活跃数据库方言、虚拟线程、零遥测状态及已启用插件清单")
    @GetMapping("/meta")
    public ApiResponse<PlatformMetaResponse> meta() {
        var vendor = dialectDetector.getActiveVendor();
        boolean apiDocsEnabled = environment == null
                || environment.getProperty("springdoc.api-docs.enabled", Boolean.class, true);
        boolean scalarEnabled = apiDocsEnabled && (environment == null
                || (environment.getProperty("springdoc.scalar.enabled", Boolean.class, true)
                && environment.getProperty("scalar.enabled", Boolean.class, true)));
        PlatformMetaResponse payload = new PlatformMetaResponse(
                brandProperties.getName(),
                brandProperties.getSubtitle(),
                brandProperties.getHomepage(),
                brandProperties.getSpecVersion(),
                vendor.name(),
                vendor.supportsNativePgVector(),
                cacheService.isDistributedEnabled(),
                Thread.currentThread().isVirtual(),
                false,
                apiDocsEnabled ? "/v3/api-docs" : "",
                scalarEnabled ? "/scalar" : "",
                resolveEnabledPlugins()
        );
        return ApiResponse.ok(payload);
    }

    private List<String> resolveEnabledPlugins() {
        ClassLoader cl = PlatformMetaController.class.getClassLoader();
        List<String> enabled = new ArrayList<>();
        for (String[] descriptor : OPTIONAL_PLUGIN_DESCRIPTORS) {
            boolean flagOn = environment == null || environment.getProperty(descriptor[1], Boolean.class, true);
            if (flagOn && ClassUtils.isPresent(descriptor[2], cl)) {
                enabled.add(descriptor[0]);
            }
        }
        return List.copyOf(enabled);
    }

    /**
     * 轻量连通性探针。
     *
     * @return {@code pong}
     */
    @Operation(summary = "轻量存活探针")
    @GetMapping("/ping")
    public ApiResponse<String> ping() {
        return ApiResponse.ok("pong");
    }
}
