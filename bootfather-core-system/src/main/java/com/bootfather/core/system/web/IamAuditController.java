package com.bootfather.core.system.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.system.domain.IamAuditLogEntity;
import com.bootfather.core.system.domain.IamLoginRecordEntity;
import com.bootfather.core.system.service.IamAuditService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDateTime;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 安全审计日志只读查询与 FastExcel 合规导出 REST 接口（覆盖等保三级操作留痕与登录追踪）。
 */
@Tag(name = "IAM Security Audits", description = "不可篡改管理操作审计日志与登录记录只读检索及 Excel 导出")
@RestController
@RequestMapping("/api/v1/system/audits")
public class IamAuditController {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final IamAuditService auditService;

    public IamAuditController(IamAuditService auditService) {
        this.auditService = auditService;
    }

    @Operation(summary = "分页查询管理操作审计日志（支持模块、成败与时间范围筛选）")
    @SaCheckPermission("iam:audit:read")
    @GetMapping("/operations")
    public ApiResponse<PageResult<IamAuditLogEntity>> pageOperations(
            @Valid PageQuery query,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) Boolean success,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startTime,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endTime) {
        return ApiResponse.ok(auditService.pageOperationAudits(query, module, success, startTime, endTime));
    }

    @Operation(summary = "使用 FastExcel 导出管理操作审计日志 (.xlsx)")
    @SaCheckPermission("iam:audit:read")
    @GetMapping("/operations/export")
    public ResponseEntity<byte[]> exportOperations(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) Boolean success,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startTime,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endTime) {
        byte[] bytes = auditService.exportOperationAuditsToExcel(keyword, module, success, startTime, endTime);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment().filename("bootfather-audit-logs.xlsx").build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @Operation(summary = "分页查询登录成功与失败审计记录（含浏览器/OS 与时间范围筛选）")
    @SaCheckPermission("iam:audit:read")
    @GetMapping("/logins")
    public ApiResponse<PageResult<IamLoginRecordEntity>> pageLogins(
            @Valid PageQuery query,
            @RequestParam(required = false) Boolean success,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startTime,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endTime) {
        return ApiResponse.ok(auditService.pageLoginRecords(query, success, startTime, endTime));
    }
}
