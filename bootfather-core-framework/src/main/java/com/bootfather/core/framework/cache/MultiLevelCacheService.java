package com.bootfather.core.framework.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Collections;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RBucket;
import org.redisson.api.RScript;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

/**
 * L1（Caffeine 本地堆内缓存）+ L2（Redisson 分布式缓存）多级缓存服务。
 *
 * <p>为何使用 JSON 文本（{@link StringCodec} + Jackson 3）写入 Redis：
 * 彻底杜绝 JDK 原生反序列化安全漏洞与跨版本类字段变更导致的缓存雪崩，并方便运维在 Redis CLI 直接排查；
 * 集群部署时在 {@link #put}、{@link #evict}、{@link #getAndDelete}、{@link #clearL1} 中通过 Redisson
 * {@code RTopic("bf:cluster:cache:evict")} 广播跨节点 L1 失效事件（按实例 ID 自动忽略自身广播）。</p>
 */
public class MultiLevelCacheService {

    /** 集群多节点 L1 Caffeine 缓存失效广播主题。 */
    public static final String CLUSTER_EVICT_TOPIC = "bf:cluster:cache:evict";

    private static final Logger log = LoggerFactory.getLogger(MultiLevelCacheService.class);
    private static final String OP_KEY = "KEY";
    private static final String OP_ALL = "ALL";
    private static final String LUA_INCR_AND_PEXPIRE =
            "local c = redis.call('INCR', KEYS[1]); redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[1])); return c;";

    private final Cache<String, L1Entry> l1Cache;
    private final Cache<String, LocalCounterEntry> localCounters;
    private final Object localAtomicMonitor = new Object();
    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;
    private final String keyPrefix;
    private final long defaultL1TtlNanos;
    private final String nodeInstanceId;
    private volatile Integer topicListenerId;

    public MultiLevelCacheService(RedissonClient redissonClient,
                                  ObjectMapper objectMapper,
                                  String keyPrefix,
                                  long l1MaxEntries,
                                  Duration l1Ttl) {
        this.redissonClient = redissonClient;
        this.objectMapper = objectMapper;
        this.keyPrefix = keyPrefix;
        this.defaultL1TtlNanos = (l1Ttl == null || l1Ttl.isNegative() || l1Ttl.isZero())
                ? Duration.ofSeconds(60).toNanos()
                : l1Ttl.toNanos();
        this.nodeInstanceId = UUID.randomUUID().toString();
        this.l1Cache = Caffeine.newBuilder()
                .maximumSize(l1MaxEntries)
                .expireAfter(new Expiry<String, L1Entry>() {
                    @Override
                    public long expireAfterCreate(String key, L1Entry value, long currentTime) {
                        return value.ttlNanos();
                    }

                    @Override
                    public long expireAfterUpdate(String key, L1Entry value, long currentTime, long currentDuration) {
                        return value.ttlNanos();
                    }

                    @Override
                    public long expireAfterRead(String key, L1Entry value, long currentTime, long currentDuration) {
                        return currentDuration;
                    }
                })
                .recordStats()
                .build();
        this.localCounters = Caffeine.newBuilder()
                .maximumSize(Math.max(1000L, l1MaxEntries))
                .expireAfter(new Expiry<String, LocalCounterEntry>() {
                    @Override
                    public long expireAfterCreate(String key, LocalCounterEntry value, long currentTime) {
                        return value.ttlNanos();
                    }

                    @Override
                    public long expireAfterUpdate(String key, LocalCounterEntry value, long currentTime,
                                                  long currentDuration) {
                        return value.ttlNanos();
                    }

                    @Override
                    public long expireAfterRead(String key, LocalCounterEntry value, long currentTime,
                                                long currentDuration) {
                        return currentDuration;
                    }
                })
                .build();
        subscribeClusterEvictTopic();
    }

