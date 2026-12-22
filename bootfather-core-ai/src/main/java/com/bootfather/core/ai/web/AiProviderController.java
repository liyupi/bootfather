package com.bootfather.core.ai.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.ai.service.AiProviderService;
import com.bootfather.core.framework.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 大模型网关提供方与路由优先级管理 REST 接口（密钥国密 SM4-CBC 密文存储，仅返回脱敏掩码）。
 */
@Tag(name = "AI Providers", description = "大模型提供方配置、国密密钥管理与故障降级路由")
@RestController
@RequestMapping("/api/v1/ai/providers")
public class AiProviderController {

    private final AiProviderService providerService;

    public AiProviderController(AiProviderService providerService) {
        this.providerService = providerService;
    }

    @Operation(summary = "查询当前租户全部模型提供方列表（按优先级升序）")
    @SaCheckPermission("ai:provider:read")
    @GetMapping
    public ApiResponse<List<AiProviderService.AiProviderView>> listProviders() {
        return ApiResponse.ok(providerService.listProviders());
    }

    @Operation(summary = "新增模型提供方配置")
    @SaCheckPermission("ai:provider:write")
    @PostMapping
    public ApiResponse<AiProviderService.AiProviderView> createProvider(
            @Valid @RequestBody CreateProviderRequest request) {
        AiProviderService.SaveProviderCommand cmd = new AiProviderService.SaveProviderCommand(
                request.providerCode(),
                request.providerName(),
                request.providerType(),
                request.baseUrl(),
                request.apiKey(),
                request.defaultModel(),
                request.priority(),
                request.enabled(),
                request.timeoutSeconds(),
                request.remark(),
                request.inputPricePer1m(),
                request.outputPricePer1m()
        );
        return ApiResponse.ok(providerService.createProvider(cmd));
    }

    @Operation(summary = "更新模型提供方配置")
    @SaCheckPermission("ai:provider:write")
    @PutMapping("/{id}")
    public ApiResponse<AiProviderService.AiProviderView> updateProvider(
            @PathVariable Long id,
            @RequestBody UpdateProviderRequest request) {
        AiProviderService.SaveProviderCommand cmd = new AiProviderService.SaveProviderCommand(
                null,
                request.providerName(),
                request.providerType(),
                request.baseUrl(),
                request.apiKey(),
                request.defaultModel(),
                request.priority(),
                request.enabled(),
                request.timeoutSeconds(),
                request.remark(),
                request.inputPricePer1m(),
                request.outputPricePer1m()
        );
        return ApiResponse.ok(providerService.updateProvider(id, cmd));
    }

    @Operation(summary = "探测指定模型提供方实时连通性与响应延迟")
    @SaCheckPermission("ai:provider:read")
    @PostMapping("/{id}/test")
    public ApiResponse<AiProviderService.ProviderConnectivityResult> testConnectivity(@PathVariable Long id) {
        return ApiResponse.ok(providerService.testConnectivity(id));
    }

    @Operation(summary = "逻辑删除模型提供方配置")
    @SaCheckPermission("ai:provider:write")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteProvider(@PathVariable Long id) {
        providerService.deleteProvider(id);
        return ApiResponse.ok();
    }

    public record CreateProviderRequest(
            @NotBlank(message = "提供方编码不能为空") String providerCode,
            @NotBlank(message = "提供方名称不能为空") String providerName,
            @NotBlank(message = "提供方类型不能为空") String providerType,
            String baseUrl,
            String apiKey,
            @NotBlank(message = "默认模型名不能为空") String defaultModel,
            Integer priority,
            Boolean enabled,
            Integer timeoutSeconds,
            String remark,
            BigDecimal inputPricePer1m,
            BigDecimal outputPricePer1m
    ) {
    }

    public record UpdateProviderRequest(
            String providerName,
            String providerType,
            String baseUrl,
            String apiKey,
            String defaultModel,
            Integer priority,
            Boolean enabled,
            Integer timeoutSeconds,
            String remark,
            BigDecimal inputPricePer1m,
            BigDecimal outputPricePer1m
    ) {
    }
}
