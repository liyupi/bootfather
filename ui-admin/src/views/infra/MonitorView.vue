<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, ElMessageBox } from 'element-plus';
import {
  Activity,
  AlertTriangle,
  Cpu,
  Database,
  Gauge,
  HardDrive,
  LogOut,
  RefreshCw,
  Search,
  Server,
  ShieldCheck,
  Trash2,
  Users,
  Zap,
} from '@lucide/vue';
import { authApi } from '@/api/auth';
import { infraApi } from '@/api/infra';
import { useAuthStore } from '@/stores/auth';
import type { OnlineSessionSummary } from '@/types/iam';
import type {
  CacheRuntimeStats,
  DatasourcePoolMetrics,
  PerformanceSnapshot,
  RedisServerInfo,
  ServerMetricsView,
} from '@/types/infra';
import { formatDateTime } from '@/utils/format';

defineOptions({ name: 'MonitorView' });

const { t } = useI18n();
const authStore = useAuthStore();

const activeTab = ref<'server' | 'cache' | 'sessions' | 'performance'>(
  authStore.isPlatformSuperAdmin ? 'server' : 'sessions',
);
const loading = ref(false);
const sessionsLoading = ref(false);
const perfLoading = ref(false);
const clearingCache = ref(false);
const kickingUserId = ref<number | null>(null);
const sessionKeyword = ref('');

const serverMetrics = ref<ServerMetricsView | null>(null);
const datasourceMetrics = ref<DatasourcePoolMetrics | null>(null);
const redisInfo = ref<RedisServerInfo | null>(null);
const cacheStats = ref<CacheRuntimeStats | null>(null);
const performance = ref<PerformanceSnapshot | null>(null);
const sessions = ref<OnlineSessionSummary[]>([]);

const canKickSessions = computed(() => authStore.hasPermission('iam:session:kick'));
const isPlatformSuperAdmin = computed(() => authStore.isPlatformSuperAdmin);

const activePool = computed(() => datasourceMetrics.value ?? serverMetrics.value?.datasourcePool ?? null);
const activeRedis = computed(() => redisInfo.value ?? serverMetrics.value?.redisInfo ?? null);

const poolUsagePercent = computed(() => {
  const pool = activePool.value;
  if (!pool || !pool.available || pool.maxPoolSize <= 0) return 0;
  return Math.min(100, Math.round((pool.activeConnections * 100) / pool.maxPoolSize));
});

const uptimeLabel = computed(() => formatUptime(serverMetrics.value?.uptimeSeconds ?? 0));

function formatUptime(sec: number): string {
  const days = Math.floor(sec / 86400);
  const hours = Math.floor((sec % 86400) / 3600);
  const mins = Math.floor((sec % 3600) / 60);
  if (days > 0) return `${days}d ${hours}h ${mins}m`;
  if (hours > 0) return `${hours}h ${mins}m`;
  return `${mins}m ${sec % 60}s`;
}

const hitRatePercent = computed(() => {
  const rate = cacheStats.value?.l1HitRate ?? 0;
  return Math.round(rate * 10000) / 100;
});

function progressStatus(pct: number): '' | 'success' | 'warning' | 'exception' {
  if (pct >= 85) return 'exception';
  if (pct >= 70) return 'warning';
  return 'success';
}

function formatEpochMs(epochMs?: number | null): string {
  if (!epochMs) return '-';
  return formatDateTime(new Date(epochMs).toISOString());
}

const totalPerfErrors = computed(() =>
  (performance.value?.topEndpoints ?? []).reduce((sum, ep) => sum + (ep.errorCount ?? 0), 0),
);

function httpMethodTagType(method?: string | null): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
  switch ((method || '').toUpperCase()) {
    case 'GET':
      return 'primary';
    case 'POST':
      return 'success';
    case 'PUT':
    case 'PATCH':
      return 'warning';
    case 'DELETE':
      return 'danger';
    default:
      return 'info';
  }
}