    /**
     * 依次从 L1 与 L2 读取并反序列化对象。
     *
     * @param key  逻辑缓存键
     * @param type 目标类型
     * @param <T>  类型参数
     * @return 命中时返回对象
     */
    public <T> Optional<T> get(String key, Class<T> type) {
        String fullKey = qualify(key);
        L1Entry entry = l1Cache.getIfPresent(fullKey);
        String json = (entry != null && System.nanoTime() < entry.expiresAtNanos()) ? entry.json() : null;
        if (json == null && entry != null) {
            l1Cache.invalidate(fullKey);
        }
        if (json == null && redissonClient != null) {
            RBucket<String> bucket = redissonClient.getBucket(fullKey, StringCodec.INSTANCE);
            json = bucket.get();
            if (json != null) {
                // 回填 L1 时严格对齐 Redis 剩余 TTL，防止短 TTL 键在 L2 过期后滞留本地堆内缓存
                long remainMs = bucket.remainTimeToLive();
                if (remainMs == -2L || remainMs == 0L) {
                    return Optional.empty();
                }
                long ttlNanos = remainMs > 0L
                        ? Math.min(defaultL1TtlNanos, Duration.ofMillis(remainMs).toNanos())
                        : defaultL1TtlNanos;
                l1Cache.put(fullKey, new L1Entry(json, ttlNanos, System.nanoTime() + ttlNanos));
            }
        }
        if (json == null) {
            return Optional.empty();
        }
        return Optional.of(objectMapper.readValue(json, type));
    }

    /**
     * 写入 L1 与 L2 缓存；单机无 Redis 时严格遵守调用方 {@code ttl}，启用 Redis 时自动向集群其余节点广播 L1 失效。
     *
     * @param key   逻辑缓存键
     * @param value 待缓存对象
     * @param ttl   过期时间
     */
    public void put(String key, Object value, Duration ttl) {
        String fullKey = qualify(key);
        String json = objectMapper.writeValueAsString(value);
        long l1Nanos = resolveL1TtlNanos(ttl);
        Duration effectiveTtl = (ttl == null || ttl.isNegative() || ttl.isZero())
                ? Duration.ofNanos(l1Nanos)
                : ttl;
        if (redissonClient != null) {
            // 先写 L2 再写 L1，确保 Redis 异常时本地 L1 不会产生与集群分叉的脏数据
            RBucket<String> bucket = redissonClient.getBucket(fullKey, StringCodec.INSTANCE);
            bucket.set(json, effectiveTtl);
            l1Cache.put(fullKey, new L1Entry(json, l1Nanos, System.nanoTime() + l1Nanos));
            publishClusterEvict(OP_KEY, fullKey);
        } else {
            l1Cache.put(fullKey, new L1Entry(json, l1Nanos, System.nanoTime() + l1Nanos));
        }
    }

    /**
     * 原子读取并删除一次性缓存条目（用于图形验证码、OAuth {@code state}、临时绑定票据，杜绝并发重放）。
     *
     * @param key  逻辑缓存键
     * @param type 目标类型
     * @param <T>  类型参数
     * @return 若存在且未过期则返回对象并立即删除
     */
    public <T> Optional<T> getAndDelete(String key, Class<T> type) {
        String fullKey = qualify(key);
        String json;
        if (redissonClient != null) {
            RBucket<String> bucket = redissonClient.getBucket(fullKey, StringCodec.INSTANCE);
            json = bucket.getAndDelete();
            l1Cache.invalidate(fullKey);
            publishClusterEvict(OP_KEY, fullKey);
        } else {
            L1Entry removed = l1Cache.asMap().remove(fullKey);
            json = (removed != null && System.nanoTime() < removed.expiresAtNanos()) ? removed.json() : null;
        }
        if (json == null) {
            return Optional.empty();
        }
        return Optional.of(objectMapper.readValue(json, type));
    }

    /**
     * 原子递增分布式/本地计数器并刷新过期时间（绕过 L1 避免多节点计数回退，适用于登录防爆破等安全计数）。
     *
     * @param key 逻辑计数器键
     * @param ttl 过期窗口
     * @return 递增后的最新计数值
     */
    public long incrementAndExpire(String key, Duration ttl) {
        String fullKey = qualifyCounter(key);
        Duration effectiveTtl = (ttl == null || ttl.isNegative() || ttl.isZero()) ? Duration.ofMinutes(15) : ttl;
        if (redissonClient != null) {
            // 通过单次 Redis Lua 脚本原子执行 INCR + PEXPIRE，防止两次网络往返中途断联导致永久锁定（TTL=-1）
            Number result = redissonClient.getScript(StringCodec.INSTANCE).eval(
                    RScript.Mode.READ_WRITE,
                    LUA_INCR_AND_PEXPIRE,
                    RScript.ReturnType.LONG,
                    Collections.singletonList(fullKey),
                    String.valueOf(Math.max(1L, effectiveTtl.toMillis())));
            return result == null ? 1L : result.longValue();
        }
        long ttlNanos = effectiveTtl.toNanos();
        long now = System.nanoTime();
        synchronized (localAtomicMonitor) {
            LocalCounterEntry current = localCounters.getIfPresent(fullKey);
            long nextVal = (current != null && now < current.expiresAtNanos()) ? current.count() + 1L : 1L;
            localCounters.put(fullKey, new LocalCounterEntry(nextVal, ttlNanos, now + ttlNanos));
            return nextVal;
        }
    }

