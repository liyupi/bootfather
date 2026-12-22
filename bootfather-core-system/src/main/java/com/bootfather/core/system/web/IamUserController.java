package com.bootfather.core.system.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.web.guard.OperationLog;
import com.bootfather.core.framework.web.guard.RepeatSubmit;
import com.bootfather.core.system.service.IamUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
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
import org.springframework.web.multipart.MultipartFile;

/**
 * 系统用户管理 REST 接口（强制 RBAC 权限校验并由服务层自动裁剪行级数据权限，支持 FastExcel 导入导出）。
 */
@Tag(name = "IAM Users", description = "平台用户全生命周期管理、行级数据权限查询与 FastExcel 批量导入导出")
@RestController
@RequestMapping("/api/v1/system/users")
public class IamUserController {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final IamUserService userService;

    public IamUserController(IamUserService userService) {
        this.userService = userService;
    }

    @Operation(summary = "分页查询用户列表（受当前角色行级数据范围约束）")
    @SaCheckPermission("iam:user:read")
    @GetMapping
    public ApiResponse<PageResult<IamUserService.UserSummary>> pageUsers(
            @Valid PageQuery query,
            @RequestParam(required = false) Long departmentId) {
        return ApiResponse.ok(userService.pageUsers(query, departmentId));
    }

    @Operation(summary = "创建平台用户并分配角色")
    @SaCheckPermission("iam:user:write")
    @RepeatSubmit(intervalMs = 2000L)
    @PostMapping
    public ApiResponse<IamUserService.UserSummary> createUser(@Valid @RequestBody CreateUserRequest request) {
        IamUserService.CreateUserCommand command = new IamUserService.CreateUserCommand(
                request.username(),
                request.password(),
                request.displayName(),
                request.email(),
                request.phone(),
                request.departmentId(),
                request.status(),
                request.roleIds(),
                request.positionIds()
        );
        return ApiResponse.ok(userService.createUser(command));
    }

    @Operation(summary = "更新指定用户资料与角色岗位关联")
    @SaCheckPermission("iam:user:write")
    @PutMapping("/{id}")
    public ApiResponse<IamUserService.UserSummary> updateUser(
            @PathVariable Long id,
            @Valid @RequestBody UpdateUserRequest request) {
        IamUserService.UpdateUserCommand command = new IamUserService.UpdateUserCommand(
                request.displayName(),
                request.email(),
                request.phone(),
                request.departmentId(),
                request.status(),
                request.roleIds(),
                request.positionIds()
        );
        return ApiResponse.ok(userService.updateUser(id, command));
    }

    @Operation(summary = "逻辑删除指定用户")
    @SaCheckPermission("iam:user:write")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteUser(@PathVariable Long id) {
        userService.deleteUser(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "管理员重置指定用户登录口令（强口令策略并踢出旧会话）")
    @SaCheckPermission("iam:user:write")
    @RepeatSubmit(intervalMs = 2000L)
    @PutMapping("/{id}/reset-password")
    public ApiResponse<Void> resetPassword(
            @PathVariable Long id,
            @Valid @RequestBody ResetPasswordRequest request) {
        userService.resetUserPassword(id, request.newPassword());
        return ApiResponse.ok();
    }

    @Operation(summary = "使用 FastExcel 导出数据权限范围内的用户列表 (.xlsx)")
    @SaCheckPermission("iam:user:read")
    @OperationLog(module = "IAM_USER", action = "EXPORT_USERS", description = "导出系统用户 Excel")
    @GetMapping("/export")
    public ResponseEntity<byte[]> exportUsers(@RequestParam(required = false) Long departmentId) {
        byte[] bytes = userService.exportUsersToExcel(departmentId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment().filename("bootfather-users.xlsx").build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @Operation(summary = "使用 FastExcel 批量导入并 Upsert 用户列表 (.xlsx)")
    @SaCheckPermission("iam:user:write")
    @RepeatSubmit(intervalMs = 2000L)
    @OperationLog(module = "IAM_USER", action = "IMPORT_USERS", description = "批量导入系统用户 Excel")
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<IamUserService.UserImportResult> importUsers(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "defaultPassword", required = false) String defaultPassword) {
        if (file == null || file.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "导入用户 Excel 文件不能为空");
        }
        try (InputStream in = file.getInputStream()) {
            return ApiResponse.ok(userService.importUsersFromExcel(in, defaultPassword));
        } catch (IOException ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "读取上传用户 Excel 失败: " + ex.getMessage(), ex);
        }
    }

    /**
     * 创建用户请求契约。
     */
    public record CreateUserRequest(
            @NotBlank(message = "登录账号不能为空") String username,
            @NotBlank(message = "初始口令不能为空") String password,
            @NotBlank(message = "显示姓名不能为空") String displayName,
            String email,
            String phone,
            Long departmentId,
            String status,
            List<Long> roleIds,
            List<Long> positionIds
    ) {
    }

    /**
     * 更新用户请求契约。
     */
    public record UpdateUserRequest(
            @NotBlank(message = "显示姓名不能为空") String displayName,
            String email,
            String phone,
            Long departmentId,
            String status,
            List<Long> roleIds,
            List<Long> positionIds
    ) {
    }

    /**
     * 管理员重置密码请求契约。
     */
    public record ResetPasswordRequest(
            @NotBlank(message = "新口令不能为空") String newPassword
    ) {
    }
}
