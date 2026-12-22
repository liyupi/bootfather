package com.bootfather.core.infra.web;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.web.guard.OperationLog;
import com.bootfather.core.infra.service.InfraUserMessageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 个人站内信收件箱与定向实时推送 REST 接口。
 */
@Tag(name = "Infra User Messages", description = "个人站内信收件箱、未读角标计数与管理员定向发送")
@RestController
@RequestMapping("/api/v1/infra/messages")
public class InfraUserMessageController {

    private final InfraUserMessageService userMessageService;

    public InfraUserMessageController(InfraUserMessageService userMessageService) {
        this.userMessageService = userMessageService;
    }

    @Operation(summary = "查询当前登录用户个人站内信列表")
    @SaCheckLogin
    @GetMapping("/my")
    public ApiResponse<List<InfraUserMessageService.UserMessageSummary>> listMyMessages(
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            @RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.ok(userMessageService.listMyMessages(unreadOnly, limit));
    }

    @Operation(summary = "查询当前登录用户未读站内信角标数")
    @SaCheckLogin
    @GetMapping("/unread-count")
    public ApiResponse<Long> unreadCount() {
        return ApiResponse.ok(userMessageService.countUnread());
    }

    @Operation(summary = "标记单条站内信为已读（严格校验归属当前用户）")
    @SaCheckLogin
    @PutMapping("/{id}/read")
    public ApiResponse<InfraUserMessageService.UserMessageSummary> markRead(@PathVariable Long id) {
        return ApiResponse.ok(userMessageService.markRead(id));
    }

    @Operation(summary = "将当前登录用户全部未读站内信标记为已读")
    @SaCheckLogin
    @PutMapping("/read-all")
    public ApiResponse<Integer> markAllRead() {
        return ApiResponse.ok(userMessageService.markAllRead());
    }

    @Operation(summary = "向指定用户批量发送站内信并触发实时 SSE 提醒")
    @SaCheckPermission("infra:message:write")
    @OperationLog(module = "INFRA_MESSAGE", action = "SEND_MESSAGE", description = "发送个人站内信")
    @PostMapping("/send")
    public ApiResponse<List<InfraUserMessageService.UserMessageSummary>> sendMessages(
            @Valid @RequestBody SendMessageRequest request) {
        return ApiResponse.ok(userMessageService.sendMessages(new InfraUserMessageService.SendMessageCommand(
                request.userIds(),
                request.title(),
                request.content(),
                request.category(),
                request.senderName(),
                request.bizType(),
                request.bizId()
        )));
    }

    /**
     * 发送站内信请求载荷。
     */
    public record SendMessageRequest(
            @NotEmpty(message = "接收人用户 ID 列表不能为空") List<Long> userIds,
            @NotBlank(message = "站内信标题不能为空") String title,
            @NotBlank(message = "站内信正文不能为空") String content,
            String category,
            String senderName,
            String bizType,
            String bizId
    ) {
    }
}
