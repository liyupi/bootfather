package com.bootfather.core.codegen.generator.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.codegen.generator.model.CodegenBlueprintDraft;
import com.bootfather.core.codegen.generator.model.CodegenColumnSpec;
import com.bootfather.core.codegen.generator.model.DatabaseTableSummary;
import com.bootfather.core.codegen.generator.model.GeneratedCodeFile;
import com.bootfather.core.codegen.generator.service.CodegenService;
import com.bootfather.core.framework.api.ApiResponse;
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
 * 双原生数据库自省与 FreeMarker 全栈规范代码生成器 REST 控制器。
 */
@Tag(name = "Codegen Studio", description = "MySQL/PostgreSQL 实时表自省、AI 起草蓝图、代码预览与 ZIP 打包下载")
@RestController
@RequestMapping("/api/v1/codegen")
public class CodegenController {

    private static final MediaType ZIP_MEDIA_TYPE = MediaType.parseMediaType("application/zip");

    private final CodegenService codegenService;

    public CodegenController(CodegenService codegenService) {
        this.codegenService = codegenService;
    }

    @Operation(summary = "自省当前活跃数据库的全部业务物理表")
    @SaCheckPermission("codegen:manage:read")
    @GetMapping("/tables")
    public ApiResponse<List<DatabaseTableSummary>> listTables() {
        return ApiResponse.ok(codegenService.listDatabaseTables());
    }

    @Operation(summary = "自省指定物理表的业务字段列（自动跳过 AuditableEntity 基类公共列）")
    @SaCheckPermission("codegen:manage:read")
    @GetMapping("/tables/{tableName}/columns")
    public ApiResponse<List<CodegenColumnSpec>> inspectTableColumns(@PathVariable String tableName) {
        return ApiResponse.ok(codegenService.inspectTableColumns(tableName));
    }

    @Operation(summary = "查询当前租户全部代码生成蓝图")
    @SaCheckPermission("codegen:manage:read")
    @GetMapping("/blueprints")
    public ApiResponse<List<CodegenService.BlueprintView>> listBlueprints(
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(codegenService.listBlueprints(keyword));
    }

    @Operation(summary = "新增代码生成蓝图")
    @SaCheckPermission("codegen:manage:write")
    @PostMapping("/blueprints")
    public ApiResponse<CodegenService.BlueprintView> createBlueprint(
            @Valid @RequestBody CreateBlueprintPayload payload) {
        CodegenService.SaveBlueprintCommand cmd = new CodegenService.SaveBlueprintCommand(
                payload.blueprintCode(),
                payload.moduleName(),
                payload.packageName(),
                payload.entityName(),
                payload.tableName(),
                payload.businessTitle(),
                payload.permissionPrefix(),
                payload.author(),
                payload.columnsJson(),
                payload.columns(),
                payload.status(),
                payload.templateType(),
                payload.parentMenuId()
        );
        return ApiResponse.ok(codegenService.createBlueprint(cmd));
    }

    @Operation(summary = "更新指定代码生成蓝图")
    @SaCheckPermission("codegen:manage:write")
    @PutMapping("/blueprints/{id}")
    public ApiResponse<CodegenService.BlueprintView> updateBlueprint(
            @PathVariable Long id,
            @RequestBody UpdateBlueprintPayload payload) {
        CodegenService.SaveBlueprintCommand cmd = new CodegenService.SaveBlueprintCommand(
                payload.blueprintCode(),
                payload.moduleName(),
                payload.packageName(),
                payload.entityName(),
                payload.tableName(),
                payload.businessTitle(),
                payload.permissionPrefix(),
                payload.author(),
                payload.columnsJson(),
                payload.columns(),
                payload.status(),
                payload.templateType(),
                payload.parentMenuId()
        );
        return ApiResponse.ok(codegenService.updateBlueprint(id, cmd));
    }

    @Operation(summary = "重新自省数据库物理表并同步新增字段至代码生成蓝图")
    @SaCheckPermission("codegen:manage:write")
    @PostMapping("/blueprints/{id}/sync-db")
    public ApiResponse<CodegenService.BlueprintView> syncBlueprintFromDb(@PathVariable Long id) {
        return ApiResponse.ok(codegenService.syncFromDatabase(id));
    }

    @Operation(summary = "逻辑删除指定代码生成蓝图")
    @SaCheckPermission("codegen:manage:write")
    @DeleteMapping("/blueprints/{id}")
    public ApiResponse<Void> deleteBlueprint(@PathVariable Long id) {
        codegenService.deleteBlueprint(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "基于自然语言需求一键起草全栈代码生成蓝图")
    @SaCheckPermission("codegen:manage:write")
    @PostMapping("/blueprints/ai-draft")
    public ApiResponse<CodegenBlueprintDraft> aiDraftBlueprint(@RequestBody AiDraftPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        String requirement = resolveRequirement(payload);
        CodegenService.AiDraftBlueprintCommand cmd = new CodegenService.AiDraftBlueprintCommand(
                requirement,
                payload == null ? null : payload.moduleName(),
                payload == null ? null : payload.packageName(),
                payload == null ? null : payload.providerCode()
        );
        return ApiResponse.ok(codegenService.aiDraftBlueprint(subject, cmd));
    }

    @Operation(summary = "实时预览指定蓝图生成的 9 个全栈源码文件")
    @SaCheckPermission("codegen:manage:read")
    @GetMapping("/blueprints/{id}/preview")
    public ApiResponse<List<GeneratedCodeFile>> previewBlueprint(@PathVariable Long id) {
        return ApiResponse.ok(codegenService.previewBlueprint(id));
    }

    @Operation(summary = "打包下载指定蓝图的完整全栈代码 ZIP 压缩包")
    @SaCheckPermission("codegen:manage:read")
    @GetMapping("/blueprints/{id}/download")
    public ResponseEntity<byte[]> downloadBlueprintZip(@PathVariable Long id) {
        CodegenService.ZipDownloadBundle bundle = codegenService.downloadBlueprintZip(id);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(ZIP_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment().filename(bundle.fileName()).build());
        return ResponseEntity.ok().headers(headers).body(bundle.bytes());
    }

    private String resolveRequirement(AiDraftPayload payload) {
        if (payload == null) {
            return null;
        }
        if (payload.requirement() != null && !payload.requirement().isBlank()) {
            return payload.requirement();
        }
        return payload.prompt();
    }

    public record CreateBlueprintPayload(
            @NotBlank(message = "blueprintCode 不能为空") String blueprintCode,
            @NotBlank(message = "moduleName 不能为空") String moduleName,
            @NotBlank(message = "packageName 不能为空") String packageName,
            @NotBlank(message = "entityName 不能为空") String entityName,
            @NotBlank(message = "tableName 不能为空") String tableName,
            @NotBlank(message = "businessTitle 不能为空") String businessTitle,
            @NotBlank(message = "permissionPrefix 不能为空") String permissionPrefix,
            String author,
            String columnsJson,
            List<CodegenColumnSpec> columns,
            String status,
            String templateType,
            Long parentMenuId
    ) {
    }

    public record UpdateBlueprintPayload(
            String blueprintCode,
            String moduleName,
            String packageName,
            String entityName,
            String tableName,
            String businessTitle,
            String permissionPrefix,
            String author,
            String columnsJson,
            List<CodegenColumnSpec> columns,
            String status,
            String templateType,
            Long parentMenuId
    ) {
    }

    public record AiDraftPayload(
            String requirement,
            String prompt,
            String moduleName,
            String packageName,
            String providerCode
    ) {
    }
}
