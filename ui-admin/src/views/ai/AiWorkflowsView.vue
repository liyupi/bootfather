<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  AlertTriangle,
  ArrowRight,
  Bot,
  Braces,
  Check,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Clock,
  Copy,
  Database,
  Eye,
  Flag,
  GitBranch,
  History,
  KeyRound,
  PauseCircle,
  Pencil,
  Play,
  Plus,
  RefreshCw,
  Search,
  ShieldAlert,
  Sparkles,
  Trash2,
  Wrench,
  XCircle,
} from '@lucide/vue';
import { mcpAgentApi } from '@/api/mcpAgent';
import { useAuthStore } from '@/stores/auth';
import {
  WORKFLOW_RUN_STATUSES,
  WORKFLOW_STATUSES,
  parseWorkflowNodes,
  prettyPrintJson,
  type AgentWorkflowCheckpoint,
  type AgentWorkflowDef,
  type AgentWorkflowPayload,
  type AgentWorkflowRun,
  type ParsedWorkflowNode,
} from '@/types/mcpAgent';
import { formatDateTime } from '@/utils/format';
import { renderSafeMarkdown } from '@/utils/markdown';

defineOptions({ name: 'AiWorkflowsView' });

const ALLOWED_NODE_TYPES = new Set([
  'GUARD_CHECK',
  'RAG_ENRICH',
  'MCP_TOOL',
  'HUMAN_APPROVAL',
  'LLM_SYNTHESIZE',
]);

const APPROVAL_TEMPLATE_NODES = [
  {
    nodeId: 'guard_check',
    nodeName: 'AI Security Guardrail',
    nodeType: 'GUARD_CHECK',
    config: {},
    interruptBefore: false,
  },
  {
    nodeId: 'rag_enrich',
    nodeName: 'RBAC Knowledge Retrieval',
    nodeType: 'RAG_ENRICH',
    config: { topK: 3 },
    interruptBefore: false,
  },
  {
    nodeId: 'mcp_health',
    nodeName: 'Controlled MCP Inspection',
    nodeType: 'MCP_TOOL',
    config: { toolName: 'platform.health.summary', arguments: {} },
    interruptBefore: false,
  },
  {
    nodeId: 'human_review_gate',
    nodeName: 'Compliance Approval Gate',
    nodeType: 'HUMAN_APPROVAL',
    config: {},
    interruptBefore: true,
  },
  {
    nodeId: 'llm_synthesize',
    nodeName: 'Final Audited Report',
    nodeType: 'LLM_SYNTHESIZE',
    config: {
      systemPrompt:
        'Synthesize a structured enterprise conclusion with security findings and action items.',
    },
    interruptBefore: false,
  },
];

const TOOL_PIPELINE_TEMPLATE_NODES = [
  {
    nodeId: 'guard_check',
    nodeName: 'Prompt & PII Guardrail',
    nodeType: 'GUARD_CHECK',
    config: {},
    interruptBefore: false,
  },
  {
    nodeId: 'mcp_health',
    nodeName: 'Platform Health Summary',
    nodeType: 'MCP_TOOL',
    config: { toolName: 'platform.health.summary', arguments: {} },
    interruptBefore: false,
  },
  {
    nodeId: 'llm_synthesize',
    nodeName: 'Structured Executive Summary',
    nodeType: 'LLM_SYNTHESIZE',
    config: {
      systemPrompt: 'Summarize platform diagnostics concisely with operational recommendations.',
    },
    interruptBefore: false,
  },
];

const { t, te } = useI18n();
const authStore = useAuthStore();
const canWriteWorkflow = computed(
  () => authStore.isPlatformSuperAdmin || authStore.hasPermission('ai:workflow:write'),
);

const copiedMarker = ref<string | null>(null);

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

// ============================================================================
// Workflow Definitions & Runs Data
// ============================================================================
const workflowsLoading = ref(false);
const runsLoading = ref(false);
const workflows = ref<AgentWorkflowDef[]>([]);
const runs = ref<AgentWorkflowRun[]>([]);

const workflowKeyword = ref('');
const selectedWorkflowId = ref<number | null>(null);
const boundRunId = ref<string | null>(null);
const showRawNodesJson = ref(false);

const runWorkflowScope = ref<'ALL' | 'SELECTED'>('ALL');
const runStatusFilter = ref('');
const runKeyword = ref('');

const workflowMap = computed(() => {
  const map = new Map<number, AgentWorkflowDef>();
  for (const wf of workflows.value) {
    map.set(wf.id, wf);
  }
  return map;
});

const selectedWorkflow = computed<AgentWorkflowDef | null>(() => {
  if (selectedWorkflowId.value !== null) {
    return workflowMap.value.get(selectedWorkflowId.value) ?? null;
  }
  return workflows.value[0] ?? null;
});

const filteredWorkflows = computed(() => {
  const kw = workflowKeyword.value.trim().toLowerCase();
  if (!kw) return workflows.value;
  return workflows.value.filter(
    (wf) =>
      wf.workflowCode.toLowerCase().includes(kw) ||
      wf.workflowName.toLowerCase().includes(kw) ||
      (wf.description || '').toLowerCase().includes(kw),
  );
});

const selectedWorkflowGraph = computed(() =>
  parseWorkflowNodes(selectedWorkflow.value?.nodesJson),
);

/**
 * 为水平 DAG 预览解析当前绑定的运行实例：
 * 若用户显式点选了某个 Run，则优先展示该 Run；否则自动关联当前工作流最近一条挂起或运行中的实例。
 */
const activeDagRun = computed<AgentWorkflowRun | null>(() => {
  const wf = selectedWorkflow.value;
  if (!wf) return null;

  if (boundRunId.value) {
    const exact = runs.value.find(
      (r) => r.runId === boundRunId.value && (r.workflowId === wf.id || r.workflowCode === wf.workflowCode),
    );
    if (exact) return exact;
  }

  const wfRuns = runs.value.filter(
    (r) => r.workflowId === wf.id || r.workflowCode === wf.workflowCode,
  );
  if (wfRuns.length === 0) return null;
  const paused = wfRuns.find((r) => (r.status || '').toUpperCase() === 'PAUSED_CHECKPOINT');
  if (paused) return paused;
  const running = wfRuns.find((r) => (r.status || '').toUpperCase() === 'RUNNING');
  if (running) return running;
  return wfRuns[0] ?? null;
});

const filteredRuns = computed(() => {
  const kw = runKeyword.value.trim().toLowerCase();
  return runs.value.filter((run) => {
    if (runWorkflowScope.value === 'SELECTED' && selectedWorkflow.value) {
      if (
        run.workflowId !== selectedWorkflow.value.id &&
        run.workflowCode !== selectedWorkflow.value.workflowCode
      ) {
        return false;
      }
    }
    if (runStatusFilter.value && (run.status || '').toUpperCase() !== runStatusFilter.value) {
      return false;
    }
    if (!kw) return true;
    return (
      run.runId.toLowerCase().includes(kw) ||
      run.workflowCode.toLowerCase().includes(kw) ||
      (run.currentNodeId || '').toLowerCase().includes(kw) ||
      (run.outputSummary || '').toLowerCase().includes(kw)
    );
  });
});

// KPI metrics
const activeWorkflowCount = computed(
  () => workflows.value.filter((wf) => (wf.status || '').toUpperCase() === 'ACTIVE').length,
);
const pausedRunCount = computed(
  () => runs.value.filter((r) => (r.status || '').toUpperCase() === 'PAUSED_CHECKPOINT').length,
);
const runningRunCount = computed(
  () => runs.value.filter((r) => (r.status || '').toUpperCase() === 'RUNNING').length,
);
const completedRunCount = computed(
  () => runs.value.filter((r) => (r.status || '').toUpperCase() === 'COMPLETED').length,
);
const failedRunCount = computed(
  () => runs.value.filter((r) => (r.status || '').toUpperCase() === 'FAILED').length,
);
function formatEngineDisplay(raw?: string | null): string {
  const val = (raw || '').trim();
  if (!val) return t('aiWorkflows.engineDefault');
  const upper = val.toUpperCase();
  if (upper.includes('SPRING_AI_ALIBABA_GRAPH') || upper.includes('STATE_GRAPH')) {
    return t('aiWorkflows.engineGraphShort');
  }
  return val;
}

const detectedEngineName = computed(() => {
  const fromRun = runs.value.find((r) => r.engineName)?.engineName;
  if (fromRun) return formatEngineDisplay(fromRun);
  const fromDef = workflows.value.find((w) => w.engineName)?.engineName;
  return formatEngineDisplay(fromDef);
});

function workflowStatusTagType(status?: string | null): 'success' | 'warning' | 'info' {
  switch ((status || '').toUpperCase()) {
    case 'ACTIVE':
      return 'success';
    case 'DRAFT':
      return 'warning';
    default:
      return 'info';
  }
}

function workflowStatusLabel(status?: string | null): string {
  const upper = (status || '').toUpperCase();
  const key = `aiWorkflows.statuses.${upper}`;
  return upper && te(key) ? t(key) : status || '-';
}

function runStatusTagType(
  status?: string | null,
): 'success' | 'warning' | 'primary' | 'danger' | 'info' {
  switch ((status || '').toUpperCase()) {
    case 'COMPLETED':
      return 'success';
    case 'PAUSED_CHECKPOINT':
      return 'warning';
    case 'RUNNING':
      return 'primary';
    case 'FAILED':
      return 'danger';
    default:
      return 'info';
  }
}

