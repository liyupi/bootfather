package com.bootfather.core.framework.datascope;

import java.util.Optional;
import java.util.Set;
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.schema.Table;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 通用 {@link DataScope} 与 MyBatis-Plus {@link BootFatherDataScopeHandler} SQL 片段生成单元测试。
 */
class DataScopeHandlerTest {

    interface SampleOrderMapper {

        @DataScope(deptColumn = "department_id", userColumn = "owner_id")
        void selectScopedOrders();

        @DataScope(deptColumn = "dept_id", userColumn = "created_by")
        void selectByCreatedBy();

        @DataScope(tableName = "bf_biz_order", deptColumn = "department_id", userColumn = "owner_id")
        void selectTableScopedOrders();

        @DataScope(enabled = false)
        void selectExplicitlyDisabled();

        void selectUnannotated();
    }

    @AfterEach
    void cleanup() {
        DataScopeContext.clear();
    }

    @Test
    @DisplayName("Generates exact SQL predicates for ALL, CUSTOM, DEPT_AND_CHILDREN, DEPT_ONLY, and SELF_ONLY")
    void generatesSqlSegmentsForAllDataScopeLevels() {
        BootFatherDataScopeHandler handler = new BootFatherDataScopeHandler(Optional::empty);
        Table orders = new Table("bf_biz_order");
        orders.setAlias(new Alias("o"));
        String stmtId = SampleOrderMapper.class.getName() + ".selectScopedOrders";

        // 1. ALL -> no SQL restriction
        Expression allExpr = DataScopeContext.executeWith(
                new DataScopeContext.ScopeSnapshot("ALL", 400L, "admin", 100L, Set.of(100L, 101L)),
                () -> handler.getSqlSegment(orders, null, stmtId));
        assertThat(allExpr).isNull();

        // 2. CUSTOM -> IN (102, 105)
        Expression customExpr = DataScopeContext.executeWith(
                new DataScopeContext.ScopeSnapshot("CUSTOM", 401L, "custom_mgr", 101L, Set.of(105L, 102L)),
                () -> handler.getSqlSegment(orders, null, stmtId));
        assertThat(customExpr).isNotNull();
        assertThat(customExpr.toString()).isEqualTo("o.department_id IN (102, 105)");

        // 3. DEPT_AND_CHILDREN -> IN (101, 103, 104)
        Expression treeExpr = DataScopeContext.executeWith(
                new DataScopeContext.ScopeSnapshot("DEPT_AND_CHILDREN", 401L, "eng_lead", 101L, Set.of(101L, 103L, 104L)),
                () -> handler.getSqlSegment(orders, null, stmtId + "_mpCount"));
        assertThat(treeExpr).isNotNull();
        assertThat(treeExpr.toString()).isEqualTo("o.department_id IN (101, 103, 104)");

        // 4. DEPT_ONLY without pre-expanded set -> falls back to user's own departmentId
        Expression deptOnlyExpr = DataScopeContext.executeWith(
                new DataScopeContext.ScopeSnapshot("DEPT_ONLY", 402L, "fin_lead", 102L, Set.of()),
                () -> handler.getSqlSegment(orders, null, stmtId));
        assertThat(deptOnlyExpr).isNotNull();
        assertThat(deptOnlyExpr.toString()).isEqualTo("o.department_id IN (102)");

        // 5. SELF_ONLY -> owner_id = 402
        Expression selfExpr = DataScopeContext.executeWith(
                new DataScopeContext.ScopeSnapshot("SELF_ONLY", 402L, "fin_staff", 102L, Set.of(102L)),
                () -> handler.getSqlSegment(orders, null, stmtId));
        assertThat(selfExpr).isNotNull();
        assertThat(selfExpr.toString()).isEqualTo("o.owner_id = 402");

        // 6. SELF_ONLY with created_by column uses username StringValue
        String createdByStmt = SampleOrderMapper.class.getName() + ".selectByCreatedBy";
        Expression createdByExpr = DataScopeContext.executeWith(
                new DataScopeContext.ScopeSnapshot("SELF_ONLY", 402L, "fin_staff", 102L, Set.of()),
                () -> handler.getSqlSegment(new Table("bf_biz_order"), null, createdByStmt));
        assertThat(createdByExpr).isNotNull();
        assertThat(createdByExpr.toString()).isEqualTo("created_by = 'fin_staff'");
    }

