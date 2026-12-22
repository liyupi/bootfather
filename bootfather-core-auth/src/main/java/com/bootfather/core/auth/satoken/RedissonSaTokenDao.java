package com.bootfather.core.auth.satoken;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.dao.SaTokenDaoDefaultImpl;
import cn.dev33.satoken.dao.auto.SaTokenDaoBySessionFollowObject;
import cn.dev33.satoken.util.SaFoxUtil;
import jakarta.annotation.PreDestroy;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.api.options.KeysScanOptions;
import org.redisson.client.codec.ByteArrayCodec;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 基于 Redisson 4.x 的多节点集群 Sa-Token 持久层实现（受 {@code bootfather.redis.enabled=true} 自动激活）。
 *
 * <p>为何对对象序列化强制施加白名单 {@link ObjectInputFilter}：
 * 即使 Redis 凭据在极端情况下受损，也绝不允许通过反序列化 Gadget 链执行任意代码，
 * 仅允许 Sa-Token 会话模型、{@code com.bootfather.core.auth.model.**} 及 JDK 基础集合类型反序列化。</p>
 */
public class RedissonSaTokenDao implements SaTokenDaoBySessionFollowObject {

    private static final Logger log = LoggerFactory.getLogger(RedissonSaTokenDao.class);
    private static final int MAX_SEARCH_KEYS = 20_000;
    private final AtomicBoolean released = new AtomicBoolean(false);
    private static final ObjectInputFilter SAFE_SESSION_FILTER = ObjectInputFilter.Config.createFilter(
            "maxdepth=12;maxrefs=4000;maxarray=10000;maxbytes=1048576;"
                    + "cn.dev33.satoken.**;com.bootfather.core.auth.model.**;"
                    + "java.lang.*;java.time.*;java.util.*;java.util.concurrent.*;"
                    + "java.util.concurrent.locks.*;java.util.concurrent.atomic.*;!*");

    private final RedissonClient redissonClient;

    public RedissonSaTokenDao(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
    }

    @Override
    public String get(String key) {
        RBucket<String> bucket = redissonClient.getBucket(key, StringCodec.INSTANCE);
        return bucket.get();
    }

    @Override
    public void set(String key, String value, long timeout) {
        if (timeout == 0 || timeout <= SaTokenDao.NOT_VALUE_EXPIRE) {
            return;
        }
        RBucket<String> bucket = redissonClient.getBucket(key, StringCodec.INSTANCE);
        if (timeout == SaTokenDao.NEVER_EXPIRE) {
            bucket.set(value);
        } else {
            bucket.set(value, Duration.ofSeconds(timeout));
        }
    }

    @Override
    public void update(String key, String value) {
        long expire = getTimeout(key);
        if (expire == SaTokenDao.NOT_VALUE_EXPIRE) {
            return;
        }
        set(key, value, expire);
    }

    @Override
    public void delete(String key) {
        redissonClient.getBucket(key, StringCodec.INSTANCE).delete();
    }

    @Override
    public long getTimeout(String key) {
        long remainMs = redissonClient.getBucket(key, StringCodec.INSTANCE).remainTimeToLive();
        if (remainMs == -1L) {
            return SaTokenDao.NEVER_EXPIRE;
        }
        if (remainMs <= 0L) {
            return SaTokenDao.NOT_VALUE_EXPIRE;
        }
        return (remainMs + 999L) / 1000L;
    }

    @Override
    public void updateTimeout(String key, long timeout) {
        if (timeout == SaTokenDao.NEVER_EXPIRE) {
            long current = getTimeout(key);
            if (current != SaTokenDao.NEVER_EXPIRE && current != SaTokenDao.NOT_VALUE_EXPIRE) {
                redissonClient.getBucket(key, StringCodec.INSTANCE).clearExpire();
            }
            return;
        }
        if (timeout <= 0L) {
            delete(key);
            return;
        }
        redissonClient.getBucket(key, StringCodec.INSTANCE).expire(Duration.ofSeconds(timeout));
    }

