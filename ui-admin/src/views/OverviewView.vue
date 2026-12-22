<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { useI18n } from 'vue-i18n';
import * as echarts from 'echarts';
import {
  Activity,
  ArrowUpRight,
  BookMarked,
  Clock,
  Coins,
  Cpu,
  CreditCard,
  Database,
  FileCode2,
  FormInput,
  GitBranch,
  Mail,
  MessageSquare,
  RefreshCw,
  Server,
  ShieldCheck,
  Sparkles,
  Users,
  Zap,
} from '@lucide/vue';
import { aiApi } from '@/api/ai';
import { infraApi, type PlatformMetaResponse } from '@/api/infra';
import { useAppStore } from '@/stores/app';
import { useAuthStore } from '@/stores/auth';
import type { AiUsageSummary, DailyUsageTrendItem } from '@/types/ai';
import type { ServerMetricsView } from '@/types/infra';

defineOptions({ name: 'OverviewView' });

const { t } = useI18n();
const router = useRouter();
const appStore = useAppStore();
const authStore = useAuthStore();

const loading = ref(false);
const connected = ref(false);
const meta = ref<PlatformMetaResponse | null>(null);
const usageSummary = ref<AiUsageSummary | null>(null);
const usageTrend = ref<DailyUsageTrendItem[]>([]);
const serverMetrics = ref<ServerMetricsView | null>(null);
const unreadMessages = ref<number>(0);

const greetingText = computed(() => {
  const hour = new Date().getHours();
  const key =
    hour < 6
      ? 'overview.greetingNight'
      : hour < 12
        ? 'overview.greetingMorning'
        : hour < 14
          ? 'overview.greetingNoon'
          : hour < 18
            ? 'overview.greetingAfternoon'
            : 'overview.greetingEvening';
  const name = authStore.subject?.displayName || authStore.subject?.username || '';
  return t(key, { name });
});

const todayDateLabel = computed(() => {
  const loc = appStore.locale === 'en-US' ? 'en-US' : 'zh-CN';
  return new Intl.DateTimeFormat(loc, {
    year: 'numeric',
    month: 'long',
    day: 'numeric',
    weekday: 'long',
  }).format(new Date());
});

const canOpenAiChat = computed(() => authStore.hasPermission('ai:chat:use'));
const canOpenAiGovernance = computed(() => authStore.hasPermission('ai:audit:read'));
const canOpenMonitor = computed(
  () => authStore.isPlatformSuperAdmin && authStore.hasPermission('infra:monitor:read'),
);

function openInboxFromCard(): void {
  window.dispatchEvent(new CustomEvent('bf:open-inbox'));
}

function navigateIfAllowed(path: string, allowed: boolean): void {
  if (allowed) {
    void router.push(path);
  }
}

const trendChartRef = ref<HTMLDivElement | null>(null);
const modelChartRef = ref<HTMLDivElement | null>(null);
let trendChart: echarts.ECharts | null = null;
let modelChart: echarts.ECharts | null = null;
let resizeObserver: ResizeObserver | null = null;

function formatCompactNumber(val?: number | null): string {
  const n = Number(val ?? 0);
  if (!Number.isFinite(n)) return '0';
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(2)}M`;
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}K`;
  return n.toLocaleString('en-US');
}

function formatRmb(val?: number | null): string {
  const n = Number(val ?? 0);
  if (!Number.isFinite(n)) return '¥0.00';
  return `¥${n.toFixed(n > 0 && n < 0.01 ? 4 : 2)}`;
}

