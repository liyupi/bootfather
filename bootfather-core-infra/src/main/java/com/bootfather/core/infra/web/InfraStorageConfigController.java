package com.bootfather.core.infra.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.web.guard.OperationLog;
import com.bootfather.core.infra.service.InfraStorageConfigService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
 * 动态对象存储配置（Local / MinIO / 阿里云 OSS / 腾讯云 COS）管理 REST 接口。
 */
@Tag(name = "Infra Storage Configs", description = "数据库动态对象存储配置与运行时热切换")
@RestController
@RequestMapping("/api/v1/infra/storage-configs")
public class InfraStorageConfigController {

    private final InfraStorageConfigService storageConfigService;

    public InfraStorageConfigController(InfraStorageConfigService storageConfigService) {
        this.storageConfigService = storageConfigService;
    }

    @Operation(summary = "查询当前租户对象存储配置列表")
    @SaCheckPermission("infra:storage:read")
    @GetMapping
    public ApiResponse<List<InfraStorageConfigService.StorageConfigSummary>> listConfigs() {
        return ApiResponse.ok(storageConfigService.listConfigs());
    }

    @Operation(summary = "创建动态对象存储配置")
    @SaCheckPermission("infra:storage:write")
    @OperationLog(module = "INFRA_STORAGE", action = "CREATE_STORAGE_CONFIG", description = "新增对象存储配置")
    @PostMapping
    public ApiResponse<InfraStorageConfigService.StorageConfigSummary> createConfig(
            @Valid @RequestBody CreateStorageConfigRequest request) {
        return ApiResponse.ok(storageConfigService.createConfig(new InfraStorageConfigService.SaveStorageConfigCommand(
                request.configCode(), request.configName(), request.providerType(),
                request.endpoint(), request.region(), request.bucketName(),
                request.accessKey(), request.secretKey(), request.basePath(),
                request.publicDomain(), request.isDefault(), request.status(), request.remark())));
    }

    @Operation(summary = "更新动态对象存储配置")
    @SaCheckPermission("infra:storage:write")
    @OperationLog(module = "INFRA_STORAGE", action = "UPDATE_STORAGE_CONFIG", description = "更新对象存储配置")
    @PutMapping("/{id}")
    public ApiResponse<InfraStorageConfigService.StorageConfigSummary> updateConfig(
            @PathVariable Long id,
            @Valid @RequestBody UpdateStorageConfigRequest request) {
        return ApiResponse.ok(storageConfigService.updateConfig(id, new InfraStorageConfigService.SaveStorageConfigCommand(
                request.configCode(), request.configName(), request.providerType(),
                request.endpoint(), request.region(), request.bucketName(),
                request.accessKey(), request.secretKey(), request.basePath(),
                request.publicDomain(), request.isDefault(), request.status(), request.remark())));
    }

    @Operation(summary = "激活指定对象存储配置为默认存储并即时生效")
    @SaCheckPermission("infra:storage:write")
    @OperationLog(module = "INFRA_STORAGE", action = "ACTIVATE_DEFAULT_STORAGE", description = "切换默认对象存储")
    @PostMapping("/{id}/activate-default")
    public ApiResponse<InfraStorageConfigService.StorageConfigSummary> activateDefault(@PathVariable Long id) {
        return ApiResponse.ok(storageConfigService.activateDefault(id));
    }

    @Operation(summary = "测试指定对象存储配置连通性与读写可达性")
    @SaCheckPermission("infra:storage:write")
    @PostMapping("/{id}/test")
    public ApiResponse<InfraStorageConfigService.StorageConnectivityResult> testConnectivity(@PathVariable Long id) {
        return ApiResponse.ok(storageConfigService.testConnectivity(id));
    }

    @Operation(summary = "删除非默认对象存储配置")
    @SaCheckPermission("infra:storage:write")
    @OperationLog(module = "INFRA_STORAGE", action = "DELETE_STORAGE_CONFIG", description = "删除对象存储配置")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteConfig(@PathVariable Long id) {
        storageConfigService.deleteConfig(id);
        return ApiResponse.ok();
    }

    /**
     * 新增存储配置请求。
     */
    public record CreateStorageConfigRequest(
            @NotBlank(message = "配置编码不能为空") String configCode,
            @NotBlank(message = "配置名称不能为空") String configName,
            @NotBlank(message = "存储类型不能为空") String providerType,
            String endpoint,
            String region,
            String bucketName,
            String accessKey,
            String secretKey,
            String basePath,
            String publicDomain,
            Boolean isDefault,
            String status,
            String remark
    ) {
    }

    /**
     * 更新存储配置请求。
     */
    public record UpdateStorageConfigRequest(
            String configCode,
            @NotBlank(message = "配置名称不能为空") String configName,
            String providerType,
            String endpoint,
            String region,
            String bucketName,
            String accessKey,
            String secretKey,
            String basePath,
            String publicDomain,
            Boolean isDefault,
            String status,
            String remark
    ) {
    }
}
