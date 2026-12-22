package com.bootfather.core.infra.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.persistence.AfterCommitExecutor;
import com.bootfather.core.infra.domain.InfraUserMessageEntity;
import com.bootfather.core.infra.mapper.InfraUserMessageMapper;
import com.bootfather.core.infra.notify.NoticeSseHub;
import com.bootfather.core.tenant.context.TenantContext;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 个人站内信收件箱服务（支持收件箱查询、未读角标计数、归属权校验单条/一键已读以及实时 SSE 推送）。
 */
@Service
public class InfraUserMessageService {

    private static final int MAX_BATCH_RECIPIENTS = 500;

    private final InfraUserMessageMapper messageMapper;
    private final NoticeSseHub sseHub;
    private final OperatorContextProvider operatorContextProvider;
    private final IdentityDirectorySeam identityDirectory;

    public InfraUserMessageService(
            InfraUserMessageMapper messageMapper,
            ObjectProvider<NoticeSseHub> sseHubProvider,
            ObjectProvider<OperatorContextProvider> operatorProvider) {
        this(messageMapper, sseHubProvider, operatorProvider, null);
    }

    @Autowired
    public InfraUserMessageService(
            InfraUserMessageMapper messageMapper,
            ObjectProvider<NoticeSseHub> sseHubProvider,
            ObjectProvider<OperatorContextProvider> operatorProvider,
            ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider) {
        this.messageMapper = messageMapper;
        this.sseHub = sseHubProvider != null ? sseHubProvider.getIfAvailable() : null;
        this.operatorContextProvider = operatorProvider != null ? operatorProvider.getIfAvailable() : null;
        this.identityDirectory = identityDirectoryProvider != null ? identityDirectoryProvider.getIfAvailable() : null;
    }

    /**
     * 查询当前登录用户的站内信列表（默认按创建时间倒序，可仅筛选未读消息）。
     *
     * @param unreadOnly 是否仅返回未读消息
     * @param limit      最大返回条数（自动限幅 1..200）
     * @return 站内信摘要列表
     */
    public List<UserMessageSummary> listMyMessages(boolean unreadOnly, int limit) {
        Long currentUserId = requireCurrentUserId();
        int safeLimit = Math.min(200, Math.max(1, limit));
        LambdaQueryWrapper<InfraUserMessageEntity> wrapper = new LambdaQueryWrapper<InfraUserMessageEntity>()
                .eq(InfraUserMessageEntity::getUserId, currentUserId);
        if (unreadOnly) {
            wrapper.eq(InfraUserMessageEntity::getReadFlag, 0);
        }
        wrapper.orderByDesc(InfraUserMessageEntity::getCreatedAt, InfraUserMessageEntity::getId)
                .last("LIMIT " + safeLimit);
        return messageMapper.selectList(wrapper).stream()
                .map(this::toSummary)
                .toList();
    }

    /**
     * 统计当前登录用户的未读站内信数量（供顶栏通知角标高频轮询/水合）。
     *
     * @return 未读消息数
     */
    public long countUnread() {
        Long currentUserId = requireCurrentUserId();
        Long count = messageMapper.selectCount(new LambdaQueryWrapper<InfraUserMessageEntity>()
                .eq(InfraUserMessageEntity::getUserId, currentUserId)
                .eq(InfraUserMessageEntity::getReadFlag, 0));
        return count == null ? 0L : count;
    }

    /**
     * 将单条站内信标记为已读（严格校验消息归属权，防止越权操作他人收件箱）。
     *
     * @param messageId 站内信主键
     * @return 更新后的消息摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public UserMessageSummary markRead(Long messageId) {
        Long currentUserId = requireCurrentUserId();
        InfraUserMessageEntity entity = messageMapper.selectById(messageId);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "站内信不存在: " + messageId);
        }
        if (!Objects.equals(entity.getUserId(), currentUserId)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "无权操作其他用户的站内信");
        }
        if (!Integer.valueOf(1).equals(entity.getReadFlag())) {
            entity.setReadFlag(1);
            entity.setReadAt(LocalDateTime.now());
            messageMapper.updateById(entity);
        }
        return toSummary(entity);
    }

    /**
     * 将当前登录用户的全部未读站内信一键标记为已读。
     *
     * @return 本次更新为已读的消息条数
     */
    @Transactional(rollbackFor = Exception.class)
    public int markAllRead() {
        Long currentUserId = requireCurrentUserId();
        InfraUserMessageEntity patch = new InfraUserMessageEntity();
        patch.setReadFlag(1);
        patch.setReadAt(LocalDateTime.now());
        return messageMapper.update(patch, new LambdaQueryWrapper<InfraUserMessageEntity>()
                .eq(InfraUserMessageEntity::getUserId, currentUserId)
                .eq(InfraUserMessageEntity::getReadFlag, 0));
    }