    /**
     * 读取当前原子计数器值（过期或不存在返回 {@code 0L}）。
     *
     * @param key 逻辑计数器键
     * @return 当前计数值
     */
    public long getCounter(String key) {
        String fullKey = qualifyCounter(key);
        if (redissonClient != null) {
            RAtomicLong counter = redissonClient.getAtomicLong(fullKey);
            return counter.isExists() ? counter.get() : 0L;
        }
        long now = System.nanoTime();
        synchronized (localAtomicMonitor) {
            LocalCounterEntry current = localCounters.getIfPresent(fullKey);
            if (current == null || now >= current.expiresAtNanos()) {
                if (current != null) {
                    localCounters.invalidate(fullKey);
                }
                return 0L;
            }
            return current.count();
        }
    }

    /**
     * 清除原子计数器（例如登录成功后重置失败计数）。
     *
     * @param key 逻辑计数器键
     */
    public void evictCounter(String key) {
        String fullKey = qualifyCounter(key);
        localCounters.invalidate(fullKey);
        if (redissonClient != null) {
            redissonClient.getAtomicLong(fullKey).delete();
        }
    }

    /**
     * 原子占位（仅当键不存在或已过期时写入成功，用于多副本 Cron 秒级时间槽去重等场景）。
     *
     * @param key   逻辑键
     * @param value 占位值
     * @param ttl   占位有效期
     * @return 首次抢占成功返回 {@code true}，已存在返回 {@code false}
     */
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        String fullKey = qualify(key);
        Duration effectiveTtl = (ttl == null || ttl.isNegative() || ttl.isZero()) ? Duration.ofSeconds(2) : ttl;
        if (redissonClient != null) {
            RBucket<String> bucket = redissonClient.getBucket(fullKey, StringCodec.INSTANCE);
            return bucket.setIfAbsent(value, effectiveTtl);
        }
        long ttlNanos = effectiveTtl.toNanos();
        long now = System.nanoTime();
        synchronized (localAtomicMonitor) {
            L1Entry existing = l1Cache.getIfPresent(fullKey);
            if (existing != null && now < existing.expiresAtNanos()) {
                return false;
            }
            l1Cache.put(fullKey, new L1Entry(value, ttlNanos, now + ttlNanos));
            return true;
        }
    }

    /**
     * 读取缓存，未命中时执行加载器并回填两级缓存。
     *
     * @param key    逻辑缓存键
     * @param type   目标类型
     * @param ttl    过期时间
     * @param loader 回源加载器
     * @param <T>    返回值类型
     * @return 缓存或加载结果
     */
    public <T> T getOrLoad(String key, Class<T> type, Duration ttl, Supplier<T> loader) {
        Optional<T> existing = get(key, type);
        if (existing.isPresent()) {
            return existing.get();
        }
        T loaded = loader.get();
        if (loaded != null) {
            put(key, loaded, ttl);
        }
        return loaded;
    }

    /**
     * 清除 L1 与 L2 缓存条目，并在启用 Redis 时向集群其他节点广播 L1 失效事件。
     *
     * @param key 逻辑缓存键
     */
    public void evict(String key) {
        String fullKey = qualify(key);
        if (redissonClient != null) {
            // 先删 L2 再清本节点 L1，防止并发读在 L2 删除前将旧值回填至本节点 L1（本节点会忽略自身广播）
            redissonClient.getBucket(fullKey, StringCodec.INSTANCE).delete();
            l1Cache.invalidate(fullKey);
            publishClusterEvict(OP_KEY, fullKey);
        } else {
            l1Cache.invalidate(fullKey);
        }
    }

    /**
     * 指示当前是否启用了 L2 分布式缓存。
     *
     * @return 启用 Redisson 返回 {@code true}
     */
    public boolean isDistributedEnabled() {
        return redissonClient != null;
    }

    /**
     * 采集当前 L1 Caffeine 命中率与 L2 Redisson 连接状态快照（供运维监控面板使用）。
     *
     * @return 多级缓存运行时统计快照
     */
    public CacheRuntimeStats snapshotStats() {
        CacheStats stats = l1Cache.stats();
        long l2Keys = -1L;
        if (redissonClient != null) {
            try {
                l2Keys = redissonClient.getKeys().count();
            } catch (Exception ignored) {
                l2Keys = -1L;
            }
        }
        return new CacheRuntimeStats(
                l1Cache.estimatedSize(),
                stats.hitRate(),
                stats.hitCount(),
                stats.missCount(),
                stats.evictionCount(),
                redissonClient != null,
                keyPrefix,
                l2Keys
        );
    }

    /**
     * 清空本节点 L1 本地 Caffeine 缓存并向集群其他节点广播 L1 全量刷新通知（不影响 Redis L2 会话数据）。
     */
    public void clearL1() {
        l1Cache.invalidateAll();
        publishClusterEvict(OP_ALL, "*");
    }

    /**
     * {@link #clearL1()} 的语义别名：清空本地 L1 缓存并通知集群其余实例同步失效。
     */
    public void clearLocal() {
        clearL1();
    }

    /**
     * 获取当前节点实例唯一标识（用于集群广播回环自忽略）。
     *
     * @return 实例标识
     */
    public String getNodeInstanceId() {
        return nodeInstanceId;
    }

    /**
     * 应用关闭时注销集群广播监听器，避免连接池释放期间产生孤立回调。
     */
    @PreDestroy
    public void shutdownListener() {
        Integer id = this.topicListenerId;
        if (redissonClient != null && id != null) {
            try {
                redissonClient.getTopic(CLUSTER_EVICT_TOPIC, StringCodec.INSTANCE).removeListener(id);
            } catch (Exception ex) {
                log.debug("Failed to detach cluster cache evict listener: {}", ex.getMessage());
            } finally {
                this.topicListenerId = null;
            }
        }
    }

    private void subscribeClusterEvictTopic() {
        if (redissonClient == null) {
            return;
        }
        try {
            RTopic topic = redissonClient.getTopic(CLUSTER_EVICT_TOPIC, StringCodec.INSTANCE);
            this.topicListenerId = topic.addListener(String.class, (channel, msg) -> handleClusterEvictMessage(msg));
        } catch (Exception ex) {
            // Redis 未就绪或模拟客户端不支持订阅时安全退化为单节点模式
            log.warn("Cluster L1 cache invalidation subscription skipped: {}", ex.getMessage());
        }
    }

    private void publishClusterEvict(String op, String target) {
        if (redissonClient == null) {
            return;
        }
        try {
            RTopic topic = redissonClient.getTopic(CLUSTER_EVICT_TOPIC, StringCodec.INSTANCE);
            topic.publish(nodeInstanceId + "|" + op + "|" + target);
        } catch (Exception ex) {
            log.debug("Cluster L1 cache evict broadcast skipped: {}", ex.getMessage());
        }
    }

    private void handleClusterEvictMessage(String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        int firstSep = message.indexOf('|');
        int secondSep = firstSep > 0 ? message.indexOf('|', firstSep + 1) : -1;
        if (firstSep <= 0 || secondSep <= firstSep) {
            return;
        }
        String senderId = message.substring(0, firstSep);
        if (nodeInstanceId.equals(senderId)) {
            return;
        }
        String op = message.substring(firstSep + 1, secondSep);
        String target = message.substring(secondSep + 1);
        if (OP_ALL.equals(op)) {
            l1Cache.invalidateAll();
        } else if (OP_KEY.equals(op) && !target.isBlank()) {
            l1Cache.invalidate(target);
        }
    }

    private long resolveL1TtlNanos(Duration requestedTtl) {
        long reqNanos = (requestedTtl == null || requestedTtl.isNegative() || requestedTtl.isZero())
                ? defaultL1TtlNanos
                : requestedTtl.toNanos();
        // 单机无 Redis 模式必须严格按调用方 TTL 过期（避免 15m 锁定或 120s 验证码被 60s L1 提前截断）；
        // 集群 Redis 模式取 min(l1Ttl, requestedTtl) 防止短 TTL 键在 L1 超期残留。
        return redissonClient == null ? reqNanos : Math.min(defaultL1TtlNanos, reqNanos);
    }

    private String qualify(String key) {
        return keyPrefix + ":cache:" + key;
    }

    private String qualifyCounter(String key) {
        return keyPrefix + ":counter:" + key;
    }

    private record L1Entry(String json, long ttlNanos, long expiresAtNanos) {
    }

    private record LocalCounterEntry(long count, long ttlNanos, long expiresAtNanos) {
    }

    /**
     * 多级缓存运行时统计视图。
     */
    public record CacheRuntimeStats(
            long l1EstimatedSize,
            double l1HitRate,
            long l1HitCount,
            long l1MissCount,
            long l1EvictionCount,
            boolean l2DistributedEnabled,
            String keyPrefix,
            long l2ApproxKeyCount
    ) {
    }
}
