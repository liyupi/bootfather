package com.bootfather.core.ai.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * AI 对话消息明细实体（对应表 {@code bf_ai_message}，仅追加写入，用户输入仅存脱敏后文本）。
 */
@TableName("bf_ai_message")
public class AiMessageEntity {

    /** 雪花主键。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 所属租户 ID。 */
    @TableField(fill = FieldFill.INSERT)
    private Long tenantId;

    /** 关联会话主键。 */
    private Long conversationId;

    /** 消息角色（system / user / assistant）。 */
    private String role;

    /** 消息正文（已脱敏）。 */
    private String content;

    /** 履约提供方编码。 */
    private String providerCode;

    /** 履约模型名称。 */
    private String modelName;

    /** 输入 Token 消耗量。 */
    private Integer promptTokens;

    /** 输出 Token 消耗量。 */
    private Integer completionTokens;

    /** 本条消息触发的 PII 脱敏命中次数。 */
    private Integer piiRedactedCount;

    /** 消息创建时间。 */
    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getConversationId() {
        return conversationId;
    }

    public void setConversationId(Long conversationId) {
        this.conversationId = conversationId;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public void setProviderCode(String providerCode) {
        this.providerCode = providerCode;
    }

    public String getModelName() {
        return modelName;
    }

    public void setModelName(String modelName) {
        this.modelName = modelName;
    }

    public Integer getPromptTokens() {
        return promptTokens;
    }

    public void setPromptTokens(Integer promptTokens) {
        this.promptTokens = promptTokens;
    }

    public Integer getCompletionTokens() {
        return completionTokens;
    }

    public void setCompletionTokens(Integer completionTokens) {
        this.completionTokens = completionTokens;
    }

    public Integer getPiiRedactedCount() {
        return piiRedactedCount;
    }

    public void setPiiRedactedCount(Integer piiRedactedCount) {
        this.piiRedactedCount = piiRedactedCount;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
