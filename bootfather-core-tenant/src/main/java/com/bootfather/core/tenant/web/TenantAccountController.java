package com.bootfather.core.tenant.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.web.guard.RepeatSubmit;
import com.bootfather.core.tenant.service.TenantAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.LocalDateTime;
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
 * 平台多租户账号与套餐配额管理 REST 接口。
 */
@Tag(name = "Tenants", description = "多租户账号档案、套餐档位与配额治理")
@RestController
@RequestMapping("/api/v1/tenants")
public class TenantAccountController {

    private final TenantAccountService tenantAccountService;

    public TenantAccountController(TenantAccountService tenantAccountService) {
        this.tenantAccountService = tenantAccountService;
    }

    @Operation(summary = "分页查询租户列表")
    @SaCheckPermission("tenant:manage:read")
    @GetMapping
    public ApiResponse<PageResult<TenantAccountService.TenantSummary>> pageTenants(
            @Valid PageQuery query,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(tenantAccountService.pageTenants(query, status));
    }

    @Operation(summary = "查询指定租户详情")
    @SaCheckPermission("tenant:manage:read")
    @GetMapping("/{id}")
    public ApiResponse<TenantAccountService.TenantSummary> getTenant(@PathVariable Long id) {
        return ApiResponse.ok(tenantAccountService.getTenant(id));
    }

    @Operation(summary = "创建新租户")
    @SaCheckPermission("tenant:manage:write")
    @RepeatSubmit(intervalMs = 2000L)
    @PostMapping
    public ApiResponse<TenantAccountService.TenantSummary> createTenant(
            @Valid @RequestBody CreateTenantRequest request) {
        TenantAccountService.SaveTenantCommand command = new TenantAccountService.SaveTenantCommand(
                request.tenantCode(),
                request.tenantName(),
                request.contactName(),
                request.contactPhone(),
                request.status(),
                request.packageTier(),
                request.packageId(),
                request.maxUsers(),
                request.expireAt(),
                request.adminUsername(),
                request.adminPassword()
        );
        return ApiResponse.ok(tenantAccountService.createTenant(command));
    }

    @Operation(summary = "更新租户信息与配额")
    @SaCheckPermission("tenant:manage:write")
    @PutMapping("/{id}")
    public ApiResponse<TenantAccountService.TenantSummary> updateTenant(
            @PathVariable Long id,
            @Valid @RequestBody UpdateTenantRequest request) {
        TenantAccountService.SaveTenantCommand command = new TenantAccountService.SaveTenantCommand(
                request.tenantCode(),
                request.tenantName(),
                request.contactName(),
                request.contactPhone(),
                request.status(),
                request.packageTier(),
                request.packageId(),
                request.maxUsers(),
                request.expireAt(),
                null,
                null
        );
        return ApiResponse.ok(tenantAccountService.updateTenant(id, command));
    }

    @Operation(summary = "逻辑删除租户")
    @SaCheckPermission("tenant:manage:write")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteTenant(@PathVariable Long id) {
        tenantAccountService.deleteTenant(id);
        return ApiResponse.ok();
    }

    /**
     * 创建租户请求契约。
     */
    public record CreateTenantRequest(
            @NotBlank(message = "租户编码不能为空") String tenantCode,
            @NotBlank(message = "租户名称不能为空") String tenantName,
            String contactName,
            String contactPhone,
            String status,
            String packageTier,
            Long packageId,
            Integer maxUsers,
            LocalDateTime expireAt,
            String adminUsername,
            String adminPassword
    ) {
    }

    /**
     * 更新租户请求契约。
     */
    public record UpdateTenantRequest(
            String tenantCode,
            @NotBlank(message = "租户名称不能为空") String tenantName,
            String contactName,
            String contactPhone,
            String status,
            String packageTier,
            Long packageId,
            Integer maxUsers,
            LocalDateTime expireAt
    ) {
    }
}
