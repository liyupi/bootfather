package com.bootfather.core.ai.mcp.builtin;

import com.bootfather.core.ai.guard.PiiRedactionGuard;
import com.bootfather.core.ai.mcp.annotation.BootFatherMcpTool;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.framework.config.BrandProperties;
import com.bootfather.core.framework.persistence.DatabaseDialectDetector;
import com.bootfather.core.framework.persistence.DatabaseVendor;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * BootFather 内置平台受控 MCP 工具集（演示低/中/高三档风险分级、RBAC 细粒度权限门禁与熔断探针）。
 */
@Component
public class BuiltInPlatformMcpTools {

    private final BrandProperties brandProperties;
    private final DatabaseDialectDetector dialectDetector;
    private final PiiRedactionGuard piiRedactionGuard;

    public BuiltInPlatformMcpTools(BrandProperties brandProperties,
                                   DatabaseDialectDetector dialectDetector,
                                   PiiRedactionGuard piiRedactionGuard) {
        this.brandProperties = brandProperties;
        this.dialectDetector = dialectDetector;
        this.piiRedactionGuard = piiRedactionGuard;
    }

    /**
     * 返回平台运行态健康摘要（活跃数据库方言、虚拟线程状态与集中化品牌名）。
     *
     * @return 健康摘要字典
     */
    @BootFatherMcpTool(
            name = "platform.health.summary",
            description = "查询平台运行态健康摘要（活跃数据库方言、虚拟线程状态与品牌信息）",
            requiredPermission = "ai:mcp:use",
            riskLevel = "LOW",
            requireApproval = false
    )
    public Map<String, Object> healthSummary() {
        DatabaseVendor vendor = dialectDetector.getActiveVendor();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("status", "UP");
        summary.put("brandName", brandProperties.getName());
        summary.put("specVersion", brandProperties.getSpecVersion());
        summary.put("databaseVendor", vendor.name());
        summary.put("nativePgVector", vendor.supportsNativePgVector());
        summary.put("virtualThreadActive", Thread.currentThread().isVirtual());
        summary.put("telemetryEnabled", false);
        summary.put("timestamp", Instant.now().toString());
        return summary;
    }

    /**
     * 在当前主体授权部门数据权限范围内返回脱敏用户查询上下文摘要。
     *
     * @param args    查询参数（支持 {@code keyword}）
     * @param subject 当前登录主体
     * @return 脱敏后的授权范围查询结果
     */
    @BootFatherMcpTool(
            name = "platform.user.lookup",
            description = "在当前主体授权部门范围内执行脱敏用户档案查询",
            requiredPermission = "iam:user:read",
            riskLevel = "MEDIUM",
            requireApproval = false
    )
    public Map<String, Object> userLookup(Map<String, Object> args, AuthSubject subject) {
        String rawKeyword = args != null && args.get("keyword") != null ? String.valueOf(args.get("keyword")) : "";
        String safeKeyword = piiRedactionGuard.redactText(rawKeyword).text();
        List<Long> deptScope = subject != null && subject.accessibleDeptIds() != null
                ? new ArrayList<>(subject.accessibleDeptIds()) : List.of();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("operator", subject == null ? "unknown" : subject.username());
        result.put("departmentId", subject == null ? 0L : subject.departmentId());
        result.put("authorizedDeptScope", deptScope);
        result.put("dataScope", subject != null && subject.dataScope() != null ? subject.dataScope().name() : "SELF_ONLY");
        result.put("sanitizedKeyword", safeKeyword);
        result.put("scopeEnforced", true);
        return result;
    }

    /**
     * 高危运维工具：清理平台缓存命名空间（要求 {@code iam:role:write} 权限与审批缝隙备案）。
     *
     * @param args    可选参数（{@code namespace}）
     * @param subject 当前登录主体
     * @return 缓存重置结果
     */
    @BootFatherMcpTool(
            name = "platform.system.reset_cache",
            description = "清理平台高危缓存命名空间（仅限授权超级管理员或运维审批后调用）",
            requiredPermission = "iam:role:write",
            riskLevel = "HIGH",
            requireApproval = true
    )
    public Map<String, Object> resetCache(Map<String, Object> args, AuthSubject subject) {
        String namespace = (args != null && args.get("namespace") != null && !String.valueOf(args.get("namespace")).isBlank())
                ? String.valueOf(args.get("namespace")).trim() : "all";
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("cleared", true);
        result.put("namespace", namespace);
        result.put("operator", subject == null ? "unknown" : subject.username());
        result.put("riskLevel", "HIGH");
        result.put("executedAt", Instant.now().toString());
        return result;
    }

    /**
     * 确定性步数探针工具（供 MCP Agent 最大步数熔断测试与连通性探针复用）。
     *
     * @param args 入参字典（读取 {@code step} 字段并原样回显）
     * @return 探针回显结果
     */
    @BootFatherMcpTool(
            name = "platform.loop.probe",
            description = "确定性步数探针工具（回显 step 参数，用于验证 MCP Agent 步数熔断保护）",
            requiredPermission = "ai:mcp:use",
            riskLevel = "LOW",
            requireApproval = false
    )
    public Map<String, Object> loopProbe(Map<String, Object> args) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("probe", "ok");
        result.put("echo", args == null ? null : args.get("step"));
        return result;
    }
}
