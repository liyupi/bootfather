package com.bootfather.module.pay.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.lock.DistributedLockService;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.module.pay.config.PayPluginProperties;
import com.bootfather.module.pay.domain.PayOrderEntity;
import com.bootfather.module.pay.domain.PayWebhookEventEntity;
import com.bootfather.module.pay.event.PayOrderPaidEvent;
import com.bootfather.module.pay.mapper.PayOrderMapper;
import com.bootfather.module.pay.mapper.PayWebhookEventMapper;
import com.bootfather.module.pay.seam.OrderSyncResult;
import com.bootfather.module.pay.seam.PaySessionResult;
import com.bootfather.module.pay.seam.PaymentChannelProvider;
import com.bootfather.module.pay.seam.RefundResult;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 统一聚合支付中心核心业务服务（下单、HMAC 验签 Webhook 幂等入账、退款与多渠道对账汇总）。
 */
@Service
@ConditionalOnProperty(
        prefix = "bootfather.plugins.pay",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class PayCenterService {

    private static final Logger log = LoggerFactory.getLogger(PayCenterService.class);
    private static final DateTimeFormatter ORDER_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final Set<String> ALLOWED_ORDER_TYPES = Set.of("ONE_TIME", "SUBSCRIPTION");

    private final PayOrderMapper orderMapper;
    private final PayWebhookEventMapper webhookEventMapper;
    private final Map<String, PaymentChannelProvider> providerRegistry;
    private final DistributedLockService distributedLockService;
    private final PayPluginProperties properties;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    public PayCenterService(PayOrderMapper orderMapper,
                            PayWebhookEventMapper webhookEventMapper,
                            List<PaymentChannelProvider> providers,
                            DistributedLockService distributedLockService,
                            PayPluginProperties properties) {
        this(orderMapper, webhookEventMapper, providers, distributedLockService, properties, null, (PlatformTransactionManager) null);
    }

    public PayCenterService(PayOrderMapper orderMapper,
                            PayWebhookEventMapper webhookEventMapper,
                            List<PaymentChannelProvider> providers,
                            DistributedLockService distributedLockService,
                            PayPluginProperties properties,
                            ApplicationEventPublisher eventPublisher) {
        this(orderMapper, webhookEventMapper, providers, distributedLockService, properties,
                eventPublisher, (PlatformTransactionManager) null);
    }

    @Autowired
    public PayCenterService(PayOrderMapper orderMapper,
                            PayWebhookEventMapper webhookEventMapper,
                            List<PaymentChannelProvider> providers,
                            DistributedLockService distributedLockService,
                            PayPluginProperties properties,
                            ApplicationEventPublisher eventPublisher,
                            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        this(orderMapper, webhookEventMapper, providers, distributedLockService, properties,
                eventPublisher, transactionManagerProvider == null ? null : transactionManagerProvider.getIfAvailable());
    }

    public PayCenterService(PayOrderMapper orderMapper,
                            PayWebhookEventMapper webhookEventMapper,
                            List<PaymentChannelProvider> providers,
                            DistributedLockService distributedLockService,
                            PayPluginProperties properties,
                            ApplicationEventPublisher eventPublisher,
                            PlatformTransactionManager transactionManager) {
        this.orderMapper = orderMapper;
        this.webhookEventMapper = webhookEventMapper;
        Map<String, PaymentChannelProvider> index = new LinkedHashMap<>();
        if (providers != null) {
            for (PaymentChannelProvider provider : providers) {
                index.put(provider.channelCode().toUpperCase(Locale.ROOT), provider);
            }
        }
        this.providerRegistry = Collections.unmodifiableMap(index);
        this.distributedLockService = distributedLockService;
        this.properties = properties;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = transactionManager == null ? null : new TransactionTemplate(transactionManager);
    }

    public PageResult<PayOrderView> pageOrders(PageQuery query) {
        return pageOrders(query, null, null);
    }

    public PageResult<PayOrderView> pageOrders(PageQuery query, String status, String channelCode) {
        LambdaQueryWrapper<PayOrderEntity> wrapper = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) {
            wrapper.eq(PayOrderEntity::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        if (channelCode != null && !channelCode.isBlank()) {
            wrapper.eq(PayOrderEntity::getChannelCode, normalizeChannelCode(channelCode));
        }
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(PayOrderEntity::getOrderNo, kw)
                    .or().like(PayOrderEntity::getProductTitle, kw)
                    .or().like(PayOrderEntity::getChannelTradeNo, kw));
        }
        wrapper.orderByDesc(PayOrderEntity::getCreatedAt, PayOrderEntity::getId);
        return PageResult.from(
                orderMapper.selectPage(new Page<>(query.getPage(), query.getPageSize()), wrapper),
                this::toOrderView);
    }

    /**
     * 创建平台支付订单并向对应支付渠道生成收银台链接与扫码凭证。
     *
     * @param command 下单命令
     * @return 包含订单摘要与收银台/二维码凭证的视图
     */
    @Transactional(rollbackFor = Exception.class)
    public CreateOrderView createOrder(CreateOrderCommand command) {
        if (command == null) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "下单请求不能为空");
        }
        String channelCode = normalizeChannelCode(command.channelCode());
        PaymentChannelProvider provider = requireProvider(channelCode);
        if (command.productTitle() == null || command.productTitle().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "productTitle 商品标题不能为空");
        }
        if (command.amountCents() == null || command.amountCents() <= 0L) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "amountCents 订单金额必须为正整数（单位：分）");
        }

        String orderType = (command.orderType() == null || command.orderType().isBlank())
                ? "ONE_TIME" : command.orderType().trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_ORDER_TYPES.contains(orderType)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "不支持的订单模式: " + orderType + "（仅支持 ONE_TIME / SUBSCRIPTION）");
        }
        String currency = (command.currency() == null || command.currency().isBlank())
                ? "CNY" : command.currency().trim().toUpperCase(Locale.ROOT);

        String orderNo = generateOrderNo();
        PayOrderEntity entity = new PayOrderEntity();
        entity.setOrderNo(orderNo);
        entity.setChannelCode(channelCode);
        entity.setProductTitle(command.productTitle().trim());
        entity.setAmountCents(command.amountCents());
        entity.setCurrency(currency);
        entity.setOrderType(orderType);
        entity.setStatus("PENDING");
        entity.setChannelTradeNo("");
        entity.setRemark(command.remark() == null ? "" : command.remark().trim());
        orderMapper.insert(entity);

        PaySessionResult session = provider.createPaySession(entity);
        return new CreateOrderView(
                entity.getId(),
                entity.getOrderNo(),
                entity.getChannelCode(),
                entity.getProductTitle(),
                entity.getAmountCents(),
                entity.getCurrency(),
                entity.getOrderType(),
                entity.getStatus(),
                session.checkoutUrl(),
                session.qrCodeContent(),
                session.prepayId(),
                session.simulated(),
                entity.getCreatedAt()
        );
    }

    /**
     * 对已支付订单发起渠道原路退款并推进订单状态至 {@code REFUNDED}。
     *
     * <p>WHY：先获取订单级分布式互斥锁（{@code pay:refund:<orderNo>}）再开启编程式事务，
     * 确保事务提交完成后才释放锁，彻底杜绝并发双击退款或跨实例竞态双退风险。</p>
     *
     * @param orderNo 平台订单号
     * @param reason  退款原因
     * @return 退款结果视图
     */
    public RefundOrderView refundOrder(String orderNo, String reason) {
        if (orderNo == null || orderNo.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "orderNo 不能为空");
        }
        String trimmedOrderNo = orderNo.trim();
        long timeoutSec = properties == null ? 15L : Math.max(3L, properties.getHttpTimeoutSeconds());
        java.time.Duration lockLease = java.time.Duration.ofSeconds(Math.max(45L, timeoutSec * 2L + 15L));
        return distributedLockService.executeWithLock("pay:order:" + trimmedOrderNo,
                java.time.Duration.ofSeconds(5),
                lockLease,
                () -> executeInTransaction(() -> doRefundOrder(trimmedOrderNo, reason)));
    }

    private RefundOrderView doRefundOrder(String trimmedOrderNo, String reason) {
        PayOrderEntity order = orderMapper.selectOne(new LambdaQueryWrapper<PayOrderEntity>()
                .eq(PayOrderEntity::getOrderNo, trimmedOrderNo));
        if (order == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "支付订单不存在: " + trimmedOrderNo);
        }
        if (!"PAID".equals(order.getStatus())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "仅已支付（PAID）订单支持退款，当前状态: " + order.getStatus());
        }
        PaymentChannelProvider provider = requireProvider(order.getChannelCode());
        String safeReason = (reason == null || reason.isBlank()) ? "管理员发起退款" : reason.trim();
        RefundResult refundResult = provider.refund(order, safeReason);
        if (refundResult == null || !refundResult.success()) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "支付渠道退款未成功: " + (refundResult == null ? "空响应" : refundResult.message()));
        }

        order.setStatus("REFUNDED");
        String existingRemark = order.getRemark() == null ? "" : order.getRemark();
        String appendNote = "[REFUND:" + refundResult.refundNo() + "] " + safeReason;
        order.setRemark(existingRemark.isBlank() ? appendNote : truncate(existingRemark + " | " + appendNote, 255));
        if (orderMapper.updateById(order) != 1) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                    "订单状态已并发变更，退款更新冲突，请刷新后核对订单状态");
        }

        return new RefundOrderView(
                order.getOrderNo(),
                order.getChannelCode(),
                order.getStatus(),
                refundResult.refundNo(),
                order.getAmountCents(),
                safeReason,
                refundResult.message()
        );
    }

    /**
     * 关闭待支付订单并联动调用对应渠道关单 API（如微信支付 APIv3 关单），避免超时后误支付。
     *
     * @param idOrOrderNo 订单主键 ID 或平台订单号
     * @param reason      关单说明（可选）
     * @return 更新后的订单视图
     */
    public PayOrderView closeOrder(String idOrOrderNo, String reason) {
        PayOrderEntity target = requireOrderByIdOrOrderNo(idOrOrderNo);
        String lockKey = "pay:order:" + target.getOrderNo();
        return distributedLockService.executeWithLock(lockKey, () -> executeInTransaction(() -> {
            PayOrderEntity order = requireOrderByIdOrOrderNo(idOrOrderNo);
            if (!"PENDING".equals(order.getStatus())) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                        "仅待支付（PENDING）订单支持关单，当前状态: " + order.getStatus());
            }
            PaymentChannelProvider provider = requireProvider(order.getChannelCode());
            boolean remoteClosed = provider.closeOrder(order);
            order.setStatus("CLOSED");
            String safeReason = (reason == null || reason.isBlank()) ? "管理员主动关单" : reason.trim();
            String tag = remoteClosed ? "[CLOSED:REMOTE] " : "[CLOSED:LOCAL] ";
            String existingRemark = order.getRemark() == null ? "" : order.getRemark();
            order.setRemark(existingRemark.isBlank()
                    ? truncate(tag + safeReason, 255)
                    : truncate(existingRemark + " | " + tag + safeReason, 255));
            if (orderMapper.updateById(order) != 1) {
                throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                        "订单状态已并发变更（可能已完成支付），关单已中止，请刷新核对");
            }
            return toOrderView(order);
        }));
    }

    /**
     * 主动向支付渠道查询订单最新状态并同步至本地账本；若状态由 {@code PENDING} 变更为 {@code PAID}，
     * 在事务成功提交后再发布 {@link PayOrderPaidEvent} 供商业模板联动履约。
     *
     * @param idOrOrderNo 订单主键 ID 或平台订单号
     * @return 订单同步结果视图
     */
    public OrderSyncView syncOrder(String idOrOrderNo) {
        PayOrderEntity target = requireOrderByIdOrOrderNo(idOrOrderNo);
        String lockKey = "pay:order:" + target.getOrderNo();
        SyncTxOutcome outcome = distributedLockService.executeWithLock(lockKey, () -> executeInTransaction(() -> {
            PayOrderEntity order = requireOrderByIdOrOrderNo(idOrOrderNo);
            PaymentChannelProvider provider = requireProvider(order.getChannelCode());
            OrderSyncResult remote = provider.queryOrderStatus(order);

            boolean updated = false;
            PayOrderEntity paidToPublish = null;
            if ("PENDING".equals(order.getStatus()) && "PAID".equals(remote.remoteStatus())) {
                LocalDateTime now = LocalDateTime.now();
                order.setStatus("PAID");
                if (remote.channelTradeNo() != null && !remote.channelTradeNo().isBlank()) {
                    order.setChannelTradeNo(remote.channelTradeNo());
                }
                order.setPaidAt(now);
                if (orderMapper.updateById(order) == 1) {
                    paidToPublish = order;
                    updated = true;
                } else {
                    order = requireOrderByIdOrOrderNo(idOrOrderNo);
                }
            } else if ("PENDING".equals(order.getStatus()) && "CLOSED".equals(remote.remoteStatus())) {
                order.setStatus("CLOSED");
                if (orderMapper.updateById(order) == 1) {
                    updated = true;
                } else {
                    order = requireOrderByIdOrOrderNo(idOrOrderNo);
                }
            } else if ("PAID".equals(order.getStatus()) && "REFUNDED".equals(remote.remoteStatus())) {
                order.setStatus("REFUNDED");
                if (orderMapper.updateById(order) == 1) {
                    updated = true;
                } else {
                    order = requireOrderByIdOrOrderNo(idOrOrderNo);
                }
            }
            return new SyncTxOutcome(
                    new OrderSyncView(toOrderView(order), updated, remote.simulated(), remote.message()),
                    paidToPublish);
        }));
        if (outcome.paidOrderToPublish() != null) {
            publishOrderPaidEvent(outcome.paidOrderToPublish());
        }
        return outcome.view();
    }

    /**
     * 在解密微信 APIv3 密文前先行校验 Webhook 签名，防止未认证密文解密预言机攻击。
     *
     * @param channelCode 渠道编码或路径别名
     * @param rawPayload  原始 HTTP 请求体
     * @param signature   签名串
     */
    public void assertWebhookSignatureValid(String channelCode, String rawPayload, String signature) {
        String normalizedChannel = normalizeChannelCode(channelCode);
        PaymentChannelProvider provider = requireProvider(normalizedChannel);
        String secret = properties.resolveWebhookSecret(normalizedChannel);
        if (!provider.verifyWebhookSignature(rawPayload, signature, secret)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "支付回调 HMAC/RSA 签名校验失败，已拒绝伪造通知 [" + normalizedChannel + "]");
        }
    }

    /**
     * 处理第三方支付渠道异步 Webhook 回调（强制 HMAC-SHA256 验签 + 分布式互斥锁 + {@code eventId} 账本幂等）。
     *
     * <p>为何在分布式锁内使用 {@link TenantContext#executeIgnoringTenant}：
     * 微信/支付宝/Stripe 异步回调属于外部系统直连推送，不携带用户登录态或 {@code X-Tenant-Id} 请求头；
     * 必须在验签通过后按全局唯一 {@code orderNo} 定位原订单，并将原订单的 {@code tenantId} 准确回写至回调账本。</p>
     *
     * @param channelCode    渠道编码或路径别名（wechat / alipay / stripe / WECHAT_PAY 等）
     * @param eventId        第三方回调唯一事件 ID（幂等键）
     * @param orderNo        平台支付单号
     * @param channelTradeNo 第三方交易流水号
     * @param rawPayload     原始 HTTP 回调体文本（用于精确 HMAC 验签）
     * @param signature      请求头携带的签名串
     * @return 处理结果（重复回调返回 {@code processed=false, idempotentDuplicate=true}）
     */
    public WebhookProcessResult handleWebhook(String channelCode,
                                              String eventId,
                                              String orderNo,
                                              String channelTradeNo,
                                              String rawPayload,
                                              String signature) {
        return handleWebhook(channelCode, eventId, orderNo, channelTradeNo, rawPayload, signature, null, null);
    }

    /**
     * 处理第三方支付渠道异步 Webhook 回调（强制验签 + 渠道/金额/币种核验 + 分布式锁 + 单事务原子写库）。
     *
     * @param channelCode         渠道编码或路径别名
     * @param eventId             第三方回调唯一事件 ID（幂等键）
     * @param orderNo             平台支付单号
     * @param channelTradeNo      第三方交易流水号
     * @param rawPayload          原始 HTTP 回调体文本
     * @param signature           请求头携带的签名串
     * @param reportedAmountCents 回调载荷申报的实付金额（单位：分，为空时跳过金额比对）
     * @param reportedCurrency    回调载荷申报的币种（为空时跳过币种比对）
     * @return 处理结果
     */
    public WebhookProcessResult handleWebhook(String channelCode,
                                              String eventId,
                                              String orderNo,
                                              String channelTradeNo,
                                              String rawPayload,
                                              String signature,
                                              Long reportedAmountCents,
                                              String reportedCurrency) {
        String normalizedChannel = normalizeChannelCode(channelCode);
        PaymentChannelProvider provider = requireProvider(normalizedChannel);

        if (eventId == null || eventId.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "回调事件缺少 eventId 幂等标识");
        }
        if (orderNo == null || orderNo.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "回调事件缺少 orderNo 订单号");
        }

        String secret = properties.resolveWebhookSecret(normalizedChannel);
        if (!provider.verifyWebhookSignature(rawPayload, signature, secret)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "支付回调 HMAC/RSA 签名校验失败，已拒绝伪造通知 [" + normalizedChannel + "]");
        }

        String trimmedEventId = eventId.trim();
        String trimmedOrderNo = orderNo.trim();
        String trimmedTradeNo = channelTradeNo == null ? "" : channelTradeNo.trim();

        // 统一以订单号粒度加锁（与 refundOrder / closeOrder / syncOrder 对齐），彻底消除多回调或回调+同步并发竞态
        WebhookTxOutcome outcome = distributedLockService.executeWithLock("pay:order:" + trimmedOrderNo, () ->
                TenantContext.executeIgnoringTenant(() -> executeInTransaction(() -> processVerifiedWebhook(
                        normalizedChannel, trimmedEventId, trimmedOrderNo, trimmedTradeNo,
                        rawPayload, reportedAmountCents, reportedCurrency))));
        // 在数据库事务成功提交后再发布领域事件，避免订单回滚导致下游错误履约
        if (outcome.paidOrderToPublish() != null) {
            publishOrderPaidEvent(outcome.paidOrderToPublish());
        }
        return outcome.result();
    }

    /**
     * 通过数据库 {@code GROUP BY} SQL 直接汇总当前租户的支付订单与多渠道对账总览（常数级内存占用，杜绝全表 OOM）。
     *
     * @return 财务对账总览视图
     */
    public PayReconcileSummaryView reconcileSummary() {
        List<PayOrderMapper.ChannelStatusAggregateRow> rows = orderMapper.aggregateByChannelAndStatus();
        long totalOrders = 0L;
        long pendingOrders = 0L;
        long paidOrders = 0L;
        long refundedOrders = 0L;
        long closedOrders = 0L;
        long paidAmountCents = 0L;
        long refundedAmountCents = 0L;

        Map<String, MutableChannelStats> channelStats = new LinkedHashMap<>();
        if (rows != null) {
            for (PayOrderMapper.ChannelStatusAggregateRow row : rows) {
                if (row == null) {
                    continue;
                }
                String channel = row.getChannelCode() == null ? "UNKNOWN" : row.getChannelCode();
                MutableChannelStats stats = channelStats.computeIfAbsent(channel, MutableChannelStats::new);
                long count = row.getOrderCount() == null ? 0L : row.getOrderCount();
                long cents = row.getTotalAmountCents() == null ? 0L : row.getTotalAmountCents();
                totalOrders += count;
                stats.totalOrders += count;

                String status = row.getStatus() == null ? "PENDING" : row.getStatus();
                switch (status) {
                    case "PAID" -> {
                        paidOrders += count;
                        paidAmountCents += cents;
                        stats.paidOrders += count;
                        stats.paidAmountCents += cents;
                    }
                    case "REFUNDED" -> {
                        refundedOrders += count;
                        refundedAmountCents += cents;
                        stats.refundedOrders += count;
                        stats.refundedAmountCents += cents;
                    }
                    case "CLOSED" -> closedOrders += count;
                    default -> pendingOrders += count;
                }
            }
        }

        Long verifiedWebhooks = webhookEventMapper.selectCount(new LambdaQueryWrapper<PayWebhookEventEntity>()
                .eq(PayWebhookEventEntity::getSignatureVerified, 1));

        List<ChannelReconcileItem> byChannel = channelStats.values().stream()
                .map(s -> new ChannelReconcileItem(
                        s.channelCode,
                        s.totalOrders,
                        s.paidOrders,
                        s.refundedOrders,
                        s.paidAmountCents,
                        s.refundedAmountCents))
                .toList();

        return new PayReconcileSummaryView(
                totalOrders,
                pendingOrders,
                paidOrders,
                refundedOrders,
                closedOrders,
                paidAmountCents,
                refundedAmountCents,
                paidAmountCents + refundedAmountCents,
                verifiedWebhooks == null ? 0L : verifiedWebhooks,
                byChannel
        );
    }

    /**
     * 将渠道路径别名或编码统一规范为标准渠道常量（WECHAT_PAY / ALIPAY / STRIPE）。
     *
     * @param rawChannel 原始渠道字符串
     * @return 标准渠道编码
     */
    public String normalizeChannelCode(String rawChannel) {
        if (rawChannel == null || rawChannel.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "channelCode 支付渠道不能为空");
        }
        return switch (rawChannel.trim().toUpperCase(Locale.ROOT)) {
            case "WECHAT", "WECHAT_PAY", "WECHAT-PAY", "WXPAY" -> "WECHAT_PAY";
            case "ALIPAY", "ALI_PAY", "ALI-PAY" -> "ALIPAY";
            case "STRIPE" -> "STRIPE";
            default -> throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "不支持的支付渠道: " + rawChannel + "（仅支持 WECHAT_PAY / ALIPAY / STRIPE）");
        };
    }

    private WebhookTxOutcome processVerifiedWebhook(String channelCode,
                                                    String eventId,
                                                    String orderNo,
                                                    String channelTradeNo,
                                                    String rawPayload,
                                                    Long reportedAmountCents,
                                                    String reportedCurrency) {
        PayWebhookEventEntity existingEvent = webhookEventMapper.selectOne(new LambdaQueryWrapper<PayWebhookEventEntity>()
                .eq(PayWebhookEventEntity::getEventId, eventId));
        if (existingEvent != null) {
            PayOrderEntity currentOrder = orderMapper.selectOne(new LambdaQueryWrapper<PayOrderEntity>()
                    .eq(PayOrderEntity::getOrderNo, orderNo));
            String currentStatus = currentOrder == null ? "UNKNOWN" : currentOrder.getStatus();
            return new WebhookTxOutcome(
                    new WebhookProcessResult(
                            eventId, channelCode, orderNo, false, true, currentStatus, "重复 Webhook 事件已幂等忽略"),
                    null);
        }

        PayOrderEntity order = orderMapper.selectOne(new LambdaQueryWrapper<PayOrderEntity>()
                .eq(PayOrderEntity::getOrderNo, orderNo));
        if (order == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "回调关联的支付订单不存在: " + orderNo);
        }
        // 安全校验 1：严防跨渠道混用回调端点（如向 /webhooks/stripe 伪造结算 ALIPAY 订单）
        if (order.getChannelCode() == null || !order.getChannelCode().equalsIgnoreCase(channelCode)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "支付回调渠道与原订单渠道不匹配: order=" + order.getChannelCode() + ", webhook=" + channelCode);
        }
        // 安全校验 2：回调载荷申报了实付金额时必须与订单金额精确一致，防止一分钱冒充高额订单
        if (reportedAmountCents != null
                && (order.getAmountCents() == null || !order.getAmountCents().equals(reportedAmountCents))) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "支付回调实付金额与订单金额不匹配: expected=" + order.getAmountCents()
                            + ", actual=" + reportedAmountCents);
        }
        // 安全校验 3：回调载荷申报了币种时必须与订单币种一致
        if (reportedCurrency != null && !reportedCurrency.isBlank()
                && order.getCurrency() != null && !order.getCurrency().isBlank()
                && !order.getCurrency().equalsIgnoreCase(reportedCurrency.trim())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "支付回调币种与订单币种不匹配: expected=" + order.getCurrency()
                            + ", actual=" + reportedCurrency.trim());
        }

        LocalDateTime now = LocalDateTime.now();
        PayWebhookEventEntity eventRecord = new PayWebhookEventEntity();
        eventRecord.setTenantId(order.getTenantId() == null ? 0L : order.getTenantId());
        eventRecord.setEventId(eventId);
        eventRecord.setChannelCode(channelCode);
        eventRecord.setOrderNo(orderNo);
        eventRecord.setSignatureVerified(1);
        eventRecord.setPayloadJson(truncate(rawPayload, 4000));
        eventRecord.setProcessedAt(now);
        webhookEventMapper.insert(eventRecord);

        PayOrderEntity paidOrderToPublish = null;
        String resultMessage = "支付回调验签通过并已入账";
        if ("PENDING".equals(order.getStatus())) {
            order.setStatus("PAID");
            order.setChannelTradeNo(channelTradeNo.isBlank() ? "TX-" + eventId : channelTradeNo);
            order.setPaidAt(now);
            if (orderMapper.updateById(order) == 1) {
                paidOrderToPublish = order;
            } else {
                PayOrderEntity latest = orderMapper.selectOne(new LambdaQueryWrapper<PayOrderEntity>()
                        .eq(PayOrderEntity::getOrderNo, orderNo));
                if (latest != null) {
                    order = latest;
                }
            }
        } else if ("CLOSED".equals(order.getStatus()) || "REFUNDED".equals(order.getStatus())) {
            // 严禁对已关单/已退款订单静默丢弃已验签付款通知：记录对账异常告警，供财务/运维执行原路退款或人工核销
            log.error("[PAY_RECONCILIATION_ALERT] Late verified payment webhook received for {} order [{}], "
                    + "channel={}, eventId={}, channelTradeNo={}, amountCents={}",
                    order.getStatus(), orderNo, channelCode, eventId, channelTradeNo, order.getAmountCents());
            resultMessage = "告警：订单已处于 " + order.getStatus() + " 状态但收到合法支付成功通知，已留存审计并需财务对账/原路退款";
        } else if ("PAID".equals(order.getStatus())) {
            resultMessage = "订单已处于 PAID 状态，回调幂等留存";
        }

        return new WebhookTxOutcome(
                new WebhookProcessResult(
                        eventId, channelCode, orderNo, true, false, order.getStatus(), resultMessage),
                paidOrderToPublish);
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private record WebhookTxOutcome(WebhookProcessResult result, PayOrderEntity paidOrderToPublish) {
    }

    private record SyncTxOutcome(OrderSyncView view, PayOrderEntity paidOrderToPublish) {
    }

    private PayOrderEntity requireOrderByIdOrOrderNo(String idOrOrderNo) {
        if (idOrOrderNo == null || idOrOrderNo.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "订单标识不能为空");
        }
        String trimmed = idOrOrderNo.trim();
        PayOrderEntity order = null;
        if (trimmed.chars().allMatch(Character::isDigit)) {
            try {
                order = orderMapper.selectById(Long.parseLong(trimmed));
            } catch (NumberFormatException ignored) {
                order = null;
            }
        }
        if (order == null) {
            order = orderMapper.selectOne(new LambdaQueryWrapper<PayOrderEntity>()
                    .eq(PayOrderEntity::getOrderNo, trimmed));
        }
        if (order == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "支付订单不存在: " + trimmed);
        }
        return order;
    }

    private void publishOrderPaidEvent(PayOrderEntity order) {
        if (eventPublisher == null || order == null) {
            return;
        }
        eventPublisher.publishEvent(new PayOrderPaidEvent(
                this,
                order.getId(),
                order.getTenantId() == null ? 0L : order.getTenantId(),
                order.getOrderNo(),
                order.getChannelCode(),
                order.getChannelTradeNo(),
                order.getAmountCents(),
                order.getCurrency(),
                order.getOrderType(),
                order.getProductTitle(),
                order.getPaidAt()
        ));
    }

    private PaymentChannelProvider requireProvider(String normalizedChannel) {
        PaymentChannelProvider provider = providerRegistry.get(normalizedChannel);
        if (provider == null) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "未注册支付渠道实现: " + normalizedChannel);
        }
        return provider;
    }

    private String generateOrderNo() {
        String timestamp = ORDER_TIME_FORMAT.format(LocalDateTime.now());
        String random = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        return "BF" + timestamp + random;
    }

    private PayOrderView toOrderView(PayOrderEntity e) {
        return new PayOrderView(
                e.getId(),
                e.getOrderNo(),
                e.getChannelCode(),
                e.getProductTitle(),
                e.getAmountCents() == null ? 0L : e.getAmountCents(),
                e.getCurrency(),
                e.getOrderType(),
                e.getStatus(),
                e.getChannelTradeNo(),
                e.getPaidAt(),
                e.getRemark(),
                e.getCreatedAt(),
                e.getUpdatedAt()
        );
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    private static final class MutableChannelStats {
        private final String channelCode;
        private long totalOrders;
        private long paidOrders;
        private long refundedOrders;
        private long paidAmountCents;
        private long refundedAmountCents;

        MutableChannelStats(String channelCode) {
            this.channelCode = channelCode;
        }
    }

    public record CreateOrderCommand(
            String channelCode,
            String productTitle,
            Long amountCents,
            String currency,
            String orderType,
            String remark
    ) {
    }

    public record PayOrderView(
            Long id,
            String orderNo,
            String channelCode,
            String productTitle,
            long amountCents,
            String currency,
            String orderType,
            String status,
            String channelTradeNo,
            LocalDateTime paidAt,
            String remark,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record CreateOrderView(
            Long id,
            String orderNo,
            String channelCode,
            String productTitle,
            long amountCents,
            String currency,
            String orderType,
            String status,
            String checkoutUrl,
            String qrCodeContent,
            String prepayId,
            boolean simulated,
            LocalDateTime createdAt
    ) {
    }

    public record RefundOrderView(
            String orderNo,
            String channelCode,
            String status,
            String refundNo,
            long amountCents,
            String reason,
            String message
    ) {
    }

    public record OrderSyncView(
            PayOrderView order,
            boolean statusChanged,
            boolean simulated,
            String message
    ) {
    }

    public record WebhookProcessResult(
            String eventId,
            String channelCode,
            String orderNo,
            boolean processed,
            boolean idempotentDuplicate,
            String orderStatus,
            String message
    ) {
    }

    public record ChannelReconcileItem(
            String channelCode,
            long totalOrders,
            long paidOrders,
            long refundedOrders,
            long paidAmountCents,
            long refundedAmountCents
    ) {
    }

    public record PayReconcileSummaryView(
            long totalOrders,
            long pendingOrders,
            long paidOrders,
            long refundedOrders,
            long closedOrders,
            long paidAmountCents,
            long refundedAmountCents,
            long grossReceivedAmountCents,
            long verifiedWebhookEvents,
            List<ChannelReconcileItem> byChannel
    ) {
    }
}
