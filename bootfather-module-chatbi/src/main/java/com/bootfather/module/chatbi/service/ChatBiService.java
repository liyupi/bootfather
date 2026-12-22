package com.bootfather.module.chatbi.service;

import cn.idev.excel.FastExcel;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.ai.service.AiGatewayService;
import com.bootfather.core.ai.service.AiProviderService;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.excel.ExcelCellSecurity;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.module.chatbi.domain.ChatBiPolicyEntity;
import com.bootfather.module.chatbi.domain.ChatBiQueryLogEntity;
import com.bootfather.module.chatbi.mapper.ChatBiPolicyMapper;
import com.bootfather.module.chatbi.mapper.ChatBiQueryLogMapper;
import com.bootfather.module.chatbi.model.ChatBiAskRequest;
import com.bootfather.module.chatbi.model.ChatBiAskResponse;
import com.bootfather.module.chatbi.model.ChatBiPolicyView;
import com.bootfather.module.chatbi.model.ChatBiQueryLogView;
import com.bootfather.module.chatbi.model.SaveChatBiPolicyCommand;
import com.bootfather.module.chatbi.model.SqlValidationResult;
import com.bootfather.module.chatbi.security.ChatBiSqlAstValidator;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 安全 ChatBI 领域编排服务：数据源白名单治理 + NL-to-SQL + AST 安全门禁 + 只读执行 + 自动 ECharts 构造。
 *
 * <p>为何 {@link #ask} 不声明 {@code @Transactional}：当恶意或越权 SQL 被 {@link ChatBiSqlAstValidator}
 * 拦截并抛出 HTTP 403 {@code AI0301} 时，必须保证 {@code BLOCKED} 审计记录不可回滚地落库至
 * {@code bf_chatbi_query_log}。</p>
 */
@Service
@ConditionalOnProperty(prefix = "bootfather.plugins.chatbi", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ChatBiService {

    private static final Logger log = LoggerFactory.getLogger(ChatBiService.class);
    private static final int READ_ONLY_QUERY_TIMEOUT_SECONDS = 10;
    private static final int DEFAULT_HISTORY_LIMIT = 50;
    private static final int MAX_HISTORY_LIMIT = 200;
    private static final Pattern THINK_TAG_PATTERN = Pattern.compile(
            "<think>[\\s\\S]*?</think>", Pattern.CASE_INSENSITIVE);
    private static final Pattern SQL_CODE_FENCE_PATTERN = Pattern.compile(
            "```(?:[a-zA-Z0-9_-]+)?\\s*([\\s\\S]*?)```");
    private static final Pattern LEADING_CODE_FENCE_PATTERN = Pattern.compile(
            "^```(?:[a-zA-Z0-9_-]+)?\\s*");
    private static final Pattern LEADING_SQL_LABEL_PATTERN = Pattern.compile(
            "^sql\\s*[:：]\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern AI_KEYWORD_PATTERN = Pattern.compile(
            "(?<![a-z0-9])ai(?![a-z0-9])");
    private static final Pattern NUMERIC_STATUS_COMPARISON_PATTERN = Pattern.compile(
            "(?i)(?:\\b[a-z0-9_]+\\.)?\\bstatus\\s*"
                    + "(?:(?:=|!=|<>)\\s*[01]\\b|IN\\s*\\(\\s*[01](?:\\s*,\\s*[01])*\\s*\\))");
    private static final Pattern SAFE_TABLE_NAME_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]{1,63}$");
    private static final Set<String> SUPPORTED_CHART_TYPES = Set.of("bar", "pie", "line", "table");

    /**
     * 严禁非平台租户（tenantId != 0）配置 ChatBI 白名单的全局共享表与高敏凭证配置表。
     */
    private static final Set<String> NON_PLATFORM_RESTRICTED_TABLES = Set.of(
            "bf_tenant_account",
            "bf_tenant_package",
            "bf_iam_permission",
            "bf_infra_storage_config",
            "bf_ai_provider",
            "bf_social_provider_config",
            "bf_pay_channel_config"
    );

    /**
     * 状态列为字符串枚举（VARCHAR）而非整数 0/1 的平台核心表，用于拦阻 LLM 误生成 {@code status = 1} 导致 0 行或 PG 类型报错。
     */
    private static final Set<String> VARCHAR_STATUS_TABLES = Set.of(
            "bf_iam_department",
            "bf_iam_user",
            "bf_rag_knowledge_base",
            "bf_infra_job_execution"
    );

    /**
     * 平台核心分析表的精确列类型与枚举语义元数据；构建 Text-to-SQL Prompt 时仅按当前角色已授权白名单过滤后注入，绝不泄露未授权表。
     */
    private static final Map<String, TableSchemaHint> KNOWN_TABLE_SCHEMA_HINTS = Map.of(
            "bf_ai_usage_ledger", new TableSchemaHint(
                    List.of(
                            new ColumnSchemaHint("id", "BIGINT PK"),
                            new ColumnSchemaHint("tenant_id", "BIGINT"),
                            new ColumnSchemaHint("user_id", "BIGINT"),
                            new ColumnSchemaHint("department_id", "BIGINT"),
                            new ColumnSchemaHint("provider_code", "VARCHAR(64)"),
                            new ColumnSchemaHint("model_name", "VARCHAR(128)"),
                            new ColumnSchemaHint("prompt_tokens", "INT"),
                            new ColumnSchemaHint("completion_tokens", "INT"),
                            new ColumnSchemaHint("total_tokens", "INT"),
                            new ColumnSchemaHint("usage_date", "DATE"),
                            new ColumnSchemaHint("created_at", "DATETIME/TIMESTAMP")
                    ),
                    "Append-only ledger table: NO status column and NO deleted column."
            ),
            "bf_iam_department", new TableSchemaHint(
                    List.of(
                            new ColumnSchemaHint("id", "BIGINT PK"),
                            new ColumnSchemaHint("tenant_id", "BIGINT"),
                            new ColumnSchemaHint("parent_id", "BIGINT (0=root)"),
                            new ColumnSchemaHint("dept_code", "VARCHAR(64)"),
                            new ColumnSchemaHint("dept_name", "VARCHAR(128)"),
                            new ColumnSchemaHint("leader_name", "VARCHAR(64)"),
                            new ColumnSchemaHint("sort_order", "INT"),
                            new ColumnSchemaHint("status", "VARCHAR(32) enum 'ACTIVE'/'DISABLED' (NEVER 1/0)"),
                            new ColumnSchemaHint("deleted", "TINYINT (0=active, 1=deleted)"),
                            new ColumnSchemaHint("created_at", "DATETIME/TIMESTAMP")
                    ),
                    "status is VARCHAR 'ACTIVE'/'DISABLED' (NEVER integer 1/0); filter active rows with "
                            + "deleted = 0 AND status = 'ACTIVE'."
            ),
            "bf_infra_job_execution", new TableSchemaHint(
                    List.of(
                            new ColumnSchemaHint("id", "BIGINT PK"),
                            new ColumnSchemaHint("tenant_id", "BIGINT"),
                            new ColumnSchemaHint("job_id", "BIGINT"),
                            new ColumnSchemaHint("job_code", "VARCHAR(64)"),
                            new ColumnSchemaHint("status", "VARCHAR(32) enum 'SUCCESS'/'FAILED' (NEVER 1/0)"),
                            new ColumnSchemaHint("duration_ms", "BIGINT"),
                            new ColumnSchemaHint("output_message", "VARCHAR(1024)"),
                            new ColumnSchemaHint("executed_at", "DATETIME/TIMESTAMP")
                    ),
                    "status is VARCHAR 'SUCCESS'/'FAILED' (NEVER integer 1/0); NO deleted column."
            ),
            "bf_rag_knowledge_base", new TableSchemaHint(
                    List.of(
                            new ColumnSchemaHint("id", "BIGINT PK"),
                            new ColumnSchemaHint("tenant_id", "BIGINT"),
                            new ColumnSchemaHint("kb_code", "VARCHAR(64)"),
                            new ColumnSchemaHint("kb_name", "VARCHAR(128)"),
                            new ColumnSchemaHint("description", "VARCHAR(512)"),
                            new ColumnSchemaHint("department_id", "BIGINT"),
                            new ColumnSchemaHint("visibility_scope",
                                    "VARCHAR(32) enum 'PUBLIC'/'DEPARTMENT'/'ROLE_RESTRICTED'/'PRIVATE'"),
                            new ColumnSchemaHint("embedding_provider", "VARCHAR(64)"),
                            new ColumnSchemaHint("document_count", "INT"),
                            new ColumnSchemaHint("chunk_count", "INT"),
                            new ColumnSchemaHint("status", "VARCHAR(32) enum 'ACTIVE'/'DISABLED' (NEVER 1/0)"),
                            new ColumnSchemaHint("deleted", "TINYINT (0=active, 1=deleted)"),
                            new ColumnSchemaHint("created_at", "DATETIME/TIMESTAMP")
                    ),
                    "status is VARCHAR 'ACTIVE'/'DISABLED' (NEVER integer 1/0); filter active rows with "
                            + "deleted = 0 AND status = 'ACTIVE'."
            ),
            "bf_iam_user", new TableSchemaHint(
                    List.of(
                            new ColumnSchemaHint("id", "BIGINT PK"),
                            new ColumnSchemaHint("tenant_id", "BIGINT"),
                            new ColumnSchemaHint("username", "VARCHAR(64)"),
                            new ColumnSchemaHint("display_name", "VARCHAR(128)"),
                            new ColumnSchemaHint("email", "VARCHAR(128)"),
                            new ColumnSchemaHint("department_id", "BIGINT -> bf_iam_department.id"),
                            new ColumnSchemaHint("status", "VARCHAR(32) enum 'ACTIVE'/'DISABLED' (NEVER 1/0)"),
                            new ColumnSchemaHint("deleted", "TINYINT (0=active, 1=deleted)"),
                            new ColumnSchemaHint("created_at", "DATETIME/TIMESTAMP")
                    ),
                    "status is VARCHAR 'ACTIVE'/'DISABLED' (NEVER integer 1/0); filter active rows with "
                            + "deleted = 0 AND status = 'ACTIVE'."
            )
    );

    private final ChatBiPolicyMapper policyMapper;
    private final ChatBiQueryLogMapper queryLogMapper;
    private final ChatBiSqlAstValidator astValidator;
    private final JdbcTemplate jdbcTemplate;
    private final AiGatewayService aiGatewayService;
    private final AiProviderService aiProviderService;

    public ChatBiService(ChatBiPolicyMapper policyMapper,
                         ChatBiQueryLogMapper queryLogMapper,
                         ChatBiSqlAstValidator astValidator,
                         JdbcTemplate jdbcTemplate,
                         ObjectProvider<AiGatewayService> aiGatewayServiceProvider,
                         ObjectProvider<AiProviderService> aiProviderServiceProvider) {
        this.policyMapper = policyMapper;
        this.queryLogMapper = queryLogMapper;
        this.astValidator = astValidator;
        this.jdbcTemplate = jdbcTemplate;
        this.aiGatewayService = aiGatewayServiceProvider.getIfAvailable();
        this.aiProviderService = aiProviderServiceProvider.getIfAvailable();
    }

    /**
     * 查询当前租户全部 ChatBI 数据源访问策略。
     *
     * @return 策略视图列表
     */
    public List<ChatBiPolicyView> listPolicies() {
        return policyMapper.selectList(new LambdaQueryWrapper<ChatBiPolicyEntity>()
                        .orderByAsc(ChatBiPolicyEntity::getId))
                .stream()
                .map(this::toPolicyView)
                .toList();
    }

    /**
     * 新增 ChatBI 数据源白名单策略。
     *
     * @param command 新增策略命令
     * @return 新建策略视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ChatBiPolicyView createPolicy(SaveChatBiPolicyCommand command) {
        String tableName = normalizeValidTableName(command == null ? null : command.tableName());
        assertTableAllowedForCurrentTenant(tableName);
        int resolvedMaxRows = validateOptionalMaxRows(command.maxRows());
        Long dup = policyMapper.selectCount(new LambdaQueryWrapper<ChatBiPolicyEntity>()
                .eq(ChatBiPolicyEntity::getTableName, tableName));
        if (dup != null && dup > 0L) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "该数据表白名单策略已存在: " + tableName);
        }
        ChatBiPolicyEntity entity = new ChatBiPolicyEntity();
        entity.setTableName(tableName);
        entity.setTableAlias(command.tableAlias() == null || command.tableAlias().isBlank()
                ? tableName : command.tableAlias().trim());
        entity.setAllowedRoles(normalizeCsvDefault(command.allowedRoles(), "*"));
        entity.setAllowedColumns(normalizeCsvDefault(command.allowedColumns(), "*"));
        entity.setDeniedColumns(command.deniedColumns() == null ? "" : command.deniedColumns().trim());
        String effectiveDesc = resolveEffectiveDescription(command.description(), command.remark());
        entity.setDescription(effectiveDesc == null ? "" : effectiveDesc);
        entity.setEnabled(Boolean.FALSE.equals(command.enabled()) ? 0 : 1);
        policyMapper.insert(entity);
        return toPolicyView(entity, resolvedMaxRows);
    }

    /**
     * 更新指定 ChatBI 数据源白名单策略。
     *
     * @param id      策略主键
     * @param command 更新命令
     * @return 更新后策略视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ChatBiPolicyView updatePolicy(Long id, SaveChatBiPolicyCommand command) {
        ChatBiPolicyEntity entity = requirePolicy(id);
        if (command == null) {
            return toPolicyView(entity);
        }
        int resolvedMaxRows = validateOptionalMaxRows(command.maxRows());
        if (command.tableName() != null && !command.tableName().isBlank()) {
            String nextTable = normalizeValidTableName(command.tableName());
            assertTableAllowedForCurrentTenant(nextTable);
            if (!nextTable.equals(entity.getTableName())) {
                Long dup = policyMapper.selectCount(new LambdaQueryWrapper<ChatBiPolicyEntity>()
                        .eq(ChatBiPolicyEntity::getTableName, nextTable)
                        .ne(ChatBiPolicyEntity::getId, id));
                if (dup != null && dup > 0L) {
                    throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "目标表名策略已存在: " + nextTable);
                }
                entity.setTableName(nextTable);
            }
        }
        if (command.tableAlias() != null && !command.tableAlias().isBlank()) {
            entity.setTableAlias(command.tableAlias().trim());
        }
        if (command.allowedRoles() != null) {
            entity.setAllowedRoles(normalizeCsvDefault(command.allowedRoles(), "*"));
        }
        if (command.allowedColumns() != null) {
            entity.setAllowedColumns(normalizeCsvDefault(command.allowedColumns(), "*"));
        }
        if (command.deniedColumns() != null) {
            entity.setDeniedColumns(command.deniedColumns().trim());
        }
        String effectiveDesc = resolveEffectiveDescription(command.description(), command.remark());
        if (effectiveDesc != null) {
            entity.setDescription(effectiveDesc);
        }
        if (command.enabled() != null) {
            entity.setEnabled(command.enabled() ? 1 : 0);
        }
        policyMapper.updateById(entity);
        return toPolicyView(entity, resolvedMaxRows);
    }

    /**
     * 逻辑删除指定 ChatBI 数据源策略。
     *
     * @param id 策略主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deletePolicy(Long id) {
        ChatBiPolicyEntity entity = requirePolicy(id);
        policyMapper.deleteById(entity.getId());
    }

    /**
     * 预检一段 SQL 是否满足当前账号的 ChatBI AST 只读白名单约束（不执行数据库查询）。
     *
     * @param subject 当前登录主体
     * @param sql     待校验 SQL
     * @return 结构化校验结果
     */
    public SqlValidationResult validateSql(AuthSubject subject, String sql) {
        List<ChatBiPolicyEntity> policies = policyMapper.selectList(new LambdaQueryWrapper<ChatBiPolicyEntity>()
                .eq(ChatBiPolicyEntity::getEnabled, 1));
        return astValidator.inspect(subject, sql, policies);
    }

    /**
     * 执行自然语言问数或自定义只读 SQL 查询，自动完成 AST 安全拦截、只读执行、ECharts 配置构建与审计落库。
     *
     * @param subject 当前登录主体
     * @param request 问数请求
     * @return 包含二维数据、ECharts Option 与数据洞察的响应
     */
    public ChatBiAskResponse ask(AuthSubject subject, ChatBiAskRequest request) {
        if (request == null
                || ((request.question() == null || request.question().isBlank())
                && (request.customSql() == null || request.customSql().isBlank()))) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "自然语言问题 question 与 customSql 不能同时为空");
        }

        String displayQuestion = (request.question() != null && !request.question().isBlank())
                ? request.question().trim()
                : "自定义只读 SQL 查询";
        List<ChatBiPolicyEntity> enabledPolicies = policyMapper.selectList(
                new LambdaQueryWrapper<ChatBiPolicyEntity>()
                        .eq(ChatBiPolicyEntity::getEnabled, 1)
                        .orderByAsc(ChatBiPolicyEntity::getId));

        long startNanos = System.nanoTime();
        boolean isCustomSql = request.customSql() != null && !request.customSql().isBlank();
        Map<String, ChatBiPolicyEntity> authorizedPolicies = isCustomSql
                ? Map.of()
                : astValidator.filterAuthorizedPolicies(subject, enabledPolicies);

        String candidateSql;
        boolean generatedByLlm = false;
        if (isCustomSql) {
            candidateSql = request.customSql().trim();
        } else {
            if (authorizedPolicies.isEmpty()) {
                String msg = "当前账号暂无任何已授权的 ChatBI 可查询数据表";
                appendQueryLog(subject, displayQuestion, "", "BLOCKED", 0, 0L, msg);
                throw new BootFatherException(StandardErrorCode.AI_CHATBI_UNSAFE_SQL, msg);
            }
            String llmSql = canUseRealLlm(subject)
                    ? tryGenerateSqlWithLlm(subject, displayQuestion, authorizedPolicies)
                    : null;
            if (llmSql != null && !llmSql.isBlank()) {
                candidateSql = llmSql;
                generatedByLlm = true;
            } else {
                candidateSql = generateDeterministicSql(displayQuestion, authorizedPolicies);
            }
        }

        SqlValidationResult validated;
        try {
            validated = astValidator.validateOrThrow(subject, candidateSql, enabledPolicies);
        } catch (BootFatherException ex) {
            // 用户手写 customSql 严禁降级，直接落库 BLOCKED 并抛 403 AI0301；仅 LLM 产物在二次校验失败时降级至安全模板
            if (generatedByLlm) {
                log.warn("LLM-generated SQL failed AST gate ({}), falling back to deterministic template",
                        ex.getMessage());
                String fallbackSql = generateDeterministicSql(displayQuestion, authorizedPolicies);
                generatedByLlm = false;
                try {
                    validated = astValidator.validateOrThrow(subject, fallbackSql, enabledPolicies);
                } catch (BootFatherException fallbackEx) {
                    long elapsed = elapsedMs(startNanos);
                    appendQueryLog(subject, displayQuestion, fallbackSql, "BLOCKED", 0, elapsed,
                            fallbackEx.getMessage());
                    throw fallbackEx;
                }
            } else {
                long elapsed = elapsedMs(startNanos);
                appendQueryLog(subject, displayQuestion, candidateSql, "BLOCKED", 0, elapsed, ex.getMessage());
                throw ex;
            }
        }

        try {
            ExecutionOutcome outcome = executeWithLlmFallback(
                    subject, displayQuestion, validated, generatedByLlm, enabledPolicies, authorizedPolicies);
            SqlValidationResult effectiveValidated = outcome.validated();
            List<Map<String, Object>> rows = outcome.rows();
            long elapsed = elapsedMs(startNanos);
            List<String> columns = extractColumns(rows);
            String chartType = resolveChartType(request.chartType(), displayQuestion, columns);
            Map<String, Object> chartOption = buildEChartsOption(displayQuestion, chartType, columns, rows);
            String insight = buildInsightSummary(displayQuestion, columns, rows);

            Long logId = appendQueryLog(
                    subject, displayQuestion, effectiveValidated.normalizedSql(), "SUCCESS", rows.size(), elapsed, "");
            return new ChatBiAskResponse(
                    displayQuestion,
                    effectiveValidated.normalizedSql(),
                    effectiveValidated.normalizedSql(),
                    effectiveValidated.referencedTables(),
                    columns,
                    rows,
                    rows.size(),
                    chartType,
                    chartOption,
                    chartOption,
                    insight,
                    insight,
                    elapsed,
                    logId
            );
        } catch (BootFatherException ex) {
            long elapsed = elapsedMs(startNanos);
            boolean blocked = StandardErrorCode.AI_CHATBI_UNSAFE_SQL.equals(ex.getErrorCode())
                    || StandardErrorCode.AUTH_FORBIDDEN.equals(ex.getErrorCode());
            String status = blocked ? "BLOCKED" : "FAILED";
            appendQueryLog(subject, displayQuestion, validated.normalizedSql(), status, 0, elapsed, ex.getMessage());
            throw ex;
        } catch (Exception ex) {
            long elapsed = elapsedMs(startNanos);
            String errMsg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            log.warn("ChatBI read-only query execution failed (log saved): {}", errMsg);
            appendQueryLog(subject, displayQuestion, validated.normalizedSql(), "FAILED", 0, elapsed, errMsg);
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "只读查询执行失败，请检查 SQL 语法、授权字段名或筛选条件后重试", ex);
        }
    }

    /**
     * 执行经过 AST 只读安全校验与多租户隔离的 ChatBI 查询，并通过 FastExcel 导出为 {@code .xlsx} 字节数组。
     *
     * @param subject 当前认证主体
     * @param request 问数或受控只读 SQL 请求
     * @return 标准 {@code .xlsx} 二进制内容
     */
    public byte[] exportExcel(AuthSubject subject, ChatBiAskRequest request) {
        ChatBiAskResponse result = ask(subject, request);
        List<String> columns = result.columns();
        List<Map<String, Object>> rows = result.rows();

        List<List<String>> head = new ArrayList<>();
        List<List<Object>> dataRows = new ArrayList<>();
        if (columns == null || columns.isEmpty()) {
            head.add(List.of("Result"));
        } else {
            for (String col : columns) {
                head.add(List.of(ExcelCellSecurity.neutralizeFormula(col)));
            }
            if (rows != null) {
                for (Map<String, Object> row : rows) {
                    List<Object> values = new ArrayList<>(columns.size());
                    for (String col : columns) {
                        Object cell = row.get(col);
                        if (cell == null) {
                            values.add("");
                        } else if (cell instanceof String str) {
                            values.add(ExcelCellSecurity.neutralizeFormula(str));
                        } else {
                            values.add(cell);
                        }
                    }
                    dataRows.add(values);
                }
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FastExcel.write(out)
                .head(head)
                .sheet("ChatBI")
                .doWrite(dataRows);
        return out.toByteArray();
    }

    /**
     * 查询当前租户最近的 ChatBI 问数安全审计历史（按时间倒序）。
     *
     * @param limit 返回条数上限
     * @return 审计日志视图列表
     */
    public List<ChatBiQueryLogView> listHistory(Integer limit) {
        return listHistory(AuthContextHelper.currentSubject().orElse(null), limit);
    }

    /**
     * 查询当前认证主体有权查看的 ChatBI 问数安全审计历史（普通用户仅可见本人记录，管理员可见当前租户全部记录）。
     *
     * @param subject 当前认证主体
     * @param limit   返回条数上限
     * @return 审计日志视图列表
     */
    public List<ChatBiQueryLogView> listHistory(AuthSubject subject, Integer limit) {
        int safeLimit = (limit == null || limit <= 0)
                ? DEFAULT_HISTORY_LIMIT : Math.min(MAX_HISTORY_LIMIT, limit);
        LambdaQueryWrapper<ChatBiQueryLogEntity> wrapper = new LambdaQueryWrapper<ChatBiQueryLogEntity>()
                .orderByDesc(ChatBiQueryLogEntity::getCreatedAt, ChatBiQueryLogEntity::getId);
        if (subject != null && !canViewAllHistory(subject)) {
            wrapper.eq(ChatBiQueryLogEntity::getUserId, subject.userId() == null ? -1L : subject.userId());
        }
        Page<ChatBiQueryLogEntity> page = queryLogMapper.selectPage(
                new Page<>(1, safeLimit, false), wrapper);
        List<ChatBiQueryLogEntity> records = (page != null && page.getRecords() != null)
                ? page.getRecords() : List.of();
        return records.stream()
                .map(this::toLogView)
                .toList();
    }

    private boolean canViewAllHistory(AuthSubject subject) {
        if (subject == null) {
            return false;
        }
        if (subject.isPlatformSuperAdmin()) {
            return true;
        }
        if (subject.roles() != null && subject.roles().stream()
                .anyMatch(r -> "TENANT_ADMIN".equalsIgnoreCase(r))) {
            return true;
        }
        return subject.permissions() != null
                && (subject.permissions().contains("*") || subject.permissions().contains("plugin:chatbi:write"));
    }

    /**
     * 根据查询结果动态构建可直接交给 ECharts 渲染的 Option 字典（支持 {@code bar} / {@code pie} / {@code line}）。
     *
     * @param title     图表标题
     * @param chartType 图表类型
     * @param columns   列名列表
     * @param rows      二维行数据
     * @return ECharts Option 配置字典
     */
    public Map<String, Object> buildEChartsOption(String title,
                                                  String chartType,
                                                  List<String> columns,
                                                  List<Map<String, Object>> rows) {
        String normalizedType = SUPPORTED_CHART_TYPES.contains(chartType) ? chartType : "bar";
        if ("table".equals(normalizedType)) {
            return Map.of();
        }
        Map<String, Object> option = new LinkedHashMap<>();
        option.put("title", Map.of("text", truncate(title, 48), "left", "center"));

        if (rows == null || rows.isEmpty() || columns == null || columns.isEmpty()) {
            option.put("tooltip", Map.of("trigger", "item"));
            option.put("series", List.of());
            return option;
        }

        String categoryCol = columns.get(0);
        List<String> valueCols = detectNumericColumns(columns, rows);
        if (valueCols.isEmpty() && columns.size() > 1) {
            valueCols = List.of(columns.get(1));
        }

        if ("pie".equals(normalizedType)) {
            String metricCol = valueCols.isEmpty() ? categoryCol : valueCols.get(0);
            List<Map<String, Object>> pieData = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                String name = formatCategoryLabel(row.get(categoryCol));
                Number value = valueCols.isEmpty() ? 1 : toNumberOrZero(row.get(metricCol));
                Map<String, Object> point = new LinkedHashMap<>();
                point.put("name", name);
                point.put("value", value);
                pieData.add(point);
            }
            option.put("tooltip", Map.of("trigger", "item"));
            option.put("legend", Map.of("bottom", 0));
            Map<String, Object> pieSeries = new LinkedHashMap<>();
            pieSeries.put("name", metricCol);
            pieSeries.put("type", "pie");
            pieSeries.put("radius", List.of("40%", "68%"));
            pieSeries.put("data", pieData);
            option.put("series", List.of(pieSeries));
            return option;
        }

        List<String> categories = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            categories.add(formatCategoryLabel(row.get(categoryCol)));
        }

        List<Map<String, Object>> seriesList = new ArrayList<>();
        List<String> legendNames = new ArrayList<>();
        if (valueCols.isEmpty()) {
            List<Number> ones = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                ones.add(1);
            }
            legendNames.add(categoryCol);
            Map<String, Object> series = new LinkedHashMap<>();
            series.put("name", categoryCol);
            series.put("type", normalizedType);
            series.put("smooth", "line".equals(normalizedType));
            series.put("data", ones);
            seriesList.add(series);
        } else {
            for (String metricCol : valueCols) {
                legendNames.add(metricCol);
                List<Number> values = new ArrayList<>(rows.size());
                for (Map<String, Object> row : rows) {
                    values.add(toNumberOrZero(row.get(metricCol)));
                }
                Map<String, Object> series = new LinkedHashMap<>();
                series.put("name", metricCol);
                series.put("type", normalizedType);
                if ("line".equals(normalizedType)) {
                    series.put("smooth", true);
                }
                series.put("data", values);
                seriesList.add(series);
            }
        }

        option.put("tooltip", Map.of("trigger", "axis"));
        option.put("legend", Map.of("data", legendNames, "bottom", 0));
        option.put("xAxis", Map.of("type", "category", "data", categories));
        option.put("yAxis", Map.of("type", "value"));
        option.put("series", seriesList);
        return option;
    }

    String generateDeterministicSql(String question, Map<String, ChatBiPolicyEntity> authorizedPolicies) {
        String lower = question == null ? "" : question.toLowerCase(Locale.ROOT);

        // 1. AI Token 用量账本分析（支持按模型、部门、提供方与日期趋势）
        if (authorizedPolicies.containsKey("bf_ai_usage_ledger")
                && (containsAny(lower, "token", "模型", "用量", "消耗", "model", "usage", "provider")
                || AI_KEYWORD_PATTERN.matcher(lower).find())) {
            if (containsAny(lower, "趋势", "每天", "按天", "日期", "trend", "daily", "date")) {
                return "SELECT usage_date, SUM(total_tokens) AS total_tokens, COUNT(*) AS call_count "
                        + "FROM bf_ai_usage_ledger GROUP BY usage_date ORDER BY usage_date ASC LIMIT 30";
            }
            if (containsAny(lower, "部门", "dept", "department")) {
                return "SELECT department_id, SUM(total_tokens) AS total_tokens, COUNT(*) AS call_count "
                        + "FROM bf_ai_usage_ledger GROUP BY department_id ORDER BY total_tokens DESC LIMIT 20";
            }
            if (containsAny(lower, "提供方", "渠道", "provider")) {
                return "SELECT provider_code, SUM(total_tokens) AS total_tokens, COUNT(*) AS call_count "
                        + "FROM bf_ai_usage_ledger GROUP BY provider_code ORDER BY total_tokens DESC LIMIT 20";
            }
            return "SELECT model_name, SUM(total_tokens) AS total_tokens, COUNT(*) AS call_count "
                    + "FROM bf_ai_usage_ledger GROUP BY model_name ORDER BY total_tokens DESC LIMIT 20";
        }

        // 2. 权限感知 RAG 知识库文档与切片规模统计
        if (authorizedPolicies.containsKey("bf_rag_knowledge_base")
                && containsAny(lower, "知识库", "文档", "切片", "rag", "kb", "knowledge", "chunk")) {
            ChatBiPolicyEntity kbPolicy = authorizedPolicies.get("bf_rag_knowledge_base");
            return "SELECT kb_name, document_count, chunk_count FROM bf_rag_knowledge_base"
                    + buildActiveStatusWhereClause(kbPolicy, null)
                    + " ORDER BY chunk_count DESC LIMIT 20";
        }

        // 3. 定时任务执行状态与耗时分析
        if (authorizedPolicies.containsKey("bf_infra_job_execution")
                && containsAny(lower, "任务", "定时", "调度", "执行", "job", "schedule", "cron")) {
            return "SELECT status, COUNT(*) AS exec_count, AVG(duration_ms) AS avg_duration_ms "
                    + "FROM bf_infra_job_execution GROUP BY status ORDER BY exec_count DESC LIMIT 20";
        }

        // 4. 部门与用户分布统计（严格使用 status = 'ACTIVE' 与 deleted = 0，绝不触碰敏感加密列）
        if (containsAny(lower, "部门", "用户", "人数", "员工", "组织", "dept", "department", "user", "staff")) {
            boolean asksAboutUsers = containsAny(lower, "用户", "人数", "员工", "user", "staff");
            if (asksAboutUsers
                    && authorizedPolicies.containsKey("bf_iam_department")
                    && authorizedPolicies.containsKey("bf_iam_user")) {
                ChatBiPolicyEntity deptPolicy = authorizedPolicies.get("bf_iam_department");
                ChatBiPolicyEntity userPolicy = authorizedPolicies.get("bf_iam_user");
                String joinPredicates = buildActiveStatusPredicates(userPolicy, "u");
                String onExtra = joinPredicates.isEmpty() ? "" : " AND " + joinPredicates;
                return "SELECT d.dept_name, COUNT(u.id) AS user_count "
                        + "FROM bf_iam_department d "
                        + "LEFT JOIN bf_iam_user u ON u.department_id = d.id" + onExtra
                        + buildActiveStatusWhereClause(deptPolicy, "d")
                        + " GROUP BY d.dept_name ORDER BY user_count DESC LIMIT 50";
            }
            if (authorizedPolicies.containsKey("bf_iam_department")) {
                ChatBiPolicyEntity deptPolicy = authorizedPolicies.get("bf_iam_department");
                return "SELECT dept_name, sort_order FROM bf_iam_department"
                        + buildActiveStatusWhereClause(deptPolicy, null)
                        + " ORDER BY sort_order ASC LIMIT 50";
            }
            if (authorizedPolicies.containsKey("bf_iam_user")) {
                ChatBiPolicyEntity userPolicy = authorizedPolicies.get("bf_iam_user");
                return "SELECT department_id, COUNT(id) AS user_count FROM bf_iam_user"
                        + buildActiveStatusWhereClause(userPolicy, null)
                        + " GROUP BY department_id ORDER BY user_count DESC LIMIT 50";
            }
        }

        // 5. 按表名或业务别名匹配任意已授权表
        for (Map.Entry<String, ChatBiPolicyEntity> entry : authorizedPolicies.entrySet()) {
            String table = entry.getKey();
            String alias = entry.getValue().getTableAlias() == null
                    ? "" : entry.getValue().getTableAlias().toLowerCase(Locale.ROOT);
            if (lower.contains(table) || (!alias.isEmpty() && lower.contains(alias))) {
                return buildFallbackSelectForTable(table, entry.getValue());
            }
        }

        // 6. 默认回退至优先级最高的已授权核心分析表
        if (authorizedPolicies.containsKey("bf_ai_usage_ledger")) {
            return "SELECT model_name, SUM(total_tokens) AS total_tokens, COUNT(*) AS call_count "
                    + "FROM bf_ai_usage_ledger GROUP BY model_name ORDER BY total_tokens DESC LIMIT 20";
        }
        if (authorizedPolicies.containsKey("bf_rag_knowledge_base")) {
            ChatBiPolicyEntity kbPolicy = authorizedPolicies.get("bf_rag_knowledge_base");
            return "SELECT kb_name, document_count, chunk_count FROM bf_rag_knowledge_base"
                    + buildActiveStatusWhereClause(kbPolicy, null)
                    + " ORDER BY chunk_count DESC LIMIT 20";
        }
        if (authorizedPolicies.containsKey("bf_iam_department")) {
            ChatBiPolicyEntity deptPolicy = authorizedPolicies.get("bf_iam_department");
            return "SELECT dept_name, sort_order FROM bf_iam_department"
                    + buildActiveStatusWhereClause(deptPolicy, null)
                    + " ORDER BY sort_order ASC LIMIT 50";
        }
        if (authorizedPolicies.containsKey("bf_infra_job_execution")) {
            return "SELECT status, COUNT(*) AS exec_count, AVG(duration_ms) AS avg_duration_ms "
                    + "FROM bf_infra_job_execution GROUP BY status ORDER BY exec_count DESC LIMIT 20";
        }
        Map.Entry<String, ChatBiPolicyEntity> first = authorizedPolicies.entrySet().iterator().next();
        return buildFallbackSelectForTable(first.getKey(), first.getValue());
    }

    private String buildFallbackSelectForTable(String tableName, ChatBiPolicyEntity policy) {
        String allowedCols = policy.getAllowedColumns();
        if (allowedCols != null && !allowedCols.isBlank() && !"*".equals(allowedCols.trim())) {
            List<String> safeCols = new ArrayList<>();
            for (String rawCol : allowedCols.split("[,，\\s]+")) {
                String col = rawCol.trim().toLowerCase(Locale.ROOT);
                if (!col.isEmpty() && !"*".equals(col)
                        && !ChatBiSqlAstValidator.GLOBAL_SENSITIVE_COLUMNS.contains(col)) {
                    safeCols.add(col);
                    if (safeCols.size() >= 6) {
                        break;
                    }
                }
            }
            if (!safeCols.isEmpty()) {
                return "SELECT " + String.join(", ", safeCols) + " FROM " + tableName + " LIMIT 20";
            }
        }
        return "SELECT COUNT(*) AS total_count FROM " + tableName + " LIMIT 20";
    }

    private boolean canUseRealLlm(AuthSubject subject) {
        if (aiGatewayService == null || aiProviderService == null || subject == null) {
            return false;
        }
        try {
            return aiProviderService.listEnabledModelOptions().stream()
                    .anyMatch(opt -> !"OFFLINE_MOCK".equalsIgnoreCase(opt.providerType()));
        } catch (Exception ex) {
            log.debug("Checking enabled LLM providers failed, falling back to deterministic NL-to-SQL: {}",
                    ex.getMessage());
            return false;
        }
    }

    String buildSqlGenerationSystemPrompt(Map<String, ChatBiPolicyEntity> authorizedPolicies) {
        StringBuilder schemaPrompt = new StringBuilder();
        schemaPrompt.append("You are BootFather Safe ChatBI SQL Generator. Generate ONE standard read-only SELECT SQL ")
                .append("(compatible with MySQL 8 and PostgreSQL 17) answering the user's question.\n")
                .append("Strict Security & Syntax Rules:\n")
                .append("1. Output ONLY one plain read-only SELECT statement: NO markdown code fences (```sql), ")
                .append("NO prose or explanation, NO trailing semicolon, NO SQL comments (-- or /* */ or #), ")
                .append("NO DML/DDL, and LIMIT <= 200.\n")
                .append("2. ONLY query tables listed under Authorized Tables below (strict whitelist). ")
                .append("NEVER reference or JOIN any table outside Authorized Tables; if a requested entity's table ")
                .append("is not listed, answer using the closest authorized table(s) below.\n")
                .append("3. ONLY reference columns permitted by each table's allowedColumns; NEVER reference ")
                .append("deniedColumns or sensitive encrypted columns; NEVER use SELECT * on restricted tables.\n")
                .append("CRITICAL Column Types & Enum Values:\n")
                .append("- status in bf_iam_department and bf_rag_knowledge_base (and bf_iam_user if authorized) ")
                .append("is VARCHAR storing 'ACTIVE' or 'DISABLED' — NEVER compare status to integer 1 or 0! ")
                .append("Filter active rows with status = 'ACTIVE'.\n")
                .append("- deleted (only on tables that include deleted in allowedColumns) is integer 0 for active ")
                .append("rows and 1 for deleted rows (filter active rows with deleted = 0).\n")
                .append("- bf_infra_job_execution.status is VARCHAR storing 'SUCCESS' or 'FAILED' (NOT 1/0), ")
                .append("and bf_infra_job_execution has NO deleted column.\n")
                .append("- bf_ai_usage_ledger has NO status column and NO deleted column.\n")
                .append("Authorized Tables:\n");
        for (Map.Entry<String, ChatBiPolicyEntity> entry : authorizedPolicies.entrySet()) {
            String normalizedTable = entry.getKey();
            ChatBiPolicyEntity p = entry.getValue();
            String deniedLabel = (p.getDeniedColumns() == null || p.getDeniedColumns().isBlank())
                    ? "none" : p.getDeniedColumns();
            schemaPrompt.append("- ").append(p.getTableName())
                    .append(" (alias=").append(p.getTableAlias())
                    .append(", allowedColumns=").append(p.getAllowedColumns())
                    .append(", deniedColumns=").append(deniedLabel)
                    .append("): ").append(p.getDescription()).append('\n');
            TableSchemaHint hint = resolveTableSchemaHint(normalizedTable);
            if (hint != null) {
                List<String> visibleColumnSpecs = new ArrayList<>();
                for (ColumnSchemaHint colHint : hint.columns()) {
                    if (isColumnPermittedByPolicy(p, colHint.name())) {
                        visibleColumnSpecs.add(colHint.name() + " " + colHint.typeSpec());
                    }
                }
                if (!visibleColumnSpecs.isEmpty()) {
                    schemaPrompt.append("  columnSchema: ")
                            .append(String.join(", ", visibleColumnSpecs)).append('\n');
                }
                schemaPrompt.append("  schemaNote: ").append(hint.tableNote()).append('\n');
            }
        }
        schemaPrompt.append("Output ONLY raw SQL without explanation.");
        return schemaPrompt.toString();
    }

    /**
     * 优先返回内置 5 张核心分析表的精确枚举语义；对用户在 {@code bf_chatbi_datasource_policy} 中新增的自定义业务表，
     * 动态回退到 JDBC {@link DatabaseMetaData#getColumns} 自省真实列结构（仍受策略白名单与敏感列黑名单过滤）。
     */
    TableSchemaHint resolveTableSchemaHint(String normalizedTable) {
        TableSchemaHint known = KNOWN_TABLE_SCHEMA_HINTS.get(normalizedTable);
        if (known != null) {
            return known;
        }
        DataSource dataSource = jdbcTemplate == null ? null : jdbcTemplate.getDataSource();
        if (dataSource == null || normalizedTable == null || normalizedTable.isBlank()) {
            return null;
        }
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            List<ColumnSchemaHint> columns = readJdbcColumns(meta, conn.getCatalog(), conn.getSchema(), normalizedTable);
            if (columns.isEmpty()) {
                columns = readJdbcColumns(meta, conn.getCatalog(), conn.getSchema(),
                        normalizedTable.toUpperCase(Locale.ROOT));
            }
            if (columns.isEmpty()) {
                return null;
            }
            return new TableSchemaHint(columns,
                    "Introspected dynamically via JDBC DatabaseMetaData; strictly follow column names and types.");
        } catch (Exception ex) {
            log.debug("JDBC metadata introspection skipped for table {}: {}", normalizedTable, ex.getMessage());
            return null;
        }
    }

    private List<ColumnSchemaHint> readJdbcColumns(DatabaseMetaData meta,
                                                   String catalog,
                                                   String schema,
                                                   String tableNamePattern) throws SQLException {
        List<ColumnSchemaHint> columns = new ArrayList<>();
        try (ResultSet rs = meta.getColumns(catalog, schema, tableNamePattern, null)) {
            while (rs.next()) {
                String colName = rs.getString("COLUMN_NAME");
                if (colName == null || colName.isBlank()) {
                    continue;
                }
                String typeName = rs.getString("TYPE_NAME");
                int colSize = rs.getInt("COLUMN_SIZE");
                String remarks = rs.getString("REMARKS");
                StringBuilder spec = new StringBuilder(typeName == null ? "UNKNOWN" : typeName.toUpperCase(Locale.ROOT));
                if (colSize > 0 && spec.indexOf("(") < 0 && !spec.toString().contains("TEXT")
                        && !spec.toString().contains("DATE") && !spec.toString().contains("TIME")) {
                    spec.append('(').append(colSize).append(')');
                }
                if (remarks != null && !remarks.isBlank()) {
                    spec.append(" /* ").append(truncate(remarks.replace('\n', ' ').trim(), 40)).append(" */");
                }
                columns.add(new ColumnSchemaHint(colName.toLowerCase(Locale.ROOT), spec.toString()));
            }
        }
        return columns;
    }

    private String tryGenerateSqlWithLlm(AuthSubject subject,
                                         String question,
                                         Map<String, ChatBiPolicyEntity> authorizedPolicies) {
        String schemaPrompt = buildSqlGenerationSystemPrompt(authorizedPolicies);
        try {
            AiGatewayService.AiChatReply reply = aiGatewayService.complete(subject,
                    new AiGatewayService.AiChatRequest(null, question, schemaPrompt, null, null, 0.0, 500));
            String extracted = extractSqlFromLlmOutput(reply == null ? null : reply.content());
            if (extracted == null || extracted.isBlank()) {
                return null;
            }
            // Pre-check candidate SQL; if LLM hallucinated an invalid table/syntax, fallback cleanly to deterministic SQL
            SqlValidationResult preview = astValidator.inspect(subject, extracted,
                    new ArrayList<>(authorizedPolicies.values()));
            if (!preview.safe()) {
                log.warn("LLM NL-to-SQL rejected by AST pre-check ({}), falling back to deterministic template",
                        preview.reason());
                return null;
            }
            // MySQL 对 VARCHAR status = 1 不会报错而是静默返回 0 行，PostgreSQL 则报类型错误；此处提前兜底降级
            if (hasInvalidNumericStatusPredicate(preview.normalizedSql(), preview.referencedTables())) {
                log.warn("LLM NL-to-SQL compared VARCHAR status column to integer 0/1, "
                        + "falling back to deterministic template");
                return null;
            }
            return extracted;
        } catch (Exception ex) {
            log.warn("LLM NL-to-SQL generation failed, falling back to deterministic template: {}", ex.getMessage());
            return null;
        }
    }

    /**
     * 清洗大模型输出的 SQL 文本：移除推理标签、Markdown 代码围栏、{@code SQL:} 前缀及末尾分号。
     * 仅剥离尾部连续分号，故意保留语句内部分号，确保多语句堆叠攻击仍由 {@link ChatBiSqlAstValidator} 拦截。
     */
    String extractSqlFromLlmOutput(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        String working = THINK_TAG_PATTERN.matcher(content).replaceAll("").trim();
        Matcher matcher = SQL_CODE_FENCE_PATTERN.matcher(working);
        if (matcher.find()) {
            working = matcher.group(1).trim();
        } else if (working.startsWith("```")) {
            working = LEADING_CODE_FENCE_PATTERN.matcher(working).replaceFirst("");
            if (working.endsWith("```")) {
                working = working.substring(0, working.length() - 3);
            }
            working = working.trim();
        }
        if (working.startsWith("`") && working.endsWith("`") && working.length() > 2) {
            working = working.substring(1, working.length() - 1).trim();
        }
        working = LEADING_SQL_LABEL_PATTERN.matcher(working).replaceFirst("").trim();
        while (working.endsWith(";")) {
            working = working.substring(0, working.length() - 1).trim();
        }
        return working.isBlank() ? null : working;
    }

    private ExecutionOutcome executeWithLlmFallback(AuthSubject subject,
                                                    String displayQuestion,
                                                    SqlValidationResult validated,
                                                    boolean generatedByLlm,
                                                    List<ChatBiPolicyEntity> enabledPolicies,
                                                    Map<String, ChatBiPolicyEntity> authorizedPolicies) {
        try {
            List<Map<String, Object>> rows = executeReadOnlyQuery(validated.normalizedSql());
            return new ExecutionOutcome(validated, rows);
        } catch (Exception ex) {
            if (!generatedByLlm) {
                throw ex;
            }
            // 仅自然语言问数的 LLM SQL 执行失败时降级至安全确定性模板；降级 SQL 仍须完整通过 AST 校验
            log.warn("LLM-generated SQL failed JDBC execution ({}), falling back to deterministic template",
                    ex.getMessage());
            String fallbackSql = generateDeterministicSql(displayQuestion, authorizedPolicies);
            SqlValidationResult fallbackValidated = astValidator.validateOrThrow(subject, fallbackSql, enabledPolicies);
            List<Map<String, Object>> fallbackRows = executeReadOnlyQuery(fallbackValidated.normalizedSql());
            return new ExecutionOutcome(fallbackValidated, fallbackRows);
        }
    }

    private boolean hasInvalidNumericStatusPredicate(String sql, List<String> referencedTables) {
        if (sql == null || sql.isBlank() || referencedTables == null || referencedTables.isEmpty()) {
            return false;
        }
        boolean usesVarcharStatusTable = referencedTables.stream()
                .map(t -> t == null ? "" : t.toLowerCase(Locale.ROOT))
                .anyMatch(VARCHAR_STATUS_TABLES::contains);
        return usesVarcharStatusTable && NUMERIC_STATUS_COMPARISON_PATTERN.matcher(sql).find();
    }

    private String buildActiveStatusWhereClause(ChatBiPolicyEntity policy, String tableAlias) {
        String predicates = buildActiveStatusPredicates(policy, tableAlias);
        return predicates.isEmpty() ? "" : " WHERE " + predicates;
    }

    private String buildActiveStatusPredicates(ChatBiPolicyEntity policy, String tableAlias) {
        String prefix = (tableAlias == null || tableAlias.isBlank()) ? "" : tableAlias + ".";
        List<String> predicates = new ArrayList<>();
        if (isColumnPermittedByPolicy(policy, "deleted")) {
            predicates.add(prefix + "deleted = 0");
        }
        if (isColumnPermittedByPolicy(policy, "status")) {
            predicates.add(prefix + "status = 'ACTIVE'");
        }
        return String.join(" AND ", predicates);
    }

    private boolean isColumnPermittedByPolicy(ChatBiPolicyEntity policy, String column) {
        if (policy == null || column == null || column.isBlank()) {
            return false;
        }
        String normalizedCol = column.trim().toLowerCase(Locale.ROOT);
        if (ChatBiSqlAstValidator.GLOBAL_SENSITIVE_COLUMNS.contains(normalizedCol)) {
            return false;
        }
        Set<String> denied = parseCsvColumns(policy.getDeniedColumns());
        if (denied.contains(normalizedCol)) {
            return false;
        }
        Set<String> allowed = parseCsvColumns(policy.getAllowedColumns());
        return allowed.isEmpty() || allowed.contains("*") || allowed.contains(normalizedCol);
    }

    private Set<String> parseCsvColumns(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of();
        }
        Set<String> cols = new LinkedHashSet<>();
        for (String token : csv.split("[,，\\s]+")) {
            String trimmed = token.trim().toLowerCase(Locale.ROOT);
            if (!trimmed.isEmpty()) {
                cols.add(trimmed);
            }
        }
        return cols;
    }

    private List<Map<String, Object>> executeReadOnlyQuery(String normalizedSql) {
        // 使用独立 JdbcTemplate 包装同一 DataSource，并在连接级启用 readOnly 纵深防御，避免修改全局单例 JdbcTemplate
        DataSource dataSource = jdbcTemplate.getDataSource();
        List<Map<String, Object>> rawRows;
        if (dataSource == null) {
            rawRows = jdbcTemplate.queryForList(normalizedSql);
        } else {
            JdbcTemplate boundedTemplate = new JdbcTemplate(dataSource);
            boundedTemplate.setMaxRows(ChatBiSqlAstValidator.MAX_ROW_LIMIT);
            boundedTemplate.setQueryTimeout(READ_ONLY_QUERY_TIMEOUT_SECONDS);
            rawRows = boundedTemplate.execute((java.sql.Connection conn) -> {
                boolean previousReadOnly = conn.isReadOnly();
                try {
                    try {
                        conn.setReadOnly(true);
                    } catch (java.sql.SQLException ignored) {
                        // 部分 JDBC 驱动在事务内不支持动态切换 readOnly，继续依赖 AST 只读门禁兜底
                    }
                    try (java.sql.Statement stmt = conn.createStatement()) {
                        stmt.setMaxRows(ChatBiSqlAstValidator.MAX_ROW_LIMIT);
                        stmt.setQueryTimeout(READ_ONLY_QUERY_TIMEOUT_SECONDS);
                        try (java.sql.ResultSet rs = stmt.executeQuery(normalizedSql)) {
                            org.springframework.jdbc.core.ColumnMapRowMapper mapper =
                                    new org.springframework.jdbc.core.ColumnMapRowMapper();
                            List<Map<String, Object>> rows = new ArrayList<>();
                            int rowNum = 0;
                            while (rs.next()) {
                                rows.add(mapper.mapRow(rs, rowNum++));
                            }
                            return rows;
                        }
                    }
                } finally {
                    try {
                        conn.setReadOnly(previousReadOnly);
                    } catch (java.sql.SQLException ignored) {
                        // 忽略连接池回收前的恢复异常
                    }
                }
            });
        }
        return normalizeResultRows(rawRows);
    }

    /**
     * 将 JDBC 驱动返回的 {@link java.sql.Date} / {@link java.sql.Timestamp} 规整为本地可读日期字符串，
     * 防止 Jackson 按 UTC 序列化导致结构化表格出现 -8 小时偏移（例如 2026-12-04 变成 2026-12-03T16:00:00.000Z）。
     */
    private List<Map<String, Object>> normalizeResultRows(List<Map<String, Object>> rawRows) {
        if (rawRows == null || rawRows.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> normalized = new ArrayList<>(rawRows.size());
        for (Map<String, Object> row : rawRows) {
            Map<String, Object> copy = new LinkedHashMap<>(row.size());
            for (Map.Entry<String, Object> entry : row.entrySet()) {
                copy.put(entry.getKey(), normalizeCellValue(entry.getValue()));
            }
            normalized.add(copy);
        }
        return normalized;
    }

    private Object normalizeCellValue(Object value) {
        if (value instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate().toString();
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toLocalDateTime().withNano(0).toString().replace('T', ' ');
        }
        return value;
    }

    private List<String> extractColumns(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        return new ArrayList<>(rows.get(0).keySet());
    }

    private String resolveChartType(String requestedChartType, String question, List<String> columns) {
        if (requestedChartType != null && !requestedChartType.isBlank()) {
            String normalized = requestedChartType.trim().toLowerCase(Locale.ROOT);
            if (SUPPORTED_CHART_TYPES.contains(normalized)) {
                return normalized;
            }
        }
        String lowerQ = question == null ? "" : question.toLowerCase(Locale.ROOT);
        if (containsAny(lowerQ, "占比", "比例", "分布", "饼图", "pie", "ratio", "share", "proportion")) {
            return "pie";
        }
        if (containsAny(lowerQ, "趋势", "变化", "折线", "按天", "按月", "trend", "line", "daily", "monthly")) {
            return "line";
        }
        if (columns != null && !columns.isEmpty()) {
            String firstCol = columns.get(0).toLowerCase(Locale.ROOT);
            if (firstCol.contains("date") || firstCol.contains("time") || firstCol.contains("day")
                    || firstCol.contains("month")) {
                return "line";
            }
        }
        return "bar";
    }

    private List<String> detectNumericColumns(List<String> columns, List<Map<String, Object>> rows) {
        List<String> numericCols = new ArrayList<>();
        for (int i = 1; i < columns.size(); i++) {
            String col = columns.get(i);
            for (Map<String, Object> row : rows) {
                Object val = row.get(col);
                if (val != null) {
                    if (val instanceof Number) {
                        numericCols.add(col);
                    }
                    break;
                }
            }
        }
        return numericCols;
    }

    private String buildInsightSummary(String question, List<String> columns, List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return "查询已完成，共返回 0 条记录（Query returned 0 rows for \"" + truncate(question, 60) + "\"）。";
        }
        List<String> numericCols = detectNumericColumns(columns, rows);
        if (numericCols.isEmpty()) {
            return "查询成功，共返回 " + rows.size() + " 条记录（Returned " + rows.size() + " rows）。";
        }
        String categoryCol = columns.get(0);
        String metricCol = numericCols.get(0);
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal maxVal = null;
        String topCategory = "";
        for (Map<String, Object> row : rows) {
            BigDecimal v = toBigDecimal(row.get(metricCol));
            total = total.add(v);
            if (maxVal == null || v.compareTo(maxVal) > 0) {
                maxVal = v;
                topCategory = formatCategoryLabel(row.get(categoryCol));
            }
        }
        return "共分析 " + rows.size() + " 组数据，核心指标 " + metricCol + " 合计 "
                + total.stripTrailingZeros().toPlainString() + "，其中「" + topCategory + "」居首（"
                + (maxVal == null ? "0" : maxVal.stripTrailingZeros().toPlainString())
                + "）。/ Analyzed " + rows.size() + " groups; top entry is " + topCategory + ".";
    }

    private Long appendQueryLog(AuthSubject subject,
                                String question,
                                String sql,
                                String status,
                                int rowCount,
                                long latencyMs,
                                String errorMessage) {
        ChatBiQueryLogEntity entity = new ChatBiQueryLogEntity();
        entity.setTenantId(resolveTenantId(subject));
        entity.setUserId(subject == null ? null : subject.userId());
        entity.setUsername(subject == null || subject.username() == null ? "anonymous" : subject.username());
        entity.setQuestion(truncate(question, 500));
        entity.setGeneratedSql(truncate(sql, 4000));
        entity.setStatus(status);
        entity.setRowCount(rowCount);
        entity.setLatencyMs(latencyMs);
        entity.setErrorMessage(truncate(errorMessage, 1000));
        entity.setCreatedAt(LocalDateTime.now());
        queryLogMapper.insert(entity);
        return entity.getId();
    }

    private ChatBiPolicyEntity requirePolicy(Long id) {
        ChatBiPolicyEntity entity = policyMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "ChatBI 数据源策略不存在: " + id);
        }
        return entity;
    }

    private void assertTableAllowedForCurrentTenant(String normalizedTableName) {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId != null && tenantId != 0L
                && (NON_PLATFORM_RESTRICTED_TABLES.contains(normalizedTableName)
                || astValidator.isTenantIgnoredTable(normalizedTableName))) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "非平台租户禁止配置全局共享表或敏感配置表的 ChatBI 查询策略: " + normalizedTableName);
        }
    }

    private int validateOptionalMaxRows(Integer maxRows) {
        if (maxRows == null) {
            return ChatBiSqlAstValidator.MAX_ROW_LIMIT;
        }
        if (maxRows < 1 || maxRows > ChatBiSqlAstValidator.MAX_ROW_LIMIT) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "maxRows 必须在 1 到 " + ChatBiSqlAstValidator.MAX_ROW_LIMIT + " 之间");
        }
        return maxRows;
    }

    private String resolveEffectiveDescription(String description, String remark) {
        if (description != null && !description.isBlank()) {
            return description.trim();
        }
        if (remark != null && !remark.isBlank()) {
            return remark.trim();
        }
        if (description != null) {
            return description.trim();
        }
        if (remark != null) {
            return remark.trim();
        }
        return null;
    }

    private ChatBiPolicyView toPolicyView(ChatBiPolicyEntity entity) {
        return toPolicyView(entity, ChatBiSqlAstValidator.MAX_ROW_LIMIT);
    }

    private ChatBiPolicyView toPolicyView(ChatBiPolicyEntity entity, int maxRows) {
        return new ChatBiPolicyView(
                entity.getId(),
                entity.getTableName(),
                entity.getTableAlias(),
                entity.getTableAlias(),
                entity.getAllowedRoles(),
                entity.getAllowedColumns(),
                entity.getDeniedColumns(),
                entity.getDescription(),
                entity.getDescription(),
                maxRows,
                entity.getEnabled() != null && entity.getEnabled() == 1,
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private ChatBiQueryLogView toLogView(ChatBiQueryLogEntity entity) {
        return new ChatBiQueryLogView(
                entity.getId(),
                entity.getUserId(),
                entity.getUsername(),
                entity.getQuestion(),
                entity.getGeneratedSql(),
                entity.getGeneratedSql(),
                entity.getStatus(),
                !"BLOCKED".equalsIgnoreCase(entity.getStatus()),
                entity.getRowCount() == null ? 0 : entity.getRowCount(),
                entity.getLatencyMs() == null ? 0L : entity.getLatencyMs(),
                entity.getErrorMessage(),
                entity.getCreatedAt()
        );
    }

    private String normalizeValidTableName(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "tableName 不能为空");
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (!SAFE_TABLE_NAME_PATTERN.matcher(normalized).matches()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "非法的数据表名格式: " + raw);
        }
        return normalized;
    }

    private String normalizeCsvDefault(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return raw.trim();
    }

    private String formatCategoryLabel(Object value) {
        return value == null ? "(空)" : String.valueOf(value);
    }

    private Number toNumberOrZero(Object value) {
        if (value instanceof Number number) {
            return number;
        }
        if (value == null) {
            return 0;
        }
        try {
            return new BigDecimal(String.valueOf(value).trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private BigDecimal toBigDecimal(Object value) {
        if (value instanceof BigDecimal bd) {
            return bd;
        }
        if (value instanceof Number number) {
            return BigDecimal.valueOf(number.doubleValue());
        }
        if (value == null) {
            return BigDecimal.ZERO;
        }
        try {
            return new BigDecimal(String.valueOf(value).trim());
        } catch (NumberFormatException ignored) {
            return BigDecimal.ZERO;
        }
    }

    private boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private Long resolveTenantId(AuthSubject subject) {
        Long explicit = TenantContext.getExplicitTenantId();
        if (explicit != null) {
            return explicit;
        }
        return subject == null || subject.tenantId() == null ? 0L : subject.tenantId();
    }

    private long elapsedMs(long startNanos) {
        return Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    private record ColumnSchemaHint(String name, String typeSpec) {
    }

    private record TableSchemaHint(List<ColumnSchemaHint> columns, String tableNote) {
    }

    private record ExecutionOutcome(SqlValidationResult validated, List<Map<String, Object>> rows) {
    }
}
