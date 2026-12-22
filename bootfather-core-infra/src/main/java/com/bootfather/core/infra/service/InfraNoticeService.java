package com.bootfather.core.infra.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.persistence.AfterCommitExecutor;
import com.bootfather.core.infra.domain.InfraNoticeEntity;
import com.bootfather.core.infra.mapper.InfraNoticeMapper;
import com.bootfather.core.infra.notify.NoticeSseHub;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 平台通知公告管理服务（支持草稿、发布与归档生命周期，发布时自动通过 SSE 实时推送给同租户在线用户）。
 */
@Service
public class InfraNoticeService {

    private final InfraNoticeMapper noticeMapper;
    private final NoticeSseHub sseHub;
    private final OperatorContextProvider operatorContextProvider;

    public InfraNoticeService(InfraNoticeMapper noticeMapper,
                              ObjectProvider<NoticeSseHub> sseHubProvider,
                              ObjectProvider<OperatorContextProvider> operatorProvider) {
        this.noticeMapper = noticeMapper;
        this.sseHub = sseHubProvider != null ? sseHubProvider.getIfAvailable() : null;
        this.operatorContextProvider = operatorProvider != null ? operatorProvider.getIfAvailable() : null;
    }

    /**
     * 查询当前租户最近已发布的通知公告（供顶栏站内信铃铛展示）。
     *
     * @param limit 最大返回条数
     * @return 已发布公告列表
     */
    public List<NoticeSummary> listLatestPublished(int limit) {
        int safeLimit = Math.min(30, Math.max(1, limit));
        return noticeMapper.selectList(new LambdaQueryWrapper<InfraNoticeEntity>()
                        .eq(InfraNoticeEntity::getPublishStatus, "PUBLISHED")
                        .orderByDesc(InfraNoticeEntity::getPublishedAt, InfraNoticeEntity::getId)
                        .last("LIMIT " + safeLimit))
                .stream()
                .map(this::toSummary)
                .toList();
    }

    public PageResult<NoticeSummary> pageNotices(PageQuery query, String noticeType, String publishStatus) {
        LambdaQueryWrapper<InfraNoticeEntity> wrapper = new LambdaQueryWrapper<>();
        if (noticeType != null && !noticeType.isBlank()) {
            wrapper.eq(InfraNoticeEntity::getNoticeType, noticeType.trim().toUpperCase(Locale.ROOT));
        }
        if (publishStatus != null && !publishStatus.isBlank()) {
            wrapper.eq(InfraNoticeEntity::getPublishStatus, publishStatus.trim().toUpperCase(Locale.ROOT));
        }
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(InfraNoticeEntity::getTitle, kw)
                    .or().like(InfraNoticeEntity::getContent, kw));
        }
        wrapper.orderByDesc(InfraNoticeEntity::getCreatedAt, InfraNoticeEntity::getId);
        Page<InfraNoticeEntity> page = noticeMapper.selectPage(
                new Page<>(query.getPage(), query.getPageSize()), wrapper);
        return PageResult.from(page, this::toSummary);
    }

    @Transactional(rollbackFor = Exception.class)
    public NoticeSummary createNotice(SaveNoticeCommand command) {
        String status = validatePublishStatus(command.publishStatus(), "DRAFT");
        String noticeType = validateNoticeType(command.noticeType(), "ANNOUNCEMENT");
        InfraNoticeEntity entity = new InfraNoticeEntity();
        entity.setTitle(command.title().trim());
        entity.setContent(command.content());
        entity.setNoticeType(noticeType);
        entity.setPublishStatus(status);
        if ("PUBLISHED".equals(status)) {
            entity.setPublishedAt(LocalDateTime.now());
        }
        noticeMapper.insert(entity);
        NoticeSummary summary = toSummary(entity);
        if ("PUBLISHED".equals(status) && sseHub != null) {
            Long tenantId = resolveTenantId(entity);
            AfterCommitExecutor.runAfterCommit(() -> sseHub.broadcast(tenantId, summary));
        }
        return summary;
    }

    @Transactional(rollbackFor = Exception.class)
    public NoticeSummary updateNotice(Long id, SaveNoticeCommand command) {
        InfraNoticeEntity entity = noticeMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "通知公告不存在: " + id);
        }
        entity.setTitle(command.title().trim());
        entity.setContent(command.content());
        if (command.noticeType() != null && !command.noticeType().isBlank()) {
            entity.setNoticeType(validateNoticeType(command.noticeType(), entity.getNoticeType()));
        }
        if (command.publishStatus() != null && !command.publishStatus().isBlank()) {
            String nextStatus = validatePublishStatus(command.publishStatus(), entity.getPublishStatus());
            entity.setPublishStatus(nextStatus);
            if ("PUBLISHED".equals(nextStatus) && entity.getPublishedAt() == null) {
                entity.setPublishedAt(LocalDateTime.now());
            }
        }
        noticeMapper.updateById(entity);
        NoticeSummary summary = toSummary(entity);
        if ("PUBLISHED".equals(entity.getPublishStatus()) && sseHub != null) {
            Long tenantId = resolveTenantId(entity);
            AfterCommitExecutor.runAfterCommit(() -> sseHub.broadcast(tenantId, summary));
        }
        return summary;
    }

    private String validateNoticeType(String raw, String defaultValue) {
        String normalized = normalizeUpper(raw, defaultValue);
        if (!"ANNOUNCEMENT".equals(normalized) && !"MAINTENANCE".equals(normalized) && !"ALERT".equals(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法公告类型（仅支持 ANNOUNCEMENT / MAINTENANCE / ALERT）: " + raw);
        }
        return normalized;
    }

    private String validatePublishStatus(String raw, String defaultValue) {
        String normalized = normalizeUpper(raw, defaultValue);
        if (!"DRAFT".equals(normalized) && !"PUBLISHED".equals(normalized) && !"ARCHIVED".equals(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法发布状态（仅支持 DRAFT / PUBLISHED / ARCHIVED）: " + raw);
        }
        return normalized;
    }

    private Long resolveTenantId(InfraNoticeEntity entity) {
        if (entity.getTenantId() != null) {
            return entity.getTenantId();
        }
        return operatorContextProvider != null ? operatorContextProvider.currentTenantId() : 0L;
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteNotice(Long id) {
        InfraNoticeEntity entity = noticeMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "通知公告不存在: " + id);
        }
        noticeMapper.deleteById(id);
    }

    private NoticeSummary toSummary(InfraNoticeEntity e) {
        return new NoticeSummary(
                e.getId(),
                e.getTitle(),
                e.getContent(),
                e.getNoticeType(),
                e.getPublishStatus(),
                e.getPublishedAt(),
                e.getCreatedAt()
        );
    }

    private String normalizeUpper(String raw, String fallback) {
        return (raw == null || raw.isBlank()) ? fallback : raw.trim().toUpperCase(Locale.ROOT);
    }

    public record NoticeSummary(
            Long id,
            String title,
            String content,
            String noticeType,
            String publishStatus,
            LocalDateTime publishedAt,
            LocalDateTime createdAt
    ) {
    }

    public record SaveNoticeCommand(String title, String content, String noticeType, String publishStatus) {
    }
}
