package com.bootfather.module.aibridge.seam;

/**
 * 外部 AI 编排平台运行时连接配置快照（仅在服务端内存持有解密后的 API Key，严禁序列化返回前端或打印日志）。
 *
 * @param id              连接器主键
 * @param connectorCode   连接器编码
 * @param connectorName   连接器名称
 * @param platformType    平台类型（DIFY_WORKFLOW / RAGFLOW_RETRIEVER / BAILIAN_APP）
 * @param endpointUrl     上游根地址（支持 {@code mock://} 离线仿真）
 * @param decryptedApiKey 解密后的明文 API Key
 * @param appId           平台应用或数据集 ID
 * @param timeoutSeconds  调用超时时间（秒）
 */
public record BridgeConnectorConfig(
        Long id,
        String connectorCode,
        String connectorName,
        String platformType,
        String endpointUrl,
        String decryptedApiKey,
        String appId,
        int timeoutSeconds
) {
}
