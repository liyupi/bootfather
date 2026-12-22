<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  ArrowRightLeft,
  Bot,
  CheckCircle2,
  CheckSquare,
  Clock,
  GitBranch,
  ListChecks,
  Pencil,
  Play,
  Plus,
  RefreshCw,
  RotateCcw,
  Search,
  ShieldAlert,
  Trash2,
  Undo2,
  UserCheck,
  XCircle,
} from '@lucide/vue';
import { pluginsApi } from '@/api/plugins';
import { useAuthStore } from '@/stores/auth';
import {
  APPROVAL_MODES,
  isAiHitlInstance,
  parseApprovalNodes,
  prettyFormatJson,
  type ApprovalNodeSpec,
  type WorkflowDefinition,
  type WorkflowDefinitionPayload,
  type WorkflowInstance,
  type WorkflowTask,
} from '@/types/plugins';
import { formatDateTime } from '@/utils/format';

defineOptions({ name: 'ApprovalWorkflowView' });

type WorkflowTab = 'instances' | 'definitions';
type InstanceViewScope = 'MY_PENDING' | 'MINE_INITIATED' | 'ALL';
type TaskActionKind = 'approve' | 'reject' | 'transfer' | 'return';

const { t, te } = useI18n();
const authStore = useAuthStore();

const activeTab = ref<WorkflowTab>('instances');
const instanceViewScope = ref<InstanceViewScope>('ALL');
const defsLoading = ref(false);
const instancesLoading = ref(false);
const myTasksLoading = ref(false);
const withdrawingId = ref<number | null>(null);
const definitions = ref<WorkflowDefinition[]>([]);
const instances = ref<WorkflowInstance[]>([]);
// 缓存全量审批实例元数据，确保从“我发起的”切到“待我审批”时仍能正确回显审批标题
const allInstancesCache = ref<WorkflowInstance[]>([]);
const myPendingTasks = ref<WorkflowTask[]>([]);

const instanceKeyword = ref('');
const instanceStatusFilter = ref('');
const hitlOnlyFilter = ref(false);
const defKeyword = ref('');

const runningInstanceCount = computed(
  () =>
    instances.value.filter((i) => {
      const st = (i.status || '').toUpperCase();
      return st === 'PENDING' || st === 'RUNNING';
    }).length,
);

const aiHitlCount = computed(() => instances.value.filter((i) => isAiHitlInstance(i)).length);

const completedInstanceCount = computed(
  () =>
    instances.value.filter((i) => {
      const st = (i.status || '').toUpperCase();
      return st === 'APPROVED' || st === 'REJECTED' || st === 'WITHDRAWN' || st === 'CANCELLED';
    }).length,
);

const filteredInstances = computed(() => {
  const kw = instanceKeyword.value.trim().toLowerCase();
  return instances.value.filter((item) => {
    if (hitlOnlyFilter.value && !isAiHitlInstance(item)) {
      return false;
    }
    if (
      instanceStatusFilter.value &&
      (item.status || '').toUpperCase() !== instanceStatusFilter.value
    ) {
      return false;
    }
    if (!kw) return true;
    return (
      item.title.toLowerCase().includes(kw) ||
      item.processCode.toLowerCase().includes(kw) ||
      (item.processName || '').toLowerCase().includes(kw) ||
      (item.businessKey || '').toLowerCase().includes(kw) ||
      (item.applicantName || item.initiatorName || item.initiator || '').toLowerCase().includes(kw)
    );
  });
});

const filteredMyPendingTasks = computed(() => {
  const kw = instanceKeyword.value.trim().toLowerCase();
  if (!kw) return myPendingTasks.value;
  return myPendingTasks.value.filter(
    (task) =>
      (task.nodeName || '').toLowerCase().includes(kw) ||
      (task.assigneeName || task.assignee || '').toLowerCase().includes(kw) ||
      String(task.instanceId).includes(kw),
  );
});

const instanceMap = computed(() => {
  const map = new Map<number, WorkflowInstance>();
  for (const item of allInstancesCache.value) {
    map.set(item.id, item);
  }
  for (const item of instances.value) {
    map.set(item.id, item);
  }
  return map;
});

function canActOnTask(task: WorkflowTask): boolean {
  if (!isTaskPending(task)) return false;
  if (authStore.roles.includes('SUPER_ADMIN')) return true;
  const currentUserId = authStore.subject?.userId;
  if (currentUserId !== undefined && task.assigneeId != null) {
    return String(task.assigneeId) === String(currentUserId);
  }
  const currentUsername = authStore.subject?.username;
  return Boolean(
    currentUsername &&
      (task.assignee === currentUsername || task.assigneeName === currentUsername),
  );
}

function canWithdrawInstance(row: WorkflowInstance): boolean {
  const st = (row.status || '').toUpperCase();
  if (st !== 'PENDING' && st !== 'RUNNING') return false;
  const currentUserId = authStore.subject?.userId;
  const currentUsername = authStore.subject?.username;
  if (
    currentUserId !== undefined &&
    row.applicantId != null &&
    String(row.applicantId) === String(currentUserId)
  ) {
    return true;
  }
  if (
    currentUsername &&
    (row.applicantName === currentUsername ||
      row.initiatorName === currentUsername ||
      row.initiator === currentUsername)
  ) {
    return true;
  }
  return authStore.roles.includes('SUPER_ADMIN');
}

const filteredDefinitions = computed(() => {
  const kw = defKeyword.value.trim().toLowerCase();
  if (!kw) return definitions.value;
  return definitions.value.filter(
    (d) =>
      d.processCode.toLowerCase().includes(kw) ||
      d.processName.toLowerCase().includes(kw) ||
      (d.category || '').toLowerCase().includes(kw) ||
      (d.description || '').toLowerCase().includes(kw),
  );
});

function modeLabel(mode?: string | null, short = false): string {
  const upper = (mode || '').toUpperCase();
  const key = short ? `pluginWorkflow.modes.${upper}_SHORT` : `pluginWorkflow.modes.${upper}`;
  return upper && te(key) ? t(key) : mode || '-';
}

function statusLabel(status?: string | null): string {
  const upper = (status || '').toUpperCase();
  const key = `pluginWorkflow.statuses.${upper}`;
  return upper && te(key) ? t(key) : status || '-';
}

