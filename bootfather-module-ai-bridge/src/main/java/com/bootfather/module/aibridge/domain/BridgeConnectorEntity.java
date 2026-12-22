package com.bootfather.module.aibridge.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 外部 AI 编排平台连接器实体（对应表 {@code bf_bridge_connector}）。
 *
 * <p>支持统一纳管 Dify Workflow、RAGFlow Retriever 与阿里云百炼应用；API Key 落库强制采用国密 SM4-CBC 加密。</p>
 */
@TableName("bf_bridge_connector")
public class BridgeConnectorEntity extends AuditableEntity {

    /** 连接器业务编码（租户内唯一，如 dify-cs-workflow / ragflow-hr-kb）。 */
    private String connectorCode;

    /** 连接器展示名称。 */
    private String connectorName;

    /** 平台类型（DIFY_WORKFLOW / RAGFLOW_RETRIEVER / BAILIAN_APP）。 */
    private String platformType;

    /** 外部平台根地址（支持 {@code mock://} 离线确定性仿真模式）。 */
    private String endpointUrl;

    /** 国密 SM4-CBC 加密后的 API Key 密文。 */
    private String apiKeyEncrypted;

    /** 平台应用或数据集标识（百炼 AppId、RAGFlow 默认 DatasetId 等）。 */
    private String appId;

    /** 启用标记（1=启用，0=停用）。 */
    private Integer enabled;

    /** 上游调用超时时间（秒）。 */
    private Integer timeoutSeconds;

    /** 备注说明。 */
    private String remark;

    public String getConnectorCode() {
        return connectorCode;
    }

    public void setConnectorCode(String connectorCode) {
        this.connectorCode = connectorCode;
    }

    public String getConnectorName() {
        return connectorName;
    }

    public void setConnectorName(String connectorName) {
        this.connectorName = connectorName;
    }

    public String getPlatformType() {
        return platformType;
    }

    public void setPlatformType(String platformType) {
        this.platformType = platformType;
    }

    public String getEndpointUrl() {
        return endpointUrl;
    }

    public void setEndpointUrl(String endpointUrl) {
        this.endpointUrl = endpointUrl;
    }

    public String getApiKeyEncrypted() {
        return apiKeyEncrypted;
    }

    public void setApiKeyEncrypted(String apiKeyEncrypted) {
        this.apiKeyEncrypted = apiKeyEncrypted;
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public Integer getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(Integer timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