function httpStatusTagType(status?: number | null): 'success' | 'warning' | 'danger' | 'info' {
  if (!status) return 'info';
  if (status >= 500) return 'danger';
  if (status >= 400) return 'warning';
  return 'success';
}

async function fetchPerformance(): Promise<void> {
  if (!isPlatformSuperAdmin.value) {
    performance.value = null;
    return;
  }
  perfLoading.value = true;
  try {
    performance.value = await infraApi.getPerformanceMetrics();
  } catch {
    performance.value = null;
  } finally {
    perfLoading.value = false;
  }
}

async function fetchSessions(): Promise<void> {
  sessionsLoading.value = true;
  try {
    sessions.value = await infraApi.listMonitorSessions(sessionKeyword.value);
  } catch {
    sessions.value = [];
  } finally {
    sessionsLoading.value = false;
  }
}

async function refreshAll(): Promise<void> {
  loading.value = true;
  try {
    const tasks: Promise<unknown>[] = [fetchSessions()];
    if (isPlatformSuperAdmin.value) {
      tasks.push(
        infraApi.getServerMetrics().then((res) => {
          serverMetrics.value = res;
        }),
        infraApi.getDatasourceMetrics().then((res) => {
          datasourceMetrics.value = res;
        }),
        infraApi.getRedisInfo().then((res) => {
          redisInfo.value = res;
        }),
        infraApi.getCacheMetrics().then((res) => {
          cacheStats.value = res;
        }),
        fetchPerformance(),
      );
    } else if (activeTab.value !== 'sessions') {
      activeTab.value = 'sessions';
    }
    await Promise.allSettled(tasks);
  } finally {
    loading.value = false;
  }
}

async function handleClearL1Cache(): Promise<void> {
  try {
    await ElMessageBox.confirm(t('monitor.clearL1Confirm'), t('common.confirm'), {
      type: 'warning',
    });
  } catch {
    return;
  }
  clearingCache.value = true;
  try {
    await infraApi.clearL1Cache();
    ElMessage.success(t('monitor.clearL1Success'));
    cacheStats.value = await infraApi.getCacheMetrics();
  } finally {
    clearingCache.value = false;
  }
}

async function handleKickSession(row: OnlineSessionSummary): Promise<void> {
  try {
    await ElMessageBox.confirm(
      t('monitor.kickConfirm', { username: row.username }),
      t('common.confirm'),
      { type: 'warning' },
    );
  } catch {
    return;
  }
  kickingUserId.value = row.userId;
  try {
    await authApi.kickSession(row.userId);
    ElMessage.success(t('monitor.kickSuccess', { username: row.username }));
    await fetchSessions();
  } finally {
    kickingUserId.value = null;
  }
}

onMounted(() => {
  void refreshAll();
});
</script>

