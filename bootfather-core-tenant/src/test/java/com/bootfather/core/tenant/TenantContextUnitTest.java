package com.bootfather.core.tenant;

import com.bootfather.core.tenant.config.TenantProperties;
import com.bootfather.core.tenant.context.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 多租户上下文栈恢复与表名豁免规范化单元测试。
 */
class TenantContextUnitTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("executeAsTenant and executeIgnoringTenant restore prior context even when exceptions occur")
    void nestedContextRestoresCleanly() {
        assertThat(TenantContext.getTenantId()).isEqualTo(0L);
        assertThat(TenantContext.isIgnored()).isFalse();

        TenantContext.setTenantId(1001L);
        String inner = TenantContext.executeAsTenant(1002L, () -> {
            assertThat(TenantContext.getTenantId()).isEqualTo(1002L);
            assertThat(TenantContext.isIgnored()).isFalse();
            return TenantContext.executeIgnoringTenant(() -> {
                assertThat(TenantContext.isIgnored()).isTrue();
                return "ok";
            });
        });

        assertThat(inner).isEqualTo("ok");
        assertThat(TenantContext.getTenantId()).isEqualTo(1001L);
        assertThat(TenantContext.isIgnored()).isFalse();

        assertThatThrownBy(() -> TenantContext.executeAsTenant(2001L, () -> {
            assertThat(TenantContext.getTenantId()).isEqualTo(2001L);
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(TenantContext.getTenantId()).isEqualTo(1001L);
    }

    @Test
    @DisplayName("TenantProperties.isIgnoredTable strips backticks, quotes, schema prefixes, and ignores case")
    void ignoreTableNormalizationHandlesMysqlAndPostgresQuoting() {
        TenantProperties props = new TenantProperties();
        assertThat(props.isIgnoredTable("bf_tenant_account")).isTrue();
        assertThat(props.isIgnoredTable("`BF_TENANT_ACCOUNT`")).isTrue();
        assertThat(props.isIgnoredTable("\"bf_iam_permission\"")).isTrue();
        assertThat(props.isIgnoredTable("public.bf_iam_role_permission")).isTrue();
        assertThat(props.isIgnoredTable("`bootfather`.`bf_framework_metadata`")).isTrue();
        assertThat(props.isIgnoredTable("flyway_schema_history")).isTrue();
        assertThat(props.isIgnoredTable("bf_infra_param")).isFalse();
    }
}
