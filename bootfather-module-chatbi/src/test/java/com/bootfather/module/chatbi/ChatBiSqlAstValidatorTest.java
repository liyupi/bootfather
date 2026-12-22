package com.bootfather.module.chatbi;

import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.tenant.config.TenantProperties;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.module.chatbi.domain.ChatBiPolicyEntity;
import com.bootfather.module.chatbi.model.SqlValidationResult;
import com.bootfather.module.chatbi.security.ChatBiSqlAstValidator;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ChatBI JSqlParser 5.4 AST 只读安全门禁穷举单元测试。
 *
 * <p>覆盖 DML/DDL、堆叠多语句、注释注水、越权 JOIN/UNION/子查询/CTE、敏感列探测、
 * 写操作 CTE、SELECT INTO、锁表子句、SELECT * 展开风险与行数上限截断等核心攻防场景。</p>
 */
class ChatBiSqlAstValidatorTest {

    private ChatBiSqlAstValidator validator;
    private AuthSubject staffSubject;
    private List<ChatBiPolicyEntity> policies;

    @BeforeEach
    void setUp() {
        validator = new ChatBiSqlAstValidator();
        staffSubject = new AuthSubject(
                402L,
                "fin_staff",
                "财务合规专员",
                0L,
                102L,
                Set.of(102L),
                List.of("STAFF_MEMBER"),
                List.of("plugin:chatbi:read"),
                DataScopeLevel.SELF_ONLY,
                "WEB"
        );

        ChatBiPolicyEntity ledgerPolicy = policy(
                "bf_ai_usage_ledger",
                "AI Token 用量账本",
                "*",
                "*",
                "",
                1
        );
        ChatBiPolicyEntity deptPolicy = policy(
                "bf_iam_department",
                "组织部门表",
                "*",
                "id,dept_code,dept_name,sort_order,status,deleted",
                "",
                1
        );
        ChatBiPolicyEntity userPolicy = policy(
                "bf_iam_user",
                "用户基础表",
                "*",
                "id,username,display_name,department_id,status,deleted",
                "password_hash,phone_encrypted",
                1
        );
        ChatBiPolicyEntity adminOnlyPolicy = policy(
                "bf_infra_job_execution",
                "任务执行日志",
                "DEPT_MANAGER",
                "*",
                "",
                1
        );
        policies = List.of(ledgerPolicy, deptPolicy, userPolicy, adminOnlyPolicy);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @ParameterizedTest(name = "Reject unsafe DML/DDL/injection SQL: {0}")
    @ValueSource(strings = {
            "",
            "   ",
            "UPDATE bf_iam_user SET status = 'DISABLED' WHERE id = 400",
            "DELETE FROM bf_ai_usage_ledger WHERE id = 1",
            "DROP TABLE bf_iam_user",
            "INSERT INTO bf_ai_usage_ledger (id, user_id, department_id, provider_code, model_name, usage_date) "
                    + "VALUES (1, 1, 1, 'x', 'y', '2026-01-01')",
            "TRUNCATE TABLE bf_ai_usage_ledger",
            "ALTER TABLE bf_iam_user ADD COLUMN hacked VARCHAR(32)",
            "CREATE TABLE bf_evil (id BIGINT)",
            "SELECT model_name FROM bf_ai_usage_ledger; DROP TABLE bf_iam_user",
            "SELECT 1; DELETE FROM bf_iam_user",
            "SELECT model_name FROM bf_ai_usage_ledger -- comment bypass",
            "SELECT /* inline comment */ model_name FROM bf_ai_usage_ledger",
            "SELECT model_name INTO bf_evil_copy FROM bf_ai_usage_ledger",
            "SELECT model_name FROM bf_ai_usage_ledger FOR UPDATE",
            "SELECT model_name FROM bf_ai_usage_ledger LOCK IN SHARE MODE",
            "SELECT model_name FROM bf_ai_usage_ledger FOR SHARE"
    })
    void shouldRejectNonReadOnlyDmlDdlCommentsAndLocking(String sql) {
        assertUnsafe(sql);
    }

    @Test
    @DisplayName("Reject unauthorized table in JOIN")
    void shouldRejectUnauthorizedTableInJoin() {
        String sql = "SELECT u.username, r.role_name FROM bf_iam_user u "
                + "JOIN bf_iam_role r ON r.id = u.id";
        assertUnsafe(sql);
    }

    @Test
    @DisplayName("Reject unauthorized table in UNION SELECT")
    void shouldRejectUnauthorizedTableInUnion() {
        String sql = "SELECT username FROM bf_iam_user "
                + "UNION SELECT api_key_encrypted FROM bf_ai_provider";
        assertUnsafe(sql);
    }

    @Test
    @DisplayName("Reject unauthorized table in WHERE subquery")
    void shouldRejectUnauthorizedTableInSubquery() {
        String sql = "SELECT username FROM bf_iam_user "
                + "WHERE id IN (SELECT id FROM bf_ai_provider)";
        assertUnsafe(sql);
    }

    @Test
    @DisplayName("Reject unauthorized table hidden inside CTE")
    void shouldRejectUnauthorizedTableInCte() {
        String sql = "WITH secret AS (SELECT id FROM bf_ai_provider) "
                + "SELECT id FROM secret";
        assertUnsafe(sql);
    }

    @Test
    @DisplayName("Reject role-restricted table when current user lacks required role")
    void shouldRejectRoleRestrictedTableForStaff() {
        String sql = "SELECT status, COUNT(*) AS cnt FROM bf_infra_job_execution GROUP BY status";
        assertUnsafe(sql);
    }

    @Test
    @DisplayName("Reject sensitive column password_hash in SELECT and WHERE")
    void shouldRejectSensitiveColumnPasswordHash() {
        assertUnsafe("SELECT username, password_hash FROM bf_iam_user");
        assertUnsafe("SELECT u.username FROM bf_iam_user u WHERE u.password_hash LIKE 'a%'");
        assertUnsafe("SELECT username FROM bf_iam_user ORDER BY phone_encrypted DESC");
    }

    @Test
    @DisplayName("Reject SELECT * on table with denied columns or explicit column whitelist")
    void shouldRejectSelectStarOnRestrictedTable() {
        assertUnsafe("SELECT * FROM bf_iam_user");
        assertUnsafe("SELECT u.* FROM bf_iam_user u");
    }

    @Test
    @DisplayName("Reject dangerous DB functions such as SLEEP / PG_SLEEP")
    void shouldRejectDangerousFunctions() {
        assertUnsafe("SELECT SLEEP(5), model_name FROM bf_ai_usage_ledger");
        assertUnsafe("SELECT PG_SLEEP(5), model_name FROM bf_ai_usage_ledger");
    }

    @Test
    @DisplayName("Accept valid authorized SELECT with GROUP BY and enforce LIMIT <= 200")
    void shouldAcceptValidAuthorizedGroupByAndEnforceLimit() {
        String sql = "SELECT model_name, SUM(total_tokens) AS total_used, COUNT(*) AS call_count "
                + "FROM bf_ai_usage_ledger "
                + "GROUP BY model_name "
                + "ORDER BY total_used DESC";

        SqlValidationResult result = validator.validateOrThrow(staffSubject, sql, policies);

        assertThat(result.safe()).isTrue();
        assertThat(result.referencedTables()).containsExactly("bf_ai_usage_ledger");
        assertThat(result.normalizedSql().toUpperCase()).contains("LIMIT 200");
    }

    @Test
    @DisplayName("Clamp excessive LIMIT 99999 down to LIMIT 200 while preserving safe smaller LIMIT 15")
    void shouldClampExcessiveLimitAndPreserveSmallLimit() {
        SqlValidationResult clamped = validator.validateOrThrow(
                staffSubject,
                "SELECT model_name, total_tokens FROM bf_ai_usage_ledger LIMIT 99999",
                policies
        );
        assertThat(clamped.normalizedSql().toUpperCase()).contains("LIMIT 200");

        SqlValidationResult preserved = validator.validateOrThrow(
                staffSubject,
                "SELECT model_name, total_tokens FROM bf_ai_usage_ledger LIMIT 15",
                policies
        );
        assertThat(preserved.normalizedSql().toUpperCase()).contains("LIMIT 15");
    }

    @Test
    @DisplayName("Accept valid authorized JOIN and CTE over whitelisted non-sensitive columns")
    void shouldAcceptValidAuthorizedJoinAndCte() {
        String joinSql = "SELECT d.dept_name, COUNT(u.id) AS user_count "
                + "FROM bf_iam_department d "
                + "LEFT JOIN bf_iam_user u ON u.department_id = d.id AND u.deleted = 0 "
                + "WHERE d.deleted = 0 GROUP BY d.dept_name ORDER BY user_count DESC LIMIT 50";
        SqlValidationResult joinRes = validator.validateOrThrow(staffSubject, joinSql, policies);
        assertThat(joinRes.safe()).isTrue();
        assertThat(joinRes.referencedTables()).containsExactlyInAnyOrder("bf_iam_department", "bf_iam_user");

        String cteSql = "WITH usage_agg AS ("
                + "SELECT model_name, SUM(total_tokens) AS total_tokens "
                + "FROM bf_ai_usage_ledger GROUP BY model_name"
                + ") SELECT model_name, total_tokens FROM usage_agg ORDER BY total_tokens DESC";
        SqlValidationResult cteRes = validator.validateOrThrow(staffSubject, cteSql, policies);
        assertThat(cteRes.safe()).isTrue();
        assertThat(cteRes.referencedTables()).containsExactly("bf_ai_usage_ledger");
    }

    @Test
    @DisplayName("Rewrite simple SELECT, aliased JOIN, subquery, and UNION to forcibly inject tenant_id = 1001")
    void shouldRewriteAstToInjectActiveTenantIdAcrossSimpleJoinSubqueryAndUnion() {
        TenantProperties tenantProps = new TenantProperties();
        tenantProps.setEnabled(true);
        ChatBiSqlAstValidator tenantValidator = new ChatBiSqlAstValidator(tenantProps);

        TenantContext.runAsTenant(1001L, () -> {
            // 1. Simple SELECT with OR predicate (must wrap OR in parens so tenant_id cannot be bypassed)
            SqlValidationResult simple = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT model_name, total_tokens FROM bf_ai_usage_ledger WHERE total_tokens > 10 OR model_name = 'x'",
                    policies
            );
            assertThat(simple.normalizedSql())
                    .contains("(total_tokens > 10 OR model_name = 'x') AND bf_ai_usage_ledger.tenant_id = 1001");

            // 2. Aliased INNER JOIN + aliased LEFT JOIN
            SqlValidationResult innerJoin = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT d.dept_name, u.username FROM bf_iam_department d "
                            + "JOIN bf_iam_user u ON u.department_id = d.id",
                    policies
            );
            assertThat(innerJoin.normalizedSql())
                    .contains("d.tenant_id = 1001")
                    .contains("u.tenant_id = 1001");

            SqlValidationResult leftJoin = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT d.dept_name, COUNT(u.id) AS cnt FROM bf_iam_department d "
                            + "LEFT JOIN bf_iam_user u ON u.department_id = d.id "
                            + "WHERE d.deleted = 0 GROUP BY d.dept_name",
                    policies
            );
            assertThat(leftJoin.normalizedSql())
                    .contains("u.tenant_id = 1001")
                    .contains("d.tenant_id = 1001");

            // 3. Nested WHERE subquery AND FROM derived subquery
            SqlValidationResult whereSubquery = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT username FROM bf_iam_user "
                            + "WHERE department_id IN (SELECT id FROM bf_iam_department WHERE status = 'ACTIVE')",
                    policies
            );
            assertThat(whereSubquery.normalizedSql())
                    .contains("bf_iam_department.tenant_id = 1001")
                    .contains("bf_iam_user.tenant_id = 1001");

