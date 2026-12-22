package com.bootfather.module.chatbi.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.module.chatbi.model.ChatBiAskRequest;
import com.bootfather.module.chatbi.model.ChatBiAskResponse;
import com.bootfather.module.chatbi.model.ChatBiPolicyView;
import com.bootfather.module.chatbi.model.ChatBiQueryLogView;
import com.bootfather.module.chatbi.model.SaveChatBiPolicyCommand;
import com.bootfather.module.chatbi.model.SqlValidationResult;
import com.bootfather.module.chatbi.service.ChatBiService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 安全 ChatBI 插件 REST 控制器（遵循严格分层：仅依赖 {@link ChatBiService}，绝不触碰 Mapper）。
 */
@Tag(name = "Plugin - ChatBI", description = "JSqlParser AST 安全只读问数、数据源表/列白名单治理与 ECharts 自动图表")
@RestController
@RequestMapping("/api/v1/plugins/chatbi")
@ConditionalOnProperty(prefix = "bootfather.plugins.chatbi", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ChatBiController {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final DateTimeFormatter EXPORT_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final ChatBiService chatBiService;

    public ChatBiController(ChatBiService chatBiService) {
        this.chatBiService = chatBiService;
    }

    @Operation(summary = "查询 ChatBI 数据源表级与列级访问白名单策略列表")
    @SaCheckPermission("plugin:chatbi:read")
    @GetMapping("/policies")
    public ApiResponse<List<ChatBiPolicyView>> listPolicies() {
        return ApiResponse.ok(chatBiService.listPolicies());
    }

    @Operation(summary = "新增 ChatBI 数据源白名单策略")
    @SaCheckPermission("plugin:chatbi:write")
    @PostMapping("/policies")
    public ApiResponse<ChatBiPolicyView> createPolicy(@Valid @RequestBody CreatePolicyPayload payload) {
        String alias = (payload.tableAlias() != null && !payload.tableAlias().isBlank())
                ? payload.tableAlias() : payload.displayName();
        SaveChatBiPolicyCommand cmd = new SaveChatBiPolicyCommand(
                payload.tableName(),
                alias,
                payload.allowedRoles(),
                payload.allowedColumns(),
                payload.deniedColumns(),
                payload.description(),
                payload.enabled(),
                payload.maxRows(),
                payload.remark()
        );
        return ApiResponse.ok(chatBiService.createPolicy(cmd));
    }

    @Operation(summary = "更新 ChatBI 数据源白名单策略")
    @SaCheckPermission("plugin:chatbi:write")
    @PutMapping("/policies/{id}")
    public ApiResponse<ChatBiPolicyView> updatePolicy(
            @PathVariable Long id,
            @RequestBody UpdatePolicyPayload payload) {
        String alias = (payload.tableAlias() != null && !payload.tableAlias().isBlank())
                ? payload.tableAlias() : payload.displayName();
        SaveChatBiPolicyCommand cmd = new SaveChatBiPolicyCommand(
                payload.tableName(),
                alias,
                payload.allowedRoles(),
                payload.allowedColumns(),
                payload.deniedColumns(),
                payload.description(),
                payload.enabled(),
                payload.maxRows(),
                payload.remark()
        );
        return ApiResponse.ok(chatBiService.updatePolicy(id, cmd));
    }

    @Operation(summary = "删除 ChatBI 数据源白名单策略")
    @SaCheckPermission("plugin:chatbi:write")
    @DeleteMapping("/policies/{id}")
    public ApiResponse<Void> deletePolicy(@PathVariable Long id) {
        chatBiService.deletePolicy(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "自然语言安全问数或受控自定义只读 SQL 执行（自动输出 ECharts Option）")
    @SaCheckPermission("plugin:chatbi:read")
    @PostMapping("/ask")
    public ApiResponse<ChatBiAskResponse> ask(@RequestBody ChatBiAskRequest request) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(chatBiService.ask(subject, request));
    }

    @Operation(summary = "导出经过 AST 校验与多租户隔离的 ChatBI 只读查询结果为 FastExcel (.xlsx)")
    @SaCheckPermission("plugin:chatbi:read")
    @PostMapping("/export")
    public ResponseEntity<byte[]> exportExcel(@RequestBody ChatBiAskRequest request) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        byte[] bytes = chatBiService.exportExcel(subject, request);
        String filename = "bootfather-chatbi-" + LocalDateTime.now().format(EXPORT_TIME_FORMAT) + ".xlsx";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @Operation(summary = "基于 JSqlParser 5.4 AST 预检 SQL 安全性与授权范围")
    @SaCheckPermission("plugin:chatbi:read")
    @PostMapping("/validate-sql")
    public ApiResponse<SqlValidationResult> validateSql(@Valid @RequestBody ValidateSqlPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(chatBiService.validateSql(subject, payload.sql()));
    }

    @Operation(summary = "查询 ChatBI 问数安全审计历史（含 SUCCESS 与 BLOCKED 记录）")
    @SaCheckPermission("plugin:chatbi:read")
    @GetMapping("/history")
    public ApiResponse<List<ChatBiQueryLogView>> listHistory(
            @RequestParam(name = "limit", required = false, defaultValue = "50") Integer limit) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(chatBiService.listHistory(subject, limit));
    }

    public record CreatePolicyPayload(
            @NotBlank(message = "tableName 不能为空") String tableName,
            String tableAlias,
            String displayName,
            String allowedRoles,
            String allowedColumns,
            String deniedColumns,
            String description,
            Boolean enabled,
            Integer maxRows,
            String remark
    ) {
    }

    public record UpdatePolicyPayload(
            String tableName,
            String tableAlias,
            String displayName,
            String allowedRoles,
            String allowedColumns,
            String deniedColumns,
            String description,
            Boolean enabled,
            Integer maxRows,
            String remark
    ) {
    }

    public record ValidateSqlPayload(
            @NotBlank(message = "sql 不能为空") String sql
    ) {
    }
}