const quickActions = computed(() =>
  [
    {
      path: '/ai/chat',
      labelKey: 'nav.aiChat',
      descKey: 'overview.quickDesc.aiChat',
      icon: MessageSquare,
      permission: 'ai:chat:use',
    },
    {
      path: '/ai/rag',
      labelKey: 'nav.aiRag',
      descKey: 'overview.quickDesc.aiRag',
      icon: BookMarked,
      permission: 'ai:rag:read',
    },
    {
      path: '/ai/workflows',
      labelKey: 'nav.aiWorkflows',
      descKey: 'overview.quickDesc.aiWorkflows',
      icon: GitBranch,
      permission: 'ai:workflow:read',
    },
    {
      path: '/plugins/pay',
      labelKey: 'nav.pluginPay',
      descKey: 'overview.quickDesc.payCenter',
      icon: CreditCard,
      permission: 'plugin:pay:read',
      pluginId: 'pay',
    },
    {
      path: '/lowcode/forms',
      labelKey: 'nav.lowcodeForms',
      descKey: 'overview.quickDesc.dynamicForms',
      icon: FormInput,
      permission: 'lowcode:form:read',
    },
    {
      path: '/lowcode/codegen',
      labelKey: 'nav.lowcodeCodegen',
      descKey: 'overview.quickDesc.codegen',
      icon: FileCode2,
      permission: 'codegen:manage:read',
    },
    {
      path: '/infra/monitor',
      labelKey: 'nav.monitor',
      descKey: 'overview.quickDesc.monitor',
      icon: Activity,
      permission: 'infra:monitor:read',
    },
    {
      path: '/system/users',
      labelKey: 'nav.users',
      descKey: 'overview.quickDesc.users',
      icon: Users,
      permission: 'iam:user:read',
    },
  ].filter((item) => {
    if (!authStore.hasPermission(item.permission)) {
      return false;
    }
    if ('pluginId' in item && item.pluginId && meta.value?.enabledPlugins) {
      return meta.value.enabledPlugins.includes(item.pluginId);
    }
    return true;
  }),
);

function renderCharts(): void {
  const isDark = appStore.darkMode;
  const textColor = isDark ? '#cbd5e1' : '#475569';
  const mutedColor = isDark ? '#64748b' : '#94a3b8';
  const splitLineColor = isDark ? 'rgba(148, 163, 184, 0.12)' : 'rgba(148, 163, 184, 0.2)';
  const accentColor =
    getComputedStyle(document.documentElement).getPropertyValue('--bf-accent').trim() || '#2563eb';

  if (trendChartRef.value) {
    if (!trendChart) {
      trendChart = echarts.init(trendChartRef.value);
    }
    const dates = usageTrend.value.map((d) => d.date.slice(5));
    const tokens = usageTrend.value.map((d) => d.totalTokens);
    const costs = usageTrend.value.map((d) => Number(d.estimatedCostRmb ?? 0));

    trendChart.setOption({
      backgroundColor: 'transparent',
      tooltip: {
        trigger: 'axis',
        backgroundColor: isDark ? '#1e293b' : '#ffffff',
        borderColor: isDark ? '#334155' : '#e2e8f0',
        textStyle: { color: isDark ? '#f8fafc' : '#0f172a', fontSize: 12 },
      },
      legend: {
        top: 0,
        left: 'center',
        itemGap: 20,
        textStyle: { color: textColor, fontSize: 12 },
      },
      grid: { top: 46, left: 52, right: 56, bottom: 28 },
      xAxis: {
        type: 'category',
        boundaryGap: false,
        data: dates.length > 0 ? dates : ['-'],
        axisLabel: { color: mutedColor, fontSize: 11 },
        axisLine: { lineStyle: { color: splitLineColor } },
      },
      yAxis: [
        {
          type: 'value',
          name: 'Tokens',
          nameGap: 12,
          nameTextStyle: { color: mutedColor, fontSize: 11 },
          axisLabel: { color: mutedColor, fontSize: 11 },
          splitLine: { lineStyle: { color: splitLineColor } },
        },
        {
          type: 'value',
          name: '¥ RMB',
          nameGap: 12,
          nameTextStyle: { color: mutedColor, fontSize: 11 },
          axisLabel: { color: mutedColor, fontSize: 11, formatter: '¥{value}' },
          splitLine: { show: false },
        },
      ],
      series: [
        {
          name: t('overview.charts.tokensSeries'),
          type: 'line',
          smooth: true,
          symbolSize: 6,
          yAxisIndex: 0,
          data: tokens.length > 0 ? tokens : [0],
          itemStyle: { color: accentColor },
          areaStyle: {
            color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
              { offset: 0, color: `${accentColor}44` },
              { offset: 1, color: `${accentColor}05` },
            ]),
          },
        },
        {
          name: t('overview.charts.costSeries'),
          type: 'line',
          smooth: true,
          symbolSize: 6,
          yAxisIndex: 1,
          data: costs.length > 0 ? costs : [0],
          itemStyle: { color: '#10b981' },
          lineStyle: { width: 2, type: 'dashed' },
        },
      ],
    });
  }

  if (modelChartRef.value) {
    if (!modelChart) {
      modelChart = echarts.init(modelChartRef.value);
    }
    const items = (usageSummary.value?.byModel ?? []).map((item) => ({
      name: item.providerCode ? `${item.providerCode} / ${item.modelName}` : item.modelName,
      value: item.totalTokens,
    }));

    modelChart.setOption({
      backgroundColor: 'transparent',
      tooltip: {
        trigger: 'item',
        formatter: '{b}<br/>Tokens: {c} ({d}%)',
        backgroundColor: isDark ? '#1e293b' : '#ffffff',
        borderColor: isDark ? '#334155' : '#e2e8f0',
        textStyle: { color: isDark ? '#f8fafc' : '#0f172a', fontSize: 12 },
      },
      legend: {
        bottom: 0,
        type: 'scroll',
        textStyle: { color: textColor, fontSize: 11 },
      },
      color: [accentColor, '#10b981', '#f59e0b', '#8b5cf6', '#06b6d4', '#f43f5e'],
      series: [
        {
          name: t('overview.charts.modelDistTitle'),
          type: 'pie',
          radius: ['52%', '76%'],
          center: ['50%', '43%'],
          avoidLabelOverlap: true,
          itemStyle: {
            borderRadius: 6,
            borderColor: isDark ? '#111827' : '#ffffff',
            borderWidth: 2,
          },
          label: { show: false },
          emphasis: {
            label: { show: true, fontSize: 12, fontWeight: 'bold', color: textColor },
          },
          data:
            items.length > 0
              ? items
              : [{ name: t('common.noData'), value: 0 }],
        },
      ],
    });
  }
}