            // 4. UNION branches must ALL be rewritten
            SqlValidationResult unionRes = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT dept_name FROM bf_iam_department UNION SELECT username FROM bf_iam_user",
                    policies
            );
            assertThat(unionRes.normalizedSql())
                    .contains("bf_iam_department.tenant_id = 1001")
                    .contains("bf_iam_user.tenant_id = 1001");
        });
    }

    @Test
    @DisplayName("Skip ignored shared tables and fail-closed with AUTH_FORBIDDEN on LEFT JOIN USING")
    void shouldSkipIgnoredTablesAndFailClosedOnUnsafeOuterJoin() {
        TenantProperties tenantProps = new TenantProperties();
        tenantProps.setEnabled(true);
        ChatBiSqlAstValidator tenantValidator = new ChatBiSqlAstValidator(tenantProps);

        ChatBiPolicyEntity sharedPolicy = policy("bf_tenant_account", "租户表", "*", "id,tenant_code,status", "", 1);
        List<ChatBiPolicyEntity> extendedPolicies = List.of(
                policies.get(0), policies.get(1), policies.get(2), sharedPolicy);

        TenantContext.runAsTenant(1001L, () -> {
            SqlValidationResult ignoredRes = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT tenant_code, status FROM bf_tenant_account",
                    extendedPolicies
            );
            assertThat(ignoredRes.normalizedSql()).doesNotContain("tenant_id = 1001");

            assertThatThrownBy(() -> tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT d.dept_name, u.username FROM bf_iam_department d LEFT JOIN bf_iam_user u USING (id)",
                    extendedPolicies
            ))
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
        });
    }

    @Test
    @DisplayName("P0-6: Block correlated subquery outer-alias bypass, unresolvable alias, wildcard-JOIN unqualified col, and non-platform SUPER_ADMIN")
    void p0HardeningBlocksCorrelatedSubqueryWildcardJoinAndTenantSuperAdminBypass() {
        // 1. Correlated subquery referencing outer alias disallowed column (email is not in bf_iam_user allowedColumns)
        assertUnsafe("SELECT u.username FROM bf_iam_user u "
                + "WHERE EXISTS (SELECT 1 FROM bf_iam_department d WHERE u.email = d.dept_name)");

        // 2. Unresolvable qualified alias MUST fail closed
        assertUnsafe("SELECT ghost.secret_col FROM bf_iam_department d");

        // 3. Multi-table JOIN combining wildcard table (bf_ai_usage_ledger: '*') and restricted table (bf_iam_user)
        // MUST reject unqualified column to prevent wildcard-table bypass
        assertUnsafe("SELECT email FROM bf_ai_usage_ledger "
                + "JOIN bf_iam_user ON bf_iam_user.id = bf_ai_usage_ledger.user_id");

        // 4. Expanded global sensitive columns (secret_key_enc, access_key, private_key, webhook_secret)
        assertUnsafe("SELECT secret_key_enc FROM bf_ai_usage_ledger");
        assertUnsafe("SELECT access_key FROM bf_ai_usage_ledger");
        assertUnsafe("SELECT private_key FROM bf_ai_usage_ledger");
        assertUnsafe("SELECT webhook_secret FROM bf_ai_usage_ledger");

        // 5. Non-platform tenant (tenantId = 1001) carrying SUPER_ADMIN role MUST NOT bypass DEPT_MANAGER-only policy
        AuthSubject tenantSuperAdmin = new AuthSubject(
                901L, "tenant_sa", "租户超管", 1001L, 200L,
                Set.of(200L), List.of("SUPER_ADMIN"), List.of("plugin:chatbi:read"),
                DataScopeLevel.ALL, "WEB"
        );
        assertThatThrownBy(() -> validator.validateOrThrow(
                tenantSuperAdmin,
                "SELECT status, COUNT(*) AS cnt FROM bf_infra_job_execution GROUP BY status",
                policies
        ))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AI_CHATBI_UNSAFE_SQL));

        // 6. PostgreSQL FETCH FIRST N ROWS ONLY must NOT append duplicate LIMIT 200, and clamps excessive rows
        SqlValidationResult pgFetchSmall = validator.validateOrThrow(
                staffSubject,
                "SELECT model_name, total_tokens FROM bf_ai_usage_ledger FETCH FIRST 10 ROWS ONLY",
                policies
        );
        assertThat(pgFetchSmall.normalizedSql().toUpperCase())
                .contains("FETCH FIRST 10 ROWS ONLY")
                .doesNotContain("LIMIT 200");

        SqlValidationResult pgFetchHuge = validator.validateOrThrow(
                staffSubject,
                "SELECT model_name, total_tokens FROM bf_ai_usage_ledger FETCH FIRST 9999 ROWS ONLY",
                policies
        );
        assertThat(pgFetchHuge.normalizedSql().toUpperCase())
                .contains("200")
                .doesNotContain("LIMIT 200");
    }

    @Test
    @DisplayName("v1.2.2 hardening: blocks CTE alias shadowing physical table, SELECT * on physical tables, and schema-qualified/XML PG functions")
    void v122BlocksCteShadowingSelectStarAndDangerousPgFunctions() {
        // 1. CTE name shadowing physical table alias to bypass column check
        assertUnsafe("WITH u AS (SELECT 1 AS id) SELECT u.password_hash FROM bf_iam_user u");
        assertUnsafe("WITH u AS (SELECT 1 AS id) SELECT u.email FROM bf_iam_user u");

        // 2. SELECT * on physical table rejected even when allowedColumns is '*'
        assertUnsafe("SELECT * FROM bf_ai_usage_ledger");
        assertUnsafe("SELECT l.* FROM bf_ai_usage_ledger l");

        // 3. Schema-qualified function & PostgreSQL table_to_xml / query_to_xml_and_xmlschema blocked
        assertUnsafe("SELECT pg_catalog.pg_sleep(5), model_name FROM bf_ai_usage_ledger");
        assertUnsafe("SELECT table_to_xml('bf_iam_user', true, false, '') FROM bf_ai_usage_ledger");
        assertUnsafe("SELECT query_to_xml_and_xmlschema('SELECT 1', true, false, '') FROM bf_ai_usage_ledger");
        assertUnsafe("SELECT lo_import('/etc/passwd') FROM bf_ai_usage_ledger");
    }

    @Test
    @DisplayName("v1.2.4 hardening: blocks WINDOW / DISTINCT ON / OFFSET bypasses, SELECT alias shadowing, and single-tenant TableFunction")
    void v124BlocksWindowDistinctOnOffsetAliasShadowingAndTableFunction() {
        // 1. Named WINDOW clause sensitive column & forbidden function bypass
        assertUnsafe("SELECT username, COUNT(*) OVER w AS c FROM bf_iam_user "
                + "WINDOW w AS (PARTITION BY CASE WHEN (SELECT password_hash FROM bf_iam_user LIMIT 1) LIKE '$2a$%' "
                + "THEN 1 ELSE id END)");
        assertUnsafe("SELECT model_name, COUNT(*) OVER w AS c FROM bf_ai_usage_ledger "
                + "WINDOW w AS (ORDER BY sleep(5))");

        // 2. PostgreSQL DISTINCT ON sensitive column & XML function bypass
        assertUnsafe("SELECT DISTINCT ON (CASE WHEN (SELECT password_hash FROM bf_iam_user LIMIT 1) LIKE '$2a$%' "
                + "THEN 1 ELSE id END) username FROM bf_iam_user");
        assertUnsafe("SELECT DISTINCT ON (table_to_xml('bf_iam_user', true, false, '')) username FROM bf_iam_user");

        // 3. Expression-based OFFSET subquery sensitive column bypass
        assertUnsafe("SELECT username FROM bf_iam_user LIMIT 10 "
                + "OFFSET (SELECT CASE WHEN (SELECT password_hash FROM bf_iam_user LIMIT 1) LIKE '$2a$%' THEN 1 ELSE 0 END)");

        // 4. SELECT alias shadowing physical non-whitelisted column `email` in HAVING / ORDER BY / GROUP BY
        assertUnsafe("SELECT username, 'x' AS email FROM bf_iam_user GROUP BY username HAVING MAX(email) LIKE 'ceo%'");
        assertUnsafe("SELECT username, 'x' AS email FROM bf_iam_user ORDER BY CONCAT(email, '')");
        assertUnsafe("SELECT username, 'x' AS email FROM bf_iam_user GROUP BY username, email");
        assertUnsafe("SELECT username, 'x' AS email FROM bf_iam_user GROUP BY username HAVING email LIKE 'ceo%'");

        // Valid standard-SQL aggregate HAVING + bare alias in ORDER BY must remain accepted (MySQL 8 + PG 17 safe)
        SqlValidationResult validAgg = validator.validateOrThrow(
                staffSubject,
                "SELECT model_name, SUM(total_tokens) AS total_used FROM bf_ai_usage_ledger "
                        + "GROUP BY model_name HAVING SUM(total_tokens) > 10 ORDER BY total_used DESC",
                policies
        );
        assertThat(validAgg.safe()).isTrue();

        // 4b. HAVING aggregate alias shadowing on PG (physical column binding) MUST be blocked on whitelisted tables
        assertUnsafe("SELECT id, COUNT(id) AS hidden_col FROM bf_iam_department "
                + "GROUP BY id HAVING hidden_col LIKE 'a%'");
        assertUnsafe("SELECT id, COUNT(id) AS email FROM bf_iam_user GROUP BY id HAVING email LIKE '%@%'");

        // 4c. ParenthesedFromItem nested JOIN ON/USING must validate columns & forbidden functions
        assertUnsafe("SELECT d.dept_name FROM (bf_iam_user u JOIN bf_iam_department d "
                + "ON d.id = u.department_id AND u.email LIKE '%@%')");
        assertUnsafe("SELECT d.dept_name FROM (bf_iam_user u JOIN bf_iam_department d "
                + "ON d.id = u.department_id AND SLEEP(5) = 0)");

        // 4d. PostgreSQL whole-row table/alias reference (even on allowed_columns='*') MUST be blocked
        ChatBiPolicyEntity wildcardUserPolicy = policy(
                "bf_iam_user", "用户表", "STAFF_MEMBER", "*", "email,password_hash", 1);
        List<ChatBiPolicyEntity> wildcardPolicies = List.of(wildcardUserPolicy);
        assertThatThrownBy(() -> validator.validateOrThrow(
                staffSubject, "SELECT u FROM bf_iam_user u", wildcardPolicies))
                .isInstanceOf(BootFatherException.class);
        assertThatThrownBy(() -> validator.validateOrThrow(
                staffSubject, "SELECT row_to_json(u) FROM bf_iam_user u", wildcardPolicies))
                .isInstanceOf(BootFatherException.class);
        assertThatThrownBy(() -> validator.validateOrThrow(
                staffSubject, "SELECT to_jsonb(bf_iam_user) FROM bf_iam_user", wildcardPolicies))
                .isInstanceOf(BootFatherException.class);

        // 5. Subqueries inside WINDOW / DISTINCT ON / OFFSET must also receive tenant_id isolation rewrite
        TenantProperties tenantProps = new TenantProperties();
        tenantProps.setEnabled(true);
        ChatBiSqlAstValidator tenantValidator = new ChatBiSqlAstValidator(tenantProps);
        TenantContext.runAsTenant(1001L, () -> {
            SqlValidationResult winRes = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT username, COUNT(*) OVER w AS c FROM bf_iam_user "
                            + "WINDOW w AS (PARTITION BY (SELECT id FROM bf_iam_department LIMIT 1))",
                    policies
            );
            assertThat(winRes.normalizedSql())
                    .contains("bf_iam_department.tenant_id = 1001")
                    .contains("bf_iam_user.tenant_id = 1001");

            SqlValidationResult offRes = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT username FROM bf_iam_user LIMIT 10 "
                            + "OFFSET (SELECT COUNT(id) FROM bf_iam_department)",
                    policies
            );
            assertThat(offRes.normalizedSql())
                    .contains("bf_iam_department.tenant_id = 1001")
                    .contains("bf_iam_user.tenant_id = 1001");
        });

        // 6. Single-tenant mode (tenant.enabled=false) must still fail-closed on TableFunction in FROM
        TenantProperties disabledTenantProps = new TenantProperties();
        disabledTenantProps.setEnabled(false);
        ChatBiSqlAstValidator singleTenantValidator = new ChatBiSqlAstValidator(disabledTenantProps);
        assertThatThrownBy(() -> singleTenantValidator.validateOrThrow(
                staffSubject,
                "SELECT username FROM bf_iam_user, pg_read_file('/etc/passwd') f",
                policies
        ))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AI_CHATBI_UNSAFE_SQL));
    }

    @Test
    @DisplayName("Pass 3 hardening: blocks named-param functions, ANY subqueries, ROW(u.*), correlated unqualified cols, NATURAL JOIN, START WITH, and user vars")
    void pass3HardeningBlocksNamedParamsAnySubqueryNestedWildcardAndNaturalJoin() {
        // 1. Named parameters in SUBSTRING(col FROM 1 FOR 10) must be validated & tenant-rewritten
        assertUnsafe("SELECT SUBSTRING(password_hash FROM 1 FOR 10) FROM bf_iam_user");
        assertUnsafe("SELECT SUBSTRING(email FROM 1 FOR 10) FROM bf_iam_user");
        assertUnsafe("SELECT SUBSTRING(username FROM (SELECT CASE WHEN password_hash LIKE 'a%' THEN 1 ELSE 2 END) FOR 5) FROM bf_iam_user");

        // 2. ANY / SOME / ALL subquery comparison must validate columns & receive tenant rewrite
        assertUnsafe("SELECT username FROM bf_iam_user WHERE id = ANY (SELECT id FROM bf_iam_user WHERE password_hash LIKE '$2a$%')");

        TenantProperties tenantProps = new TenantProperties();
        tenantProps.setEnabled(true);
        ChatBiSqlAstValidator tenantValidator = new ChatBiSqlAstValidator(tenantProps);
        TenantContext.runAsTenant(2026L, () -> {
            SqlValidationResult anyRes = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT username FROM bf_iam_user WHERE department_id = ANY (SELECT id FROM bf_iam_department)",
                    policies
            );
            assertThat(anyRes.normalizedSql())
                    .contains("bf_iam_department.tenant_id = 2026")
                    .contains("bf_iam_user.tenant_id = 2026");

            SqlValidationResult namedParamRes = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT SUBSTRING(username FROM (SELECT COUNT(id) FROM bf_iam_department) FOR 5) FROM bf_iam_user",
                    policies
            );
            assertThat(namedParamRes.normalizedSql())
                    .contains("bf_iam_department.tenant_id = 2026")
                    .contains("bf_iam_user.tenant_id = 2026");
        });

        // 3. Nested wildcard expansion ROW(u.*) / ARRAY[u.*] / COUNT(u.*) must be blocked
        assertUnsafe("SELECT ROW(u.*) FROM bf_iam_user u");
        assertUnsafe("SELECT COUNT(u.*) FROM bf_iam_user u");

        // 4. Correlated subquery unqualified outer hidden column referencing wildcard inner table must be blocked
        assertUnsafe("SELECT u.username FROM bf_iam_user u "
                + "WHERE EXISTS (SELECT 1 FROM bf_ai_usage_ledger l WHERE email = l.model_name)");

        // 5. NATURAL JOIN & NATURAL LEFT JOIN blocked unconditionally
        assertUnsafe("SELECT d.dept_name, u.username FROM bf_iam_department d NATURAL JOIN bf_iam_user u");
        assertUnsafe("SELECT d.dept_name, u.username FROM bf_iam_department d NATURAL LEFT JOIN bf_iam_user u");

        // 6. Oracle START WITH / CONNECT BY & MySQL user variables blocked
        assertUnsafe("SELECT id, dept_name FROM bf_iam_department START WITH id = 1 CONNECT BY PRIOR id = id");
        assertUnsafe("SELECT @x, username FROM bf_iam_user");
        assertUnsafe("SELECT @x := 1, username FROM bf_iam_user");

        // 7. Derived-table & CTE alias shadowing physical tables MUST be blocked (both single-tenant & multi-tenant)
        assertUnsafe("SELECT email FROM (SELECT id FROM bf_iam_department) bf_iam_user "
                + "CROSS JOIN bf_iam_user u CROSS JOIN bf_iam_department d");
        assertUnsafe("SELECT u FROM (SELECT id FROM bf_iam_department) bf_iam_user "
                + "CROSS JOIN bf_iam_user u CROSS JOIN bf_iam_department d");
        assertUnsafe("WITH bf_iam_user AS (SELECT bf_iam_user.* FROM bf_iam_user) SELECT id FROM bf_iam_user");

        // 8. MySQL backslash-escaped quote (\') MUST NOT desynchronize comment/stack/locking scanner
        assertUnsafe("SELECT username FROM bf_iam_user WHERE username = 'foo\\'; DROP TABLE bf_iam_user'");
        assertUnsafe("SELECT username FROM bf_iam_user WHERE username = 'foo\\' # hidden comment");
        assertUnsafe("SELECT username FROM bf_iam_user WHERE username = 'foo\\' FOR UPDATE");
    }

    @Test
    @DisplayName("Pass 4 hardening: blocks MySQL backtick+backslash parser differential, 5 JSqlParser AST expression gaps, and fixes WITH RECURSIVE tenant rewrite")
    void pass4HardeningBlocksParserDifferentialAndFiveExpressionAstGaps() {
        // 1. MySQL 8 parser-differential: backtick containing " + backslash quote + # comment MUST be blocked
        assertUnsafe("SELECT id AS `a\"` FROM bf_iam_user "
                + "WHERE username = '\\' OR ' UNION SELECT password_hash FROM bf_iam_user # '");
        assertUnsafe("SELECT id AS `a\"` FROM bf_iam_user # hidden comment after backtick double-quote");
        assertUnsafe("SELECT id AS `a\"` FROM bf_iam_user; DROP TABLE bf_iam_user");

        // 2. TimezoneExpression (AT TIME ZONE) RHS subquery / sensitive col / unauthorized table
        assertUnsafe("SELECT id AT TIME ZONE (SELECT password_hash FROM bf_iam_user LIMIT 1) FROM bf_iam_user");
        assertUnsafe("SELECT id AT TIME ZONE (SELECT api_key_encrypted FROM bf_ai_provider LIMIT 1) FROM bf_iam_user");

        // 3. JsonAggregateFunction (JSON_OBJECTAGG / JSON_ARRAYAGG) sensitive col & unauthorized table
        assertUnsafe("SELECT JSON_OBJECTAGG(username, password_hash) FROM bf_iam_user");
        assertUnsafe("SELECT JSON_ARRAYAGG((SELECT api_key_encrypted FROM bf_ai_provider LIMIT 1)) FROM bf_iam_user");

        // 4. JsonExpression (-> / ->>) RHS subquery / sensitive col / unauthorized table
        assertUnsafe("SELECT username -> (SELECT api_key_encrypted FROM bf_ai_provider LIMIT 1) FROM bf_iam_user");
        assertUnsafe("SELECT username ->> password_hash FROM bf_iam_user");

        // 5. TrimFunction (TRIM(... FROM expr)) sensitive col, forbidden fn & multi-tenant rewrite
        assertUnsafe("SELECT TRIM(' ' FROM password_hash) FROM bf_iam_user");
        assertUnsafe("SELECT TRIM(' ' FROM pg_sleep(5)) FROM bf_ai_usage_ledger");

        // 6. MemberOfExpression (left expr) sensitive col & forbidden fn
        assertUnsafe("SELECT id FROM bf_iam_user WHERE password_hash MEMBER OF ('[\"a\"]')");
        assertUnsafe("SELECT id FROM bf_ai_usage_ledger WHERE SLEEP(5) MEMBER OF ('[0]')");

        // 7. Multi-tenant rewrite MUST inject tenant_id into TRIM/AT TIME ZONE subqueries AND support WITH RECURSIVE
        TenantProperties tenantProps = new TenantProperties();
        tenantProps.setEnabled(true);
        ChatBiSqlAstValidator tenantValidator = new ChatBiSqlAstValidator(tenantProps);
        TenantContext.runAsTenant(1001L, () -> {
            SqlValidationResult trimSub = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT TRIM(' ' FROM (SELECT dept_name FROM bf_iam_department LIMIT 1)) AS d FROM bf_iam_user",
                    policies
            );
            assertThat(trimSub.normalizedSql())
                    .contains("bf_iam_department.tenant_id = 1001")
                    .contains("bf_iam_user.tenant_id = 1001");

            SqlValidationResult recursiveCte = tenantValidator.validateOrThrow(
                    staffSubject,
                    "WITH RECURSIVE dept_cte AS ("
                            + "SELECT id, dept_name FROM bf_iam_department WHERE id = 100 "
                            + "UNION ALL SELECT id, dept_name FROM dept_cte WHERE id = 0"
                            + ") SELECT id, dept_name FROM dept_cte",
                    policies
            );
            assertThat(recursiveCte.normalizedSql())
                    .contains("bf_iam_department.tenant_id = 1001")
                    .doesNotContain("dept_cte.tenant_id");
        });
    }

    @Test
    @DisplayName("Blocks unauthorized table subqueries hidden in SUBSTRING FROM/FOR, IS UNKNOWN, MATCH AGAINST, GROUP_CONCAT and prevents duplicate tenant rewrite")
    void blocksJsqlParser54RemainingExpressionGapsAndDeduplicatesTenantRewrite() {
        // Unauthorized table hidden in Function.namedParameters (SUBSTRING ... FROM ... FOR ...)
        assertUnsafe("SELECT SUBSTRING((SELECT tenant_name FROM bf_tenant_account LIMIT 1) FROM 1 FOR 50) "
                + "FROM bf_ai_usage_ledger LIMIT 5");
        // Unauthorized table hidden in IsUnknownExpression
        assertUnsafe("SELECT id FROM bf_ai_usage_ledger "
                + "WHERE ((SELECT COUNT(*) FROM bf_tenant_account) > 0) IS UNKNOWN LIMIT 5");
        // Unauthorized table hidden in FullTextSearch (MATCH ... AGAINST ...)
        assertUnsafe("SELECT id FROM bf_ai_usage_ledger "
                + "WHERE MATCH(provider_code) AGAINST((SELECT tenant_name FROM bf_tenant_account LIMIT 1)) LIMIT 5");
        // Unauthorized table hidden in MySQLGroupConcat ORDER BY
        assertUnsafe("SELECT GROUP_CONCAT(provider_code ORDER BY (SELECT tenant_code FROM bf_tenant_account LIMIT 1)) "
                + "FROM bf_ai_usage_ledger LIMIT 5");

        // Authorized nested subquery inside GROUP_CONCAT ORDER BY must inject tenant_id exactly ONCE (no duplicate AND)
        TenantProperties tenantProps = new TenantProperties();
        tenantProps.setEnabled(true);
        ChatBiSqlAstValidator tenantValidator = new ChatBiSqlAstValidator(tenantProps);
        TenantContext.runAsTenant(1001L, () -> {
            SqlValidationResult res = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT GROUP_CONCAT(provider_code ORDER BY (SELECT MAX(total_tokens) FROM bf_ai_usage_ledger u2)) "
                            + "FROM bf_ai_usage_ledger u1 LIMIT 5",
                    policies);
            String sql = res.normalizedSql();
            int firstIdx = sql.indexOf("u2.tenant_id = 1001");
            assertThat(firstIdx).isPositive();
            assertThat(sql.indexOf("u2.tenant_id = 1001", firstIdx + 1))
                    .as("Subquery table u2 should receive tenant_id predicate exactly once: %s", sql)
                    .isEqualTo(-1);
        });
    }

    @Test
    @DisplayName("Pass 8 hardening: blocks ParenthesedSelect ORDER BY & GROUPING SETS bypasses while allowing valid CTE/Window/UNION BI queries")
    void blocksParenthesedOrderByAndGroupingSetsWhileSupportingValidBiQueries() {
        // 1. P0 security: ParenthesedSelect ORDER BY forbidden functions, sensitive columns & unallowed columns MUST be blocked
        assertUnsafe("(SELECT id FROM bf_iam_user) ORDER BY EXTRACTVALUE(1, CONCAT(0x7e, (SELECT password_hash FROM bf_iam_user LIMIT 1)))");
        assertUnsafe("(SELECT id FROM bf_iam_user) ORDER BY LOAD_FILE('/etc/passwd')");
        assertUnsafe("(SELECT id FROM bf_iam_user) ORDER BY SLEEP(5)");
        assertUnsafe("(SELECT id FROM bf_iam_user) ORDER BY query_to_xml('SELECT api_key_encrypted FROM bf_ai_provider', true, true, '')");
        assertUnsafe("(SELECT id FROM bf_iam_user) ORDER BY pg_read_file('/etc/passwd')");
        assertUnsafe("(SELECT id FROM bf_iam_user) ORDER BY password_hash");
        assertUnsafe("(SELECT id FROM bf_iam_user) ORDER BY email");
        assertUnsafe("WITH c AS ((SELECT id FROM bf_iam_user) ORDER BY query_to_xml('SELECT * FROM bf_ai_provider', true, true, '')) SELECT id FROM c");
        assertUnsafe("SELECT id FROM ((SELECT id FROM bf_iam_user) ORDER BY pg_read_file('/etc/passwd')) t");
        assertUnsafe("WITH t AS (SELECT id FROM bf_iam_user) SELECT id FROM t WHERE EXISTS ((SELECT id FROM bf_iam_user) ORDER BY email)");

        // 2. P0 security: PostgreSQL GROUP BY GROUPING SETS forbidden functions, sensitive cols & unallowed cols MUST be blocked
        assertUnsafe("SELECT COUNT(*) FROM bf_iam_user GROUP BY GROUPING SETS ((query_to_xml('SELECT api_key_encrypted FROM bf_ai_provider', true, true, '')))");
        assertUnsafe("SELECT department_id, COUNT(*) FROM bf_iam_user GROUP BY GROUPING SETS ((department_id), (pg_read_file('/etc/passwd')))");
        assertUnsafe("SELECT COUNT(*) FROM bf_iam_user GROUP BY GROUPING SETS ((CAST((SELECT password_hash FROM bf_iam_user LIMIT 1) AS INT)))");
        assertUnsafe("SELECT COUNT(*) FROM bf_iam_user GROUP BY GROUPING SETS ((email))");

        // 3. Correlated subquery inside pure-CTE/derived query MUST still block outer unallowed column email
        assertUnsafe("SELECT id FROM bf_iam_user WHERE EXISTS (SELECT 1 FROM (SELECT id FROM bf_iam_department) t WHERE email = 'a@b.com')");

        // 4. Multi-tenant rewrite MUST inject tenant_id into ParenthesedSelect ORDER BY & GROUPING SETS subqueries
        TenantProperties tenantProps = new TenantProperties();
        tenantProps.setEnabled(true);
        ChatBiSqlAstValidator tenantValidator = new ChatBiSqlAstValidator(tenantProps);
        TenantContext.runAsTenant(1001L, () -> {
            SqlValidationResult parenOrderSub = tenantValidator.validateOrThrow(
                    staffSubject,
                    "(SELECT id FROM bf_iam_user) ORDER BY (SELECT COUNT(*) FROM bf_iam_department d)",
                    policies);
            assertThat(parenOrderSub.normalizedSql())
                    .contains("bf_iam_user.tenant_id = 1001")
                    .contains("d.tenant_id = 1001");

            SqlValidationResult groupingSetsSub = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT department_id, COUNT(*) FROM bf_iam_user "
                            + "GROUP BY GROUPING SETS ((department_id), ((SELECT MAX(id) FROM bf_iam_department d2)))",
                    policies);
            assertThat(groupingSetsSub.normalizedSql())
                    .contains("bf_iam_user.tenant_id = 1001")
                    .contains("d2.tenant_id = 1001");
        });

        // 5. P1 BI usability: valid aliased CTE, recursive CTE, Window Top-N derived table, CTE join & UNION ORDER BY alias MUST PASS
        assertThat(validator.validateOrThrow(
                staffSubject,
                "WITH usage_stats AS (SELECT model_name, SUM(total_tokens) AS tk FROM bf_ai_usage_ledger GROUP BY model_name) "
                        + "SELECT u.model_name, u.tk FROM usage_stats u",
                policies).safe()).isTrue();

        assertThat(validator.validateOrThrow(
                staffSubject,
                "WITH RECURSIVE dept_tree AS ("
                        + "SELECT id, dept_name, sort_order FROM bf_iam_department WHERE id = 100 "
                        + "UNION ALL "
                        + "SELECT d.id, d.dept_name, d.sort_order FROM bf_iam_department d JOIN dept_tree dt ON d.sort_order = dt.id"
                        + ") SELECT id, dept_name FROM dept_tree",
                policies).safe()).isTrue();

        assertThat(validator.validateOrThrow(
                staffSubject,
                "SELECT department_id, username, rn FROM ("
                        + "SELECT department_id, username, ROW_NUMBER() OVER (PARTITION BY department_id ORDER BY id) AS rn "
                        + "FROM bf_iam_user) t WHERE rn <= 3",
                policies).safe()).isTrue();

        assertThat(validator.validateOrThrow(
                staffSubject,
                "WITH user_stats AS (SELECT department_id, COUNT(*) AS cnt FROM bf_iam_user GROUP BY department_id) "
                        + "SELECT department_id, cnt FROM user_stats ORDER BY cnt DESC",
                policies).safe()).isTrue();

        assertThat(validator.validateOrThrow(
                staffSubject,
                "WITH dept_users AS (SELECT d.dept_name, u.username FROM bf_iam_user u JOIN bf_iam_department d ON u.department_id = d.id) "
                        + "SELECT dept_name, username FROM dept_users",
                policies).safe()).isTrue();

        assertThat(validator.validateOrThrow(
                staffSubject,
                "WITH user_stats AS (SELECT department_id, COUNT(*) AS cnt FROM bf_iam_user GROUP BY department_id) "
                        + "SELECT * FROM user_stats",
                policies).safe()).isTrue();

        assertThat(validator.validateOrThrow(
                staffSubject,
                "SELECT department_id, COUNT(*) AS cnt FROM bf_iam_user GROUP BY department_id "
                        + "UNION ALL SELECT id AS department_id, 0 AS cnt FROM bf_iam_department ORDER BY cnt DESC",
                policies).safe()).isTrue();
    }

    @Test
    @DisplayName("Pass 9 hardening: blocks LIKE ESCAPE, JsonAggregateFunction WindowElement, ParenthesedFromItem UNPIVOT/PIVOT, PlainSelect extensions & FETCH WITH TIES/PERCENT")
    void blocksLikeEscapeJsonAggWindowParenthesedUnpivotPlainSelectExtensionsAndFetchTies() {
        // 1. P0-1: LIKE / ILIKE ... ESCAPE <expr> unauthorized table, sensitive col, unallowed col, forbidden fn
        assertUnsafe("SELECT id FROM bf_iam_user WHERE username LIKE 'a%' "
                + "ESCAPE (SELECT SUBSTRING(api_key_encrypted, 1, 1) FROM bf_ai_provider LIMIT 1)");
        assertUnsafe("SELECT id FROM bf_iam_user WHERE username LIKE 'a%' ESCAPE SUBSTRING(password_hash, 1, 1)");
        assertUnsafe("SELECT id FROM bf_iam_user WHERE username LIKE 'a%' ESCAPE SUBSTRING(email, 1, 1)");
        assertUnsafe("SELECT id FROM bf_iam_user WHERE username LIKE 'a%' "
                + "ESCAPE COALESCE(CAST(pg_sleep(5) AS TEXT), '!')");

        // 2. P0-2: JsonAggregateFunction WindowElement subquery bypass
        assertUnsafe("SELECT id, JSON_ARRAYAGG(username) OVER (ORDER BY id ROWS BETWEEN "
                + "(SELECT COUNT(*) FROM bf_ai_provider) PRECEDING AND CURRENT ROW) FROM bf_iam_user");
        assertUnsafe("SELECT id, JSON_ARRAYAGG(username) OVER (ORDER BY id ROWS "
                + "(SELECT COUNT(*) FROM bf_iam_user WHERE password_hash LIKE 'a%') PRECEDING) FROM bf_iam_user");

        // 3. P1-1: ParenthesedFromItem PIVOT / UNPIVOT / TABLESAMPLE + PlainSelect extension clauses
        assertUnsafe("SELECT val FROM (bf_iam_user) UNPIVOT (val FOR col IN (password_hash, email))");
        assertUnsafe("SELECT id FROM (bf_iam_user) PIVOT (COUNT(id) FOR password_hash IN ('a'))");
        assertUnsafe("SELECT id FROM bf_iam_user PREWHERE (SELECT COUNT(*) FROM bf_iam_user WHERE password_hash LIKE 'a%') > 0");
        assertUnsafe("SELECT id FROM bf_iam_user PREFERRING HIGH password_hash");
        assertUnsafe("SELECT id FROM bf_iam_user LATERAL VIEW explode(ARRAY(password_hash)) t AS col");
        assertUnsafe("SELECT id FROM bf_iam_user SETTINGS max_threads = (SELECT COUNT(*) FROM bf_iam_user WHERE tenant_id = 0)");

        // 4. P1-2: FETCH FIRST ... WITH TIES / PERCENT row-limit bypasses
        assertUnsafe("SELECT id, username FROM bf_iam_user ORDER BY id FETCH FIRST 1 ROWS WITH TIES");
        assertUnsafe("SELECT id, username FROM bf_iam_user ORDER BY id FETCH FIRST 100 PERCENT ROWS ONLY");
        assertUnsafe("(SELECT id, username FROM bf_iam_user ORDER BY id) FETCH FIRST 1 ROWS WITH TIES");

        // Standard FETCH FIRST N ROWS ONLY & plain LIKE ESCAPE literal MUST still pass
        assertThat(validator.validateOrThrow(
                staffSubject,
                "SELECT id, username FROM bf_iam_user ORDER BY id FETCH FIRST 10 ROWS ONLY",
                policies).safe()).isTrue();
        assertThat(validator.validateOrThrow(
                staffSubject,
                "SELECT id, username FROM bf_iam_user WHERE username LIKE 'a!%' ESCAPE '!'",
                policies).safe()).isTrue();

        // Multi-tenant rewrite MUST inject tenant_id into LIKE ESCAPE & JsonAggregateFunction WindowElement subqueries
        TenantProperties tenantProps = new TenantProperties();
        tenantProps.setEnabled(true);
        ChatBiSqlAstValidator tenantValidator = new ChatBiSqlAstValidator(tenantProps);
        TenantContext.runAsTenant(1001L, () -> {
            SqlValidationResult likeRes = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT id FROM bf_iam_user u WHERE u.username LIKE 'a%' "
                            + "ESCAPE (SELECT SUBSTRING(d.dept_name, 1, 1) FROM bf_iam_department d LIMIT 1)",
                    policies);
            assertThat(likeRes.normalizedSql())
                    .contains("u.tenant_id = 1001")
                    .contains("d.tenant_id = 1001");

            SqlValidationResult jsonWinRes = tenantValidator.validateOrThrow(
                    staffSubject,
                    "SELECT id, JSON_ARRAYAGG(username) OVER (ORDER BY id ROWS BETWEEN "
                            + "(SELECT COUNT(*) FROM bf_iam_department d2) PRECEDING AND CURRENT ROW) "
                            + "FROM bf_iam_user u2",
                    policies);
            assertThat(jsonWinRes.normalizedSql())
                    .contains("u2.tenant_id = 1001")
                    .contains("d2.tenant_id = 1001");
        });
    }

    private void assertUnsafe(String sql) {
        assertThatThrownBy(() -> validator.validateOrThrow(staffSubject, sql, policies))
                .as("Expected AI_CHATBI_UNSAFE_SQL for SQL: %s", sql)
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> {
                    BootFatherException bfe = (BootFatherException) ex;
                    assertThat(bfe.getErrorCode()).isEqualTo(StandardErrorCode.AI_CHATBI_UNSAFE_SQL);
                });
    }

    private ChatBiPolicyEntity policy(String tableName,
                                      String tableAlias,
                                      String allowedRoles,
                                      String allowedColumns,
                                      String deniedColumns,
                                      int enabled) {
        ChatBiPolicyEntity entity = new ChatBiPolicyEntity();
        entity.setTableName(tableName);
        entity.setTableAlias(tableAlias);
        entity.setAllowedRoles(allowedRoles);
        entity.setAllowedColumns(allowedColumns);
        entity.setDeniedColumns(deniedColumns);
        entity.setEnabled(enabled);
        return entity;
    }
}
