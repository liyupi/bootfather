<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  Ban,
  Check,
  CheckCircle2,
  Copy,
  CreditCard,
  ExternalLink,
  Plus,
  QrCode,
  Receipt,
  RefreshCw,
  RotateCcw,
  Search,
  TrendingUp,
  Wallet,
} from '@lucide/vue';
import { pluginsApi } from '@/api/plugins';
import PayChannelIcon from '@/components/PayChannelIcon.vue';
import QrCodeCanvas from '@/components/QrCodeCanvas.vue';
import {
  PAY_CHANNEL_CODES,
  PAY_ORDER_TYPES,
  formatCentsAmount,
  type CreatePayOrderResult,
  type PayOrder,
  type PayReconcileSummary,
} from '@/types/plugins';
import { formatDateTime } from '@/utils/format';

defineOptions({ name: 'PayCenterView' });

const { t, te } = useI18n();

const loadingOrders = ref(false);
const loadingSummary = ref(false);
const syncingOrderNo = ref<string | null>(null);
const closingOrderNo = ref<string | null>(null);
const orders = ref<PayOrder[]>([]);
const total = ref(0);
const page = ref(1);
const pageSize = ref(20);
const keyword = ref('');
const statusFilter = ref('');
const channelFilter = ref('');
const summary = ref<PayReconcileSummary | null>(null);
const copiedMarker = ref<string | null>(null);

const conversionRate = computed(() => {
  const tot = summary.value?.totalOrders ?? 0;
  const paid = summary.value?.paidOrders ?? 0;
  if (tot <= 0) return '0.0';
  return ((paid / tot) * 100).toFixed(1);
});

/**
 * 始终以标准三通道（微信 / 支付宝 / Stripe）对齐展示对账卡片，严格绑定后端 `ChannelReconcileItem` 字段。
 */
const channelCards = computed(() => {
  const map = new Map<
    string,
    { totalOrders: number; paidOrders: number; paidAmountCents: number; refundedAmountCents: number }
  >();
  for (const item of summary.value?.byChannel ?? []) {
    map.set((item.channelCode || '').toUpperCase(), {
      totalOrders: item.totalOrders ?? 0,
      paidOrders: item.paidOrders ?? 0,
      paidAmountCents: item.paidAmountCents ?? 0,
      refundedAmountCents: item.refundedAmountCents ?? 0,
    });
  }
  return PAY_CHANNEL_CODES.map((code) => ({
    channelCode: code,
    totalOrders: map.get(code)?.totalOrders ?? 0,
    paidOrders: map.get(code)?.paidOrders ?? 0,
    paidAmountCents: map.get(code)?.paidAmountCents ?? 0,
    refundedAmountCents: map.get(code)?.refundedAmountCents ?? 0,
    currency: code === 'STRIPE' ? 'USD' : 'CNY',
  }));
});

function channelLabel(code?: string | null): string {
  const upper = (code || '').toUpperCase();
  const key = `pluginPay.channels.${upper}`;
  return upper && te(key) ? t(key) : code || '-';
}

function channelTagType(code?: string | null): 'success' | 'primary' | 'warning' | 'info' {
  switch ((code || '').toUpperCase()) {
    case 'WECHAT_PAY':
      return 'success';
    case 'ALIPAY':
      return 'primary';
    case 'STRIPE':
      return 'warning';
    default:
      return 'info';
  }
}

function orderTypeLabel(type?: string | null): string {
  const upper = (type || '').toUpperCase();
  const key = `pluginPay.orderTypes.${upper}`;
  return upper && te(key) ? t(key) : type || '-';
}

function orderStatusLabel(status?: string | null): string {
  const upper = (status || '').toUpperCase();
  const key = `pluginPay.statuses.${upper}`;
  return upper && te(key) ? t(key) : status || '-';
}

function orderStatusTagType(status?: string | null): 'success' | 'warning' | 'danger' | 'info' {
  switch ((status || '').toUpperCase()) {
    case 'PAID':
      return 'success';
    case 'PENDING':
      return 'warning';
    case 'REFUNDED':
      return 'info';
    case 'FAILED':
      return 'danger';
    default:
      return 'info';
  }
}

function canRefund(row: PayOrder): boolean {
  return (row.status || '').toUpperCase() === 'PAID';
}

function canCloseOrSync(row: PayOrder): boolean {
  return (row.status || '').toUpperCase() === 'PENDING';
}

