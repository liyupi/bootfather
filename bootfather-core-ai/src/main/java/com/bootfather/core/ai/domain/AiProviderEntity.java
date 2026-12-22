package com.bootfather.core.ai.domain;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;
import java.math.BigDecimal;

/**
 * 大模型提供方路由配置实体（对应表 {@code bf_ai_provider}，API 密钥采用国密 SM4-CBC 密文存储）。
 */
@TableName("bf_ai_provider")
public class AiProviderEntity extends AuditableEntity {

    /** 提供方唯一编码（同租户唯一，如 deepseek-chat / offline-mock）。 */
    private String providerCode;

    /** 展示名称。 */
    private String providerName;

    /** 提供方协议类型（OFFLINE_MOCK / OPENAI_COMPATIBLE / DEEPSEEK / DASHSCOPE / VOLCENGINE / ZHIPU / KIMI / OLLAMA）。 */
    private String providerType;

    /** 上游 API 根地址。 */
    private String baseUrl;

    /** 国密 SM4-CBC 加密后的 API Key 密文（允许为空串）。 */
    private String apiKeyEncrypted;

    /** 默认模型标识（如 deepseek-chat / qwen-plus）。 */
    private String defaultModel;

    /** 路由优先级（数值越小越优先，100 通常用作离线演示兜底提供方）。 */
    private Integer priority;

    /** 是否启用（1=启用，0=停用）。 */
    private Integer enabled;

    /** 单次上游请求超时时间（秒）。 */
    private Integer timeoutSeconds;

    /** 输入 Token 单价（人民币元 / 百万 Token，用于成本核算）。 */
    @TableField("input_price_per_1m")
    private BigDecimal inputPricePer1m;

    /** 输出 Token 单价（人民币元 / 百万 Token，用于成本核算）。 */
    @TableField("output_price_per_1m")
    private BigDecimal outputPricePer1m;

    /** 备注说明。 */
    private String remark;

    public String getProviderCode() {
        return providerCode;
    }

    public void setProviderCode(String providerCode) {
        this.providerCode = providerCode;
    }

    public String getProviderName() {
        return providerName;
    }

    public void setProviderName(String providerName) {
        this.providerName = providerName;
    }

    public String getProviderType() {
        return providerType;
    }

    public void setProviderType(String providerType) {
        this.providerType = providerType;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getApiKeyEncrypted() {
        return apiKeyEncrypted;
    }

    public void setApiKeyEncrypted(String apiKeyEncrypted) {
        this.apiKeyEncrypted = apiKeyEncrypted;
    }

    public String getDefaultModel() {
        return defaultModel;
    }

    public void setDefaultModel(String defaultModel) {
        this.defaultModel = defaultModel;
    }

    public Integer getPriority() {
        return priority;
    }

    public void setPriority(Integer priority) {
        this.priority = priority;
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

    public BigDecimal getInputPricePer1m() {
        return inputPricePer1m;
    }

    public void setInputPricePer1m(BigDecimal inputPricePer1m) {
        this.inputPricePer1m = inputPricePer1m;
    }

    public BigDecimal getOutputPricePer1m() {
        return outputPricePer1m;
    }

    public void setOutputPricePer1m(BigDecimal outputPricePer1m) {
        this.outputPricePer1m = outputPricePer1m;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
