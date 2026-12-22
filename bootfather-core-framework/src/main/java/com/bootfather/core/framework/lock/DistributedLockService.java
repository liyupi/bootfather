package com.bootfather.core.framework.lock;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * 分布式互斥锁能力缝隙（Capability Seam）。
 *
 * <p>默认由 Redisson 4.x 实现；在无 Redis 轻量单测环境下自动降级为进程内 {@link LocalFallbackLockService}，
 * 保障业务层代码对锁实现零耦合。</p>
 */
public interface DistributedLockService {

    /**
     * 在分布式互斥锁保护下执行目标逻辑。
     *
     * @param lockKey   业务锁键名（自动附加命名空间前缀）
     * @param waitTime  最大等待加锁时长
     * @param leaseTime 锁自动释放租约时长（防节点宕机死锁）
     * @param action    受保护临界区动作
     * @param <T>       返回值类型
     * @return 临界区执行结果
     */
    <T> T executeWithLock(String lockKey, Duration waitTime, Duration leaseTime, Supplier<T> action);

    /**
     * 在默认参数（等待 3 秒、租约 30 秒）下执行互斥逻辑。
     *
     * @param lockKey 业务锁键名
     * @param action  受保护临界区动作
     * @param <T>     返回值类型
     * @return 临界区执行结果
     */
    default <T> T executeWithLock(String lockKey, Supplier<T> action) {
        return executeWithLock(lockKey, Duration.ofSeconds(3), Duration.ofSeconds(30), action);
    }
}
