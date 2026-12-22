package com.bootfather.core.tenant.config;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 可开关多租户隔离配置项（{@code bootfather.tenant.*}）。
 *
 * <p>关闭 {@code enabled=false} 时，多租户 SQL 拦截器与请求头解析过滤器自动卸载，
 * 实现“单租户零负担、多租户零侵入切换”。</p>
 */
@ConfigurationProperties(prefix = "bootfather.tenant")
public class TenantProperties {

    /** 是否启用多租户行级隔离与跨租户伪造防护（默认开启）。 */
    private boolean enabled = true;

    /** 客户端传递目标租户标识的 HTTP 请求头名称。 */
    private String headerName = "X-Tenant-Id";

    /** 未携带租户标识且无登录态时的默认平台租户 ID。 */
    private Long defaultTenantId = 0L;

    /**
     * 豁免自动追加 {@code tenant_id} 条件的全局共享表集合。
     *
     * <p>包含租户主档、框架元数据、全局权限菜单定义、角色权限关联及 Flyway 迁移历史表。</p>
     */
    private Set<String> ignoreTables = new LinkedHashSet<>(Set.of(
            "bf_tenant_account",
            "bf_tenant_package",
            "bf_framework_metadata",
            "bf_iam_permission",
            "bf_iam_role_permission",
            "flyway_schema_history"
    ));

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getHeaderName() {
        return headerName;
    }

    public void setHeaderName(String headerName) {
        this.headerName = headerName;
    }

    public Long getDefaultTenantId() {
        return defaultTenantId == null ? 0L : defaultTenantId;
    }

    public void setDefaultTenantId(Long defaultTenantId) {
        this.defaultTenantId = defaultTenantId == null ? 0L : defaultTenantId;
    }

    public Set<String> getIgnoreTables() {
        return ignoreTables;
    }

    public void setIgnoreTables(Set<String> ignoreTables) {
        this.ignoreTables = ignoreTables == null ? new LinkedHashSet<>() : new LinkedHashSet<>(ignoreTables);
    }

    /**
     * 规范化表名（剥离反引号、双引号及 Schema 前缀）后判断该表是否豁免租户隔离。
     *
     * @param rawTableName JSqlParser 解析得到的原始表名
     * @return 若豁免返回 {@code true}
     */
    public boolean isIgnoredTable(String rawTableName) {
        if (rawTableName == null || rawTableName.isBlank()) {
            return false;
        }
        String normalized = rawTableName.trim()
                .replace("`", "")
                .replace("\"", "")
                .replace("'", "");
        int dotIndex = normalized.lastIndexOf('.');
        if (dotIndex >= 0 && dotIndex < normalized.length() - 1) {
            normalized = normalized.substring(dotIndex + 1);
        }
        String lower = normalized.toLowerCase(Locale.ROOT);
        for (String ignored : ignoreTables) {
            if (ignored != null && ignored.trim().toLowerCase(Locale.ROOT).equals(lower)) {
                return true;
            }
        }
        return false;
    }
}
