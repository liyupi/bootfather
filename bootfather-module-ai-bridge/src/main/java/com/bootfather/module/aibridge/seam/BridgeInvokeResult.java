package com.bootfather.module.aibridge.seam;

import java.util.Collections;
import java.util.Map;

/**
 * 外部 AI 编排平台单次调用标准化结果。
 *
 * @param platformType  平台类型
 * @param connectorCode 连接器编码
 * @param outputText    归一化文本结果（便于统一展示与写入不可篡改审计日志）
 * @param rawOutputs    外部平台返回的结构化输出明细
 * @param externalRunId 外部平台执行流水号 / RequestId
 * @param latencyMs     端到端调用耗时（毫秒）
 * @param simulated     是否由 {@code mock://} 离线确定性仿真产生
 */
public record BridgeInvokeResult(
        String platformType,
        String connectorCode,
        String outputText,
        Map<String, Object> rawOutputs,
        String externalRunId,
        long latencyMs,
        boolean simulated
) {

    public BridgeInvokeResult {
        rawOutputs = rawOutputs == null ? Collections.emptyMap() : Collections.unmodifiableMap(rawOutputs);
    }
}