async function copyText(text: string, marker: string): Promise<void> {
  if (!text) return;
  try {
    await navigator.clipboard.writeText(text);
    copiedMarker.value = marker;
    ElMessage.success(t('common.copySuccess'));
    window.setTimeout(() => {
      if (copiedMarker.value === marker) {
        copiedMarker.value = null;
      }
    }, 1800);
  } catch {
    // 非安全上下文忽略剪贴板权限拒绝
  }
}

async function fetchSummary(): Promise<void> {
  loadingSummary.value = true;
  try {
    summary.value = await pluginsApi.getPayReconcileSummary();
  } finally {
    loadingSummary.value = false;
  }
}

async function fetchOrders(): Promise<void> {
  loadingOrders.value = true;
  try {
    const res = await pluginsApi.listPayOrders({
      page: page.value,
      pageSize: pageSize.value,
      keyword: keyword.value,
      status: statusFilter.value || undefined,
      channelCode: channelFilter.value || undefined,
    });
    orders.value = Array.isArray(res?.items) ? res.items : [];
    total.value = typeof res?.total === 'number' ? res.total : orders.value.length;
  } finally {
    loadingOrders.value = false;
  }
}

async function handleSyncOrder(row: PayOrder): Promise<void> {
  if (syncingOrderNo.value !== null) return;
  syncingOrderNo.value = row.orderNo;
  try {
    const res = await pluginsApi.syncPayOrder(row.id ?? row.orderNo);
    ElMessage.success(res.message || t('pluginPay.syncSuccess'));
    await refreshAll();
  } finally {
    syncingOrderNo.value = null;
  }
}

async function handleCloseOrder(row: PayOrder): Promise<void> {
  if (closingOrderNo.value !== null) return;
  closingOrderNo.value = row.orderNo;
  try {
    await pluginsApi.closePayOrder(row.id ?? row.orderNo);
    ElMessage.success(t('pluginPay.closeOrderSuccess', { orderNo: row.orderNo }));
    await refreshAll();
  } finally {
    closingOrderNo.value = null;
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([fetchSummary(), fetchOrders()]);
}

function handleSearch(): void {
  page.value = 1;
  void fetchOrders();
}

function handlePageChange(nextPage: number): void {
  page.value = nextPage;
  void fetchOrders();
}

function handlePageSizeChange(nextSize: number): void {
  pageSize.value = nextSize;
  page.value = 1;
  void fetchOrders();
}

// ============================================================================
// Create Order Dialog
// ============================================================================
const createDialogVisible = ref(false);
const creatingOrder = ref(false);
const createFormRef = ref<FormInstance>();

const createForm = reactive<{
  channelCode: string;
  productTitle: string;
  amountMajor: number;
  currency: string;
  orderType: string;
  remark: string;
}>({
  channelCode: 'WECHAT_PAY',
  productTitle: '',
  amountMajor: 399,
  currency: 'CNY',
  orderType: 'ONE_TIME',
  remark: '',
});

const computedAmountCents = computed(() => {
  const num = Number(createForm.amountMajor);
  return Number.isFinite(num) && num > 0 ? Math.round(num * 100) : 0;
});

const createFormRules = computed<FormRules>(() => ({
  channelCode: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
  productTitle: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  amountMajor: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
  orderType: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
}));

function openCreateDialog(): void {
  createForm.channelCode = 'WECHAT_PAY';
  createForm.productTitle = '';
  createForm.amountMajor = 399;
  createForm.currency = 'CNY';
  createForm.orderType = 'ONE_TIME';
  createForm.remark = '';
  createDialogVisible.value = true;
}

function handleChannelSelectChange(nextChannel: string): void {
  createForm.currency = nextChannel === 'STRIPE' ? 'USD' : 'CNY';
}

async function handleCreateOrder(): Promise<void> {
  if (!createFormRef.value || creatingOrder.value) return;
  const valid = await createFormRef.value.validate().catch(() => false);
  if (!valid) return;
  if (computedAmountCents.value <= 0) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }

  creatingOrder.value = true;
  try {
    const res = await pluginsApi.createPayOrder({
      channelCode: createForm.channelCode,
      productTitle: createForm.productTitle.trim(),
      amountCents: computedAmountCents.value,
      currency: createForm.currency.trim() || 'CNY',
      orderType: createForm.orderType,
      remark: createForm.remark.trim() || undefined,
    });
    createDialogVisible.value = false;
    ElMessage.success(t('common.createSuccess'));
    openCheckoutPreview(res);
    await refreshAll();
  } finally {
    creatingOrder.value = false;
  }
}