    /**
     * 向指定目标用户列表批量投递站内信，并通过集群 SSE 中心实时定向推送提醒。
     *
     * @param command 发送命令
     * @return 已创建的消息摘要列表
     */
    @Transactional(rollbackFor = Exception.class)
    public List<UserMessageSummary> sendMessages(SendMessageCommand command) {
        if (command == null || command.userIds() == null || command.userIds().isEmpty()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "接收人用户 ID 列表不能为空");
        }
        if (command.title() == null || command.title().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "站内信标题不能为空");
        }
        if (command.content() == null || command.content().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "站内信正文不能为空");
        }

        Set<Long> uniqueTargets = new LinkedHashSet<>();
        for (Long uid : command.userIds()) {
            if (uid != null) {
                uniqueTargets.add(uid);
            }
        }
        if (uniqueTargets.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "接收人用户 ID 列表不能为空");
        }
        if (uniqueTargets.size() > MAX_BATCH_RECIPIENTS) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "单次批量发送站内信接收人不能超过 " + MAX_BATCH_RECIPIENTS + " 人");
        }

        String resolvedSender = truncate(resolveSenderName(command.senderName()), 64);
        String resolvedCategory = truncate((command.category() == null || command.category().isBlank())
                ? "SYSTEM" : command.category().trim().toUpperCase(Locale.ROOT), 32);
        String resolvedTitle = truncate(command.title().trim(), 255);
        String resolvedBizType = truncate(command.bizType() == null ? "" : command.bizType().trim(), 64);
        String resolvedBizId = truncate(command.bizId() == null ? "" : command.bizId().trim(), 64);
        Long tenantId = resolveCurrentTenantId();

        if (identityDirectory != null) {
            long safeTenant = tenantId == null ? 0L : tenantId;
            for (Long targetUserId : uniqueTargets) {
                Optional<IdentityDirectorySeam.UserCredential> credOpt = identityDirectory.findUserById(targetUserId);
                if (credOpt.isEmpty()
                        || !Objects.equals(safeTenant, credOpt.get().tenantId() == null ? 0L : credOpt.get().tenantId())) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "目标接收用户不存在或不属于当前租户: " + targetUserId);
                }
            }
        }

        List<UserMessageSummary> created = new ArrayList<>(uniqueTargets.size());
        for (Long targetUserId : uniqueTargets) {
            InfraUserMessageEntity entity = new InfraUserMessageEntity();
            entity.setTenantId(tenantId);
            entity.setUserId(targetUserId);
            entity.setSenderName(resolvedSender);
            entity.setCategory(resolvedCategory);
            entity.setTitle(resolvedTitle);
            entity.setContent(command.content().trim());
            entity.setReadFlag(0);
            entity.setBizType(resolvedBizType);
            entity.setBizId(resolvedBizId);
            messageMapper.insert(entity);

            created.add(toSummary(entity));
        }
        if (sseHub != null && !created.isEmpty()) {
            List<UserMessageSummary> pushSnapshot = List.copyOf(created);
            AfterCommitExecutor.runAfterCommit(() -> {
                for (UserMessageSummary summary : pushSnapshot) {
                    sseHub.pushUserMessage(tenantId, summary.userId(), summary);
                }
            });
        }
        return created;
    }

    private String truncate(String raw, int maxLen) {
        if (raw == null || raw.length() <= maxLen) {
            return raw;
        }
        return raw.substring(0, maxLen);
    }

    private Long requireCurrentUserId() {
        Optional<Long> authUserId = AuthContextHelper.currentSubject().map(AuthSubject::userId);
        if (authUserId.isPresent()) {
            return authUserId.get();
        }
        if (operatorContextProvider != null && operatorContextProvider.currentUserId().isPresent()) {
            return operatorContextProvider.currentUserId().get();
        }
        throw new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED);
    }

    private Long resolveCurrentTenantId() {
        Long explicit = TenantContext.getExplicitTenantId();
        if (explicit != null) {
            return explicit;
        }
        if (operatorContextProvider != null && operatorContextProvider.currentTenantId() != null) {
            return operatorContextProvider.currentTenantId();
        }
        return AuthContextHelper.currentSubject()
                .map(AuthSubject::tenantId)
                .orElse(0L);
    }

    private String resolveSenderName(String customSender) {
        if (customSender != null && !customSender.isBlank()) {
            return customSender.trim();
        }
        Optional<AuthSubject> subject = AuthContextHelper.currentSubject();
        if (subject.isPresent()) {
            String display = subject.get().displayName();
            if (display != null && !display.isBlank()) {
                return display;
            }
            return subject.get().username();
        }
        if (operatorContextProvider != null && operatorContextProvider.currentUsername().isPresent()) {
            return operatorContextProvider.currentUsername().get();
        }
        return "system";
    }

    private UserMessageSummary toSummary(InfraUserMessageEntity e) {
        return new UserMessageSummary(
                e.getId(),
                e.getUserId(),
                e.getSenderName(),
                e.getCategory(),
                e.getTitle(),
                e.getContent(),
                Integer.valueOf(1).equals(e.getReadFlag()),
                e.getReadAt(),
                e.getBizType(),
                e.getBizId(),
                e.getCreatedAt()
        );
    }

    /**
     * 站内信摘要视图。
     */
    public record UserMessageSummary(
            Long id,
            Long userId,
            String senderName,
            String category,
            String title,
            String content,
            boolean read,
            LocalDateTime readAt,
            String bizType,
            String bizId,
            LocalDateTime createdAt
    ) {
    }

    /**
     * 发送个人站内信命令对象。
     */
    public record SendMessageCommand(
            List<Long> userIds,
            String title,
            String content,
            String category,
            String senderName,
            String bizType,
            String bizId
    ) {
    }
}