    @Test
    @DisplayName("Skips unannotated or enabled=false mapper methods and reads provider seam when ThreadLocal absent")
    void respectsDisabledFlagAndProviderSeam() {
        DataScopeContextProvider provider = () -> Optional.of(
                new DataScopeContext.ScopeSnapshot("CUSTOM", 405L, "ops", 101L, Set.of(201L, 202L)));
        BootFatherDataScopeHandler handler = new BootFatherDataScopeHandler(provider);
        Table table = new Table("bf_biz_order");

        assertThat(handler.getSqlSegment(table, null, SampleOrderMapper.class.getName() + ".selectUnannotated")).isNull();
        assertThat(handler.getSqlSegment(table, null, SampleOrderMapper.class.getName() + ".selectExplicitlyDisabled")).isNull();

        Expression fromProvider = handler.getSqlSegment(table, null, SampleOrderMapper.class.getName() + ".selectScopedOrders");
        assertThat(fromProvider).isNotNull();
        assertThat(fromProvider.toString()).isEqualTo("department_id IN (201, 202)");
    }

    @Test
    @DisplayName("Table-scoped @DataScope and DataScopeContext.executeWithScope never corrupt secondary tables")
    void tableNameRestrictionProtectsSecondaryQueries() {
        DataScopeContextProvider provider = () -> Optional.of(
                new DataScopeContext.ScopeSnapshot("DEPT_ONLY", 401L, "eng_lead", 101L, Set.of(101L)));
        BootFatherDataScopeHandler handler = new BootFatherDataScopeHandler(provider);

        // 1. Annotation-based tableName matches target table (including quoted/schema-qualified forms)
        String tableScopedStmt = SampleOrderMapper.class.getName() + ".selectTableScopedOrders";
        Expression targetExpr = handler.getSqlSegment(new Table("public", "\"bf_biz_order\""), null, tableScopedStmt);
        assertThat(targetExpr).isNotNull();
        assertThat(targetExpr.toString()).isEqualTo("department_id IN (101)");

        Expression backtickExpr = handler.getSqlSegment(new Table("`bf_biz_order`"), null, tableScopedStmt);
        assertThat(backtickExpr).isNotNull();
        assertThat(backtickExpr.toString()).isEqualTo("department_id IN (101)");

        // Secondary tables inside same query/flow must be ignored
        assertThat(handler.getSqlSegment(new Table("bf_iam_user_role"), null, tableScopedStmt)).isNull();
        assertThat(handler.getSqlSegment(new Table("bf_iam_audit_log"), null, tableScopedStmt)).isNull();

        // 2. Service-level DataScopeContext.executeWithScope (zero AOP proxy gotchas)
        DataScopeContext.executeWithScope("bf_iam_user", "", "department_id", "id", () -> {
            Expression userExpr = handler.getSqlSegment(new Table("bf_iam_user"), null, "any.mapper.selectPage");
            assertThat(userExpr).isNotNull();
            assertThat(userExpr.toString()).isEqualTo("department_id IN (101)");

            // Secondary queries on same thread are completely untouched
            assertThat(handler.getSqlSegment(new Table("bf_iam_user_role"), null, "role.mapper.selectList")).isNull();
            assertThat(handler.getSqlSegment(new Table("bf_iam_audit_log"), null, "audit.mapper.insert")).isNull();
            return null;
        });
        assertThat(DataScopeContext.getActiveRule()).isNull();

        // 3. Even when tableName is blank, system/infra metadata tables without department_id are never rewritten
        String blankTableStmt = SampleOrderMapper.class.getName() + ".selectScopedOrders";
        assertThat(handler.getSqlSegment(new Table("bf_iam_role"), null, blankTableStmt)).isNull();
        assertThat(handler.getSqlSegment(new Table("bf_iam_audit_log"), null, blankTableStmt)).isNull();
        assertThat(handler.getSqlSegment(new Table("bf_infra_param"), null, blankTableStmt)).isNull();
        assertThat(handler.getSqlSegment(new Table("bf_tenant_account"), null, blankTableStmt)).isNull();
    }

    @Test
    @DisplayName("SELF_ONLY created_by escapes quotes and fails closed on backslash/control chars")
    void selfOnlyCreatedByEscapesQuotesAndRejectsControlChars() {
        BootFatherDataScopeHandler handler = new BootFatherDataScopeHandler(Optional::empty);
        String stmtId = SampleOrderMapper.class.getName() + ".selectByCreatedBy";
        Expression quoted = DataScopeContext.executeWith(
                new DataScopeContext.ScopeSnapshot("SELF_ONLY", 9L, "o'brien' OR '1'='1", 101L, Set.of(101L)),
                () -> handler.getSqlSegment(new Table("bf_biz_order"), null, stmtId));
        assertThat(quoted).isNotNull();
        assertThat(quoted.toString()).isEqualTo("created_by = 'o''brien'' OR ''1''=''1'");

        Expression backslash = DataScopeContext.executeWith(
                new DataScopeContext.ScopeSnapshot("SELF_ONLY", 9L, "evil\\' OR 1=1--", 101L, Set.of(101L)),
                () -> handler.getSqlSegment(new Table("bf_biz_order"), null, stmtId));
        assertThat(backslash).isNotNull();
        assertThat(backslash.toString()).isEqualTo("1 = 0");
    }
}