function runStatusLabel(status?: string | null): string {
  const upper = (status || '').toUpperCase();
  const key = `aiWorkflows.runStatuses.${upper}`;
  return upper && te(key) ? t(key) : status || '-';
}

function nodeTypeIcon(node: ParsedWorkflowNode) {
  if (node.isApprovalGate) return PauseCircle;
  if (node.type.includes('TOOL') || node.type.includes('MCP')) return Wrench;
  if (node.type.includes('RAG') || node.type.includes('DB')) return Database;
  if (node.type.includes('SUMMARY') || node.type.includes('END')) return Sparkles;
  return Bot;
}

/**
 * 计算 DAG 中每个节点相对于当前绑定 Run 的可视化状态：
 * `paused` | `active` | `failed` | `completed` | `idle`
 */
function resolveDagNodeState(
  node: ParsedWorkflowNode,
  nodeIndex: number,
  allNodes: ParsedWorkflowNode[],
  run: AgentWorkflowRun | null,
): 'paused' | 'active' | 'failed' | 'completed' | 'idle' {
  if (!run) return 'idle';
  const status = (run.status || '').toUpperCase();
  if (status === 'COMPLETED') {
    return 'completed';
  }

  const currentIdx = run.currentNodeId
    ? allNodes.findIndex((n) => n.id === run.currentNodeId)
    : -1;

  if (run.currentNodeId && node.id === run.currentNodeId) {
    if (status === 'PAUSED_CHECKPOINT') return 'paused';
    if (status === 'FAILED') return 'failed';
    if (status === 'RUNNING') return 'active';
  }

  if (currentIdx !== -1 && nodeIndex < currentIdx) {
    return 'completed';
  }

  return 'idle';
}

function workflowNodeStats(wf: AgentWorkflowDef): { total: number; approvals: number } {
  const parsed = parseWorkflowNodes(wf.nodesJson);
  return {
    total: parsed.nodes.length,
    approvals: parsed.nodes.filter((n) => n.isApprovalGate).length,
  };
}

function selectWorkflow(wf: AgentWorkflowDef): void {
  selectedWorkflowId.value = wf.id;
  if (
    boundRunId.value &&
    !runs.value.some(
      (r) =>
        r.runId === boundRunId.value &&
        (r.workflowId === wf.id || r.workflowCode === wf.workflowCode),
    )
  ) {
    boundRunId.value = null;
  }
}

function highlightRunInDag(run: AgentWorkflowRun): void {
  const matchedWf =
    workflows.value.find((wf) => wf.id === run.workflowId) ??
    workflows.value.find((wf) => wf.workflowCode === run.workflowCode);
  if (matchedWf) {
    selectedWorkflowId.value = matchedWf.id;
  }
  boundRunId.value = run.runId;
}

async function fetchWorkflows(preferredId?: number): Promise<void> {
  workflowsLoading.value = true;
  try {
    const list = await mcpAgentApi.listWorkflows();
    workflows.value = list;
    const targetId = preferredId ?? selectedWorkflowId.value;
    if (targetId !== null && list.some((w) => w.id === targetId)) {
      selectedWorkflowId.value = targetId;
    } else {
      selectedWorkflowId.value = list[0]?.id ?? null;
    }
  } finally {
    workflowsLoading.value = false;
  }
}

