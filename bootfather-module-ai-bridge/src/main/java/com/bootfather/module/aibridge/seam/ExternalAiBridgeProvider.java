package com.bootfather.module.aibridge.seam;

import java.util.Map;

/**
 * 外部 AI 编排平台桥接能力缝隙（Capability Seam）。
 *
 * <p>调用方在进入本接口前必须先完成企业敏感信息（PII）前置脱敏，确保外发至第三方编排引擎的
 * {@code sanitizedQuery} 与 {@code inputs} 不包含明文隐私数据。</p>
 */
public interface ExternalAiBridgeProvider {

    /**
     * 返回本适配器负责的外部平台类型标识（如 {@code DIFY_WORKFLOW} / {@code RAGFLOW_RETRIEVER} / {@code BAILIAN_APP}）。
     *
     * @return 平台类型编码
     */
    String platformType();

    /**
     * 执行外部编排工作流、知识库检索或应用补全。
     *
     * @param config         运行时连接配置
     * @param sanitizedQuery 已完成 PII 脱敏的查询文本
     * @param inputs         已完成 PII 脱敏的附加业务入参
     * @return 标准化桥接调用结果
     */
    BridgeInvokeResult invoke(BridgeConnectorConfig config, String sanitizedQuery, Map<String, Object> inputs);
}
