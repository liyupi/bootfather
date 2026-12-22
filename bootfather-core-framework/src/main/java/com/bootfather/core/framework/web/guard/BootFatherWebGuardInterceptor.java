package com.bootfather.core.framework.web.guard;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.datascope.DataScope;
import com.bootfather.core.framework.datascope.DataScopeContext;
import com.bootfather.core.framework.exception.BootFatherException;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.redisson.api.RBucket;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.ContentCachingRequestWrapper;

/**
 * 声明式 Web 防护与审计拦截器（统一驱动 {@link RateLimit}、{@link RepeatSubmit} 与 {@link OperationLog}）。
 *
 * <p>在线部署优先使用 Redisson 实现多实例集群一致的限流与防重提交；
 * 无 Redis 或离线单机模式下自动降级至 Caffeine 本地堆内窗口计数，零配置即可开箱生效。</p>
 */
public class BootFatherWebGuardInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(BootFatherWebGuardInterceptor.class);
    private static final String ATTR_START_NANOS = BootFatherWebGuardInterceptor.class.getName() + ".startNanos";
    private static final String ATTR_DATASCOPE_ACTIVE = BootFatherWebGuardInterceptor.class.getName() + ".dataScopeActive";
    private static final String ATTR_DATASCOPE_PREV = BootFatherWebGuardInterceptor.class.getName() + ".dataScopePrev";
    private static final String LUA_RATE_LIMIT_INCR =
            "local c = redis.call('INCR', KEYS[1]); "
                    + "if c == 1 or redis.call('PTTL', KEYS[1]) < 0 then "
                    + "redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[1])); end; return c;";

    private final RedissonClient redissonClient;
    private final OperatorContextProvider operatorContextProvider;
    private final OperationLogRecorder operationLogRecorder;
    private final String keyPrefix;
    private final boolean trustForwardHeaders;

    private final Cache<String, LocalWindowCounter> localRateWindows = Caffeine.newBuilder()
            .maximumSize(50_000)
            .expireAfterWrite(Duration.ofMinutes(10))
            .build();

    private final Cache<String, Long> localRepeatLocks = Caffeine.newBuilder()
            .maximumSize(50_000)
            .expireAfterWrite(Duration.ofMinutes(2))
            .build();

    /**
     * 构造默认安全模式拦截器（默认不信任客户端伪造的 {@code X-Forwarded-For}）。
     *
     * @param redissonClient          可选 Redisson 客户端
     * @param operatorContextProvider 可选操作人上下文提供器
     * @param operationLogRecorder    可选审计记录器
     * @param keyPrefix               缓存键前缀
     */
    public BootFatherWebGuardInterceptor(RedissonClient redissonClient,
                                         OperatorContextProvider operatorContextProvider,
                                         OperationLogRecorder operationLogRecorder,
                                         String keyPrefix) {
        this(redissonClient, operatorContextProvider, operationLogRecorder, keyPrefix, false);
    }

    /**
     * 完整构造器，支持显式配置是否信任上游反代透传的 {@code X-Forwarded-For}。
     *
     * @param redissonClient          可选 Redisson 客户端
     * @param operatorContextProvider 可选操作人上下文提供器
     * @param operationLogRecorder    可选审计记录器
     * @param keyPrefix               缓存键前缀
     * @param trustForwardHeaders     是否信任 {@code X-Forwarded-For}
     */
    public BootFatherWebGuardInterceptor(RedissonClient redissonClient,
                                         OperatorContextProvider operatorContextProvider,
                                         OperationLogRecorder operationLogRecorder,
                                         String keyPrefix,
                                         boolean trustForwardHeaders) {
        this.redissonClient = redissonClient;
        this.operatorContextProvider = operatorContextProvider;
        this.operationLogRecorder = operationLogRecorder;
        this.keyPrefix = (keyPrefix == null || keyPrefix.isBlank()) ? "bootfather" : keyPrefix;
        this.trustForwardHeaders = trustForwardHeaders;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        request.setAttribute(ATTR_START_NANOS, System.nanoTime());

        RateLimit rateLimit = handlerMethod.getMethodAnnotation(RateLimit.class);
        if (rateLimit != null) {
            enforceRateLimit(request, handlerMethod, rateLimit);
        }

        RepeatSubmit repeatSubmit = handlerMethod.getMethodAnnotation(RepeatSubmit.class);
        if (repeatSubmit != null) {
            enforceRepeatSubmit(request, handlerMethod, repeatSubmit);
        }

        DataScope dataScope = handlerMethod.getMethodAnnotation(DataScope.class);
        if (dataScope == null) {
            dataScope = handlerMethod.getBeanType().getAnnotation(DataScope.class);
        }
        if (dataScope != null) {
            request.setAttribute(ATTR_DATASCOPE_ACTIVE, Boolean.TRUE);
            request.setAttribute(ATTR_DATASCOPE_PREV, DataScopeContext.getActiveRule());
            DataScopeContext.setActiveRule(DataScopeContext.DataScopeRule.fromAnnotation(dataScope));
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request,
                                HttpServletResponse response,
                                Object handler,
                                Exception ex) {
        if (Boolean.TRUE.equals(request.getAttribute(ATTR_DATASCOPE_ACTIVE))) {
            Object prev = request.getAttribute(ATTR_DATASCOPE_PREV);
            DataScopeContext.setActiveRule(prev instanceof DataScopeContext.DataScopeRule rule ? rule : null);
        }
        if (!(handler instanceof HandlerMethod handlerMethod) || operationLogRecorder == null) {
            return;
        }
        OperationLog annotation = handlerMethod.getMethodAnnotation(OperationLog.class);
        if (annotation == null) {
            return;
        }

        long durationMs = 0L;
        Object startAttr = request.getAttribute(ATTR_START_NANOS);
        if (startAttr instanceof Long startNanos) {
            durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        }

        Long tenantId = operatorContextProvider != null ? operatorContextProvider.currentTenantId() : 0L;
        Long operatorId = operatorContextProvider != null
                ? operatorContextProvider.currentUserId().orElse(null) : null;
        String operatorName = operatorContextProvider != null
                ? operatorContextProvider.currentUsername().orElse("anonymous") : "anonymous";
        boolean success = ex == null && response.getStatus() < 400;
        String baseDesc = annotation.description().isBlank() ? annotation.action() : annotation.description();
        String detail = success
                ? baseDesc + " (" + durationMs + "ms)"
                : baseDesc + " 失败 (" + durationMs + "ms): "
                + (ex != null ? ex.getMessage() : "HTTP " + response.getStatus());

        try {
            operationLogRecorder.record(new OperationLogRecorder.OperationLogRecord(
                    tenantId,
                    operatorId,
                    operatorName,
                    annotation.module(),
                    annotation.action(),
                    request.getMethod(),
                    request.getRequestURI(),
                    resolveClientIp(request),
                    success,
                    durationMs,
                    detail
            ));
        } catch (Exception recordEx) {
            // 审计落库异常严格隔离，避免反向影响已完成的主业务接口响应
            log.warn("Failed to persist declarative @OperationLog for {}: {}",
                    request.getRequestURI(), recordEx.getMessage());
        }
    }

    private void enforceRateLimit(HttpServletRequest request, HandlerMethod handlerMethod, RateLimit limit) {
        int maxRequests = Math.max(1, limit.maxRequests());
        int windowSeconds = Math.max(1, limit.windowSeconds());
        String subjectKey = switch (limit.keyScope()) {
            case GLOBAL -> "global";
            case USER -> operatorContextProvider != null
                    ? operatorContextProvider.currentUserId()
                    .map(id -> "u:" + id)
                    .orElseGet(() -> "ip:" + resolveClientIp(request))
                    : "ip:" + resolveClientIp(request);
            case IP -> "ip:" + resolveClientIp(request);
        };
        String methodSig = handlerMethod.getBeanType().getSimpleName() + "." + handlerMethod.getMethod().getName();
        long bucketSlot = (System.currentTimeMillis() / 1000L) / windowSeconds;
        String key = keyPrefix + ":ratelimit:" + methodSig + ":" + subjectKey + ":" + bucketSlot;

        long count = incrementCounter(key, windowSeconds);
        if (count > maxRequests) {
            String message = limit.message().isBlank()
                    ? StandardErrorCode.RATE_LIMITED.defaultMessage()
                    : limit.message();
            throw new BootFatherException(StandardErrorCode.RATE_LIMITED, message);
        }
    }

    private long incrementCounter(String key, int windowSeconds) {
        if (redissonClient != null) {
            try {
                // 单次 Lua 脚本原子递增并补齐窗口过期时间，消除 INCR 与 EXPIRE 之间崩溃导致的永久 429 限流锁死
                long ttlMs = (windowSeconds + 1L) * 1000L;
                Number current = redissonClient.getScript(StringCodec.INSTANCE).eval(
                        RScript.Mode.READ_WRITE,
                        LUA_RATE_LIMIT_INCR,
                        RScript.ReturnType.LONG,
                        Collections.singletonList(key),
                        String.valueOf(ttlMs));
                return current == null ? 1L : current.longValue();
            } catch (Exception ex) {
                log.debug("Redisson rate-limit fallback to local counter for {}: {}", key, ex.getMessage());
            }
        }
        long nowSec = System.currentTimeMillis() / 1000L;
        LocalWindowCounter local = localRateWindows.get(key, k -> new LocalWindowCounter(nowSec, new AtomicInteger(0)));
        if (nowSec - local.windowStartEpochSec() >= windowSeconds) {
            LocalWindowCounter refreshed = new LocalWindowCounter(nowSec, new AtomicInteger(1));
            localRateWindows.put(key, refreshed);
            return 1L;
        }
        return local.count().incrementAndGet();
    }

    private void enforceRepeatSubmit(HttpServletRequest request, HandlerMethod handlerMethod, RepeatSubmit rule) {
        long intervalMs = Math.max(200L, rule.intervalMs());
        String actor = operatorContextProvider != null
                ? operatorContextProvider.currentUserId().map(String::valueOf).orElseGet(() -> resolveClientIp(request))
                : resolveClientIp(request);
        String bodyHash = resolveBodyHash(request);
        String rawFingerprint = actor + "|" + request.getMethod() + "|" + request.getRequestURI()
                + "|" + (request.getQueryString() == null ? "" : request.getQueryString())
                + "|" + handlerMethod.getMethod().getName()
                + "|" + bodyHash;
        String key = keyPrefix + ":repeatsubmit:" + sha256Short(rawFingerprint);

        boolean acquired = acquireRepeatGuard(key, intervalMs);
        if (!acquired) {
            String message = rule.message().isBlank() ? "操作过于频繁，请勿重复提交" : rule.message();
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, message);
        }
    }

    private boolean acquireRepeatGuard(String key, long intervalMs) {
        if (redissonClient != null) {
            try {
                RBucket<String> bucket = redissonClient.getBucket(key, StringCodec.INSTANCE);
                return bucket.setIfAbsent("1", Duration.ofMillis(intervalMs));
            } catch (Exception ex) {
                log.debug("Redisson repeat-submit fallback to local guard for {}: {}", key, ex.getMessage());
            }
        }
        long nowMs = System.currentTimeMillis();
        synchronized (localRepeatLocks) {
            Long expiresAt = localRepeatLocks.getIfPresent(key);
            if (expiresAt != null && expiresAt > nowMs) {
                return false;
            }
            localRepeatLocks.put(key, nowMs + intervalMs);
            return true;
        }
    }

    private String resolveClientIp(HttpServletRequest request) {
        if (trustForwardHeaders) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                for (String part : forwarded.split(",")) {
                    String candidate = part.trim();
                    if (!candidate.isEmpty()) {
                        return candidate;
                    }
                }
            }
        }
        return request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
    }

    private String resolveBodyHash(HttpServletRequest request) {
        byte[] bytes = extractCachedBodyBytes(request);
        if (bytes != null && bytes.length > 0) {
            return sha256Short(bytes);
        }
        String contentType = request.getContentType();
        if (contentType != null && contentType.toLowerCase(Locale.ROOT).contains("application/x-www-form-urlencoded")) {
            java.util.Map<String, String[]> params = request.getParameterMap();
            if (params != null && !params.isEmpty()) {
                String canonical = params.entrySet().stream()
                        .sorted(java.util.Map.Entry.comparingByKey())
                        .map(e -> e.getKey() + "=" + String.join(",", e.getValue() == null ? new String[0] : e.getValue()))
                        .collect(java.util.stream.Collectors.joining("&"));
                return sha256Short(canonical);
            }
        }
        return "";
    }

    private byte[] extractCachedBodyBytes(ServletRequest request) {
        ServletRequest current = request;
        while (current != null) {
            if (current instanceof CachedBodyHttpServletRequest cached) {
                return cached.getCachedBodyBytes();
            }
            if (current instanceof ContentCachingRequestWrapper wrapper) {
                return wrapper.getContentAsByteArray();
            }
            if (current instanceof ServletRequestWrapper wrapper) {
                current = wrapper.getRequest();
            } else {
                break;
            }
        }
        return null;
    }

    private String sha256Short(String value) {
        return sha256Short(value.getBytes(StandardCharsets.UTF_8));
    }

    private String sha256Short(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(digest).substring(0, 24);
        } catch (Exception ex) {
            return Integer.toHexString(java.util.Arrays.hashCode(bytes));
        }
    }

    private record LocalWindowCounter(long windowStartEpochSec, AtomicInteger count) {
    }
}
