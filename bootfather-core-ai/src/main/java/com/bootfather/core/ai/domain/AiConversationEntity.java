package com.bootfather.core.ai.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * AI 对话会话元数据实体（对应表 {@code bf_ai_conversation}）。
 */
@TableName("bf_ai_conversation")
public class AiConversationEntity extends AuditableEntity {

    /** 所属用户主键。 */
    private Long userId;

    /** 所属部门主键。 */
    private Long departmentId;

    /** 会话标题。 */
    private String title;

    /** 最近一次使用的提供方编码。 */
    private String providerCode;

    /** 最近一次使用的模型名称。 */
    private String modelName;

    /** 会话内消息累计条数。 */
    private Integer messageCount;

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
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

    public Integer getMessageCount() {
        return messageCount;
    }

    public void setMessageCount(Integer messageCount) {
        this.messageCount = messageCount;
    }
}
