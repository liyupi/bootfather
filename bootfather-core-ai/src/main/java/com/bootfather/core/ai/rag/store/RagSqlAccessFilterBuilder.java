package com.bootfather.core.ai.rag.store;

import com.bootfather.core.ai.rag.model.RagAccessEvaluator;
import com.bootfather.core.auth.model.AuthSubject;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 权限感知 RAG 双库通用 SQL 级 RBAC 前置过滤构建器（同时兼容 MySQL 8 / PostgreSQL 17 / DM8 / Kingbase / H2）。
 *
 * <p>为何所有参数严格使用 {@code ?} 预编译占位符：杜绝 SQL 注入，并保证在向量距离排序前即由数据库引擎裁剪越权切片。</p>
 */
final class RagSqlAccessFilterBuilder {

    private RagSqlAccessFilterBuilder() {
    }

    static SqlFilterClause build(AuthSubject subject, List<Long> kbIds, RagAccessEvaluator accessEvaluator) {
        StringBuilder sql = new StringBuilder();
        List<Object> params = new ArrayList<>();

        long tenantId = accessEvaluator.resolveEffectiveTenantId(subject);
        sql.append("c.tenant_id = ? AND c.deleted = 0");
        params.add(tenantId);

        if (kbIds != null && !kbIds.isEmpty()) {
            Set<Long> cleanKbIds = new LinkedHashSet<>();
            for (Long kbId : kbIds) {
                if (kbId != null) {
                    cleanKbIds.add(kbId);
                }
            }
            if (!cleanKbIds.isEmpty()) {
                sql.append(" AND c.kb_id IN (");
                appendPlaceholders(sql, cleanKbIds.size());
                sql.append(')');
                params.addAll(cleanKbIds);
            }
        }

        if (!accessEvaluator.isSuperAdmin(subject)) {
            // 双层前置权限裁剪：同时校验切片级（c）与所属知识库级（kb）可见性，
            // 防止知识库权限收紧后仍通过旧单文档覆盖策略越权召回切片。
            appendScopeAclPredicate(sql, params, "c", subject, accessEvaluator);
            appendScopeAclPredicate(sql, params, "kb", subject, accessEvaluator);
        }

        return new SqlFilterClause(sql.toString(), params);
    }

    private static void appendScopeAclPredicate(StringBuilder sql,
                                                List<Object> params,
                                                String alias,
                                                AuthSubject subject,
                                                RagAccessEvaluator accessEvaluator) {
        sql.append(" AND (").append(alias).append(".visibility_scope = 'PUBLIC'");
        sql.append(" OR (").append(alias).append(".visibility_scope = 'PRIVATE' AND ")
                .append(alias).append(".owner_user_id = ?)");
        params.add(subject.userId() == null ? -1L : subject.userId());

        Set<Long> deptIds = accessEvaluator.resolveAuthorizedDepartmentIds(subject);
        if (!deptIds.isEmpty()) {
            sql.append(" OR (").append(alias).append(".visibility_scope = 'DEPARTMENT' AND ")
                    .append(alias).append(".department_id IN (");
            appendPlaceholders(sql, deptIds.size());
            sql.append("))");
            params.addAll(deptIds);
        }

        List<String> normalizedRoles = extractNormalizedRoles(subject);
        if (!normalizedRoles.isEmpty()) {
            sql.append(" OR (").append(alias).append(".visibility_scope = 'ROLE_RESTRICTED' AND (");
            for (int i = 0; i < normalizedRoles.size(); i++) {
                if (i > 0) {
                    sql.append(" OR ");
                }
                // 使用标准 SQL 单字符 ESCAPE '!' 同时兼容 MySQL 8 与 PostgreSQL 17，
                // 防止角色名含 `_` / `%` 触发 LIKE 通配符越权匹配（例如 DEPT_MANAGER 误匹配 DEPTXMANAGER）。
                sql.append("UPPER(CONCAT(',', REPLACE(COALESCE(").append(alias)
                        .append(".allowed_roles, ''), ' ', ''), ',')) LIKE ? ESCAPE '!'");
                params.add("%," + escapeLikeWildcards(normalizedRoles.get(i)) + ",%");
            }
            sql.append("))");
        }
        sql.append(')');
    }

    /**
     * 对 SQL {@code LIKE} 模式中的通配符（{@code !} / {@code %} / {@code _}）执行转义，配合 {@code ESCAPE '!'} 使用。
     *
     * @param literal 待匹配的字面量
     * @return 转义后的安全 LIKE 片段
     */
    static String escapeLikeWildcards(String literal) {
        if (literal == null || literal.isEmpty()) {
            return "";
        }
        return literal.replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }

    private static List<String> extractNormalizedRoles(AuthSubject subject) {
        List<String> roles = new ArrayList<>();
        if (subject == null || subject.roles() == null) {
            return roles;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String role : subject.roles()) {
            if (role != null && !role.isBlank()) {
                String upper = role.trim().toUpperCase(Locale.ROOT);
                if (seen.add(upper)) {
                    roles.add(upper);
                }
            }
        }
        return roles;
    }

    private static void appendPlaceholders(StringBuilder sql, int count) {
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sql.append(", ");
            }
            sql.append('?');
        }
    }

    record SqlFilterClause(String whereSql, List<Object> params) {
    }
}
