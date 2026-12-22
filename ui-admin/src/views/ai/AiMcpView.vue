<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  AlertTriangle,
  Bot,
  Braces,
  Check,
  CheckCircle2,
  Clock,
  Copy,
  Cpu,
  Globe,
  KeyRound,
  Lock,
  Pencil,
  Play,
  Plus,
  RefreshCw,
  Search,
  Send,
  Server,
  ShieldAlert,
  ShieldOff,
  Sliders,
  Sparkles,
  Terminal,
  Trash2,
  Wrench,
  XCircle,
  Zap,
} from '@lucide/vue';
import { aiApi } from '@/api/ai';
import { mcpAgentApi } from '@/api/mcpAgent';
import type { AiModelOption } from '@/types/ai';
import {
  MCP_RISK_LEVELS,
  MCP_TRANSPORT_TYPES,
  buildSampleArgumentsFromSchema,
  normalizeInputSchema,
  prettyPrintJson,
  type McpAgentRunResult,
  type McpServerItem,
  type McpServerPayload,
  type McpToolInvokeResult,
  type McpToolItem,
} from '@/types/mcpAgent';
import { formatDateTime, formatDurationMs } from '@/utils/format';
import { renderSafeMarkdown } from '@/utils/markdown';

defineOptions({ name: 'AiMcpView' });

type McpTab = 'tools' | 'servers' | 'agent';

interface AgentRunRecord {
  id: string;
  prompt: string;
  maxSteps: number;
  wallLatencyMs: number;
  createdAt: string;
  result: McpAgentRunResult;
}

const { t, te } = useI18n();

const activeTab = ref<McpTab>('tools');
const copiedMarker = ref<string | null>(null);

// ============================================================================
// Silent AI Providers lookup (for Tab 3 Agent Tool-Loop provider override)
// ============================================================================
const providers = ref<AiModelOption[]>([]);
const enabledProviders = computed(() =>
  [...providers.value].sort((a, b) => a.priority - b.priority),
);

async function fetchProvidersSilently(): Promise<void> {
  try {
    providers.value = await aiApi.listModels(true);
  } catch {
    providers.value = [];
  }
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

function riskTagType(level?: string | null): 'success' | 'warning' | 'danger' | 'info' {
  switch ((level || '').toUpperCase()) {
    case 'LOW':
      return 'success';
    case 'MEDIUM':
      return 'warning';
    case 'HIGH':
      return 'danger';
    default:
      return 'info';
  }
}

function riskLabel(level?: string | null): string {
  const upper = (level || '').toUpperCase();
  const key = `aiMcp.riskLevels.${upper}`;
  return upper && te(key) ? t(key) : level || '-';
}

function traceStatusTagType(status?: string | null): 'success' | 'warning' | 'danger' | 'info' {
  switch ((status || '').toUpperCase()) {
    case 'SUCCESS':
    case 'OK':
      return 'success';
    case 'CIRCUIT_OPEN':
    case 'SKIPPED':
      return 'warning';
    case 'FAILED':
    case 'ERROR':
    case 'BLOCKED':
    case 'DENIED':
      return 'danger';
    default:
      return 'info';
  }
}

function traceStatusLabel(status?: string | null): string {
  const upper = (status || '').toUpperCase();
  const key = `aiMcp.traceStatuses.${upper}`;
  return upper && te(key) ? t(key) : status || '-';
}

/**
 * 校验并解析 JSON 参数编辑器文本，确保顶层必为 JSON 对象而非数组或原始类型。
 */
function parseJsonObjectInput(raw: string): {
  valid: boolean;
  value?: Record<string, unknown>;
  error?: string;
} {
  const trimmed = raw.trim();
  if (!trimmed) {
    return { valid: true, value: {} };
  }
  try {
    const parsed: unknown = JSON.parse(trimmed);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return { valid: false, error: t('aiMcp.jsonMustBeObject') };
    }
    return { valid: true, value: parsed as Record<string, unknown> };
  } catch (err) {
    return {
      valid: false,
      error: err instanceof Error ? err.message : t('aiMcp.jsonMustBeObject'),
    };
  }
}

// ============================================================================
// Tab 1: Local Controlled MCP Tools (@BootFatherMcpTool)
// ============================================================================
const toolsLoading = ref(false);
const localTools = ref<McpToolItem[]>([]);
const toolKeyword = ref('');
const toolRiskFilter = ref('');
const toolAuthFilter = ref<'ALL' | 'AUTHORIZED' | 'DENIED'>('ALL');

const authorizedToolCount = computed(
  () => localTools.value.filter((tool) => tool.authorized).length,
);
const highRiskToolCount = computed(
  () => localTools.value.filter((tool) => (tool.riskLevel || '').toUpperCase() === 'HIGH').length,
);
const approvalGateToolCount = computed(
  () => localTools.value.filter((tool) => tool.requireApproval).length,
);

const filteredLocalTools = computed(() => {
  const kw = toolKeyword.value.trim().toLowerCase();
  return localTools.value.filter((tool) => {
    if (toolRiskFilter.value && (tool.riskLevel || '').toUpperCase() !== toolRiskFilter.value) {
      return false;
    }
    if (toolAuthFilter.value === 'AUTHORIZED' && !tool.authorized) {
      return false;
    }
    if (toolAuthFilter.value === 'DENIED' && tool.authorized) {
      return false;
    }
    if (!kw) return true;
    return (
      tool.name.toLowerCase().includes(kw) ||
      (tool.description || '').toLowerCase().includes(kw) ||
      (tool.requiredPermission || '').toLowerCase().includes(kw) ||
      (tool.source || '').toLowerCase().includes(kw)
    );
  });
});

async function fetchLocalTools(): Promise<void> {
  toolsLoading.value = true;
  try {
    localTools.value = await mcpAgentApi.listTools();
  } finally {
    toolsLoading.value = false;
  }
}

// Interactive Local Tool Invoke Drawer
const invokeDrawerVisible = ref(false);
const activeLocalTool = ref<McpToolItem | null>(null);
const localArgsText = ref('{}');
const localInvoking = ref(false);
const localInvokeResult = ref<McpToolInvokeResult | null>(null);

const activeLocalSchema = computed(() =>
  normalizeInputSchema(activeLocalTool.value?.inputSchema),
);
const localArgsValidation = computed(() => parseJsonObjectInput(localArgsText.value));

function openLocalInvokeDrawer(tool: McpToolItem): void {
  activeLocalTool.value = tool;
  const sample = buildSampleArgumentsFromSchema(tool.inputSchema);
  localArgsText.value = JSON.stringify(sample, null, 2);
  localInvokeResult.value = null;
  invokeDrawerVisible.value = true;
}

function formatLocalArgsJson(): void {
  const check = parseJsonObjectInput(localArgsText.value);
  if (check.valid && check.value) {
    localArgsText.value = JSON.stringify(check.value, null, 2);
  }
}

function resetLocalArgsSample(): void {
  if (!activeLocalTool.value) return;
  const sample = buildSampleArgumentsFromSchema(activeLocalTool.value.inputSchema);
  localArgsText.value = JSON.stringify(sample, null, 2);
}

async function handleInvokeLocalTool(): Promise<void> {
  if (!activeLocalTool.value || localInvoking.value) return;
  const check = parseJsonObjectInput(localArgsText.value);
  if (!check.valid || !check.value) {
    ElMessage.warning(check.error || t('aiMcp.jsonMustBeObject'));
    return;
  }

  localInvoking.value = true;
  const startedAt = performance.now();
  try {
    const res = await mcpAgentApi.invokeTool(activeLocalTool.value.name, {
      arguments: check.value,
    });
    localInvokeResult.value = res;
  } catch (err) {
    // 权限拦截（如 403）或工具执行异常时同步回显到结果检验器，方便安全演示复盘
    const message = err instanceof Error ? err.message : String(err);
    localInvokeResult.value = {
      toolName: activeLocalTool.value.name,
      success: false,
      output: null,
      latencyMs: Math.max(1, Math.round(performance.now() - startedAt)),
      errorMessage: message,
    };
  } finally {
    localInvoking.value = false;
  }
}

