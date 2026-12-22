package com.bootfather.server;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.pagination.DialectFactory;
import com.baomidou.mybatisplus.extension.plugins.pagination.DialectModel;
import com.baomidou.mybatisplus.extension.plugins.pagination.dialects.IDialect;
import com.bootfather.core.framework.persistence.DatabaseDialectDetector;
import com.bootfather.core.framework.persistence.DatabaseVendor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 信创数据库（达梦 DM8 / 人大金仓 KingbaseES / OceanBase）方言自动探测、MyBatis-Plus 分页生成
 * 与全量初始化脚本表覆盖率及纯净度单元测试。
 */
class XinchuangDialectCompatibilityTest {

    private static final Pattern CREATE_TABLE_PATTERN =
            Pattern.compile("CREATE\\s+TABLE\\s+IF\\s+NOT\\s+EXISTS\\s+(bf_[a-z0-9_]+)", Pattern.CASE_INSENSITIVE);

    @Test
    @DisplayName("DatabaseDialectDetector accurately identifies DM8, KingbaseES, OceanBase, MySQL and PostgreSQL URLs")
    void detectorIdentifiesAllSupportedVendors() {
        assertThat(DatabaseDialectDetector.detectFromJdbcUrl(
                "jdbc:dm://10.0.0.10:5236/BOOTFATHER?schema=BOOTFATHER"))
                .isEqualTo(DatabaseVendor.DM8);
        assertThat(DatabaseDialectDetector.detectFromJdbcUrl(
                "jdbc:kingbase8://10.0.0.11:54321/bootfather?currentSchema=public"))
                .isEqualTo(DatabaseVendor.KINGBASE);
        assertThat(DatabaseDialectDetector.detectFromJdbcUrl(
                "jdbc:oceanbase://10.0.0.12:2881/bootfather"))
                .isEqualTo(DatabaseVendor.OCEANBASE);
        assertThat(DatabaseDialectDetector.detectFromJdbcUrl(
                "jdbc:mysql://127.0.0.1:13306/bootfather?useSSL=false"))
                .isEqualTo(DatabaseVendor.MYSQL);
        assertThat(DatabaseDialectDetector.detectFromJdbcUrl(
                "jdbc:postgresql://127.0.0.1:15432/bootfather"))
                .isEqualTo(DatabaseVendor.POSTGRESQL);

        // Constructor-based detector exposes consistent activeVendor state
        DatabaseDialectDetector dmDetector = new DatabaseDialectDetector("jdbc:dm://127.0.0.1:5236/BOOTFATHER");
        assertThat(dmDetector.getActiveVendor()).isEqualTo(DatabaseVendor.DM8);

        DatabaseDialectDetector kbDetector = new DatabaseDialectDetector("jdbc:kingbase8://127.0.0.1:54321/bootfather");
        assertThat(kbDetector.getActiveVendor()).isEqualTo(DatabaseVendor.KINGBASE);
    }

    @Test
    @DisplayName("DM8 and KingbaseES DatabaseVendor metadata map to correct DbType, quoteIdentifier, and non-pgvector fallback")
    void vendorMetadataForXinchuangDialectsIsAccurate() {
        assertThat(DatabaseVendor.DM8.mybatisDbType()).isEqualTo(DbType.DM);
        assertThat(DatabaseVendor.DM8.supportsNativePgVector()).isFalse();
        assertThat(DatabaseVendor.DM8.identifierQuote()).isEqualTo("\"");
        assertThat(DatabaseVendor.DM8.quoteIdentifier("bf_iam_user")).isEqualTo("\"bf_iam_user\"");

        assertThat(DatabaseVendor.KINGBASE.mybatisDbType()).isEqualTo(DbType.KINGBASE_ES);
        assertThat(DatabaseVendor.KINGBASE.supportsNativePgVector()).isFalse();
        assertThat(DatabaseVendor.KINGBASE.identifierQuote()).isEqualTo("\"");
        assertThat(DatabaseVendor.KINGBASE.quoteIdentifier("bf_rag_chunk")).isEqualTo("\"bf_rag_chunk\"");

        assertThat(DatabaseVendor.POSTGRESQL.mybatisDbType()).isEqualTo(DbType.POSTGRE_SQL);
        assertThat(DatabaseVendor.POSTGRESQL.supportsNativePgVector()).isTrue();
    }