// ============================================================================
// Checkout / QR Payload Preview Dialog (Flat CreateOrderView 1:1 Binding)
// ============================================================================
const checkoutDialogVisible = ref(false);
const checkoutPreview = ref<{
  orderNo: string;
  productTitle: string;
  amountCents: number;
  currency?: string | null;
  channelCode: string;
  checkoutUrl: string;
  qrCodeContent: string;
  prepayId?: string | null;
  simulated?: boolean;
} | null>(null);

const activeQrPayload = computed(
  () => checkoutPreview.value?.qrCodeContent || checkoutPreview.value?.checkoutUrl || '',
);

const isHttpCheckoutUrl = computed(() => {
  const url = checkoutPreview.value?.checkoutUrl || '';
  return url.startsWith('http://') || url.startsWith('https://');
});

// 缓存本次会话刚创建订单的真实支付载荷，避免历史或已结订单伪造无效 pay:// 二维码
const sessionCheckoutPayloadByOrderNo = ref<Record<string, { checkoutUrl: string; qrCodeContent: string; prepayId?: string | null; simulated?: boolean }>>({});

function openCheckoutPreview(result: CreatePayOrderResult): void {
  const checkoutUrl = result.checkoutUrl || '';
  const qrCodeContent = result.qrCodeContent || checkoutUrl;
  if (result.orderNo && (checkoutUrl || qrCodeContent)) {
    sessionCheckoutPayloadByOrderNo.value[result.orderNo] = {
      checkoutUrl,
      qrCodeContent,
      prepayId: result.prepayId,
      simulated: result.simulated,
    };
  }
  checkoutPreview.value = {
    orderNo: result.orderNo || '-',
    productTitle: result.productTitle || '-',
    amountCents: result.amountCents ?? 0,
    currency: result.currency ?? 'CNY',
    channelCode: result.channelCode || 'WECHAT_PAY',
    checkoutUrl,
    qrCodeContent,
    prepayId: result.prepayId,
    simulated: result.simulated,
  };
  checkoutDialogVisible.value = true;
}

function hasRealPayPayload(row: PayOrder): boolean {
  if (row.status !== 'PENDING') return false;
  return Boolean(row.payUrlOrQr || sessionCheckoutPayloadByOrderNo.value[row.orderNo]?.qrCodeContent);
}

function openCheckoutPreviewFromOrder(row: PayOrder): void {
  const cached = sessionCheckoutPayloadByOrderNo.value[row.orderNo];
  const rawPayload = row.payUrlOrQr || cached?.qrCodeContent || cached?.checkoutUrl || '';
  if (!rawPayload) return;
  checkoutPreview.value = {
    orderNo: row.orderNo,
    productTitle: row.productTitle,
    amountCents: row.amountCents,
    currency: row.currency,
    channelCode: row.channelCode,
    checkoutUrl: cached?.checkoutUrl || (rawPayload.startsWith('http') ? rawPayload : ''),
    qrCodeContent: rawPayload,
    prepayId: cached?.prepayId,
    simulated: cached?.simulated,
  };
  checkoutDialogVisible.value = true;
}

// ============================================================================
// Refund Dialog
// ============================================================================
const refundDialogVisible = ref(false);
const refunding = ref(false);
const refundTargetOrder = ref<PayOrder | null>(null);
const refundReason = ref('');

function openRefundDialog(row: PayOrder): void {
  refundTargetOrder.value = row;
  refundReason.value = '';
  refundDialogVisible.value = true;
}

async function handleConfirmRefund(): Promise<void> {
  if (!refundTargetOrder.value || refunding.value) return;
  refunding.value = true;
  try {
    const orderNo = refundTargetOrder.value.orderNo;
    await pluginsApi.refundPayOrder(orderNo, {
      reason: refundReason.value.trim() || undefined,
    });
    ElMessage.success(t('pluginPay.refundDialog.refundSuccess', { orderNo }));
    refundDialogVisible.value = false;
    await refreshAll();
  } finally {
    refunding.value = false;
  }
}

onMounted(() => {
  void refreshAll();
});
</script>