<template>
  <div class="space-y-5">
    <!-- Header -->
    <div class="flex flex-wrap items-center justify-between gap-3">
      <div>
        <h1 class="text-xl font-semibold tracking-tight flex items-center gap-2">
          <Activity class="w-5 h-5" style="color: var(--bf-accent);" />
          {{ t('monitor.title') }}
        </h1>
        <p class="text-xs mt-1" style="color: var(--bf-text-secondary);">
          {{ t('monitor.subtitle') }}
        </p>
      </div>
      <div class="flex items-center gap-2">
        <el-button :loading="loading" @click="refreshAll">
          <RefreshCw class="w-4 h-4 mr-1.5" />
          {{ t('common.refresh') }}
        </el-button>
      </div>
    </div>

    <el-tabs v-model="activeTab" class="bf-card !px-5 !pt-3 !pb-5">
      <!-- Tab 1: Server / JVM / HikariCP / Virtual Threads (Platform Super Admin Only) -->
      <el-tab-pane v-if="isPlatformSuperAdmin" :label="t('monitor.tabs.server')" name="server">
        <div v-if="serverMetrics" class="space-y-5 pt-2">
          <div class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
            <div class="p-4 rounded-xl border space-y-2" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
              <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                <span>{{ t('monitor.heapUsage') }}</span>
                <Cpu class="w-4 h-4 shrink-0" />
              </div>
              <div class="text-sm xl:text-base font-semibold font-mono whitespace-nowrap tabular-nums">
                {{ serverMetrics.heapUsedMb }} / {{ serverMetrics.heapMaxMb }} MB
              </div>
              <el-progress
                :percentage="Math.min(100, serverMetrics.heapUsagePercent)"
                :status="progressStatus(serverMetrics.heapUsagePercent)"
                :stroke-width="6"
              />
            </div>

            <div class="p-4 rounded-xl border space-y-2" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
              <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                <span>{{ t('monitor.diskUsage') }}</span>
                <HardDrive class="w-4 h-4 shrink-0" />
              </div>
              <div class="text-sm xl:text-base font-semibold font-mono whitespace-nowrap tabular-nums">
                {{ Math.max(0, serverMetrics.diskTotalGb - serverMetrics.diskFreeGb).toFixed(1) }} / {{ serverMetrics.diskTotalGb.toFixed(1) }} GB
              </div>
              <el-progress
                :percentage="Math.min(100, serverMetrics.diskUsagePercent)"
                :status="progressStatus(serverMetrics.diskUsagePercent)"
                :stroke-width="6"
              />
              <div class="text-[11px] font-mono" style="color: var(--bf-text-muted);">
                {{ t('monitor.diskFreeSubtitle', { free: serverMetrics.diskFreeGb }) }}
              </div>
            </div>

            <div class="p-4 rounded-xl border space-y-2" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
              <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                <span>{{ t('monitor.threadsAndCron') }}</span>
                <Activity class="w-4 h-4 shrink-0" />
              </div>
              <div class="text-lg xl:text-xl font-semibold font-mono">
                {{ serverMetrics.threadCount }}
                <span class="text-xs font-normal" style="color: var(--bf-text-muted);">
                  ({{ t('monitor.daemonThreads', { count: serverMetrics.daemonThreadCount }) }})
                </span>
              </div>
              <div class="flex items-center gap-1.5 text-xs flex-wrap">
                <el-tag size="small" :type="serverMetrics.virtualThreadsReady ? 'success' : 'info'" effect="plain">
                  JDK {{ serverMetrics.jvmVersion }} · {{ t('monitor.virtualThreadsLabel') }}
                </el-tag>
                <el-tag size="small" type="primary" effect="plain">
                  {{ t('monitor.cronJobsCount', { count: serverMetrics.activeCronJobs }) }}
                </el-tag>
              </div>
            </div>

            <div class="p-4 rounded-xl border space-y-2" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
              <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                <span>{{ t('monitor.databaseAndSecurity') }}</span>
                <ShieldCheck class="w-4 h-4 text-emerald-500 shrink-0" />
              </div>
              <div class="text-lg xl:text-xl font-semibold font-mono">
                {{ serverMetrics.databaseVendor }}
              </div>
              <div class="flex flex-wrap items-center gap-1.5 text-xs">
                <el-tag size="small" :type="serverMetrics.zeroTelemetryActive ? 'success' : 'warning'" effect="plain">
                  {{ serverMetrics.zeroTelemetryActive ? t('common.zeroTelemetry') : t('monitor.telemetryEnabled') }}
                </el-tag>
                <el-tag size="small" effect="plain">
                  {{ serverMetrics.nativePgVector ? 'pgvector' : 'JDBC_COSINE' }}
                </el-tag>
              </div>
            </div>
          </div>

          <!-- HikariCP Datasource Pool Live Metrics -->
          <div
            v-if="activePool"
            class="p-4 rounded-xl border space-y-3"
            style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);"
          >
            <div class="flex flex-wrap items-center justify-between gap-2">
              <div class="flex items-center gap-2 text-sm font-semibold">
                <Server class="w-4 h-4" style="color: var(--bf-accent);" />
                <span>{{ t('monitor.hikariTitle') }}</span>
                <span class="bf-mono-pill">{{ activePool.poolName }}</span>
              </div>
              <el-tag :type="activePool.available ? 'success' : 'info'" size="small" effect="plain">
                {{ activePool.available ? t('common.statusOnline') : t('common.statusOffline') }}
              </el-tag>
            </div>

            <div class="grid grid-cols-2 sm:grid-cols-5 gap-3 text-xs">
              <div class="p-3 rounded-lg border" style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);">
                <div style="color: var(--bf-text-muted);">{{ t('monitor.hikariActive') }}</div>
                <div class="text-lg font-mono font-semibold mt-1">{{ activePool.activeConnections }}</div>
              </div>
              <div class="p-3 rounded-lg border" style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);">
                <div style="color: var(--bf-text-muted);">{{ t('monitor.hikariIdle') }}</div>
                <div class="text-lg font-mono font-semibold mt-1">{{ activePool.idleConnections }}</div>
              </div>
              <div class="p-3 rounded-lg border" style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);">
                <div style="color: var(--bf-text-muted);">{{ t('monitor.hikariTotal') }}</div>
                <div class="text-lg font-mono font-semibold mt-1">{{ activePool.totalConnections }}</div>
              </div>
              <div class="p-3 rounded-lg border" style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);">
                <div style="color: var(--bf-text-muted);">{{ t('monitor.hikariAwaiting') }}</div>
                <div
                  class="text-lg font-mono font-semibold mt-1"
                  :class="activePool.threadsAwaitingConnection > 0 ? 'text-rose-500' : ''"
                >
                  {{ activePool.threadsAwaitingConnection }}
                </div>
              </div>
              <div class="p-3 rounded-lg border" style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);">
                <div style="color: var(--bf-text-muted);">{{ t('monitor.hikariMax') }}</div>
                <div class="text-lg font-mono font-semibold mt-1">{{ activePool.maxPoolSize }}</div>
              </div>
            </div>
            <el-progress
              :percentage="poolUsagePercent"
              :status="progressStatus(poolUsagePercent)"
              :stroke-width="6"
            />
          </div>

          <el-descriptions :column="2" border size="small">
            <el-descriptions-item :label="t('monitor.jvmName')">
              {{ serverMetrics.jvmName }} ({{ serverMetrics.jvmVendor }})
            </el-descriptions-item>
            <el-descriptions-item :label="t('monitor.uptime')">
              <span class="font-mono">{{ uptimeLabel }}</span>
            </el-descriptions-item>
            <el-descriptions-item :label="t('monitor.osInfo')">
              {{ serverMetrics.osName }} {{ serverMetrics.osVersion }} ({{ serverMetrics.osArch }})
            </el-descriptions-item>
            <el-descriptions-item :label="t('monitor.cpuCores')">
              {{
                t('monitor.cpuCoresDetail', {
                  cores: serverMetrics.availableProcessors,
                  load: serverMetrics.systemLoadAverage,
                })
              }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('monitor.nonHeap')">
              {{ serverMetrics.nonHeapUsedMb }} MB
            </el-descriptions-item>
            <el-descriptions-item :label="t('monitor.gcStats')">
              {{
                t('monitor.gcStatsDetail', {
                  count: serverMetrics.gcCollectionCount,
                  ms: serverMetrics.gcCollectionTimeMs,
                })
              }}
            </el-descriptions-item>
          </el-descriptions>
        </div>
      </el-tab-pane>

      <!-- Tab 2: Multi-Level Cache + Live Redis INFO -->
      <el-tab-pane v-if="isPlatformSuperAdmin" :label="t('monitor.tabs.cache')" name="cache">
        <div class="space-y-5 pt-2">
          <!-- Redis INFO Live Panel -->
          <div
            v-if="activeRedis"
            class="p-4 rounded-xl border space-y-3"
            style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);"
          >
            <div class="flex flex-wrap items-center justify-between gap-2">
              <div class="flex items-center gap-2 text-sm font-semibold">
                <Zap class="w-4 h-4 text-rose-500" />
                <span>{{ t('monitor.redisTitle') }}</span>
                <span class="bf-mono-pill">v{{ activeRedis.version }} · {{ activeRedis.mode }}</span>
              </div>
              <el-tag :type="activeRedis.connected ? 'success' : 'info'" size="small" effect="plain">
                {{ activeRedis.connected ? t('monitor.l2RedisOnline') : t('monitor.l2LocalFallback') }}
              </el-tag>
            </div>

            <div class="grid grid-cols-2 lg:grid-cols-4 gap-3 text-xs">
              <div class="p-3.5 rounded-lg border" style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);">
                <div style="color: var(--bf-text-muted);">{{ t('monitor.redisMemory') }}</div>
                <div class="text-xl font-mono font-semibold mt-1">{{ activeRedis.usedMemoryHuman }}</div>
              </div>
              <div class="p-3.5 rounded-lg border" style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);">
                <div style="color: var(--bf-text-muted);">{{ t('monitor.redisClients') }}</div>
                <div class="text-xl font-mono font-semibold mt-1">{{ activeRedis.connectedClients }}</div>
              </div>
              <div class="p-3.5 rounded-lg border" style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);">
                <div style="color: var(--bf-text-muted);">{{ t('monitor.redisHitRate') }}</div>
                <div class="text-xl font-mono font-semibold mt-1 text-emerald-600 dark:text-emerald-400">
                  {{ activeRedis.hitRatePercent }}%
                </div>
                <div class="text-[11px] font-mono mt-0.5" style="color: var(--bf-text-muted);">
                  {{ activeRedis.keyspaceHits }} / {{ activeRedis.keyspaceMisses }}
                </div>
              </div>
              <div class="p-3.5 rounded-lg border" style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);">
                <div style="color: var(--bf-text-muted);">{{ t('monitor.redisUptime') }}</div>
                <div class="text-xl font-mono font-semibold mt-1">{{ formatUptime(activeRedis.uptimeSeconds) }}</div>
              </div>
            </div>
          </div>

          <!-- L1 Caffeine Cache Stats -->
          <div v-if="cacheStats" class="space-y-4">
            <div class="flex flex-wrap items-center justify-between gap-3">
              <div class="flex items-center gap-2 text-xs" style="color: var(--bf-text-secondary);">
                <Database class="w-4 h-4" />
                <span>{{ t('monitor.cachePrefix') }}:</span>
                <code class="px-1.5 py-0.5 rounded font-mono" style="background: var(--bf-bg-subtle);">{{ cacheStats.keyPrefix }}</code>
                <el-tag size="small" :type="cacheStats.l2DistributedEnabled ? 'success' : 'info'" effect="plain">
                  {{ cacheStats.l2DistributedEnabled ? t('monitor.l2RedisOnline') : t('monitor.l2LocalFallback') }}
                </el-tag>
              </div>
              <el-button
                v-if="isPlatformSuperAdmin && authStore.hasPermission('infra:monitor:write')"
                type="warning"
                plain
                size="small"
                :loading="clearingCache"
                @click="handleClearL1Cache"
              >
                <Trash2 class="w-3.5 h-3.5 mr-1.5" />
                {{ t('monitor.clearL1Btn') }}
              </el-button>
            </div>

            <div class="grid grid-cols-2 lg:grid-cols-4 gap-4">
              <div class="p-4 rounded-xl border" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
                <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('monitor.l1Entries') }}</div>
                <div class="text-2xl font-semibold font-mono mt-1">{{ cacheStats.l1EstimatedSize }}</div>
              </div>
              <div class="p-4 rounded-xl border" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
                <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('monitor.l1HitRate') }}</div>
                <div class="text-2xl font-semibold font-mono mt-1">{{ hitRatePercent }}%</div>
              </div>
              <div class="p-4 rounded-xl border" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
                <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('monitor.l1HitMiss') }}</div>
                <div class="text-2xl font-semibold font-mono mt-1">
                  {{ cacheStats.l1HitCount }} / {{ cacheStats.l1MissCount }}
                </div>
              </div>
              <div class="p-4 rounded-xl border" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
                <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('monitor.l2KeyCount') }}</div>
                <div class="text-2xl font-semibold font-mono mt-1">
                  {{ cacheStats.l2ApproxKeyCount >= 0 ? cacheStats.l2ApproxKeyCount : '-' }}
                </div>
              </div>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 3: Online User Sessions with Keyword Filter -->
      <el-tab-pane :label="`${t('monitor.tabs.sessions')} (${sessions.length})`" name="sessions">
        <div class="pt-2 space-y-3">
          <div class="flex flex-wrap items-center justify-between gap-3">
            <div class="flex items-center gap-2 text-xs" style="color: var(--bf-text-secondary);">
              <Users class="w-4 h-4" />
              <span>{{ t('monitor.sessionsHint') }}</span>
            </div>
            <div class="flex items-center gap-2">
              <el-input
                v-model="sessionKeyword"
                :placeholder="t('monitor.sessionSearchPlaceholder')"
                size="small"
                clearable
                class="!w-64"
                @keyup.enter="fetchSessions"
                @clear="fetchSessions"
              >
                <template #prefix>
                  <Search class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>
              <el-button size="small" type="primary" plain :loading="sessionsLoading" @click="fetchSessions">
                {{ t('common.search') }}
              </el-button>
            </div>
          </div>

          <el-table :data="sessions" stripe class="w-full" v-loading="sessionsLoading || loading">
            <el-table-column prop="userId" label="ID" width="90" />
            <el-table-column prop="username" :label="t('users.username')" min-width="140">
              <template #default="{ row }">
                <span class="font-mono font-medium">{{ row.username }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="displayName" :label="t('users.displayName')" min-width="140" />
            <el-table-column prop="tenantId" :label="t('auth.tenantLabel')" width="110">
              <template #default="{ row }">
                <span class="font-mono">#{{ row.tenantId }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="deviceType" :label="t('monitor.deviceType')" width="110">
              <template #default="{ row }">
                <el-tag size="small" effect="plain" class="font-mono">{{ row.deviceType }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column :label="t('monitor.loginAt')" min-width="170">
              <template #default="{ row }">
                <span class="font-mono text-xs">{{ formatEpochMs(row.sessionCreatedAtEpochMs) }}</span>
              </template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="130" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="canKickSessions"
                  type="danger"
                  text
                  size="small"
                  :disabled="row.userId === authStore.subject?.userId"
                  :loading="kickingUserId === row.userId"
                  @click="handleKickSession(row)"
                >
                  <LogOut class="w-3.5 h-3.5 mr-1" />
                  {{ t('monitor.kickBtn') }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-tab-pane>

      <!-- Tab 4: API & Slow SQL Performance Monitor -->
      <el-tab-pane v-if="isPlatformSuperAdmin" :label="t('monitor.tabs.performance')" name="performance">
        <div v-loading="perfLoading" class="pt-2 space-y-5">
          <!-- KPI Strip -->
          <div class="grid grid-cols-2 lg:grid-cols-4 gap-4">
            <div class="p-4 rounded-xl border space-y-1" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
              <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                <span>{{ t('monitor.performance.trackedEndpoints') }}</span>
                <Gauge class="w-4 h-4" style="color: var(--bf-accent);" />
              </div>
              <div class="text-2xl font-semibold font-mono">
                {{ performance?.topEndpoints?.length ?? 0 }}
              </div>
              <div class="text-[11px]" style="color: var(--bf-text-muted);">
                {{ t('monitor.performance.topEndpointsSub') }}
              </div>
            </div>

            <div class="p-4 rounded-xl border space-y-1" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
              <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                <span>{{ t('monitor.performance.slowApiCount') }}</span>
                <AlertTriangle class="w-4 h-4 text-amber-500" />
              </div>
              <div class="text-2xl font-semibold font-mono">
                {{ performance?.slowApis?.length ?? 0 }}
              </div>
              <div class="text-[11px] font-mono" style="color: var(--bf-text-muted);">
                &gt; {{ performance?.slowApiThresholdMs ?? 100 }} ms
              </div>
            </div>

            <div class="p-4 rounded-xl border space-y-1" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
              <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                <span>{{ t('monitor.performance.slowSqlCount') }}</span>
                <Database class="w-4 h-4 text-rose-500" />
              </div>
              <div class="text-2xl font-semibold font-mono">
                {{ performance?.slowSqls?.length ?? 0 }}
              </div>
              <div class="text-[11px] font-mono" style="color: var(--bf-text-muted);">
                &gt; {{ performance?.slowSqlThresholdMs ?? 100 }} ms
              </div>
            </div>

            <div class="p-4 rounded-xl border space-y-1" style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);">
              <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                <span>{{ t('monitor.performance.errorRequests') }}</span>
                <Activity class="w-4 h-4" />
              </div>
              <div
                class="text-2xl font-semibold font-mono"
                :class="totalPerfErrors > 0 ? 'text-rose-500' : ''"
              >
                {{ totalPerfErrors }}
              </div>
              <div class="text-[11px]" style="color: var(--bf-text-muted);">
                {{ t('monitor.performance.errorRequestsSub') }}
              </div>
            </div>
          </div>

          <!-- Section 1: Top Endpoints Latency -->
          <div class="space-y-2.5">
            <div class="flex items-center justify-between gap-2">
              <div class="text-sm font-semibold">{{ t('monitor.performance.topEndpointsTitle') }}</div>
              <el-button size="small" :loading="perfLoading" @click="fetchPerformance">
                <RefreshCw class="w-3.5 h-3.5 mr-1" />
                {{ t('common.refresh') }}
              </el-button>
            </div>
            <el-table
              :data="performance?.topEndpoints ?? []"
              size="small"
              stripe
              border
              class="w-full"
              :empty-text="t('monitor.performance.emptyEndpoints')"
            >
              <el-table-column prop="method" :label="t('monitor.performance.method')" width="90">
                <template #default="{ row }">
                  <el-tag :type="httpMethodTagType(row.method)" size="small" effect="plain" class="font-mono">
                    {{ row.method }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="path" :label="t('monitor.performance.endpointPath')" min-width="240" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="font-mono text-xs">{{ row.path }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="count" :label="t('monitor.performance.requestCount')" width="95" align="right">
                <template #default="{ row }">
                  <span class="font-mono text-xs font-medium">{{ row.count }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="avgDurationMs" :label="t('monitor.performance.avgMs')" width="110" align="right">
                <template #default="{ row }">
                  <span class="font-mono text-xs">{{ row.avgDurationMs }} ms</span>
                </template>
              </el-table-column>
              <el-table-column prop="maxDurationMs" :label="t('monitor.performance.p95OrMaxMs')" width="115" align="right">
                <template #default="{ row }">
                  <span
                    class="font-mono text-xs font-semibold"
                    :class="(row.p95DurationMs ?? row.maxDurationMs) > (performance?.slowApiThresholdMs ?? 100) ? 'text-amber-600 dark:text-amber-400' : ''"
                  >
                    {{ row.p95DurationMs ?? row.maxDurationMs }} ms
                  </span>
                </template>
              </el-table-column>
              <el-table-column prop="errorCount" :label="t('monitor.performance.errors')" width="85" align="right">
                <template #default="{ row }">
                  <el-tag v-if="row.errorCount > 0" type="danger" size="small" effect="plain" class="font-mono">
                    {{ row.errorCount }}
                  </el-tag>
                  <span v-else class="font-mono text-xs" style="color: var(--bf-text-muted);">0</span>
                </template>
              </el-table-column>
              <el-table-column :label="t('monitor.performance.lastSeenAt')" width="165">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.lastSeenAt) }}
                  </span>
                </template>
              </el-table-column>
            </el-table>
          </div>

          <!-- Section 2: Slow API Log -->
          <div class="space-y-2.5">
            <div class="text-sm font-semibold">
              {{ t('monitor.performance.slowApiTitle') }}
              <span class="bf-mono-pill ml-1.5">{{ performance?.slowApis?.length ?? 0 }}</span>
            </div>
            <el-table
              :data="performance?.slowApis ?? []"
              size="small"
              stripe
              border
              max-height="280"
              class="w-full"
              :empty-text="t('monitor.performance.emptySlowApis')"
            >
              <el-table-column prop="method" :label="t('monitor.performance.method')" width="88">
                <template #default="{ row }">
                  <el-tag :type="httpMethodTagType(row.method)" size="small" effect="plain" class="font-mono">
                    {{ row.method }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="path" :label="t('monitor.performance.endpointPath')" min-width="230" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="font-mono text-xs">{{ row.path }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="status" :label="t('monitor.performance.httpStatus')" width="92" align="center">
                <template #default="{ row }">
                  <el-tag :type="httpStatusTagType(row.status)" size="small" effect="plain" class="font-mono">
                    {{ row.status }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="durationMs" :label="t('monitor.performance.durationMs')" width="105" align="right">
                <template #default="{ row }">
                  <span class="font-mono text-xs font-semibold text-amber-600 dark:text-amber-400">
                    {{ row.durationMs }} ms
                  </span>
                </template>
              </el-table-column>
              <el-table-column prop="traceId" label="Trace ID" width="150" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="font-mono text-[11px]" style="color: var(--bf-text-muted);">{{ row.traceId || '-' }}</span>
                </template>
              </el-table-column>
              <el-table-column :label="t('monitor.performance.recordedAt')" width="165">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.recordedAt) }}
                  </span>
                </template>
              </el-table-column>
            </el-table>
          </div>

          <!-- Section 3: Slow SQL Log -->
          <div class="space-y-2.5">
            <div class="text-sm font-semibold">
              {{ t('monitor.performance.slowSqlTitle') }}
              <span class="bf-mono-pill ml-1.5">{{ performance?.slowSqls?.length ?? 0 }}</span>
            </div>
            <el-table
              :data="performance?.slowSqls ?? []"
              size="small"
              stripe
              border
              max-height="280"
              class="w-full"
              :empty-text="t('monitor.performance.emptySlowSqls')"
            >
              <el-table-column prop="statementId" :label="t('monitor.performance.statementId')" min-width="200" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="font-mono text-xs">{{ row.statementId }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="sqlPreview" :label="t('monitor.performance.sqlPreview')" min-width="280" show-overflow-tooltip>
                <template #default="{ row }">
                  <code class="text-[11px] font-mono">{{ row.sqlPreview }}</code>
                </template>
              </el-table-column>
              <el-table-column prop="durationMs" :label="t('monitor.performance.durationMs')" width="105" align="right">
                <template #default="{ row }">
                  <span class="font-mono text-xs font-semibold text-rose-500">
                    {{ row.durationMs }} ms
                  </span>
                </template>
              </el-table-column>
              <el-table-column prop="success" :label="t('common.status')" width="92" align="center">
                <template #default="{ row }">
                  <el-tag :type="row.success ? 'success' : 'danger'" size="small" effect="plain">
                    {{ row.success ? t('common.success') : t('common.failed') }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column :label="t('monitor.performance.recordedAt')" width="165">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.recordedAt) }}
                  </span>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>
