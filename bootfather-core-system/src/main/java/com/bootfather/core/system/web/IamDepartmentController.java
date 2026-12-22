package com.bootfather.core.system.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.system.service.IamDepartmentService;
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
 * 部门组织架构树管理 REST 接口。
 */
@Tag(name = "IAM Departments", description = "部门组织架构树维护（支撑物化路径子部门数据权限展开）")
@RestController
@RequestMapping("/api/v1/system/departments")
public class IamDepartmentController {

    private final IamDepartmentService departmentService;

    public IamDepartmentController(IamDepartmentService departmentService) {
        this.departmentService = departmentService;
    }

    @Operation(summary = "获取部门组织架构树")
    @SaCheckPermission("iam:dept:read")
    @GetMapping("/tree")
    public ApiResponse<List<IamDepartmentService.DepartmentNode>> tree() {
        return ApiResponse.ok(departmentService.departmentTree());
    }

    @Operation(summary = "新增部门节点")
    @SaCheckPermission("iam:dept:write")
    @PostMapping
    public ApiResponse<IamDepartmentService.DepartmentNode> createDepartment(
            @Valid @RequestBody CreateDepartmentRequest request) {
        IamDepartmentService.SaveDepartmentCommand command = new IamDepartmentService.SaveDepartmentCommand(
                request.parentId(),
                request.deptCode(),
                request.deptName(),
                request.leaderName(),
                request.sortOrder(),
                request.status()
        );
        return ApiResponse.ok(departmentService.createDepartment(command));
    }

    @Operation(summary = "更新指定部门节点")
    @SaCheckPermission("iam:dept:write")
    @PutMapping("/{id}")
    public ApiResponse<IamDepartmentService.DepartmentNode> updateDepartment(
            @PathVariable Long id,
            @Valid @RequestBody UpdateDepartmentRequest request) {
        IamDepartmentService.SaveDepartmentCommand command = new IamDepartmentService.SaveDepartmentCommand(
                request.parentId(),
                request.deptCode(),
                request.deptName(),
                request.leaderName(),
                request.sortOrder(),
                request.status()
        );
        return ApiResponse.ok(departmentService.updateDepartment(id, command));
    }

    @Operation(summary = "逻辑删除指定部门（存在下级部门时拒绝删除）")
    @SaCheckPermission("iam:dept:write")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteDepartment(@PathVariable Long id) {
        departmentService.deleteDepartment(id);
        return ApiResponse.ok();
    }

    /**
     * 创建部门请求契约。
     */
    public record CreateDepartmentRequest(
            Long parentId,
            @NotBlank(message = "部门编码不能为空") String deptCode,
            @NotBlank(message = "部门名称不能为空") String deptName,
            String leaderName,
            Integer sortOrder,
            String status
    ) {
    }

    /**
     * 更新部门请求契约。
     */
    public record UpdateDepartmentRequest(
            Long parentId,
            String deptCode,
            String deptName,
            String leaderName,
            Integer sortOrder,
            String status
    ) {
    }
}
