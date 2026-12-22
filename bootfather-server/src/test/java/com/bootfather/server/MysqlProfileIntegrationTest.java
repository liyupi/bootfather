package com.bootfather.server;

import com.bootfather.ai.adapter.springai.SpringAiAdapterDescriptor;
import com.bootfather.core.framework.cache.BootFatherRedisProperties;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.config.BrandProperties;
import com.bootfather.core.framework.lock.DistributedLockService;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MySQL 8 + Redis 7 真实双设施启动集成测试（验证 Flyway、Redisson 4、多级缓存、TraceId 与 OpenAPI 3.1 / Scalar）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
class MysqlProfileIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DistributedLockService lockService;

    @Autowired
    private MultiLevelCacheService cacheService;

    @Autowired
    private BrandProperties brandProperties;

    @Autowired
    private BootFatherRedisProperties redisProperties;

    @Test
    @DisplayName("MySQL profile boots cleanly, runs Flyway, serves ApiResponse + TraceId + OpenAPI 3.1 + Scalar")
    void mysqlBootAndOpenApiWork() throws Exception {
        Integer metaCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_framework_metadata WHERE deleted = 0", Integer.class);
        assertThat(metaCount).isGreaterThanOrEqualTo(2);

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/api/v1/public/meta"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.brandName").value(brandProperties.getName()))
                .andExpect(jsonPath("$.data.databaseVendor").value("MYSQL"))
                .andExpect(jsonPath("$.data.distributedCacheEnabled").value(redisProperties.isEnabled()))
                .andExpect(jsonPath("$.data.telemetryEnabled").value(false));

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").value("3.1.0"))
                .andExpect(jsonPath("$.info.title").value(brandProperties.getName() + " OpenAPI 3.1"));

        mockMvc.perform(get("/scalar"))
                .andExpect(status().is2xxSuccessful());
    }

    @Test
    @DisplayName("Redisson 4 distributed lock and L1+L2 multi-level cache operate against real Redis 7")
    void redissonLockAndMultiLevelCacheRoundTrip() {
        String locked = lockService.executeWithLock("it:mysql:lock:1", () -> "mysql-locked-ok");
        assertThat(locked).isEqualTo("mysql-locked-ok");

        assertThat(cacheService.isDistributedEnabled()).isEqualTo(redisProperties.isEnabled());
        cacheService.put("it:mysql:key", "cached-value", Duration.ofSeconds(30));
        assertThat(cacheService.get("it:mysql:key", String.class)).contains("cached-value");
        cacheService.evict("it:mysql:key");
        assertThat(cacheService.get("it:mysql:key", String.class)).isEmpty();
    }

    @Test
    @DisplayName("Spring AI 2.1.x and Spring AI Alibaba 2.1.x classes resolve cleanly in ACL module")
    void springAiAdapterResolvesCoreClasses() {
        String capabilities = SpringAiAdapterDescriptor.describeAdapterCapabilities();
        assertThat(capabilities).contains("ChatClient", "DashScopeChatModel", "StateGraph");
    }
}
