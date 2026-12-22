package com.bootfather.core.ai.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.ai.service.AiGovernanceService;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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
 * AI 事件流审计、部门 Token 配额策略与用量汇总治理 REST 接口。
 */
@Tag(name = "AI Governance", description = "不可篡改 AI 事件流审计、Token 配额限额与部门用量看板")
@RestController
@RequestMapping("/api/v1/ai")
public class AiGovernanceController {

    private final AiGovernanceService governanceService;

    public AiGovernanceController(AiGovernanceService governanceService) {
        this.governanceService = governanceService;
    }

    @Operation(summary = "分页查询不可篡改 AI 事件审计流（Model-Visible ⟺ Logged）")
    @SaCheckPermission("ai:audit:read")
    @GetMapping("/events")
    public ApiResponse<PageResult<AiGovernanceService.AiEventLogView>> pageEvents(
            @Valid PageQuery query,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String providerCode) {
        return ApiResponse.ok(governanceService.pageEvents(query, status, providerCode));
    }

    @Operation(summary = "查询当前租户全部 AI Token 配额策略")
    @SaCheckPermission("ai:quota:read")
    @GetMapping("/quotas")
    public ApiResponse<List<AiGovernanceService.AiQuotaPolicyView>> listQuotas() {
        return ApiResponse.ok(governanceService.listQuotas());
    }

    @Operation(summary = "新增部门或租户全局 AI Token 配额策略")
    @SaCheckPermission("ai:quota:write")
    @PostMapping("/quotas")
    public ApiResponse<AiGovernanceService.AiQuotaPolicyView> createQuota(
            @RequestBody SaveQuotaRequest request) {
        AiGovernanceService.SaveQuotaCommand cmd = new AiGovernanceService.SaveQuotaCommand(
                request.departmentId(),
                request.dailyTokenLimit(),
                request.monthlyTokenLimit(),
                request.enabled(),
                request.remark()
        );
        return ApiResponse.ok(governanceService.createQuota(cmd));
    }

    @Operation(summary = "更新指定 AI Token 配额策略")
    @SaCheckPermission("ai:quota:write")
    @PutMapping("/quotas/{id}")
    public ApiResponse<AiGovernanceService.AiQuotaPolicyView> updateQuota(
            @PathVariable Long id,
            @RequestBody SaveQuotaRequest request) {
        AiGovernanceService.SaveQuotaCommand cmd = new AiGovernanceService.SaveQuotaCommand(
                request.departmentId(),
                request.dailyTokenLimit(),
                request.monthlyTokenLimit(),
                request.enabled(),
                request.remark()
        );
        return ApiResponse.ok(governanceService.updateQuota(id, cmd));
    }

    @Operation(summary = "逻辑删除指定 AI Token 配额策略")
    @SaCheckPermission("ai:quota:write")
    @DeleteMapping("/quotas/{id}")
    public ApiResponse<Void> deleteQuota(@PathVariable Long id) {
        governanceService.deleteQuota(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "查询 AI Token 用量总览（含按部门、按模型拆解与估算人民币成本）")
    @SaCheckPermission("ai:audit:read")
    @GetMapping("/usage/summary")
    public ApiResponse<AiGovernanceService.AiUsageSummaryView> usageSummary() {
        return ApiResponse.ok(governanceService.getUsageSummary());
    }

    @Operation(summary = "查询近 N 天 AI Token 消耗与估算成本每日趋势")
    @SaCheckPermission("ai:audit:read")
    @GetMapping({"/usage/trend", "/governance/usage/trend"})
    public ApiResponse<List<AiGovernanceService.DailyUsageTrendItem>> usageTrend(
            @RequestParam(name = "days", required = false, defaultValue = "7") Integer days) {
        return ApiResponse.ok(governanceService.getUsageTrend(days));
    }

    public record SaveQuotaRequest(
            Long departmentId,
            Long dailyTokenLimit,
            Long monthlyTokenLimit,
            Boolean enabled,
            String remark
    ) {
    }
}