function statusTagType(status?: string | null): 'success' | 'warning' | 'danger' | 'info' {
  switch ((status || '').toUpperCase()) {
    case 'APPROVED':
      return 'success';
    case 'PENDING':
    case 'RUNNING':
      return 'warning';
    case 'REJECTED':
      return 'danger';
    case 'TRANSFERRED':
    case 'RETURNED':
    case 'WITHDRAWN':
    case 'CANCELLED':
    default:
      return 'info';
  }
}

async function fetchDefinitions(): Promise<void> {
  defsLoading.value = true;
  try {
    const list = await pluginsApi.listWorkflowDefinitions();
    definitions.value = Array.isArray(list) ? list : [];
  } finally {
    defsLoading.value = false;
  }
}

let instancesSeq = 0;

async function fetchInstances(): Promise<void> {
  const seq = ++instancesSeq;
  instancesLoading.value = true;
  try {
    const mineOnly = instanceViewScope.value === 'MINE_INITIATED';
    const list = await pluginsApi.listWorkflowInstances(mineOnly ? { mineOnly: true } : undefined);
    if (seq !== instancesSeq) return;
    const normalized = Array.isArray(list) ? list : [];
    instances.value = normalized;
    if (!mineOnly) {
      allInstancesCache.value = normalized;
    }
  } finally {
    if (seq === instancesSeq) {
      instancesLoading.value = false;
    }
  }
}

async function ensureInstanceMapPopulated(): Promise<void> {
  const hasMissing = myPendingTasks.value.some((task) => !instanceMap.value.has(task.instanceId));
  if (!hasMissing && allInstancesCache.value.length > 0) {
    return;
  }
  try {
    const all = await pluginsApi.listWorkflowInstances();
    if (Array.isArray(all)) {
      allInstancesCache.value = all;
    }
  } catch {
    // 静默降级为展示实例编号
  }
}

async function fetchMyPendingTasks(): Promise<void> {
  myTasksLoading.value = true;
  try {
    const list = await pluginsApi.listMyWorkflowTasks('PENDING');
    myPendingTasks.value = Array.isArray(list) ? list : [];
  } catch {
    myPendingTasks.value = [];
  } finally {
    myTasksLoading.value = false;
  }
}

async function handleScopeChange(): Promise<void> {
  if (instanceViewScope.value === 'MY_PENDING') {
    await fetchMyPendingTasks();
    await ensureInstanceMapPopulated();
  } else {
    await fetchInstances();
  }
}

async function handleWithdrawInstance(row: WorkflowInstance): Promise<void> {
  if (withdrawingId.value !== null) return;
  withdrawingId.value = row.id;
  try {
    await pluginsApi.withdrawWorkflowInstance(row.id);
    ElMessage.success(t('pluginWorkflow.withdrawSuccess'));
    await Promise.all([fetchInstances(), fetchMyPendingTasks()]);
  } finally {
    withdrawingId.value = null;
  }
}

