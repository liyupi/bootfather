package com.bootfather.module.chatbi.security;

import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.tenant.config.TenantProperties;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.module.chatbi.domain.ChatBiPolicyEntity;
import com.bootfather.module.chatbi.model.SqlValidationResult;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.AnalyticExpression;
import net.sf.jsqlparser.expression.AnyComparisonExpression;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.JsonAggregateFunction;
import net.sf.jsqlparser.expression.JsonExpression;
import net.sf.jsqlparser.expression.KeepExpression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.MySQLGroupConcat;
import net.sf.jsqlparser.expression.TimezoneExpression;
import net.sf.jsqlparser.expression.TrimFunction;
import net.sf.jsqlparser.expression.UserVariable;
import net.sf.jsqlparser.expression.VariableAssignment;
import net.sf.jsqlparser.expression.WindowDefinition;
import net.sf.jsqlparser.expression.WindowElement;
import net.sf.jsqlparser.expression.WindowOffset;
import net.sf.jsqlparser.expression.WindowRange;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.FullTextSearch;
import net.sf.jsqlparser.expression.operators.relational.IsUnknownExpression;
import net.sf.jsqlparser.expression.operators.relational.LikeExpression;
import net.sf.jsqlparser.expression.operators.relational.MemberOfExpression;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.AllTableColumns;
import net.sf.jsqlparser.statement.select.Distinct;
import net.sf.jsqlparser.statement.select.Fetch;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.FunctionAllColumns;
import net.sf.jsqlparser.statement.select.GroupByElement;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.Limit;
import net.sf.jsqlparser.statement.select.Offset;
import net.sf.jsqlparser.statement.select.OrderByElement;
import net.sf.jsqlparser.statement.select.ParenthesedFromItem;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.SelectVisitorAdapter;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.statement.select.WithItem;
import net.sf.jsqlparser.util.TablesNamesFinder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 基于 JSqlParser 5.4 的 ChatBI SQL AST 只读安全门禁校验器。
 *
 * <p>为何不能使用简单关键字正则代替 AST 校验：正则容易被注释拼接、子查询、{@code UNION}、
 * 写操作 CTE（{@code WITH x AS (DELETE ...) SELECT ...}）、{@code SELECT ... INTO}、锁表子句
 * 以及列别名混淆绕过。本校验器在语法树层逐节点实施默认拒绝，所有不合规语句统一抛出
 * {@link StandardErrorCode#AI_CHATBI_UNSAFE_SQL}（HTTP 403 {@code AI0301}）。</p>
 */
@Component
@ConditionalOnProperty(prefix = "bootfather.plugins.chatbi", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ChatBiSqlAstValidator {

    /** ChatBI 单次只读查询强制最大返回行数上限，防止全表扫描拖垮数据库。 */
    public static final int MAX_ROW_LIMIT = 200;

    /**
     * 平台全局强制禁止查询的敏感密文/凭证列名基线（即使单表策略漏配也绝不允许泄露）。
     */
    public static final Set<String> GLOBAL_SENSITIVE_COLUMNS = Set.of(
            "password_hash",
            "api_key_encrypted",
            "phone_encrypted",
            "auth_header_encrypted",
            "secret_key_encrypted",
            "secret_key_enc",
            "app_secret_encrypted",
            "private_key_encrypted",
            "private_key",
            "access_key",
            "webhook_secret",
            "access_token_encrypted",
            "refresh_token_encrypted"
    );

    /**
     * 禁止在 BI 问数中调用的数据库耗时/文件系统/外联高危函数黑名单。
     */
    private static final Set<String> FORBIDDEN_FUNCTIONS = Set.of(
            "sleep",
            "benchmark",
            "pg_sleep",
            "load_file",
            "pg_read_file",
            "pg_read_binary_file",
            "pg_ls_dir",
            "dblink",
            "dblink_exec",
            "lo_import",
            "lo_export",
            "query_to_xml",
            "row_to_json",
            "to_json",
            "to_jsonb",
            "json_populate_record",
            "jsonb_populate_record",
            "extractvalue",
            "updatexml",
            "xp_cmdshell"
    );

    private static final String TENANT_ID_COLUMN = "tenant_id";

    private static final Pattern LOCKING_KEYWORD_PATTERN = Pattern.compile(
            "(?i)\\b(LOCK\\s+IN\\s+SHARE\\s+MODE|FOR\\s+(UPDATE|SHARE|NO\\s+KEY\\s+UPDATE|KEY\\s+SHARE))\\b");

    private final TenantProperties tenantProperties;

    /**
     * 使用默认多租户配置构造校验器（便于单元测试零依赖实例化）。
     */
    public ChatBiSqlAstValidator() {
        this(new TenantProperties());
    }

    /**
     * 由 Spring 容器注入可选的 {@link TenantProperties}，缺失时安全回退默认开启多租户隔离的配置。
     *
     * @param tenantPropertiesProvider 多租户配置提供器
     */
    @Autowired
    public ChatBiSqlAstValidator(ObjectProvider<TenantProperties> tenantPropertiesProvider) {
        this(tenantPropertiesProvider == null ? new TenantProperties()
                : tenantPropertiesProvider.getIfAvailable(TenantProperties::new));
    }

    /**
     * 使用显式多租户配置构造校验器。
     *
     * @param tenantProperties 多租户属性配置
     */
    public ChatBiSqlAstValidator(TenantProperties tenantProperties) {
        this.tenantProperties = tenantProperties == null ? new TenantProperties() : tenantProperties;
    }

    /**
     * 执行全量 AST 安全校验并在通过时强制补齐或截断 {@code LIMIT 200} 行数上限。
     *
     * @param subject  当前认证主体（用于角色白名单匹配）
     * @param rawSql   待校验的原始 SQL
     * @param policies 当前租户生效的数据源白名单策略列表
     * @return 通过校验的标准化结果
     * @throws BootFatherException 当命中任何非只读、越权表、敏感列、注水注释或多语句风险时抛出 {@code AI0301}
     */
    public SqlValidationResult validateOrThrow(AuthSubject subject, String rawSql, List<ChatBiPolicyEntity> policies) {
        if (rawSql == null || rawSql.isBlank()) {
            throw unsafe("SQL 语句不能为空");
        }
        String trimmed = rawSql.trim();
        rejectCommentsAndStackedDelimiters(trimmed);

        // 允许末尾单个分号，去除后再交给 AST 解析，避免单句合法查询因尾部标点失败
        String singleCandidate = trimmed.endsWith(";")
                ? trimmed.substring(0, trimmed.length() - 1).trim()
                : trimmed;
        if (singleCandidate.isEmpty()) {
            throw unsafe("SQL 语句不能为空");
        }
        if (containsUnquotedSemicolon(singleCandidate)) {
            throw unsafe("禁止执行包含多条语句的堆叠 SQL");
        }
        if (LOCKING_KEYWORD_PATTERN.matcher(stripStringLiterals(singleCandidate)).find()) {
            throw unsafe("禁止在只读问数中使用 FOR UPDATE / LOCK IN SHARE MODE 锁表子句");
        }

        Statements statements = parseStatementsSafely(singleCandidate);
        if (statements == null || statements.size() != 1) {
            throw unsafe("仅允许执行单条只读 SELECT 语句，检测到多语句输入");
        }

        Statement rootStatement = statements.get(0);
        if (!(rootStatement instanceof Select selectStatement)) {
            throw unsafe("仅允许执行只读 SELECT 查询，已拦截非查询语句: "
                    + (rootStatement == null ? "UNKNOWN" : rootStatement.getClass().getSimpleName()));
        }

        Map<String, TablePolicyRule> authorizedTables = buildAuthorizedTableMap(subject, policies);
        if (authorizedTables.isEmpty()) {
            throw unsafe("当前账号暂无任何已授权的 ChatBI 可查询数据表");
        }

        Set<String> referencedTables = extractAndVerifyTables(selectStatement, authorizedTables);
        validateSelectNode(selectStatement, authorizedTables, referencedTables, Set.of(), Map.of());
        // 在用户/LLM 原始 AST 通过只读与列级白名单校验后，强制按当前活跃租户重写 AST，杜绝原生 JDBC 跨租户越权查询
        enforceTenantIsolation(selectStatement, subject, authorizedTables);
        enforceRowLimit(selectStatement);

        return new SqlValidationResult(
                true,
                selectStatement.toString(),
                List.copyOf(referencedTables),
                "SQL AST 只读安全校验通过"
        );
    }

    /**
     * 以非异常模式检测 SQL 安全性，供前端语法与权限预检接口返回结构化诊断结果。
     *
     * @param subject  当前认证主体
     * @param rawSql   待校验 SQL
     * @param policies 数据源白名单策略列表
     * @return 结构化安全校验结果（不安全时 {@code safe=false} 并附带拦截原因）
     */
    public SqlValidationResult inspect(AuthSubject subject, String rawSql, List<ChatBiPolicyEntity> policies) {
        try {
            return validateOrThrow(subject, rawSql, policies);
        } catch (BootFatherException ex) {
            return new SqlValidationResult(false, "", List.of(), ex.getMessage());
        }
    }

    /**
     * 判断指定数据表是否属于全局多租户豁免表（供策略创建时阻止非平台租户挂载全局共享表）。
     *
     * @param tableName 物理表名
     * @return 属于豁免表返回 {@code true}
     */
    public boolean isTenantIgnoredTable(String tableName) {
        return tenantProperties.isIgnoredTable(tableName);
    }

    /**
     * 过滤出当前认证主体有权访问的已启用表策略映射（key 为规范化小写物理表名）。
     *
     * @param subject  当前认证主体
     * @param policies 租户全部策略
     * @return 已授权表策略映射
     */
    public Map<String, ChatBiPolicyEntity> filterAuthorizedPolicies(AuthSubject subject, List<ChatBiPolicyEntity> policies) {
        if (policies == null || policies.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, ChatBiPolicyEntity> result = new LinkedHashMap<>();
        for (ChatBiPolicyEntity policy : policies) {
            if (policy == null || policy.getEnabled() == null || policy.getEnabled() != 1) {
                continue;
            }
            String table = normalizeIdentifier(policy.getTableName());
            if (table.isEmpty()) {
                continue;
            }
            if (isRoleAuthorized(subject, policy.getAllowedRoles())) {
                result.put(table, policy);
            }
        }
        return result;
    }

    private Map<String, TablePolicyRule> buildAuthorizedTableMap(AuthSubject subject, List<ChatBiPolicyEntity> policies) {
        Map<String, ChatBiPolicyEntity> filtered = filterAuthorizedPolicies(subject, policies);
        Map<String, TablePolicyRule> rules = new LinkedHashMap<>();
        for (Map.Entry<String, ChatBiPolicyEntity> entry : filtered.entrySet()) {
            ChatBiPolicyEntity p = entry.getValue();
            Set<String> allowedCols = parseCsvIdentifiers(p.getAllowedColumns());
            boolean wildcardAllowed = allowedCols.isEmpty() || allowedCols.contains("*");
            Set<String> deniedCols = new LinkedHashSet<>(GLOBAL_SENSITIVE_COLUMNS);
            deniedCols.addAll(parseCsvIdentifiers(p.getDeniedColumns()));
            rules.put(entry.getKey(), new TablePolicyRule(
                    entry.getKey(),
                    wildcardAllowed,
                    wildcardAllowed ? Set.of() : allowedCols,
                    deniedCols,
                    !parseCsvIdentifiers(p.getDeniedColumns()).isEmpty()
            ));
        }
        return rules;
    }

    private Set<String> extractAndVerifyTables(Select selectStatement, Map<String, TablePolicyRule> authorizedTables) {
        // 覆写 JSqlParser 5.4 默认 TablesNamesFinder 遗漏的表达式与函数子节点遍历，
        // 防止通过 SUBSTRING(... FROM ... FOR ...) / IS UNKNOWN / MATCH...AGAINST / GROUP_CONCAT / KEEP /
        // AT TIME ZONE / JSON_OBJECTAGG / JSON -> / TRIM FROM / MEMBER OF 隐藏未授权表子查询
        TablesNamesFinder<Void> finder = new TablesNamesFinder<>() {
            @Override
            public <S> Void visit(Function function, S context) {
                if (function.getParameters() != null) {
                    for (Expression param : function.getParameters()) {
                        if (param != null) {
                            param.accept(this, context);
                        }
                    }
                }
                if (function.getNamedParameters() != null) {
                    for (Expression param : function.getNamedParameters()) {
                        if (param != null) {
                            param.accept(this, context);
                        }
                    }
                }
                if (function.getChainedParameters() != null) {
                    for (Expression param : function.getChainedParameters()) {
                        if (param != null) {
                            param.accept(this, context);
                        }
                    }
                }
                if (function.getKeywordArguments() != null) {
                    for (Function.KeywordArgument arg : function.getKeywordArguments()) {
                        if (arg != null && arg.getExpression() != null) {
                            arg.getExpression().accept(this, context);
                        }
                    }
                }
                if (function.getOrderByElements() != null) {
                    for (OrderByElement orderBy : function.getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            orderBy.getExpression().accept(this, context);
                        }
                    }
                }
                if (function.getKeep() != null) {
                    function.getKeep().accept(this, context);
                }
                if (function.getHavingClause() != null && function.getHavingClause().getExpression() != null) {
                    function.getHavingClause().getExpression().accept(this, context);
                }
                if (function.getLimit() != null) {
                    if (function.getLimit().getRowCount() != null) {
                        function.getLimit().getRowCount().accept(this, context);
                    }
                    if (function.getLimit().getOffset() != null) {
                        function.getLimit().getOffset().accept(this, context);
                    }
                }
                if (function.getAttribute() instanceof Expression attrExpr) {
                    attrExpr.accept(this, context);
                }
                return null;
            }

            @Override
            public <S> Void visit(IsUnknownExpression isUnknown, S context) {
                if (isUnknown.getLeftExpression() != null) {
                    isUnknown.getLeftExpression().accept(this, context);
                }
                return null;
            }

            @Override
            public <S> Void visit(FullTextSearch fullTextSearch, S context) {
                if (fullTextSearch.getMatchColumns() != null) {
                    for (Column col : fullTextSearch.getMatchColumns()) {
                        if (col != null) {
                            col.accept(this, context);
                        }
                    }
                }
                if (fullTextSearch.getAgainstValue() != null) {
                    fullTextSearch.getAgainstValue().accept(this, context);
                }
                return null;
            }

            @Override
            public <S> Void visit(MySQLGroupConcat groupConcat, S context) {
                if (groupConcat.getExpressionList() != null) {
                    for (Expression expr : groupConcat.getExpressionList()) {
                        if (expr != null) {
                            expr.accept(this, context);
                        }
                    }
                }
                if (groupConcat.getOrderByElements() != null) {
                    for (OrderByElement orderBy : groupConcat.getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            orderBy.getExpression().accept(this, context);
                        }
                    }
                }
                return null;
            }

            @Override
            public <S> Void visit(KeepExpression keepExpression, S context) {
                if (keepExpression.getOrderByElements() != null) {
                    for (OrderByElement orderBy : keepExpression.getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            orderBy.getExpression().accept(this, context);
                        }
                    }
                }
                return null;
            }

            @Override
            public <S> Void visit(TimezoneExpression timezoneExpression, S context) {
                if (timezoneExpression.getLeftExpression() != null) {
                    timezoneExpression.getLeftExpression().accept(this, context);
                }
                if (timezoneExpression.getTimezoneExpressions() != null) {
                    for (Expression tzExpr : timezoneExpression.getTimezoneExpressions()) {
                        if (tzExpr != null) {
                            tzExpr.accept(this, context);
                        }
                    }
                }
                return null;
            }

            @Override
            public <S> Void visit(JsonAggregateFunction jsonAgg, S context) {
                if (jsonAgg.getExpression() != null) {
                    jsonAgg.getExpression().accept(this, context);
                }
                if (jsonAgg.getKey() instanceof Expression keyExpr) {
                    keyExpr.accept(this, context);
                }
                if (jsonAgg.getValue() instanceof Expression valExpr) {
                    valExpr.accept(this, context);
                }
                if (jsonAgg.getExpressionOrderByElements() != null) {
                    for (OrderByElement orderBy : jsonAgg.getExpressionOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            orderBy.getExpression().accept(this, context);
                        }
                    }
                }
                if (jsonAgg.getFilterExpression() != null) {
                    jsonAgg.getFilterExpression().accept(this, context);
                }
                if (jsonAgg.getPartitionExpressionList() != null) {
                    for (Expression partExpr : jsonAgg.getPartitionExpressionList()) {
                        if (partExpr != null) {
                            partExpr.accept(this, context);
                        }
                    }
                }
                if (jsonAgg.getOrderByElements() != null) {
                    for (OrderByElement orderBy : jsonAgg.getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            orderBy.getExpression().accept(this, context);
                        }
                    }
                }
                return super.visit(jsonAgg, context);
            }

            @Override
            public <S> Void visit(JsonExpression jsonExpr, S context) {
                if (jsonExpr.getExpression() != null) {
                    jsonExpr.getExpression().accept(this, context);
                }
                if (jsonExpr.getIdents() != null) {
                    for (Expression ident : jsonExpr.getIdents()) {
                        if (ident != null) {
                            ident.accept(this, context);
                        }
                    }
                }
                return null;
            }

            @Override
            public <S> Void visit(TrimFunction trimFunction, S context) {
                if (trimFunction.getExpression() != null) {
                    trimFunction.getExpression().accept(this, context);
                }
                if (trimFunction.getFromExpression() != null) {
                    trimFunction.getFromExpression().accept(this, context);
                }
                return null;
            }

            @Override
            public <S> Void visit(MemberOfExpression memberOf, S context) {
                if (memberOf.getLeftExpression() != null) {
                    memberOf.getLeftExpression().accept(this, context);
                }
                if (memberOf.getRightExpression() != null) {
                    memberOf.getRightExpression().accept(this, context);
                }
                return null;
            }
        };
        Set<String> rawTables = finder.getTables((Statement) selectStatement);
        if (rawTables == null || rawTables.isEmpty()) {
            throw unsafe("禁止执行未指定授权数据表的无表查询");
        }
        Set<String> normalizedTables = new LinkedHashSet<>();
        for (String rawTable : rawTables) {
            String normalized = normalizeTableName(rawTable);
            if (normalized.isEmpty() || !authorizedTables.containsKey(normalized)) {
                throw unsafe("数据表未在当前角色 ChatBI 白名单授权范围内: " + rawTable);
            }
            normalizedTables.add(normalized);
        }
        return normalizedTables;
    }

    private void validateSelectNode(Select select,
                                    Map<String, TablePolicyRule> authorizedTables,
                                    Set<String> allReferencedTables,
                                    Set<String> cteAliases,
                                    Map<String, String> outerAliasToTable) {
        if (select == null) {
            throw unsafe("非法的空查询 AST 节点");
        }
        rejectLockingClauses(select);

        // 逐个校验 CTE 并仅在 CTE 主体通过后再将其别名加入后续作用域，且无条件禁止与授权物理表重名（覆盖单租户与多租户）
        Set<String> scopedCteAliases = new LinkedHashSet<>(cteAliases);
        if (select.getWithItemsList() != null) {
            for (WithItem<?> withItem : select.getWithItemsList()) {
                if (withItem.getWithFunctionDeclaration() != null
                        || withItem.getSearchClause() != null
                        || withItem.getCycleClause() != null) {
                    throw unsafe("禁止在 CTE（WITH 子句）中使用 WITH FUNCTION / SEARCH / CYCLE 扩展子句");
                }
                Object cteStatement = withItem.getStatement();
                if (!(cteStatement instanceof ParenthesedSelect cteSelect)) {
                    throw unsafe("禁止在 CTE（WITH 子句）中嵌入非只读查询操作");
                }
                String cteAlias = withItem.getAliasName() == null ? "" : normalizeIdentifier(withItem.getAliasName());
                if (!cteAlias.isEmpty() && authorizedTables.containsKey(cteAlias)) {
                    throw unsafe("禁止 CTE 名称与授权物理表重名以防列级策略或通配符遮蔽绕过: " + cteAlias);
                }
                Set<String> bodyCteAliases = new LinkedHashSet<>(scopedCteAliases);
                if (withItem.isRecursive() && !cteAlias.isEmpty()) {
                    bodyCteAliases.add(cteAlias);
                }
                validateSelectNode(cteSelect, authorizedTables, allReferencedTables,
                        bodyCteAliases, outerAliasToTable);
                if (!cteAlias.isEmpty()) {
                    scopedCteAliases.add(cteAlias);
                }
            }
        }

        if (select instanceof ParenthesedSelect parenthesedSelect) {
            if (parenthesedSelect.getPivot() != null
                    || parenthesedSelect.getUnPivot() != null
                    || parenthesedSelect.getSampleClause() != null) {
                throw unsafe("禁止在只读问数子查询中使用 PIVOT / UNPIVOT / TABLESAMPLE 子句");
            }
            validateSelectNode(parenthesedSelect.getSelect(), authorizedTables, allReferencedTables,
                    scopedCteAliases, outerAliasToTable);
            if (parenthesedSelect.getOrderByElements() != null) {
                Set<String> innerOutputAliases = collectSelectOutputAliases(parenthesedSelect.getSelect());
                Set<String> orderTables = collectDirectPhysicalTables(
                        parenthesedSelect.getSelect(), scopedCteAliases, allReferencedTables);
                for (OrderByElement orderBy : parenthesedSelect.getOrderByElements()) {
                    validateOrderByExpression(orderBy.getExpression(), authorizedTables, outerAliasToTable,
                            orderTables, innerOutputAliases, scopedCteAliases);
                }
            }
            validatePaginationClauses(select, authorizedTables, outerAliasToTable,
                    collectDirectPhysicalTables(parenthesedSelect.getSelect(), scopedCteAliases, allReferencedTables),
                    Set.of(), scopedCteAliases);
            return;
        }
        if (select instanceof SetOperationList setOperationList) {
            List<Select> branches = setOperationList.getSelects();
            if (branches == null || branches.isEmpty()) {
                throw unsafe("UNION 复合查询缺少有效分支");
            }
            for (Select branch : branches) {
                validateSelectNode(branch, authorizedTables, allReferencedTables, scopedCteAliases, outerAliasToTable);
            }
            Set<String> unionTables = collectDirectPhysicalTables(setOperationList, scopedCteAliases, allReferencedTables);
            if (setOperationList.getOrderByElements() != null) {
                Set<String> firstBranchAliases = collectSelectOutputAliases(branches.get(0));
                for (OrderByElement orderBy : setOperationList.getOrderByElements()) {
                    validateOrderByExpression(orderBy.getExpression(), authorizedTables, outerAliasToTable,
                            unionTables, firstBranchAliases, scopedCteAliases);
                }
            }
            validatePaginationClauses(select, authorizedTables, outerAliasToTable, unionTables,
                    Set.of(), scopedCteAliases);
            return;
        }
        if (!(select instanceof PlainSelect plainSelect)) {
            throw unsafe("不支持的只读查询结构: " + select.getClass().getSimpleName());
        }

        if ((plainSelect.getIntoTables() != null && !plainSelect.getIntoTables().isEmpty())
                || plainSelect.getMySqlSelectIntoClause() != null
                || plainSelect.getIntoTempTable() != null) {
            throw unsafe("禁止执行 SELECT ... INTO 写表或导出文件子句");
        }
        if (plainSelect.getOracleHierarchical() != null) {
            throw unsafe("禁止在 ChatBI 只读问数中使用 START WITH / CONNECT BY 层次查询子句");
        }
        if (plainSelect.getPreWhere() != null
                || plainSelect.getPreferringClause() != null
                || (plainSelect.getLateralViews() != null && !plainSelect.getLateralViews().isEmpty())
                || (plainSelect.getSettings() != null && !plainSelect.getSettings().isEmpty())) {
            throw unsafe("禁止在 ChatBI 只读问数中使用 PREWHERE / LATERAL VIEW / PREFERRING / SETTINGS 扩展子句");
        }

        Map<String, String> localAliasToTable = new LinkedHashMap<>();
        Set<String> localPhysicalTables = new LinkedHashSet<>();
        // 派生表别名与 CTE 名称物理隔离，避免同层派生表别名遮蔽后续 JOIN 的真实物理表
        Set<String> localDerivedAliases = new LinkedHashSet<>();
        collectFromItemTables(plainSelect.getFromItem(), localAliasToTable, localPhysicalTables,
                authorizedTables, allReferencedTables, scopedCteAliases, localDerivedAliases, outerAliasToTable);
        if (plainSelect.getJoins() != null) {
            for (Join join : plainSelect.getJoins()) {
                collectFromItemTables(join.getRightItem(), localAliasToTable, localPhysicalTables,
                        authorizedTables, allReferencedTables, scopedCteAliases, localDerivedAliases,
                        outerAliasToTable);
            }
        }
        Set<String> effectiveCteAliases = new LinkedHashSet<>(scopedCteAliases);
        effectiveCteAliases.addAll(localDerivedAliases);

        // 合并外层与当前层表别名映射（内层同名别名覆盖外层），确保相关子查询严格解析外层物理表列策略
        Map<String, String> effectiveAliasToTable = new LinkedHashMap<>(outerAliasToTable);
        effectiveAliasToTable.putAll(localAliasToTable);

        // 当当前层 FROM 全部为已完成内层列级与租户校验的 CTE / 派生子查询时，不再将内层物理表强行下沉为当前层物理表，
        // 避免误拦外层合法派生别名（如 Window Top-N 的 rn、CTE 聚合的 cnt 或 CTE 包装 JOIN 的输出列）；
        // 敏感黑名单与外层相关子查询列策略仍会在 validateColumnReference 中强制复核。
        boolean pureDerivedOrCteSource = localPhysicalTables.isEmpty() && plainSelect.getFromItem() != null;
        Set<String> effectiveTables = pureDerivedOrCteSource
                ? Set.of()
                : (localPhysicalTables.isEmpty() ? allReferencedTables : localPhysicalTables);
        Set<String> selectAliases = collectSelectAliases(plainSelect);

        // PostgreSQL DISTINCT ON (...) 表达式必须经过完整列策略与高危函数校验
        Distinct distinct = plainSelect.getDistinct();
        if (distinct != null && distinct.getOnSelectItems() != null) {
            for (SelectItem<?> onItem : distinct.getOnSelectItems()) {
                validateExpression(onItem.getExpression(), authorizedTables, effectiveAliasToTable, effectiveTables,
                        selectAliases, effectiveCteAliases, false);
            }
        }

        if (plainSelect.getSelectItems() != null) {
            for (SelectItem<?> item : plainSelect.getSelectItems()) {
                Expression expr = item.getExpression();
                if (expr instanceof AllTableColumns allTableCols) {
                    validateWildcardExpansion(allTableCols.getTable(), effectiveAliasToTable, effectiveTables,
                            authorizedTables, effectiveCteAliases);
                } else if (expr instanceof AllColumns) {
                    validateWildcardExpansion(null, effectiveAliasToTable, effectiveTables,
                            authorizedTables, effectiveCteAliases);
                } else {
                    validateExpression(expr, authorizedTables, effectiveAliasToTable, effectiveTables,
                            selectAliases, effectiveCteAliases, false);
                }
            }
        }

        validateFromItemJoins(plainSelect.getFromItem(), authorizedTables, effectiveAliasToTable, effectiveTables,
                selectAliases, effectiveCteAliases);
        if (plainSelect.getJoins() != null) {
            validateJoinList(plainSelect.getJoins(), authorizedTables, effectiveAliasToTable, effectiveTables,
                    selectAliases, effectiveCteAliases);
        }

        validateExpression(plainSelect.getWhere(), authorizedTables, effectiveAliasToTable, effectiveTables,
                selectAliases, effectiveCteAliases, false);
        // HAVING / QUALIFY 禁止依赖 SELECT 别名放行物理列：PostgreSQL 在 HAVING 中始终解析物理列而非 SELECT 别名，
        // 严禁借 `SELECT id, COUNT(id) AS hidden_col ... GROUP BY id HAVING hidden_col ...` 绕过列白名单。
        validateExpression(plainSelect.getHaving(), authorizedTables, effectiveAliasToTable, effectiveTables,
                selectAliases, effectiveCteAliases, false);
        validateExpression(plainSelect.getQualify(), authorizedTables, effectiveAliasToTable, effectiveTables,
                selectAliases, effectiveCteAliases, false);

        // 命名 WINDOW 子句（MySQL 8 / PostgreSQL 均支持）必须遍历 PARTITION BY / ORDER BY / 窗口帧边界表达式
        if (plainSelect.getWindowDefinitions() != null) {
            for (WindowDefinition wd : plainSelect.getWindowDefinitions()) {
                validateWindowDefinition(wd, authorizedTables, effectiveAliasToTable, effectiveTables,
                        selectAliases, effectiveCteAliases);
            }
        }

        GroupByElement groupBy = plainSelect.getGroupBy();
        if (groupBy != null) {
            if (groupBy.getGroupByExpressionList() != null) {
                for (Expression expr : groupBy.getGroupByExpressionList()) {
                    // MySQL 与 PostgreSQL 中 GROUP BY 优先解析物理列而非 SELECT 别名，严禁借 SELECT 别名放行受限表的物理列
                    validateExpression(expr, authorizedTables, effectiveAliasToTable, effectiveTables,
                            selectAliases, effectiveCteAliases, false);
                }
            }
            // PostgreSQL GROUP BY GROUPING SETS ((...)) 存储在独立字段 groupingSets 中，必须完整遍历防高危函数与跨租户子查询绕过
            if (groupBy.getGroupingSets() != null) {
                for (ExpressionList<Expression> groupingSet : groupBy.getGroupingSets()) {
                    if (groupingSet != null) {
                        for (Expression expr : groupingSet) {
                            validateExpression(expr, authorizedTables, effectiveAliasToTable, effectiveTables,
                                    selectAliases, effectiveCteAliases, false);
                        }
                    }
                }
            }
        }

        if (plainSelect.getOrderByElements() != null) {
            for (OrderByElement orderBy : plainSelect.getOrderByElements()) {
                validateOrderByExpression(orderBy.getExpression(), authorizedTables, effectiveAliasToTable,
                        effectiveTables, selectAliases, effectiveCteAliases);
            }
        }

        validatePaginationClauses(plainSelect, authorizedTables, effectiveAliasToTable, effectiveTables,
                selectAliases, effectiveCteAliases);
    }

    private void validateFromItemJoins(FromItem fromItem,
                                       Map<String, TablePolicyRule> authorizedTables,
                                       Map<String, String> effectiveAliasToTable,
                                       Set<String> effectiveTables,
                                       Set<String> selectAliases,
                                       Set<String> effectiveCteAliases) {
        if (fromItem instanceof ParenthesedFromItem parenthesed) {
            validateFromItemJoins(parenthesed.getFromItem(), authorizedTables, effectiveAliasToTable,
                    effectiveTables, selectAliases, effectiveCteAliases);
            if (parenthesed.getJoins() != null) {
                validateJoinList(parenthesed.getJoins(), authorizedTables, effectiveAliasToTable,
                        effectiveTables, selectAliases, effectiveCteAliases);
            }
        }
    }

    private void validateJoinList(List<Join> joins,
                                  Map<String, TablePolicyRule> authorizedTables,
                                  Map<String, String> effectiveAliasToTable,
                                  Set<String> effectiveTables,
                                  Set<String> selectAliases,
                                  Set<String> effectiveCteAliases) {
        for (Join join : joins) {
            if (join.isNatural()) {
                throw unsafe("禁止在 ChatBI 中使用 NATURAL JOIN（会隐式关联未白名单授权列），请改用显式 ON 条件");
            }
            validateFromItemJoins(join.getRightItem(), authorizedTables, effectiveAliasToTable,
                    effectiveTables, selectAliases, effectiveCteAliases);
            Collection<Expression> onExprs = join.getOnExpressions();
            if (onExprs != null) {
                for (Expression onExpr : onExprs) {
                    validateExpression(onExpr, authorizedTables, effectiveAliasToTable, effectiveTables,
                            selectAliases, effectiveCteAliases, false);
                }
            }
            if (join.getUsingColumns() != null) {
                for (Column usingCol : join.getUsingColumns()) {
                    validateUsingColumn(usingCol, authorizedTables, effectiveTables);
                }
            }
        }
    }

    /**
     * SQL {@code USING (col)} 子句在语法上禁止带表限定符，因此单独对当前 JOIN 涉及的全部物理表校验敏感黑名单与列白名单。
     */
    private void validateUsingColumn(Column usingCol,
                                     Map<String, TablePolicyRule> authorizedTables,
                                     Set<String> effectiveTables) {
        String colName = normalizeIdentifier(usingCol.getUnquotedColumnName());
        if (colName.isEmpty()) {
            return;
        }
        if (GLOBAL_SENSITIVE_COLUMNS.contains(colName)) {
            throw unsafe("禁止在 JOIN USING 中引用敏感加密字段: " + colName);
        }
        for (String table : effectiveTables) {
            TablePolicyRule rule = authorizedTables.get(table);
            if (rule == null) {
                continue;
            }
            if (rule.deniedColumns().contains(colName)) {
                throw unsafe("字段位于数据源敏感禁止清单中: " + table + "." + colName);
            }
            if (!rule.wildcardAllowed() && !rule.allowedColumns().contains(colName)) {
                throw unsafe("字段未在数据源白名单允许列中: " + table + "." + colName);
            }
        }
    }

    private void validateOrderByExpression(Expression expr,
                                           Map<String, TablePolicyRule> authorizedTables,
                                           Map<String, String> effectiveAliasToTable,
                                           Set<String> effectiveTables,
                                           Set<String> selectAliases,
                                           Set<String> effectiveCteAliases) {
        if (expr == null) {
            return;
        }
        // SQL 标准中仅顶层裸列 `ORDER BY alias` 解析为 SELECT 别名；复合表达式如 `ORDER BY CONCAT(email, '')` 解析为物理列
        if (expr instanceof Column col && col.getTable() == null) {
            validateColumnReference(col, authorizedTables, effectiveAliasToTable,
                    effectiveTables, selectAliases, effectiveCteAliases, true);
            return;
        }
        validateExpression(expr, authorizedTables, effectiveAliasToTable, effectiveTables,
                selectAliases, effectiveCteAliases, false);
    }

    private void validateWindowDefinition(WindowDefinition wd,
                                          Map<String, TablePolicyRule> authorizedTables,
                                          Map<String, String> effectiveAliasToTable,
                                          Set<String> effectiveTables,
                                          Set<String> selectAliases,
                                          Set<String> effectiveCteAliases) {
        if (wd == null) {
            return;
        }
        ExpressionList<?> partitionExprs = wd.getPartitionExpressionList();
        if (partitionExprs != null) {
            for (Expression expr : partitionExprs) {
                validateExpression(expr, authorizedTables, effectiveAliasToTable, effectiveTables,
                        selectAliases, effectiveCteAliases, false);
            }
        }
        if (wd.getOrderByElements() != null) {
            for (OrderByElement orderBy : wd.getOrderByElements()) {
                validateExpression(orderBy.getExpression(), authorizedTables, effectiveAliasToTable, effectiveTables,
                        selectAliases, effectiveCteAliases, false);
            }
        }
        validateWindowElement(wd.getWindowElement(), authorizedTables, effectiveAliasToTable,
                effectiveTables, selectAliases, effectiveCteAliases);
    }

    private void validateWindowElement(WindowElement element,
                                       Map<String, TablePolicyRule> authorizedTables,
                                       Map<String, String> effectiveAliasToTable,
                                       Set<String> effectiveTables,
                                       Set<String> selectAliases,
                                       Set<String> effectiveCteAliases) {
        if (element == null) {
            return;
        }
        WindowOffset offset = element.getOffset();
        if (offset != null && offset.getExpression() != null) {
            validateExpression(offset.getExpression(), authorizedTables, effectiveAliasToTable, effectiveTables,
                    selectAliases, effectiveCteAliases, false);
        }
        WindowRange range = element.getRange();
        if (range != null) {
            if (range.getStart() != null && range.getStart().getExpression() != null) {
                validateExpression(range.getStart().getExpression(), authorizedTables, effectiveAliasToTable,
                        effectiveTables, selectAliases, effectiveCteAliases, false);
            }
            if (range.getEnd() != null && range.getEnd().getExpression() != null) {
                validateExpression(range.getEnd().getExpression(), authorizedTables, effectiveAliasToTable,
                        effectiveTables, selectAliases, effectiveCteAliases, false);
            }
        }
    }

    private void validatePaginationClauses(Select select,
                                           Map<String, TablePolicyRule> authorizedTables,
                                           Map<String, String> effectiveAliasToTable,
                                           Set<String> effectiveTables,
                                           Set<String> selectAliases,
                                           Set<String> effectiveCteAliases) {
        Offset offset = select.getOffset();
        if (offset != null && offset.getOffset() != null) {
            validateExpression(offset.getOffset(), authorizedTables, effectiveAliasToTable, effectiveTables,
                    selectAliases, effectiveCteAliases, false);
        }
        Limit limit = select.getLimit();
        if (limit != null) {
            if (limit.getRowCount() != null) {
                validateExpression(limit.getRowCount(), authorizedTables, effectiveAliasToTable, effectiveTables,
                        selectAliases, effectiveCteAliases, false);
            }
            if (limit.getOffset() != null) {
                validateExpression(limit.getOffset(), authorizedTables, effectiveAliasToTable, effectiveTables,
                        selectAliases, effectiveCteAliases, false);
            }
        }
        Limit limitBy = select.getLimitBy();
        if (limitBy != null) {
            if (limitBy.getByExpressions() != null) {
                for (Expression expr : limitBy.getByExpressions()) {
                    validateExpression(expr, authorizedTables, effectiveAliasToTable, effectiveTables,
                            selectAliases, effectiveCteAliases, false);
                }
            }
            if (limitBy.getRowCount() != null) {
                validateExpression(limitBy.getRowCount(), authorizedTables, effectiveAliasToTable, effectiveTables,
                        selectAliases, effectiveCteAliases, false);
            }
            if (limitBy.getOffset() != null) {
                validateExpression(limitBy.getOffset(), authorizedTables, effectiveAliasToTable, effectiveTables,
                        selectAliases, effectiveCteAliases, false);
            }
        }
        Fetch fetch = select.getFetch();
        if (fetch != null) {
            List<String> fetchParams = fetch.getFetchParameters();
            if (fetchParams != null) {
                for (String param : fetchParams) {
                    if (param != null) {
                        String upper = param.toUpperCase(Locale.ROOT);
                        if (upper.contains("TIES") || upper.contains("PERCENT")) {
                            throw unsafe("禁止在 ChatBI 分页中使用 WITH TIES 或 PERCENT 子句，请使用 LIMIT 或 FETCH FIRST N ROWS ONLY");
                        }
                    }
                }
            }
            String fetchParam = fetch.getFetchParam();
            if (fetchParam != null) {
                String upper = fetchParam.toUpperCase(Locale.ROOT);
                if (upper.contains("TIES") || upper.contains("PERCENT")) {
                    throw unsafe("禁止在 ChatBI 分页中使用 WITH TIES 或 PERCENT 子句，请使用 LIMIT 或 FETCH FIRST N ROWS ONLY");
                }
            }
            if (fetch.getExpression() != null) {
                validateExpression(fetch.getExpression(), authorizedTables, effectiveAliasToTable, effectiveTables,
                        selectAliases, effectiveCteAliases, false);
            }
        }
    }

    private void collectFromItemTables(FromItem fromItem,
                                       Map<String, String> aliasToTable,
                                       Set<String> localPhysicalTables,
                                       Map<String, TablePolicyRule> authorizedTables,
                                       Set<String> allReferencedTables,
                                       Set<String> cteAliases,
                                       Set<String> derivedAliases,
                                       Map<String, String> outerAliasToTable) {
        if (fromItem == null) {
            return;
        }
        if (fromItem instanceof Table table) {
            if (table.getPivot() != null || table.getUnPivot() != null || table.getSampleClause() != null) {
                throw unsafe("禁止在只读问数中使用 PIVOT / UNPIVOT / TABLESAMPLE 子句");
            }
            String normalizedTable = normalizeTableName(table.getFullyQualifiedName());
            if (derivedAliases.contains(normalizedTable)) {
                throw unsafe("禁止派生表别名与物理表名重名: " + normalizedTable);
            }
            if (!cteAliases.contains(normalizedTable)) {
                // 纵深防御（Fail-Closed）：独立于 TablesNamesFinder 遍历完整性，在 AST FROM/JOIN 节点强制复核表白名单
                if (normalizedTable.isEmpty() || !authorizedTables.containsKey(normalizedTable)) {
                    throw unsafe("数据表未在当前角色 ChatBI 白名单授权范围内: " + table.getFullyQualifiedName());
                }
                localPhysicalTables.add(normalizedTable);
                aliasToTable.put(normalizedTable, normalizedTable);
                Alias alias = table.getAlias();
                if (alias != null && alias.getName() != null && !alias.getName().isBlank()) {
                    String normalizedAlias = normalizeIdentifier(alias.getName());
                    // 禁止物理表别名与 CTE/派生表重名，防止别名遮蔽绕过列级白名单与敏感列黑名单
                    if (cteAliases.contains(normalizedAlias) || derivedAliases.contains(normalizedAlias)) {
                        throw unsafe("禁止物理表别名与 CTE 或派生表名称重名: " + normalizedAlias);
                    }
                    aliasToTable.put(normalizedAlias, normalizedTable);
                }
            } else {
                // 合法 CTE 别名（如 `FROM user_stats u` 或递归自连接 `JOIN dept_tree dt`）须注册为派生别名，
                // 同时严禁与物理表名、已有物理表别名或其他 CTE 重名
                Alias alias = table.getAlias();
                if (alias != null && alias.getName() != null && !alias.getName().isBlank()) {
                    String derivedAlias = normalizeIdentifier(alias.getName());
                    if (authorizedTables.containsKey(derivedAlias)
                            || aliasToTable.containsKey(derivedAlias)
                            || (cteAliases.contains(derivedAlias) && !derivedAlias.equals(normalizedTable))) {
                        throw unsafe("禁止 CTE 别名与物理表名、物理表别名或其他 CTE 重名: " + derivedAlias);
                    }
                    derivedAliases.add(derivedAlias);
                }
            }
            return;
        }
        if (fromItem instanceof ParenthesedSelect subSelect) {
            validateSelectNode(subSelect, authorizedTables, allReferencedTables,
                    new LinkedHashSet<>(cteAliases), outerAliasToTable);
            Alias alias = subSelect.getAlias();
            if (alias != null && alias.getName() != null && !alias.getName().isBlank()) {
                String derivedAlias = normalizeIdentifier(alias.getName());
                if (authorizedTables.containsKey(derivedAlias)
                        || aliasToTable.containsKey(derivedAlias)
                        || cteAliases.contains(derivedAlias)) {
                    throw unsafe("禁止派生表别名与物理表名、物理表别名或 CTE 重名: " + derivedAlias);
                }
                derivedAliases.add(derivedAlias);
            }
            return;
        }
        if (fromItem instanceof ParenthesedFromItem wrapped) {
            if (wrapped.getPivot() != null || wrapped.getUnPivot() != null || wrapped.getSampleClause() != null) {
                throw unsafe("禁止在只读问数中使用 PIVOT / UNPIVOT / TABLESAMPLE 子句");
            }
            collectFromItemTables(wrapped.getFromItem(), aliasToTable, localPhysicalTables,
                    authorizedTables, allReferencedTables, cteAliases, derivedAliases, outerAliasToTable);
            if (wrapped.getJoins() != null) {
                for (Join join : wrapped.getJoins()) {
                    collectFromItemTables(join.getRightItem(), aliasToTable, localPhysicalTables,
                            authorizedTables, allReferencedTables, cteAliases, derivedAliases, outerAliasToTable);
                }
            }
            return;
        }
        // Fail-Closed：单租户或无租户模式下同样拒绝 TableFunction 等未知 FROM 节点（如 pg_read_file）
        throw unsafe("不支持的 FROM 数据源节点类型: " + fromItem.getClass().getSimpleName());
    }

    private void validateWildcardExpansion(Table qualifierTable,
                                           Map<String, String> aliasToTable,
                                           Set<String> effectiveTables,
                                           Map<String, TablePolicyRule> authorizedTables,
                                           Set<String> cteAliases) {
        if (qualifierTable != null) {
            String qualifier = normalizeTableName(qualifierTable.getFullyQualifiedName());
            // 优先匹配真实物理表别名；仅当非物理表别名且属于 CTE/派生表时才放行
            if (!aliasToTable.containsKey(qualifier) && cteAliases.contains(qualifier)) {
                return;
            }
            String resolvedTable = aliasToTable.getOrDefault(qualifier, qualifier);
            TablePolicyRule rule = authorizedTables.get(resolvedTable);
            if (rule == null) {
                throw unsafe("无法解析通配符所属表别名或目标表未授权: " + qualifier);
            }
            // 安全铁律：所有物理表一律禁止 SELECT *（防止绕过 GLOBAL_SENSITIVE_COLUMNS 敏感字段黑名单）
            throw unsafe("ChatBI 禁止对物理表使用 SELECT *，请显式指定允许查询字段: " + resolvedTable);
        }
        if (!effectiveTables.isEmpty()) {
            throw unsafe("ChatBI 禁止对物理表使用 SELECT *，请显式指定允许查询字段: " + effectiveTables.iterator().next());
        }
    }

    private void validateExpression(Expression expression,
                                    Map<String, TablePolicyRule> authorizedTables,
                                    Map<String, String> effectiveAliasToTable,
                                    Set<String> effectiveTables,
                                    Set<String> selectAliases,
                                    Set<String> cteAliases,
                                    boolean allowSelectAlias) {
        if (expression == null) {
            return;
        }
        SelectVisitorAdapter<Void> nestedSelectVisitor = new SelectVisitorAdapter<>() {
            @Override
            public <S> Void visit(PlainSelect plainSelect, S context) {
                validateSelectNode(plainSelect, authorizedTables, effectiveTables, cteAliases, effectiveAliasToTable);
                return null;
            }

            @Override
            public <S> Void visit(SetOperationList setOpList, S context) {
                validateSelectNode(setOpList, authorizedTables, effectiveTables, cteAliases, effectiveAliasToTable);
                return null;
            }

            @Override
            public <S> Void visit(ParenthesedSelect parenthesedSelect, S context) {
                validateSelectNode(parenthesedSelect, authorizedTables, effectiveTables,
                        cteAliases, effectiveAliasToTable);
                return null;
            }
        };

        ExpressionVisitorAdapter<Void> exprVisitor = new ExpressionVisitorAdapter<>(nestedSelectVisitor) {
            @Override
            public <S> Void visit(Column column, S context) {
                validateColumnReference(column, authorizedTables, effectiveAliasToTable,
                        effectiveTables, selectAliases, cteAliases, allowSelectAlias);
                return null;
            }

            @Override
            public <S> Void visit(AllTableColumns allTableColumns, S context) {
                validateWildcardExpansion(allTableColumns.getTable(), effectiveAliasToTable, effectiveTables,
                        authorizedTables, cteAliases);
                return null;
            }

            @Override
            public <S> Void visit(FunctionAllColumns functionAllColumns, S context) {
                throw unsafe("ChatBI 禁止在函数或表达式中使用表通配符 *，请显式指定允许查询字段");
            }

            @Override
            public <S> Void visit(AllColumns allColumns, S context) {
                throw unsafe("ChatBI 禁止在表达式中使用通配符 *，请显式指定允许查询字段");
            }

            @Override
            public <S> Void visit(AnyComparisonExpression anyComparisonExpression, S context) {
                if (anyComparisonExpression.getSelect() == null) {
                    throw unsafe("禁止使用缺少合法子查询的 ANY/SOME/ALL 比较表达式");
                }
                validateSelectNode(anyComparisonExpression.getSelect(), authorizedTables, effectiveTables,
                        cteAliases, effectiveAliasToTable);
                return null;
            }

            @Override
            public <S> Void visit(AnalyticExpression analytic, S context) {
                String fnName = assertSafeFunctionName(analytic.getName(), null);
                Expression mainExpr = analytic.getExpression();
                if (mainExpr != null
                        && !("count".equals(fnName)
                                && mainExpr instanceof AllColumns
                                && !(mainExpr instanceof AllTableColumns))) {
                    validateExpression(mainExpr, authorizedTables, effectiveAliasToTable, effectiveTables,
                            selectAliases, cteAliases, false);
                }
                if (analytic.getDefaultValue() != null) {
                    validateExpression(analytic.getDefaultValue(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (analytic.getOffset() != null) {
                    validateExpression(analytic.getOffset(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (analytic.getFilterExpression() != null) {
                    validateExpression(analytic.getFilterExpression(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (analytic.getHavingClause() != null && analytic.getHavingClause().getExpression() != null) {
                    validateExpression(analytic.getHavingClause().getExpression(), authorizedTables,
                            effectiveAliasToTable, effectiveTables, selectAliases, cteAliases, false);
                }
                if (analytic.getPartitionExpressionList() != null) {
                    for (Expression partExpr : analytic.getPartitionExpressionList()) {
                        validateExpression(partExpr, authorizedTables, effectiveAliasToTable, effectiveTables,
                                selectAliases, cteAliases, false);
                    }
                }
                if (analytic.getOrderByElements() != null) {
                    for (OrderByElement orderBy : analytic.getOrderByElements()) {
                        validateExpression(orderBy.getExpression(), authorizedTables, effectiveAliasToTable,
                                effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                if (analytic.getFuncOrderBy() != null) {
                    for (OrderByElement orderBy : analytic.getFuncOrderBy()) {
                        validateExpression(orderBy.getExpression(), authorizedTables, effectiveAliasToTable,
                                effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                if (analytic.getKeywordArguments() != null) {
                    for (Function.KeywordArgument arg : analytic.getKeywordArguments()) {
                        if (arg != null && arg.getExpression() != null) {
                            validateExpression(arg.getExpression(), authorizedTables, effectiveAliasToTable,
                                    effectiveTables, selectAliases, cteAliases, false);
                        }
                    }
                }
                if (analytic.getKeep() != null && analytic.getKeep().getOrderByElements() != null) {
                    for (OrderByElement orderBy : analytic.getKeep().getOrderByElements()) {
                        validateExpression(orderBy.getExpression(), authorizedTables, effectiveAliasToTable,
                                effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                if (analytic.getLimit() != null) {
                    if (analytic.getLimit().getRowCount() != null) {
                        validateExpression(analytic.getLimit().getRowCount(), authorizedTables,
                                effectiveAliasToTable, effectiveTables, selectAliases, cteAliases, false);
                    }
                    if (analytic.getLimit().getOffset() != null) {
                        validateExpression(analytic.getLimit().getOffset(), authorizedTables,
                                effectiveAliasToTable, effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                validateWindowElement(analytic.getWindowElement(), authorizedTables,
                        effectiveAliasToTable, effectiveTables, selectAliases, cteAliases);
                return null;
            }

            @Override
            public <S> Void visit(UserVariable userVariable, S context) {
                throw unsafe("禁止在 ChatBI 只读问数中使用数据库会话或用户变量");
            }

            @Override
            public <S> Void visit(VariableAssignment variableAssignment, S context) {
                throw unsafe("禁止在 ChatBI 只读问数中使用数据库变量赋值表达式");
            }

            @Override
            public <S> Void visit(Function function, S context) {
                String fnName = assertSafeFunctionName(function.getName(), function.getMultipartName());
                // JSqlParser ExpressionVisitorAdapter 默认不遍历 namedParameters（如 SUBSTRING(col FROM 1 FOR 10)），
                // 且函数参数内部始终解析为物理列而非 SELECT 别名，故统一显式递归所有子表达式。
                if (function.getParameters() != null) {
                    boolean allowCountStar = "count".equals(fnName) && function.getParameters().size() == 1;
                    for (Expression param : function.getParameters()) {
                        if (allowCountStar && param instanceof AllColumns && !(param instanceof AllTableColumns)) {
                            continue;
                        }
                        validateExpression(param, authorizedTables, effectiveAliasToTable, effectiveTables,
                                selectAliases, cteAliases, false);
                    }
                }
                if (function.getNamedParameters() != null) {
                    for (Expression param : function.getNamedParameters()) {
                        validateExpression(param, authorizedTables, effectiveAliasToTable, effectiveTables,
                                selectAliases, cteAliases, false);
                    }
                }
                if (function.getChainedParameters() != null) {
                    for (Expression param : function.getChainedParameters()) {
                        validateExpression(param, authorizedTables, effectiveAliasToTable, effectiveTables,
                                selectAliases, cteAliases, false);
                    }
                }
                if (function.getKeywordArguments() != null) {
                    for (Function.KeywordArgument arg : function.getKeywordArguments()) {
                        if (arg != null && arg.getExpression() != null) {
                            validateExpression(arg.getExpression(), authorizedTables, effectiveAliasToTable,
                                    effectiveTables, selectAliases, cteAliases, false);
                        }
                    }
                }
                if (function.getOrderByElements() != null) {
                    for (OrderByElement orderBy : function.getOrderByElements()) {
                        validateExpression(orderBy.getExpression(), authorizedTables, effectiveAliasToTable,
                                effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                if (function.getKeep() != null && function.getKeep().getOrderByElements() != null) {
                    for (OrderByElement orderBy : function.getKeep().getOrderByElements()) {
                        validateExpression(orderBy.getExpression(), authorizedTables, effectiveAliasToTable,
                                effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                if (function.getHavingClause() != null && function.getHavingClause().getExpression() != null) {
                    validateExpression(function.getHavingClause().getExpression(), authorizedTables,
                            effectiveAliasToTable, effectiveTables, selectAliases, cteAliases, false);
                }
                if (function.getLimit() != null) {
                    if (function.getLimit().getRowCount() != null) {
                        validateExpression(function.getLimit().getRowCount(), authorizedTables,
                                effectiveAliasToTable, effectiveTables, selectAliases, cteAliases, false);
                    }
                    if (function.getLimit().getOffset() != null) {
                        validateExpression(function.getLimit().getOffset(), authorizedTables,
                                effectiveAliasToTable, effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                if (function.getAttribute() instanceof Expression attrExpr) {
                    validateExpression(attrExpr, authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                return null;
            }

            @Override
            public <S> Void visit(TimezoneExpression timezoneExpression, S context) {
                if (timezoneExpression.getLeftExpression() != null) {
                    validateExpression(timezoneExpression.getLeftExpression(), authorizedTables,
                            effectiveAliasToTable, effectiveTables, selectAliases, cteAliases, false);
                }
                if (timezoneExpression.getTimezoneExpressions() != null) {
                    for (Expression tzExpr : timezoneExpression.getTimezoneExpressions()) {
                        validateExpression(tzExpr, authorizedTables, effectiveAliasToTable,
                                effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                return null;
            }

            @Override
            public <S> Void visit(JsonAggregateFunction jsonAgg, S context) {
                if (jsonAgg.getExpression() != null) {
                    validateExpression(jsonAgg.getExpression(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (jsonAgg.getKey() instanceof Expression keyExpr) {
                    validateExpression(keyExpr, authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (jsonAgg.getValue() instanceof Expression valExpr) {
                    validateExpression(valExpr, authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (jsonAgg.getExpressionOrderByElements() != null) {
                    for (OrderByElement orderBy : jsonAgg.getExpressionOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            validateExpression(orderBy.getExpression(), authorizedTables, effectiveAliasToTable,
                                    effectiveTables, selectAliases, cteAliases, false);
                        }
                    }
                }
                if (jsonAgg.getFilterExpression() != null) {
                    validateExpression(jsonAgg.getFilterExpression(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (jsonAgg.getPartitionExpressionList() != null) {
                    for (Expression partExpr : jsonAgg.getPartitionExpressionList()) {
                        validateExpression(partExpr, authorizedTables, effectiveAliasToTable,
                                effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                if (jsonAgg.getOrderByElements() != null) {
                    for (OrderByElement orderBy : jsonAgg.getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            validateExpression(orderBy.getExpression(), authorizedTables, effectiveAliasToTable,
                                    effectiveTables, selectAliases, cteAliases, false);
                        }
                    }
                }
                validateWindowElement(jsonAgg.getWindowElement(), authorizedTables, effectiveAliasToTable,
                        effectiveTables, selectAliases, cteAliases);
                return null;
            }

            @Override
            public <S> Void visit(LikeExpression likeExpression, S context) {
                // JSqlParser ExpressionVisitorAdapter.visit(LikeExpression) 默认不遍历 ESCAPE 子表达式
                if (likeExpression.getLeftExpression() != null) {
                    validateExpression(likeExpression.getLeftExpression(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (likeExpression.getRightExpression() != null) {
                    validateExpression(likeExpression.getRightExpression(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (likeExpression.getEscape() != null) {
                    validateExpression(likeExpression.getEscape(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                return null;
            }

            @Override
            public <S> Void visit(JsonExpression jsonExpr, S context) {
                if (jsonExpr.getExpression() != null) {
                    validateExpression(jsonExpr.getExpression(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (jsonExpr.getIdents() != null) {
                    for (Expression ident : jsonExpr.getIdents()) {
                        validateExpression(ident, authorizedTables, effectiveAliasToTable,
                                effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                return null;
            }

            @Override
            public <S> Void visit(TrimFunction trimFunction, S context) {
                if (trimFunction.getExpression() != null) {
                    validateExpression(trimFunction.getExpression(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (trimFunction.getFromExpression() != null) {
                    validateExpression(trimFunction.getFromExpression(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                return null;
            }

            @Override
            public <S> Void visit(MemberOfExpression memberOf, S context) {
                if (memberOf.getLeftExpression() != null) {
                    validateExpression(memberOf.getLeftExpression(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                if (memberOf.getRightExpression() != null) {
                    validateExpression(memberOf.getRightExpression(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                return null;
            }

            @Override
            public <S> Void visit(IsUnknownExpression isUnknown, S context) {
                if (isUnknown.getLeftExpression() != null) {
                    validateExpression(isUnknown.getLeftExpression(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                return null;
            }

            @Override
            public <S> Void visit(FullTextSearch fullTextSearch, S context) {
                if (fullTextSearch.getMatchColumns() != null) {
                    for (Column col : fullTextSearch.getMatchColumns()) {
                        validateExpression(col, authorizedTables, effectiveAliasToTable,
                                effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                if (fullTextSearch.getAgainstValue() != null) {
                    validateExpression(fullTextSearch.getAgainstValue(), authorizedTables, effectiveAliasToTable,
                            effectiveTables, selectAliases, cteAliases, false);
                }
                return null;
            }

            @Override
            public <S> Void visit(MySQLGroupConcat groupConcat, S context) {
                if (groupConcat.getExpressionList() != null) {
                    for (Expression expr : groupConcat.getExpressionList()) {
                        validateExpression(expr, authorizedTables, effectiveAliasToTable,
                                effectiveTables, selectAliases, cteAliases, false);
                    }
                }
                if (groupConcat.getOrderByElements() != null) {
                    for (OrderByElement orderBy : groupConcat.getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            validateExpression(orderBy.getExpression(), authorizedTables, effectiveAliasToTable,
                                    effectiveTables, selectAliases, cteAliases, false);
                        }
                    }
                }
                return null;
            }

            @Override
            public <S> Void visit(KeepExpression keepExpression, S context) {
                if (keepExpression.getOrderByElements() != null) {
                    for (OrderByElement orderBy : keepExpression.getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            validateExpression(orderBy.getExpression(), authorizedTables, effectiveAliasToTable,
                                    effectiveTables, selectAliases, cteAliases, false);
                        }
                    }
                }
                return null;
            }
        };
        expression.accept(exprVisitor, null);
    }

    private String assertSafeFunctionName(String rawFunctionName, List<String> multipartName) {
        String rawName = rawFunctionName == null ? "" : rawFunctionName.trim();
        // 严禁带 Schema 前缀函数调用（如 pg_catalog.query_to_xml / pg_catalog.pg_sleep）
        if ((multipartName != null && multipartName.size() > 1) || rawName.contains(".")) {
            throw unsafe("禁止调用带 Schema 限定前缀的数据库函数: " + rawName);
        }
        String fnName = normalizeIdentifier(rawName);
        if (FORBIDDEN_FUNCTIONS.contains(fnName)
                || fnName.startsWith("pg_")
                || fnName.startsWith("lo_")
                || fnName.startsWith("dblink")
                || fnName.contains("_to_xml")
                || fnName.contains("xmlschema")) {
            throw unsafe("禁止调用高危数据库系统函数: " + rawFunctionName);
        }
        return fnName;
    }

    private void validateColumnReference(Column column,
                                         Map<String, TablePolicyRule> authorizedTables,
                                         Map<String, String> effectiveAliasToTable,
                                         Set<String> effectiveTables,
                                         Set<String> selectAliases,
                                         Set<String> cteAliases,
                                         boolean allowSelectAlias) {
        String colName = normalizeIdentifier(column.getUnquotedColumnName());
        if (colName.isEmpty()) {
            return;
        }
        if (GLOBAL_SENSITIVE_COLUMNS.contains(colName)) {
            throw unsafe("禁止查询敏感加密字段: " + colName);
        }

        String rawQualifier = column.getTableName() == null ? "" : normalizeIdentifier(column.getTableName());
        if (!rawQualifier.isEmpty()) {
            // 优先匹配物理表别名，杜绝 CTE 遮蔽物理表别名导致列策略被跳过
            if (!effectiveAliasToTable.containsKey(rawQualifier) && cteAliases.contains(rawQualifier)) {
                return;
            }
            String physicalTable = effectiveAliasToTable.getOrDefault(rawQualifier, rawQualifier);
            TablePolicyRule rule = authorizedTables.get(physicalTable);
            // Fail-Closed：无法解析的表别名绝不允许静默放行，彻底杜绝相关子查询绕过列级白名单
            if (rule == null) {
                throw unsafe("无法解析字段所属表别名或目标表未授权，已默认拒绝: " + rawQualifier + "." + colName);
            }
            if (rule.deniedColumns().contains(colName)) {
                throw unsafe("字段位于数据源敏感禁止清单中: " + physicalTable + "." + colName);
            }
            if (!rule.wildcardAllowed() && !rule.allowedColumns().contains(colName)) {
                throw unsafe("字段未在数据源白名单允许列中: " + physicalTable + "." + colName);
            }
            return;
        }

        // 拦截 PostgreSQL 整行复合记录引用（例如 `SELECT u FROM bf_iam_user u` 或 `to_jsonb(bf_iam_user)`），
        // 防止在 allowed_columns='*' 策略下通过裸表名/表别名绕过敏感黑名单与 denied_columns。
        if (!allowSelectAlias
                && (effectiveAliasToTable.containsKey(colName) || effectiveTables.contains(colName))) {
            throw unsafe("禁止直接引用整表或表别名作为标量列（防整行敏感字段泄露）: " + colName);
        }

        // 合并当前层物理表与外层相关作用域可见物理表，防止相关子查询内通过未限定裸列名引用外层受限表隐藏列
        Set<String> outerTables = new LinkedHashSet<>();
        if (effectiveAliasToTable != null) {
            outerTables.addAll(effectiveAliasToTable.values());
            outerTables.removeAll(effectiveTables);
        }
        Set<String> visibleTables = new LinkedHashSet<>(effectiveTables);
        visibleTables.addAll(outerTables);

        // 未限定表前缀时，先检查所有作用域可见物理表的黑名单
        for (String table : visibleTables) {
            TablePolicyRule rule = authorizedTables.get(table);
            if (rule != null && rule.deniedColumns().contains(colName)) {
                throw unsafe("字段位于数据源敏感禁止清单中: " + colName);
            }
        }

        if (allowSelectAlias && selectAliases.contains(colName)) {
            return;
        }

        // 安全加固 1：当前层多表 JOIN 场景下，只要任一张当前层物理表配置了显式列白名单（非 *），
        // 严禁引用未限定表前缀的裸列名，防止借助另一张通配符表（allowedColumns='*'）绕过受限表的列白名单
        if (effectiveTables.size() > 1) {
            for (String table : effectiveTables) {
                TablePolicyRule rule = authorizedTables.get(table);
                if (rule != null && !rule.wildcardAllowed()) {
                    throw unsafe("多表关联包含受列级白名单约束的表，必须显式指定表名或别名限定列: " + colName);
                }
            }
        }

        // 安全加固 2：若当前子查询表为通配符表（*）或纯派生/CTE 源而外层存在受列白名单约束的物理表，
        // 严禁使用未限定裸列名（静态分析无法排除 SQL 回退解析到外层受限表隐藏列，如 email）
        boolean localAnyWildcard = false;
        boolean localMatchedAllowed = false;
        boolean localHasPolicy = false;
        for (String table : effectiveTables) {
            TablePolicyRule rule = authorizedTables.get(table);
            if (rule == null) {
                throw unsafe("数据表未在当前角色 ChatBI 白名单授权范围内: " + table);
            }
            localHasPolicy = true;
            if (rule.wildcardAllowed()) {
                localAnyWildcard = true;
            } else if (rule.allowedColumns().contains(colName)) {
                localMatchedAllowed = true;
            }
        }
        if ((localAnyWildcard || !localHasPolicy) && !outerTables.isEmpty()) {
            for (String outerTable : outerTables) {
                TablePolicyRule outerRule = authorizedTables.get(outerTable);
                if (outerRule != null && !outerRule.wildcardAllowed()
                        && !outerRule.allowedColumns().contains(colName)) {
                    throw unsafe("相关子查询外层包含受列级白名单约束的表，禁止使用未限定裸列名: " + colName);
                }
            }
        }
        if (localHasPolicy && !localAnyWildcard && !localMatchedAllowed) {
            throw unsafe("字段未在数据源白名单允许列中: " + colName);
        }
    }

    private Set<String> collectSelectAliases(PlainSelect plainSelect) {
        Set<String> aliases = new LinkedHashSet<>();
        if (plainSelect.getSelectItems() != null) {
            for (SelectItem<?> item : plainSelect.getSelectItems()) {
                String alias = item.getUnquotedAliasName();
                if (alias != null && !alias.isBlank()) {
                    aliases.add(normalizeIdentifier(alias));
                }
            }
        }
        return aliases;
    }

    /**
     * 收集 {@code ParenthesedSelect} 或 {@code UNION} 首分支对外暴露的合法输出列别名（已通过内层列策略校验），
     * 仅用于外层顶层裸列 {@code ORDER BY <alias>} 排序放行（敏感黑名单与禁止列仍优先拦截）。
     */
    private Set<String> collectSelectOutputAliases(Select select) {
        if (select instanceof PlainSelect plainSelect) {
            Set<String> aliases = collectSelectAliases(plainSelect);
            if (plainSelect.getSelectItems() != null) {
                for (SelectItem<?> item : plainSelect.getSelectItems()) {
                    if (item.getExpression() instanceof Column col) {
                        String colName = normalizeIdentifier(col.getUnquotedColumnName());
                        if (!colName.isEmpty()) {
                            aliases.add(colName);
                        }
                    }
                }
            }
            return aliases;
        }
        if (select instanceof ParenthesedSelect parenthesedSelect) {
            return collectSelectOutputAliases(parenthesedSelect.getSelect());
        }
        if (select instanceof SetOperationList setOpList
                && setOpList.getSelects() != null && !setOpList.getSelects().isEmpty()) {
            return collectSelectOutputAliases(setOpList.getSelects().get(0));
        }
        return Set.of();
    }

    /**
     * 收集 {@link ParenthesedSelect} 或 {@link SetOperationList} 内直接引用的物理表名集合，
     * 避免外层纯 CTE 作用域下嵌套括号子查询丢失物理表列白名单上下文。
     */
    private Set<String> collectDirectPhysicalTables(Select select,
                                                    Set<String> cteAliases,
                                                    Set<String> fallbackTables) {
        Set<String> found = new LinkedHashSet<>();
        collectDirectPhysicalTablesRecursive(select, cteAliases, found);
        return found.isEmpty() ? fallbackTables : found;
    }

    private void collectDirectPhysicalTablesRecursive(Select select, Set<String> cteAliases, Set<String> target) {
        if (select instanceof PlainSelect ps) {
            collectFromItemPhysicalNames(ps.getFromItem(), cteAliases, target);
            if (ps.getJoins() != null) {
                for (Join j : ps.getJoins()) {
                    collectFromItemPhysicalNames(j.getRightItem(), cteAliases, target);
                }
            }
        } else if (select instanceof ParenthesedSelect ps) {
            collectDirectPhysicalTablesRecursive(ps.getSelect(), cteAliases, target);
        } else if (select instanceof SetOperationList sol && sol.getSelects() != null) {
            for (Select branch : sol.getSelects()) {
                collectDirectPhysicalTablesRecursive(branch, cteAliases, target);
            }
        }
    }

    private void collectFromItemPhysicalNames(FromItem fromItem, Set<String> cteAliases, Set<String> target) {
        if (fromItem instanceof Table t) {
            String name = normalizeTableName(t.getFullyQualifiedName());
            if (!name.isEmpty() && !cteAliases.contains(name)) {
                target.add(name);
            }
        } else if (fromItem instanceof ParenthesedFromItem wrapped) {
            collectFromItemPhysicalNames(wrapped.getFromItem(), cteAliases, target);
            if (wrapped.getJoins() != null) {
                for (Join j : wrapped.getJoins()) {
                    collectFromItemPhysicalNames(j.getRightItem(), cteAliases, target);
                }
            }
        }
    }

    private void rejectLockingClauses(Select select) {
        if (select.getForMode() != null
                || select.getForUpdate() != null
                || select.getForClause() != null
                || select.getForUpdateTable() != null
                || (select.getForUpdateTables() != null && !select.getForUpdateTables().isEmpty())
                || select.isSkipLocked()
                || select.isNoWait()) {
            throw unsafe("禁止在只读问数中使用 FOR UPDATE / FOR SHARE 等行锁子句");
        }
    }

    private void enforceTenantIsolation(Select rootSelect,
                                        AuthSubject subject,
                                        Map<String, TablePolicyRule> authorizedTables) {
        if (!tenantProperties.isEnabled() || TenantContext.isIgnored()) {
            return;
        }
        Long explicitTenant = TenantContext.getExplicitTenantId();
        Long activeTenantId = explicitTenant != null
                ? explicitTenant
                : (subject != null ? subject.tenantId() : null);
        if (activeTenantId == null) {
            throw tenantRewriteForbidden("多租户模式已开启但缺少有效租户上下文，拒绝执行未隔离的 ChatBI 查询");
        }
        rewriteSelectForTenant(rootSelect, activeTenantId, Set.of(), authorizedTables);
    }

    /**
     * 递归遍历 SELECT AST（含 CTE、UNION 全分支、JOIN 及所有子查询），对所有非豁免物理表强制注入
     * {@code <alias_or_table>.tenant_id = <activeTenantId>}；遇到无法安全重写的节点时 Fail-Closed 抛出 {@code AUTH_FORBIDDEN}。
     */
    private void rewriteSelectForTenant(Select select,
                                        long activeTenantId,
                                        Set<String> outerCteAliases,
                                        Map<String, TablePolicyRule> authorizedTables) {
        if (select == null) {
            throw tenantRewriteForbidden("空 SELECT AST 节点无法完成多租户重写");
        }
        Set<String> effectiveCteAliases = new LinkedHashSet<>(outerCteAliases);
        if (select.getWithItemsList() != null) {
            for (WithItem<?> withItem : select.getWithItemsList()) {
                if (withItem.getWithFunctionDeclaration() != null
                        || withItem.getSearchClause() != null
                        || withItem.getCycleClause() != null) {
                    throw tenantRewriteForbidden("CTE 包含扩展子句，拒绝多租户重写");
                }
                Object cteStatement = withItem.getStatement();
                if (!(cteStatement instanceof Select cteSelect)) {
                    throw tenantRewriteForbidden("CTE 节点非标准 SELECT 结构，拒绝多租户重写");
                }
                String aliasName = withItem.getAliasName() == null ? "" : normalizeIdentifier(withItem.getAliasName());
                if (!aliasName.isEmpty() && authorizedTables.containsKey(aliasName)) {
                    throw tenantRewriteForbidden("禁止 CTE 别名覆盖受保护物理表名以绕过多租户隔离: " + aliasName);
                }
                Set<String> bodyCteAliases = new LinkedHashSet<>(effectiveCteAliases);
                if (withItem.isRecursive() && !aliasName.isEmpty()) {
                    bodyCteAliases.add(aliasName);
                }
                rewriteSelectForTenant(cteSelect, activeTenantId, bodyCteAliases, authorizedTables);
                if (!aliasName.isEmpty()) {
                    effectiveCteAliases.add(aliasName);
                }
            }
        }

        if (select instanceof ParenthesedSelect parenthesedSelect) {
            rewriteSelectForTenant(parenthesedSelect.getSelect(), activeTenantId, effectiveCteAliases, authorizedTables);
            if (parenthesedSelect.getOrderByElements() != null) {
                for (OrderByElement orderBy : parenthesedSelect.getOrderByElements()) {
                    rewriteNestedSubqueries(orderBy.getExpression(), activeTenantId, effectiveCteAliases, authorizedTables);
                }
            }
            rewritePaginationSubqueries(select, activeTenantId, effectiveCteAliases, authorizedTables);
            return;
        }
        if (select instanceof SetOperationList setOperationList) {
            List<Select> branches = setOperationList.getSelects();
            if (branches == null || branches.isEmpty()) {
                throw tenantRewriteForbidden("UNION 复合查询缺少有效分支，无法安全注入租户隔离条件");
            }
            for (Select branch : branches) {
                rewriteSelectForTenant(branch, activeTenantId, effectiveCteAliases, authorizedTables);
            }
            if (setOperationList.getOrderByElements() != null) {
                for (OrderByElement orderBy : setOperationList.getOrderByElements()) {
                    rewriteNestedSubqueries(orderBy.getExpression(), activeTenantId, effectiveCteAliases, authorizedTables);
                }
            }
            rewritePaginationSubqueries(select, activeTenantId, effectiveCteAliases, authorizedTables);
            return;
        }
        if (!(select instanceof PlainSelect plainSelect)) {
            throw tenantRewriteForbidden("无法对非 PlainSelect 查询结构安全注入租户隔离条件: "
                    + select.getClass().getSimpleName());
        }
        if (plainSelect.getPreWhere() != null
                || plainSelect.getPreferringClause() != null
                || (plainSelect.getLateralViews() != null && !plainSelect.getLateralViews().isEmpty())
                || (plainSelect.getSettings() != null && !plainSelect.getSettings().isEmpty())) {
            throw tenantRewriteForbidden("多租户模式下禁止使用 PREWHERE / LATERAL VIEW / PREFERRING / SETTINGS 扩展子句");
        }

        List<Expression> whereTenantPredicates = new ArrayList<>();
        rewriteFromItemForTenant(plainSelect.getFromItem(), activeTenantId, effectiveCteAliases,
                authorizedTables, whereTenantPredicates);

        if (plainSelect.getJoins() != null) {
            for (Join join : plainSelect.getJoins()) {
                Collection<Expression> onExprs = join.getOnExpressions();
                if (onExprs != null) {
                    for (Expression onExpr : onExprs) {
                        rewriteNestedSubqueries(onExpr, activeTenantId, effectiveCteAliases, authorizedTables);
                    }
                }
                boolean hasUsing = join.getUsingColumns() != null && !join.getUsingColumns().isEmpty();
                if (join.isLeft()) {
                    if (join.isNatural() || hasUsing || join.isSimple() || join.isCross()) {
                        throw tenantRewriteForbidden("多租户模式下不支持 NATURAL/USING 形式的 LEFT JOIN，请改用显式 ON 条件");
                    }
                    List<Expression> joinOnPredicates = new ArrayList<>();
                    rewriteFromItemForTenant(join.getRightItem(), activeTenantId, effectiveCteAliases,
                            authorizedTables, joinOnPredicates);
                    if (!joinOnPredicates.isEmpty()) {
                        if (onExprs == null || onExprs.isEmpty()) {
                            throw tenantRewriteForbidden("LEFT JOIN 缺少 ON 子句，无法安全注入右表租户隔离条件");
                        }
                        Expression combinedOn = combinePredicatesWithExisting(mergeExpressionList(onExprs), joinOnPredicates);
                        join.setOnExpressions(List.of(combinedOn));
                    }
                } else {
                    // INNER / CROSS / RIGHT / FULL / 逗号连接统一将租户过滤下推至 WHERE，保证零跨租户行泄漏
                    rewriteFromItemForTenant(join.getRightItem(), activeTenantId, effectiveCteAliases,
                            authorizedTables, whereTenantPredicates);
                }
            }
        }

        Distinct distinct = plainSelect.getDistinct();
        if (distinct != null && distinct.getOnSelectItems() != null) {
            for (SelectItem<?> onItem : distinct.getOnSelectItems()) {
                rewriteNestedSubqueries(onItem.getExpression(), activeTenantId, effectiveCteAliases, authorizedTables);
            }
        }
        if (plainSelect.getSelectItems() != null) {
            for (SelectItem<?> item : plainSelect.getSelectItems()) {
                rewriteNestedSubqueries(item.getExpression(), activeTenantId, effectiveCteAliases, authorizedTables);
            }
        }
        rewriteNestedSubqueries(plainSelect.getWhere(), activeTenantId, effectiveCteAliases, authorizedTables);
        rewriteNestedSubqueries(plainSelect.getHaving(), activeTenantId, effectiveCteAliases, authorizedTables);
        rewriteNestedSubqueries(plainSelect.getQualify(), activeTenantId, effectiveCteAliases, authorizedTables);
        if (plainSelect.getWindowDefinitions() != null) {
            for (WindowDefinition wd : plainSelect.getWindowDefinitions()) {
                rewriteWindowSubqueries(wd, activeTenantId, effectiveCteAliases, authorizedTables);
            }
        }
        GroupByElement groupBy = plainSelect.getGroupBy();
        if (groupBy != null) {
            if (groupBy.getGroupByExpressionList() != null) {
                for (Expression expr : groupBy.getGroupByExpressionList()) {
                    rewriteNestedSubqueries(expr, activeTenantId, effectiveCteAliases, authorizedTables);
                }
            }
            if (groupBy.getGroupingSets() != null) {
                for (ExpressionList<Expression> groupingSet : groupBy.getGroupingSets()) {
                    if (groupingSet != null) {
                        for (Expression expr : groupingSet) {
                            rewriteNestedSubqueries(expr, activeTenantId, effectiveCteAliases, authorizedTables);
                        }
                    }
                }
            }
        }
        if (plainSelect.getOrderByElements() != null) {
            for (OrderByElement orderBy : plainSelect.getOrderByElements()) {
                rewriteNestedSubqueries(orderBy.getExpression(), activeTenantId, effectiveCteAliases, authorizedTables);
            }
        }
        rewritePaginationSubqueries(plainSelect, activeTenantId, effectiveCteAliases, authorizedTables);

        if (!whereTenantPredicates.isEmpty()) {
            plainSelect.setWhere(combinePredicatesWithExisting(plainSelect.getWhere(), whereTenantPredicates));
        }
    }

    private void rewriteWindowSubqueries(WindowDefinition wd,
                                         long activeTenantId,
                                         Set<String> effectiveCteAliases,
                                         Map<String, TablePolicyRule> authorizedTables) {
        if (wd == null) {
            return;
        }
        ExpressionList<?> partitionExprs = wd.getPartitionExpressionList();
        if (partitionExprs != null) {
            for (Expression expr : partitionExprs) {
                rewriteNestedSubqueries(expr, activeTenantId, effectiveCteAliases, authorizedTables);
            }
        }
        if (wd.getOrderByElements() != null) {
            for (OrderByElement orderBy : wd.getOrderByElements()) {
                rewriteNestedSubqueries(orderBy.getExpression(), activeTenantId, effectiveCteAliases, authorizedTables);
            }
        }
        rewriteWindowElement(wd.getWindowElement(), activeTenantId, effectiveCteAliases, authorizedTables);
    }

    private void rewriteWindowElement(WindowElement element,
                                      long activeTenantId,
                                      Set<String> effectiveCteAliases,
                                      Map<String, TablePolicyRule> authorizedTables) {
        if (element == null) {
            return;
        }
        WindowOffset offset = element.getOffset();
        if (offset != null && offset.getExpression() != null) {
            rewriteNestedSubqueries(offset.getExpression(), activeTenantId, effectiveCteAliases, authorizedTables);
        }
        WindowRange range = element.getRange();
        if (range != null) {
            if (range.getStart() != null && range.getStart().getExpression() != null) {
                rewriteNestedSubqueries(range.getStart().getExpression(),
                        activeTenantId, effectiveCteAliases, authorizedTables);
            }
            if (range.getEnd() != null && range.getEnd().getExpression() != null) {
                rewriteNestedSubqueries(range.getEnd().getExpression(),
                        activeTenantId, effectiveCteAliases, authorizedTables);
            }
        }
    }

    private void rewritePaginationSubqueries(Select select,
                                             long activeTenantId,
                                             Set<String> effectiveCteAliases,
                                             Map<String, TablePolicyRule> authorizedTables) {
        Offset offset = select.getOffset();
        if (offset != null && offset.getOffset() != null) {
            rewriteNestedSubqueries(offset.getOffset(), activeTenantId, effectiveCteAliases, authorizedTables);
        }
        Limit limit = select.getLimit();
        if (limit != null) {
            if (limit.getRowCount() != null) {
                rewriteNestedSubqueries(limit.getRowCount(), activeTenantId, effectiveCteAliases, authorizedTables);
            }
            if (limit.getOffset() != null) {
                rewriteNestedSubqueries(limit.getOffset(), activeTenantId, effectiveCteAliases, authorizedTables);
            }
        }
        Limit limitBy = select.getLimitBy();
        if (limitBy != null) {
            if (limitBy.getByExpressions() != null) {
                for (Expression expr : limitBy.getByExpressions()) {
                    rewriteNestedSubqueries(expr, activeTenantId, effectiveCteAliases, authorizedTables);
                }
            }
            if (limitBy.getRowCount() != null) {
                rewriteNestedSubqueries(limitBy.getRowCount(), activeTenantId, effectiveCteAliases, authorizedTables);
            }
            if (limitBy.getOffset() != null) {
                rewriteNestedSubqueries(limitBy.getOffset(), activeTenantId, effectiveCteAliases, authorizedTables);
            }
        }
        Fetch fetch = select.getFetch();
        if (fetch != null && fetch.getExpression() != null) {
            rewriteNestedSubqueries(fetch.getExpression(), activeTenantId, effectiveCteAliases, authorizedTables);
        }
    }

    private void rewriteFromItemForTenant(FromItem fromItem,
                                          long activeTenantId,
                                          Set<String> cteAliases,
                                          Map<String, TablePolicyRule> authorizedTables,
                                          List<Expression> targetPredicates) {
        if (fromItem == null) {
            throw tenantRewriteForbidden("缺少有效 FROM 数据源节点，无法安全注入租户隔离条件");
        }
        if (fromItem instanceof Table table) {
            String normalizedTable = normalizeTableName(table.getFullyQualifiedName());
            if (cteAliases.contains(normalizedTable) || tenantProperties.isIgnoredTable(normalizedTable)) {
                return;
            }
            targetPredicates.add(buildTenantEqualsExpression(table, activeTenantId));
            return;
        }
        if (fromItem instanceof ParenthesedSelect subSelect) {
            rewriteSelectForTenant(subSelect, activeTenantId, cteAliases, authorizedTables);
            return;
        }
        if (fromItem instanceof ParenthesedFromItem wrapped) {
            rewriteFromItemForTenant(wrapped.getFromItem(), activeTenantId, cteAliases,
                    authorizedTables, targetPredicates);
            if (wrapped.getJoins() != null) {
                for (Join nestedJoin : wrapped.getJoins()) {
                    if (nestedJoin.getOnExpressions() != null) {
                        for (Expression onExpr : nestedJoin.getOnExpressions()) {
                            rewriteNestedSubqueries(onExpr, activeTenantId, cteAliases, authorizedTables);
                        }
                    }
                    rewriteFromItemForTenant(nestedJoin.getRightItem(), activeTenantId, cteAliases,
                            authorizedTables, targetPredicates);
                }
            }
            return;
        }
        throw tenantRewriteForbidden("无法为未知 FROM 节点类型安全注入多租户条件: "
                + fromItem.getClass().getSimpleName());
    }

    private void rewriteNestedSubqueries(Expression expression,
                                         long activeTenantId,
                                         Set<String> cteAliases,
                                         Map<String, TablePolicyRule> authorizedTables) {
        if (expression == null) {
            return;
        }
        SelectVisitorAdapter<Void> nestedSelectVisitor = new SelectVisitorAdapter<>() {
            @Override
            public <S> Void visit(PlainSelect plainSelect, S context) {
                rewriteSelectForTenant(plainSelect, activeTenantId, cteAliases, authorizedTables);
                return null;
            }

            @Override
            public <S> Void visit(SetOperationList setOpList, S context) {
                rewriteSelectForTenant(setOpList, activeTenantId, cteAliases, authorizedTables);
                return null;
            }

            @Override
            public <S> Void visit(ParenthesedSelect parenthesedSelect, S context) {
                rewriteSelectForTenant(parenthesedSelect, activeTenantId, cteAliases, authorizedTables);
                return null;
            }
        };
        ExpressionVisitorAdapter<Void> exprVisitor = new ExpressionVisitorAdapter<>(nestedSelectVisitor) {
            @Override
            public <S> Void visit(Function function, S context) {
                // 显式逐一遍历 Function 全部子节点且不再调用 super.visit(function, context)，
                // 彻底避免 chainedParameters / orderByElements 等被二次遍历导致重复注入 tenant_id 谓词
                if (function.getParameters() != null) {
                    for (Expression param : function.getParameters()) {
                        rewriteNestedSubqueries(param, activeTenantId, cteAliases, authorizedTables);
                    }
                }
                if (function.getNamedParameters() != null) {
                    for (Expression param : function.getNamedParameters()) {
                        rewriteNestedSubqueries(param, activeTenantId, cteAliases, authorizedTables);
                    }
                }
                if (function.getChainedParameters() != null) {
                    for (Expression param : function.getChainedParameters()) {
                        rewriteNestedSubqueries(param, activeTenantId, cteAliases, authorizedTables);
                    }
                }
                if (function.getKeywordArguments() != null) {
                    for (Function.KeywordArgument arg : function.getKeywordArguments()) {
                        if (arg != null && arg.getExpression() != null) {
                            rewriteNestedSubqueries(arg.getExpression(), activeTenantId, cteAliases, authorizedTables);
                        }
                    }
                }
                if (function.getOrderByElements() != null) {
                    for (OrderByElement orderBy : function.getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            rewriteNestedSubqueries(orderBy.getExpression(),
                                    activeTenantId, cteAliases, authorizedTables);
                        }
                    }
                }
                if (function.getKeep() != null && function.getKeep().getOrderByElements() != null) {
                    for (OrderByElement orderBy : function.getKeep().getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            rewriteNestedSubqueries(orderBy.getExpression(),
                                    activeTenantId, cteAliases, authorizedTables);
                        }
                    }
                }
                if (function.getHavingClause() != null && function.getHavingClause().getExpression() != null) {
                    rewriteNestedSubqueries(function.getHavingClause().getExpression(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                if (function.getLimit() != null) {
                    if (function.getLimit().getRowCount() != null) {
                        rewriteNestedSubqueries(function.getLimit().getRowCount(),
                                activeTenantId, cteAliases, authorizedTables);
                    }
                    if (function.getLimit().getOffset() != null) {
                        rewriteNestedSubqueries(function.getLimit().getOffset(),
                                activeTenantId, cteAliases, authorizedTables);
                    }
                }
                if (function.getAttribute() instanceof Expression attrExpr) {
                    rewriteNestedSubqueries(attrExpr, activeTenantId, cteAliases, authorizedTables);
                }
                return null;
            }

            @Override
            public <S> Void visit(AnyComparisonExpression anyComparisonExpression, S context) {
                if (anyComparisonExpression.getSelect() != null) {
                    rewriteSelectForTenant(anyComparisonExpression.getSelect(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                return null;
            }

            @Override
            public <S> Void visit(TimezoneExpression timezoneExpression, S context) {
                if (timezoneExpression.getLeftExpression() != null) {
                    rewriteNestedSubqueries(timezoneExpression.getLeftExpression(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                if (timezoneExpression.getTimezoneExpressions() != null) {
                    for (Expression tzExpr : timezoneExpression.getTimezoneExpressions()) {
                        rewriteNestedSubqueries(tzExpr, activeTenantId, cteAliases, authorizedTables);
                    }
                }
                return null;
            }

            @Override
            public <S> Void visit(JsonAggregateFunction jsonAgg, S context) {
                if (jsonAgg.getExpression() != null) {
                    rewriteNestedSubqueries(jsonAgg.getExpression(), activeTenantId, cteAliases, authorizedTables);
                }
                if (jsonAgg.getKey() instanceof Expression keyExpr) {
                    rewriteNestedSubqueries(keyExpr, activeTenantId, cteAliases, authorizedTables);
                }
                if (jsonAgg.getValue() instanceof Expression valExpr) {
                    rewriteNestedSubqueries(valExpr, activeTenantId, cteAliases, authorizedTables);
                }
                if (jsonAgg.getExpressionOrderByElements() != null) {
                    for (OrderByElement orderBy : jsonAgg.getExpressionOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            rewriteNestedSubqueries(orderBy.getExpression(),
                                    activeTenantId, cteAliases, authorizedTables);
                        }
                    }
                }
                if (jsonAgg.getFilterExpression() != null) {
                    rewriteNestedSubqueries(jsonAgg.getFilterExpression(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                if (jsonAgg.getPartitionExpressionList() != null) {
                    for (Expression partExpr : jsonAgg.getPartitionExpressionList()) {
                        rewriteNestedSubqueries(partExpr, activeTenantId, cteAliases, authorizedTables);
                    }
                }
                if (jsonAgg.getOrderByElements() != null) {
                    for (OrderByElement orderBy : jsonAgg.getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            rewriteNestedSubqueries(orderBy.getExpression(),
                                    activeTenantId, cteAliases, authorizedTables);
                        }
                    }
                }
                rewriteWindowElement(jsonAgg.getWindowElement(), activeTenantId, cteAliases, authorizedTables);
                return null;
            }

            @Override
            public <S> Void visit(LikeExpression likeExpression, S context) {
                if (likeExpression.getLeftExpression() != null) {
                    rewriteNestedSubqueries(likeExpression.getLeftExpression(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                if (likeExpression.getRightExpression() != null) {
                    rewriteNestedSubqueries(likeExpression.getRightExpression(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                if (likeExpression.getEscape() != null) {
                    rewriteNestedSubqueries(likeExpression.getEscape(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                return null;
            }

            @Override
            public <S> Void visit(JsonExpression jsonExpr, S context) {
                if (jsonExpr.getExpression() != null) {
                    rewriteNestedSubqueries(jsonExpr.getExpression(), activeTenantId, cteAliases, authorizedTables);
                }
                if (jsonExpr.getIdents() != null) {
                    for (Expression ident : jsonExpr.getIdents()) {
                        rewriteNestedSubqueries(ident, activeTenantId, cteAliases, authorizedTables);
                    }
                }
                return null;
            }

            @Override
            public <S> Void visit(TrimFunction trimFunction, S context) {
                if (trimFunction.getExpression() != null) {
                    rewriteNestedSubqueries(trimFunction.getExpression(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                if (trimFunction.getFromExpression() != null) {
                    rewriteNestedSubqueries(trimFunction.getFromExpression(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                return null;
            }

            @Override
            public <S> Void visit(MemberOfExpression memberOf, S context) {
                if (memberOf.getLeftExpression() != null) {
                    rewriteNestedSubqueries(memberOf.getLeftExpression(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                if (memberOf.getRightExpression() != null) {
                    rewriteNestedSubqueries(memberOf.getRightExpression(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                return null;
            }

            @Override
            public <S> Void visit(IsUnknownExpression isUnknown, S context) {
                if (isUnknown.getLeftExpression() != null) {
                    rewriteNestedSubqueries(isUnknown.getLeftExpression(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                return null;
            }

            @Override
            public <S> Void visit(FullTextSearch fullTextSearch, S context) {
                if (fullTextSearch.getAgainstValue() != null) {
                    rewriteNestedSubqueries(fullTextSearch.getAgainstValue(),
                            activeTenantId, cteAliases, authorizedTables);
                }
                return null;
            }

            @Override
            public <S> Void visit(MySQLGroupConcat groupConcat, S context) {
                if (groupConcat.getExpressionList() != null) {
                    for (Expression expr : groupConcat.getExpressionList()) {
                        rewriteNestedSubqueries(expr, activeTenantId, cteAliases, authorizedTables);
                    }
                }
                if (groupConcat.getOrderByElements() != null) {
                    for (OrderByElement orderBy : groupConcat.getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            rewriteNestedSubqueries(orderBy.getExpression(),
                                    activeTenantId, cteAliases, authorizedTables);
                        }
                    }
                }
                return null;
            }

            @Override
            public <S> Void visit(KeepExpression keepExpression, S context) {
                if (keepExpression.getOrderByElements() != null) {
                    for (OrderByElement orderBy : keepExpression.getOrderByElements()) {
                        if (orderBy != null && orderBy.getExpression() != null) {
                            rewriteNestedSubqueries(orderBy.getExpression(),
                                    activeTenantId, cteAliases, authorizedTables);
                        }
                    }
                }
                return null;
            }
        };
        expression.accept(exprVisitor, null);
    }

    private EqualsTo buildTenantEqualsExpression(Table table, long activeTenantId) {
        Alias alias = table.getAlias();
        Table qualifier = (alias != null && alias.getName() != null && !alias.getName().isBlank())
                ? new Table(alias.getName().trim())
                : new Table(table.getName());
        return new EqualsTo(new Column(qualifier, TENANT_ID_COLUMN), new LongValue(activeTenantId));
    }

    private Expression mergeExpressionList(Collection<Expression> expressions) {
        Expression combined = null;
        for (Expression expr : expressions) {
            if (expr == null) {
                continue;
            }
            combined = combined == null ? expr : new AndExpression(combined, expr);
        }
        return combined;
    }

    private Expression combinePredicatesWithExisting(Expression existing, List<Expression> injectedPredicates) {
        // 强制将原有 WHERE/ON 条件以括号包裹后再 AND 拼接租户过滤，防止 `WHERE a = 1 OR b = 2` 运算符优先级绕过隔离
        Expression result = existing == null ? null : new ParenthesedExpressionList<>(existing);
        for (Expression predicate : injectedPredicates) {
            result = result == null ? predicate : new AndExpression(result, predicate);
        }
        return result;
    }

    private BootFatherException tenantRewriteForbidden(String message) {
        return new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, message);
    }

    private void enforceRowLimit(Select selectStatement) {
        // 兼容 PostgreSQL / SQL:2008 FETCH FIRST N ROWS ONLY 语法，避免重复拼接 LIMIT 200 导致 PG 报错
        Fetch fetch = selectStatement.getFetch();
        if (fetch != null) {
            Expression fetchExpr = fetch.getExpression();
            if (fetchExpr instanceof LongValue lv) {
                long requested = lv.getValue();
                if (requested <= 0L || requested > MAX_ROW_LIMIT) {
                    fetch.setExpression(new LongValue(MAX_ROW_LIMIT));
                }
            } else if (fetchExpr != null) {
                fetch.setExpression(new LongValue(MAX_ROW_LIMIT));
            } else {
                long requested = fetch.getRowCount();
                if (requested <= 0L || requested > MAX_ROW_LIMIT) {
                    fetch.setRowCount(MAX_ROW_LIMIT);
                }
            }
            selectStatement.setLimit(null);
            return;
        }
        Limit limit = selectStatement.getLimit();
        if (limit == null) {
            Limit enforced = new Limit();
            enforced.setRowCount(new LongValue(MAX_ROW_LIMIT));
            selectStatement.setLimit(enforced);
            return;
        }
        if (limit.isLimitAll() || limit.isLimitNull()) {
            limit.setLimitAll(false);
            limit.setLimitNull(false);
            limit.setRowCount(new LongValue(MAX_ROW_LIMIT));
            return;
        }
        Expression rowCount = limit.getRowCount();
        if (rowCount instanceof LongValue longValue) {
            long requested = longValue.getValue();
            if (requested <= 0L || requested > MAX_ROW_LIMIT) {
                limit.setRowCount(new LongValue(MAX_ROW_LIMIT));
            }
        } else {
            limit.setRowCount(new LongValue(MAX_ROW_LIMIT));
        }
    }

    private Statements parseStatementsSafely(String sql) {
        try {
            return CCJSqlParserUtil.parseStatements(sql);
        } catch (Exception ex) {
            throw unsafe("SQL 语法解析失败或包含不允许的语句结构: " + sanitizeErrorDetail(ex.getMessage()));
        }
    }

    private void rejectCommentsAndStackedDelimiters(String sql) {
        if (sql.contains("--") || sql.contains("/*") || sql.contains("*/")) {
            throw unsafe("禁止在 ChatBI SQL 中使用注释符号（-- / /* */）以防范注水绕过");
        }
        // JSqlParser 5.4 按 ANSI SQL 词法将 '\' 视为闭合字符串，而 MySQL 8 默认将 \' 视为转义引号，
        // 若不阻断字符串内反斜杠转义会产生跨引擎解析差异（Parser-Differential），可绕过全部 AST 与租户隔离校验
        if (containsBackslashInQuotedLiteral(sql)) {
            throw unsafe("禁止在 ChatBI SQL 字符串字面量中使用反斜杠转义字符以防跨数据库词法解析差异");
        }
        if (containsUnquotedHashComment(sql)) {
            throw unsafe("禁止在 ChatBI SQL 中使用 # 注释符号");
        }
    }

    private boolean containsBackslashInQuotedLiteral(String sql) {
        boolean inSingle = false;
        boolean inDouble = false;
        boolean inBacktick = false;
        for (int i = 0; i < sql.length(); i++) {
            char ch = sql.charAt(i);
            if (inBacktick) {
                if (ch == '`') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '`') {
                        i++;
                        continue;
                    }
                    inBacktick = false;
                }
                continue;
            }
            if (inSingle) {
                if (ch == '\\') {
                    return true;
                }
                if (ch == '\'') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                        i++;
                        continue;
                    }
                    inSingle = false;
                }
                continue;
            }
            if (inDouble) {
                if (ch == '\\') {
                    return true;
                }
                if (ch == '"') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '"') {
                        i++;
                        continue;
                    }
                    inDouble = false;
                }
                continue;
            }
            if (ch == '`') {
                inBacktick = true;
            } else if (ch == '\'') {
                inSingle = true;
            } else if (ch == '"') {
                inDouble = true;
            }
        }
        return false;
    }

    private boolean containsUnquotedSemicolon(String sql) {
        return containsUnquotedChar(sql, ';');
    }

    private boolean containsUnquotedHashComment(String sql) {
        return containsUnquotedChar(sql, '#');
    }

    private boolean containsUnquotedChar(String sql, char target) {
        boolean inSingle = false;
        boolean inDouble = false;
        boolean inBacktick = false;
        for (int i = 0; i < sql.length(); i++) {
            char ch = sql.charAt(i);
            if (inBacktick) {
                // 正确跟踪反引号标识符（含 `` 转义），防止 `a"` 永久锁死双引号状态机而盲化 # / ; 扫描
                if (ch == '`') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '`') {
                        i++;
                        continue;
                    }
                    inBacktick = false;
                }
                continue;
            }
            if (inSingle) {
                if (ch == '\\' && i + 1 < sql.length()) {
                    i++;
                    continue;
                }
                if (ch == '\'') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                        i++;
                        continue;
                    }
                    inSingle = false;
                }
                continue;
            }
            if (inDouble) {
                if (ch == '\\' && i + 1 < sql.length()) {
                    i++;
                    continue;
                }
                if (ch == '"') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '"') {
                        i++;
                        continue;
                    }
                    inDouble = false;
                }
                continue;
            }
            if (ch == '`') {
                inBacktick = true;
            } else if (ch == '\'') {
                inSingle = true;
            } else if (ch == '"') {
                inDouble = true;
            } else if (ch == target) {
                return true;
            }
        }
        return false;
    }

    private String stripStringLiterals(String sql) {
        StringBuilder sb = new StringBuilder(sql.length());
        boolean inSingle = false;
        boolean inBacktick = false;
        for (int i = 0; i < sql.length(); i++) {
            char ch = sql.charAt(i);
            if (inBacktick) {
                sb.append(ch);
                if (ch == '`') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '`') {
                        sb.append('`');
                        i++;
                        continue;
                    }
                    inBacktick = false;
                }
                continue;
            }
            if (inSingle) {
                if (ch == '\\' && i + 1 < sql.length()) {
                    i++;
                    continue;
                }
                if (ch == '\'') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                        i++;
                        continue;
                    }
                    inSingle = false;
                    sb.append(' ');
                }
                continue;
            }
            if (ch == '`') {
                inBacktick = true;
                sb.append(ch);
            } else if (ch == '\'') {
                inSingle = true;
                sb.append(' ');
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private boolean isRoleAuthorized(AuthSubject subject, String allowedRolesCsv) {
        if (allowedRolesCsv == null || allowedRolesCsv.isBlank()) {
            return true;
        }
        Set<String> allowedRoles = parseCsvRaw(allowedRolesCsv);
        if (allowedRoles.isEmpty() || allowedRoles.contains("*")) {
            return true;
        }
        if (subject == null || subject.roles() == null || subject.roles().isEmpty()) {
            return false;
        }
        // 仅平台租户（tenantId == 0）的 SUPER_ADMIN 允许跨角色放行，防止普通租户伪造同名角色越权
        if (subject.tenantId() != null && subject.tenantId() == 0L
                && subject.roles().contains("SUPER_ADMIN")) {
            return true;
        }
        for (String role : subject.roles()) {
            if (role != null && allowedRoles.contains(role.trim().toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private Set<String> parseCsvIdentifiers(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (String token : csv.split("[,，\\s]+")) {
            String norm = normalizeIdentifier(token);
            if (!norm.isEmpty()) {
                result.add(norm);
            }
        }
        return result;
    }

    private Set<String> parseCsvRaw(String csv) {
        Set<String> result = new LinkedHashSet<>();
        for (String token : csv.split("[,，\\s]+")) {
            String cleaned = token.trim();
            if (!cleaned.isEmpty()) {
                result.add(cleaned.toUpperCase(Locale.ROOT));
            }
        }
        return result;
    }

    private String normalizeTableName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (String part : raw.trim().split("\\.")) {
            String cleaned = normalizeIdentifier(part);
            if (!cleaned.isEmpty()) {
                parts.add(cleaned);
            }
        }
        return String.join(".", parts);
    }

    private String normalizeIdentifier(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        while (s.length() >= 2
                && ((s.startsWith("`") && s.endsWith("`"))
                || (s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("[") && s.endsWith("]")))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s.toLowerCase(Locale.ROOT);
    }

    private String sanitizeErrorDetail(String msg) {
        if (msg == null || msg.isBlank()) {
            return "非法 SQL 结构";
        }
        String firstLine = msg.replace('\r', ' ').replace('\n', ' ').trim();
        return firstLine.length() > 160 ? firstLine.substring(0, 160) : firstLine;
    }

    private BootFatherException unsafe(String message) {
        return new BootFatherException(StandardErrorCode.AI_CHATBI_UNSAFE_SQL, message);
    }

    private record TablePolicyRule(
            String tableName,
            boolean wildcardAllowed,
            Set<String> allowedColumns,
            Set<String> deniedColumns,
            boolean hasExplicitDeniedColumns
    ) {
    }
}
