package com.bootfather.core.tenant.web;

import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.tenant.service.TenantAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 登录页公开租户选项查询接口（仅返回启用且未到期租户的 ID、编码与显示名称，零敏感联系信息暴露）。
 */
@Tag(name = "Public Tenant Directory", description = "登录页公开租户选择器（零敏感信息）")
@RestController
@RequestMapping("/api/v1/public/tenants")
public class PublicTenantController {

    private final TenantAccountService tenantAccountService;

    public PublicTenantController(TenantAccountService tenantAccountService) {
        this.tenantAccountService = tenantAccountService;
    }

    @Operation(summary = "查询可供登录选择的有效租户精简清单（仅含 id/tenantCode/tenantName）")
    @GetMapping("/options")
    public ApiResponse<List<TenantAccountService.PublicTenantOption>> listPublicOptions() {
        return ApiResponse.ok(tenantAccountService.listPublicTenantOptions());
    }
}
