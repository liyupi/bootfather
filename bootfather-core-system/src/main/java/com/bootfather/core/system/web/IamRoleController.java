package com.bootfather.core.system.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.system.service.IamRoleService;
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
 * 系统角色与权限授权管理 REST 接口。
 */
@Tag(name = "IAM Roles", description = "角色定义、行级数据权限级别与菜单权限分配")
@RestController
@RequestMapping("/api/v1/system/roles")
public class IamRoleController {

    private final IamRoleService roleService;

    public IamRoleController(IamRoleService roleService) {
        this.roleService = roleService;
    }

    @Operation(summary = "查询角色列表（含已绑定权限节点 ID）")
    @SaCheckPermission("iam:role:read")
    @GetMapping
    public ApiResponse<List<IamRoleService.RoleSummary>> listRoles() {
        return ApiResponse.ok(roleService.listRoles());
    }

    @Operation(summary = "创建新角色并绑定权限树")
    @SaCheckPermission("iam:role:write")
    @PostMapping
    public ApiResponse<IamRoleService.RoleSummary> createRole(@Valid @RequestBody CreateRoleRequest request) {
        IamRoleService.SaveRoleCommand command = new IamRoleService.SaveRoleCommand(
                request.roleCode(),
                request.roleName(),
                request.dataScope(),
                request.status(),
                request.description(),
                request.permissionIds(),
                request.customDeptIds()
        );
        return ApiResponse.ok(roleService.createRole(command));
    }

    @Operation(summary = "更新指定角色配置与权限关联")
    @SaCheckPermission("iam:role:write")
    @PutMapping("/{id}")
    public ApiResponse<IamRoleService.RoleSummary> updateRole(
            @PathVariable Long id,
            @Valid @RequestBody UpdateRoleRequest request) {
        IamRoleService.SaveRoleCommand command = new IamRoleService.SaveRoleCommand(
                request.roleCode(),
                request.roleName(),
                request.dataScope(),
                request.status(),
                request.description(),
                request.permissionIds(),
                request.customDeptIds()
        );
        return ApiResponse.ok(roleService.updateRole(id, command));
    }

    @Operation(summary = "逻辑删除指定角色")
    @SaCheckPermission("iam:role:write")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteRole(@PathVariable Long id) {
        roleService.deleteRole(id);
        return ApiResponse.ok();
    }

    /**
     * 创建角色请求契约。
     */
    public record CreateRoleRequest(
            @NotBlank(message = "角色编码不能为空") String roleCode,
            @NotBlank(message = "角色名称不能为空") String roleName,
            String dataScope,
            String status,
            String description,
            List<Long> permissionIds,
            List<Long> customDeptIds
    ) {
    }

    /**
     * 更新角色请求契约。
     */
    public record UpdateRoleRequest(
            String roleCode,
            @NotBlank(message = "角色名称不能为空") String roleName,
            String dataScope,
            String status,
            String description,
            List<Long> permissionIds,
            List<Long> customDeptIds
    ) {
    }
}