    @Test
    @DisplayName("MyBatis-Plus DialectFactory & PaginationInnerInterceptor generate valid DM8 and KingbaseES pagination SQL")
    void mybatisPlusGeneratesValidXinchuangPaginationSql() {
        String baseSql = "SELECT id, username, status FROM bf_iam_user WHERE tenant_id = 0 AND deleted = 0 ORDER BY id DESC";

        PaginationInnerInterceptor dmInterceptor = new PaginationInnerInterceptor(DatabaseVendor.DM8.mybatisDbType());
        assertThat(dmInterceptor.getDbType()).isEqualTo(DbType.DM);
        IDialect dmDialect = DialectFactory.getDialect(DbType.DM);
        DialectModel dmModel = dmDialect.buildPaginationSql(baseSql, 20L, 10L);
        String dmPagedSql = dmModel.getDialectSql().toUpperCase(Locale.ROOT);
        assertThat(dmPagedSql)
                .contains("FROM BF_IAM_USER")
                .contains("ROWNUM");
        assertThat(dmPagedSql).doesNotContain("`");

        PaginationInnerInterceptor kbInterceptor = new PaginationInnerInterceptor(DatabaseVendor.KINGBASE.mybatisDbType());
        assertThat(kbInterceptor.getDbType()).isEqualTo(DbType.KINGBASE_ES);
        IDialect kbDialect = DialectFactory.getDialect(DbType.KINGBASE_ES);
        DialectModel kbModel = kbDialect.buildPaginationSql(baseSql, 20L, 10L);
        String kbPagedSql = kbModel.getDialectSql().toUpperCase(Locale.ROOT);
        assertThat(kbPagedSql)
                .contains("FROM BF_IAM_USER")
                .contains("LIMIT")
                .contains("OFFSET");
        assertThat(kbPagedSql).doesNotContain("`");

        IDialect obDialect = DialectFactory.getDialect(DatabaseVendor.OCEANBASE.mybatisDbType());
        DialectModel obModel = obDialect.buildPaginationSql(baseSql, 0L, 25L);
        assertThat(obModel.getDialectSql().toUpperCase(Locale.ROOT)).contains("LIMIT");
    }

