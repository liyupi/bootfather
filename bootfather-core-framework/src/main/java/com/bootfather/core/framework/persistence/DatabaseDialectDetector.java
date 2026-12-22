package com.bootfather.core.framework.persistence;

import java.util.Locale;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 数据库方言自动探测服务。
 *
 * <p>通过解析 JDBC URL 与驱动元数据识别当前运行的数据库产品，
 * 供 MyBatis-Plus 分页插件、权限感知 RAG 向量检索分支与信创 SQL 适配层统一使用。</p>
 */
public class DatabaseDialectDetector {

    private static final Logger log = LoggerFactory.getLogger(DatabaseDialectDetector.class);

    private final DatabaseVendor activeVendor;

    public DatabaseDialectDetector(String jdbcUrl) {
        this.activeVendor = detectFromJdbcUrl(jdbcUrl);
        log.info("Detected BootFather active database vendor: {} (nativePgVector={})",
                activeVendor, activeVendor.supportsNativePgVector());
    }

    public DatabaseDialectDetector(DataSource dataSource, String configuredJdbcUrl) {
        DatabaseVendor detected = detectFromJdbcUrl(configuredJdbcUrl);
        if (detected == DatabaseVendor.MYSQL && dataSource != null && (configuredJdbcUrl == null || configuredJdbcUrl.isBlank())) {
            detected = detectFromDataSource(dataSource);
        }
        this.activeVendor = detected;
        log.info("Detected BootFather active database vendor: {} (nativePgVector={})",
                activeVendor, activeVendor.supportsNativePgVector());
    }

    public DatabaseVendor getActiveVendor() {
        return activeVendor;
    }

    /**
     * 根据标准 JDBC URL 精准识别数据库方言。
     *
     * @param jdbcUrl JDBC 连接串
     * @return 数据库方言枚举
     */
    public static DatabaseVendor detectFromJdbcUrl(String jdbcUrl) {
        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            return DatabaseVendor.MYSQL;
        }
        String normalized = jdbcUrl.toLowerCase(Locale.ROOT);
        if (normalized.contains(":postgresql:") || normalized.contains(":pgsql:")) {
            return DatabaseVendor.POSTGRESQL;
        }
        if (normalized.contains(":dm:")) {
            return DatabaseVendor.DM8;
        }
        if (normalized.contains(":kingbase")) {
            return DatabaseVendor.KINGBASE;
        }
        if (normalized.contains(":oceanbase:")) {
            return DatabaseVendor.OCEANBASE;
        }
        if (normalized.contains(":h2:")) {
            return DatabaseVendor.H2;
        }
        return DatabaseVendor.MYSQL;
    }

    private static DatabaseVendor detectFromDataSource(DataSource dataSource) {
        try (var connection = dataSource.getConnection()) {
            String url = connection.getMetaData().getURL();
            return detectFromJdbcUrl(url);
        } catch (Exception ex) {
            log.warn("Failed to probe JDBC metadata from DataSource, defaulting to MYSQL: {}", ex.getMessage());
            return DatabaseVendor.MYSQL;
        }
    }
}
