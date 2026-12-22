package com.bootfather.core.framework.lock;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 进程内降级锁实现（仅用于显式关闭 Redis 的单机/轻量单元测试模式）。
 *
 * <p>为何采用固定条带锁数组（1024 条带）而非无界 {@code ConcurrentHashMap}：
 * 业务侧会持续生成一次性动态锁键（如 {@code pay:webhook:<eventId>}、{@code pay:order:<orderNo>}），
 * 固定条带锁既杜绝堆内存泄漏，又避免锁对象回收与 {@code tryLock} 之间的并发竞态。</p>
 */
public class LocalFallbackLockService implements DistributedLockService {

    private static final int STRIPE_COUNT = 1024;

    private final ReentrantLock[] stripes;

    public LocalFallbackLockService() {
        this.stripes = new ReentrantLock[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            this.stripes[i] = new ReentrantLock();
        }
    }

    @Override
    public <T> T executeWithLock(String lockKey, Duration waitTime, Duration leaseTime, Supplier<T> action) {
        String safeKey = lockKey == null ? "" : lockKey;
        ReentrantLock lock = stripes[Math.floorMod(safeKey.hashCode(), STRIPE_COUNT)];
        boolean acquired = false;
        try {
            acquired = lock.tryLock(waitTime.toMillis(), TimeUnit.MILLISECONDS);
            if (!acquired) {
                throw new BootFatherException(StandardErrorCode.LOCK_ACQUIRE_FAILED,
                        "获取本地锁超时: " + lockKey);
            }
            return action.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BootFatherException(StandardErrorCode.LOCK_ACQUIRE_FAILED, "等待本地锁被中断", ex);
        } finally {
            if (acquired && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}