async function fetchRuns(): Promise<void> {
  runsLoading.value = true;
  try {
    runs.value = await mcpAgentApi.listWorkflowRuns();
  } finally {
    runsLoading.value = false;
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([fetchWorkflows(), fetchRuns()]);
}

// ============================================================================
// Workflow Definition CRUD Dialog
// ============================================================================
const wfDialogVisible = ref(false);
const wfSaving = ref(false);
const editingWfId = ref<number | null>(null);
const wfFormRef = ref<FormInstance>();

const wfForm = reactive<{
  workflowCode: string;
  workflowName: string;
  description: string;
  nodesJson: string;
  maxSteps: number;
  status: string;
}>({
  workflowCode: '',
  workflowName: '',
  description: '',
  nodesJson: JSON.stringify(APPROVAL_TEMPLATE_NODES, null, 2),
  maxSteps: 10,
  status: 'ACTIVE',
});

const isEditWorkflow = computed(() => editingWfId.value !== null);
const wfFormParsedGraph = computed(() => parseWorkflowNodes(wfForm.nodesJson));

const wfFormRules = computed<FormRules>(() => ({
  workflowCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  workflowName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  nodesJson: [
    { required: true, message: t('common.requiredField'), trigger: 'blur' },
    {
      validator: (_rule, value: string, callback) => {
        const parsed = parseWorkflowNodes(value);
        if (!parsed.valid || parsed.nodes.length === 0) {
          callback(new Error(parsed.error || t('aiWorkflows.nodesJsonInvalidError')));
          return;
        }
        const invalidNode = parsed.nodes.find((n) => !ALLOWED_NODE_TYPES.has(n.type));
        if (invalidNode) {
          callback(
            new Error(
              t('aiWorkflows.invalidNodeTypeError', {
                type: invalidNode.type,
                allowed: Array.from(ALLOWED_NODE_TYPES).join(', '),
              }),
            ),
          );
          return;
        }
        callback();
      },
      trigger: 'blur',
    },
  ],
}));

function openCreateWorkflowDialog(): void {
  editingWfId.value = null;
  wfForm.workflowCode = '';
  wfForm.workflowName = '';
  wfForm.description = '';
  wfForm.nodesJson = JSON.stringify(APPROVAL_TEMPLATE_NODES, null, 2);
  wfForm.maxSteps = 10;
  wfForm.status = 'ACTIVE';
  wfDialogVisible.value = true;
}

function openEditWorkflowDialog(wf: AgentWorkflowDef): void {
  editingWfId.value = wf.id;
  wfForm.workflowCode = wf.workflowCode;
  wfForm.workflowName = wf.workflowName;
  wfForm.description = wf.description || '';
  wfForm.nodesJson = prettyPrintJson(wf.nodesJson) || '[]';
  wfForm.maxSteps = wf.maxSteps || 10;
  wfForm.status = wf.status || 'ACTIVE';
  wfDialogVisible.value = true;
}

function applyWorkflowTemplate(kind: 'approval' | 'tool'): void {
  const tpl = kind === 'approval' ? APPROVAL_TEMPLATE_NODES : TOOL_PIPELINE_TEMPLATE_NODES;
  wfForm.nodesJson = JSON.stringify(tpl, null, 2);
}

function formatWorkflowNodesJson(): void {
  const parsed = parseWorkflowNodes(wfForm.nodesJson);
  if (parsed.valid) {
    wfForm.nodesJson = prettyPrintJson(wfForm.nodesJson);
  }
}

async function handleSaveWorkflow(): Promise<void> {
  if (!wfFormRef.value || wfSaving.value) return;
  const valid = await wfFormRef.value.validate().catch(() => false);
  if (!valid) return;

  wfSaving.value = true;
  try {
    const payload: AgentWorkflowPayload = {
      workflowCode: wfForm.workflowCode.trim(),
      workflowName: wfForm.workflowName.trim(),
      description: wfForm.description.trim() || undefined,
      nodesJson: wfForm.nodesJson.trim(),
      maxSteps: Number(wfForm.maxSteps) || 10,
      status: wfForm.status || 'ACTIVE',
    };

    let saved: AgentWorkflowDef;
    if (isEditWorkflow.value && editingWfId.value !== null) {
      saved = await mcpAgentApi.updateWorkflow(editingWfId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      saved = await mcpAgentApi.createWorkflow(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    wfDialogVisible.value = false;
    await fetchWorkflows(saved.id);
  } finally {
    wfSaving.value = false;
  }
}

async function handleDeleteWorkflow(wf: AgentWorkflowDef): Promise<void> {
  await mcpAgentApi.deleteWorkflow(wf.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchWorkflows();
}

// ============================================================================
// Launch Workflow Run Dialog
// ============================================================================
const launchDialogVisible = ref(false);
const launchSubmitting = ref(false);
const launchTargetWorkflow = ref<AgentWorkflowDef | null>(null);
const launchForm = reactive({
  input: '',
  autoApprove: false,
});

function openLaunchDialog(wf: AgentWorkflowDef): void {
  launchTargetWorkflow.value = wf;
  launchForm.input = '';
  launchForm.autoApprove = false;
  launchDialogVisible.value = true;
}

async function handleLaunchRun(): Promise<void> {
  if (!launchTargetWorkflow.value || launchSubmitting.value) return;
  const input = launchForm.input.trim();
  if (!input) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }

  launchSubmitting.value = true;
  try {
    const run = await mcpAgentApi.launchWorkflowRun(launchTargetWorkflow.value.id, {
      input,
      autoApprove: launchForm.autoApprove,
    });
    launchDialogVisible.value = false;
    selectedWorkflowId.value = launchTargetWorkflow.value.id;
    boundRunId.value = run.runId;

    const statusUpper = (run.status || '').toUpperCase();
    if (statusUpper === 'PAUSED_CHECKPOINT') {
      ElMessage.warning(
        t('aiWorkflows.launchSuccessPaused', { node: run.currentNodeId || 'HUMAN_APPROVAL' }),
      );
    } else if (statusUpper === 'COMPLETED') {
      ElMessage.success(t('aiWorkflows.launchSuccessCompleted', { steps: run.stepCount }));
    } else {
      ElMessage.success(
        t('aiWorkflows.launchSuccessStarted', {
          runId: run.runId,
          status: runStatusLabel(run.status),
        }),
      );
    }
    await fetchRuns();
  } finally {
    launchSubmitting.value = false;
  }
}

// ============================================================================
// Resume from Checkpoint Modal
// ============================================================================
const resumeDialogVisible = ref(false);
const resumeSubmitting = ref(false);
const resumeTargetRun = ref<AgentWorkflowRun | null>(null);
const resumeForm = reactive({
  approvalComment: '',
  additionalInput: '',
});

function openResumeDialog(run: AgentWorkflowRun): void {
  resumeTargetRun.value = run;
  resumeForm.approvalComment = '';
  resumeForm.additionalInput = '';
  resumeDialogVisible.value = true;
}

async function handleResumeRun(approved = true): Promise<void> {
  if (!resumeTargetRun.value || resumeSubmitting.value) return;
  const targetRunId = resumeTargetRun.value.runId;

  resumeSubmitting.value = true;
  try {
    const updated = await mcpAgentApi.resumeWorkflowRun(targetRunId, {
      approved,
      approvalComment: resumeForm.approvalComment.trim() || undefined,
      additionalInput: approved ? resumeForm.additionalInput.trim() || undefined : undefined,
    });
    resumeDialogVisible.value = false;
    highlightRunInDag(updated);

    if (!approved) {
      ElMessage.warning(t('aiWorkflows.resumeRejectedSuccess'));
    } else if ((updated.status || '').toUpperCase() === 'COMPLETED') {
      ElMessage.success(t('aiWorkflows.resumeSuccessCompleted'));
    } else {
      ElMessage.success(
        t('aiWorkflows.resumeSuccessUpdated', { status: runStatusLabel(updated.status) }),
      );
    }

    await fetchRuns();
    if (checkpointDrawerVisible.value && activeCheckpointRun.value?.runId === targetRunId) {
      await loadCheckpointDrawerData(targetRunId);
    }
  } finally {
    resumeSubmitting.value = false;
  }
}

// ============================================================================
// Checkpoint Timeline Drawer (bf_ai_workflow_checkpoint)
// ============================================================================
const checkpointDrawerVisible = ref(false);
const checkpointLoading = ref(false);
const activeCheckpointRun = ref<AgentWorkflowRun | null>(null);
const checkpoints = ref<AgentWorkflowCheckpoint[]>([]);
const expandedCheckpointIds = ref<Set<string>>(new Set());
const showRunStateJson = ref(false);

const sortedCheckpoints = computed(() =>
  [...checkpoints.value].sort(
    (a, b) =>
      a.checkpointSeq - b.checkpointSeq ||
      String(a.id).localeCompare(String(b.id), undefined, { numeric: true }),
  ),
);

const drawerParentWorkflow = computed<AgentWorkflowDef | null>(() => {
  const run = activeCheckpointRun.value;
  if (!run) return null;
  return (
    workflows.value.find((w) => String(w.id) === String(run.workflowId)) ??
    workflows.value.find((w) => w.workflowCode === run.workflowCode) ??
    null
  );
});

const drawerParentGraph = computed(() =>
  parseWorkflowNodes(drawerParentWorkflow.value?.nodesJson),
);

function toggleCheckpointSnapshot(id: number | string): void {
  const key = String(id);
  const next = new Set(expandedCheckpointIds.value);
  if (next.has(key)) {
    next.delete(key);
  } else {
    next.add(key);
  }
  expandedCheckpointIds.value = next;
}

let checkpointSeq = 0;

async function loadCheckpointDrawerData(runId: string): Promise<void> {
  const seq = ++checkpointSeq;
  checkpointLoading.value = true;
  try {
    const [freshRun, cps] = await Promise.all([
      mcpAgentApi.getWorkflowRun(runId),
      mcpAgentApi.listRunCheckpoints(runId),
    ]);
    if (seq !== checkpointSeq) return;
    activeCheckpointRun.value = freshRun;
    checkpoints.value = cps;
    // 默认展开最新一条 Checkpoint 快照以便直接审查状态机上下文
    const latest = [...cps].sort((a, b) => b.checkpointSeq - a.checkpointSeq)[0];
    expandedCheckpointIds.value = latest ? new Set([String(latest.id)]) : new Set();
  } finally {
    if (seq === checkpointSeq) {
      checkpointLoading.value = false;
    }
  }
}

async function openCheckpointDrawer(run: AgentWorkflowRun): Promise<void> {
  activeCheckpointRun.value = run;
  checkpoints.value = [];
  showRunStateJson.value = false;
  checkpointDrawerVisible.value = true;
  await loadCheckpointDrawerData(run.runId);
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
            <GitBranch class="w-5 h-5" />
          </div>
          <h1 class="text-xl font-semibold tracking-tight">{{ t('aiWorkflows.title') }}</h1>
        </div>
        <p class="text-sm mt-1.5" style="color: var(--bf-text-secondary);">
          {{ t('aiWorkflows.subtitle') }}
        </p>
      </div>

      <div class="flex items-center gap-2 flex-wrap">
        <el-button :loading="workflowsLoading || runsLoading" @click="refreshAll">
          <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
          {{ t('common.refresh') }}
        </el-button>

        <el-button
          v-permission="'ai:workflow:write'"
          type="primary"
          @click="openCreateWorkflowDialog"
        >
          <Plus class="w-4 h-4 mr-1" />
          {{ t('aiWorkflows.newWorkflow') }}
        </el-button>
      </div>
    </section>

    <!-- KPI Overview Strip -->
    <section class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('aiWorkflows.kpiDefinitions') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ workflows.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{
              t('aiWorkflows.kpiDefinitionsSub', {
                active: activeWorkflowCount,
                total: workflows.length,
              })
            }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-blue-500/10 text-blue-600 dark:text-blue-400"
        >
          <GitBranch class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('aiWorkflows.kpiTotalRuns') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ runs.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{
              t('aiWorkflows.kpiTotalRunsSub', {
                running: runningRunCount,
                failed: failedRunCount,
              })
            }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-indigo-500/10 text-indigo-600 dark:text-indigo-400"
        >
          <History class="w-4 h-4" />
        </div>
      </div>

      <div
        class="bf-card p-4 flex items-start justify-between gap-3"
        :class="pausedRunCount > 0 ? '!border-amber-500/45' : ''"
      >
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('aiWorkflows.kpiPausedCheckpoints') }}
          </div>
          <div
            class="text-2xl font-semibold font-mono tracking-tight"
            :class="pausedRunCount > 0 ? 'text-amber-600 dark:text-amber-400' : ''"
          >
            {{ pausedRunCount }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('aiWorkflows.kpiPausedCheckpointsSub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-amber-500/10 text-amber-600 dark:text-amber-400"
        >
          <PauseCircle class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('aiWorkflows.kpiCompletedRuns') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ completedRunCount }}
          </div>
          <div class="text-xs truncate" style="color: var(--bf-text-secondary);">
            {{ t('aiWorkflows.kpiCompletedRunsSub', { engine: detectedEngineName }) }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400"
        >
          <CheckCircle2 class="w-4 h-4" />
        </div>
      </div>
    </section>

    <!-- ====================================================================== -->
    <!-- Split Section 1: Workflow Definitions (Left) + Visual DAG Pipeline     -->
    <!-- ====================================================================== -->
    <section class="grid grid-cols-1 lg:grid-cols-12 gap-5 items-stretch">
      <!-- Left: Workflow Definitions -->
      <div class="lg:col-span-5 bf-card p-4 flex flex-col gap-3">
        <div class="flex items-center justify-between gap-2">
          <div class="flex items-center gap-2 min-w-0">
            <span class="text-sm font-semibold truncate">{{ t('aiWorkflows.definitionsTitle') }}</span>
            <span class="bf-mono-pill !text-[11px]">{{ workflows.length }}</span>
          </div>
          <el-input
            v-model="workflowKeyword"
            size="small"
            clearable
            :placeholder="t('aiWorkflows.searchWorkflowsPlaceholder')"
            class="!w-52"
          >
            <template #prefix>
              <Search class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
            </template>
          </el-input>
        </div>

        <div
          v-loading="workflowsLoading"
          class="space-y-2.5 max-h-[380px] overflow-y-auto pr-1"
        >
          <div
            v-if="filteredWorkflows.length === 0 && !workflowsLoading"
            class="p-8 rounded-xl border border-dashed text-center text-xs"
            style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
          >
            {{ t('aiWorkflows.emptyWorkflows') }}
          </div>

          <div
            v-for="wf in filteredWorkflows"
            :key="wf.id"
            class="p-3.5 rounded-xl border transition-all cursor-pointer space-y-2.5"
            :style="
              selectedWorkflow?.id === wf.id
                ? 'background: var(--bf-accent-soft); border-color: var(--bf-accent);'
                : 'background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);'
            "
            @click="selectWorkflow(wf)"
          >
            <div class="flex items-start justify-between gap-2">
              <div class="min-w-0 space-y-1">
                <div class="flex items-center gap-2 flex-wrap">
                  <span class="font-semibold text-sm truncate" style="color: var(--bf-text-primary);">
                    {{ wf.workflowName }}
                  </span>
                  <el-tag
                    :type="workflowStatusTagType(wf.status)"
                    size="small"
                    effect="plain"
                    round
                  >
                    {{ workflowStatusLabel(wf.status) }}
                  </el-tag>
                </div>
                <div class="flex items-center gap-1.5 flex-wrap">
                  <span class="bf-mono-pill !text-[10px]">{{ wf.workflowCode }}</span>
                  <span
                    v-if="wf.engineName"
                    class="bf-mono-pill !text-[10px] whitespace-nowrap"
                    :title="wf.engineName"
                  >
                    {{ formatEngineDisplay(wf.engineName) }}
                  </span>
                </div>
              </div>

              <el-button
                type="primary"
                size="small"
                @click.stop="openLaunchDialog(wf)"
              >
                <Play class="w-3.5 h-3.5 mr-1" />
                {{ t('aiWorkflows.launchRun') }}
              </el-button>
            </div>

            <p
              v-if="wf.description"
              class="text-xs m-0 line-clamp-2 leading-relaxed"
              style="color: var(--bf-text-secondary);"
            >
              {{ wf.description }}
            </p>

            <div class="flex items-center justify-between gap-2 flex-wrap pt-1 border-t" style="border-color: var(--bf-border-subtle);">
              <div class="flex items-center gap-1.5 flex-wrap text-[11px]">
                <span class="bf-mono-pill !text-[10px]">
                  {{ t('aiWorkflows.nodeCountBadge', { count: workflowNodeStats(wf).total }) }}
                </span>
                <span
                  v-if="workflowNodeStats(wf).approvals > 0"
                  class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[10px] font-medium border border-amber-500/35 bg-amber-500/10 text-amber-700 dark:text-amber-300"
                >
                  <PauseCircle class="w-3 h-3" />
                  {{
                    t('aiWorkflows.approvalGateCountBadge', {
                      count: workflowNodeStats(wf).approvals,
                    })
                  }}
                </span>
                <span class="font-mono text-[10px]" style="color: var(--bf-text-muted);">
                  {{ t('aiWorkflows.maxStepsBadge', { count: wf.maxSteps }) }}
                </span>
              </div>

              <div class="flex items-center gap-1" @click.stop>
                <el-button
                  v-permission="'ai:workflow:write'"
                  link
                  type="primary"
                  size="small"
                  @click="openEditWorkflowDialog(wf)"
                >
                  <Pencil class="w-3.5 h-3.5" />
                </el-button>

                <span v-permission="'ai:workflow:write'" class="inline-flex">
                  <el-popconfirm
                    :title="t('aiWorkflows.deleteWorkflowConfirm', { name: wf.workflowName })"
                    :confirm-button-text="t('common.confirm')"
                    :cancel-button-text="t('common.cancel')"
                    @confirm="handleDeleteWorkflow(wf)"
                  >
                    <template #reference>
                      <el-button link type="danger" size="small">
                        <Trash2 class="w-3.5 h-3.5" />
                      </el-button>
                    </template>
                  </el-popconfirm>
                </span>
              </div>
            </div>
          </div>
        </div>
      </div>

      <!-- Right: Visual Horizontal DAG Node Pipeline Preview -->
      <div class="lg:col-span-7 bf-card p-5 flex flex-col justify-between gap-4">
        <div class="space-y-3">
          <div class="flex items-center justify-between gap-2 flex-wrap">
            <div class="min-w-0">
              <div class="text-sm font-semibold flex items-center gap-2 flex-wrap">
                <GitBranch class="w-4 h-4" style="color: var(--bf-accent);" />
                <span>{{ t('aiWorkflows.dagTitle') }}</span>
                <span v-if="selectedWorkflow" class="bf-mono-pill !text-[11px]">
                  {{ selectedWorkflow.workflowCode }}
                </span>
              </div>
            </div>

            <div v-if="selectedWorkflow" class="flex items-center gap-2 flex-wrap">
              <el-button size="small" text @click="showRawNodesJson = !showRawNodesJson">
                <Braces class="w-3.5 h-3.5 mr-1" />
                {{
                  showRawNodesJson
                    ? t('aiWorkflows.dagHideRawJson')
                    : t('aiWorkflows.dagToggleRawJson')
                }}
              </el-button>

              <el-button type="primary" size="small" @click="openLaunchDialog(selectedWorkflow)">
                <Play class="w-3.5 h-3.5 mr-1" />
                {{ t('aiWorkflows.launchRun') }}
              </el-button>
            </div>
          </div>

          <!-- Bound Run Live Status Banner -->
          <div
            v-if="selectedWorkflow && activeDagRun"
            class="px-3.5 py-2.5 rounded-xl border flex flex-wrap items-center justify-between gap-2 text-xs"
            :class="
              (activeDagRun.status || '').toUpperCase() === 'PAUSED_CHECKPOINT'
                ? 'border-amber-500/40 bg-amber-500/10'
                : ''
            "
            :style="
              (activeDagRun.status || '').toUpperCase() !== 'PAUSED_CHECKPOINT'
                ? 'background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);'
                : ''
            "
          >
            <div class="flex items-center gap-2 flex-wrap">
              <span class="font-mono font-semibold" style="color: var(--bf-text-primary);">
                {{ t('aiWorkflows.dagBoundRunBanner', { runId: activeDagRun.runId }) }}
              </span>
              <el-tag :type="runStatusTagType(activeDagRun.status)" size="small" effect="plain" round>
                {{ runStatusLabel(activeDagRun.status) }}
              </el-tag>
              <span v-if="activeDagRun.currentNodeId" class="bf-mono-pill !text-[10px]">
                {{ activeDagRun.currentNodeId }}
              </span>
            </div>

            <div class="flex items-center gap-1.5 flex-wrap">
              <el-button
                v-if="(activeDagRun.status || '').toUpperCase() === 'PAUSED_CHECKPOINT'"
                type="warning"
                size="small"
                @click="openResumeDialog(activeDagRun)"
              >
                <Play class="w-3.5 h-3.5 mr-1" />
                {{ t('aiWorkflows.resumeFromCheckpoint') }}
              </el-button>
              <el-button size="small" plain @click="openCheckpointDrawer(activeDagRun)">
                <History class="w-3.5 h-3.5 mr-1" />
                {{ t('aiWorkflows.inspectCheckpoints') }}
              </el-button>
              <el-button v-if="boundRunId" size="small" text @click="boundRunId = null">
                {{ t('aiWorkflows.dagClearBoundRun') }}
              </el-button>
            </div>
          </div>

          <!-- Horizontal Scrollable DAG Canvas -->
          <div
            v-if="!selectedWorkflow"
            class="p-10 rounded-xl border border-dashed text-center text-xs"
            style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
          >
            {{ t('aiWorkflows.dagEmptyWorkflow') }}
          </div>

          <div
            v-else-if="!selectedWorkflowGraph.valid"
            class="p-4 rounded-xl border border-rose-500/35 bg-rose-500/10 text-xs text-rose-700 dark:text-rose-300 flex items-center gap-2"
          >
            <AlertTriangle class="w-4 h-4 shrink-0" />
            <span>{{ t('aiWorkflows.dagInvalidJson', { error: selectedWorkflowGraph.error }) }}</span>
          </div>

          <div
            v-else-if="selectedWorkflowGraph.nodes.length === 0"
            class="p-8 rounded-xl border border-dashed text-center text-xs"
            style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
          >
            {{ t('aiWorkflows.dagNoNodes') }}
          </div>

          <div
            v-else
            class="p-4 rounded-xl border overflow-x-auto"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
          >
            <div class="flex flex-nowrap items-center gap-2.5 py-1 min-w-max">
              <!-- START Pill -->
              <div
                class="px-3 py-1.5 rounded-full border text-[11px] font-mono font-semibold tracking-wider flex items-center gap-1.5 shrink-0"
                style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
              >
                <Flag class="w-3.5 h-3.5 text-blue-500" />
                {{ t('aiWorkflows.dagStartNode') }}
              </div>

              <template
                v-for="(node, idx) in selectedWorkflowGraph.nodes"
                :key="`${node.id}-${idx}`"
              >
                <ArrowRight class="w-4 h-4 shrink-0 opacity-60" style="color: var(--bf-text-muted);" />

                <!-- DAG Node Card -->
                <div
                  class="w-[196px] sm:w-[204px] max-w-full shrink-0 rounded-xl p-3 transition-all relative space-y-1.5"
                  :class="[
                    node.isApprovalGate ? 'border-2 border-dashed' : 'border',
                    resolveDagNodeState(node, idx, selectedWorkflowGraph.nodes, activeDagRun) === 'paused'
                      ? 'border-amber-500 bg-amber-500/10 shadow-md ring-2 ring-amber-500/35'
                      : resolveDagNodeState(node, idx, selectedWorkflowGraph.nodes, activeDagRun) === 'active'
                        ? 'border-blue-500 bg-blue-500/10 shadow-md ring-2 ring-blue-500/30'
                        : resolveDagNodeState(node, idx, selectedWorkflowGraph.nodes, activeDagRun) === 'failed'
                          ? 'border-rose-500 bg-rose-500/10 ring-2 ring-rose-500/30'
                          : resolveDagNodeState(node, idx, selectedWorkflowGraph.nodes, activeDagRun) === 'completed'
                            ? 'border-emerald-500/60 bg-emerald-500/5'
                            : node.isApprovalGate
                              ? 'border-amber-500/55 bg-amber-500/5'
                              : '',
                  ]"
                  :style="
                    resolveDagNodeState(node, idx, selectedWorkflowGraph.nodes, activeDagRun) === 'idle' &&
                    !node.isApprovalGate
                      ? 'background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);'
                      : ''
                  "
                >
                  <!-- Top Row: Index + Type Badge + Live State Pill -->
                  <div class="flex items-center justify-between gap-1.5">
                    <div class="flex items-center gap-1.5 min-w-0">
                      <span
                        class="w-5 h-5 rounded-md text-[10px] font-mono font-bold flex items-center justify-center shrink-0"
                        :class="
                          node.isApprovalGate
                            ? 'bg-amber-500/20 text-amber-700 dark:text-amber-300'
                            : 'bg-blue-500/15 text-blue-600 dark:text-blue-400'
                        "
                      >
                        {{ String(idx + 1).padStart(2, '0') }}
                      </span>
                      <component
                        :is="nodeTypeIcon(node)"
                        class="w-3.5 h-3.5 shrink-0"
                        :class="node.isApprovalGate ? 'text-amber-500' : 'text-blue-500'"
                      />
                      <span
                        class="font-mono text-[10px] font-semibold truncate"
                        style="color: var(--bf-text-muted);"
                      >
                        {{ node.type }}
                      </span>
                    </div>

                    <span
                      v-if="
                        resolveDagNodeState(node, idx, selectedWorkflowGraph.nodes, activeDagRun) === 'paused'
                      "
                      class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded text-[10px] font-semibold bg-amber-500 text-white shrink-0 animate-pulse"
                    >
                      <PauseCircle class="w-3 h-3" />
                      {{ t('aiWorkflows.dagPausedNodeTag') }}
                    </span>
                    <span
                      v-else-if="
                        resolveDagNodeState(node, idx, selectedWorkflowGraph.nodes, activeDagRun) === 'active'
                      "
                      class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded text-[10px] font-semibold bg-blue-600 text-white shrink-0 animate-pulse"
                    >
                      {{ t('aiWorkflows.dagActiveNodeTag') }}
                    </span>
                    <span
                      v-else-if="
                        resolveDagNodeState(node, idx, selectedWorkflowGraph.nodes, activeDagRun) === 'completed'
                      "
                      class="inline-flex items-center gap-0.5 text-[10px] font-semibold text-emerald-600 dark:text-emerald-400 shrink-0"
                    >
                      <CheckCircle2 class="w-3.5 h-3.5" />
                    </span>
                    <span
                      v-else-if="
                        resolveDagNodeState(node, idx, selectedWorkflowGraph.nodes, activeDagRun) === 'failed'
                      "
                      class="inline-flex items-center gap-0.5 text-[10px] font-semibold text-rose-500 shrink-0"
                    >
                      <XCircle class="w-3.5 h-3.5" />
                    </span>
                  </div>

                  <!-- Node Title & ID -->
                  <div class="space-y-0.5">
                    <div
                      class="text-xs font-semibold truncate"
                      :title="node.name"
                      style="color: var(--bf-text-primary);"
                    >
                      {{ node.name }}
                    </div>
                    <div class="font-mono text-[10px] truncate" style="color: var(--bf-text-muted);">
                      #{{ node.id }}
                    </div>
                  </div>

                  <!-- Approval Gate Highlight / Tool Pill / Description -->
                  <div v-if="node.isApprovalGate" class="pt-0.5">
                    <span
                      class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[10px] font-semibold bg-amber-500/15 text-amber-700 dark:text-amber-300 border border-amber-500/35"
                    >
                      <ShieldAlert class="w-3 h-3" />
                      {{ t('aiWorkflows.dagApprovalGateTag') }}
                    </span>
                  </div>

                  <div v-if="node.toolName" class="pt-0.5">
                    <span class="bf-mono-pill !text-[10px] max-w-full truncate">
                      <Wrench class="w-2.5 h-2.5 mr-1 shrink-0" />
                      {{ node.toolName }}
                    </span>
                  </div>

                  <p
                    v-if="node.description || node.prompt"
                    class="text-[11px] leading-snug line-clamp-2 m-0"
                    style="color: var(--bf-text-secondary);"
                  >
                    {{ node.description || node.prompt }}
                  </p>
                </div>
              </template>

              <ArrowRight class="w-4 h-4 shrink-0 opacity-60" style="color: var(--bf-text-muted);" />

              <!-- END Pill -->
              <div
                class="px-3 py-2 rounded-full border text-[11px] font-mono font-semibold tracking-wider flex items-center gap-1.5 shrink-0"
                :class="
                  (activeDagRun?.status || '').toUpperCase() === 'COMPLETED'
                    ? 'border-emerald-500/50 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400'
                    : ''
                "
                :style="
                  (activeDagRun?.status || '').toUpperCase() !== 'COMPLETED'
                    ? 'background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);'
                    : ''
                "
              >
                <CheckCircle2 class="w-3.5 h-3.5 text-emerald-500" />
                {{ t('aiWorkflows.dagEndNode') }}
              </div>
            </div>
          </div>

          <!-- Collapsible Raw nodesJson -->
          <div v-if="selectedWorkflow && showRawNodesJson" class="space-y-1.5">
            <div class="flex items-center justify-between">
              <span class="text-xs font-mono" style="color: var(--bf-text-muted);">nodesJson</span>
              <el-button
                size="small"
                text
                @click="copyText(prettyPrintJson(selectedWorkflow.nodesJson), 'raw-nodes-json')"
              >
                <Check v-if="copiedMarker === 'raw-nodes-json'" class="w-3 h-3 mr-1 text-emerald-500" />
                <Copy v-else class="w-3 h-3 mr-1" />
                {{ t('common.copy') }}
              </el-button>
            </div>
            <pre
              class="text-[11px] font-mono p-3 rounded-xl overflow-auto max-h-52 m-0 border"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
            >{{ prettyPrintJson(selectedWorkflow.nodesJson) }}</pre>
          </div>
        </div>
      </div>
    </section>

    <!-- ====================================================================== -->
    <!-- Split Section 2: Workflow Runs & Checkpoint Resume Console             -->
    <!-- ====================================================================== -->
    <section class="bf-card p-5 space-y-4">
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div class="flex items-center gap-2">
          <History class="w-4 h-4" style="color: var(--bf-accent);" />
          <h2 class="text-base font-semibold m-0">{{ t('aiWorkflows.runsTitle') }}</h2>
          <span class="bf-mono-pill !text-[11px]">{{ filteredRuns.length }}</span>
        </div>

        <div class="flex flex-wrap items-center gap-2.5">
          <el-radio-group v-model="runWorkflowScope" size="small">
            <el-radio-button value="ALL">{{ t('aiWorkflows.filterWorkflowAll') }}</el-radio-button>
            <el-radio-button value="SELECTED" :disabled="!selectedWorkflow">
              {{ t('aiWorkflows.filterWorkflowCurrent') }}
            </el-radio-button>
          </el-radio-group>

          <el-select
            v-model="runStatusFilter"
            size="small"
            clearable
            :placeholder="t('aiWorkflows.filterStatusAll')"
            class="!w-44"
          >
            <el-option
              v-for="st in WORKFLOW_RUN_STATUSES"
              :key="st"
              :label="runStatusLabel(st)"
              :value="st"
            />
          </el-select>

          <el-input
            v-model="runKeyword"
            size="small"
            clearable
            :placeholder="t('aiWorkflows.searchRunsPlaceholder')"
            class="!w-64"
          >
            <template #prefix>
              <Search class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
            </template>
          </el-input>

          <el-button size="small" :loading="runsLoading" @click="fetchRuns">
            <RefreshCw class="w-3.5 h-3.5 mr-1" />
            {{ t('common.refresh') }}
          </el-button>
        </div>
      </div>

      <el-table
        v-loading="runsLoading"
        :data="filteredRuns"
        row-key="runId"
        class="w-full"
        :empty-text="t('aiWorkflows.emptyRuns')"
      >
        <el-table-column :label="t('aiWorkflows.runId')" min-width="136">
          <template #default="{ row }">
            <div class="flex items-center gap-1">
              <button
                type="button"
                class="bf-mono-pill !text-[11px] max-w-[106px] truncate cursor-pointer hover:opacity-80"
                :title="row.runId"
                @click="highlightRunInDag(row)"
              >
                {{ row.runId }}
              </button>
              <el-button
                size="small"
                text
                circle
                :title="t('common.copy')"
                @click.stop="copyText(row.runId, `run-${row.runId}`)"
              >
                <Check v-if="copiedMarker === `run-${row.runId}`" class="w-3 h-3 text-emerald-500" />
                <Copy v-else class="w-3 h-3" />
              </el-button>
            </div>
          </template>
        </el-table-column>

        <el-table-column :label="t('aiWorkflows.workflowCode')" min-width="165" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="space-y-0.5 min-w-0">
              <span class="bf-mono-pill !text-[11px] max-w-full truncate">{{ row.workflowCode }}</span>
              <div
                v-if="row.engineName"
                class="text-[10px] font-mono whitespace-nowrap truncate"
                :title="row.engineName"
                style="color: var(--bf-text-muted);"
              >
                {{ formatEngineDisplay(row.engineName) }}
              </div>
            </div>
          </template>
        </el-table-column>

        <el-table-column :label="t('aiWorkflows.runStatus')" width="128">
          <template #default="{ row }">
            <el-tag :type="runStatusTagType(row.status)" size="small" effect="plain" round>
              <span class="inline-flex items-center gap-1 whitespace-nowrap">
                <CheckCircle2 v-if="(row.status || '').toUpperCase() === 'COMPLETED'" class="w-3 h-3" />
                <PauseCircle v-else-if="(row.status || '').toUpperCase() === 'PAUSED_CHECKPOINT'" class="w-3 h-3" />
                <XCircle v-else-if="(row.status || '').toUpperCase() === 'FAILED'" class="w-3 h-3" />
                <Clock v-else class="w-3 h-3" />
                {{ runStatusLabel(row.status) }}
              </span>
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column :label="t('aiWorkflows.currentNode')" min-width="142" show-overflow-tooltip>
          <template #default="{ row }">
            <span
              v-if="row.currentNodeId"
              class="bf-mono-pill !text-[11px]"
              :class="
                (row.status || '').toUpperCase() === 'PAUSED_CHECKPOINT'
                  ? '!border-amber-500/50 !text-amber-700 dark:!text-amber-300'
                  : ''
              "
            >
              {{ row.currentNodeId }}
            </span>
            <span v-else class="text-xs" style="color: var(--bf-text-muted);">-</span>
          </template>
        </el-table-column>

        <el-table-column :label="t('aiWorkflows.stepCount')" width="98" align="center">
          <template #default="{ row }">
            <span class="bf-mono-pill !text-[11px]">{{ row.stepCount }}</span>
          </template>
        </el-table-column>

        <el-table-column :label="t('aiWorkflows.outputSummary')" min-width="140">
          <template #default="{ row }">
            <el-tooltip
              v-if="row.outputSummary"
              :content="row.outputSummary"
              placement="top"
              :show-after="300"
            >
              <span
                class="text-xs line-clamp-2 leading-relaxed"
                style="color: var(--bf-text-secondary);"
              >
                {{ row.outputSummary }}
              </span>
            </el-tooltip>
            <span v-else class="text-xs" style="color: var(--bf-text-muted);">-</span>
          </template>
        </el-table-column>

        <el-table-column :label="t('aiWorkflows.startedAt')" width="156">
          <template #default="{ row }">
            <div class="font-mono text-[11px] space-y-0.5 whitespace-nowrap" style="color: var(--bf-text-muted);">
              <div>{{ formatDateTime(row.startedAt) }}</div>
              <div v-if="row.completedAt" class="text-emerald-600/80 dark:text-emerald-400/80">
                {{ formatDateTime(row.completedAt) }}
              </div>
            </div>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.actions')" width="195" fixed="right">
          <template #default="{ row }">
            <div class="flex items-center gap-x-2 gap-y-1 flex-wrap [&_.el-button+.el-button]:!ml-0">
              <el-button
                v-if="(row.status || '').toUpperCase() === 'PAUSED_CHECKPOINT'"
                type="warning"
                size="small"
                @click="openResumeDialog(row)"
              >
                <Play class="w-3.5 h-3.5 mr-1" />
                {{ t('aiWorkflows.resumeFromCheckpoint') }}
              </el-button>

              <el-button
                link
                type="primary"
                size="small"
                @click="openCheckpointDrawer(row)"
              >
                <History class="w-3.5 h-3.5 mr-1" />
                {{ t('aiWorkflows.inspectCheckpoints') }}
              </el-button>

              <el-button
                link
                size="small"
                @click="highlightRunInDag(row)"
              >
                <Eye class="w-3.5 h-3.5 mr-1" />
                {{ t('aiWorkflows.highlightInDag') }}
              </el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </section>

    <!-- ====================================================================== -->
    <!-- Dialog 1: Create / Edit Agent Graph Workflow Definition                -->
    <!-- ====================================================================== -->
    <el-dialog
      v-model="wfDialogVisible"
      :title="isEditWorkflow ? t('aiWorkflows.editWorkflow') : t('aiWorkflows.newWorkflow')"
      width="820px"
      top="4vh"
      append-to-body
      destroy-on-close
    >
      <div class="max-h-[68vh] overflow-y-auto pr-1">
        <el-form
          ref="wfFormRef"
          :model="wfForm"
          :rules="wfFormRules"
          label-position="top"
        >
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('aiWorkflows.workflowCodeLabel')" prop="workflowCode">
            <el-input
              v-model="wfForm.workflowCode"
              :disabled="isEditWorkflow"
              :placeholder="t('aiWorkflows.workflowCodePlaceholder')"
            />
          </el-form-item>

          <el-form-item :label="t('aiWorkflows.workflowNameLabel')" prop="workflowName">
            <el-input
              v-model="wfForm.workflowName"
              :placeholder="t('aiWorkflows.workflowNamePlaceholder')"
            />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-3 gap-4">
          <el-form-item :label="t('aiWorkflows.descriptionLabel')" prop="description" class="sm:col-span-2">
            <el-input
              v-model="wfForm.description"
              :placeholder="t('aiWorkflows.descriptionPlaceholder')"
            />
          </el-form-item>

          <div class="grid grid-cols-2 gap-3">
            <el-form-item :label="t('aiWorkflows.maxStepsLabel')" prop="maxSteps">
              <el-input-number v-model="wfForm.maxSteps" :min="1" :max="50" class="!w-full" />
            </el-form-item>

            <el-form-item :label="t('aiWorkflows.statusLabel')" prop="status">
              <el-select v-model="wfForm.status" class="w-full">
                <el-option
                  v-for="st in WORKFLOW_STATUSES"
                  :key="st"
                  :label="workflowStatusLabel(st)"
                  :value="st"
                />
              </el-select>
            </el-form-item>
          </div>
        </div>

        <el-form-item :label="t('aiWorkflows.nodesJsonLabel')" prop="nodesJson">
          <div class="w-full space-y-2">
            <div class="flex items-center justify-between gap-2 flex-wrap">
              <span class="text-xs" style="color: var(--bf-text-muted);">
                {{ t('aiWorkflows.nodesJsonHint') }}
              </span>
              <div class="flex items-center gap-1.5 flex-wrap">
                <el-button size="small" text @click="applyWorkflowTemplate('approval')">
                  {{ t('aiWorkflows.applyTemplateApproval') }}
                </el-button>
                <el-button size="small" text @click="applyWorkflowTemplate('tool')">
                  {{ t('aiWorkflows.applyTemplateTool') }}
                </el-button>
                <el-button size="small" text @click="formatWorkflowNodesJson">
                  {{ t('aiMcp.formatJson') }}
                </el-button>
              </div>
            </div>

            <!-- Interactive Visual SVG/CSS DAG Flow Preview Card -->
            <div
              class="p-3.5 rounded-xl border space-y-2.5"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
            >
              <div class="flex items-center justify-between gap-2 text-xs flex-wrap">
                <span class="font-semibold flex items-center gap-1.5" style="color: var(--bf-text-primary);">
                  <GitBranch class="w-3.5 h-3.5" style="color: var(--bf-accent);" />
                  {{ t('aiWorkflows.liveDagPreview') }}
                </span>
                <span
                  v-if="wfFormParsedGraph.valid"
                  class="text-emerald-600 dark:text-emerald-400 font-mono text-[11px]"
                >
                  {{ t('aiWorkflows.nodeCountBadge', { count: wfFormParsedGraph.nodes.length }) }}
                </span>
                <span v-else class="text-rose-500 text-[11px]">
                  {{ wfFormParsedGraph.error }}
                </span>
              </div>

              <div v-if="wfFormParsedGraph.valid && wfFormParsedGraph.nodes.length > 0" class="pb-1">
                <div class="flex flex-wrap items-center gap-y-2 gap-x-1 py-1">
                  <template v-for="(node, idx) in wfFormParsedGraph.nodes" :key="`${node.id}-${idx}`">
                    <!-- SVG Directed Conditional Edge -->
                    <div v-if="idx > 0" class="flex flex-col items-center px-0.5 shrink-0">
                      <span
                        class="text-[9px] font-mono mb-0.5"
                        style="color: var(--bf-text-muted);"
                      >
                        {{
                          wfFormParsedGraph.nodes[idx - 1]?.isApprovalGate
                            ? 'approved'
                            : 'next'
                        }}
                      </span>
                      <svg width="28" height="14" viewBox="0 0 28 14" class="overflow-visible">
                        <line
                          x1="0"
                          y1="7"
                          x2="20"
                          y2="7"
                          stroke="currentColor"
                          stroke-width="1.5"
                          :stroke-dasharray="wfFormParsedGraph.nodes[idx - 1]?.isApprovalGate ? '3 2' : undefined"
                          class="opacity-50"
                        />
                        <polygon points="19,3 27,7 19,11" fill="currentColor" class="opacity-65" />
                      </svg>
                    </div>

                    <!-- DAG Node Card -->
                    <div
                      class="px-2.5 py-2 rounded-xl text-xs min-w-[138px] max-w-[178px] space-y-1 shrink-0 shadow-xs"
                      :class="
                        node.isApprovalGate
                          ? 'border border-dashed border-amber-500/70 bg-amber-500/10 text-amber-800 dark:text-amber-200'
                          : !ALLOWED_NODE_TYPES.has(node.type)
                            ? 'border border-rose-500/70 bg-rose-500/10 text-rose-700 dark:text-rose-300'
                            : 'border'
                      "
                      :style="
                        !node.isApprovalGate && ALLOWED_NODE_TYPES.has(node.type)
                          ? 'background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);'
                          : ''
                      "
                    >
                      <div class="flex items-center justify-between gap-1.5">
                        <span class="font-mono text-[10px] opacity-65">#{{ idx + 1 }}</span>
                        <el-tag
                          size="small"
                          effect="plain"
                          :type="
                            node.isApprovalGate
                              ? 'warning'
                              : !ALLOWED_NODE_TYPES.has(node.type)
                                ? 'danger'
                                : node.type === 'GUARD_CHECK'
                                  ? 'success'
                                  : 'primary'
                          "
                          class="!text-[10px] !h-5 !px-1.5 font-mono"
                        >
                          {{ node.type }}
                        </el-tag>
                      </div>
                      <div class="font-semibold truncate flex items-center gap-1">
                        <component :is="nodeTypeIcon(node)" class="w-3.5 h-3.5 shrink-0" />
                        <span class="truncate">{{ node.name }}</span>
                      </div>
                      <div class="text-[10px] font-mono truncate opacity-75">
                        {{ node.toolName ? `tool: ${node.toolName}` : node.id }}
                      </div>
                    </div>
                  </template>
                </div>
              </div>
            </div>

            <el-input
              v-model="wfForm.nodesJson"
              type="textarea"
              :rows="7"
              class="font-mono text-xs"
            />
          </div>
        </el-form-item>
        </el-form>
      </div>

      <template #footer>
        <el-button @click="wfDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="wfSaving" @click="handleSaveWorkflow">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ====================================================================== -->
    <!-- Dialog 2: Launch Workflow Run                                          -->
    <!-- ====================================================================== -->
    <el-dialog
      v-model="launchDialogVisible"
      :title="t('aiWorkflows.launchDialogTitle')"
      width="580px"
      destroy-on-close
    >
      <div v-if="launchTargetWorkflow" class="space-y-4">
        <div
          class="p-3.5 rounded-xl border space-y-1.5"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
        >
          <div class="text-xs" style="color: var(--bf-text-muted);">
            {{ t('aiWorkflows.launchTargetWorkflow') }}
          </div>
          <div class="flex items-center gap-2 flex-wrap">
            <span class="font-semibold text-sm">{{ launchTargetWorkflow.workflowName }}</span>
            <span class="bf-mono-pill !text-[11px]">{{ launchTargetWorkflow.workflowCode }}</span>
            <span class="bf-mono-pill !text-[11px]">
              {{ t('aiWorkflows.nodeCountBadge', { count: workflowNodeStats(launchTargetWorkflow).total }) }}
            </span>
          </div>
        </div>

        <el-form label-position="top">
          <el-form-item :label="t('aiWorkflows.launchInputLabel')" required>
            <el-input
              v-model="launchForm.input"
              type="textarea"
              :rows="5"
              :placeholder="t('aiWorkflows.launchInputPlaceholder')"
            />
          </el-form-item>

          <el-form-item v-if="canWriteWorkflow" :label="t('aiWorkflows.launchAutoApproveLabel')">
            <div class="space-y-1.5">
              <el-switch v-model="launchForm.autoApprove" />
              <p class="text-xs m-0 leading-relaxed" style="color: var(--bf-text-muted);">
                {{ t('aiWorkflows.launchAutoApproveHint') }}
              </p>
            </div>
          </el-form-item>
        </el-form>
      </div>

      <template #footer>
        <el-button @click="launchDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button
          type="primary"
          :loading="launchSubmitting"
          :disabled="!launchForm.input.trim()"
          @click="handleLaunchRun"
        >
          <Play v-if="!launchSubmitting" class="w-3.5 h-3.5 mr-1.5" />
          {{ launchSubmitting ? t('aiWorkflows.launching') : t('aiWorkflows.launchSubmit') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ====================================================================== -->
    <!-- Dialog 3: One-Click Approve & Resume from Checkpoint                   -->
    <!-- ====================================================================== -->
    <el-dialog
      v-model="resumeDialogVisible"
      :title="t('aiWorkflows.resumeDialogTitle')"
      width="560px"
      destroy-on-close
    >
      <div v-if="resumeTargetRun" class="space-y-4">
        <div
          class="p-3.5 rounded-xl border border-amber-500/40 bg-amber-500/10 space-y-2 text-xs"
        >
          <div class="flex items-center justify-between gap-2 flex-wrap">
            <span class="font-semibold text-amber-800 dark:text-amber-300 flex items-center gap-1.5">
              <PauseCircle class="w-4 h-4" />
              {{ t('aiWorkflows.resumeRunMeta') }}
            </span>
            <span class="bf-mono-pill !text-[11px]">{{ resumeTargetRun.runId }}</span>
          </div>
          <div class="flex items-center gap-2 flex-wrap">
            <span class="bf-mono-pill !text-[11px]">{{ resumeTargetRun.workflowCode }}</span>
            <span v-if="resumeTargetRun.currentNodeId" class="bf-mono-pill !text-[11px]">
              {{ t('aiWorkflows.resumePausedNode') }}: {{ resumeTargetRun.currentNodeId }}
            </span>
          </div>
        </div>

        <el-form label-position="top">
          <el-form-item :label="t('aiWorkflows.resumeCommentLabel')">
            <div class="w-full space-y-2">
              <div class="flex flex-wrap gap-1.5">
                <button
                  type="button"
                  class="px-2.5 py-1 rounded-lg text-[11px] border cursor-pointer hover:border-amber-500/60"
                  style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                  @click="resumeForm.approvalComment = t('aiWorkflows.resumeCommentPresets.approved')"
                >
                  {{ t('aiWorkflows.resumeCommentPresets.approved') }}
                </button>
                <button
                  type="button"
                  class="px-2.5 py-1 rounded-lg text-[11px] border cursor-pointer hover:border-amber-500/60"
                  style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                  @click="resumeForm.approvalComment = t('aiWorkflows.resumeCommentPresets.approvedWithNote')"
                >
                  {{ t('aiWorkflows.resumeCommentPresets.approvedWithNote') }}
                </button>
              </div>
              <el-input
                v-model="resumeForm.approvalComment"
                type="textarea"
                :rows="3"
                :placeholder="t('aiWorkflows.resumeCommentPlaceholder')"
              />
            </div>
          </el-form-item>

          <el-form-item :label="t('aiWorkflows.resumeAdditionalInputLabel')">
            <el-input
              v-model="resumeForm.additionalInput"
              type="textarea"
              :rows="3"
              :placeholder="t('aiWorkflows.resumeAdditionalInputPlaceholder')"
            />
          </el-form-item>
        </el-form>
      </div>

      <template #footer>
        <el-button @click="resumeDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button
          type="danger"
          plain
          :loading="resumeSubmitting"
          @click="handleResumeRun(false)"
        >
          <XCircle v-if="!resumeSubmitting" class="w-3.5 h-3.5 mr-1.5" />
          {{ t('aiWorkflows.resumeReject') }}
        </el-button>
        <el-button
          type="warning"
          :loading="resumeSubmitting"
          @click="handleResumeRun(true)"
        >
          <Play v-if="!resumeSubmitting" class="w-3.5 h-3.5 mr-1.5" />
          {{ resumeSubmitting ? t('aiWorkflows.resuming') : t('aiWorkflows.resumeSubmit') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ====================================================================== -->
    <!-- Drawer: Checkpoint Timeline & State Snapshot Inspector                 -->
    <!-- ====================================================================== -->
    <el-drawer
      v-model="checkpointDrawerVisible"
      :title="t('aiWorkflows.checkpointDrawerTitle')"
      size="min(660px, 94vw)"
      append-to-body
      destroy-on-close
    >
      <div v-loading="checkpointLoading" class="space-y-4">
        <div
          class="p-3 rounded-xl border text-xs flex items-center justify-between gap-2 flex-wrap"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
        >
          <span class="inline-flex items-center gap-1.5">
            <Database class="w-3.5 h-3.5 text-emerald-500 shrink-0" />
            {{ t('aiWorkflows.checkpointDrawerSubtitle') }}
          </span>
          <el-button
            v-if="activeCheckpointRun"
            size="small"
            text
            :loading="checkpointLoading"
            @click="loadCheckpointDrawerData(activeCheckpointRun.runId)"
          >
            <RefreshCw class="w-3.5 h-3.5 mr-1" />
            {{ t('common.refresh') }}
          </el-button>
        </div>

        <!-- Run Summary Header -->
        <div
          v-if="activeCheckpointRun"
          class="p-4 rounded-xl border space-y-3"
          style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
        >
          <div class="flex items-start justify-between gap-2 flex-wrap">
            <div class="space-y-1">
              <div class="flex items-center gap-2 flex-wrap">
                <span class="font-mono text-sm font-semibold">{{ activeCheckpointRun.runId }}</span>
                <el-tag
                  :type="runStatusTagType(activeCheckpointRun.status)"
                  size="small"
                  effect="plain"
                  round
                >
                  {{ runStatusLabel(activeCheckpointRun.status) }}
                </el-tag>
              </div>
              <div class="flex items-center gap-2 flex-wrap text-xs">
                <span class="bf-mono-pill !text-[11px]">{{ activeCheckpointRun.workflowCode }}</span>
                <span v-if="activeCheckpointRun.currentNodeId" class="bf-mono-pill !text-[11px]">
                  {{ activeCheckpointRun.currentNodeId }}
                </span>
                <span class="font-mono text-[11px]" style="color: var(--bf-text-muted);">
                  {{ t('aiMcp.stepsUnit', { count: activeCheckpointRun.stepCount }) }}
                </span>
                <span v-if="activeCheckpointRun.engineName" class="bf-mono-pill !text-[10px]">
                  {{ activeCheckpointRun.engineName }}
                </span>
              </div>
            </div>

            <el-button
              v-if="(activeCheckpointRun.status || '').toUpperCase() === 'PAUSED_CHECKPOINT'"
              type="warning"
              size="small"
              @click="openResumeDialog(activeCheckpointRun)"
            >
              <Play class="w-3.5 h-3.5 mr-1" />
              {{ t('aiWorkflows.resumeFromCheckpoint') }}
            </el-button>
          </div>

          <!-- Mini Progress Pills in Drawer -->
          <div
            v-if="drawerParentGraph.valid && drawerParentGraph.nodes.length > 0"
            class="overflow-x-auto pt-1"
          >
            <div class="inline-flex items-center gap-1.5 min-w-max">
              <template v-for="(node, idx) in drawerParentGraph.nodes" :key="`${node.id}-${idx}`">
                <ArrowRight v-if="idx > 0" class="w-3 h-3 opacity-50 shrink-0" />
                <span
                  class="px-2 py-0.5 rounded-md text-[11px] font-mono border shrink-0"
                  :class="
                    resolveDagNodeState(node, idx, drawerParentGraph.nodes, activeCheckpointRun) === 'paused'
                      ? 'border-amber-500 bg-amber-500/15 text-amber-700 dark:text-amber-300 font-semibold'
                      : resolveDagNodeState(node, idx, drawerParentGraph.nodes, activeCheckpointRun) === 'completed'
                        ? 'border-emerald-500/40 bg-emerald-500/10 text-emerald-700 dark:text-emerald-300'
                        : resolveDagNodeState(node, idx, drawerParentGraph.nodes, activeCheckpointRun) === 'failed'
                          ? 'border-rose-500/40 bg-rose-500/10 text-rose-600 dark:text-rose-300'
                          : ''
                  "
                  :style="
                    resolveDagNodeState(node, idx, drawerParentGraph.nodes, activeCheckpointRun) === 'idle'
                      ? 'background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-muted);'
                      : ''
                  "
                >
                  {{ node.id }}
                </span>
              </template>
            </div>
          </div>

          <!-- Output Summary (Safe Markdown) -->
          <div v-if="activeCheckpointRun.outputSummary" class="space-y-1.5 pt-2 border-t" style="border-color: var(--bf-border-subtle);">
            <div class="text-xs font-semibold" style="color: var(--bf-text-secondary);">
              {{ t('aiWorkflows.checkpointOutputTitle') }}
            </div>
            <div
              class="p-3 rounded-xl border bf-markdown text-xs"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              v-html="renderSafeMarkdown(activeCheckpointRun.outputSummary)"
            />
          </div>

          <!-- Collapsible Run stateJson -->
          <div v-if="activeCheckpointRun.stateJson" class="space-y-1.5">
            <div class="flex items-center justify-between">
              <button
                type="button"
                class="text-xs font-medium inline-flex items-center gap-1 cursor-pointer"
                style="color: var(--bf-accent);"
                @click="showRunStateJson = !showRunStateJson"
              >
                <ChevronUp v-if="showRunStateJson" class="w-3.5 h-3.5" />
                <ChevronDown v-else class="w-3.5 h-3.5" />
                {{ t('aiWorkflows.checkpointLatestStateTitle') }}
              </button>
              <el-button
                v-if="showRunStateJson"
                size="small"
                text
                @click="copyText(prettyPrintJson(activeCheckpointRun.stateJson), 'run-state-json')"
              >
                <Copy class="w-3 h-3 mr-1" />
                {{ t('common.copy') }}
              </el-button>
            </div>
            <pre
              v-if="showRunStateJson"
              class="text-[11px] font-mono p-3 rounded-xl overflow-auto max-h-52 m-0 border"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
            >{{ prettyPrintJson(activeCheckpointRun.stateJson) }}</pre>
          </div>
        </div>

        <!-- Persisted Checkpoint Snapshots Timeline -->
        <div class="space-y-3">
          <div class="flex items-center justify-between gap-2">
            <span class="text-sm font-semibold flex items-center gap-1.5">
              <History class="w-4 h-4" style="color: var(--bf-accent);" />
              {{ t('aiWorkflows.checkpointTimelineTitle') }}
            </span>
            <span class="bf-mono-pill !text-[11px]">
              {{ t('aiWorkflows.checkpointCountBadge', { count: sortedCheckpoints.length }) }}
            </span>
          </div>

          <div
            v-if="sortedCheckpoints.length === 0 && !checkpointLoading"
            class="p-8 rounded-xl border border-dashed text-center text-xs"
            style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
          >
            {{ t('aiWorkflows.checkpointEmpty') }}
          </div>

          <ol
            v-else
            class="relative border-l-2 ml-3 pl-5 space-y-4 list-none"
            style="border-color: var(--bf-border-subtle);"
          >
            <li
              v-for="cp in sortedCheckpoints"
              :key="cp.id"
              class="relative"
            >
              <span
                class="absolute -left-[27px] top-1.5 w-3 h-3 rounded-full border-2"
                :class="
                  activeCheckpointRun?.currentNodeId === cp.nodeId &&
                  (activeCheckpointRun?.status || '').toUpperCase() === 'PAUSED_CHECKPOINT'
                    ? 'bg-amber-500 border-amber-200 dark:border-amber-900'
                    : 'bg-blue-500 border-blue-200 dark:border-blue-900'
                "
              />

              <div
                class="p-3.5 rounded-xl border space-y-2.5"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div class="flex items-center justify-between gap-2 flex-wrap">
                  <div class="flex items-center gap-2 flex-wrap">
                    <span class="bf-mono-pill !text-[11px] font-semibold">
                      {{ t('aiWorkflows.checkpointSeqBadge', { seq: cp.checkpointSeq }) }}
                    </span>
                    <span class="font-mono text-xs font-semibold" style="color: var(--bf-text-primary);">
                      {{ cp.nodeId }}
                    </span>
                  </div>

                  <span class="font-mono text-[11px]" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(cp.createdAt) }}
                  </span>
                </div>

                <!-- Resume Token Pill -->
                <div v-if="cp.resumeToken" class="flex items-center gap-2 flex-wrap text-xs">
                  <span class="text-[11px]" style="color: var(--bf-text-muted);">
                    {{ t('aiWorkflows.checkpointResumeToken') }}:
                  </span>
                  <button
                    type="button"
                    class="bf-mono-pill !text-[10px] max-w-[260px] truncate cursor-pointer hover:opacity-80"
                    :title="cp.resumeToken"
                    @click="copyText(cp.resumeToken, `token-${cp.id}`)"
                  >
                    <KeyRound class="w-3 h-3 mr-1 shrink-0 opacity-70" />
                    {{ cp.resumeToken }}
                  </button>
                </div>

                <!-- stateSnapshotJson Inspector -->
                <div class="space-y-1.5">
                  <div class="flex items-center justify-between gap-2">
                    <button
                      type="button"
                      class="text-xs font-medium inline-flex items-center gap-1 cursor-pointer"
                      style="color: var(--bf-accent);"
                      @click="toggleCheckpointSnapshot(cp.id)"
                    >
                      <ChevronUp v-if="expandedCheckpointIds.has(String(cp.id))" class="w-3.5 h-3.5" />
                      <ChevronDown v-else class="w-3.5 h-3.5" />
                      {{ t('aiWorkflows.checkpointSnapshotLabel') }}
                    </button>

                    <el-button
                      v-if="cp.stateSnapshotJson"
                      size="small"
                      text
                      @click="copyText(prettyPrintJson(cp.stateSnapshotJson), `snap-${cp.id}`)"
                    >
                      <Check v-if="copiedMarker === `snap-${cp.id}`" class="w-3 h-3 mr-1 text-emerald-500" />
                      <Copy v-else class="w-3 h-3 mr-1" />
                      {{ t('common.copy') }}
                    </el-button>
                  </div>

                  <pre
                    v-if="expandedCheckpointIds.has(String(cp.id))"
                    class="text-[11px] font-mono p-3 rounded-lg overflow-auto max-h-64 m-0 border whitespace-pre-wrap break-all"
                    style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-primary);"
                  >{{ prettyPrintJson(cp.stateSnapshotJson) || '{}' }}</pre>
                </div>
              </div>
            </li>
          </ol>
        </div>
      </div>
    </el-drawer>
  </div>
</template>
