package com.bootfather.core.framework.lock;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 基于 Redisson 4.x 的生产级分布式互斥锁实现。
 */
public class RedissonDistributedLockService implements DistributedLockService {

    private static final Logger log = LoggerFactory.getLogger(RedissonDistributedLockService.class);

    private final RedissonClient redissonClient;
    private final String keyPrefix;

    public RedissonDistributedLockService(RedissonClient redissonClient, String keyPrefix) {
        this.redissonClient = redissonClient;
        this.keyPrefix = keyPrefix;
    }

    @Override
    public <T> T executeWithLock(String lockKey, Duration waitTime, Duration leaseTime, Supplier<T> action) {
        RLock lock = redissonClient.getLock(keyPrefix + ":lock:" + lockKey);
        boolean acquired = false;
        try {
            acquired = lock.tryLock(waitTime.toMillis(), leaseTime.toMillis(), TimeUnit.MILLISECONDS);
            if (!acquired) {
                throw new BootFatherException(StandardErrorCode.LOCK_ACQUIRE_FAILED,
                        "获取分布式锁超时: " + lockKey);
            }
            return action.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BootFatherException(StandardErrorCode.LOCK_ACQUIRE_FAILED, "等待分布式锁被中断", ex);
        } finally {
            if (acquired) {
                try {
                    if (lock.isHeldByCurrentThread()) {
                        lock.unlock();
                    }
                } catch (IllegalMonitorStateException ex) {
                    log.warn("Distributed lock lease already expired before unlock: {}", lockKey);
                } catch (RuntimeException ex) {
                    log.warn("Failed to release distributed lock {}: {}", lockKey, ex.getMessage());
                }
            }
        }
    }
}
