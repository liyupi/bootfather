package com.bootfather.core.ai.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 不可篡改 AI 事件流审计日志实体（对应表 {@code bf_ai_event_log}，严格遵循 {@code Model-Visible ⟺ Logged} 铁律）。
 *
 * <p>所有送达模型前后的完整脱敏输入、模型输出、护栏裁决与降级标记仅落库在企业自有数据库内，绝不向外遥测上报。</p>
 */
@TableName("bf_ai_event_log")
public class AiEventLogEntity {

    /** 雪花主键。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 所属租户 ID。 */
    @TableField(fill = FieldFill.INSERT)
    private Long tenantId;

    /** 全链路 TraceId。 */
    private String traceId;

    /** 关联会话 ID（被护栏前置拦截时可为空）。 */
    private Long conversationId;

    /** 调用用户主键。 */
    private Long userId;

    /** 调用用户账号。 */
    private String username;

    /** 调用用户所属部门 ID。 */
    private Long departmentId;

    /** 实际履约提供方编码。 */
    private String providerCode;

    /** 实际履约模型名称。 */
    private String modelName;

    /** 经 PII 脱敏后送入模型的输入文本。 */
    private String sanitizedInput;

    /** 模型返回文本。 */
    private String modelOutput;

    /** 护栏瀑布流裁决摘要。 */
    private String guardSummary;

    /** 本次请求触发的 PII 敏感信息脱敏次数。 */
    private Integer piiRedactedCount;

    /** 输入 Token 消耗。 */
    private Integer promptTokens;

    /** 输出 Token 消耗。 */
    private Integer completionTokens;

    /** 总 Token 消耗。 */
    private Integer totalTokens;

    /** 端到端耗时（毫秒）。 */
    private Long latencyMs;

    /** 事件状态（SUCCESS / BLOCKED / FAILED）。 */
    private String status;

    /** 拦截原因或失败错误信息。 */
    private String errorMessage;

    /** 是否触发了自动降级切换（1=是，0=否）。 */
    private Integer fallbackUsed;

    /** 审计写入时间。 */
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

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public Long getConversationId() {
        return conversationId;
    }

    public void setConversationId(Long conversationId) {
        this.conversationId = conversationId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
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

    public String getSanitizedInput() {
        return sanitizedInput;
    }

    public void setSanitizedInput(String sanitizedInput) {
        this.sanitizedInput = sanitizedInput;
    }

    public String getModelOutput() {
        return modelOutput;
    }

    public void setModelOutput(String modelOutput) {
        this.modelOutput = modelOutput;
    }

    public String getGuardSummary() {
        return guardSummary;
    }

    public void setGuardSummary(String guardSummary) {
        this.guardSummary = guardSummary;
    }

    public Integer getPiiRedactedCount() {
        return piiRedactedCount;
    }

    public void setPiiRedactedCount(Integer piiRedactedCount) {
        this.piiRedactedCount = piiRedactedCount;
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

    public Integer getTotalTokens() {
        return totalTokens;
    }

    public void setTotalTokens(Integer totalTokens) {
        this.totalTokens = totalTokens;
    }

    public Long getLatencyMs() {
        return latencyMs;
    }

    public void setLatencyMs(Long latencyMs) {
        this.latencyMs = latencyMs;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public Integer getFallbackUsed() {
        return fallbackUsed;
    }

    public void setFallbackUsed(Integer fallbackUsed) {
        this.fallbackUsed = fallbackUsed;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
