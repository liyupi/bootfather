package ${packageName}.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.web.guard.OperationLog;
import ${packageName}.service.${entityName}Service;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
<#if hasRequiredString>
import jakarta.validation.constraints.NotBlank;
</#if>
<#if hasRequiredNonString>
import jakarta.validation.constraints.NotNull;
</#if>
<#if hasBigDecimal>
import java.math.BigDecimal;
</#if>
<#if hasLocalDate>
import java.time.LocalDate;
</#if>
<#if hasLocalDateTime>
import java.time.LocalDateTime;
</#if>
import java.util.List;
<#if isMasterDetailTemplate>
import java.util.Map;
</#if>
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
<#if isTreeTemplate>
import org.springframework.web.bind.annotation.RequestParam;
</#if>
import org.springframework.web.bind.annotation.RestController;

/**
 * ${businessTitle} OpenAPI 3.1 REST 控制器（模板类型：{@code ${templateType}}，仅依赖 Service 层，默认强制 Sa-Token 鉴权与操作审计）。
 *
 * @author ${author}
 */
@Tag(name = "${businessTitle}", description = "${businessTitle}标准增删改查、批量删除与 Excel 导出接口")
@RestController
@RequestMapping("/api/v1/${moduleName}/${kebabName}")
public class ${entityName}Controller {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final ${entityName}Service service;

    public ${entityName}Controller(${entityName}Service service) {
        this.service = service;
    }

    @Operation(summary = "分页查询${businessTitle}列表")
    @SaCheckPermission("${permissionPrefix}:read")
    @GetMapping
    public ApiResponse<PageResult<${entityName}Service.${entityName}View>> page(@Valid PageQuery query) {
        return ApiResponse.ok(service.page(query));
    }
<#if isTreeTemplate>

    @Operation(summary = "查询${businessTitle}树形结构列表")
    @SaCheckPermission("${permissionPrefix}:read")
    @GetMapping("/tree")
    public ApiResponse<List<${entityName}Service.${entityName}TreeNode>> tree(
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(service.listTree(keyword));
    }
</#if>

    @Operation(summary = "按主键查询${businessTitle}详情")
    @SaCheckPermission("${permissionPrefix}:read")
    @GetMapping("/{id}")
    public ApiResponse<${entityName}Service.${entityName}View> getById(@PathVariable Long id) {
        return ApiResponse.ok(service.getById(id));
    }

    @Operation(summary = "新增${businessTitle}记录")
    @SaCheckPermission("${permissionPrefix}:write")
    @OperationLog(
            module = "${moduleName?upper_case}",
            action = "CREATE_${entityName?upper_case}",
            description = "新增${businessTitle}")
    @PostMapping
    public ApiResponse<${entityName}Service.${entityName}View> create(@Valid @RequestBody SaveRequest request) {
        return ApiResponse.ok(service.create(toCommand(request)));
    }

    @Operation(summary = "更新指定${businessTitle}记录")
    @SaCheckPermission("${permissionPrefix}:write")
    @OperationLog(
            module = "${moduleName?upper_case}",
            action = "UPDATE_${entityName?upper_case}",
            description = "更新${businessTitle}")
    @PutMapping("/{id}")
    public ApiResponse<${entityName}Service.${entityName}View> update(
            @PathVariable Long id,
            @Valid @RequestBody SaveRequest request) {
        return ApiResponse.ok(service.update(id, toCommand(request)));
    }

    @Operation(summary = "逻辑删除指定${businessTitle}记录")
    @SaCheckPermission("${permissionPrefix}:write")
    @OperationLog(
            module = "${moduleName?upper_case}",
            action = "DELETE_${entityName?upper_case}",
            description = "删除${businessTitle}")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "批量逻辑删除${businessTitle}记录")
    @SaCheckPermission("${permissionPrefix}:write")
    @OperationLog(
            module = "${moduleName?upper_case}",
            action = "BATCH_DELETE_${entityName?upper_case}",
            description = "批量删除${businessTitle}")
    @DeleteMapping("/batch")
    public ApiResponse<Integer> deleteBatch(@RequestBody List<Long> ids) {
        return ApiResponse.ok(service.deleteBatch(ids));
    }

    @Operation(summary = "使用 FastExcel 导出${businessTitle}数据 (.xlsx)")
    @SaCheckPermission("${permissionPrefix}:read")
    @OperationLog(
            module = "${moduleName?upper_case}",
            action = "EXPORT_${entityName?upper_case}",
            description = "导出${businessTitle} Excel")
    @GetMapping("/export")
    public ResponseEntity<byte[]> exportExcel(@Valid PageQuery query) {
        byte[] bytes = service.exportExcel(query);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment().filename("${kebabName}.xlsx").build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }
<#if isMasterDetailTemplate>

    @Operation(summary = "查询${businessTitle}主记录关联的子表明细行")
    @SaCheckPermission("${permissionPrefix}:read")
    @GetMapping("/{id}/details")
    public ApiResponse<List<Map<String, Object>>> listDetailItems(@PathVariable Long id) {
        return ApiResponse.ok(service.listDetailItems(id));
    }

    @Operation(summary = "保存${businessTitle}主记录关联的子表明细行")
    @SaCheckPermission("${permissionPrefix}:write")
    @OperationLog(
            module = "${moduleName?upper_case}",
            action = "SAVE_${entityName?upper_case}_DETAILS",
            description = "维护${businessTitle}子表明细")
    @PutMapping("/{id}/details")
    public ApiResponse<Integer> saveDetailItems(
            @PathVariable Long id,
            @RequestBody(required = false) List<Map<String, Object>> items) {
        return ApiResponse.ok(service.saveDetailItems(id, items));
    }
</#if>

    private ${entityName}Service.SaveCommand toCommand(SaveRequest request) {
        return new ${entityName}Service.SaveCommand(
<#list columns as col>
                request.${col.fieldName}()<#if col_has_next>,</#if>
</#list>
        );
    }

    public record SaveRequest(
<#list columns as col>
            <#if col.required && col.javaType == "String">@NotBlank(message = "${col.label}不能为空") <#elseif col.required>@NotNull(message = "${col.label}不能为空") </#if>${col.javaType} ${col.fieldName}<#if col_has_next>,</#if>
</#list>
    ) {
    }
}
