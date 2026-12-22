package com.bootfather.module.aibridge.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.module.aibridge.service.AiBridgeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 外部 AI 编排平台桥接插件 REST 控制器（Dify / RAGFlow / 阿里百炼连接器管理与受控脱敏调用）。
 */
@Tag(name = "Plugin - AI Bridge", description = "外部 AI 编排平台纳管桥接（Dify Workflow / RAGFlow / 阿里云百炼）")
@RestController
@RequestMapping("/api/v1/plugins/ai-bridge")
@ConditionalOnProperty(
        prefix = "bootfather.plugins.ai-bridge",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class AiBridgeController {

    private final AiBridgeService bridgeService;

    public AiBridgeController(AiBridgeService bridgeService) {
        this.bridgeService = bridgeService;
    }

    @Operation(summary = "查询当前租户全部外部 AI 桥接连接器列表（密钥已脱敏）")
    @SaCheckPermission("plugin:aibridge:read")
    @GetMapping("/connectors")
    public ApiResponse<List<AiBridgeService.BridgeConnectorView>> listConnectors() {
        return ApiResponse.ok(bridgeService.listConnectors());
    }

    @Operation(summary = "新增外部 AI 桥接连接器（API Key 自动国密 SM4-CBC 加密落库）")
    @SaCheckPermission("plugin:aibridge:write")
    @PostMapping("/connectors")
    public ApiResponse<AiBridgeService.BridgeConnectorView> createConnector(
            @Valid @RequestBody CreateConnectorRequest request) {
        AiBridgeService.SaveConnectorCommand cmd = new AiBridgeService.SaveConnectorCommand(
                request.connectorCode(),
                request.connectorName(),
                request.platformType(),
                request.endpointUrl(),
                request.apiKey(),
                request.appId(),
                request.enabled(),
                request.timeoutSeconds(),
                request.remark(),
                request.piiMaskingEnabled()
        );
        return ApiResponse.ok(bridgeService.createConnector(cmd));
    }

    @Operation(summary = "更新外部 AI 桥接连接器配置")
    @SaCheckPermission("plugin:aibridge:write")
    @PutMapping("/connectors/{id}")
    public ApiResponse<AiBridgeService.BridgeConnectorView> updateConnector(
            @PathVariable Long id,
            @RequestBody UpdateConnectorRequest request) {
        AiBridgeService.SaveConnectorCommand cmd = new AiBridgeService.SaveConnectorCommand(
                null,
                request.connectorName(),
                request.platformType(),
                request.endpointUrl(),
                request.apiKey(),
                request.appId(),
                request.enabled(),
                request.timeoutSeconds(),
                request.remark(),
                request.piiMaskingEnabled()
        );
        return ApiResponse.ok(bridgeService.updateConnector(id, cmd));
    }

    @Operation(summary = "逻辑删除外部 AI 桥接连接器")
    @SaCheckPermission("plugin:aibridge:write")
    @DeleteMapping("/connectors/{id}")
    public ApiResponse<Void> deleteConnector(@PathVariable Long id) {
        bridgeService.deleteConnector(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "受控调用外部 AI 编排平台（出站前强制 PII 脱敏并写入本地 AI 审计事件流）")
    @SaCheckPermission("plugin:aibridge:read")
    @PostMapping("/connectors/{id}/invoke")
    public ApiResponse<AiBridgeService.BridgeInvokeResponse> invokeConnector(
            @PathVariable Long id,
            @Valid @RequestBody InvokeConnectorRequest request) {
        AiBridgeService.BridgeInvokeCommand cmd = new AiBridgeService.BridgeInvokeCommand(
                request.query(),
                request.inputs()
        );
        return ApiResponse.ok(bridgeService.invokeConnector(id, cmd));
    }

    public record CreateConnectorRequest(
            @NotBlank(message = "连接器编码不能为空") String connectorCode,
            @NotBlank(message = "连接器名称不能为空") String connectorName,
            @NotBlank(message = "平台类型不能为空") String platformType,
            @NotBlank(message = "服务端点地址不能为空") String endpointUrl,
            String apiKey,
            String appId,
            Boolean enabled,
            Integer timeoutSeconds,
            String remark,
            Boolean piiMaskingEnabled
    ) {
    }

    public record UpdateConnectorRequest(
            String connectorName,
            String platformType,
            String endpointUrl,
            String apiKey,
            String appId,
            Boolean enabled,
            Integer timeoutSeconds,
            String remark,
            Boolean piiMaskingEnabled
    ) {
    }

    public record InvokeConnectorRequest(
            @NotBlank(message = "查询内容不能为空") String query,
            Map<String, Object> inputs
    ) {
    }
}