async function loadDashboard(): Promise<void> {
  loading.value = true;
  try {
    const tasks: Array<Promise<void>> = [
      infraApi
        .getPlatformMeta()
        .then((res) => {
          meta.value = res;
          connected.value = true;
        })
        .catch(() => {
          connected.value = false;
        }),
      infraApi
        .getUnreadMessageCount()
        .then((count) => {
          unreadMessages.value = Number(count ?? 0);
        })
        .catch(() => {
          unreadMessages.value = 0;
        }),
    ];

    if (authStore.hasPermission('ai:audit:read')) {
      tasks.push(
        aiApi
          .getUsageSummary(true)
          .then((res) => {
            usageSummary.value = res;
          })
          .catch(() => {
            usageSummary.value = null;
          }),
        aiApi
          .getUsageTrend(7, true)
          .then((res) => {
            usageTrend.value = res ?? [];
          })
          .catch(() => {
            usageTrend.value = [];
          }),
      );
    }

    if (authStore.isPlatformSuperAdmin && authStore.hasPermission('infra:monitor:read')) {
      tasks.push(
        infraApi
          .getServerMetrics(true)
          .then((res) => {
            serverMetrics.value = res;
          })
          .catch(() => {
            serverMetrics.value = null;
          }),
      );
    }

    await Promise.all(tasks);
    await nextTick();
    renderCharts();
  } finally {
    loading.value = false;
  }
}

watch(
  () => [appStore.darkMode, appStore.accentTheme, appStore.locale],
  () => {
    void nextTick().then(() => renderCharts());
  },
);

onMounted(() => {
  void loadDashboard();
  resizeObserver = new ResizeObserver(() => {
    trendChart?.resize();
    modelChart?.resize();
  });
  if (trendChartRef.value) resizeObserver.observe(trendChartRef.value);
  if (modelChartRef.value) resizeObserver.observe(modelChartRef.value);
});

onBeforeUnmount(() => {
  resizeObserver?.disconnect();
  trendChart?.dispose();
  modelChart?.dispose();
  trendChart = null;
  modelChart = null;
});
</script>

