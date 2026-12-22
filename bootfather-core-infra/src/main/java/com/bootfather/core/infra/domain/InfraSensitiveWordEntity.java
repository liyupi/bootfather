package com.bootfather.core.infra.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 全局与 AI 输出合规敏感词词库实体（按租户隔离，对应表 {@code bf_infra_sensitive_word}）。
 */
@TableName("bf_infra_sensitive_word")
public class InfraSensitiveWordEntity extends AuditableEntity {

    /** 敏感词原文。 */
    private String word;

    /** 敏感词分类（COMPLIANCE / DATA_LEAK / PROFANITY / CUSTOM）。 */
    private String category;

    /** 命中策略（REPLACE=替换为安全占位符，BLOCK=直接阻断请求或输出）。 */
    private String actionType;

    /** 替换文本（默认 {@code ***}）。 */
    private String replacement;

    /** 状态（ACTIVE / DISABLED）。 */
    private String status;

    /** 备注说明。 */
    private String remark;

    public String getWord() {
        return word;
    }

    public void setWord(String word) {
        this.word = word;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getActionType() {
        return actionType;
    }

    public void setActionType(String actionType) {
        this.actionType = actionType;
    }

    public String getReplacement() {
        return replacement;
    }

    public void setReplacement(String replacement) {
        this.replacement = replacement;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