    @Override
    public Object getObject(String key) {
        RBucket<byte[]> bucket = redissonClient.getBucket(key, ByteArrayCodec.INSTANCE);
        byte[] bytes = bucket.get();
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        return deserializeSafely(key, bytes);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getObject(String key, Class<T> classType) {
        Object value = getObject(key);
        if (value == null) {
            return null;
        }
        if (classType == null || classType.isInstance(value)) {
            return (T) value;
        }
        return null;
    }

    @Override
    public void setObject(String key, Object object, long timeout) {
        if (timeout == 0 || timeout <= SaTokenDao.NOT_VALUE_EXPIRE) {
            return;
        }
        byte[] bytes = serialize(object);
        RBucket<byte[]> bucket = redissonClient.getBucket(key, ByteArrayCodec.INSTANCE);
        if (timeout == SaTokenDao.NEVER_EXPIRE) {
            bucket.set(bytes);
        } else {
            bucket.set(bytes, Duration.ofSeconds(timeout));
        }
    }

    @Override
    public void updateObject(String key, Object object) {
        long expire = getObjectTimeout(key);
        if (expire == SaTokenDao.NOT_VALUE_EXPIRE) {
            return;
        }
        setObject(key, object, expire);
    }

    @Override
    public void deleteObject(String key) {
        redissonClient.getBucket(key, ByteArrayCodec.INSTANCE).delete();
    }

    @Override
    public long getObjectTimeout(String key) {
        return getTimeout(key);
    }

    @Override
    public void updateObjectTimeout(String key, long timeout) {
        updateTimeout(key, timeout);
    }

    @Override
    public List<String> searchData(String prefix, String keyword, int start, int size, boolean sortType) {
        String safePrefix = escapeRedisGlob(prefix == null ? "" : prefix);
        String safeKeyword = escapeRedisGlob(keyword == null ? "" : keyword);
        String pattern = safePrefix + "*" + safeKeyword + "*";
        int safeStart = Math.max(0, start);
        // SaFoxUtil.searchList 语义：sortType=true 为正序（不反转），sortType=false 会反转整表。
        // 仅在正序（sortType=true）且指定分页上限时提前终止 SCAN，并用 LinkedHashSet 对 SCAN 重哈希可能产出的重复键去重
        int stopLimit = (sortType && size > 0)
                ? (int) Math.min(MAX_SEARCH_KEYS, (long) safeStart + size)
                : MAX_SEARCH_KEYS;
        Set<String> uniqueKeys = new LinkedHashSet<>();
        for (String key : redissonClient.getKeys().getKeys(KeysScanOptions.defaults().pattern(pattern).chunkSize(500))) {
            uniqueKeys.add(key);
            if (uniqueKeys.size() >= stopLimit) {
                break;
            }
        }
        return SaFoxUtil.searchList(new ArrayList<>(uniqueKeys), start, size, sortType);
    }

    /**
     * 对 Redis {@code SCAN MATCH} 模式中的 glob 元字符做反斜杠转义，保证 {@code keyword} 与 {@code prefix}
     * 按字面子串语义匹配（与 {@link SaTokenDaoDefaultImpl} 行为一致）。
     */
    static String escapeRedisGlob(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\\' || ch == '*' || ch == '?' || ch == '[' || ch == ']') {
                sb.append('\\');
            }
            sb.append(ch);
        }
        return sb.toString();
    }

    /**
     * Spring 上下文销毁时清理 {@link SaManager} 静态引用，防止同 JVM 切换至无 Redis 上下文后触发
     * {@code RedissonShutdownException}。
     *
     * <p>注意不可覆写 {@link SaTokenDao#destroy()} 并直接调用 {@link SaManager#setSaTokenDao}，
     * 因为 Sa-Token 在替换旧 DAO 前会回调旧 DAO 的 {@code destroy()} 引发递归栈溢出。</p>
     */
    @PreDestroy
    public void onContextClosed() {
        if (released.compareAndSet(false, true) && SaManager.getSaTokenDao() == this) {
            SaManager.setSaTokenDao(new SaTokenDaoDefaultImpl());
        }
    }

    private byte[] serialize(Object object) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(object);
            return baos.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Sa-Token 会话对象序列化失败", ex);
        }
    }

    private Object deserializeSafely(String key, byte[] bytes) {
        try (ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
             ObjectInputStream ois = new ObjectInputStream(bais)) {
            ois.setObjectInputFilter(SAFE_SESSION_FILTER);
            return ois.readObject();
        } catch (IOException | ClassNotFoundException ex) {
            log.warn("Rejected or unreadable Sa-Token session payload for key {}: {}", key, ex.getMessage());
            return null;
        }
    }
}
