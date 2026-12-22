package com.bootfather.core.infra.notify;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.infra.service.InfraNoticeService;
import com.bootfather.core.infra.service.InfraUserMessageService;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

/**
 * 生产级多节点集群 SSE 实时推送中心（支持租户级公告广播与用户级站内信定向推送）。
 *
 * <p>核心加固项：</p>
 * <ul>
 *   <li>每 30 秒向全部活跃连接发送 SSE 注释帧 {@code :heartbeat}，防止 Nginx/SLB 反向代理空闲超时断开长连接；</li>
 *   <li>通过 Redisson {@code RTopic("bf:cluster:notice:push")} 实现跨副本扇出广播，确保用户连接到任意后端节点均可秒级收到推送；</li>
 *   <li>当 Redis 未启用或临时不可用时，无感降级为本节点本地推送，绝不影响主业务写入。</li>
 * </ul>
 */
@Component
public class NoticeSseHub {

    /** 集群实时通知与站内信 SSE 扇出 Redis Pub/Sub 通道名。 */
    public static final String CLUSTER_NOTICE_PUSH_TOPIC = "bf:cluster:notice:push";

    private static final Logger log = LoggerFactory.getLogger(NoticeSseHub.class);
    private static final long STREAM_TIMEOUT_MS = 30L * 60L * 1000L;
    private static final long HEARTBEAT_INTERVAL_SECONDS = 30L;
    private static final int MAX_SUBSCRIBERS_PER_USER = 10;
    private static final int MAX_GLOBAL_SUBSCRIBERS = 2000;

    private final Map<Long, List<Subscriber>> subscribersByTenant = new ConcurrentHashMap<>();
    private final Map<String, List<Subscriber>> subscribersByUser = new ConcurrentHashMap<>();
    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;
    private final String nodeId = UUID.randomUUID().toString();
    private final ScheduledExecutorService heartbeatScheduler;
    private final java.util.concurrent.atomic.AtomicBoolean heartbeatRunning =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile Integer clusterListenerId;

    /**
     * 单元测试或纯本地模式便捷构造器。
     */
    public NoticeSseHub() {
        this(null, null);
    }