    @Test
    @DisplayName("DM8, KingbaseES, and consolidated MySQL/PG init scripts cover 100% of all bf_* migration tables cleanly")
    void xinchuangAndConsolidatedScriptsCoverAllTablesWithoutMysqlOnlySyntax() throws IOException {
        Path repoRoot = resolveRepoRoot();
        Path mysqlMigrationDir = repoRoot.resolve("bootfather-server/src/main/resources/db/migration/mysql");

        Set<String> expectedTables = new TreeSet<>();
        try (Stream<Path> paths = Files.list(mysqlMigrationDir)) {
            List<Path> migrationFiles = paths
                    .filter(p -> p.getFileName().toString().matches("V\\d+__.*\\.sql"))
                    .sorted()
                    .toList();
            assertThat(migrationFiles).hasSizeGreaterThanOrEqualTo(13);
            for (Path file : migrationFiles) {
                expectedTables.addAll(extractTableNames(Files.readString(file, StandardCharsets.UTF_8)));
            }
        }
        assertThat(expectedTables).hasSize(50);

        Path dm8Script = repoRoot.resolve("docs/sql/dm8/bootfather-dm8-init.sql");
        Path kingbaseScript = repoRoot.resolve("docs/sql/kingbase/bootfather-kingbase-init.sql");
        Path mysqlFullScript = repoRoot.resolve("docs/sql/mysql/bootfather-mysql-full.sql");
        Path pgFullScript = repoRoot.resolve("docs/sql/postgresql/bootfather-pg-full.sql");

        assertThat(dm8Script).exists();
        assertThat(kingbaseScript).exists();
        assertThat(mysqlFullScript).exists();
        assertThat(pgFullScript).exists();

        String dm8Sql = Files.readString(dm8Script, StandardCharsets.UTF_8);
        String kingbaseSql = Files.readString(kingbaseScript, StandardCharsets.UTF_8);
        String mysqlFullSql = Files.readString(mysqlFullScript, StandardCharsets.UTF_8);
        String pgFullSql = Files.readString(pgFullScript, StandardCharsets.UTF_8);

        // 100% table coverage across all 4 scripts
        assertThat(extractTableNames(dm8Sql)).containsExactlyInAnyOrderElementsOf(expectedTables);
        assertThat(extractTableNames(kingbaseSql)).containsExactlyInAnyOrderElementsOf(expectedTables);
        assertThat(extractTableNames(mysqlFullSql)).containsExactlyInAnyOrderElementsOf(expectedTables);
        assertThat(extractTableNames(pgFullSql)).containsExactlyInAnyOrderElementsOf(expectedTables);

        // DM8 specific verification: VARCHAR2, CLOB, MERGE INTO, DM8-safe decision_comment column
        assertThat(dm8Sql)
                .contains("VARCHAR2(")
                .contains("CLOB")
                .contains("MERGE INTO")
                .contains("decision_comment");
        assertNoMysqlOnlySyntax(dm8Sql, "DM8");
        // 达梦 DM8 标准语法要求 DEFAULT 位于 NOT NULL 之前（<type> DEFAULT <expr> NOT NULL），禁止 MySQL 顺序 NOT NULL DEFAULT
        assertThat(Pattern.compile("\\bNOT\\s+NULL\\s+DEFAULT\\b", Pattern.CASE_INSENSITIVE).matcher(dm8Sql).find())
                .as("DM8 init script must place DEFAULT before NOT NULL")
                .isFalse();
        assertThat(dm8Sql.toUpperCase(Locale.ROOT))
                .doesNotContain("ON CONFLICT")
                .doesNotContain("CREATE EXTENSION")
                .doesNotContain("VECTOR(256)");

        // KingbaseES specific verification: PG-compatible ON CONFLICT, zero pgvector extension, zero MySQL-only syntax
        assertThat(kingbaseSql)
                .contains("ON CONFLICT")
                .contains("embedding_json");
        assertNoMysqlOnlySyntax(kingbaseSql, "KingbaseES");
        assertThat(kingbaseSql.toUpperCase(Locale.ROOT))
                .doesNotContain("CREATE EXTENSION")
                .doesNotContain("VECTOR(256)");

        // PostgreSQL full script must enable pgvector extension
        assertThat(pgFullSql).contains("CREATE EXTENSION IF NOT EXISTS vector;");
    }

    private static void assertNoMysqlOnlySyntax(String sql, String vendorLabel) {
        String upper = sql.toUpperCase(Locale.ROOT);
        assertThat(upper)
                .as("%s script must not contain MySQL-only DDL syntax", vendorLabel)
                .doesNotContain("ENGINE = INNODB")
                .doesNotContain("ENGINE=INNODB")
                .doesNotContain("AUTO_INCREMENT")
                .doesNotContain("TINYINT")
                .doesNotContain("MEDIUMTEXT")
                .doesNotContain("ON UPDATE CURRENT_TIMESTAMP");
        assertThat(sql)
                .as("%s script must not contain MySQL backtick identifiers", vendorLabel)
                .doesNotContain("`");
    }

    private static Set<String> extractTableNames(String sql) {
        Set<String> tables = new TreeSet<>();
        Matcher matcher = CREATE_TABLE_PATTERN.matcher(sql);
        while (matcher.find()) {
            tables.add(matcher.group(1).toLowerCase(Locale.ROOT));
        }
        return tables;
    }

    private static Path resolveRepoRoot() {
        Path candidate = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 4 && candidate != null; i++) {
            if (Files.exists(candidate.resolve("docs/sql/dm8/bootfather-dm8-init.sql"))
                    && Files.exists(candidate.resolve("pom.xml"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("Unable to locate BootFather scaffold repository root from " + Path.of("").toAbsolutePath());
    }
}
