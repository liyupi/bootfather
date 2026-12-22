package com.bootfather.core.infra.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;
import java.time.LocalDateTime;

/**
 * 平台通知公告实体（按租户隔离，对应表 {@code bf_infra_notice}）。
 */
@TableName("bf_infra_notice")
public class InfraNoticeEntity extends AuditableEntity {

    /** 公告标题。 */
    private String title;

    /** 公告正文内容（支持 Markdown 或纯文本）。 */
    private String content;

    /** 公告分类（ANNOUNCEMENT / MAINTENANCE / ALERT）。 */
    private String noticeType;

    /** 发布状态（DRAFT / PUBLISHED / ARCHIVED）。 */
    private String publishStatus;

    /** 首次正式发布时间。 */
    private LocalDateTime publishedAt;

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

    public String getNoticeType() {
        return noticeType;
    }

    public void setNoticeType(String noticeType) {
        this.noticeType = noticeType;
    }

    public String getPublishStatus() {
        return publishStatus;
    }

    public void setPublishStatus(String publishStatus) {
        this.publishStatus = publishStatus;
    }

    public LocalDateTime getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(LocalDateTime publishedAt) {
        this.publishedAt = publishedAt;
    }
}
