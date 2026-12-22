package com.bootfather.core.codegen.form.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.codegen.form.model.AiFormGenerateRequest;
import com.bootfather.core.codegen.form.model.FormFieldSpec;
import com.bootfather.core.codegen.form.model.FormSchemaDsl;
import com.bootfather.core.codegen.form.service.LowCodeFormService;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.web.guard.OperationLog;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * 轻量化 JSON Schema 动态表单设计、自然语言 AI 生成与数据填报 REST 控制器。
 */
@Tag(name = "LowCode Dynamic Forms", description = "动态表单 Schema 维护、自然语言生成 DSL 与业务数据填报校验")
@RestController
@RequestMapping("/api/v1/lowcode/forms")
public class LowCodeFormController {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final LowCodeFormService formService;

    public LowCodeFormController(LowCodeFormService formService) {
        this.formService = formService;
    }

    @Operation(summary = "查询当前租户全部动态表单定义")
    @SaCheckPermission("lowcode:form:read")
    @GetMapping
    public ApiResponse<List<LowCodeFormService.FormSchemaView>> listForms(
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(formService.listForms(keyword));
    }

    @Operation(summary = "查询单个动态表单 Schema 详情")
    @SaCheckPermission("lowcode:form:read")
    @GetMapping("/{id}")
    public ApiResponse<LowCodeFormService.FormSchemaView> getForm(@PathVariable Long id) {
        return ApiResponse.ok(formService.getForm(id));
    }

    @Operation(summary = "创建动态表单定义")
    @SaCheckPermission("lowcode:form:write")
    @PostMapping
    public ApiResponse<LowCodeFormService.FormSchemaView> createForm(
            @Valid @RequestBody CreateFormPayload payload) {
        LowCodeFormService.SaveFormCommand cmd = new LowCodeFormService.SaveFormCommand(
                payload.formCode(),
                payload.formName(),
                payload.description(),
                payload.schemaJson(),
                payload.fields(),
                payload.status(),
                payload.workflowProcessCode()
        );
        return ApiResponse.ok(formService.createForm(cmd));
    }

    @Operation(summary = "更新指定动态表单定义")
    @SaCheckPermission("lowcode:form:write")
    @PutMapping("/{id}")
    public ApiResponse<LowCodeFormService.FormSchemaView> updateForm(
            @PathVariable Long id,
            @RequestBody UpdateFormPayload payload) {
        LowCodeFormService.SaveFormCommand cmd = new LowCodeFormService.SaveFormCommand(
                payload.formCode(),
                payload.formName(),
                payload.description(),
                payload.schemaJson(),
                payload.fields(),
                payload.status(),
                payload.workflowProcessCode()
        );
        return ApiResponse.ok(formService.updateForm(id, cmd));
    }

    @Operation(summary = "逻辑删除指定动态表单")
    @SaCheckPermission("lowcode:form:write")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteForm(@PathVariable Long id) {
        formService.deleteForm(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "基于自然语言需求一键生成动态表单 JSON Schema DSL")
    @SaCheckPermission("lowcode:form:write")
    @PostMapping("/ai-generate")
    public ApiResponse<FormSchemaDsl> aiGenerateForm(@RequestBody AiFormGeneratePayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        String requirement = resolveRequirement(payload);
        AiFormGenerateRequest req = new AiFormGenerateRequest(
                requirement,
                payload == null ? null : payload.formCode(),
                payload == null ? null : payload.formName(),
                payload == null ? null : payload.providerCode(),
                payload == null ? null : payload.modelName()
        );
        return ApiResponse.ok(formService.generateFormByNaturalLanguage(subject, req));
    }

    @Operation(summary = "分页查询指定动态表单的历史提交数据")
    @SaCheckPermission("lowcode:form:read")
    @GetMapping("/{id}/submissions")
    public ApiResponse<PageResult<LowCodeFormService.FormSubmissionView>> pageSubmissions(
            @PathVariable Long id,
            @Valid PageQuery query) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(formService.pageSubmissions(subject, id, query));
    }

    @Operation(summary = "使用 FastExcel 导出指定动态表单的提交记录 (.xlsx)")
    @SaCheckPermission("lowcode:form:read")
    @OperationLog(module = "LOWCODE", action = "EXPORT_FORM_SUBMISSIONS", description = "导出动态表单提交记录")
    @GetMapping("/{id}/submissions/export")
    public ResponseEntity<byte[]> exportSubmissions(@PathVariable Long id) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        byte[] bytes = formService.exportSubmissionsExcel(subject, id);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX_MEDIA_TYPE);
        headers.setContentDisposition(
                ContentDisposition.attachment().filename("form-" + id + "-submissions.xlsx").build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @Operation(summary = "按表单 Schema 严格校验并提交一条业务数据记录")
    @SaCheckPermission("lowcode:form:read")
    @PostMapping("/{id}/submissions")
    public ApiResponse<LowCodeFormService.FormSubmissionView> submitForm(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, Object> body) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        Map<String, Object> submissionData = unwrapSubmissionData(body);
        return ApiResponse.ok(formService.submitForm(subject, id, submissionData));
    }

    @Operation(summary = "逻辑删除指定表单提交记录")
    @SaCheckPermission("lowcode:form:write")
    @DeleteMapping("/submissions/{subId}")
    public ApiResponse<Void> deleteSubmission(@PathVariable Long subId) {
        formService.deleteSubmission(subId);
        return ApiResponse.ok();
    }

    private String resolveRequirement(AiFormGeneratePayload payload) {
        if (payload == null) {
            return null;
        }
        if (payload.requirement() != null && !payload.requirement().isBlank()) {
            return payload.requirement();
        }
        return payload.prompt();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> unwrapSubmissionData(Map<String, Object> body) {
        if (body == null || body.isEmpty()) {
            return Map.of();
        }
        if (body.size() == 1 && body.get("data") instanceof Map<?, ?> nested) {
            Map<String, Object> unwrapped = new LinkedHashMap<>();
            nested.forEach((k, v) -> unwrapped.put(String.valueOf(k), v));
            return unwrapped;
        }
        return body;
    }

    public record CreateFormPayload(
            @NotBlank(message = "formCode 不能为空") String formCode,
            @NotBlank(message = "formName 不能为空") String formName,
            String description,
            String schemaJson,
            List<FormFieldSpec> fields,
            String status,
            String workflowProcessCode
    ) {
    }

    public record UpdateFormPayload(
            String formCode,
            String formName,
            String description,
            String schemaJson,
            List<FormFieldSpec> fields,
            String status,
            String workflowProcessCode
    ) {
    }

    public record AiFormGeneratePayload(
            String requirement,
            String prompt,
            String formCode,
            String formName,
            String providerCode,
            String modelName
    ) {
    }
}