<template>
  <div class="space-y-5">
    <!-- Page Header -->
    <section class="bf-page-header">
      <div class="min-w-0">
        <div class="flex items-center gap-2.5 flex-wrap">
          <div
            class="w-9 h-9 rounded-xl flex items-center justify-center shrink-0"
            style="background: var(--bf-accent-soft); color: var(--bf-accent);"
          >
            <CreditCard class="w-5 h-5" />
          </div>
          <h1 class="text-xl font-semibold tracking-tight">{{ t('pluginPay.title') }}</h1>
        </div>
        <p class="text-sm mt-1.5" style="color: var(--bf-text-secondary);">
          {{ t('pluginPay.subtitle') }}
        </p>
      </div>

      <div class="flex items-center gap-2 flex-wrap">
        <el-button :loading="loadingOrders || loadingSummary" @click="refreshAll">
          <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
          {{ t('common.refresh') }}
        </el-button>

        <el-button
          v-permission="'plugin:pay:write'"
          type="primary"
          @click="openCreateDialog"
        >
          <Plus class="w-4 h-4 mr-1" />
          {{ t('pluginPay.createOrder') }}
        </el-button>
      </div>
    </section>

    <!-- Reconciliation KPI Cards -->
    <section class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginPay.kpiTotalRevenue') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ formatCentsAmount(summary?.paidAmountCents ?? 0, 'CNY') }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{
              t('pluginPay.kpiGrossRevenueSub', {
                gross: formatCentsAmount(summary?.grossReceivedAmountCents ?? 0, 'CNY'),
              })
            }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400"
        >
          <Wallet class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginPay.kpiTotalOrders') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ summary?.totalOrders ?? 0 }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{
              t('pluginPay.kpiTotalOrdersSub', {
                paid: summary?.paidOrders ?? 0,
                refunded: summary?.refundedOrders ?? 0,
              })
            }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-blue-500/10 text-blue-600 dark:text-blue-400"
        >
          <Receipt class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginPay.kpiPaidOrders') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ summary?.paidOrders ?? 0 }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginPay.kpiPaidOrdersSub', { rate: conversionRate }) }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-violet-500/10 text-violet-600 dark:text-violet-400"
        >
          <TrendingUp class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginPay.kpiRefundedOrders') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ summary?.refundedOrders ?? 0 }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginPay.kpiRefundedOrdersSub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-amber-500/10 text-amber-600 dark:text-amber-400"
        >
          <RotateCcw class="w-4 h-4" />
        </div>
      </div>
    </section>

    <!-- Channel Reconciliation Strip -->
    <section class="bf-card p-5 space-y-3">
      <div class="text-sm font-semibold">{{ t('pluginPay.channelBreakdownTitle') }}</div>
      <div class="grid grid-cols-1 md:grid-cols-3 gap-4">
        <div
          v-for="ch in channelCards"
          :key="ch.channelCode"
          class="rounded-xl border p-4 flex items-center justify-between gap-3"
          style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
        >
          <div class="space-y-1.5 min-w-0">
            <div class="flex items-center gap-2">
              <PayChannelIcon :channel="ch.channelCode" class="w-5 h-5 shrink-0" />
              <el-tag :type="channelTagType(ch.channelCode)" effect="plain" size="small">
                {{ channelLabel(ch.channelCode) }}
              </el-tag>
              <span class="text-xs font-mono" style="color: var(--bf-text-muted);">
                {{ ch.channelCode }}
              </span>
            </div>
            <div class="text-xl font-semibold font-mono">
              {{ formatCentsAmount(ch.paidAmountCents, ch.currency) }}
            </div>
          </div>
          <div class="text-right shrink-0 space-y-0.5">
            <div class="text-xs font-medium" style="color: var(--bf-text-secondary);">
              {{ t('pluginPay.channelOrdersCount', { count: ch.totalOrders }) }}
            </div>
            <div class="text-[11px] font-mono" style="color: var(--bf-text-muted);">
              {{ t('pluginPay.channelPaidCount', { count: ch.paidOrders }) }}
            </div>
          </div>
        </div>
      </div>
    </section>

    <!-- Orders Table -->
    <section class="bf-card p-5 space-y-4">
      <div class="flex flex-wrap items-center gap-3">
        <el-input
          v-model="keyword"
          :placeholder="t('pluginPay.searchPlaceholder')"
          clearable
          class="!w-80"
          @keyup.enter="handleSearch"
          @clear="handleSearch"
        >
          <template #prefix>
            <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
          </template>
        </el-input>

        <el-select
          v-model="statusFilter"
          clearable
          :placeholder="t('pluginPay.status')"
          class="!w-36"
          @change="handleSearch"
        >
          <el-option value="PENDING" :label="orderStatusLabel('PENDING')" />
          <el-option value="PAID" :label="orderStatusLabel('PAID')" />
          <el-option value="REFUNDED" :label="orderStatusLabel('REFUNDED')" />
          <el-option value="CLOSED" :label="orderStatusLabel('CLOSED')" />
        </el-select>

        <el-select
          v-model="channelFilter"
          clearable
          :placeholder="t('pluginPay.channelCode')"
          class="!w-40"
          @change="handleSearch"
        >
          <el-option
            v-for="ch in PAY_CHANNEL_CODES"
            :key="ch"
            :value="ch"
            :label="channelLabel(ch)"
          />
        </el-select>

        <el-button @click="handleSearch">
          {{ t('common.search') }}
        </el-button>
      </div>

      <el-table
        v-loading="loadingOrders"
        :data="orders"
        row-key="orderNo"
        class="w-full"
        :empty-text="t('pluginPay.emptyOrders')"
      >
        <el-table-column :label="t('pluginPay.orderNo')" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="space-y-1">
              <span class="bf-mono-pill whitespace-nowrap">{{ row.orderNo }}</span>
              <div v-if="row.channelTradeNo" class="text-[11px] font-mono truncate" style="color: var(--bf-text-muted);">
                {{ row.channelTradeNo }}
              </div>
            </div>
          </template>
        </el-table-column>

        <el-table-column :label="t('pluginPay.productTitle')" min-width="210" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="flex items-center gap-1.5 min-w-0">
              <span class="font-medium text-sm truncate">{{ row.productTitle }}</span>
              <el-tag size="small" type="info" effect="plain" class="shrink-0">
                {{ orderTypeLabel(row.orderType) }}
              </el-tag>
            </div>
            <div v-if="row.remark" class="text-xs truncate" style="color: var(--bf-text-muted);">
              {{ row.remark }}
            </div>
          </template>
        </el-table-column>

        <el-table-column :label="t('pluginPay.channelCode')" width="148">
          <template #default="{ row }">
            <div class="inline-flex items-center gap-1.5">
              <PayChannelIcon :channel="row.channelCode" class="w-4 h-4 shrink-0" />
              <el-tag :type="channelTagType(row.channelCode)" effect="plain" size="small">
                {{ channelLabel(row.channelCode) }}
              </el-tag>
            </div>
          </template>
        </el-table-column>

        <el-table-column :label="t('pluginPay.amount')" width="110" align="right">
          <template #default="{ row }">
            <span class="font-mono font-semibold text-sm whitespace-nowrap">
              {{ formatCentsAmount(row.amountCents, row.currency) }}
            </span>
          </template>
        </el-table-column>

        <el-table-column :label="t('pluginPay.status')" width="92" align="center">
          <template #default="{ row }">
            <el-tag :type="orderStatusTagType(row.status)" size="small" effect="plain">
              {{ orderStatusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.createdAt')" width="165">
          <template #default="{ row }">
            <span class="text-xs font-mono whitespace-nowrap" style="color: var(--bf-text-secondary);">
              {{ formatDateTime(row.paidAt || row.createdAt) }}
            </span>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.actions')" width="185" fixed="right">
          <template #default="{ row }">
            <div class="flex items-center gap-x-2 gap-y-1 flex-wrap [&_.el-button+.el-button]:!ml-0">
              <el-button
                v-if="hasRealPayPayload(row)"
                size="small"
                type="primary"
                link
                @click="openCheckoutPreviewFromOrder(row)"
              >
                <QrCode class="w-3.5 h-3.5 mr-1" />
                {{ t('pluginPay.viewPayPayload') }}
              </el-button>

              <el-button
                v-if="canCloseOrSync(row)"
                v-permission="'plugin:pay:write'"
                size="small"
                type="success"
                link
                :loading="syncingOrderNo === row.orderNo"
                @click="handleSyncOrder(row)"
              >
                <RefreshCw v-if="syncingOrderNo !== row.orderNo" class="w-3.5 h-3.5 mr-1" />
                {{ t('pluginPay.syncStatus') }}
              </el-button>

              <span v-if="canCloseOrSync(row)" v-permission="'plugin:pay:write'" class="inline-flex">
                <el-popconfirm
                  :title="t('pluginPay.closeOrderConfirm', { orderNo: row.orderNo })"
                  :confirm-button-text="t('common.confirm')"
                  :cancel-button-text="t('common.cancel')"
                  @confirm="handleCloseOrder(row)"
                >
                  <template #reference>
                    <el-button
                      size="small"
                      type="warning"
                      link
                      :loading="closingOrderNo === row.orderNo"
                    >
                      <Ban v-if="closingOrderNo !== row.orderNo" class="w-3.5 h-3.5 mr-1" />
                      {{ t('pluginPay.closeOrder') }}
                    </el-button>
                  </template>
                </el-popconfirm>
              </span>

              <el-button
                v-if="canRefund(row)"
                v-permission="'plugin:pay:write'"
                size="small"
                type="danger"
                link
                @click="openRefundDialog(row)"
              >
                <RotateCcw class="w-3.5 h-3.5 mr-1" />
                {{ t('pluginPay.refundAction') }}
              </el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <div class="flex justify-end pt-2">
        <el-pagination
          v-model:current-page="page"
          v-model:page-size="pageSize"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          background
          @current-change="handlePageChange"
          @size-change="handlePageSizeChange"
        />
      </div>
    </section>

    <!-- Create Order Dialog -->
    <el-dialog
      v-model="createDialogVisible"
      :title="t('pluginPay.createDialog.title')"
      width="560px"
      destroy-on-close
    >
      <el-form
        ref="createFormRef"
        :model="createForm"
        :rules="createFormRules"
        label-position="top"
      >
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('pluginPay.createDialog.channelLabel')" prop="channelCode">
            <el-select
              v-model="createForm.channelCode"
              class="w-full"
              @change="handleChannelSelectChange"
            >
              <el-option
                v-for="ch in PAY_CHANNEL_CODES"
                :key="ch"
                :label="channelLabel(ch)"
                :value="ch"
              />
            </el-select>
          </el-form-item>

          <el-form-item :label="t('pluginPay.createDialog.orderTypeLabel')" prop="orderType">
            <el-select v-model="createForm.orderType" class="w-full">
              <el-option
                v-for="ot in PAY_ORDER_TYPES"
                :key="ot"
                :label="orderTypeLabel(ot)"
                :value="ot"
              />
            </el-select>
          </el-form-item>
        </div>

        <el-form-item :label="t('pluginPay.createDialog.productTitleLabel')" prop="productTitle">
          <el-input
            v-model="createForm.productTitle"
            :placeholder="t('pluginPay.createDialog.productTitlePlaceholder')"
          />
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('pluginPay.createDialog.amountYuanLabel')" prop="amountMajor">
            <el-input-number
              v-model="createForm.amountMajor"
              :min="0.01"
              :max="99999999"
              :precision="2"
              :step="10"
              class="!w-full"
            />
            <div class="text-xs mt-1 font-mono" style="color: var(--bf-text-muted);">
              {{ t('pluginPay.createDialog.amountCentsHint', { cents: computedAmountCents }) }}
            </div>
          </el-form-item>

          <el-form-item :label="t('pluginPay.createDialog.currencyLabel')">
            <el-select v-model="createForm.currency" class="w-full">
              <el-option label="CNY (¥)" value="CNY" />
              <el-option label="USD ($)" value="USD" />
              <el-option label="EUR (€)" value="EUR" />
            </el-select>
          </el-form-item>
        </div>

        <el-form-item :label="t('pluginPay.createDialog.remarkLabel')">
          <el-input
            v-model="createForm.remark"
            type="textarea"
            :rows="2"
            :placeholder="t('pluginPay.createDialog.remarkPlaceholder')"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="createDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="creatingOrder" @click="handleCreateOrder">
          {{ t('pluginPay.createDialog.submitBtn') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- Checkout / QR Payload Preview Dialog -->
    <el-dialog
      v-model="checkoutDialogVisible"
      :title="t('pluginPay.checkoutDialog.title')"
      width="540px"
    >
      <div v-if="checkoutPreview" class="space-y-4">
        <div
          class="rounded-xl border p-3.5 flex items-center gap-3"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
        >
          <CheckCircle2 class="w-5 h-5 text-emerald-500 shrink-0" />
          <div class="text-xs leading-relaxed" style="color: var(--bf-text-secondary);">
            {{
              t('pluginPay.checkoutDialog.subtitle', {
                channel: channelLabel(checkoutPreview.channelCode),
              })
            }}
          </div>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-12 gap-4 items-center">
          <div
            class="sm:col-span-5 flex flex-col items-center justify-center p-4 rounded-xl border"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
          >
            <QrCodeCanvas
              :content="activeQrPayload"
              :size="176"
              :alt="checkoutPreview.orderNo"
            />
            <span class="text-[11px] mt-2" style="color: var(--bf-text-muted);">
              {{ t('pluginPay.checkoutDialog.qrScannableCaption') }}
            </span>
          </div>

          <div class="sm:col-span-7 space-y-2.5 text-sm">
            <div>
              <div class="text-xs" style="color: var(--bf-text-muted);">
                {{ t('pluginPay.checkoutDialog.orderNoLabel') }}
              </div>
              <div class="bf-mono-pill mt-1">{{ checkoutPreview.orderNo }}</div>
            </div>
            <div>
              <div class="text-xs" style="color: var(--bf-text-muted);">
                {{ t('pluginPay.productTitle') }}
              </div>
              <div class="font-medium mt-0.5">{{ checkoutPreview.productTitle }}</div>
            </div>
            <div>
              <div class="text-xs" style="color: var(--bf-text-muted);">
                {{ t('pluginPay.checkoutDialog.amountLabel') }}
              </div>
              <div class="text-xl font-bold font-mono text-emerald-600 dark:text-emerald-400">
                {{ formatCentsAmount(checkoutPreview.amountCents, checkoutPreview.currency) }}
              </div>
            </div>
          </div>
        </div>

        <div class="space-y-1.5">
          <div class="text-xs font-medium" style="color: var(--bf-text-secondary);">
            {{ t('pluginPay.checkoutDialog.payloadLabel') }}
          </div>
          <pre
            class="rounded-xl border p-3 text-xs font-mono whitespace-pre-wrap break-all m-0"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
          >{{ activeQrPayload }}</pre>
          <div v-if="checkoutPreview.prepayId" class="text-[11px] font-mono" style="color: var(--bf-text-muted);">
            {{ t('pluginPay.checkoutDialog.prepayIdLabel', { id: checkoutPreview.prepayId }) }}
          </div>
        </div>
      </div>

      <template #footer>
        <el-button
          v-if="checkoutPreview"
          plain
          @click="copyText(activeQrPayload, 'pay-qr')"
        >
          <Check v-if="copiedMarker === 'pay-qr'" class="w-3.5 h-3.5 mr-1 text-emerald-500" />
          <Copy v-else class="w-3.5 h-3.5 mr-1" />
          {{ t('pluginPay.checkoutDialog.copyPayload') }}
        </el-button>
        <a
          v-if="checkoutPreview && isHttpCheckoutUrl"
          :href="checkoutPreview.checkoutUrl"
          target="_blank"
          rel="noopener noreferrer"
          class="el-button el-button--primary ml-2 no-underline"
        >
          <ExternalLink class="w-3.5 h-3.5 mr-1" />
          {{ t('pluginPay.checkoutDialog.openCheckout') }}
        </a>
        <el-button @click="checkoutDialogVisible = false">{{ t('common.close') }}</el-button>
      </template>
    </el-dialog>

    <!-- Refund Dialog -->
    <el-dialog
      v-model="refundDialogVisible"
      :title="t('pluginPay.refundDialog.title')"
      width="480px"
      destroy-on-close
    >
      <div v-if="refundTargetOrder" class="space-y-4">
        <div class="rounded-xl border border-amber-500/30 bg-amber-500/5 p-3.5 text-xs leading-relaxed">
          {{
            t('pluginPay.refundDialog.confirmHint', {
              orderNo: refundTargetOrder.orderNo,
              amount: formatCentsAmount(refundTargetOrder.amountCents, refundTargetOrder.currency),
            })
          }}
        </div>

        <div class="space-y-1.5">
          <label class="text-xs font-medium block" style="color: var(--bf-text-secondary);">
            {{ t('pluginPay.refundDialog.reasonLabel') }}
          </label>
          <el-input
            v-model="refundReason"
            type="textarea"
            :rows="3"
            :placeholder="t('pluginPay.refundDialog.reasonPlaceholder')"
          />
        </div>
      </div>

      <template #footer>
        <el-button @click="refundDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="danger" :loading="refunding" @click="handleConfirmRefund">
          {{ t('pluginPay.refundDialog.submitBtn') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