// ============================================================================
// Tab 2: External MCP Servers CRUD + Remote Tool Discovery & Invocation
// ============================================================================
const serversLoading = ref(false);
const serverSaving = ref(false);
const servers = ref<McpServerItem[]>([]);
const serverKeyword = ref('');

const enabledServerCount = computed(() => servers.value.filter((s) => s.enabled).length);

const filteredServers = computed(() => {
  const kw = serverKeyword.value.trim().toLowerCase();
  if (!kw) return servers.value;
  return servers.value.filter(
    (s) =>
      s.serverCode.toLowerCase().includes(kw) ||
      s.serverName.toLowerCase().includes(kw) ||
      s.endpointUrl.toLowerCase().includes(kw) ||
      (s.remark || '').toLowerCase().includes(kw),
  );
});

async function fetchServers(): Promise<void> {
  serversLoading.value = true;
  try {
    servers.value = await mcpAgentApi.listServers();
  } finally {
    serversLoading.value = false;
  }
}

const serverDialogVisible = ref(false);
const editingServerId = ref<number | null>(null);
const editingServerAuthMasked = ref<string | null>(null);
const serverFormRef = ref<FormInstance>();

const serverForm = reactive<{
  serverCode: string;
  serverName: string;
  endpointUrl: string;
  transportType: string;
  authHeader: string;
  enabled: boolean;
  timeoutSeconds: number;
  maxSteps: number;
  remark: string;
}>({
  serverCode: '',
  serverName: '',
  endpointUrl: '',
  transportType: 'STREAMABLE_HTTP',
  authHeader: '',
  enabled: true,
  timeoutSeconds: 30,
  maxSteps: 5,
  remark: '',
});

const isEditServer = computed(() => editingServerId.value !== null);

const serverFormRules = computed<FormRules>(() => ({
  serverCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  serverName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  endpointUrl: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  transportType: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
}));

function openCreateServerDialog(): void {
  editingServerId.value = null;
  editingServerAuthMasked.value = null;
  serverForm.serverCode = '';
  serverForm.serverName = '';
  serverForm.endpointUrl = '';
  serverForm.transportType = 'STREAMABLE_HTTP';
  serverForm.authHeader = '';
  serverForm.enabled = true;
  serverForm.timeoutSeconds = 30;
  serverForm.maxSteps = 5;
  serverForm.remark = '';
  serverDialogVisible.value = true;
}

function openEditServerDialog(row: McpServerItem): void {
  editingServerId.value = row.id;
  editingServerAuthMasked.value = row.authHeaderMasked ?? null;
  serverForm.serverCode = row.serverCode;
  serverForm.serverName = row.serverName;
  serverForm.endpointUrl = row.endpointUrl;
  serverForm.transportType = row.transportType || 'STREAMABLE_HTTP';
  serverForm.authHeader = '';
  serverForm.enabled = Boolean(row.enabled);
  serverForm.timeoutSeconds = row.timeoutSeconds || 30;
  serverForm.maxSteps = row.maxSteps || 5;
  serverForm.remark = row.remark || '';
  serverDialogVisible.value = true;
}

