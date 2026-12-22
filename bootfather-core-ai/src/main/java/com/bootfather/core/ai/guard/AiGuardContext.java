package com.bootfather.core.ai.guard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * AI 安全护栏瀑布流可变上下文（贯穿 Pre-Guard → 模型执行 → Post-Guard 全生命周期）。
 */
public class AiGuardContext {

    private Long tenantId;
    private Long departmentId;
    private Long userId;
    private String username;
    private String originalPrompt;
    private String sanitizedPrompt;
    private String sanitizedOutput;
    private String sanitizedReasoningOutput;
    private String systemPrompt;
    private int piiRedactedCount;
    private final List<String> guardDecisions = new ArrayList<>();
    private int estimatedTokens;

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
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

    public String getOriginalPrompt() {
        return originalPrompt;
    }

    public void setOriginalPrompt(String originalPrompt) {
        this.originalPrompt = originalPrompt;
    }

    public String getSanitizedPrompt() {
        return sanitizedPrompt;
    }

    public void setSanitizedPrompt(String sanitizedPrompt) {
        this.sanitizedPrompt = sanitizedPrompt;
    }

    public String getSanitizedOutput() {
        return sanitizedOutput;
    }

    public void setSanitizedOutput(String sanitizedOutput) {
        this.sanitizedOutput = sanitizedOutput;
    }

    public String getSanitizedReasoningOutput() {
        return sanitizedReasoningOutput;
    }

    public void setSanitizedReasoningOutput(String sanitizedReasoningOutput) {
        this.sanitizedReasoningOutput = sanitizedReasoningOutput;
    }

    public String getSystemPrompt() {
        return systemPrompt;
    }

    public void setSystemPrompt(String systemPrompt) {
        this.systemPrompt = systemPrompt;
    }

    public int getPiiRedactedCount() {
        return piiRedactedCount;
    }

    public void setPiiRedactedCount(int piiRedactedCount) {
        this.piiRedactedCount = piiRedactedCount;
    }

    public void incrementPiiRedactedCount(int delta) {
        if (delta > 0) {
            this.piiRedactedCount += delta;
        }
    }

    public List<String> getGuardDecisions() {
        return Collections.unmodifiableList(guardDecisions);
    }

    public void addDecision(String decision) {
        if (decision != null && !decision.isBlank()) {
            guardDecisions.add(decision);
        }
    }

    /**
     * 汇总当前上下文全部护栏裁决摘要（写入不可篡改审计日志）。
     *
     * @return 裁决链摘要串
     */
    public String guardSummary() {
        return guardDecisions.isEmpty() ? "PASS" : String.join("; ", guardDecisions);
    }

    public int getEstimatedTokens() {
        return estimatedTokens;
    }

    public void setEstimatedTokens(int estimatedTokens) {
        this.estimatedTokens = Math.max(0, estimatedTokens);
    }
}
