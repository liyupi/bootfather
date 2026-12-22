package com.bootfather.core.infra.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;
import java.time.LocalDateTime;

/**
 * 个人站内信收件箱实体（按租户与收件用户隔离，对应表 {@code bf_infra_user_message}）。
 */
@TableName("bf_infra_user_message")
public class InfraUserMessageEntity extends AuditableEntity {

    /** 收件人用户主键。 */
    private Long userId;

    /** 发送人或发送模块显示名称。 */
    private String senderName;

    /** 消息分类（SYSTEM / WORKFLOW / AI_ALERT / SECURITY）。 */
    private String category;

    /** 站内信标题。 */
    private String title;

    /** 站内信正文内容。 */
    private String content;

    /** 已读标记（0=未读，1=已读）。 */
    private Integer readFlag;

    /** 首次标记已读时间。 */
    private LocalDateTime readAt;

    /** 关联业务类型（如 APPROVAL_TASK / SYSTEM_RELEASE）。 */
    private String bizType;

    /** 关联业务单据编号。 */
    private String bizId;

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getSenderName() {
        return senderName;
    }

    public void setSenderName(String senderName) {
        this.senderName = senderName;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public Integer getReadFlag() {
        return readFlag;
    }

    public void setReadFlag(Integer readFlag) {
        this.readFlag = readFlag;
    }

    public LocalDateTime getReadAt() {
        return readAt;
    }

    public void setReadAt(LocalDateTime readAt) {
        this.readAt = readAt;
    }

    public String getBizType() {
        return bizType;
    }

    public void setBizType(String bizType) {
        this.bizType = bizType;
    }

    public String getBizId() {
        return bizId;
    }

    public void setBizId(String bizId) {
        this.bizId = bizId;
    }
}
