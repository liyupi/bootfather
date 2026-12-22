package com.bootfather.server;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 离线集成测试期间临时静默本地持久化数据库中已启用的真实云端模型（如 deepseek-chat），
 * 并在退出时无损恢复原状，避免 {@code mvn test} 误消耗开发者真实 API 额度或受外网非确定性响应干扰。
 */
final class OfflineAiProviderTestGuard implements AutoCloseable {

    private final JdbcTemplate jdbcTemplate;
    private final List<Long> disabledProviderIds;

    private OfflineAiProviderTestGuard(JdbcTemplate jdbcTemplate, List<Long> disabledProviderIds) {
        this.jdbcTemplate = jdbcTemplate;
        this.disabledProviderIds = disabledProviderIds;
    }

    static OfflineAiProviderTestGuard isolate(JdbcTemplate jdbcTemplate) {
        List<Long> externalEnabledIds = jdbcTemplate.queryForList(
                "SELECT id FROM bf_ai_provider WHERE enabled = 1 AND provider_type <> 'OFFLINE_MOCK' AND deleted = 0",
                Long.class);
        for (Long id : externalEnabledIds) {
            jdbcTemplate.update("UPDATE bf_ai_provider SET enabled = 0 WHERE id = ?", id);
        }
        return new OfflineAiProviderTestGuard(jdbcTemplate, externalEnabledIds);
    }

    @Override
    public void close() {
        for (Long id : disabledProviderIds) {
            jdbcTemplate.update("UPDATE bf_ai_provider SET enabled = 1 WHERE id = ?", id);
        }
    }
}