async function handleSaveServer(): Promise<void> {
  if (!serverFormRef.value || serverSaving.value) return;
  const valid = await serverFormRef.value.validate().catch(() => false);
  if (!valid) return;

  serverSaving.value = true;
  try {
    const payload: McpServerPayload = {
      serverCode: serverForm.serverCode.trim(),
      serverName: serverForm.serverName.trim(),
      endpointUrl: serverForm.endpointUrl.trim(),
      transportType: serverForm.transportType.trim() || 'STREAMABLE_HTTP',
      authHeader: serverForm.authHeader.trim() || undefined,
      enabled: serverForm.enabled,
      timeoutSeconds: Number(serverForm.timeoutSeconds) || 30,
      maxSteps: Number(serverForm.maxSteps) || 5,
      remark: serverForm.remark.trim() || undefined,
    };

    if (isEditServer.value && editingServerId.value !== null) {
      await mcpAgentApi.updateServer(editingServerId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await mcpAgentApi.createServer(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    serverDialogVisible.value = false;
    await fetchServers();
  } finally {
    serverSaving.value = false;
  }
}

async function handleDeleteServer(row: McpServerItem): Promise<void> {
  await mcpAgentApi.deleteServer(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchServers();
}

// Remote Tools Discovery & Invocation Modal
const remoteModalVisible = ref(false);
const activeRemoteServer = ref<McpServerItem | null>(null);
const remoteToolsLoading = ref(false);
const remoteTools = ref<McpToolItem[]>([]);
const selectedRemoteTool = ref<McpToolItem | null>(null);
const remoteArgsText = ref('{}');
const remoteInvoking = ref(false);
const remoteInvokeResult = ref<McpToolInvokeResult | null>(null);

const selectedRemoteSchema = computed(() =>
  normalizeInputSchema(selectedRemoteTool.value?.inputSchema),
);
const remoteArgsValidation = computed(() => parseJsonObjectInput(remoteArgsText.value));

async function openRemoteToolsModal(server: McpServerItem): Promise<void> {
  activeRemoteServer.value = server;
  remoteTools.value = [];
  selectedRemoteTool.value = null;
  remoteArgsText.value = '{}';
  remoteInvokeResult.value = null;
  remoteModalVisible.value = true;
  await discoverRemoteTools();
}

let remoteToolsSeq = 0;

async function discoverRemoteTools(): Promise<void> {
  if (!activeRemoteServer.value) return;
  const seq = ++remoteToolsSeq;
  const serverId = activeRemoteServer.value.id;
  remoteToolsLoading.value = true;
  try {
    const tools = await mcpAgentApi.listServerTools(serverId);
    if (seq !== remoteToolsSeq) return;
    remoteTools.value = tools;
    if (tools.length > 0 && tools[0]) {
      selectRemoteTool(tools[0]);
    } else {
      selectedRemoteTool.value = null;
    }
  } finally {
    if (seq === remoteToolsSeq) {
      remoteToolsLoading.value = false;
    }
  }
}

function selectRemoteTool(tool: McpToolItem): void {
  selectedRemoteTool.value = tool;
  const sample = buildSampleArgumentsFromSchema(tool.inputSchema);
  remoteArgsText.value = JSON.stringify(sample, null, 2);
  remoteInvokeResult.value = null;
}

function formatRemoteArgsJson(): void {
  const check = parseJsonObjectInput(remoteArgsText.value);
  if (check.valid && check.value) {
    remoteArgsText.value = JSON.stringify(check.value, null, 2);
  }
}

function resetRemoteArgsSample(): void {
  if (!selectedRemoteTool.value) return;
  const sample = buildSampleArgumentsFromSchema(selectedRemoteTool.value.inputSchema);
  remoteArgsText.value = JSON.stringify(sample, null, 2);
}

async function handleInvokeRemoteTool(): Promise<void> {
  if (!activeRemoteServer.value || !selectedRemoteTool.value || remoteInvoking.value) return;
  const check = parseJsonObjectInput(remoteArgsText.value);
  if (!check.valid || !check.value) {
    ElMessage.warning(check.error || t('aiMcp.jsonMustBeObject'));
    return;
  }

  remoteInvoking.value = true;
  const startedAt = performance.now();
  try {
    remoteInvokeResult.value = await mcpAgentApi.invokeServerTool(activeRemoteServer.value.id, {
      toolName: selectedRemoteTool.value.name,
      arguments: check.value,
    });
  } catch (err) {
    const message = err instanceof Error ? err.message : String(err);
    remoteInvokeResult.value = {
      toolName: selectedRemoteTool.value.name,
      success: false,
      output: null,
      latencyMs: Math.max(1, Math.round(performance.now() - startedAt)),
      errorMessage: message,
    };
  } finally {
    remoteInvoking.value = false;
  }
}

// ============================================================================
// Tab 3: Controlled Agent Tool-Loop Runner
// ============================================================================
const agentPrompt = ref('');
const agentProviderCode = ref('');
const agentModelName = ref('');
const agentMaxSteps = ref<number>(5);
const agentRunning = ref(false);
const agentAnswerMode = ref<'markdown' | 'raw'>('markdown');
const agentHistory = ref<AgentRunRecord[]>([]);
const selectedAgentRunId = ref<string | null>(null);

const maxStepsMarks: Record<number, string> = {
  1: '1',
  5: '5',
  10: '10',
  15: '15',
};

const activeAgentRun = computed<AgentRunRecord | null>(() => {
  if (agentHistory.value.length === 0) return null;
  if (selectedAgentRunId.value) {
    const match = agentHistory.value.find((item) => item.id === selectedAgentRunId.value);
    if (match) return match;
  }
  return agentHistory.value[0] ?? null;
});

const agentStarterPresets = computed(() => [
  {
    key: 'systemAudit',
    title: t('aiMcp.agentStarters.systemAuditTitle'),
    prompt: t('aiMcp.agentStarters.systemAuditPrompt'),
  },
  {
    key: 'permissionCheck',
    title: t('aiMcp.agentStarters.permissionCheckTitle'),
    prompt: t('aiMcp.agentStarters.permissionCheckPrompt'),
  },
  {
    key: 'circuitBreaker',
    title: t('aiMcp.agentStarters.circuitBreakerTitle'),
    prompt: t('aiMcp.agentStarters.circuitBreakerPrompt'),
  },
]);

function applyAgentStarter(prompt: string): void {
  agentPrompt.value = prompt;
}

function clearAgentHistory(): void {
  agentHistory.value = [];
  selectedAgentRunId.value = null;
}

function handleAgentPromptKeydown(event: KeyboardEvent): void {
  if ((event.metaKey || event.ctrlKey) && event.key === 'Enter') {
    event.preventDefault();
    void handleRunAgentLoop();
  }
}

async function handleRunAgentLoop(): Promise<void> {
  const prompt = agentPrompt.value.trim();
  if (!prompt || agentRunning.value) return;

  agentRunning.value = true;
  const startedAt = performance.now();
  try {
    const res = await mcpAgentApi.runAgent({
      prompt,
      providerCode: agentProviderCode.value || undefined,
      modelName: agentModelName.value.trim() || undefined,
      maxSteps: agentMaxSteps.value,
    });
    const record: AgentRunRecord = {
      id: `run-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
      prompt,
      maxSteps: agentMaxSteps.value,
      wallLatencyMs: Math.max(1, Math.round(performance.now() - startedAt)),
      createdAt: new Date().toISOString(),
      result: {
        ...res,
        traces: Array.isArray(res.traces) ? res.traces : [],
      },
    };
    agentHistory.value = [record, ...agentHistory.value.slice(0, 14)];
    selectedAgentRunId.value = record.id;
    agentAnswerMode.value = 'markdown';
  } finally {
    agentRunning.value = false;
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([fetchLocalTools(), fetchServers()]);
}

onMounted(() => {
  void Promise.all([fetchLocalTools(), fetchServers(), fetchProvidersSilently()]);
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
            <Wrench class="w-5 h-5" />
          </div>
          <h1 class="text-xl font-semibold tracking-tight">{{ t('aiMcp.title') }}</h1>
        </div>
        <p class="text-sm mt-1.5" style="color: var(--bf-text-secondary);">
          {{ t('aiMcp.subtitle') }}
        </p>
      </div>

      <div class="flex items-center gap-2 flex-wrap">
        <el-button :loading="toolsLoading || serversLoading" @click="refreshAll">
          <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
          {{ t('common.refresh') }}
        </el-button>
      </div>
    </section>

    <!-- KPI Overview Strip -->
    <section class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('aiMcp.kpiLocalTools') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ localTools.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{
              t('aiMcp.kpiLocalToolsSub', {
                authorized: authorizedToolCount,
                total: localTools.length,
              })
            }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-blue-500/10 text-blue-600 dark:text-blue-400"
        >
          <Wrench class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('aiMcp.kpiRiskGates') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ approvalGateToolCount }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{
              t('aiMcp.kpiRiskGatesSub', {
                high: highRiskToolCount,
                approval: approvalGateToolCount,
              })
            }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-amber-500/10 text-amber-600 dark:text-amber-400"
        >
          <ShieldAlert class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('aiMcp.kpiExternalServers') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ servers.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{
              t('aiMcp.kpiExternalServersSub', {
                enabled: enabledServerCount,
                total: servers.length,
              })
            }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400"
        >
          <Server class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('aiMcp.kpiCircuitBreaker') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ agentMaxSteps }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('aiMcp.kpiCircuitBreakerSub', { steps: agentMaxSteps }) }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-violet-500/10 text-violet-600 dark:text-violet-400"
        >
          <Zap class="w-4 h-4" />
        </div>
      </div>
    </section>

    <!-- Main 3-Tab Controlled MCP Hub -->
    <section class="bf-card p-5">
      <el-tabs v-model="activeTab">
        <!-- ================================================================ -->
        <!-- Tab 1: Local Controlled MCP Tools                                -->
        <!-- ================================================================ -->
        <el-tab-pane :label="t('aiMcp.tabLocalTools')" name="tools">
          <div class="space-y-4 pt-2">
            <!-- Filters -->
            <div class="flex flex-wrap items-center gap-3">
              <el-input
                v-model="toolKeyword"
                :placeholder="t('aiMcp.searchToolsPlaceholder')"
                clearable
                class="!w-80"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>

              <el-select
                v-model="toolRiskFilter"
                clearable
                :placeholder="t('aiMcp.filterRiskAll')"
                class="!w-40"
              >
                <el-option
                  v-for="level in MCP_RISK_LEVELS"
                  :key="level"
                  :label="riskLabel(level)"
                  :value="level"
                />
              </el-select>

              <el-select v-model="toolAuthFilter" class="!w-44">
                <el-option :label="t('aiMcp.filterAuthAll')" value="ALL" />
                <el-option :label="t('aiMcp.filterAuthAuthorized')" value="AUTHORIZED" />
                <el-option :label="t('aiMcp.filterAuthDenied')" value="DENIED" />
              </el-select>

              <el-button class="ml-auto" :loading="toolsLoading" @click="fetchLocalTools">
                <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                {{ t('common.refresh') }}
              </el-button>
            </div>

            <!-- Local Tools Table -->
            <el-table
              v-loading="toolsLoading"
              :data="filteredLocalTools"
              row-key="name"
              class="w-full"
              :empty-text="t('aiMcp.emptyTools')"
            >
              <el-table-column :label="t('aiMcp.toolName')" min-width="205">
                <template #default="{ row }">
                  <div class="space-y-1">
                    <div class="flex items-center gap-2 flex-wrap">
                      <span class="font-mono text-xs font-semibold" style="color: var(--bf-text-primary);">
                        {{ row.name }}
                      </span>
                      <span class="bf-mono-pill !text-[10px] !py-0">
                        {{ row.source || 'LOCAL' }}
                      </span>
                    </div>
                    <p
                      class="text-xs leading-relaxed line-clamp-2 m-0"
                      style="color: var(--bf-text-secondary);"
                    >
                      {{ row.description || '-' }}
                    </p>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiMcp.riskLevel')" width="98">
                <template #default="{ row }">
                  <el-tag :type="riskTagType(row.riskLevel)" size="small" effect="plain" round>
                    {{ riskLabel(row.riskLevel) }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiMcp.approvalGate')" width="118">
                <template #default="{ row }">
                  <el-tag
                    v-if="row.requireApproval"
                    size="small"
                    type="warning"
                    effect="light"
                    round
                  >
                    <span class="inline-flex items-center gap-1 whitespace-nowrap">
                      <Lock class="w-3 h-3" />
                      {{ t('aiMcp.approvalRequired') }}
                    </span>
                  </el-tag>
                  <span v-else class="text-xs" style="color: var(--bf-text-muted);">
                    {{ t('aiMcp.directExecution') }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiMcp.requiredPermission')" min-width="155" show-overflow-tooltip>
                <template #default="{ row }">
                  <span v-if="row.requiredPermission" class="bf-mono-pill !text-[11px]">
                    <KeyRound class="w-3 h-3 mr-1 opacity-70 shrink-0" />
                    {{ row.requiredPermission }}
                  </span>
                  <span v-else class="text-xs" style="color: var(--bf-text-muted);">
                    {{ t('aiMcp.noExtraPermission') }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiMcp.authStatus')" width="118">
                <template #default="{ row }">
                  <el-tag
                    :type="row.authorized ? 'success' : 'danger'"
                    size="small"
                    effect="plain"
                    round
                  >
                    <span class="inline-flex items-center gap-1 whitespace-nowrap">
                      <CheckCircle2 v-if="row.authorized" class="w-3 h-3" />
                      <ShieldOff v-else class="w-3 h-3" />
                      {{ row.authorized ? t('aiMcp.authorized') : t('aiMcp.unauthorized') }}
                    </span>
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiMcp.schemaPreview')" width="106" align="center">
                <template #default="{ row }">
                  <el-popover placement="left" :width="420" trigger="click">
                    <template #reference>
                      <el-button size="small" plain>
                        <Braces class="w-3.5 h-3.5 mr-1" />
                        JSON
                      </el-button>
                    </template>
                    <div class="space-y-2">
                      <div class="flex items-center justify-between gap-2">
                        <span class="font-mono text-xs font-semibold">{{ row.name }}</span>
                        <el-button
                          size="small"
                          text
                          @click="
                            copyText(
                              prettyPrintJson(normalizeInputSchema(row.inputSchema) || {}),
                              `schema-${row.name}`,
                            )
                          "
                        >
                          <Copy class="w-3 h-3 mr-1" />
                          {{ t('common.copy') }}
                        </el-button>
                      </div>
                      <pre
                        class="text-[11px] font-mono p-3 rounded-lg overflow-auto max-h-72 m-0 border"
                        style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                      >{{
                        normalizeInputSchema(row.inputSchema)
                          ? prettyPrintJson(normalizeInputSchema(row.inputSchema))
                          : t('aiMcp.noSchemaDeclared')
                      }}</pre>
                    </div>
                  </el-popover>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="122" fixed="right">
                <template #default="{ row }">
                  <el-button
                    type="primary"
                    :plain="!row.authorized"
                    size="small"
                    @click="openLocalInvokeDrawer(row)"
                  >
                    <Play class="w-3.5 h-3.5 mr-1" />
                    {{ t('aiMcp.invokeTool') }}
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-tab-pane>

        <!-- ================================================================ -->
        <!-- Tab 2: External MCP Servers CRUD + Remote Tool Discovery         -->
        <!-- ================================================================ -->
        <el-tab-pane :label="t('aiMcp.tabExternalServers')" name="servers">
          <div class="space-y-4 pt-2">
            <div class="flex flex-wrap items-center gap-3">
              <el-input
                v-model="serverKeyword"
                :placeholder="t('aiMcp.searchServersPlaceholder')"
                clearable
                class="!w-80"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>

              <div class="ml-auto flex items-center gap-2">
                <el-button :loading="serversLoading" @click="fetchServers">
                  <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                  {{ t('common.refresh') }}
                </el-button>
                <el-button
                  v-permission="'ai:mcp:manage'"
                  type="primary"
                  @click="openCreateServerDialog"
                >
                  <Plus class="w-4 h-4 mr-1" />
                  {{ t('aiMcp.addServer') }}
                </el-button>
              </div>
            </div>

            <el-table
              v-loading="serversLoading"
              :data="filteredServers"
              row-key="id"
              class="w-full"
              :empty-text="t('aiMcp.emptyServers')"
            >
              <el-table-column :label="t('aiMcp.serverName')" min-width="175" show-overflow-tooltip>
                <template #default="{ row }">
                  <div class="space-y-1">
                    <div class="flex items-center gap-1.5 flex-wrap">
                      <span class="font-medium text-sm truncate" style="color: var(--bf-text-primary);">
                        {{ row.serverName }}
                      </span>
                      <span class="bf-mono-pill !text-[11px]">{{ row.serverCode }}</span>
                    </div>
                    <div
                      v-if="row.remark"
                      class="text-xs truncate"
                      style="color: var(--bf-text-muted);"
                    >
                      {{ row.remark }}
                    </div>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiMcp.endpointUrl')" min-width="180" show-overflow-tooltip>
                <template #default="{ row }">
                  <span
                    class="font-mono text-xs truncate block"
                    style="color: var(--bf-text-secondary);"
                  >
                    {{ row.endpointUrl }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiMcp.transportType')" width="140">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain" class="font-mono">
                    {{ row.transportType }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiMcp.authHeaderMasked')" width="128" show-overflow-tooltip>
                <template #default="{ row }">
                  <span v-if="row.authHeaderMasked" class="bf-mono-pill !text-[11px]">
                    {{ row.authHeaderMasked }}
                  </span>
                  <span v-else class="text-xs" style="color: var(--bf-text-muted);">
                    {{ t('aiMcp.authHeaderNone') }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiMcp.maxSteps')" width="118">
                <template #default="{ row }">
                  <div class="flex items-center gap-1 text-xs font-mono whitespace-nowrap" style="color: var(--bf-text-secondary);">
                    <span>{{ t('aiMcp.secondsUnit', { count: row.timeoutSeconds }) }}</span>
                    <span>·</span>
                    <span>{{ t('aiMcp.stepsUnit', { count: row.maxSteps }) }}</span>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.status')" width="86">
                <template #default="{ row }">
                  <el-tag :type="row.enabled ? 'success' : 'info'" size="small" effect="plain" round>
                    {{ row.enabled ? t('common.active') : t('common.disabled') }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.updatedAt')" width="148">
                <template #default="{ row }">
                  <span class="font-mono text-xs whitespace-nowrap" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.updatedAt) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="225" fixed="right">
                <template #default="{ row }">
                  <div class="flex items-center gap-x-2 gap-y-1 flex-wrap [&_.el-button+.el-button]:!ml-0">
                    <el-button
                      link
                      type="primary"
                      size="small"
                      @click="openRemoteToolsModal(row)"
                    >
                      <Globe class="w-3.5 h-3.5 mr-1" />
                      {{ t('aiMcp.discoverTools') }}
                    </el-button>

                    <el-button
                      v-permission="'ai:mcp:manage'"
                      link
                      type="primary"
                      size="small"
                      @click="openEditServerDialog(row)"
                    >
                      <Pencil class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.edit') }}
                    </el-button>

                    <span v-permission="'ai:mcp:manage'" class="inline-flex">
                      <el-popconfirm
                        :title="t('aiMcp.deleteServerConfirm', { name: row.serverName })"
                        :confirm-button-text="t('common.confirm')"
                        :cancel-button-text="t('common.cancel')"
                        @confirm="handleDeleteServer(row)"
                      >
                        <template #reference>
                          <el-button link type="danger" size="small">
                            <Trash2 class="w-3.5 h-3.5 mr-1" />
                            {{ t('common.delete') }}
                          </el-button>
                        </template>
                      </el-popconfirm>
                    </span>
                  </div>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-tab-pane>

        <!-- ================================================================ -->
        <!-- Tab 3: Controlled Agent Tool-Loop Runner                         -->
        <!-- ================================================================ -->
        <el-tab-pane :label="t('aiMcp.tabAgentRunner')" name="agent">
          <div class="space-y-5 pt-2">
            <!-- Governance Notice Banner -->
            <div
              class="p-3.5 rounded-xl border flex items-start gap-3"
              style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
            >
              <div
                class="w-8 h-8 rounded-lg flex items-center justify-center shrink-0"
                style="background: var(--bf-accent-soft); color: var(--bf-accent);"
              >
                <Bot class="w-4 h-4" />
              </div>
              <div class="min-w-0">
                <div class="text-sm font-semibold" style="color: var(--bf-text-primary);">
                  {{ t('aiMcp.agentBannerTitle') }}
                </div>
                <p class="text-xs mt-0.5 mb-0 leading-relaxed" style="color: var(--bf-text-secondary);">
                  {{ t('aiMcp.agentBannerDesc') }}
                </p>
              </div>
            </div>

            <!-- Runner Controls Card -->
            <div
              class="p-4 rounded-xl border space-y-4"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
            >
              <div class="grid grid-cols-1 md:grid-cols-3 gap-4">
                <div class="space-y-1.5">
                  <label class="text-xs font-medium flex items-center gap-1.5" style="color: var(--bf-text-secondary);">
                    <Cpu class="w-3.5 h-3.5" />
                    {{ t('aiMcp.agentProvider') }}
                  </label>
                  <el-select
                    v-model="agentProviderCode"
                    clearable
                    :placeholder="t('aiMcp.agentAutoRoute')"
                    class="w-full"
                  >
                    <el-option :label="t('aiMcp.agentAutoRoute')" value="" />
                    <el-option
                      v-for="provider in enabledProviders"
                      :key="provider.providerCode"
                      :label="`${provider.providerName} (${provider.defaultModel})`"
                      :value="provider.providerCode"
                    />
                  </el-select>
                </div>

                <div class="space-y-1.5">
                  <label class="text-xs font-medium flex items-center gap-1.5" style="color: var(--bf-text-secondary);">
                    <Sparkles class="w-3.5 h-3.5" />
                    {{ t('aiMcp.agentModelOverride') }}
                  </label>
                  <el-input
                    v-model="agentModelName"
                    clearable
                    :placeholder="t('aiMcp.agentModelPlaceholder')"
                  />
                </div>

                <div class="space-y-1.5">
                  <div class="flex items-center justify-between gap-2">
                    <label
                      class="text-xs font-medium flex items-center gap-1.5"
                      style="color: var(--bf-text-secondary);"
                    >
                      <Sliders class="w-3.5 h-3.5" />
                      {{ t('aiMcp.agentMaxStepsLabel') }}
                    </label>
                    <span class="bf-mono-pill !text-[11px] font-semibold">
                      {{ t('aiMcp.stepsUnit', { count: agentMaxSteps }) }}
                    </span>
                  </div>
                  <div class="px-2 pt-0.5">
                    <el-slider
                      v-model="agentMaxSteps"
                      :min="1"
                      :max="15"
                      :step="1"
                      :marks="maxStepsMarks"
                    />
                  </div>
                  <div class="text-[11px] pt-2" style="color: var(--bf-text-muted);">
                    {{ t('aiMcp.agentMaxStepsHint') }}
                  </div>
                </div>
              </div>

              <!-- Quick Starter Chips -->
              <div class="flex flex-wrap items-center gap-2">
                <button
                  v-for="starter in agentStarterPresets"
                  :key="starter.key"
                  type="button"
                  class="px-2.5 py-1 rounded-lg text-xs border transition-colors cursor-pointer hover:border-blue-500/50"
                  style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                  @click="applyAgentStarter(starter.prompt)"
                >
                  <Sparkles class="w-3 h-3 inline mr-1 text-blue-500" />
                  {{ starter.title }}
                </button>
              </div>

              <!-- Prompt Editor -->
              <div class="space-y-2">
                <label class="text-xs font-medium" style="color: var(--bf-text-secondary);">
                  {{ t('aiMcp.agentPromptLabel') }}
                </label>
                <el-input
                  v-model="agentPrompt"
                  type="textarea"
                  :rows="3"
                  resize="vertical"
                  :placeholder="t('aiMcp.agentPromptPlaceholder')"
                  @keydown="handleAgentPromptKeydown"
                />
                <div class="flex items-center justify-between gap-2 flex-wrap">
                  <div v-if="agentHistory.length > 0" class="flex items-center gap-2 flex-wrap">
                    <span class="text-xs" style="color: var(--bf-text-muted);">
                      {{ t('aiMcp.agentRecentRuns', { count: agentHistory.length }) }}
                    </span>
                    <el-button size="small" text @click="clearAgentHistory">
                      {{ t('aiMcp.agentClearHistory') }}
                    </el-button>
                  </div>
                  <el-button
                    type="primary"
                    class="ml-auto"
                    :loading="agentRunning"
                    :disabled="!agentPrompt.trim()"
                    @click="handleRunAgentLoop"
                  >
                    <Send v-if="!agentRunning" class="w-3.5 h-3.5 mr-1.5" />
                    {{ agentRunning ? t('aiMcp.agentRunning') : t('aiMcp.agentRunButton') }}
                  </el-button>
                </div>
              </div>
            </div>

            <!-- Session History Pills -->
            <div v-if="agentHistory.length > 1" class="flex items-center gap-2 overflow-x-auto pb-1">
              <button
                v-for="(item, index) in agentHistory"
                :key="item.id"
                type="button"
                class="px-3 py-1.5 rounded-lg text-xs border shrink-0 max-w-[260px] truncate cursor-pointer transition-colors"
                :style="
                  activeAgentRun?.id === item.id
                    ? 'background: var(--bf-accent-soft); border-color: var(--bf-accent); color: var(--bf-accent);'
                    : 'background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);'
                "
                @click="selectedAgentRunId = item.id"
              >
                #{{ agentHistory.length - index }} · {{ item.prompt }}
              </button>
            </div>

            <!-- Active Agent Run Result -->
            <div v-if="activeAgentRun" class="space-y-4">
              <!-- Execution Summary Strip -->
              <div
                class="p-3.5 rounded-xl border flex flex-wrap items-center justify-between gap-3"
                style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
              >
                <div class="flex flex-wrap items-center gap-2">
                  <el-tag
                    :type="
                      activeAgentRun.result.stepsExecuted >= activeAgentRun.maxSteps
                        ? 'warning'
                        : 'success'
                    "
                    effect="plain"
                    round
                  >
                    {{
                      t('aiMcp.agentStepsSummary', {
                        executed: activeAgentRun.result.stepsExecuted,
                        max: activeAgentRun.maxSteps,
                      })
                    }}
                  </el-tag>

                  <el-tag
                    v-if="activeAgentRun.result.stepsExecuted >= activeAgentRun.maxSteps"
                    type="warning"
                    effect="light"
                    round
                  >
                    <span class="inline-flex items-center gap-1">
                      <AlertTriangle class="w-3 h-3" />
                      {{ t('aiMcp.agentCircuitReached') }}
                    </span>
                  </el-tag>

                  <span
                    v-if="activeAgentRun.result.providerCode || activeAgentRun.result.modelName"
                    class="bf-mono-pill !text-[11px]"
                  >
                    {{ activeAgentRun.result.providerCode || '-' }} /
                    {{ activeAgentRun.result.modelName || '-' }}
                  </span>

                  <span
                    v-if="activeAgentRun.result.eventLogId"
                    class="bf-mono-pill !text-[11px]"
                  >
                    {{ t('aiMcp.resultEventLog', { id: activeAgentRun.result.eventLogId }) }}
                  </span>
                </div>

                <div class="flex items-center gap-3 text-xs font-mono" style="color: var(--bf-text-muted);">
                  <span class="inline-flex items-center gap-1">
                    <Clock class="w-3.5 h-3.5" />
                    {{ formatDurationMs(activeAgentRun.wallLatencyMs) }}
                  </span>
                  <span>{{ formatDateTime(activeAgentRun.createdAt) }}</span>
                </div>
              </div>

              <!-- 2-Column Trace Timeline + Markdown Final Answer -->
              <div class="grid grid-cols-1 lg:grid-cols-12 gap-4 items-start">
                <!-- Left: Step Trace Timeline -->
                <div
                  class="lg:col-span-6 p-4 rounded-xl border space-y-3"
                  style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
                >
                  <div class="flex items-center justify-between gap-2">
                    <div class="text-sm font-semibold flex items-center gap-2">
                      <Terminal class="w-4 h-4" style="color: var(--bf-accent);" />
                      {{ t('aiMcp.agentTracesTitle') }}
                    </div>
                    <span class="bf-mono-pill !text-[11px]">
                      {{ t('aiMcp.agentTracesCount', { count: activeAgentRun.result.traces.length }) }}
                    </span>
                  </div>

                  <div
                    v-if="activeAgentRun.result.traces.length === 0"
                    class="p-6 rounded-xl border border-dashed text-center text-xs"
                    style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
                  >
                    {{ t('aiMcp.agentNoTraces') }}
                  </div>

                  <ol v-else class="relative border-l-2 ml-3 pl-5 space-y-4 list-none" style="border-color: var(--bf-border-subtle);">
                    <li
                      v-for="(trace, idx) in activeAgentRun.result.traces"
                      :key="`${trace.step}-${trace.toolName}-${idx}`"
                      class="relative"
                    >
                      <span
                        class="absolute -left-[27px] top-1.5 w-3 h-3 rounded-full border-2"
                        :class="
                          traceStatusTagType(trace.status) === 'success'
                            ? 'bg-emerald-500 border-emerald-200 dark:border-emerald-900'
                            : traceStatusTagType(trace.status) === 'warning'
                              ? 'bg-amber-500 border-amber-200 dark:border-amber-900'
                              : 'bg-rose-500 border-rose-200 dark:border-rose-900'
                        "
                      />

                      <div
                        class="p-3 rounded-xl border space-y-2.5"
                        style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
                      >
                        <div class="flex items-center justify-between gap-2 flex-wrap">
                          <div class="flex items-center gap-2 flex-wrap">
                            <span class="bf-mono-pill !text-[11px] font-semibold">
                              {{ t('aiMcp.agentStepBadge', { step: trace.step }) }}
                            </span>
                            <span class="font-mono text-xs font-semibold" style="color: var(--bf-text-primary);">
                              {{ trace.toolName }}
                            </span>
                          </div>

                          <div class="flex items-center gap-2">
                            <span class="font-mono text-[11px]" style="color: var(--bf-text-muted);">
                              {{ formatDurationMs(trace.latencyMs) }}
                            </span>
                            <el-tag
                              :type="traceStatusTagType(trace.status)"
                              size="small"
                              effect="plain"
                              round
                            >
                              {{ traceStatusLabel(trace.status) }}
                            </el-tag>
                          </div>
                        </div>

                        <div v-if="trace.argumentsJson" class="space-y-1">
                          <div class="flex items-center justify-between text-[11px]" style="color: var(--bf-text-muted);">
                            <span>{{ t('aiMcp.agentArgsLabel') }}</span>
                            <button
                              type="button"
                              class="hover:underline cursor-pointer"
                              @click="copyText(prettyPrintJson(trace.argumentsJson), `trace-args-${idx}`)"
                            >
                              {{ t('common.copy') }}
                            </button>
                          </div>
                          <pre
                            class="text-[11px] font-mono p-2.5 rounded-lg overflow-x-auto max-h-36 m-0 border"
                            style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                          >{{ prettyPrintJson(trace.argumentsJson) }}</pre>
                        </div>

                        <div v-if="trace.output !== null && trace.output !== undefined" class="space-y-1">
                          <div class="flex items-center justify-between text-[11px]" style="color: var(--bf-text-muted);">
                            <span>{{ t('aiMcp.agentOutputLabel') }}</span>
                            <button
                              type="button"
                              class="hover:underline cursor-pointer"
                              @click="copyText(prettyPrintJson(trace.output), `trace-out-${idx}`)"
                            >
                              {{ t('common.copy') }}
                            </button>
                          </div>
                          <pre
                            class="text-[11px] font-mono p-2.5 rounded-lg overflow-auto max-h-48 m-0 border whitespace-pre-wrap break-all"
                            style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-primary);"
                          >{{ prettyPrintJson(trace.output) }}</pre>
                        </div>
                      </div>
                    </li>
                  </ol>
                </div>

                <!-- Right: Markdown Final Answer -->
                <div
                  class="lg:col-span-6 p-4 rounded-xl border space-y-3"
                  style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
                >
                  <div class="flex items-center justify-between gap-2 flex-wrap">
                    <div class="text-sm font-semibold flex items-center gap-2">
                      <Sparkles class="w-4 h-4 text-emerald-500" />
                      {{ t('aiMcp.agentFinalAnswerTitle') }}
                    </div>

                    <div class="flex items-center gap-1.5">
                      <el-radio-group v-model="agentAnswerMode" size="small">
                        <el-radio-button value="markdown">
                          {{ t('aiMcp.agentRenderMarkdown') }}
                        </el-radio-button>
                        <el-radio-button value="raw">
                          {{ t('aiMcp.agentRawText') }}
                        </el-radio-button>
                      </el-radio-group>

                      <el-button
                        size="small"
                        plain
                        @click="copyText(activeAgentRun.result.finalAnswer, 'agent-answer')"
                      >
                        <Check v-if="copiedMarker === 'agent-answer'" class="w-3.5 h-3.5 text-emerald-500" />
                        <Copy v-else class="w-3.5 h-3.5" />
                      </el-button>
                    </div>
                  </div>

                  <div
                    class="p-4 rounded-xl border min-h-[240px]"
                    style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
                  >
                    <div
                      v-if="agentAnswerMode === 'markdown'"
                      class="bf-markdown"
                      v-html="renderSafeMarkdown(activeAgentRun.result.finalAnswer)"
                    />
                    <pre
                      v-else
                      class="text-xs font-mono whitespace-pre-wrap break-words m-0"
                      style="color: var(--bf-text-primary);"
                    >{{ activeAgentRun.result.finalAnswer }}</pre>
                  </div>
                </div>
              </div>
            </div>

            <!-- Idle State -->
            <div
              v-else
              class="p-10 rounded-xl border border-dashed text-center space-y-2"
              style="border-color: var(--bf-border-subtle); background: var(--bf-bg-canvas);"
            >
              <Bot class="w-8 h-8 mx-auto opacity-60" style="color: var(--bf-accent);" />
              <div class="text-sm font-semibold" style="color: var(--bf-text-primary);">
                {{ t('aiMcp.agentEmptyIdleTitle') }}
              </div>
              <p class="text-xs max-w-lg mx-auto m-0" style="color: var(--bf-text-muted);">
                {{ t('aiMcp.agentEmptyIdleDesc') }}
              </p>
            </div>
          </div>
        </el-tab-pane>
      </el-tabs>
    </section>

    <!-- ====================================================================== -->
    <!-- Drawer: Interactive Local MCP Tool Invoker & Live Result Inspector     -->
    <!-- ====================================================================== -->
    <el-drawer
      v-model="invokeDrawerVisible"
      :title="t('aiMcp.invokeDrawerTitle')"
      size="600px"
      destroy-on-close
    >
      <div v-if="activeLocalTool" class="space-y-4">
        <!-- Tool Summary Card -->
        <div
          class="p-4 rounded-xl border space-y-2.5"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
        >
          <div class="flex items-center justify-between gap-2 flex-wrap">
            <span class="font-mono text-sm font-semibold" style="color: var(--bf-text-primary);">
              {{ activeLocalTool.name }}
            </span>
            <div class="flex items-center gap-1.5 flex-wrap">
              <el-tag :type="riskTagType(activeLocalTool.riskLevel)" size="small" effect="plain" round>
                {{ riskLabel(activeLocalTool.riskLevel) }}
              </el-tag>
              <el-tag
                :type="activeLocalTool.authorized ? 'success' : 'danger'"
                size="small"
                effect="plain"
                round
              >
                {{ activeLocalTool.authorized ? t('aiMcp.authorized') : t('aiMcp.unauthorized') }}
              </el-tag>
            </div>
          </div>

          <p class="text-xs m-0 leading-relaxed" style="color: var(--bf-text-secondary);">
            {{ activeLocalTool.description || '-' }}
          </p>

          <div class="flex flex-wrap items-center gap-2 text-xs">
            <span class="bf-mono-pill !text-[11px]">
              {{ t('aiMcp.source') }}: {{ activeLocalTool.source || 'LOCAL' }}
            </span>
            <span v-if="activeLocalTool.requiredPermission" class="bf-mono-pill !text-[11px]">
              <KeyRound class="w-3 h-3 mr-1" />
              {{ activeLocalTool.requiredPermission }}
            </span>
          </div>
        </div>

        <!-- RBAC Denial Warning (if unauthorized) -->
        <div
          v-if="!activeLocalTool.authorized"
          class="p-3 rounded-xl border border-rose-500/30 bg-rose-500/10 text-xs text-rose-700 dark:text-rose-300 flex items-start gap-2"
        >
          <ShieldOff class="w-4 h-4 shrink-0 mt-0.5" />
          <span>
            {{
              t('aiMcp.invokeUnauthorizedWarning', {
                perm: activeLocalTool.requiredPermission || '-',
              })
            }}
          </span>
        </div>

        <!-- Approval Gate Notice -->
        <div
          v-if="activeLocalTool.requireApproval"
          class="p-3 rounded-xl border border-amber-500/30 bg-amber-500/10 text-xs text-amber-700 dark:text-amber-300 flex items-start gap-2"
        >
          <Lock class="w-4 h-4 shrink-0 mt-0.5" />
          <span>{{ t('aiMcp.invokeApprovalNotice') }}</span>
        </div>

        <!-- Input JSON Schema Preview -->
        <div class="space-y-1.5">
          <div class="flex items-center justify-between gap-2">
            <span class="text-xs font-semibold flex items-center gap-1.5" style="color: var(--bf-text-secondary);">
              <Braces class="w-3.5 h-3.5" />
              {{ t('aiMcp.inputSchemaTitle') }}
            </span>
            <el-button
              v-if="activeLocalSchema"
              size="small"
              text
              @click="copyText(prettyPrintJson(activeLocalSchema), 'drawer-schema')"
            >
              <Copy class="w-3 h-3 mr-1" />
              {{ t('common.copy') }}
            </el-button>
          </div>
          <pre
            class="text-[11px] font-mono p-3 rounded-xl overflow-auto max-h-44 m-0 border"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
          >{{
            activeLocalSchema ? prettyPrintJson(activeLocalSchema) : t('aiMcp.noSchemaDeclared')
          }}</pre>
        </div>

        <!-- JSON Arguments Editor -->
        <div class="space-y-2">
          <div class="flex items-center justify-between gap-2 flex-wrap">
            <span class="text-xs font-semibold" style="color: var(--bf-text-secondary);">
              {{ t('aiMcp.argumentsEditorTitle') }}
            </span>
            <div class="flex items-center gap-1.5">
              <el-button size="small" text @click="formatLocalArgsJson">
                {{ t('aiMcp.formatJson') }}
              </el-button>
              <el-button size="small" text @click="resetLocalArgsSample">
                {{ t('aiMcp.resetSample') }}
              </el-button>
            </div>
          </div>

          <el-input
            v-model="localArgsText"
            type="textarea"
            :rows="7"
            class="font-mono text-xs"
            placeholder="{}"
          />

          <div class="flex items-center justify-between gap-2 flex-wrap">
            <span
              class="text-xs inline-flex items-center gap-1"
              :class="localArgsValidation.valid ? 'text-emerald-600 dark:text-emerald-400' : 'text-rose-500'"
            >
              <CheckCircle2 v-if="localArgsValidation.valid" class="w-3.5 h-3.5" />
              <XCircle v-else class="w-3.5 h-3.5" />
              {{
                localArgsValidation.valid
                  ? t('aiMcp.jsonValid')
                  : t('aiMcp.jsonInvalid', { error: localArgsValidation.error })
              }}
            </span>

            <el-button
              type="primary"
              :loading="localInvoking"
              :disabled="!localArgsValidation.valid"
              @click="handleInvokeLocalTool"
            >
              <Play v-if="!localInvoking" class="w-3.5 h-3.5 mr-1.5" />
              {{ localInvoking ? t('aiMcp.executingTool') : t('aiMcp.executeTool') }}
            </el-button>
          </div>
        </div>

        <!-- Live Result Inspector -->
        <div
          class="p-4 rounded-xl border space-y-3"
          style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
        >
          <div class="flex items-center justify-between gap-2 flex-wrap">
            <span class="text-xs font-semibold flex items-center gap-1.5">
              <Terminal class="w-3.5 h-3.5" style="color: var(--bf-accent);" />
              {{ t('aiMcp.resultInspectorTitle') }}
            </span>

            <div v-if="localInvokeResult" class="flex items-center gap-1.5 flex-wrap">
              <el-tag
                :type="localInvokeResult.success ? 'success' : 'danger'"
                size="small"
                effect="plain"
                round
              >
                {{ localInvokeResult.success ? t('aiMcp.resultSuccess') : t('aiMcp.resultFailed') }}
              </el-tag>
              <span class="bf-mono-pill !text-[11px]">
                {{ t('aiMcp.resultLatency', { duration: formatDurationMs(localInvokeResult.latencyMs) }) }}
              </span>
              <span v-if="localInvokeResult.eventLogId" class="bf-mono-pill !text-[11px]">
                {{ t('aiMcp.resultEventLog', { id: localInvokeResult.eventLogId }) }}
              </span>
            </div>
          </div>

          <div
            v-if="!localInvokeResult"
            class="text-xs py-4 text-center"
            style="color: var(--bf-text-muted);"
          >
            {{ t('aiMcp.resultEmptyIdle') }}
          </div>

          <div v-else class="space-y-2.5">
            <div v-if="localInvokeResult.errorMessage" class="space-y-1">
              <div class="text-[11px] font-medium text-rose-500">
                {{ t('aiMcp.resultErrorLabel') }}
              </div>
              <pre
                class="text-xs font-mono p-3 rounded-lg border border-rose-500/30 bg-rose-500/10 text-rose-700 dark:text-rose-300 whitespace-pre-wrap break-all m-0"
              >{{ localInvokeResult.errorMessage }}</pre>
            </div>

            <div v-if="localInvokeResult.output !== null && localInvokeResult.output !== undefined" class="space-y-1">
              <div class="flex items-center justify-between">
                <span class="text-[11px] font-medium" style="color: var(--bf-text-muted);">
                  {{ t('aiMcp.resultOutputLabel') }}
                </span>
                <el-button
                  size="small"
                  text
                  @click="copyText(prettyPrintJson(localInvokeResult.output), 'local-result')"
                >
                  <Copy class="w-3 h-3 mr-1" />
                  {{ t('common.copy') }}
                </el-button>
              </div>
              <pre
                class="text-xs font-mono p-3 rounded-lg overflow-auto max-h-72 m-0 border whitespace-pre-wrap break-all"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-primary);"
              >{{ prettyPrintJson(localInvokeResult.output) }}</pre>
            </div>
          </div>
        </div>
      </div>
    </el-drawer>

    <!-- ====================================================================== -->
    <!-- Dialog: Create / Edit External MCP Server                              -->
    <!-- ====================================================================== -->
    <el-dialog
      v-model="serverDialogVisible"
      :title="isEditServer ? t('aiMcp.editServer') : t('aiMcp.addServer')"
      width="620px"
      destroy-on-close
    >
      <el-form
        ref="serverFormRef"
        :model="serverForm"
        :rules="serverFormRules"
        label-position="top"
      >
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('aiMcp.serverCode')" prop="serverCode">
            <el-input
              v-model="serverForm.serverCode"
              :disabled="isEditServer"
              :placeholder="t('aiMcp.serverCodePlaceholder')"
            />
          </el-form-item>

          <el-form-item :label="t('aiMcp.serverName')" prop="serverName">
            <el-input
              v-model="serverForm.serverName"
              :placeholder="t('aiMcp.serverNamePlaceholder')"
            />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-3 gap-4">
          <el-form-item :label="t('aiMcp.transportType')" prop="transportType">
            <el-select
              v-model="serverForm.transportType"
              filterable
              allow-create
              default-first-option
              class="w-full"
            >
              <el-option
                v-for="transport in MCP_TRANSPORT_TYPES"
                :key="transport"
                :label="transport"
                :value="transport"
              />
            </el-select>
          </el-form-item>

          <el-form-item :label="t('aiMcp.timeoutSeconds')" prop="timeoutSeconds">
            <el-input-number v-model="serverForm.timeoutSeconds" :min="5" :max="300" class="!w-full" />
          </el-form-item>

          <el-form-item :label="t('aiMcp.maxSteps')" prop="maxSteps">
            <el-input-number v-model="serverForm.maxSteps" :min="1" :max="20" class="!w-full" />
          </el-form-item>
        </div>

        <el-form-item :label="t('aiMcp.endpointUrl')" prop="endpointUrl">
          <el-input
            v-model="serverForm.endpointUrl"
            :placeholder="t('aiMcp.endpointUrlPlaceholder')"
          />
        </el-form-item>

        <el-form-item :label="t('aiMcp.authHeader')" prop="authHeader">
          <el-input
            v-model="serverForm.authHeader"
            type="password"
            show-password
            :placeholder="t('aiMcp.authHeaderPlaceholder')"
          />
          <div
            v-if="isEditServer && editingServerAuthMasked"
            class="text-[11px] mt-1"
            style="color: var(--bf-text-muted);"
          >
            {{ t('aiMcp.authHeaderEditHint', { masked: editingServerAuthMasked }) }}
          </div>
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-3 gap-4 items-center">
          <el-form-item :label="t('common.status')" prop="enabled">
            <el-switch
              v-model="serverForm.enabled"
              :active-text="t('common.active')"
              :inactive-text="t('common.disabled')"
            />
          </el-form-item>

          <el-form-item :label="t('common.remark')" prop="remark" class="sm:col-span-2">
            <el-input v-model="serverForm.remark" />
          </el-form-item>
        </div>
      </el-form>

      <template #footer>
        <el-button @click="serverDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="serverSaving" @click="handleSaveServer">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ====================================================================== -->
    <!-- Modal: Remote MCP Tools Discovery & Proxy Invocation                   -->
    <!-- ====================================================================== -->
    <el-dialog
      v-model="remoteModalVisible"
      :title="t('aiMcp.remoteModalTitle')"
      width="920px"
      destroy-on-close
    >
      <div v-if="activeRemoteServer" class="space-y-4">
        <!-- Server Metadata Header -->
        <div
          class="p-3.5 rounded-xl border flex flex-wrap items-center justify-between gap-3"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
        >
          <div class="space-y-1 min-w-0">
            <div class="flex items-center gap-2 flex-wrap">
              <Server class="w-4 h-4" style="color: var(--bf-accent);" />
              <span class="font-semibold text-sm">{{ activeRemoteServer.serverName }}</span>
              <span class="bf-mono-pill !text-[11px]">{{ activeRemoteServer.serverCode }}</span>
              <el-tag size="small" effect="plain" class="font-mono">
                {{ activeRemoteServer.transportType }}
              </el-tag>
            </div>
            <div class="font-mono text-xs truncate" style="color: var(--bf-text-muted);">
              {{ activeRemoteServer.endpointUrl }}
            </div>
          </div>

          <div class="flex items-center gap-2">
            <span class="bf-mono-pill !text-[11px]">
              {{ t('aiMcp.remoteDiscoveredCount', { count: remoteTools.length }) }}
            </span>
            <el-button size="small" :loading="remoteToolsLoading" @click="discoverRemoteTools">
              <RefreshCw class="w-3.5 h-3.5 mr-1" />
              {{ t('aiMcp.remoteRediscover') }}
            </el-button>
          </div>
        </div>

        <!-- Split Pane: Remote Tools List + Remote Tool Invocation Panel -->
        <div v-loading="remoteToolsLoading" class="grid grid-cols-1 lg:grid-cols-12 gap-4 min-h-[380px]">
          <!-- Left: Discovered Tools -->
          <div
            class="lg:col-span-5 rounded-xl border p-3 space-y-2 max-h-[480px] overflow-y-auto"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
          >
            <div
              v-if="remoteTools.length === 0 && !remoteToolsLoading"
              class="p-6 text-center text-xs"
              style="color: var(--bf-text-muted);"
            >
              {{ t('aiMcp.remoteToolsEmpty') }}
            </div>

            <button
              v-for="tool in remoteTools"
              :key="tool.name"
              type="button"
              class="w-full text-left p-3 rounded-xl border transition-colors cursor-pointer space-y-1.5"
              :style="
                selectedRemoteTool?.name === tool.name
                  ? 'background: var(--bf-accent-soft); border-color: var(--bf-accent);'
                  : 'background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);'
              "
              @click="selectRemoteTool(tool)"
            >
              <div class="flex items-center justify-between gap-2">
                <span class="font-mono text-xs font-semibold truncate" style="color: var(--bf-text-primary);">
                  {{ tool.name }}
                </span>
                <el-tag :type="riskTagType(tool.riskLevel)" size="small" effect="plain" round>
                  {{ riskLabel(tool.riskLevel) }}
                </el-tag>
              </div>
              <p class="text-xs m-0 line-clamp-2" style="color: var(--bf-text-secondary);">
                {{ tool.description || '-' }}
              </p>
            </button>
          </div>

          <!-- Right: Remote Tool Invoker -->
          <div
            class="lg:col-span-7 rounded-xl border p-4 space-y-3"
            style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
          >
            <div
              v-if="!selectedRemoteTool"
              class="h-full flex items-center justify-center text-xs text-center py-12"
              style="color: var(--bf-text-muted);"
            >
              {{ t('aiMcp.remoteSelectToolHint') }}
            </div>

            <template v-else>
              <div class="flex items-center justify-between gap-2 flex-wrap">
                <span class="font-mono text-sm font-semibold">{{ selectedRemoteTool.name }}</span>
                <span class="text-[11px]" style="color: var(--bf-text-muted);">
                  {{ t('aiMcp.remoteInvokeHint') }}
                </span>
              </div>

              <div v-if="selectedRemoteSchema" class="space-y-1">
                <div class="text-[11px] font-medium" style="color: var(--bf-text-muted);">
                  {{ t('aiMcp.inputSchemaTitle') }}
                </div>
                <pre
                  class="text-[11px] font-mono p-2.5 rounded-lg overflow-auto max-h-32 m-0 border"
                  style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                >{{ prettyPrintJson(selectedRemoteSchema) }}</pre>
              </div>

              <div class="space-y-1.5">
                <div class="flex items-center justify-between gap-2">
                  <span class="text-xs font-medium" style="color: var(--bf-text-secondary);">
                    {{ t('aiMcp.argumentsEditorTitle') }}
                  </span>
                  <div class="flex items-center gap-1">
                    <el-button size="small" text @click="formatRemoteArgsJson">
                      {{ t('aiMcp.formatJson') }}
                    </el-button>
                    <el-button size="small" text @click="resetRemoteArgsSample">
                      {{ t('aiMcp.resetSample') }}
                    </el-button>
                  </div>
                </div>
                <el-input
                  v-model="remoteArgsText"
                  type="textarea"
                  :rows="5"
                  class="font-mono text-xs"
                  placeholder="{}"
                />
                <div class="flex items-center justify-between gap-2">
                  <span
                    class="text-xs"
                    :class="remoteArgsValidation.valid ? 'text-emerald-600 dark:text-emerald-400' : 'text-rose-500'"
                  >
                    {{
                      remoteArgsValidation.valid
                        ? t('aiMcp.jsonValid')
                        : t('aiMcp.jsonInvalid', { error: remoteArgsValidation.error })
                    }}
                  </span>
                  <el-button
                    type="primary"
                    size="small"
                    :loading="remoteInvoking"
                    :disabled="!remoteArgsValidation.valid"
                    @click="handleInvokeRemoteTool"
                  >
                    <Play v-if="!remoteInvoking" class="w-3.5 h-3.5 mr-1" />
                    {{ t('aiMcp.remoteInvokeButton') }}
                  </el-button>
                </div>
              </div>

              <!-- Remote Invoke Result -->
              <div
                v-if="remoteInvokeResult"
                class="p-3 rounded-xl border space-y-2"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div class="flex items-center justify-between gap-2 flex-wrap">
                  <el-tag
                    :type="remoteInvokeResult.success ? 'success' : 'danger'"
                    size="small"
                    effect="plain"
                    round
                  >
                    {{ remoteInvokeResult.success ? t('aiMcp.resultSuccess') : t('aiMcp.resultFailed') }}
                  </el-tag>
                  <div class="flex items-center gap-2 text-[11px] font-mono" style="color: var(--bf-text-muted);">
                    <span>{{ formatDurationMs(remoteInvokeResult.latencyMs) }}</span>
                    <span v-if="remoteInvokeResult.eventLogId">
                      {{ t('aiMcp.resultEventLog', { id: remoteInvokeResult.eventLogId }) }}
                    </span>
                  </div>
                </div>

                <pre
                  v-if="remoteInvokeResult.errorMessage"
                  class="text-xs font-mono p-2.5 rounded-lg bg-rose-500/10 text-rose-600 dark:text-rose-300 m-0 whitespace-pre-wrap break-all"
                >{{ remoteInvokeResult.errorMessage }}</pre>

                <pre
                  v-if="remoteInvokeResult.output !== null && remoteInvokeResult.output !== undefined"
                  class="text-xs font-mono p-2.5 rounded-lg overflow-auto max-h-48 m-0 border whitespace-pre-wrap break-all"
                  style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-primary);"
                >{{ prettyPrintJson(remoteInvokeResult.output) }}</pre>
              </div>
            </template>
          </div>
        </div>
      </div>

      <template #footer>
        <el-button @click="remoteModalVisible = false">{{ t('common.close') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
