package com.bootfather.core.codegen.generator.service;

import com.bootfather.core.codegen.generator.model.CodegenColumnSpec;
import com.bootfather.core.codegen.generator.model.DatabaseTableSummary;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.persistence.DatabaseDialectDetector;
import com.bootfather.core.framework.persistence.DatabaseVendor;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * 双原生数据库元数据实时自省器（基于标准 JDBC {@link DatabaseMetaData}，同时原生适配 MySQL 8 与 PostgreSQL 17）。
 *
 * <p>自动剔除 {@link com.bootfather.core.framework.persistence.AuditableEntity} 基类已接管的 8 个审计与多租户公共列，
 * 避免生成重复属性与冗余 DDL。</p>
 */
@Component
public class DatabaseTableInspector {

    /** 继承自 AuditableEntity 基类的审计/租户公共列（自省时自动跳过）。 */
    public static final Set<String> AUDITABLE_BASE_COLUMNS = Set.of(
            "id", "tenant_id", "created_at", "created_by",
            "updated_at", "updated_by", "deleted", "version"
    );

    private static final Set<String> IGNORED_SYSTEM_TABLES = Set.of(
            "flyway_schema_history"
    );

    private static final Pattern SAFE_TABLE_NAME = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]{0,127}$");

    private final DataSource dataSource;
    private final DatabaseDialectDetector dialectDetector;

    public DatabaseTableInspector(DataSource dataSource, DatabaseDialectDetector dialectDetector) {
        this.dataSource = dataSource;
        this.dialectDetector = dialectDetector;
    }

    /**
     * 列出当前活跃数据库 Schema / Catalog 中的全部业务物理表（按表名升序排列）。
     *
     * @return 表摘要列表
     */
    public List<DatabaseTableSummary> listTables() {
        DatabaseVendor vendor = dialectDetector.getActiveVendor();
        List<DatabaseTableSummary> tables = new ArrayList<>();
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            String catalog = resolveCatalog(connection, vendor);
            String schema = resolveSchema(connection, vendor);

            try (ResultSet rs = metaData.getTables(catalog, schema, "%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    String tableName = rs.getString("TABLE_NAME");
                    if (tableName == null || tableName.isBlank()) {
                        continue;
                    }
                    String lower = tableName.toLowerCase(Locale.ROOT);
                    if (IGNORED_SYSTEM_TABLES.contains(lower) || lower.startsWith("pg_") || lower.startsWith("sql_")) {
                        continue;
                    }
                    String remarks = rs.getString("REMARKS");
                    String resolvedSchema = schema != null ? schema : (catalog == null ? "" : catalog);
                    tables.add(new DatabaseTableSummary(
                            tableName,
                            remarks == null ? "" : remarks.trim(),
                            resolvedSchema,
                            vendor.name()
                    ));
                }
            }
        } catch (SQLException ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "数据库元数据自省表列表失败: " + ex.getMessage(), ex);
        }
        tables.sort(Comparator.comparing(DatabaseTableSummary::tableName, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(tables);
    }

    /**
     * 自省指定物理表的业务列定义（自动过滤 {@link #AUDITABLE_BASE_COLUMNS}）。
     *
     * @param tableName 物理表名
     * @return 标准化代码生成列规格列表
     */
    public List<CodegenColumnSpec> inspectTableColumns(String tableName) {
        if (tableName == null || !SAFE_TABLE_NAME.matcher(tableName.trim()).matches()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "非法的物理表名: " + tableName);
        }
        String target = tableName.trim();
        DatabaseVendor vendor = dialectDetector.getActiveVendor();
        List<CodegenColumnSpec> columns = new ArrayList<>();
        boolean tableFound = false;

        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            String catalog = resolveCatalog(connection, vendor);
            String schema = resolveSchema(connection, vendor);
            String rawQueryTableName = (vendor == DatabaseVendor.POSTGRESQL || vendor == DatabaseVendor.KINGBASE)
                    ? target.toLowerCase(Locale.ROOT) : target;
            String searchEscape = metaData.getSearchStringEscape();
            String queryTableName = escapeMetadataPattern(rawQueryTableName, searchEscape);

            tableFound = readColumnsForPattern(metaData, catalog, schema, queryTableName, target, columns);
            // DM8 默认未加双引号的物理表在数据字典中通常以大写存储，小写未命中时自动大写回退
            if (!tableFound && vendor == DatabaseVendor.DM8) {
                String upperPattern = escapeMetadataPattern(target.toUpperCase(Locale.ROOT), searchEscape);
                tableFound = readColumnsForPattern(metaData, catalog, schema, upperPattern, target, columns);
            }
        } catch (SQLException ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "自省表 [" + target + "] 字段元数据失败: " + ex.getMessage(), ex);
        }

        if (!tableFound) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "未在当前数据库中找到表: " + target);
        }
        return List.copyOf(columns);
    }

    private boolean readColumnsForPattern(DatabaseMetaData metaData,
                                          String catalog,
                                          String schema,
                                          String tableNamePattern,
                                          String expectedTableName,
                                          List<CodegenColumnSpec> columns) throws SQLException {
        boolean found = false;
        try (ResultSet rs = metaData.getColumns(catalog, schema, tableNamePattern, "%")) {
            while (rs.next()) {
                String actualTableName = rs.getString("TABLE_NAME");
                if (actualTableName != null && !actualTableName.isBlank()
                        && !actualTableName.equalsIgnoreCase(expectedTableName)) {
                    continue;
                }
                found = true;
                String colName = rs.getString("COLUMN_NAME");
                if (colName == null || colName.isBlank()) {
                    continue;
                }
                String normalizedCol = colName.toLowerCase(Locale.ROOT);
                if (AUDITABLE_BASE_COLUMNS.contains(normalizedCol)) {
                    continue;
                }

                int jdbcType = rs.getInt("DATA_TYPE");
                String typeName = rs.getString("TYPE_NAME");
                int columnSize = rs.getInt("COLUMN_SIZE");
                int decimalDigits = rs.getInt("DECIMAL_DIGITS");
                String isNullable = rs.getString("IS_NULLABLE");
                String remarks = rs.getString("REMARKS");

                columns.add(mapColumnSpec(
                        normalizedCol, jdbcType, typeName, columnSize, decimalDigits, isNullable, remarks));
            }
        }
        return found;
    }

    private String escapeMetadataPattern(String literal, String escape) {
        if (literal == null || escape == null || escape.isEmpty()) {
            return literal;
        }
        return literal
                .replace(escape, escape + escape)
                .replace("%", escape + "%")
                .replace("_", escape + "_");
    }

    private String resolveCatalog(Connection connection, DatabaseVendor vendor) throws SQLException {
        if (vendor == DatabaseVendor.POSTGRESQL
                || vendor == DatabaseVendor.KINGBASE
                || vendor == DatabaseVendor.DM8) {
            return null;
        }
        return connection.getCatalog();
    }

    private String resolveSchema(Connection connection, DatabaseVendor vendor) throws SQLException {
        if (vendor == DatabaseVendor.POSTGRESQL || vendor == DatabaseVendor.KINGBASE) {
            String schema = connection.getSchema();
            return (schema == null || schema.isBlank()) ? "public" : schema;
        }
        if (vendor == DatabaseVendor.DM8) {
            String schema = connection.getSchema();
            return (schema == null || schema.isBlank()) ? null : schema;
        }
        return null;
    }

    private CodegenColumnSpec mapColumnSpec(String columnName,
                                            int jdbcType,
                                            String rawTypeName,
                                            int columnSize,
                                            int decimalDigits,
                                            String isNullable,
                                            String remarks) {
        String typeUpper = rawTypeName == null ? "" : rawTypeName.toUpperCase(Locale.ROOT);
        String fieldName = snakeToCamel(columnName);
        boolean required = "NO".equalsIgnoreCase(isNullable);
        String label = (remarks != null && !remarks.isBlank()) ? remarks.trim() : humanizeColumn(columnName);

        String javaType;
        String sqlMysql;
        String sqlPg;
        String formComponent;
        boolean searchable = false;
        boolean listVisible = true;

        if (jdbcType == Types.BOOLEAN || jdbcType == Types.BIT
                || "BOOL".equals(typeUpper) || "BOOLEAN".equals(typeUpper)
                || (jdbcType == Types.TINYINT && (columnSize == 1 || isBooleanColumnName(columnName)))) {
            javaType = "Boolean";
            sqlMysql = "TINYINT(1)";
            sqlPg = "BOOLEAN";
            formComponent = "SWITCH";
        } else if (jdbcType == Types.BIGINT || "INT8".equals(typeUpper)) {
            javaType = "Long";
            sqlMysql = "BIGINT";
            sqlPg = "BIGINT";
            formComponent = "NUMBER";
        } else if (jdbcType == Types.INTEGER || jdbcType == Types.SMALLINT || jdbcType == Types.TINYINT
                || "INT4".equals(typeUpper) || "INT2".equals(typeUpper)) {
            javaType = "Integer";
            sqlMysql = "INT";
            sqlPg = "INTEGER";
            formComponent = "NUMBER";
        } else if (jdbcType == Types.DECIMAL || jdbcType == Types.NUMERIC) {
            int precision = columnSize > 0 ? Math.min(columnSize, 30) : 14;
            int scale = decimalDigits >= 0 ? Math.min(decimalDigits, 6) : 2;
            javaType = "BigDecimal";
            sqlMysql = "DECIMAL(" + precision + "," + scale + ")";
            sqlPg = "NUMERIC(" + precision + "," + scale + ")";
            formComponent = "NUMBER";
        } else if (jdbcType == Types.DOUBLE || jdbcType == Types.FLOAT || jdbcType == Types.REAL) {
            javaType = "Double";
            sqlMysql = "DOUBLE";
            sqlPg = "DOUBLE PRECISION";
            formComponent = "NUMBER";
        } else if (jdbcType == Types.DATE) {
            javaType = "LocalDate";
            sqlMysql = "DATE";
            sqlPg = "DATE";
            formComponent = "DATE";
        } else if (jdbcType == Types.TIMESTAMP || jdbcType == Types.TIMESTAMP_WITH_TIMEZONE) {
            javaType = "LocalDateTime";
            sqlMysql = "DATETIME";
            sqlPg = "TIMESTAMP";
            formComponent = "DATETIME";
        } else if (jdbcType == Types.LONGVARCHAR || jdbcType == Types.CLOB
                || typeUpper.contains("TEXT") || columnSize > 512) {
            javaType = "String";
            sqlMysql = "MEDIUMTEXT";
            sqlPg = "TEXT";
            formComponent = "TEXTAREA";
            listVisible = false;
        } else {
            int len = (columnSize > 0 && columnSize <= 1024) ? columnSize : 128;
            javaType = "String";
            sqlMysql = "VARCHAR(" + len + ")";
            sqlPg = "VARCHAR(" + len + ")";
            searchable = len <= 255;
            listVisible = len <= 255;
            if (columnName.endsWith("_status") || "status".equals(columnName)
                    || columnName.endsWith("_type") || columnName.endsWith("_category")
                    || "category".equals(columnName)) {
                formComponent = "SELECT";
            } else if (len > 255) {
                formComponent = "TEXTAREA";
            } else {
                formComponent = "INPUT";
            }
        }

        return new CodegenColumnSpec(
                columnName,
                fieldName,
                javaType,
                sqlMysql,
                sqlPg,
                label,
                required,
                searchable,
                listVisible,
                formComponent
        );
    }

    private boolean isBooleanColumnName(String col) {
        return col.startsWith("is_") || col.equals("enabled") || col.equals("visible")
                || col.equals("built_in") || col.equals("urgent");
    }

    private static final Set<String> JAVA_RESERVED_KEYWORDS = Set.of(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
            "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
            "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
            "interface", "long", "native", "new", "package", "private", "protected", "public",
            "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "void", "volatile", "while", "record", "var");

    private String snakeToCamel(String snake) {
        StringBuilder sb = new StringBuilder();
        boolean upperNext = false;
        for (int i = 0; i < snake.length(); i++) {
            char ch = snake.charAt(i);
            if (ch == '_') {
                if (!sb.isEmpty()) {
                    upperNext = true;
                }
            } else if (upperNext) {
                sb.append(Character.toUpperCase(ch));
                upperNext = false;
            } else {
                sb.append(sb.isEmpty() ? Character.toLowerCase(ch) : ch);
            }
        }
        String res = sb.toString();
        if (res.isEmpty() || !Character.isLowerCase(res.charAt(0))) {
            res = "col" + (res.isEmpty() ? "" : Character.toUpperCase(res.charAt(0)) + res.substring(1));
        }
        if (JAVA_RESERVED_KEYWORDS.contains(res)) {
            res = res + "Field";
        }
        return res;
    }

    private String humanizeColumn(String col) {
        String[] parts = col.split("_");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (!part.isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append(' ');
                }
                sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return sb.toString();
    }
}
