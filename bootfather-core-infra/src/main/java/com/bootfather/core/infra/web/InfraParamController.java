package com.bootfather.core.infra.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.infra.service.InfraParamService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.io.InputStream;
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
 * 系统动态参数管理与 FastExcel 导入导出 REST 接口。
 */
@Tag(name = "Infra Parameters", description = "系统动态参数配置与 FastExcel 批量导入导出")
@RestController
@RequestMapping("/api/v1/infra/params")
public class InfraParamController {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final InfraParamService paramService;

    public InfraParamController(InfraParamService paramService) {
        this.paramService = paramService;
    }

    @Operation(summary = "分页查询系统参数")
    @SaCheckPermission("infra:param:read")
    @GetMapping
    public ApiResponse<PageResult<InfraParamService.ParamSummary>> pageParams(
            @Valid PageQuery query,
            @RequestParam(required = false) String category) {
        return ApiResponse.ok(paramService.pageParams(query, category));
    }

    @Operation(summary = "新增系统参数")
    @SaCheckPermission("infra:param:write")
    @PostMapping
    public ApiResponse<InfraParamService.ParamSummary> createParam(@Valid @RequestBody CreateParamRequest request) {
        return ApiResponse.ok(paramService.createParam(new InfraParamService.SaveParamCommand(
                request.paramKey(), request.paramName(), request.paramValue(),
                request.category(), request.builtIn(), request.remark())));
    }

    @Operation(summary = "更新系统参数")
    @SaCheckPermission("infra:param:write")
    @PutMapping("/{id}")
    public ApiResponse<InfraParamService.ParamSummary> updateParam(
            @PathVariable Long id,
            @Valid @RequestBody UpdateParamRequest request) {
        return ApiResponse.ok(paramService.updateParam(id, new InfraParamService.SaveParamCommand(
                request.paramKey(), request.paramName(), request.paramValue(),
                request.category(), null, request.remark())));
    }

    @Operation(summary = "删除自定义系统参数")
    @SaCheckPermission("infra:param:write")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteParam(@PathVariable Long id) {
        paramService.deleteParam(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "使用 FastExcel 导出当前租户系统参数 (.xlsx)")
    @SaCheckPermission("infra:param:read")
    @GetMapping("/export")
    public ResponseEntity<byte[]> exportExcel() {
        byte[] bytes = paramService.exportParamsToExcel();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment().filename("bootfather-params.xlsx").build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @Operation(summary = "使用 FastExcel 批量导入并 Upsert 系统参数 (.xlsx)")
    @SaCheckPermission("infra:param:write")
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<InfraParamService.ImportResult> importExcel(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "导入 Excel 文件不能为空");
        }
        try (InputStream in = file.getInputStream()) {
            return ApiResponse.ok(paramService.importParamsFromExcel(in));
        } catch (IOException ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "读取上传 Excel 失败: " + ex.getMessage(), ex);
        }
    }

    public record CreateParamRequest(
            @NotBlank(message = "参数键不能为空") String paramKey,
            @NotBlank(message = "参数名称不能为空") String paramName,
            String paramValue,
            String category,
            Boolean builtIn,
            String remark
    ) {
    }

    public record UpdateParamRequest(
            String paramKey,
            @NotBlank(message = "参数名称不能为空") String paramName,
            String paramValue,
            String category,
            String remark
    ) {
    }
}