    /**
     * Spring 自动装配构造器，支持可选 Redisson 集群扇出。
     *
     * @param redissonProvider     可选 Redisson 客户端提供器
     * @param objectMapperProvider 可选 Jackson 3 序列化器提供器
     */
    @Autowired
    public NoticeSseHub(
            ObjectProvider<RedissonClient> redissonProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        this.redissonClient = redissonProvider != null ? redissonProvider.getIfAvailable() : null;
        this.objectMapper = objectMapperProvider != null
                ? objectMapperProvider.getIfAvailable(ObjectMapper::new)
                : new ObjectMapper();
        this.heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "bf-sse-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        this.heartbeatScheduler.scheduleAtFixedRate(
                () -> {
                    // 单轮心跳未完成时跳过重叠触发，避免半开 TCP 连接堆积虚拟线程
                    if (heartbeatRunning.compareAndSet(false, true)) {
                        Thread.startVirtualThread(() -> {
                            try {
                                sendHeartbeats();
                            } finally {
                                heartbeatRunning.set(false);
                            }
                        });
                    }
                },
                HEARTBEAT_INTERVAL_SECONDS,
                HEARTBEAT_INTERVAL_SECONDS,
                TimeUnit.SECONDS);
        subscribeClusterTopic();
    }

    /**
     * 为指定租户建立一条站内通知 SSE 订阅流（仅接收租户级公告广播）。
     *
     * @param tenantId 租户主键
     * @return SSE 推送器
     */
    public SseEmitter subscribe(Long tenantId) {
        return subscribe(tenantId, null);
    }

    /**
     * 为指定租户与用户建立一条站内通知与个人站内信 SSE 实时订阅流，连接关闭或超时后自动清理。
     *
     * @param tenantId 租户主键
     * @param userId   可选登录用户主键（提供后可同时接收定向站内信推送）
     * @return SSE 推送器
     */
    public SseEmitter subscribe(Long tenantId, Long userId) {
        long safeTenant = tenantId == null ? 0L : tenantId;
        String userKey = userId != null ? userChannelKey(safeTenant, userId) : null;
        if (userKey != null) {
            evictStaleOrExcessUserSubscribers(userKey);
        }
        if (activeSubscribers() >= MAX_GLOBAL_SUBSCRIBERS) {
            throw new BootFatherException(StandardErrorCode.RATE_LIMITED,
                    "当前节点实时通知连接数已达上限，请稍后重试");
        }
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        Subscriber subscriber = new Subscriber(safeTenant, userId, emitter);

        subscribersByTenant.compute(safeTenant, (k, existing) -> {
            List<Subscriber> list = existing != null ? existing : new CopyOnWriteArrayList<>();
            list.add(subscriber);
            return list;
        });

        if (userKey != null) {
            subscribersByUser.compute(userKey, (k, existing) -> {
                List<Subscriber> list = existing != null ? existing : new CopyOnWriteArrayList<>();
                list.add(subscriber);
                return list;
            });
        }

        Runnable cleanup = () -> removeSubscriber(subscriber, userKey);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(ex -> {
            cleanup.run();
            completeQuietly(emitter);
        });

        try {
            subscriber.send(SseEmitter.event().name("connected").data("ok"));
        } catch (IOException ex) {
            cleanup.run();
            completeQuietly(emitter);
        }
        return emitter;
    }

    /**
     * 向指定租户的全部活跃管理台客户端广播最新已发布公告（集群环境下同步扇出至所有节点）。
     *
     * @param tenantId 租户主键
     * @param notice   公告摘要
     */
    public void broadcast(Long tenantId, InfraNoticeService.NoticeSummary notice) {
        if (notice == null) {
            return;
        }
        long safeTenant = tenantId == null ? 0L : tenantId;
        deliverNoticeLocally(safeTenant, notice);
        publishClusterPush("NOTICE", safeTenant, null, notice);
    }

    /**
     * 向指定租户内的单个目标用户定向推送最新个人站内信提醒（集群环境下同步扇出至所有节点）。
     *
     * @param tenantId 租户主键
     * @param userId   目标用户主键
     * @param message  站内信摘要
     */
    public void pushUserMessage(Long tenantId, Long userId, InfraUserMessageService.UserMessageSummary message) {
        if (userId == null || message == null) {
            return;
        }
        long safeTenant = tenantId == null ? 0L : tenantId;
        deliverUserMessageLocally(safeTenant, userId, message);
        publishClusterPush("USER_MESSAGE", safeTenant, userId, message);
    }

    /**
     * 返回当前本节点活跃 SSE 订阅连接总数。
     *
     * @return 活跃订阅数
     */
    public int activeSubscribers() {
        return subscribersByTenant.values().stream().mapToInt(List::size).sum();
    }

    /**
     * 立即向当前本节点所有活跃 SSE 连接发送一次 {@code :heartbeat} 注释心跳（定时任务每 30 秒自动调用）。
     */
    public void sendHeartbeats() {
        for (List<Subscriber> list : subscribersByTenant.values()) {
            for (Subscriber subscriber : list) {
                try {
                    // 使用非阻塞 trySend，若该连接正在写入业务推送或卡在慢 TCP 写入则直接跳过本轮心跳，防止队头阻塞其余连接
                    subscriber.trySend(SseEmitter.event().comment("heartbeat"));
                } catch (Exception ex) {
                    String userKey = subscriber.userId() != null
                            ? userChannelKey(subscriber.tenantId(), subscriber.userId()) : null;
                    removeSubscriber(subscriber, userKey);
                    completeQuietly(subscriber.emitter());
                }
            }
        }
    }

    /**
     * 优雅停止心跳定时线程、主动结束全部活跃 SSE 流并注销集群 Redis Pub/Sub 监听。
     */
    @PreDestroy
    public void shutdown() {
        heartbeatScheduler.shutdownNow();
        for (List<Subscriber> list : subscribersByTenant.values()) {
            for (Subscriber subscriber : list) {
                completeQuietly(subscriber.emitter());
            }
        }
        subscribersByTenant.clear();
        subscribersByUser.clear();
        if (redissonClient != null && clusterListenerId != null && !redissonClient.isShutdown()) {
            try {
                redissonClient.getTopic(CLUSTER_NOTICE_PUSH_TOPIC, StringCodec.INSTANCE)
                        .removeListener(clusterListenerId);
            } catch (Exception ignored) {
                // 关闭阶段忽略 Redis 释放异常
            }
        }
    }

    private void deliverNoticeLocally(long tenantId, InfraNoticeService.NoticeSummary notice) {
        List<Subscriber> list = subscribersByTenant.get(tenantId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (Subscriber subscriber : list) {
            try {
                subscriber.send(SseEmitter.event().name("notice").data(notice));
            } catch (Exception ex) {
                String userKey = subscriber.userId() != null
                        ? userChannelKey(subscriber.tenantId(), subscriber.userId()) : null;
                removeSubscriber(subscriber, userKey);
                completeQuietly(subscriber.emitter());
            }
        }
    }

    private void deliverUserMessageLocally(
            long tenantId,
            Long userId,
            InfraUserMessageService.UserMessageSummary message) {
        String userKey = userChannelKey(tenantId, userId);
        List<Subscriber> list = subscribersByUser.get(userKey);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (Subscriber subscriber : list) {
            try {
                subscriber.send(SseEmitter.event().name("message").data(message));
            } catch (Exception ex) {
                removeSubscriber(subscriber, userKey);
                completeQuietly(subscriber.emitter());
            }
        }
    }

    private void completeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (Exception ignored) {
            // 连接已断开或已结束时忽略
        }
    }

    /**
     * 当单账号连接数达到上限时，先主动探测清理半开死连接，若仍满额则按 FIFO 优雅驱逐最早连接。
     *
     * <p>为何采用滑动窗口驱逐而非直接 429 拒绝：浏览器快速刷新或跨页导航时，Tomcat 需等到下一次写帧
     * 才能感知旧 SSE Socket 已关闭；直接拒绝会导致正常用户的最新标签页断流，而滑动窗口驱逐可同时保证
     * 单账号连接严格有界（{@code <= MAX_SUBSCRIBERS_PER_USER}）与零误伤。</p>
     */
    private void evictStaleOrExcessUserSubscribers(String userKey) {
        List<Subscriber> existingUserSubs = subscribersByUser.get(userKey);
        if (existingUserSubs == null || existingUserSubs.size() < MAX_SUBSCRIBERS_PER_USER) {
            return;
        }
        // 第一步：轻量注释探活，即时回收已断开的僵尸浏览器连接
        for (Subscriber candidate : List.copyOf(existingUserSubs)) {
            try {
                candidate.trySend(SseEmitter.event().comment("probe"));
            } catch (Exception ex) {
                removeSubscriber(candidate, userKey);
                completeQuietly(candidate.emitter());
            }
        }
        // 第二步：若存活连接仍达上限，按 FIFO 优雅释放最早建立的旧标签页连接
        List<Subscriber> remaining = subscribersByUser.get(userKey);
        if (remaining == null) {
            return;
        }
        int excess = remaining.size() - (MAX_SUBSCRIBERS_PER_USER - 1);
        for (int i = 0; i < excess; i++) {
            if (remaining.isEmpty()) {
                break;
            }
            Subscriber oldest = remaining.get(0);
            removeSubscriber(oldest, userKey);
            completeQuietly(oldest.emitter());
        }
    }

    private void removeSubscriber(Subscriber subscriber, String userKey) {
        subscribersByTenant.computeIfPresent(subscriber.tenantId(), (k, list) -> {
            list.remove(subscriber);
            return list.isEmpty() ? null : list;
        });
        if (userKey != null) {
            subscribersByUser.computeIfPresent(userKey, (k, list) -> {
                list.remove(subscriber);
                return list.isEmpty() ? null : list;
            });
        }
    }

    private void subscribeClusterTopic() {
        if (redissonClient == null || redissonClient.isShutdown()) {
            return;
        }
        try {
            RTopic topic = redissonClient.getTopic(CLUSTER_NOTICE_PUSH_TOPIC, StringCodec.INSTANCE);
            this.clusterListenerId = topic.addListener(String.class, (channel, payload) -> handleClusterPush(payload));
        } catch (Exception ex) {
            log.warn("Failed to subscribe Redisson SSE cluster topic [{}], falling back to local push: {}",
                    CLUSTER_NOTICE_PUSH_TOPIC, ex.getMessage());
        }
    }

    private void publishClusterPush(String eventType, long tenantId, Long userId, Object payloadObject) {
        if (redissonClient == null || redissonClient.isShutdown()) {
            return;
        }
        try {
            String payloadJson = objectMapper.writeValueAsString(payloadObject);
            String envelopeJson = objectMapper.writeValueAsString(
                    new ClusterPushEnvelope(nodeId, eventType, tenantId, userId, payloadJson));
            redissonClient.getTopic(CLUSTER_NOTICE_PUSH_TOPIC, StringCodec.INSTANCE).publish(envelopeJson);
        } catch (Exception ex) {
            log.warn("Failed to publish cluster SSE push [type={}, tenant={}]: {}",
                    eventType, tenantId, ex.getMessage());
        }
    }

    void handleClusterPush(String rawEnvelope) {
        if (rawEnvelope == null || rawEnvelope.isBlank()) {
            return;
        }
        try {
            ClusterPushEnvelope envelope = objectMapper.readValue(rawEnvelope, ClusterPushEnvelope.class);
            if (envelope == null || nodeId.equals(envelope.sourceNodeId()) || envelope.payloadJson() == null) {
                return;
            }
            if ("NOTICE".equals(envelope.eventType())) {
                InfraNoticeService.NoticeSummary notice = objectMapper.readValue(
                        envelope.payloadJson(), InfraNoticeService.NoticeSummary.class);
                deliverNoticeLocally(envelope.tenantId(), notice);
            } else if ("USER_MESSAGE".equals(envelope.eventType()) && envelope.userId() != null) {
                InfraUserMessageService.UserMessageSummary message = objectMapper.readValue(
                        envelope.payloadJson(), InfraUserMessageService.UserMessageSummary.class);
                deliverUserMessageLocally(envelope.tenantId(), envelope.userId(), message);
            }
        } catch (Exception ex) {
            log.warn("Ignored malformed cluster SSE envelope: {}", ex.getMessage());
        }
    }

    private static String userChannelKey(long tenantId, Long userId) {
        return tenantId + ":" + userId;
    }

    /**
     * SSE 订阅连接封装：按单个 {@link SseEmitter} 加锁串行化 {@code send()}，
     * 避免心跳线程与业务广播/站内信推送并发写入同一个响应流引发 {@code IllegalStateException}。
     */
    private static final class Subscriber {

        private final long tenantId;
        private final Long userId;
        private final SseEmitter emitter;
        // 使用 ReentrantLock 替代 synchronized，避免 JDK 21 虚拟线程阻塞写 SSE 时钉死载体线程（Carrier Pinning）
        private final ReentrantLock sendLock = new ReentrantLock();

        private Subscriber(long tenantId, Long userId, SseEmitter emitter) {
            this.tenantId = tenantId;
            this.userId = userId;
            this.emitter = emitter;
        }

        private long tenantId() {
            return tenantId;
        }

        private Long userId() {
            return userId;
        }

        private SseEmitter emitter() {
            return emitter;
        }

        private void send(SseEmitter.SseEventBuilder event) throws IOException {
            sendLock.lock();
            try {
                emitter.send(event);
            } finally {
                sendLock.unlock();
            }
        }

        private void trySend(SseEmitter.SseEventBuilder event) throws IOException {
            if (!sendLock.tryLock()) {
                return;
            }
            try {
                emitter.send(event);
            } finally {
                sendLock.unlock();
            }
        }
    }

    /**
     * 跨节点 SSE 扇出信封（采用纯 JSON 传输，杜绝 JDK 反序列化风险）。
     */
    public record ClusterPushEnvelope(
            String sourceNodeId,
            String eventType,
            long tenantId,
            Long userId,
            String payloadJson
    ) {
    }
}
