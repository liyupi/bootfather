package com.bootfather.core.tenant.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.web.guard.OperationLog;
import com.bootfather.core.framework.web.guard.RepeatSubmit;
import com.bootfather.core.tenant.service.TenantPackageService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * SaaS 多租户功能菜单套餐管理 REST 接口。
 */
@Tag(name = "Tenant Packages", description = "SaaS 租户功能套餐与权限边界治理")
@RestController
@RequestMapping("/api/v1/tenants/packages")
public class TenantPackageController {

    private final TenantPackageService tenantPackageService;

    public TenantPackageController(TenantPackageService tenantPackageService) {
        this.tenantPackageService = tenantPackageService;
    }

    @Operation(summary = "查询租户套餐列表")
    @SaCheckPermission("tenant:manage:read")
    @GetMapping
    public ApiResponse<List<TenantPackageService.TenantPackageSummary>> listPackages(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(tenantPackageService.listPackages(keyword, status));
    }

    @Operation(summary = "查询指定租户套餐详情")
    @SaCheckPermission("tenant:manage:read")
    @GetMapping("/{id}")
    public ApiResponse<TenantPackageService.TenantPackageSummary> getPackage(@PathVariable Long id) {
        return ApiResponse.ok(tenantPackageService.getPackage(id));
    }

    @Operation(summary = "新增租户功能套餐")
    @SaCheckPermission("tenant:manage:write")
    @RepeatSubmit(intervalMs = 2000L)
    @OperationLog(module = "TENANT_PACKAGE", action = "CREATE_PACKAGE", description = "新增租户功能套餐")
    @PostMapping
    public ApiResponse<TenantPackageService.TenantPackageSummary> createPackage(
            @Valid @RequestBody CreatePackageRequest request) {
        return ApiResponse.ok(tenantPackageService.createPackage(new TenantPackageService.SavePackageCommand(
                request.packageCode(),
                request.packageName(),
                request.permissionIds(),
                request.maxUsersDefault(),
                request.status(),
                request.remark()
        )));
    }

    @Operation(summary = "更新租户功能套餐（自动联动回收已绑定租户的超范围权限）")
    @SaCheckPermission("tenant:manage:write")
    @OperationLog(module = "TENANT_PACKAGE", action = "UPDATE_PACKAGE", description = "更新租户功能套餐")
    @PutMapping("/{id}")
    public ApiResponse<TenantPackageService.TenantPackageSummary> updatePackage(
            @PathVariable Long id,
            @Valid @RequestBody UpdatePackageRequest request) {
        return ApiResponse.ok(tenantPackageService.updatePackage(id, new TenantPackageService.SavePackageCommand(
                request.packageCode(),
                request.packageName(),
                request.permissionIds(),
                request.maxUsersDefault(),
                request.status(),
                request.remark()
        )));
    }

    @Operation(summary = "逻辑删除租户功能套餐")
    @SaCheckPermission("tenant:manage:write")
    @OperationLog(module = "TENANT_PACKAGE", action = "DELETE_PACKAGE", description = "删除租户功能套餐")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deletePackage(@PathVariable Long id) {
        tenantPackageService.deletePackage(id);
        return ApiResponse.ok();
    }

    /**
     * 新增租户套餐请求契约。
     */
    public record CreatePackageRequest(
            @NotBlank(message = "套餐编码不能为空") String packageCode,
            @NotBlank(message = "套餐名称不能为空") String packageName,
            List<Long> permissionIds,
            Integer maxUsersDefault,
            String status,
            String remark
    ) {
    }

    /**
     * 更新租户套餐请求契约。
     */
    public record UpdatePackageRequest(
            String packageCode,
            @NotBlank(message = "套餐名称不能为空") String packageName,
            List<Long> permissionIds,
            Integer maxUsersDefault,
            String status,
            String remark
    ) {
    }
}
