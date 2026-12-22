package com.bootfather.core.system.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.web.guard.OperationLog;
import com.bootfather.core.framework.web.guard.RepeatSubmit;
import com.bootfather.core.system.service.IamPositionService;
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
 * 企业组织岗位管理 REST 接口。
 */
@Tag(name = "IAM Positions", description = "企业岗位与职级序列全生命周期管理")
@RestController
@RequestMapping("/api/v1/system/positions")
public class IamPositionController {

    private final IamPositionService positionService;

    public IamPositionController(IamPositionService positionService) {
        this.positionService = positionService;
    }

    @Operation(summary = "查询岗位列表")
    @SaCheckPermission("iam:position:read")
    @GetMapping
    public ApiResponse<List<IamPositionService.PositionSummary>> listPositions(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(positionService.listPositions(keyword, status));
    }

    @Operation(summary = "新增岗位")
    @SaCheckPermission("iam:position:write")
    @RepeatSubmit(intervalMs = 1500L)
    @OperationLog(module = "IAM_POSITION", action = "CREATE_POSITION", description = "新增组织岗位")
    @PostMapping
    public ApiResponse<IamPositionService.PositionSummary> createPosition(
            @Valid @RequestBody SavePositionRequest request) {
        return ApiResponse.ok(positionService.createPosition(new IamPositionService.SavePositionCommand(
                request.positionCode(),
                request.positionName(),
                request.gradeCode(),
                request.sortOrder(),
                request.status(),
                request.remark()
        )));
    }

    @Operation(summary = "更新岗位")
    @SaCheckPermission("iam:position:write")
    @OperationLog(module = "IAM_POSITION", action = "UPDATE_POSITION", description = "更新组织岗位")
    @PutMapping("/{id}")
    public ApiResponse<IamPositionService.PositionSummary> updatePosition(
            @PathVariable Long id,
            @Valid @RequestBody UpdatePositionRequest request) {
        return ApiResponse.ok(positionService.updatePosition(id, new IamPositionService.SavePositionCommand(
                request.positionCode(),
                request.positionName(),
                request.gradeCode(),
                request.sortOrder(),
                request.status(),
                request.remark()
        )));
    }

    @Operation(summary = "逻辑删除岗位")
    @SaCheckPermission("iam:position:write")
    @OperationLog(module = "IAM_POSITION", action = "DELETE_POSITION", description = "删除组织岗位")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deletePosition(@PathVariable Long id) {
        positionService.deletePosition(id);
        return ApiResponse.ok();
    }

    public record SavePositionRequest(
            @NotBlank(message = "岗位编码不能为空") String positionCode,
            @NotBlank(message = "岗位名称不能为空") String positionName,
            String gradeCode,
            Integer sortOrder,
            String status,
            String remark
    ) {
    }

    public record UpdatePositionRequest(
            String positionCode,
            @NotBlank(message = "岗位名称不能为空") String positionName,
            String gradeCode,
            Integer sortOrder,
            String status,
            String remark
    ) {
    }
}
