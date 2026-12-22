package com.bootfather.core.framework.datascope;

import com.baomidou.mybatisplus.extension.plugins.handler.MultiDataPermissionHandler;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.StringValue;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;

/**
 * BootFather 通用行级数据权限 MyBatis-Plus {@link MultiDataPermissionHandler} 实现。
 *
 * <p>支持全部 5 级数据权限（{@code ALL} / {@code CUSTOM} / {@code DEPT_AND_CHILDREN} / {@code DEPT_ONLY} /
 * {@code SELF_ONLY}）。仅当 Mapper 方法/接口标注 {@link DataScope} 或当前线程显式激活了
 * {@link DataScopeContext#getActiveRule()} 时才改写 SQL WHERE 条件，保障底层认证与元数据查询零副作用。</p>
 */
public class BootFatherDataScopeHandler implements MultiDataPermissionHandler {

    private static final String SCOPE_ALL = "ALL";
    private static final String SCOPE_CUSTOM = "CUSTOM";
    private static final String SCOPE_DEPT_AND_CHILDREN = "DEPT_AND_CHILDREN";
    private static final String SCOPE_DEPT_ONLY = "DEPT_ONLY";
    private static final String SCOPE_SELF_ONLY = "SELF_ONLY";

    /**
     * 当 {@code @DataScope.tableName} 留空时默认跳过改写的平台元数据、基础系统与关联表集合
     * （这些表无 {@code department_id} 业务归属列，盲目改写会导致 SQL 报错或破坏认证/审计查询）。
     */
    private static final Set<String> EXCLUDED_METADATA_TABLES = Set.of(
            "bf_framework_metadata",
            "bf_tenant_account",
            "bf_tenant_package",
            "bf_iam_role",
            "bf_iam_permission",
            "bf_iam_user_role",
            "bf_iam_role_permission",
            "bf_iam_role_dept",
            "bf_iam_user_position",
            "bf_iam_department",
            "bf_iam_position",
            "bf_iam_audit_log",
            "bf_iam_login_record",
            "bf_codegen_blueprint",
            "bf_lc_form_schema",
            "bf_lc_form_submission",
            "bf_pay_order",
            "bf_pay_webhook_event",
            "bf_social_binding",
            "bf_bridge_connector",
            "bf_chatbi_datasource_policy",
            "bf_chatbi_query_log",
            "bf_wf_process_def",
            "bf_wf_instance",
            "bf_wf_task",
            "flyway_schema_history"
    );

    private static final List<String> EXCLUDED_TABLE_PREFIXES = List.of(
            "bf_infra_",
            "bf_ai_",
            "bf_rag_"
    );

    private final DataScopeContextProvider contextProvider;
    private final Map<String, Optional<DataScopeContext.DataScopeRule>> annotationCache = new ConcurrentHashMap<>();

    public BootFatherDataScopeHandler(DataScopeContextProvider contextProvider) {
        this.contextProvider = contextProvider;
    }

    @Override
    public Expression getSqlSegment(Table table, Expression where, String mappedStatementId) {
        DataScopeContext.DataScopeRule rule = resolveActiveRule(mappedStatementId);
        if (rule == null || !rule.enabled()) {
            return null;
        }
        if (!matchesTargetTable(table, rule.tableName(), rule.tableAlias())) {
            return null;
        }

        DataScopeContext.ScopeSnapshot scope = resolveCurrentScope();
        if (scope == null || scope.scopeLevel() == null || scope.scopeLevel().isBlank()) {
            return null;
        }

        String level = scope.scopeLevel().trim().toUpperCase(Locale.ROOT);
        if (SCOPE_ALL.equals(level)) {
            return null;
        }

        if (SCOPE_SELF_ONLY.equals(level)) {
            return buildSelfExpression(table, rule.userColumn(), scope);
        }

        if (SCOPE_CUSTOM.equals(level) || SCOPE_DEPT_AND_CHILDREN.equals(level) || SCOPE_DEPT_ONLY.equals(level)) {
            Set<Long> deptIds = collectEffectiveDeptIds(level, scope);
            if (!deptIds.isEmpty()) {
                return buildDeptInExpression(table, rule.deptColumn(), deptIds);
            }
            return buildSelfExpression(table, rule.userColumn(), scope);
        }

        // 未知级别按最小权限退化为仅本人可见，避免静默放行越权
        return buildSelfExpression(table, rule.userColumn(), scope);
    }

    private DataScopeContext.DataScopeRule resolveActiveRule(String mappedStatementId) {
        DataScopeContext.DataScopeRule threadRule = DataScopeContext.getActiveRule();
        if (threadRule != null) {
            return threadRule;
        }
        if (mappedStatementId == null || mappedStatementId.isBlank()) {
            return null;
        }
        return annotationCache.computeIfAbsent(mappedStatementId, this::inspectMapperAnnotation).orElse(null);
    }

