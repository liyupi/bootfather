package com.bootfather.core.infra.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.infra.domain.InfraNotifyLogEntity;
import com.bootfather.core.infra.mapper.InfraNotifyLogMapper;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 邮件/短信/企微外发通知审计日志记录与分页检索服务（持久化至 {@code bf_infra_notify_log}）。
 */
@Service
public class InfraNotifyLogService {

    private static final Logger log = LoggerFactory.getLogger(InfraNotifyLogService.class);
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");

    private final InfraNotifyLogMapper notifyLogMapper;

    public InfraNotifyLogService(InfraNotifyLogMapper notifyLogMapper) {
        this.notifyLogMapper = notifyLogMapper;
    }

    /**
     * 记录一次外发通知执行结果（异常隔离，绝不因审计入库失败掩盖主通知结果）。
     *
     * @param channelType   通道类型（EMAIL / SMS 等）
     * @param recipient     收件人
     * @param subject       邮件主题或短信模板码
     * @param rawContent    正文或模板参数摘要
     * @param success       是否发送成功
     * @param providerCode  提供者编码
     * @param errorMessage  失败错误信息
     */
    public void recordSendResult(String channelType,
                                 String recipient,
                                 String subject,
                                 String rawContent,
                                 boolean success,
                                 String providerCode,
                                 String errorMessage) {
        try {
            InfraNotifyLogEntity entity = new InfraNotifyLogEntity();
            entity.setChannelType(normalizeUpper(channelType, "EMAIL", 32));
            entity.setRecipient(truncate(recipient == null ? "" : recipient.trim(), 255));
            entity.setSubject(truncate(subject == null ? "" : subject.trim(), 255));
            entity.setContentDigest(buildContentDigest(rawContent));
            entity.setSendStatus(success ? "SUCCESS" : "FAILED");
            entity.setProviderCode(truncate(providerCode == null ? "" : providerCode.trim(), 64));
            entity.setErrorMessage(truncate(errorMessage == null ? "" : errorMessage.trim(), 512));
            notifyLogMapper.insert(entity);
        } catch (Exception ex) {
            log.warn("Failed to persist notification audit log (channel={}, provider={}): {}",
                    channelType, providerCode, ex.getMessage());
        }
    }

    /**
     * 分页查询当前租户的外发通知审计记录（支持按通道类型、发送状态与收件人/主题关键词筛选）。
     *
     * @param query       分页与关键词条件
     * @param channelType 可选通道类型筛选（EMAIL / SMS）
     * @param sendStatus  可选发送状态筛选（SUCCESS / FAILED）
     * @return 通知审计日志分页结果
     */
    public PageResult<NotifyLogSummary> pageLogs(PageQuery query, String channelType, String sendStatus) {
        LambdaQueryWrapper<InfraNotifyLogEntity> wrapper = new LambdaQueryWrapper<>();
        if (channelType != null && !channelType.isBlank()) {
            wrapper.eq(InfraNotifyLogEntity::getChannelType, channelType.trim().toUpperCase(Locale.ROOT));
        }
        if (sendStatus != null && !sendStatus.isBlank()) {
            wrapper.eq(InfraNotifyLogEntity::getSendStatus, sendStatus.trim().toUpperCase(Locale.ROOT));
        }
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(InfraNotifyLogEntity::getRecipient, kw)
                    .or().like(InfraNotifyLogEntity::getSubject, kw)
                    .or().like(InfraNotifyLogEntity::getProviderCode, kw));
        }
        wrapper.orderByDesc(InfraNotifyLogEntity::getCreatedAt, InfraNotifyLogEntity::getId);
        Page<InfraNotifyLogEntity> page = notifyLogMapper.selectPage(
                new Page<>(query.getPage(), query.getPageSize()), wrapper);
        return PageResult.from(page, this::toSummary);
    }

    private NotifyLogSummary toSummary(InfraNotifyLogEntity e) {
        return new NotifyLogSummary(
                e.getId(),
                e.getChannelType(),
                e.getRecipient(),
                e.getSubject(),
                e.getContentDigest(),
                e.getSendStatus(),
                e.getProviderCode(),
                e.getErrorMessage(),
                e.getCreatedAt(),
                e.getCreatedBy()
        );
    }

    private String buildContentDigest(String rawContent) {
        if (rawContent == null || rawContent.isBlank()) {
            return "";
        }
        String stripped = HTML_TAG_PATTERN.matcher(rawContent).replaceAll(" ");
        String collapsed = WHITESPACE_PATTERN.matcher(stripped).replaceAll(" ").trim();
        return truncate(collapsed, 500);
    }

    private String normalizeUpper(String value, String fallback, int maxLen) {
        String resolved = (value == null || value.isBlank()) ? fallback : value.trim().toUpperCase(Locale.ROOT);
        return truncate(resolved, maxLen);
    }

    private String truncate(String value, int maxLen) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    /**
     * 外发通知审计日志分页摘要视图。
     */
    public record NotifyLogSummary(
            Long id,
            String channelType,
            String recipient,
            String subject,
            String contentDigest,
            String sendStatus,
            String providerCode,
            String errorMessage,
            LocalDateTime createdAt,
            String createdBy
    ) {
    }
}
