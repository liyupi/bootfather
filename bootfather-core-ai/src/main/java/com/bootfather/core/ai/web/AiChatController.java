package com.bootfather.core.ai.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.ai.service.AiGatewayService;
import com.bootfather.core.ai.service.AiProviderService;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * AI 对话工作台、多轮会话与 SSE 流式生成 REST 接口。
 */
@Tag(name = "AI Chat", description = "多轮会话管理、同步补全与 SSE 流式对话工作台")
@RestController
@RequestMapping("/api/v1/ai")
public class AiChatController {

    private final AiGatewayService gatewayService;
    private final AiProviderService providerService;

    public AiChatController(AiGatewayService gatewayService, AiProviderService providerService) {
        this.gatewayService = gatewayService;
        this.providerService = providerService;
    }

    @Operation(summary = "查询当前用户可用模型列表（脱敏精简版）")
    @SaCheckPermission("ai:chat:use")
    @GetMapping("/models")
    public ApiResponse<List<AiProviderService.AiModelOption>> listAvailableModels() {
        return ApiResponse.ok(providerService.listEnabledModelOptions());
    }

    @Operation(summary = "查询当前用户的对话会话列表")
    @SaCheckPermission("ai:chat:use")
    @GetMapping("/conversations")
    public ApiResponse<List<AiGatewayService.AiConversationView>> listConversations() {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(gatewayService.listConversations(subject));
    }

    @Operation(summary = "创建新对话会话")
    @SaCheckPermission("ai:chat:use")
    @PostMapping("/conversations")
    public ApiResponse<AiGatewayService.AiConversationView> createConversation(
            @RequestBody(required = false) CreateConversationRequest request) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        AiGatewayService.CreateConversationCommand cmd = request == null
                ? new AiGatewayService.CreateConversationCommand(null, null, null)
                : new AiGatewayService.CreateConversationCommand(
                        request.title(), request.providerCode(), request.modelName());
        return ApiResponse.ok(gatewayService.createConversation(subject, cmd));
    }

    @Operation(summary = "查询指定会话的历史消息记录")
    @SaCheckPermission("ai:chat:use")
    @GetMapping("/conversations/{id}/messages")
    public ApiResponse<List<AiGatewayService.AiMessageView>> listMessages(@PathVariable Long id) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(gatewayService.listMessages(subject, id));
    }

    @Operation(summary = "逻辑删除指定对话会话")
    @SaCheckPermission("ai:chat:use")
    @DeleteMapping("/conversations/{id}")
    public ApiResponse<Void> deleteConversation(@PathVariable Long id) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        gatewayService.deleteConversation(subject, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "执行同步 AI 对话补全（含护栏脱敏、配额核验与自动降级）")
    @SaCheckPermission("ai:chat:use")
    @PostMapping("/chat/completions")
    public ApiResponse<AiGatewayService.AiChatReply> complete(@Valid @RequestBody ChatCompletionPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        AiGatewayService.AiChatRequest request = new AiGatewayService.AiChatRequest(
                payload.conversationId(),
                payload.prompt(),
                payload.systemPrompt(),
                payload.providerCode(),
                payload.modelName(),
                payload.temperature(),
                payload.maxTokens(),
                payload.kbIds()
        );
        return ApiResponse.ok(gatewayService.completeChat(subject, request));
    }

    @Operation(summary = "执行 SSE 流式 AI 对话补全（支持 citations / reasoning / delta / blocked / meta / done / error 事件）")
    @SaCheckPermission("ai:chat:use")
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE + ";charset=UTF-8")
    public SseEmitter stream(@Valid @RequestBody ChatCompletionPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        AiGatewayService.AiChatRequest request = new AiGatewayService.AiChatRequest(
                payload.conversationId(),
                payload.prompt(),
                payload.systemPrompt(),
                payload.providerCode(),
                payload.modelName(),
                payload.temperature(),
                payload.maxTokens(),
                payload.kbIds()
        );
        return gatewayService.streamChat(subject, request);
    }

    public record CreateConversationRequest(String title, String providerCode, String modelName) {
    }

    public record ChatCompletionPayload(
            Long conversationId,
            @NotBlank(message = "prompt 不能为空") String prompt,
            String systemPrompt,
            String providerCode,
            String modelName,
            Double temperature,
            Integer maxTokens,
            List<Long> kbIds
    ) {
    }
}