<template>
  <div class="space-y-6">
    <!-- Personalized Enterprise Workspace Header -->
    <section class="bf-card p-5 sm:p-6">
      <div class="flex flex-wrap items-center justify-between gap-4">
        <div class="space-y-1.5 min-w-0">
          <div class="flex flex-wrap items-center gap-2.5">
            <h1 class="text-xl sm:text-2xl font-bold tracking-tight">
              {{ greetingText }}
            </h1>
            <span
              class="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full text-xs font-medium border"
              :class="
                connected
                  ? 'bg-emerald-50 text-emerald-700 border-emerald-200 dark:bg-emerald-500/15 dark:text-emerald-300 dark:border-emerald-500/30'
                  : 'bg-slate-100 text-slate-600 border-slate-200 dark:bg-slate-800 dark:text-slate-300 dark:border-slate-700'
              "
            >
              <span
                class="w-1.5 h-1.5 rounded-full shrink-0"
                :class="connected ? 'bg-emerald-500' : 'bg-slate-400'"
              />
              {{ connected ? t('common.statusOnline') : t('common.statusOffline') }}
            </span>
          </div>
          <p class="text-xs sm:text-sm leading-relaxed" style="color: var(--bf-text-secondary);">
            {{ todayDateLabel }} · {{ t('overview.workspaceSubtitle') }}
          </p>
        </div>

        <div class="flex items-center gap-2 shrink-0">
          <el-button
            v-if="canOpenAiChat"
            type="primary"
            @click="router.push('/ai/chat')"
          >
            <Sparkles class="w-4 h-4 mr-1.5" />
            {{ t('overview.startAiChat') }}
          </el-button>
          <el-button :loading="loading" @click="loadDashboard">
            <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
            {{ t('common.refresh') }}
          </el-button>
        </div>
      </div>
    </section>

    <!-- 6 Live KPI Metric Cards -->
    <section class="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-3 gap-4">
      <div
        class="bf-card p-5 flex items-start justify-between gap-3"
        :class="canOpenAiGovernance ? 'bf-card-interactive' : ''"
        @click="navigateIfAllowed('/ai/governance', canOpenAiGovernance)"
      >
        <div class="space-y-1">
          <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('overview.kpi.totalTokens') }}</div>
          <div class="text-2xl font-bold font-mono tracking-tight">
            {{ formatCompactNumber(usageSummary?.totalTokens) }}
          </div>
          <div class="text-[11px]" style="color: var(--bf-text-secondary);">
            {{ t('overview.kpi.todayTokens', { count: formatCompactNumber(usageSummary?.todayTokens) }) }}
          </div>
        </div>
        <div class="w-10 h-10 rounded-xl flex items-center justify-center shrink-0" style="background: var(--bf-accent-soft); color: var(--bf-accent);">
          <Zap class="w-5 h-5" />
        </div>
      </div>

      <div
        class="bf-card p-5 flex items-start justify-between gap-3"
        :class="canOpenAiGovernance ? 'bf-card-interactive' : ''"
        @click="navigateIfAllowed('/ai/governance', canOpenAiGovernance)"
      >
        <div class="space-y-1">
          <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('overview.kpi.estimatedCost') }}</div>
          <div class="text-2xl font-bold font-mono tracking-tight text-emerald-600 dark:text-emerald-400">
            {{ formatRmb(usageSummary?.totalEstimatedCostRmb) }}
          </div>
          <div class="text-[11px]" style="color: var(--bf-text-secondary);">
            {{ t('overview.kpi.totalRequests', { count: formatCompactNumber(usageSummary?.totalRequests) }) }}
          </div>
        </div>
        <div class="w-10 h-10 rounded-xl flex items-center justify-center shrink-0 bg-emerald-500/10 text-emerald-500">
          <Coins class="w-5 h-5" />
        </div>
      </div>

      <div
        class="bf-card p-5 flex items-start justify-between gap-3"
        :class="canOpenAiGovernance ? 'bf-card-interactive' : ''"
        @click="navigateIfAllowed('/ai/governance', canOpenAiGovernance)"
      >
        <div class="space-y-1">
          <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('overview.kpi.guardProtection') }}</div>
          <div class="text-2xl font-bold font-mono tracking-tight">
            {{ formatCompactNumber(usageSummary?.totalPiiRedactions) }}
          </div>
          <div class="text-[11px]" style="color: var(--bf-text-secondary);">
            {{ t('overview.kpi.blockedEvents', { count: usageSummary?.totalBlockedEvents ?? 0 }) }}
          </div>
        </div>
        <div class="w-10 h-10 rounded-xl flex items-center justify-center shrink-0 bg-amber-500/10 text-amber-500">
          <ShieldCheck class="w-5 h-5" />
        </div>
      </div>

      <div
        class="bf-card bf-card-interactive p-5 flex items-start justify-between gap-3"
        role="button"
        tabindex="0"
        @click="openInboxFromCard"
        @keyup.enter="openInboxFromCard"
      >
        <div class="space-y-1">
          <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('overview.kpi.unreadInbox') }}</div>
          <div class="text-2xl font-bold font-mono tracking-tight">
            {{ unreadMessages }}
          </div>
          <div class="text-[11px]" style="color: var(--bf-text-secondary);">
            {{ t('overview.kpi.unreadInboxHint') }}
          </div>
        </div>
        <div class="w-10 h-10 rounded-xl flex items-center justify-center shrink-0 bg-violet-500/10 text-violet-500">
          <Mail class="w-5 h-5" />
        </div>
      </div>

      <div
        class="bf-card p-5 flex items-start justify-between gap-3"
        :class="canOpenMonitor ? 'bf-card-interactive' : ''"
        @click="navigateIfAllowed('/infra/monitor', canOpenMonitor)"
      >
        <div class="space-y-1">
          <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('overview.kpi.jvmHeap') }}</div>
          <div class="text-2xl font-bold font-mono tracking-tight">
            {{ serverMetrics ? `${serverMetrics.heapUsagePercent}%` : '-' }}
          </div>
          <div class="text-[11px] font-mono" style="color: var(--bf-text-secondary);">
            {{ serverMetrics ? `${serverMetrics.heapUsedMb} / ${serverMetrics.heapMaxMb} MB` : 'JDK 21 LTS' }}
          </div>
        </div>
        <div class="w-10 h-10 rounded-xl flex items-center justify-center shrink-0 bg-sky-500/10 text-sky-500">
          <Cpu class="w-5 h-5" />
        </div>
      </div>

      <div
        class="bf-card p-5 flex items-start justify-between gap-3"
        :class="canOpenMonitor ? 'bf-card-interactive' : ''"
        @click="navigateIfAllowed('/infra/monitor', canOpenMonitor)"
      >
        <div class="space-y-1">
          <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('overview.kpi.hikariAndRedis') }}</div>
          <div class="text-2xl font-bold font-mono tracking-tight">
            {{
              serverMetrics?.datasourcePool?.available
                ? `${serverMetrics.datasourcePool.activeConnections}/${serverMetrics.datasourcePool.maxPoolSize}`
                : meta?.databaseVendor || 'MYSQL'
            }}
          </div>
          <div class="text-[11px] font-mono" style="color: var(--bf-text-secondary);">
            Redis:
            {{
              serverMetrics?.redisInfo?.connected
                ? t('overview.kpi.redisHitStats', {
                    hitRate: serverMetrics.redisInfo.hitRatePercent,
                    memory: serverMetrics.redisInfo.usedMemoryHuman,
                  })
                : t('overview.kpi.redisLocalFallback')
            }}
          </div>
        </div>
        <div class="w-10 h-10 rounded-xl flex items-center justify-center shrink-0 bg-indigo-500/10 text-indigo-500">
          <Database class="w-5 h-5" />
        </div>
      </div>
    </section>

    <!-- 2 Real ECharts Executive Charts -->
    <section class="grid grid-cols-1 lg:grid-cols-12 gap-4">
      <div class="bf-card p-5 lg:col-span-8 space-y-3">
        <div class="flex items-center justify-between gap-2">
          <div>
            <h2 class="text-sm font-semibold">{{ t('overview.charts.trendTitle') }}</h2>
            <p class="text-xs" style="color: var(--bf-text-muted);">{{ t('overview.charts.trendDesc') }}</p>
          </div>
          <el-tag size="small" effect="plain" class="font-mono">7D</el-tag>
        </div>
        <div ref="trendChartRef" class="w-full h-[290px]" />
      </div>

      <div class="bf-card p-5 lg:col-span-4 space-y-3">
        <div>
          <h2 class="text-sm font-semibold">{{ t('overview.charts.modelDistTitle') }}</h2>
          <p class="text-xs" style="color: var(--bf-text-muted);">{{ t('overview.charts.modelDistDesc') }}</p>
        </div>
        <div ref="modelChartRef" class="w-full h-[290px]" />
      </div>
    </section>

    <!-- System Health / Runtime Live Card -->
    <section class="bf-card p-5 sm:p-6 space-y-4">
      <div class="flex items-center justify-between gap-2">
        <div class="flex items-center gap-2">
          <Server class="w-4 h-4" style="color: var(--bf-accent);" />
          <h2 class="text-sm font-semibold">{{ t('overview.healthCardTitle') }}</h2>
        </div>
        <el-button
          v-if="canOpenMonitor"
          link
          type="primary"
          size="small"
          @click="router.push('/infra/monitor')"
        >
          {{ t('overview.viewMonitorDetail') }}
          <ArrowUpRight class="w-3.5 h-3.5 ml-0.5" />
        </el-button>
      </div>

      <div class="grid grid-cols-2 sm:grid-cols-4 gap-3">
        <div class="rounded-xl p-3.5" style="background: var(--bf-bg-subtle);">
          <div class="text-[11px]" style="color: var(--bf-text-muted);">{{ t('overview.databaseVendor') }}</div>
          <div class="text-sm font-semibold font-mono mt-1">
            {{ serverMetrics?.databaseVendor || meta?.databaseVendor || 'MYSQL / PG' }}
          </div>
          <div class="text-[11px] mt-0.5" style="color: var(--bf-text-muted);">
            {{
              (serverMetrics?.nativePgVector || meta?.nativePgVector)
                ? t('overview.pgvectorNative')
                : t('overview.dualDbReady')
            }}
          </div>
        </div>

        <div class="rounded-xl p-3.5" style="background: var(--bf-bg-subtle);">
          <div class="text-[11px]" style="color: var(--bf-text-muted);">{{ t('overview.virtualThread') }}</div>
          <div class="text-sm font-semibold mt-1">
            {{
              (serverMetrics?.virtualThreadsReady || meta?.virtualThreadActive)
                ? t('overview.enabled')
                : t('overview.jdk21Ready')
            }}
          </div>
          <div class="text-[11px] mt-0.5 font-mono" style="color: var(--bf-text-muted);">
            {{
              serverMetrics
                ? t('overview.jvmThreadsDetail', {
                    version: serverMetrics.jvmVersion,
                    threads: serverMetrics.threadCount,
                  })
                : 'Spring Boot 4.2'
            }}
          </div>
        </div>

        <div class="rounded-xl p-3.5" style="background: var(--bf-bg-subtle);">
          <div class="text-[11px]" style="color: var(--bf-text-muted);">{{ t('overview.hikariPool') }}</div>
          <div class="text-sm font-semibold font-mono mt-1">
            {{
              serverMetrics?.datasourcePool?.available
                ? t('overview.hikariPoolDetail', {
                    active: serverMetrics.datasourcePool.activeConnections,
                    idle: serverMetrics.datasourcePool.idleConnections,
                  })
                : 'N/A'
            }}
          </div>
          <div class="text-[11px] mt-0.5 font-mono" style="color: var(--bf-text-muted);">
            {{ serverMetrics?.datasourcePool?.poolName || 'HikariCP' }}
          </div>
        </div>

        <div class="rounded-xl p-3.5" style="background: var(--bf-bg-subtle);">
          <div class="flex items-center justify-between text-[11px]" style="color: var(--bf-text-muted);">
            <span>{{ t('overview.scheduledJobs') }}</span>
            <Clock class="w-3.5 h-3.5 shrink-0" />
          </div>
          <div class="text-sm font-semibold font-mono mt-1">
            {{ t('overview.activeJobs', { count: serverMetrics?.activeCronJobs ?? 0 }) }}
          </div>
          <div class="text-[11px] mt-0.5 text-emerald-600 dark:text-emerald-400">
            {{ t('overview.localDataSafe') }}
          </div>
        </div>
      </div>
    </section>

    <!-- Quick Actions Grid -->
    <section v-if="quickActions.length > 0" class="space-y-3">
      <h2 class="text-sm font-semibold tracking-tight">{{ t('overview.quickActionsTitle') }}</h2>
      <div class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
        <button
          v-for="action in quickActions"
          :key="action.path"
          type="button"
          class="bf-card p-4 text-left flex items-start gap-3 cursor-pointer group"
          @click="router.push(action.path)"
        >
          <div
            class="w-9 h-9 rounded-xl flex items-center justify-center shrink-0"
            style="background: var(--bf-accent-soft); color: var(--bf-accent);"
          >
            <component :is="action.icon" class="w-4 h-4" />
          </div>
          <div class="min-w-0 flex-1">
            <div class="flex items-center justify-between gap-1">
              <span class="text-sm font-semibold truncate" style="color: var(--bf-text-primary);">
                {{ t(action.labelKey) }}
              </span>
              <ArrowUpRight class="w-3.5 h-3.5 shrink-0 opacity-50 group-hover:opacity-100 transition-opacity" />
            </div>
            <div class="text-xs mt-0.5 line-clamp-2" style="color: var(--bf-text-muted);">
              {{ t(action.descKey) }}
            </div>
          </div>
        </button>
      </div>
    </section>
  </div>
</template>
