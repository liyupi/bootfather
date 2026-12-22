package com.bootfather.server.web;

import java.util.List;

/**
 * 公开平台运行态元信息视图（严禁包含任何密钥、内部主机或敏感环境信息）。
 *
 * @param brandName               主品牌名称
 * @param subtitle                副标题
 * @param homepage                官方网站
 * @param specVersion             契约版本
 * @param databaseVendor          当前激活数据库方言
 * @param nativePgVector          是否启用原生 pgvector 向量能力
 * @param distributedCacheEnabled 是否启用 Redisson L2 分布式缓存
 * @param virtualThreadActive     当前处理线程是否为 JDK 21 虚拟线程
 * @param telemetryEnabled        静默遥测开关（固定为 false）
 * @param openApiSpecUrl          OpenAPI 3.1 JSON 契约路径
 * @param scalarUiUrl             Scalar 现代文档界面路径
 * @param enabledPlugins          当前实际装配并启用的可选业务插件 ID 列表
 */
public record PlatformMetaResponse(
        String brandName,
        String subtitle,
        String homepage,
        String specVersion,
        String databaseVendor,
        boolean nativePgVector,
        boolean distributedCacheEnabled,
        boolean virtualThreadActive,
        boolean telemetryEnabled,
        String openApiSpecUrl,
        String scalarUiUrl,
        List<String> enabledPlugins
) {
    public PlatformMetaResponse(
            String brandName,
            String subtitle,
            String homepage,
            String specVersion,
            String databaseVendor,
            boolean nativePgVector,
            boolean distributedCacheEnabled,
            boolean virtualThreadActive,
            boolean telemetryEnabled,
            String openApiSpecUrl,
            String scalarUiUrl
    ) {
        this(brandName, subtitle, homepage, specVersion, databaseVendor, nativePgVector,
                distributedCacheEnabled, virtualThreadActive, telemetryEnabled,
                openApiSpecUrl, scalarUiUrl, List.of());
    }
}
