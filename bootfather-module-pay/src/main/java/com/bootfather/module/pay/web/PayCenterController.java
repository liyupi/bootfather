package com.bootfather.module.pay.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.module.pay.service.PayCenterService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 统一聚合支付中心管理 REST 接口（微信 / 支付宝 / Stripe 下单、退款与财务对账总览）。
 */
@Tag(name = "Plugin - Payment Center", description = "统一聚合支付中心（订单管理、收银台预下单、原路退款与对账汇总）")
@RestController
@RequestMapping("/api/v1/plugins/pay")
@ConditionalOnProperty(
        prefix = "bootfather.plugins.pay",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class PayCenterController {

    private final PayCenterService payCenterService;

    public PayCenterController(PayCenterService payCenterService) {
        this.payCenterService = payCenterService;
    }

    @Operation(summary = "分页查询支付订单列表")
    @SaCheckPermission("plugin:pay:read")
    @GetMapping("/orders")
    public ApiResponse<PageResult<PayCenterService.PayOrderView>> pageOrders(
            @Valid PageQuery query,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String channelCode) {
        return ApiResponse.ok(payCenterService.pageOrders(query, status, channelCode));
    }

    @Operation(summary = "创建统一支付订单并生成收银台链接与扫码凭证")
    @SaCheckPermission("plugin:pay:write")
    @PostMapping("/orders")
    public ApiResponse<PayCenterService.CreateOrderView> createOrder(
            @Valid @RequestBody CreateOrderRequest request) {
        PayCenterService.CreateOrderCommand cmd = new PayCenterService.CreateOrderCommand(
                request.channelCode(),
                request.productTitle(),
                request.amountCents(),
                request.currency(),
                request.orderType(),
                request.remark()
        );
        return ApiResponse.ok(payCenterService.createOrder(cmd));
    }

    @Operation(summary = "对已支付订单发起原路退款")
    @SaCheckPermission("plugin:pay:write")
    @PostMapping("/orders/{orderNo}/refund")
    public ApiResponse<PayCenterService.RefundOrderView> refundOrder(
            @PathVariable String orderNo,
            @RequestBody(required = false) RefundOrderRequest request) {
        String reason = request == null ? null : request.reason();
        return ApiResponse.ok(payCenterService.refundOrder(orderNo, reason));
    }

    @Operation(summary = "关闭待支付订单并联动微信/支付宝关单")
    @SaCheckPermission("plugin:pay:write")
    @PostMapping("/orders/{id}/close")
    public ApiResponse<PayCenterService.PayOrderView> closeOrder(
            @PathVariable String id,
            @RequestBody(required = false) CloseOrderRequest request) {
        String reason = request == null ? null : request.reason();
        return ApiResponse.ok(payCenterService.closeOrder(id, reason));
    }

    @Operation(summary = "主动向支付渠道同步查询订单最新支付状态")
    @SaCheckPermission("plugin:pay:write")
    @PostMapping("/orders/{id}/sync")
    public ApiResponse<PayCenterService.OrderSyncView> syncOrder(@PathVariable String id) {
        return ApiResponse.ok(payCenterService.syncOrder(id));
    }

    @Operation(summary = "查询当前租户支付对账与渠道资金汇总")
    @SaCheckPermission("plugin:pay:read")
    @GetMapping("/reconcile/summary")
    public ApiResponse<PayCenterService.PayReconcileSummaryView> reconcileSummary() {
        return ApiResponse.ok(payCenterService.reconcileSummary());
    }

    public record CreateOrderRequest(
            @NotBlank(message = "支付渠道不能为空") String channelCode,
            @NotBlank(message = "商品标题不能为空") String productTitle,
            @NotNull(message = "金额不能为空") @Min(value = 1, message = "订单金额必须大于 0 分") Long amountCents,
            String currency,
            String orderType,
            String remark
    ) {
    }

    public record RefundOrderRequest(String reason) {
    }

    public record CloseOrderRequest(String reason) {
    }
}
