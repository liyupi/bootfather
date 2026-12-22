package com.bootfather.core.framework.sensitive;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link Sensitive} Jackson 3 DTO 字段脱敏与策略单元测试。
 */
class SensitiveMaskingTest {

    record CustomerDto(
            @Sensitive(SensitiveStrategy.PHONE) String phone,
            @Sensitive(SensitiveStrategy.ID_CARD) String idCard,
            @Sensitive(SensitiveStrategy.EMAIL) String email,
            @Sensitive(SensitiveStrategy.BANK_CARD) String bankCard,
            @Sensitive(SensitiveStrategy.ADDRESS) String address,
            @Sensitive(SensitiveStrategy.NAME) String fullName,
            @Sensitive(value = SensitiveStrategy.PHONE, bypassRoles = {"AUDITOR_RAW"}) String auditablePhone,
            String plainNote
    ) {
    }

    @Test
    @DisplayName("@Sensitive automatically masks all 6 strategies during Jackson 3 JSON serialization")
    void sensitiveAnnotationMasksAllStrategies() {
        JsonMapper mapper = JsonMapper.builder().build();
        CustomerDto dto = new CustomerDto(
                "13800138000",
                "110101199001011234",
                "alice.chen@bootfather.com",
                "6222021001123456789",
                "上海市浦东新区张江高科技园区博云路88号",
                "欧阳修明",
                "13912345678",
                "普通公开备注"
        );

        String json = mapper.writeValueAsString(dto);
        JsonNode root = mapper.readTree(json);

        assertThat(root.path("phone").asString()).isEqualTo("138****8000");
        assertThat(root.path("idCard").asString()).isEqualTo("110***********1234");
        assertThat(root.path("email").asString()).isEqualTo("al***@bootfather.com");
        assertThat(root.path("bankCard").asString()).isEqualTo("6222***********6789");
        assertThat(root.path("address").asString()).isEqualTo("上海市浦东新****");
        assertThat(root.path("fullName").asString()).isEqualTo("欧**明");
        assertThat(root.path("auditablePhone").asString()).isEqualTo("139****5678");
        assertThat(root.path("plainNote").asString()).isEqualTo("普通公开备注");
    }

    @Test
    @DisplayName("@Sensitive handles null, blank, short values safely and honors explicit bypassRoles")
    void sensitiveHandlesEdgeCasesAndRoleBypass() {
        JsonMapper mapper = JsonMapper.builder().build();
        CustomerDto blankDto = new CustomerDto(null, "", "  ", "1234", "北京", "张伟", "13912345678", null);

        JsonNode maskedNode = mapper.readTree(mapper.writeValueAsString(blankDto));
        assertThat(maskedNode.path("phone").isNull()).isTrue();
        assertThat(maskedNode.path("idCard").asString()).isEmpty();
        assertThat(maskedNode.path("email").asString()).isEqualTo("  ");
        assertThat(maskedNode.path("bankCard").asString()).isEqualTo("****");
        assertThat(maskedNode.path("address").asString()).isEqualTo("****");
        assertThat(maskedNode.path("fullName").asString()).isEqualTo("张*");
        assertThat(maskedNode.path("auditablePhone").asString()).isEqualTo("139****5678");

        String bypassedJson = SensitiveMaskingContext.executeWithRoles(
                Set.of("AUDITOR_RAW"),
                () -> mapper.writeValueAsString(blankDto));
        JsonNode bypassedNode = mapper.readTree(bypassedJson);
        // Only the field declaring bypassRoles={"AUDITOR_RAW"} outputs raw value; default fields remain masked
        assertThat(bypassedNode.path("auditablePhone").asString()).isEqualTo("13912345678");
        assertThat(bypassedNode.path("fullName").asString()).isEqualTo("张*");
    }

    record SuperAdminDto(
            @Sensitive(value = SensitiveStrategy.EMAIL, bypassRoles = {"SUPER_ADMIN"}) String email
    ) {
    }

    @Test
    @DisplayName("@Sensitive SUPER_ADMIN bypass requires platform tenant 0 and rejects spoofed sub-tenant role")
    void superAdminBypassRequiresPlatformTenant() {
        JsonMapper mapper = JsonMapper.builder().build();
        SuperAdminDto dto = new SuperAdminDto("ceo@bootfather.com");

        // Sub-tenant (tenantId=1001) claiming SUPER_ADMIN MUST remain masked
        String subTenantJson = SensitiveMaskingContext.executeWithContext(
                1001L, Set.of("SUPER_ADMIN"), () -> mapper.writeValueAsString(dto));
        assertThat(mapper.readTree(subTenantJson).path("email").asString()).isEqualTo("ce***@bootfather.com");

        // Platform tenant (tenantId=0) SUPER_ADMIN receives raw value
        String platformJson = SensitiveMaskingContext.executeWithContext(
                0L, Set.of("SUPER_ADMIN"), () -> mapper.writeValueAsString(dto));
        assertThat(mapper.readTree(platformJson).path("email").asString()).isEqualTo("ceo@bootfather.com");
    }
}
