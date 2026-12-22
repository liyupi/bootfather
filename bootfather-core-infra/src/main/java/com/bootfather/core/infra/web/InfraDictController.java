package com.bootfather.core.infra.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.infra.service.InfraDictService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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

/**
 * 数据字典类型与明细项 REST 接口。
 */
@Tag(name = "Infra Dictionaries", description = "租户隔离数据字典类型与字典明细维护")
@RestController
@RequestMapping("/api/v1/infra/dicts")
public class InfraDictController {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final InfraDictService dictService;

    public InfraDictController(InfraDictService dictService) {
        this.dictService = dictService;
    }

    @Operation(summary = "查询字典类型列表")
    @SaCheckPermission("infra:dict:read")
    @GetMapping("/types")
    public ApiResponse<List<InfraDictService.DictTypeSummary>> listTypes(
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(dictService.listDictTypes(keyword));
    }

    @Operation(summary = "创建字典类型")
    @SaCheckPermission("infra:dict:write")
    @PostMapping("/types")
    public ApiResponse<InfraDictService.DictTypeSummary> createType(@Valid @RequestBody CreateDictTypeRequest request) {
        return ApiResponse.ok(dictService.createDictType(new InfraDictService.SaveDictTypeCommand(
                request.dictCode(), request.dictName(), request.status(), request.remark())));
    }

    @Operation(summary = "更新字典类型")
    @SaCheckPermission("infra:dict:write")
    @PutMapping("/types/{id}")
    public ApiResponse<InfraDictService.DictTypeSummary> updateType(
            @PathVariable Long id,
            @Valid @RequestBody UpdateDictTypeRequest request) {
        return ApiResponse.ok(dictService.updateDictType(id, new InfraDictService.SaveDictTypeCommand(
                request.dictCode(), request.dictName(), request.status(), request.remark())));
    }

    @Operation(summary = "删除字典类型及其明细项")
    @SaCheckPermission("infra:dict:write")
    @DeleteMapping("/types/{id}")
    public ApiResponse<Void> deleteType(@PathVariable Long id) {
        dictService.deleteDictType(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "按字典编码查询字典明细列表")
    @SaCheckPermission("infra:dict:read")
    @GetMapping("/items")
    public ApiResponse<List<InfraDictService.DictItemSummary>> listItems(
            @RequestParam(required = false) String dictCode) {
        return ApiResponse.ok(dictService.listDictItems(dictCode));
    }

    @Operation(summary = "创建字典明细项")
    @SaCheckPermission("infra:dict:write")
    @PostMapping("/items")
    public ApiResponse<InfraDictService.DictItemSummary> createItem(@Valid @RequestBody CreateDictItemRequest request) {
        String resolvedTag = request.tagType() != null && !request.tagType().isBlank()
                ? request.tagType() : request.cssTag();
        return ApiResponse.ok(dictService.createDictItem(new InfraDictService.SaveDictItemCommand(
                request.dictCode(), request.itemLabel(), request.itemValue(),
                resolvedTag, request.sortOrder(), request.status(), request.remark())));
    }

    @Operation(summary = "更新字典明细项")
    @SaCheckPermission("infra:dict:write")
    @PutMapping("/items/{id}")
    public ApiResponse<InfraDictService.DictItemSummary> updateItem(
            @PathVariable Long id,
            @Valid @RequestBody UpdateDictItemRequest request) {
        String resolvedTag = request.tagType() != null && !request.tagType().isBlank()
                ? request.tagType() : request.cssTag();
        return ApiResponse.ok(dictService.updateDictItem(id, new InfraDictService.SaveDictItemCommand(
                request.dictCode(), request.itemLabel(), request.itemValue(),
                resolvedTag, request.sortOrder(), request.status(), request.remark())));
    }

    @Operation(summary = "删除字典明细项")
    @SaCheckPermission("infra:dict:write")
    @DeleteMapping("/items/{id}")
    public ApiResponse<Void> deleteItem(@PathVariable Long id) {
        dictService.deleteDictItem(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "使用 FastExcel 导出当前租户全部数据字典与明细 (.xlsx)")
    @SaCheckPermission("infra:dict:read")
    @GetMapping("/export")
    public ResponseEntity<byte[]> exportExcel() {
        byte[] bytes = dictService.exportDictsToExcel();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment().filename("bootfather-dicts.xlsx").build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    public record CreateDictTypeRequest(
            @NotBlank(message = "字典编码不能为空") String dictCode,
            @NotBlank(message = "字典名称不能为空") String dictName,
            String status,
            String remark
    ) {
    }

    public record UpdateDictTypeRequest(
            String dictCode,
            @NotBlank(message = "字典名称不能为空") String dictName,
            String status,
            String remark
    ) {
    }

    public record CreateDictItemRequest(
            @NotBlank(message = "字典编码不能为空") String dictCode,
            @NotBlank(message = "字典项标签不能为空") String itemLabel,
            @NotBlank(message = "字典项键值不能为空") String itemValue,
            String tagType,
            String cssTag,
            Integer sortOrder,
            String status,
            String remark
    ) {
    }

    public record UpdateDictItemRequest(
            String dictCode,
            @NotBlank(message = "字典项标签不能为空") String itemLabel,
            String itemValue,
            String tagType,
            String cssTag,
            Integer sortOrder,
            String status,
            String remark
    ) {
    }
}
