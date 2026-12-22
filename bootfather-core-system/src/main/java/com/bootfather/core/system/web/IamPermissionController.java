package com.bootfather.core.system.web;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.system.service.IamPermissionService;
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
 * 菜单与细粒度权限树管理 REST 接口（同时向任意已登录用户提供动态导航路由树）。
 */
@Tag(name = "IAM Permissions & Menus", description = "菜单导航树、按钮权限维护与动态路由下发")
@RestController
@RequestMapping("/api/v1/system/permissions")
public class IamPermissionController {

    private final IamPermissionService permissionService;

    public IamPermissionController(IamPermissionService permissionService) {
        this.permissionService = permissionService;
    }

    /**
     * 获取当前登录用户可见的动态导航菜单树（仅校验登录态，不要求菜单管理权限）。
     *
     * @return 当前用户授权导航树
     */
    @Operation(summary = "获取当前登录用户的动态导航路由树")
    @SaCheckLogin
    @GetMapping("/my-routes")
    public ApiResponse<List<IamPermissionService.PermissionNode>> myRoutes() {
        return ApiResponse.ok(permissionService.myNavigationTree());
    }

    @Operation(summary = "获取全量权限与菜单树")
    @SaCheckPermission("iam:menu:read")
    @GetMapping("/tree")
    public ApiResponse<List<IamPermissionService.PermissionNode>> tree() {
        return ApiResponse.ok(permissionService.fullTree());
    }

    @Operation(summary = "新增菜单或权限节点")
    @SaCheckPermission("iam:menu:write")
    @PostMapping
    public ApiResponse<IamPermissionService.PermissionNode> createPermission(
            @Valid @RequestBody CreatePermissionRequest request) {
        IamPermissionService.SavePermissionCommand command = new IamPermissionService.SavePermissionCommand(
                request.parentId(),
                request.permCode(),
                request.permName(),
                request.permType(),
                request.routePath(),
                request.componentPath(),
                request.icon(),
                request.sortOrder(),
                request.visible(),
                request.status()
        );
        return ApiResponse.ok(permissionService.createPermission(command));
    }

    @Operation(summary = "更新指定菜单或权限节点")
    @SaCheckPermission("iam:menu:write")
    @PutMapping("/{id}")
    public ApiResponse<IamPermissionService.PermissionNode> updatePermission(
            @PathVariable Long id,
            @Valid @RequestBody UpdatePermissionRequest request) {
        IamPermissionService.SavePermissionCommand command = new IamPermissionService.SavePermissionCommand(
                request.parentId(),
                request.permCode(),
                request.permName(),
                request.permType(),
                request.routePath(),
                request.componentPath(),
                request.icon(),
                request.sortOrder(),
                request.visible(),
                request.status()
        );
        return ApiResponse.ok(permissionService.updatePermission(id, command));
    }

    @Operation(summary = "逻辑删除指定菜单或权限节点")
    @SaCheckPermission("iam:menu:write")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deletePermission(@PathVariable Long id) {
        permissionService.deletePermission(id);
        return ApiResponse.ok();
    }

    /**
     * 创建权限节点请求契约。
     */
    public record CreatePermissionRequest(
            Long parentId,
            @NotBlank(message = "权限标识码不能为空") String permCode,
            @NotBlank(message = "权限显示名称不能为空") String permName,
            @NotBlank(message = "资源类型不能为空") String permType,
            String routePath,
            String componentPath,
            String icon,
            Integer sortOrder,
            Integer visible,
            String status
    ) {
    }

    /**
     * 更新权限节点请求契约。
     */
    public record UpdatePermissionRequest(
            Long parentId,
            String permCode,
            String permName,
            String permType,
            String routePath,
            String componentPath,
            String icon,
            Integer sortOrder,
            Integer visible,
            String status
    ) {
    }
}
