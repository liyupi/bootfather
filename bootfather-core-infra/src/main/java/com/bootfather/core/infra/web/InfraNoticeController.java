package com.bootfather.core.infra.web;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.web.guard.OperationLog;
import com.bootfather.core.framework.web.guard.RateLimit;
import com.bootfather.core.infra.notify.NoticeSseHub;
import com.bootfather.core.infra.notify.NotificationChannelSeam;
import com.bootfather.core.infra.service.InfraNoticeService;
import com.bootfather.core.infra.service.InfraNotifyLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 平台通知公告、实时 SSE 站内推送与邮件通道探针 REST 接口。
 */
@Tag(name = "Infra Notices", description = "平台通知、维护窗口、SSE 实时广播与邮件通道探针")
@RestController
@RequestMapping("/api/v1/infra/notices")
public class InfraNoticeController {

    private final InfraNoticeService noticeService;
    private final NoticeSseHub sseHub;
    private final NotificationChannelSeam notificationChannel;
    private final OperatorContextProvider operatorContextProvider;
    private final InfraNotifyLogService notifyLogService;

    public InfraNoticeController(InfraNoticeService noticeService,
                                 NoticeSseHub sseHub,
                                 NotificationChannelSeam notificationChannel,
                                 ObjectProvider<OperatorContextProvider> operatorProvider) {
        this(noticeService, sseHub, notificationChannel, operatorProvider, null);
    }

    @Autowired
    public InfraNoticeController(InfraNoticeService noticeService,
                                 NoticeSseHub sseHub,
                                 NotificationChannelSeam notificationChannel,
                                 ObjectProvider<OperatorContextProvider> operatorProvider,
                                 ObjectProvider<InfraNotifyLogService> notifyLogServiceProvider) {
        this.noticeService = noticeService;
        this.sseHub = sseHub;
        this.notificationChannel = notificationChannel;
        this.operatorContextProvider = operatorProvider != null ? operatorProvider.getIfAvailable() : null;
        this.notifyLogService = notifyLogServiceProvider != null ? notifyLogServiceProvider.getIfAvailable() : null;
    }

    @Operation(summary = "分页查询通知公告")
    @SaCheckPermission("infra:notice:read")
    @GetMapping
    public ApiResponse<PageResult<InfraNoticeService.NoticeSummary>> pageNotices(
            @Valid PageQuery query,
            @RequestParam(required = false) String noticeType,
            @RequestParam(required = false) String publishStatus) {
        return ApiResponse.ok(noticeService.pageNotices(query, noticeType, publishStatus));
    }

    @Operation(summary = "查询当前租户最新已发布公告（供顶栏消息中心铃铛使用）")
    @SaCheckLogin
    @GetMapping("/latest")
    public ApiResponse<List<InfraNoticeService.NoticeSummary>> latestPublished(
            @RequestParam(defaultValue = "8") int limit) {
        return ApiResponse.ok(noticeService.listLatestPublished(limit));
    }

    @Operation(summary = "订阅当前租户站内通知与个人站内信 SSE 实时推送流")
    @SaCheckLogin
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        Long tenantId = operatorContextProvider != null ? operatorContextProvider.currentTenantId() : 0L;
        Long userId = AuthContextHelper.currentSubject()
                .map(AuthSubject::userId)
                .orElseGet(() -> operatorContextProvider != null
                        ? operatorContextProvider.currentUserId().orElse(null) : null);
        return sseHub.subscribe(tenantId, userId);
    }

    @Operation(summary = "通过当前激活邮件通道发送测试邮件（仅限平台超级管理员，自动限流与审计留痕）")
    @SaCheckPermission("infra:notice:write")
    @RateLimit(maxRequests = 10, windowSeconds = 60, keyScope = RateLimit.KeyScope.USER)
    @OperationLog(module = "INFRA_NOTICE", action = "TEST_EMAIL", description = "发送平台 SMTP 测试邮件")
    @PostMapping("/test-email")
    public ApiResponse<NotificationChannelSeam.NotificationReceipt> sendTestEmail(
            @Valid @RequestBody TestEmailRequest request) {
        if (!AuthContextHelper.requireSubject().isPlatformSuperAdmin()) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "仅平台级超级管理员允许调用平台全局邮件通道发送测试邮件");
        }
        return ApiResponse.ok(notificationChannel.sendEmail(
                request.to(), request.subject(), request.htmlBody()));
    }

    @Operation(summary = "分页查询邮件/短信/企微外发通知发送审计记录")
    @SaCheckPermission("infra:notice:read")
    @GetMapping("/notify-logs")
    public ApiResponse<PageResult<InfraNotifyLogService.NotifyLogSummary>> pageNotifyLogs(
            @Valid PageQuery query,
            @RequestParam(required = false) String channelType,
            @RequestParam(required = false) String sendStatus) {
        if (notifyLogService == null) {
            return ApiResponse.ok(PageResult.of(List.of(), 0L, query.getPage(), query.getPageSize()));
        }
        return ApiResponse.ok(notifyLogService.pageLogs(query, channelType, sendStatus));
    }

    @Operation(summary = "创建通知公告")
    @SaCheckPermission("infra:notice:write")
    @PostMapping
    public ApiResponse<InfraNoticeService.NoticeSummary> createNotice(@Valid @RequestBody SaveNoticeRequest request) {
        return ApiResponse.ok(noticeService.createNotice(new InfraNoticeService.SaveNoticeCommand(
                request.title(), request.content(), request.noticeType(), request.publishStatus())));
    }

    @Operation(summary = "更新通知公告")
    @SaCheckPermission("infra:notice:write")
    @PutMapping("/{id}")
    public ApiResponse<InfraNoticeService.NoticeSummary> updateNotice(
            @PathVariable Long id,
            @Valid @RequestBody SaveNoticeRequest request) {
        return ApiResponse.ok(noticeService.updateNotice(id, new InfraNoticeService.SaveNoticeCommand(
                request.title(), request.content(), request.noticeType(), request.publishStatus())));
    }

    @Operation(summary = "删除通知公告")
    @SaCheckPermission("infra:notice:write")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteNotice(@PathVariable Long id) {
        noticeService.deleteNotice(id);
        return ApiResponse.ok();
    }

    public record SaveNoticeRequest(
            @NotBlank(message = "公告标题不能为空") String title,
            @NotBlank(message = "公告内容不能为空") String content,
            String noticeType,
            String publishStatus
    ) {
    }

    public record TestEmailRequest(
            @NotBlank(message = "收件人邮箱不能为空") String to,
            @NotBlank(message = "邮件主题不能为空") String subject,
            @NotBlank(message = "邮件正文不能为空") String htmlBody
    ) {
    }
}
