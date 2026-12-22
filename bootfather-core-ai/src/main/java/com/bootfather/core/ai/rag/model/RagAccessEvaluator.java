package com.bootfather.core.ai.rag.model;

import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.tenant.context.TenantContext;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 权限感知 RAG 确定性 RBAC 访问裁决器（纵深防御核心）。
 *
 * <p>为何在 SQL 级前置过滤之外仍必须执行本裁决器：
 * <ul>
 *   <li>知识库列表、文档列表与向量召回候选集统一遵循单一事实源裁决矩阵，杜绝各处条件漂移；</li>
 *   <li>遵循 Fail-Closed（默认拒绝）原则：任何空主体、跨租户、空可见性或未知角色均直接拒绝；</li>
 *   <li>严防同租户 {@code SUPER_ADMIN} 跨租户越权，平台租户（{@code tenantId == 0}）仅允许在显式切换至同一租户上下文时检视。</li>
 * </ul>
 * </p>
 */
@Component
public class RagAccessEvaluator {

    public static final String SUPER_ADMIN_ROLE = "SUPER_ADMIN";

    /**
     * 判定指定认证主体是否有权访问目标知识库、文档或向量切片。
     *
     * @param subject         当前登录认证主体
     * @param docTenantId     目标资源所属租户 ID
     * @param docDeptId       目标资源所属部门 ID
     * @param scope           目标资源可见性级别
     * @param allowedRolesCsv 允许访问的角色编码列表（逗号分隔，仅 {@link RagVisibilityScope#ROLE_RESTRICTED} 生效）
     * @param ownerUserId     目标资源所有者用户 ID（仅 {@link RagVisibilityScope#PRIVATE} 生效）
     * @return 允许访问返回 {@code true}，否则返回 {@code false}
     */
    public boolean canAccess(AuthSubject subject,
                             Long docTenantId,
                             Long docDeptId,
                             RagVisibilityScope scope,
                             String allowedRolesCsv,
                             Long ownerUserId) {
        if (subject == null || scope == null) {
            return false;
        }
        long subjectTenant = subject.tenantId() == null ? 0L : subject.tenantId();
        long targetTenant = docTenantId == null ? 0L : docTenantId;

        if (subjectTenant != targetTenant) {
            Long explicitTenant = TenantContext.getExplicitTenantId();
            boolean platformInspectingSameTenant = (subjectTenant == 0L
                    && isSuperAdmin(subject)
                    && explicitTenant != null
                    && explicitTenant.longValue() == targetTenant);
            if (!platformInspectingSameTenant) {
                return false;
            }
        }

        if (isSuperAdmin(subject)) {
            return true;
        }

        return switch (scope) {
            case PUBLIC -> true;
            case DEPARTMENT -> hasDepartmentAccess(subject, docDeptId);
            case ROLE_RESTRICTED -> hasRoleAccess(subject, allowedRolesCsv);
            case PRIVATE -> ownerUserId != null && ownerUserId.equals(subject.userId());
        };
    }

    /**
     * 判断主体是否持有同租户超级管理员角色。
     *
     * @param subject 当前认证主体
     * @return 是否超级管理员
     */
    public boolean isSuperAdmin(AuthSubject subject) {
        if (subject == null || subject.roles() == null || subject.roles().isEmpty()) {
            return false;
        }
        for (String role : subject.roles()) {
            if (role != null && SUPER_ADMIN_ROLE.equalsIgnoreCase(role.trim())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 解析当前主体在 RAG 检索中应绑定的唯一有效租户 ID。
     *
     * @param subject 当前认证主体
     * @return 生效租户 ID
     */
    public long resolveEffectiveTenantId(AuthSubject subject) {
        if (subject == null) {
            return 0L;
        }
        long subjectTenant = subject.tenantId() == null ? 0L : subject.tenantId();
        if (subjectTenant == 0L && isSuperAdmin(subject)) {
            Long explicit = TenantContext.getExplicitTenantId();
            if (explicit != null) {
                return explicit;
            }
        }
        return subjectTenant;
    }

    /**
     * 汇总主体有权访问的部门 ID 集合（合并 {@code accessibleDeptIds} 与自身所属 {@code departmentId}）。
     *
     * @param subject 当前认证主体
     * @return 去重后的可访问部门 ID 集合
     */
    public Set<Long> resolveAuthorizedDepartmentIds(AuthSubject subject) {
        Set<Long> result = new LinkedHashSet<>();
        if (subject == null) {
            return result;
        }
        if (subject.accessibleDeptIds() != null) {
            for (Long deptId : subject.accessibleDeptIds()) {
                if (deptId != null && deptId > 0L) {
                    result.add(deptId);
                }
            }
        }
        if (subject.departmentId() != null && subject.departmentId() > 0L) {
            result.add(subject.departmentId());
        }
        return result;
    }

    /**
     * 规范化解析逗号分隔的角色白名单为大写去重集合。
     *
     * @param allowedRolesCsv 逗号分隔的角色编码串
     * @return 大写角色编码集合
     */
    public static Set<String> parseRolesCsv(String allowedRolesCsv) {
        Set<String> roles = new LinkedHashSet<>();
        if (allowedRolesCsv == null || allowedRolesCsv.isBlank()) {
            return roles;
        }
        String[] parts = allowedRolesCsv.split(",");
        for (String part : parts) {
            if (part != null && !part.isBlank()) {
                roles.add(part.trim().toUpperCase(Locale.ROOT));
            }
        }
        return roles;
    }

    /**
     * 将角色 CSV 规范化为无多余空格的大写逗号串联格式（便于 SQL 前置精确匹配）。
     *
     * @param rawCsv 原始角色 CSV
     * @return 规范化后的角色 CSV
     */
    public static String normalizeRolesCsv(String rawCsv) {
        Set<String> parsed = parseRolesCsv(rawCsv);
        return parsed.isEmpty() ? "" : String.join(",", parsed);
    }

    private boolean hasDepartmentAccess(AuthSubject subject, Long docDeptId) {
        // departmentId <= 0 视为无有效部门归属，严禁不同未分配部门用户借 0 == 0 互相访问 DEPARTMENT 级知识库
        if (docDeptId == null || docDeptId <= 0L) {
            return false;
        }
        if (subject.accessibleDeptIds() != null && subject.accessibleDeptIds().contains(docDeptId)) {
            return true;
        }
        return docDeptId.equals(subject.departmentId());
    }

    private boolean hasRoleAccess(AuthSubject subject, String allowedRolesCsv) {
        if (subject.roles() == null || subject.roles().isEmpty()) {
            return false;
        }
        Set<String> allowed = parseRolesCsv(allowedRolesCsv);
        if (allowed.isEmpty()) {
            return false;
        }
        for (String role : subject.roles()) {
            if (role != null && allowed.contains(role.trim().toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }
}