async function openInstanceById(instanceId: number): Promise<void> {
  const existing = instanceMap.value.get(instanceId);
  if (existing) {
    await openTasksDrawer(existing);
    return;
  }
  const all = await pluginsApi.listWorkflowInstances();
  const matched = all.find((item) => item.id === instanceId);
  if (matched) {
    await openTasksDrawer(matched);
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([fetchDefinitions(), fetchInstances(), fetchMyPendingTasks()]);
}

// ============================================================================
// Process Definition CRUD Dialog (with Visual Node Builder <-> nodesJson sync)
// ============================================================================
interface EditableNodeRow {
  nodeName: string;
  assigneesText: string;
  approvalMode: string;
}

const defDialogVisible = ref(false);
const editingDefId = ref<number | null>(null);
const defSaving = ref(false);
const defFormRef = ref<FormInstance>();

const defForm = reactive<{
  processCode: string;
  processName: string;
  category: string;
  approvalMode: string;
  description: string;
  enabled: boolean;
  nodesJson: string;
}>({
  processCode: '',
  processName: '',
  category: 'AI_GOVERNANCE',
  approvalMode: 'OR_SIGN',
  description: '',
  enabled: true,
  nodesJson: '[]',
});

const editableNodes = ref<EditableNodeRow[]>([]);
const rawJsonDirty = ref(false);

const isEditDef = computed(() => editingDefId.value !== null);

const defFormRules = computed<FormRules>(() => ({
  processCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  processName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  approvalMode: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
}));

function syncNodesToJson(): void {
  const specs: ApprovalNodeSpec[] = editableNodes.value.map((n, idx) => ({
    nodeName: n.nodeName.trim() || t('pluginWorkflow.defDialog.stepDefaultName', { index: idx + 1 }),
    assignees: n.assigneesText
      .split(/[,，\s]+/)
      .map((s) => s.trim())
      .filter(Boolean),
    approvalMode: n.approvalMode || defForm.approvalMode || 'OR_SIGN',
  }));
  defForm.nodesJson = JSON.stringify(specs, null, 2);
  rawJsonDirty.value = false;
}

function validateAndParseRawNodesJson(raw: string): ApprovalNodeSpec[] | null {
  const trimmed = raw.trim();
  if (!trimmed) {
    return null;
  }
  let parsed: unknown;
  try {
    parsed = JSON.parse(trimmed);
  } catch {
    return null;
  }
  const hasArray =
    Array.isArray(parsed) ||
    (Boolean(parsed) &&
      typeof parsed === 'object' &&
      Array.isArray((parsed as { nodes?: unknown }).nodes));
  if (!hasArray) {
    return null;
  }
  const nodes = parseApprovalNodes(trimmed);
  return nodes.length > 0 ? nodes : null;
}

function applyJsonToNodes(): void {
  const parsed = validateAndParseRawNodesJson(defForm.nodesJson);
  if (!parsed) {
    ElMessage.warning(t('pluginWorkflow.defDialog.invalidNodesJson'));
    return;
  }
  editableNodes.value = parsed.map((item) => ({
    nodeName: item.nodeName,
    assigneesText: item.assignees.join(', '),
    approvalMode: item.approvalMode || 'OR_SIGN',
  }));
  rawJsonDirty.value = false;
}

function addApprovalNode(): void {
  editableNodes.value.push({
    nodeName: t('pluginWorkflow.defDialog.stepDefaultName', {
      index: editableNodes.value.length + 1,
    }),
    assigneesText: 'admin',
    approvalMode: defForm.approvalMode || 'OR_SIGN',
  });
  syncNodesToJson();
}

function removeApprovalNode(index: number): void {
  editableNodes.value.splice(index, 1);
  syncNodesToJson();
}

function openCreateDefDialog(): void {
  editingDefId.value = null;
  defForm.processCode = '';
  defForm.processName = '';
  defForm.category = 'AI_GOVERNANCE';
  defForm.approvalMode = 'OR_SIGN';
  defForm.description = '';
  defForm.enabled = true;
  editableNodes.value = [
    {
      nodeName: t('pluginWorkflow.defDialog.defaultNodeFirst'),
      assigneesText: 'eng_lead',
      approvalMode: 'OR_SIGN',
    },
    {
      nodeName: t('pluginWorkflow.defDialog.defaultNodeFinal'),
      assigneesText: 'admin',
      approvalMode: 'AND_SIGN',
    },
  ];
  syncNodesToJson();
  defDialogVisible.value = true;
}

function openEditDefDialog(row: WorkflowDefinition): void {
  editingDefId.value = row.id;
  defForm.processCode = row.processCode;
  defForm.processName = row.processName;
  defForm.category = row.category || 'GENERAL';
  defForm.approvalMode = row.approvalMode || 'OR_SIGN';
  defForm.description = row.description || '';
  defForm.enabled = row.enabled !== false && (row.status || '').toUpperCase() !== 'DISABLED';
  defForm.nodesJson = row.nodesJson || '[]';
  const parsed = parseApprovalNodes(row.nodesJson);
  editableNodes.value =
    parsed.length > 0
      ? parsed.map((n) => ({
          nodeName: n.nodeName,
          assigneesText: n.assignees.join(', '),
          approvalMode: n.approvalMode || defForm.approvalMode,
        }))
      : [
          {
            nodeName: t('pluginWorkflow.defDialog.defaultNodeFallback'),
            assigneesText: 'admin',
            approvalMode: defForm.approvalMode,
          },
        ];
  rawJsonDirty.value = false;
  defDialogVisible.value = true;
}

async function handleSaveDef(): Promise<void> {
  if (!defFormRef.value || defSaving.value) return;
  const valid = await defFormRef.value.validate().catch(() => false);
  if (!valid) return;

  // 若用户直接编辑了原始 nodesJson，校验其合法性并保留原文，避免被可视化节点状态覆盖
  if (rawJsonDirty.value) {
    const parsedRaw = validateAndParseRawNodesJson(defForm.nodesJson);
    if (!parsedRaw) {
      ElMessage.warning(t('pluginWorkflow.defDialog.invalidNodesJson'));
      return;
    }
  } else {
    syncNodesToJson();
  }
  defSaving.value = true;
  try {
    const payload: WorkflowDefinitionPayload = {
      processCode: defForm.processCode.trim(),
      processName: defForm.processName.trim(),
      category: defForm.category.trim() || undefined,
      approvalMode: defForm.approvalMode,
      nodesJson: defForm.nodesJson,
      description: defForm.description.trim() || undefined,
      enabled: defForm.enabled,
      status: defForm.enabled ? 'ACTIVE' : 'DISABLED',
    };

    if (isEditDef.value && editingDefId.value !== null) {
      await pluginsApi.updateWorkflowDefinition(editingDefId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await pluginsApi.createWorkflowDefinition(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    defDialogVisible.value = false;
    await fetchDefinitions();
  } finally {
    defSaving.value = false;
  }
}

async function handleDeleteDef(row: WorkflowDefinition): Promise<void> {
  await pluginsApi.deleteWorkflowDefinition(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchDefinitions();
}

// ============================================================================
// Launch Approval Instance Modal
// ============================================================================
const launchDialogVisible = ref(false);
const launching = ref(false);
const launchFormRef = ref<FormInstance>();

const launchForm = reactive<{
  definitionId: number | undefined;
  processCode: string;
  title: string;
  sourceType: string;
  payloadJson: string;
}>({
  definitionId: undefined,
  processCode: '',
  title: '',
  sourceType: 'MANUAL',
  payloadJson: '{}',
});

const launchFormRules = computed<FormRules>(() => ({
  processCode: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
  title: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

function openLaunchDialog(presetDef?: WorkflowDefinition): void {
  const target = presetDef ?? definitions.value[0];
  launchForm.definitionId = target?.id;
  launchForm.processCode = target?.processCode || '';
  launchForm.title = '';
  launchForm.sourceType = 'MANUAL';
  launchForm.payloadJson = '{}';
  launchDialogVisible.value = true;
}

function handleLaunchDefSelect(code: string): void {
  const match = definitions.value.find((d) => d.processCode === code);
  launchForm.definitionId = match?.id;
}

async function handleLaunchInstance(): Promise<void> {
  if (!launchFormRef.value || launching.value) return;
  const valid = await launchFormRef.value.validate().catch(() => false);
  if (!valid) return;

  launching.value = true;
  try {
    await pluginsApi.launchWorkflowInstance({
      definitionId: launchForm.definitionId,
      processCode: launchForm.processCode,
      title: launchForm.title.trim(),
      sourceType: 'MANUAL',
      payloadJson: launchForm.payloadJson.trim() || undefined,
    });
    ElMessage.success(t('pluginWorkflow.launchDialog.launchSuccess'));
    launchDialogVisible.value = false;
    activeTab.value = 'instances';
    await Promise.all([fetchInstances(), fetchMyPendingTasks()]);
  } finally {
    launching.value = false;
  }
}

// ============================================================================
// Instances & Tasks Drawer + Approve / Reject / Transfer / Return
// ============================================================================
const tasksDrawerVisible = ref(false);
const activeInstance = ref<WorkflowInstance | null>(null);
const tasksLoading = ref(false);
const tasks = ref<WorkflowTask[]>([]);

async function openTasksDrawer(instance: WorkflowInstance): Promise<void> {
  activeInstance.value = instance;
  tasks.value = [];
  tasksDrawerVisible.value = true;
  await fetchActiveTasks();
}

let activeTasksSeq = 0;

async function fetchActiveTasks(): Promise<void> {
  if (!activeInstance.value) return;
  const seq = ++activeTasksSeq;
  const instanceId = activeInstance.value.id;
  tasksLoading.value = true;
  try {
    const list = await pluginsApi.listWorkflowInstanceTasks(instanceId);
    if (seq !== activeTasksSeq) return;
    tasks.value = Array.isArray(list) ? list : [];
  } finally {
    if (seq === activeTasksSeq) {
      tasksLoading.value = false;
    }
  }
}

function isTaskPending(task: WorkflowTask): boolean {
  return (task.status || '').toUpperCase() === 'PENDING';
}

const actionDialogVisible = ref(false);
const actionSubmitting = ref(false);
const actionKind = ref<TaskActionKind>('approve');
const actionTask = ref<WorkflowTask | null>(null);
const actionForm = reactive({
  comment: '',
  targetAssignee: '',
});

const actionDialogTitle = computed(() => {
  switch (actionKind.value) {
    case 'approve':
      return t('pluginWorkflow.tasksDrawer.actionDialogApprove');
    case 'reject':
      return t('pluginWorkflow.tasksDrawer.actionDialogReject');
    case 'transfer':
      return t('pluginWorkflow.tasksDrawer.actionDialogTransfer');
    case 'return':
      return t('pluginWorkflow.tasksDrawer.actionDialogReturn');
  }
});

function openTaskActionDialog(task: WorkflowTask, kind: TaskActionKind): void {
  actionTask.value = task;
  actionKind.value = kind;
  actionForm.comment = '';
  actionForm.targetAssignee = '';
  actionDialogVisible.value = true;
}

async function handleExecuteTaskAction(): Promise<void> {
  if (!actionTask.value || actionSubmitting.value) return;
  if (actionKind.value === 'transfer' && !actionForm.targetAssignee.trim()) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }

  actionSubmitting.value = true;
  try {
    const taskId = actionTask.value.id;
    const comment = actionForm.comment.trim() || undefined;
    if (actionKind.value === 'approve') {
      await pluginsApi.approveWorkflowTask(taskId, { comment });
    } else if (actionKind.value === 'reject') {
      await pluginsApi.rejectWorkflowTask(taskId, { comment });
    } else if (actionKind.value === 'transfer') {
      const target = actionForm.targetAssignee.trim();
      await pluginsApi.transferWorkflowTask(taskId, {
        comment,
        targetAssignee: target,
        transferTo: target,
      });
    } else {
      await pluginsApi.returnWorkflowTask(taskId, {
        comment,
      });
    }

    ElMessage.success(t('pluginWorkflow.tasksDrawer.actionSuccess'));
    actionDialogVisible.value = false;
    await Promise.all([fetchActiveTasks(), fetchInstances(), fetchMyPendingTasks()]);
    if (activeInstance.value) {
      const refreshed = instances.value.find((i) => i.id === activeInstance.value?.id);
      if (refreshed) {
        activeInstance.value = refreshed;
      }
    }
  } finally {
    actionSubmitting.value = false;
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
            <CheckSquare class="w-5 h-5" />
          </div>
          <h1 class="text-xl font-semibold tracking-tight">{{ t('pluginWorkflow.title') }}</h1>
        </div>
        <p class="text-sm mt-1.5" style="color: var(--bf-text-secondary);">
          {{ t('pluginWorkflow.subtitle') }}
        </p>
      </div>

      <div class="flex items-center gap-2 flex-wrap">
        <el-button :loading="defsLoading || instancesLoading" @click="refreshAll">
          <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
          {{ t('common.refresh') }}
        </el-button>

        <el-button
          v-permission="'plugin:workflow:read'"
          type="primary"
          @click="openLaunchDialog()"
        >
          <Play class="w-4 h-4 mr-1" />
          {{ t('pluginWorkflow.launchApproval') }}
        </el-button>
      </div>
    </section>

    <!-- KPI Strip -->
    <section class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginWorkflow.kpiDefinitions') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ definitions.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginWorkflow.kpiDefinitionsSub') }}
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
            {{ t('pluginWorkflow.kpiInstances') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ instances.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginWorkflow.kpiInstancesSub', { running: runningInstanceCount }) }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-violet-500/10 text-violet-600 dark:text-violet-400"
        >
          <ListChecks class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginWorkflow.kpiAiHitl') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight text-amber-600 dark:text-amber-400">
            {{ aiHitlCount }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginWorkflow.kpiAiHitlSub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-amber-500/10 text-amber-600 dark:text-amber-400"
        >
          <Bot class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginWorkflow.kpiCompleted') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ completedInstanceCount }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginWorkflow.kpiCompletedSub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400"
        >
          <CheckCircle2 class="w-4 h-4" />
        </div>
      </div>
    </section>

    <!-- Main 2-Tab Card -->
    <section class="bf-card p-5">
      <el-tabs v-model="activeTab">
        <!-- Tab 1: Approval Instances & Tasks -->
        <el-tab-pane :label="t('pluginWorkflow.tabInstances')" name="instances">
          <div class="space-y-4 pt-2">
            <!-- Scope Sub-Tabs: My Pending / Initiated by Me / All Instances -->
            <div class="flex flex-wrap items-center justify-between gap-3">
              <el-radio-group v-model="instanceViewScope" size="default" @change="handleScopeChange">
                <el-radio-button value="MY_PENDING">
                  <span class="inline-flex items-center gap-1.5">
                    <span>{{ t('pluginWorkflow.scopes.myPending') }}</span>
                    <span
                      v-if="myPendingTasks.length > 0"
                      class="px-1.5 py-0.2 rounded-full text-[10px] font-mono bg-amber-500 text-white"
                    >
                      {{ myPendingTasks.length }}
                    </span>
                  </span>
                </el-radio-button>
                <el-radio-button value="MINE_INITIATED">
                  {{ t('pluginWorkflow.scopes.mineInitiated') }}
                </el-radio-button>
                <el-radio-button value="ALL">
                  {{ t('pluginWorkflow.scopes.allInstances') }}
                </el-radio-button>
              </el-radio-group>

              <div class="flex flex-wrap items-center gap-2.5">
                <el-input
                  v-model="instanceKeyword"
                  :placeholder="t('pluginWorkflow.searchInstancesPlaceholder')"
                  clearable
                  class="!w-72"
                >
                  <template #prefix>
                    <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                  </template>
                </el-input>

                <template v-if="instanceViewScope !== 'MY_PENDING'">
                  <el-select
                    v-model="instanceStatusFilter"
                    clearable
                    :placeholder="t('pluginWorkflow.filterStatusAll')"
                    class="!w-36"
                  >
                    <el-option :label="statusLabel('PENDING')" value="PENDING" />
                    <el-option :label="statusLabel('RUNNING')" value="RUNNING" />
                    <el-option :label="statusLabel('APPROVED')" value="APPROVED" />
                    <el-option :label="statusLabel('REJECTED')" value="REJECTED" />
                    <el-option :label="statusLabel('RETURNED')" value="RETURNED" />
                    <el-option :label="statusLabel('WITHDRAWN')" value="WITHDRAWN" />
                  </el-select>

                  <el-checkbox v-model="hitlOnlyFilter" border size="default">
                    <span class="inline-flex items-center gap-1.5">
                      <Bot class="w-3.5 h-3.5 text-amber-500" />
                      {{ t('pluginWorkflow.filterHitlOnly') }}
                    </span>
                  </el-checkbox>
                </template>
              </div>
            </div>

            <!-- My Pending Tasks Direct Inbox Table -->
            <el-table
              v-if="instanceViewScope === 'MY_PENDING'"
              v-loading="myTasksLoading"
              :data="filteredMyPendingTasks"
              row-key="id"
              class="w-full"
              :empty-text="t('pluginWorkflow.emptyMyPendingTasks')"
            >
              <el-table-column :label="t('pluginWorkflow.instanceTitle')" min-width="220">
                <template #default="{ row }">
                  <div class="space-y-1">
                    <div class="font-medium text-sm">
                      {{ instanceMap.get(row.instanceId)?.title || `#${row.instanceId}` }}
                    </div>
                    <div class="flex items-center gap-1.5">
                      <span class="bf-mono-pill">#{{ row.stepOrder ?? row.id }}</span>
                      <span class="text-xs" style="color: var(--bf-text-secondary);">
                        {{ row.nodeName || '-' }}
                      </span>
                    </div>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginWorkflow.tasksDrawer.assigneeLabel')" width="140">
                <template #default="{ row }">
                  <span class="text-xs font-medium">{{ row.assigneeName || row.assignee || '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.status')" width="110" align="center">
                <template #default="{ row }">
                  <el-tag :type="statusTagType(row.status)" size="small" effect="plain">
                    {{ statusLabel(row.status) }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.createdAt')" width="150">
                <template #default="{ row }">
                  <span class="text-xs font-mono" style="color: var(--bf-text-secondary);">
                    {{ formatDateTime(row.createdAt) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="260" fixed="right">
                <template #default="{ row }">
                  <div class="flex items-center gap-1 flex-wrap">
                    <el-button
                      v-permission="'plugin:workflow:read'"
                      size="small"
                      type="success"
                      link
                      @click="openTaskActionDialog(row, 'approve')"
                    >
                      <CheckCircle2 class="w-3.5 h-3.5 mr-1" />
                      {{ t('pluginWorkflow.tasksDrawer.actionApprove') }}
                    </el-button>
                    <el-button
                      v-permission="'plugin:workflow:read'"
                      size="small"
                      type="danger"
                      link
                      @click="openTaskActionDialog(row, 'reject')"
                    >
                      <XCircle class="w-3.5 h-3.5 mr-1" />
                      {{ t('pluginWorkflow.tasksDrawer.actionReject') }}
                    </el-button>
                    <el-button
                      v-permission="'plugin:workflow:read'"
                      size="small"
                      type="primary"
                      link
                      @click="openTaskActionDialog(row, 'transfer')"
                    >
                      <ArrowRightLeft class="w-3.5 h-3.5 mr-1" />
                      {{ t('pluginWorkflow.tasksDrawer.actionTransfer') }}
                    </el-button>
                    <el-button size="small" link @click="openInstanceById(row.instanceId)">
                      <ListChecks class="w-3.5 h-3.5 mr-1" />
                      {{ t('pluginWorkflow.openTasksBtn') }}
                    </el-button>
                  </div>
                </template>
              </el-table-column>
            </el-table>

            <el-table
              v-else
              v-loading="instancesLoading"
              :data="filteredInstances"
              row-key="id"
              class="w-full"
              :empty-text="t('pluginWorkflow.emptyInstances')"
            >
              <el-table-column :label="t('pluginWorkflow.instanceTitle')" min-width="210">
                <template #default="{ row }">
                  <div class="space-y-1.5">
                    <div class="flex items-center gap-2 flex-wrap">
                      <span class="font-medium text-sm">{{ row.title }}</span>
                      <el-tag
                        v-if="isAiHitlInstance(row)"
                        type="warning"
                        size="small"
                        effect="dark"
                      >
                        <span class="inline-flex items-center gap-1">
                          <Bot class="w-3 h-3" />
                          {{ t('pluginWorkflow.aiHitlBadge') }}
                        </span>
                      </el-tag>
                    </div>
                    <div class="flex items-center gap-2 flex-wrap">
                      <span class="bf-mono-pill">{{ row.processCode }}</span>
                      <span
                        v-if="row.instanceNo || row.businessKey"
                        class="text-[11px] font-mono"
                        style="color: var(--bf-text-muted);"
                      >
                        {{ row.instanceNo || row.businessKey }}
                      </span>
                    </div>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginWorkflow.initiator')" width="115">
                <template #default="{ row }">
                  <span class="text-sm">{{ row.applicantName || row.initiatorName || row.initiator || '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginWorkflow.currentNode')" min-width="135">
                <template #default="{ row }">
                  <span class="text-xs font-medium" style="color: var(--bf-text-secondary);">
                    {{ row.currentNodeName || (row.currentStep ? `Step #${row.currentStep}` : '-') }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.status')" width="102" align="center">
                <template #default="{ row }">
                  <el-tag :type="statusTagType(row.status)" size="small" effect="plain">
                    {{ statusLabel(row.status) }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.createdAt')" width="150">
                <template #default="{ row }">
                  <span class="text-xs font-mono" style="color: var(--bf-text-secondary);">
                    {{ formatDateTime(row.createdAt) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="175" fixed="right">
                <template #default="{ row }">
                  <div class="flex items-center gap-1.5">
                    <el-button size="small" type="primary" link @click="openTasksDrawer(row)">
                      <ListChecks class="w-3.5 h-3.5 mr-1" />
                      {{ t('pluginWorkflow.openTasksBtn') }}
                    </el-button>

                    <span v-if="canWithdrawInstance(row)" v-permission="'plugin:workflow:read'" class="inline-flex">
                      <el-popconfirm
                        :title="t('pluginWorkflow.withdrawConfirm')"
                        :confirm-button-text="t('common.confirm')"
                        :cancel-button-text="t('common.cancel')"
                        @confirm="handleWithdrawInstance(row)"
                      >
                        <template #reference>
                          <el-button
                            size="small"
                            type="warning"
                            link
                            :loading="withdrawingId === row.id"
                          >
                            <RotateCcw v-if="withdrawingId !== row.id" class="w-3.5 h-3.5 mr-1" />
                            {{ t('pluginWorkflow.withdrawBtn') }}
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

        <!-- Tab 2: Process Definitions CRUD -->
        <el-tab-pane :label="t('pluginWorkflow.tabDefinitions')" name="definitions">
          <div class="space-y-4 pt-2">
            <div class="flex flex-wrap items-center justify-between gap-3">
              <el-input
                v-model="defKeyword"
                :placeholder="t('pluginWorkflow.searchDefsPlaceholder')"
                clearable
                class="!w-80"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>

              <el-button
                v-permission="'plugin:workflow:write'"
                type="primary"
                @click="openCreateDefDialog"
              >
                <Plus class="w-4 h-4 mr-1" />
                {{ t('pluginWorkflow.createDefinition') }}
              </el-button>
            </div>

            <el-table
              v-loading="defsLoading"
              :data="filteredDefinitions"
              row-key="id"
              class="w-full"
              :empty-text="t('pluginWorkflow.emptyDefinitions')"
            >
              <el-table-column :label="t('pluginWorkflow.processName')" min-width="220">
                <template #default="{ row }">
                  <div class="space-y-1">
                    <div class="font-medium text-sm">{{ row.processName }}</div>
                    <span class="bf-mono-pill">{{ row.processCode }}</span>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginWorkflow.category')" width="150">
                <template #default="{ row }">
                  <el-tag size="small" type="info" effect="plain">
                    {{ row.category || 'GENERAL' }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginWorkflow.approvalMode')" width="160">
                <template #default="{ row }">
                  <el-tag
                    :type="(row.approvalMode || '').toUpperCase() === 'AND_SIGN' ? 'warning' : 'primary'"
                    size="small"
                    effect="plain"
                  >
                    {{ modeLabel(row.approvalMode, true) }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginWorkflow.nodesCount')" width="110" align="center">
                <template #default="{ row }">
                  <span class="font-mono text-xs">{{ parseApprovalNodes(row.nodesJson).length }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginWorkflow.description')" min-width="200" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="text-xs" style="color: var(--bf-text-secondary);">
                    {{ row.description || '-' }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="205" fixed="right">
                <template #default="{ row }">
                  <div class="flex items-center gap-1">
                    <el-button
                      v-permission="'plugin:workflow:read'"
                      size="small"
                      type="primary"
                      link
                      @click="openLaunchDialog(row)"
                    >
                      <Play class="w-3.5 h-3.5 mr-1" />
                      {{ t('pluginWorkflow.launchApproval') }}
                    </el-button>

                    <el-button
                      v-permission="'plugin:workflow:write'"
                      size="small"
                      link
                      @click="openEditDefDialog(row)"
                    >
                      <Pencil class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.edit') }}
                    </el-button>

                    <span v-permission="'plugin:workflow:write'" class="inline-flex">
                      <el-popconfirm
                        :title="t('pluginWorkflow.deleteDefConfirm', { name: row.processName })"
                        :confirm-button-text="t('common.confirm')"
                        :cancel-button-text="t('common.cancel')"
                        @confirm="handleDeleteDef(row)"
                      >
                        <template #reference>
                          <el-button
                            size="small"
                            type="danger"
                            link
                          >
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
      </el-tabs>
    </section>

    <!-- Process Definition Create / Edit Dialog -->
    <el-dialog
      v-model="defDialogVisible"
      :title="isEditDef ? t('pluginWorkflow.editDefinition') : t('pluginWorkflow.createDefinition')"
      width="680px"
      destroy-on-close
    >
      <el-form ref="defFormRef" :model="defForm" :rules="defFormRules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('pluginWorkflow.processCode')" prop="processCode">
            <el-input
              v-model="defForm.processCode"
              :disabled="isEditDef"
              :placeholder="t('pluginWorkflow.defDialog.processCodePlaceholder')"
            />
          </el-form-item>

          <el-form-item :label="t('pluginWorkflow.processName')" prop="processName">
            <el-input
              v-model="defForm.processName"
              :placeholder="t('pluginWorkflow.processNamePlaceholder')"
            />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-3 gap-4">
          <el-form-item :label="t('pluginWorkflow.category')">
            <el-input v-model="defForm.category" placeholder="AI_GOVERNANCE / FINANCE" />
          </el-form-item>

          <el-form-item :label="t('pluginWorkflow.approvalMode')" prop="approvalMode">
            <el-select v-model="defForm.approvalMode" class="w-full" @change="syncNodesToJson">
              <el-option
                v-for="m in APPROVAL_MODES"
                :key="m"
                :label="modeLabel(m)"
                :value="m"
              />
            </el-select>
          </el-form-item>

          <el-form-item :label="t('common.status')">
            <el-switch v-model="defForm.enabled" />
          </el-form-item>
        </div>

        <!-- Visual Nodes Builder -->
        <div
          class="rounded-xl border p-3.5 space-y-3 mb-4"
          style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
        >
          <div class="flex items-center justify-between gap-2">
            <span class="text-xs font-semibold">{{ t('pluginWorkflow.defDialog.nodesSection') }}</span>
            <el-button size="small" plain @click="addApprovalNode">
              <Plus class="w-3.5 h-3.5 mr-1" />
              {{ t('pluginWorkflow.defDialog.addNode') }}
            </el-button>
          </div>

          <div
            v-for="(node, idx) in editableNodes"
            :key="idx"
            class="grid grid-cols-1 sm:grid-cols-12 gap-2 items-center"
          >
            <el-input
              v-model="node.nodeName"
              class="sm:col-span-4"
              size="small"
              :placeholder="t('pluginWorkflow.defDialog.nodeNamePlaceholder')"
              @input="syncNodesToJson"
            />
            <el-input
              v-model="node.assigneesText"
              class="sm:col-span-4"
              size="small"
              :placeholder="t('pluginWorkflow.defDialog.assigneesPlaceholder')"
              @input="syncNodesToJson"
            />
            <el-select
              v-model="node.approvalMode"
              class="sm:col-span-3"
              size="small"
              @change="syncNodesToJson"
            >
              <el-option :label="modeLabel('OR_SIGN', true)" value="OR_SIGN" />
              <el-option :label="modeLabel('AND_SIGN', true)" value="AND_SIGN" />
            </el-select>
            <el-button
              class="sm:col-span-1"
              size="small"
              type="danger"
              link
              @click="removeApprovalNode(idx)"
            >
              <Trash2 class="w-3.5 h-3.5" />
            </el-button>
          </div>

          <div class="space-y-1.5 pt-2 border-t" style="border-color: var(--bf-border-subtle);">
            <div class="flex items-center justify-between gap-2">
              <span class="text-[11px]" style="color: var(--bf-text-muted);">
                {{ t('pluginWorkflow.defDialog.rawJsonLabel') }}
              </span>
              <el-button size="small" link @click="applyJsonToNodes">
                {{ t('pluginWorkflow.defDialog.syncJsonBtn') }}
              </el-button>
            </div>
            <el-input
              v-model="defForm.nodesJson"
              type="textarea"
              :rows="3"
              class="font-mono text-xs"
              @input="rawJsonDirty = true"
            />
          </div>
        </div>

        <el-form-item :label="t('pluginWorkflow.description')">
          <el-input v-model="defForm.description" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="defDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="defSaving" @click="handleSaveDef">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- Launch Approval Instance Modal -->
    <el-dialog
      v-model="launchDialogVisible"
      :title="t('pluginWorkflow.launchDialog.title')"
      width="580px"
      destroy-on-close
    >
      <el-form ref="launchFormRef" :model="launchForm" :rules="launchFormRules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('pluginWorkflow.launchDialog.selectDefinition')" prop="processCode">
            <el-select
              v-model="launchForm.processCode"
              class="w-full"
              :placeholder="t('pluginWorkflow.launchDialog.selectDefinitionPlaceholder')"
              @change="handleLaunchDefSelect"
            >
              <el-option
                v-for="def in definitions"
                :key="def.id"
                :label="`${def.processName} (${def.processCode})`"
                :value="def.processCode"
              />
            </el-select>
          </el-form-item>

          <el-form-item :label="t('pluginWorkflow.launchDialog.sourceTypeLabel')">
            <el-select v-model="launchForm.sourceType" class="w-full" disabled>
              <el-option :label="t('pluginWorkflow.launchDialog.sourceManual')" value="MANUAL" />
            </el-select>
          </el-form-item>
        </div>

        <el-form-item :label="t('pluginWorkflow.launchDialog.titleLabel')" prop="title">
          <el-input
            v-model="launchForm.title"
            :placeholder="t('pluginWorkflow.launchDialog.titlePlaceholder')"
          />
        </el-form-item>

        <el-form-item :label="t('pluginWorkflow.launchDialog.payloadLabel')">
          <el-input
            v-model="launchForm.payloadJson"
            type="textarea"
            :rows="4"
            class="font-mono text-xs"
            :placeholder="t('pluginWorkflow.launchDialog.payloadPlaceholder')"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="launchDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="launching" @click="handleLaunchInstance">
          {{ t('pluginWorkflow.launchDialog.submitBtn') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- Tasks & Timeline Drawer -->
    <el-drawer
      v-model="tasksDrawerVisible"
      :title="t('pluginWorkflow.tasksDrawer.title')"
      size="min(600px, 94vw)"
      append-to-body
    >
      <div v-if="activeInstance" class="space-y-5 min-w-0 max-w-full overflow-x-hidden">
        <!-- Instance Header Summary -->
        <div
          class="rounded-xl border p-4 space-y-2.5 min-w-0"
          style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
        >
          <div class="flex items-start justify-between gap-3 flex-wrap">
            <div class="space-y-1 min-w-0 flex-1">
              <div class="font-semibold text-base break-words">{{ activeInstance.title }}</div>
              <div class="flex items-center gap-2 flex-wrap">
                <span class="bf-mono-pill max-w-full truncate">{{ activeInstance.processCode }}</span>
                <span
                  v-if="activeInstance.instanceNo || activeInstance.businessKey"
                  class="text-xs font-mono break-all"
                  style="color: var(--bf-text-muted);"
                >
                  {{ activeInstance.instanceNo || activeInstance.businessKey }}
                </span>
              </div>
            </div>
            <el-tag
              :type="statusTagType(activeInstance.status)"
              effect="plain"
              class="shrink-0 whitespace-nowrap"
            >
              {{ statusLabel(activeInstance.status) }}
            </el-tag>
          </div>

          <div class="flex items-center gap-4 text-xs flex-wrap" style="color: var(--bf-text-secondary);">
            <span>
              {{ t('pluginWorkflow.initiator') }}:
              <b>{{ activeInstance.applicantName || activeInstance.initiatorName || activeInstance.initiator || '-' }}</b>
            </span>
            <span>
              {{ t('common.createdAt') }}:
              <span class="font-mono">{{ formatDateTime(activeInstance.createdAt) }}</span>
            </span>
          </div>
        </div>

        <!-- AI HITL Safety Banner -->
        <div
          v-if="isAiHitlInstance(activeInstance)"
          class="rounded-xl border border-amber-500/40 bg-amber-500/10 p-4 flex items-start gap-3"
        >
          <ShieldAlert class="w-5 h-5 text-amber-600 dark:text-amber-400 shrink-0 mt-0.5" />
          <div class="space-y-1 min-w-0">
            <div class="text-sm font-semibold text-amber-700 dark:text-amber-300 flex items-center gap-1.5">
              <Bot class="w-4 h-4 shrink-0" />
              {{ t('pluginWorkflow.tasksDrawer.hitlBannerTitle') }}
            </div>
            <p class="text-xs leading-relaxed m-0" style="color: var(--bf-text-secondary);">
              {{ t('pluginWorkflow.tasksDrawer.hitlBannerDesc') }}
            </p>
          </div>
        </div>

        <!-- Payload Context -->
        <div
          v-if="activeInstance.businessPayloadJson || activeInstance.payloadJson"
          class="space-y-1.5 min-w-0"
        >
          <div class="text-xs font-semibold" style="color: var(--bf-text-secondary);">
            {{ t('pluginWorkflow.tasksDrawer.payloadTitle') }}
          </div>
          <pre
            class="rounded-xl border p-3 text-xs font-mono whitespace-pre-wrap break-all m-0 max-h-48 overflow-y-auto"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
          >{{ prettyFormatJson(activeInstance.businessPayloadJson || activeInstance.payloadJson) }}</pre>
        </div>

        <!-- Tasks List -->
        <div class="space-y-3 min-w-0">
          <div class="flex items-center justify-between gap-2 flex-wrap">
            <div class="text-sm font-semibold">{{ t('pluginWorkflow.tasksDrawer.tasksTitle') }}</div>
            <el-button size="small" class="shrink-0" :loading="tasksLoading" @click="fetchActiveTasks">
              <RefreshCw class="w-3.5 h-3.5 mr-1" />
              {{ t('common.refresh') }}
            </el-button>
          </div>

          <div v-loading="tasksLoading" class="space-y-3">
            <div
              v-if="tasks.length === 0"
              class="rounded-xl border border-dashed p-8 text-center text-xs"
              style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
            >
              {{ t('pluginWorkflow.tasksDrawer.emptyTasks') }}
            </div>

            <div
              v-for="task in tasks"
              :key="task.id"
              class="rounded-xl border p-4 space-y-3 min-w-0"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
            >
              <div class="flex items-start justify-between gap-2 flex-wrap">
                <div class="space-y-1 min-w-0 flex-1">
                  <div class="font-semibold text-sm flex items-center gap-2 flex-wrap">
                    <span class="bf-mono-pill shrink-0">#{{ task.stepOrder ?? task.id }}</span>
                    <span class="break-words">{{
                      task.nodeName || t('pluginWorkflow.tasksDrawer.taskDefaultTitle', { id: task.id })
                    }}</span>
                  </div>
                  <div class="flex items-center gap-2 text-xs flex-wrap" style="color: var(--bf-text-secondary);">
                    <span class="inline-flex items-center gap-1">
                      <UserCheck class="w-3.5 h-3.5 shrink-0" />
                      {{ t('pluginWorkflow.tasksDrawer.assigneeLabel') }}:
                      <b>{{ task.assigneeName || task.assignee || '-' }}</b>
                    </span>
                    <el-tag v-if="task.approvalMode" size="small" effect="plain">
                      {{ modeLabel(task.approvalMode, true) }}
                    </el-tag>
                  </div>
                </div>

                <el-tag
                  :type="statusTagType(task.status)"
                  size="small"
                  effect="plain"
                  class="shrink-0 whitespace-nowrap"
                >
                  {{ statusLabel(task.status) }}
                </el-tag>
              </div>

              <div
                v-if="task.comment"
                class="rounded-lg p-2.5 text-xs break-words"
                style="background: var(--bf-bg-subtle); color: var(--bf-text-secondary);"
              >
                <span class="font-medium">{{ t('pluginWorkflow.tasksDrawer.commentLabel') }}:</span>
                {{ task.comment }}
              </div>

              <div class="flex items-center justify-between gap-2 flex-wrap pt-1">
                <span class="text-[11px] font-mono inline-flex items-center gap-1 shrink-0" style="color: var(--bf-text-muted);">
                  <Clock class="w-3 h-3" />
                  {{ formatDateTime(task.actedAt || task.createdAt) }}
                </span>

                <div
                  v-if="canActOnTask(task)"
                  v-permission="'plugin:workflow:read'"
                  class="flex items-center gap-1.5 flex-wrap [&_.el-button+.el-button]:!ml-0"
                >
                  <el-button
                    size="small"
                    type="success"
                    @click="openTaskActionDialog(task, 'approve')"
                  >
                    <CheckCircle2 class="w-3.5 h-3.5 mr-1" />
                    {{ t('pluginWorkflow.tasksDrawer.actionApprove') }}
                  </el-button>
                  <el-button
                    size="small"
                    type="danger"
                    plain
                    @click="openTaskActionDialog(task, 'reject')"
                  >
                    <XCircle class="w-3.5 h-3.5 mr-1" />
                    {{ t('pluginWorkflow.tasksDrawer.actionReject') }}
                  </el-button>
                  <el-button
                    size="small"
                    type="primary"
                    plain
                    @click="openTaskActionDialog(task, 'transfer')"
                  >
                    <ArrowRightLeft class="w-3.5 h-3.5 mr-1" />
                    {{ t('pluginWorkflow.tasksDrawer.actionTransfer') }}
                  </el-button>
                  <el-button
                    size="small"
                    type="warning"
                    plain
                    @click="openTaskActionDialog(task, 'return')"
                  >
                    <Undo2 class="w-3.5 h-3.5 mr-1" />
                    {{ t('pluginWorkflow.tasksDrawer.actionReturn') }}
                  </el-button>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </el-drawer>

    <!-- Task Decision Action Dialog -->
    <el-dialog
      v-model="actionDialogVisible"
      :title="actionDialogTitle"
      width="480px"
      destroy-on-close
    >
      <div class="space-y-4">
        <div v-if="actionKind === 'transfer'" class="space-y-1.5">
          <label class="text-xs font-medium block" style="color: var(--bf-text-secondary);">
            {{ t('pluginWorkflow.tasksDrawer.targetAssigneeLabel') }}
          </label>
          <el-input
            v-model="actionForm.targetAssignee"
            :placeholder="t('pluginWorkflow.tasksDrawer.targetAssigneePlaceholder')"
          />
        </div>

        <div class="space-y-1.5">
          <label class="text-xs font-medium block" style="color: var(--bf-text-secondary);">
            {{ t('pluginWorkflow.tasksDrawer.commentInputLabel') }}
          </label>
          <el-input
            v-model="actionForm.comment"
            type="textarea"
            :rows="3"
            :placeholder="t('pluginWorkflow.tasksDrawer.commentInputPlaceholder')"
          />
        </div>
      </div>

      <template #footer>
        <el-button @click="actionDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button
          :type="
            actionKind === 'reject'
              ? 'danger'
              : actionKind === 'return'
                ? 'warning'
                : actionKind === 'approve'
                  ? 'success'
                  : 'primary'
          "
          :loading="actionSubmitting"
          @click="handleExecuteTaskAction"
        >
          {{ t('common.confirm') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