    private Optional<DataScopeContext.DataScopeRule> inspectMapperAnnotation(String mappedStatementId) {
        int lastDot = mappedStatementId.lastIndexOf('.');
        if (lastDot <= 0 || lastDot >= mappedStatementId.length() - 1) {
            return Optional.empty();
        }
        String className = mappedStatementId.substring(0, lastDot);
        String rawMethodName = mappedStatementId.substring(lastDot + 1);
        // 兼容 MyBatis-Plus 分页插件自动派生的 COUNT 语句后缀
        String methodName = stripCountSuffix(rawMethodName);

        try {
            Class<?> mapperClass = Class.forName(className, false, Thread.currentThread().getContextClassLoader());
            for (Method method : mapperClass.getMethods()) {
                if (method.getName().equals(methodName)) {
                    DataScope methodAnn = method.getAnnotation(DataScope.class);
                    if (methodAnn != null) {
                        return Optional.of(DataScopeContext.DataScopeRule.fromAnnotation(methodAnn));
                    }
                }
            }
            DataScope classAnn = mapperClass.getAnnotation(DataScope.class);
            if (classAnn != null) {
                return Optional.of(DataScopeContext.DataScopeRule.fromAnnotation(classAnn));
            }
        } catch (ClassNotFoundException ignored) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private String stripCountSuffix(String methodName) {
        if (methodName.endsWith("_mpCount")) {
            return methodName.substring(0, methodName.length() - "_mpCount".length());
        }
        if (methodName.endsWith("_COUNT")) {
            return methodName.substring(0, methodName.length() - "_COUNT".length());
        }
        return methodName;
    }

    private DataScopeContext.ScopeSnapshot resolveCurrentScope() {
        DataScopeContext.ScopeSnapshot local = DataScopeContext.get();
        if (local != null) {
            return local;
        }
        if (contextProvider != null) {
            return contextProvider.currentScope().orElse(null);
        }
        return null;
    }

    private boolean matchesTargetTable(Table table, String configuredTableName, String configuredAlias) {
        if (table == null || table.getName() == null || table.getName().isBlank()) {
            return false;
        }
        String actualTable = normalizeTableIdentifier(table.getName());
        if (configuredTableName != null && !configuredTableName.isBlank()) {
            String expectedTable = normalizeTableIdentifier(configuredTableName);
            if (!expectedTable.equalsIgnoreCase(actualTable)) {
                return false;
            }
        } else if (isExcludedMetadataTable(actualTable)) {
            return false;
        }
        if (configuredAlias == null || configuredAlias.isBlank()) {
            return true;
        }
        String expectedAlias = stripIdentifierQuotes(configuredAlias.trim());
        if (table.getAlias() != null && table.getAlias().getName() != null
                && expectedAlias.equalsIgnoreCase(stripIdentifierQuotes(table.getAlias().getName().trim()))) {
            return true;
        }
        return expectedAlias.equalsIgnoreCase(actualTable);
    }

    private boolean isExcludedMetadataTable(String normalizedTableName) {
        String lower = normalizedTableName.toLowerCase(Locale.ROOT);
        if (EXCLUDED_METADATA_TABLES.contains(lower)) {
            return true;
        }
        for (String prefix : EXCLUDED_TABLE_PREFIXES) {
            if (lower.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private String normalizeTableIdentifier(String rawName) {
        String trimmed = rawName.trim();
        int lastDot = trimmed.lastIndexOf('.');
        String unqualified = lastDot >= 0 && lastDot < trimmed.length() - 1
                ? trimmed.substring(lastDot + 1) : trimmed;
        return stripIdentifierQuotes(unqualified);
    }

    private String stripIdentifierQuotes(String raw) {
        if (raw.length() >= 2) {
            char first = raw.charAt(0);
            char last = raw.charAt(raw.length() - 1);
            if ((first == '`' && last == '`') || (first == '"' && last == '"')) {
                return raw.substring(1, raw.length() - 1);
            }
        }
        return raw;
    }

    private Set<Long> collectEffectiveDeptIds(String level, DataScopeContext.ScopeSnapshot scope) {
        if (SCOPE_DEPT_ONLY.equals(level)) {
            if (scope.accessibleDeptIds() != null && !scope.accessibleDeptIds().isEmpty()) {
                return scope.accessibleDeptIds();
            }
            return scope.departmentId() == null ? Collections.emptySet() : Set.of(scope.departmentId());
        }
        if (scope.accessibleDeptIds() != null && !scope.accessibleDeptIds().isEmpty()) {
            return scope.accessibleDeptIds();
        }
        if (SCOPE_DEPT_AND_CHILDREN.equals(level) && scope.departmentId() != null) {
            return Set.of(scope.departmentId());
        }
        return Collections.emptySet();
    }

    private Expression buildDeptInExpression(Table table, String deptColumn, Set<Long> deptIds) {
        String colName = (deptColumn == null || deptColumn.isBlank()) ? "department_id" : deptColumn.trim();
        Column column = buildColumn(table, colName);
        List<Long> sorted = new ArrayList<>(new LinkedHashSet<>(deptIds));
        Collections.sort(sorted);
        List<LongValue> values = sorted.stream().map(LongValue::new).toList();
        return new InExpression(column, new ParenthesedExpressionList<>(values));
    }

    private Expression buildSelfExpression(Table table, String userColumn, DataScopeContext.ScopeSnapshot scope) {
        String colName = (userColumn == null || userColumn.isBlank()) ? "user_id" : userColumn.trim();
        Column column = buildColumn(table, colName);
        if ("created_by".equalsIgnoreCase(colName)) {
            String raw = scope.username();
            // 拒绝反斜杠与控制字符防 MySQL 反斜杠转义逃逸，按 SQL 标准双写单引号防注入与撇号语法错
            if (raw != null && !raw.isBlank()
                    && raw.indexOf('\\') < 0 && raw.indexOf('\0') < 0
                    && raw.indexOf('\r') < 0 && raw.indexOf('\n') < 0) {
                return new EqualsTo(column, new StringValue().withValue(raw.replace("'", "''")));
            }
            return new EqualsTo(new LongValue(1L), new LongValue(0L));
        }
        if (scope.userId() != null) {
            return new EqualsTo(column, new LongValue(scope.userId()));
        }
        return new EqualsTo(new LongValue(1L), new LongValue(0L));
    }

    private Column buildColumn(Table table, String columnName) {
        if (table != null && table.getAlias() != null && table.getAlias().getName() != null
                && !table.getAlias().getName().isBlank()) {
            return new Column(table.getAlias().getName() + "." + columnName);
        }
        return new Column(columnName);
    }
}
