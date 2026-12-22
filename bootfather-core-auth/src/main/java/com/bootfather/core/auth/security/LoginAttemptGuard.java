package com.bootfather.core.auth.security;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.exception.BootFatherException;
import java.time.Duration;
import java.util.Locale;

/**
 * 防暴力破解登录失败计数与临时锁定守卫（等保三级要求）。
 *
 * <p>使用 {@link MultiLevelCacheService#incrementAndExpire} 原子计数器绕过 L1 本地缓存，
 * 避免多节点集群下失败计数回退，并规范化 {@code trim().toLowerCase()} 杜绝 MySQL PAD SPACE 尾随空格绕过。</p>
 */
public class LoginAttemptGuard {

    private final MultiLevelCacheService cacheService;
    private final SecurityBaselineProperties properties;

    public LoginAttemptGuard(MultiLevelCacheService cacheService, SecurityBaselineProperties properties) {
        this.cacheService = cacheService;
        this.properties = properties;
    }

    /**
     * 检查账号当前是否处于失败锁定状态，若已锁定则立即拒绝并抛出 HTTP 423 业务异常。
     *
     * @param tenantId 租户 ID
     * @param username 登录账号
     */
    public void assertNotLocked(Long tenantId, String username) {
        int failures = currentFailureCount(tenantId, username);
        if (failures >= properties.getMaxLoginFailures()) {
            throw new BootFatherException(StandardErrorCode.AUTH_ACCOUNT_LOCKED,
                    "连续登录失败已达 " + properties.getMaxLoginFailures()
                            + " 次，账号已锁定 " + properties.getLockDurationMinutes() + " 分钟");
        }
    }

    /**
     * 记录一次登录失败并原子累加计数。
     *
     * @param tenantId 租户 ID
     * @param username 登录账号
     * @return 更新后的连续失败次数
     */
    public int recordFailure(Long tenantId, String username) {
        String key = buildKey(tenantId, username);
        long next = cacheService.incrementAndExpire(key, Duration.ofMinutes(properties.getLockDurationMinutes()));
        return (int) Math.min(Integer.MAX_VALUE, next);
    }

    /**
     * 登录成功后清零失败计数。
     *
     * @param tenantId 租户 ID
     * @param username 登录账号
     */
    public void clearFailures(Long tenantId, String username) {
        String key = buildKey(tenantId, username);
        cacheService.evictCounter(key);
        cacheService.evict(key);
    }

    public int currentFailureCount(Long tenantId, String username) {
        return (int) Math.min(Integer.MAX_VALUE, cacheService.getCounter(buildKey(tenantId, username)));
    }

    private String buildKey(Long tenantId, String username) {
        long safeTenant = tenantId == null ? 0L : tenantId;
        String normalized = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        return "auth:login-fail:" + safeTenant + ":" + normalized;
    }
}
