<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import {
  ElMessage,
  type FormInstance,
  type FormRules,
  type UploadFile,
  type UploadInstance,
  type UploadRawFile,
} from 'element-plus';
import {
  AlertCircle,
  BookMarked,
  Building2,
  Check,
  ChevronDown,
  ChevronUp,
  Copy,
  Cpu,
  Database,
  FileText,
  FileUp,
  Filter,
  Globe,
  Hash,
  Info,
  Layers,
  Lock,
  Pencil,
  Plus,
  Quote,
  Radio,
  RefreshCw,
  Search,
  Send,
  ShieldCheck,
  Sparkles,
  Square,
  Trash2,
  Upload,
  Users,
  Zap,
} from '@lucide/vue';
import { aiApi } from '@/api/ai';
import { ragApi } from '@/api/rag';
import { systemApi } from '@/api/system';
import { useAuthStore } from '@/stores/auth';
import { ApiClientError } from '@/utils/http';
import type { AiModelOption } from '@/types/ai';
import type { DepartmentNode, RoleSummary } from '@/types/iam';
import {
  RAG_VISIBILITY_SCOPES,
  formatAllowedRolesCsv,
  normalizeAllowedRoles,
  type RagChunk,
  type RagCitation,
  type RagDocument,
  type RagKnowledgeBase,
  type RagKnowledgeBasePayload,
  type RagQueryResponse,
  type RagVisibilityScope,
} from '@/types/rag';
import { flattenTree, formatDateTime, formatDurationMs, formatFileSize } from '@/utils/format';
import { renderSafeMarkdown } from '@/utils/markdown';

defineOptions({ name: 'AiRagView' });

type RagTab = 'qa' | 'documents' | 'inspector';

interface QaTurnRecord {
  id: string;
  question: string;
  kbIds: number[];
  topK: number;
  latencyMs: number;
  createdAt: string;
  isStreaming?: boolean;
  reasoning?: string;
  response: RagQueryResponse;
}

const { t, te } = useI18n();
const authStore = useAuthStore();

const activeTab = ref<RagTab>('qa');

// ============================================================================
// Silent Reference Data (Departments, Roles, AI Providers) & RBAC Context
// ============================================================================
const deptList = ref<DepartmentNode[]>([]);
const roleList = ref<RoleSummary[]>([]);
const providers = ref<AiModelOption[]>([]);
const activeVectorEngine = ref<string | null>(null);

const deptNameMap = computed(() => {
  const map = new Map<number, string>();
  for (const dept of deptList.value) {
    map.set(dept.id, dept.deptName);
  }
  return map;
});

const roleCodeOptions = computed(() => {
  const codes = new Set<string>();
  for (const role of roleList.value) {
    if (role.roleCode) {
      codes.add(role.roleCode);
    }
  }
  for (const ownRole of authStore.roles) {
    codes.add(ownRole);
  }
  return Array.from(codes);
});

const enabledProviders = computed(() =>
  [...providers.value].sort((a, b) => a.priority - b.priority),
);

const currentUserDeptLabel = computed(() => {
  const deptId = authStore.subject?.departmentId;
  if (deptId === null || deptId === undefined) {
    return t('aiRag.unassignedDept');
  }
  const name = deptNameMap.value.get(deptId);
  return name ? `${name} (#${deptId})` : `#${deptId}`;
});

const currentDataScopeLabel = computed(() => {
  const scope = authStore.subject?.dataScope;
  return scope && te(`dataScope.${scope}`) ? t(`dataScope.${scope}`) : scope || '-';
});

const accessibleDeptLabels = computed(() => {
  const ids = authStore.subject?.accessibleDeptIds ?? [];
  if (authStore.subject?.dataScope === 'ALL' && ids.length === 0) {
    return [t('aiRag.allDepts')];
  }
  return ids.map((id) => {
    const name = deptNameMap.value.get(id);
    return name ? `${name} (#${id})` : `#${id}`;
  });
});

function formatDepartment(deptId?: number | null): string {
  if (deptId === null || deptId === undefined) {
    return t('aiRag.unassignedDept');
  }
  const name = deptNameMap.value.get(deptId);
  return name ? `${name} (#${deptId})` : `#${deptId}`;
}

function vectorEngineTooltip(engine?: string | null): string {
  const normalized = (engine || '').toUpperCase();
  if (normalized.includes('PGVECTOR')) {
    return t('aiRag.vectorEnginePgTooltip');
  }
  if (normalized.includes('JDBC') || normalized.includes('COSINE')) {
    return t('aiRag.vectorEngineJdbcTooltip');
  }
  return t('aiRag.vectorEngineDefaultTooltip');
}

function vectorEngineBadgeClass(engine?: string | null): string {
  const normalized = (engine || '').toUpperCase();
  if (!normalized) {
    return 'border-slate-400/30 bg-slate-500/10 text-slate-600 dark:text-slate-300';
  }
  if (normalized.includes('PGVECTOR')) {
    return 'border-emerald-500/35 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400';
  }
  if (normalized.includes('JDBC') || normalized.includes('COSINE')) {
    return 'border-indigo-500/35 bg-indigo-500/10 text-indigo-600 dark:text-indigo-400';
  }
  return 'border-blue-500/35 bg-blue-500/10 text-blue-600 dark:text-blue-400';
}

function visibilityBadgeClass(scope?: string | null): string {
  switch ((scope || '').toUpperCase()) {
    case 'PUBLIC':
      return 'border-emerald-500/30 bg-emerald-500/10 text-emerald-700 dark:text-emerald-400';
    case 'DEPARTMENT':
      return 'border-sky-500/30 bg-sky-500/10 text-sky-700 dark:text-sky-400';
    case 'ROLE_RESTRICTED':
      return 'border-violet-500/30 bg-violet-500/10 text-violet-700 dark:text-violet-400';
    case 'PRIVATE':
      return 'border-amber-500/30 bg-amber-500/10 text-amber-700 dark:text-amber-400';
    default:
      return 'border-slate-400/30 bg-slate-500/10 text-slate-600 dark:text-slate-300';
  }
}

function visibilityLabel(scope?: string | null): string {
  const upper = (scope || '').toUpperCase();
  const key = `aiRag.visibility.${upper}`;
  return upper && te(key) ? t(key) : scope || '-';
}

function visibilityIcon(scope?: string | null) {
  switch ((scope || '').toUpperCase()) {
    case 'PUBLIC':
      return Globe;
    case 'DEPARTMENT':
      return Building2;
    case 'ROLE_RESTRICTED':
      return Users;
    case 'PRIVATE':
      return Lock;
    default:
      return Layers;
  }
}

function docStatusTagType(status?: string | null): 'success' | 'warning' | 'danger' | 'info' {
  switch ((status || '').toUpperCase()) {
    case 'INDEXED':
    case 'READY':
    case 'ACTIVE':
      return 'success';
    case 'PROCESSING':
    case 'PENDING':
      return 'warning';
    case 'FAILED':
    case 'ERROR':
      return 'danger';
    default:
      return 'info';
  }
}

function docStatusLabel(status?: string | null): string {
  const upper = (status || '').toUpperCase();
  const key = `aiRag.docStatuses.${upper}`;
  return upper && te(key) ? t(key) : status || '-';
}

/**
 * 将后端余弦相似度分值归一为 0~100 百分比，用于可视化进度条展示。
 */
function scoreToPercent(score?: number | null): number {
  if (typeof score !== 'number' || Number.isNaN(score)) {
    return 0;
  }
  const normalized = score > 1 && score <= 100 ? score : score * 100;
  return Math.max(0, Math.min(100, Number(normalized.toFixed(1))));
}

function scoreBarColor(score?: number | null): string {
  const pct = scoreToPercent(score);
  if (pct >= 75) return '#10b981';
  if (pct >= 50) return '#2563eb';
  return '#f59e0b';
}

function formatRawScore(score?: number | null): string {
  if (typeof score !== 'number' || Number.isNaN(score)) {
    return '0.0000';
  }
  return score.toFixed(4);
}

// ============================================================================
// Left Column: Visible Knowledge Bases & Multi-Select QA Scope
// ============================================================================
const kbsLoading = ref(false);
const knowledgeBases = ref<RagKnowledgeBase[]>([]);
const kbKeyword = ref('');
const activeKbId = ref<number | null>(null);
const selectedKbIds = ref<number[]>([]);

const kbMap = computed(() => {
  const map = new Map<number, RagKnowledgeBase>();
  for (const kb of knowledgeBases.value) {
    map.set(kb.id, kb);
  }
  return map;
});

const activeKb = computed(() =>
  activeKbId.value !== null ? kbMap.value.get(activeKbId.value) ?? null : null,
);

const filteredKbs = computed(() => {
  const kw = kbKeyword.value.trim().toLowerCase();
  if (!kw) return knowledgeBases.value;
  return knowledgeBases.value.filter(
    (kb) =>
      kb.kbName.toLowerCase().includes(kw) ||
      kb.kbCode.toLowerCase().includes(kw) ||
      (kb.description || '').toLowerCase().includes(kw),
  );
});

const selectedKbObjects = computed(() =>
  selectedKbIds.value
    .map((id) => kbMap.value.get(id))
    .filter((kb): kb is RagKnowledgeBase => Boolean(kb)),
);

function isKbChecked(id: number): boolean {
  return selectedKbIds.value.includes(id);
}

function toggleKbSelection(id: number): void {
  if (selectedKbIds.value.includes(id)) {
    selectedKbIds.value = selectedKbIds.value.filter((item) => item !== id);
  } else {
    selectedKbIds.value = [...selectedKbIds.value, id];
  }
}

function selectAllKbs(): void {
  selectedKbIds.value = knowledgeBases.value.map((kb) => kb.id);
}

function clearSelectedKbs(): void {
  selectedKbIds.value = [];
}

async function fetchKnowledgeBases(preferredActiveId?: number): Promise<void> {
  kbsLoading.value = true;
  try {
    const list = await ragApi.listKnowledgeBases();
    knowledgeBases.value = list;

    // 清理已被删除或权限变更后不可见的已勾选 KB ID
    const validIds = new Set(list.map((kb) => kb.id));
    selectedKbIds.value = selectedKbIds.value.filter((id) => validIds.has(id));

    const targetId = preferredActiveId ?? activeKbId.value;
    if (targetId !== null && validIds.has(targetId)) {
      activeKbId.value = targetId;
    } else {
      activeKbId.value = list[0]?.id ?? null;
    }

    if (activeKbId.value !== null) {
      await fetchDocuments(activeKbId.value);
    } else {
      documents.value = [];
    }
  } finally {
    kbsLoading.value = false;
  }
}

async function selectActiveKb(kb: RagKnowledgeBase, switchToDocs = false): Promise<void> {
  const changed = activeKbId.value !== kb.id;
  activeKbId.value = kb.id;
  if (switchToDocs) {
    activeTab.value = 'documents';
  }
  if (changed || documents.value.length === 0) {
    await fetchDocuments(kb.id);
  }
}

// Create / Edit Knowledge Base Dialog
const kbDialogVisible = ref(false);
const kbSaving = ref(false);
const editingKbId = ref<number | null>(null);
const kbFormRef = ref<FormInstance>();

const kbForm = reactive<{
  kbCode: string;
  kbName: string;
  description: string;
  departmentId: number | string | null;
  visibilityScope: RagVisibilityScope;
  allowedRoles: string[];
  chunkSize: number;
  chunkOverlap: number;
}>({
  kbCode: '',
  kbName: '',
  description: '',
  departmentId: null,
  visibilityScope: 'PUBLIC',
  allowedRoles: [],
  chunkSize: 500,
  chunkOverlap: 80,
});

const isEditKb = computed(() => editingKbId.value !== null);

const kbRules = computed<FormRules>(() => ({
  kbCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  kbName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  visibilityScope: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
  departmentId: [
    {
      validator: (_rule, value: number | string | null | undefined, callback) => {
        const strVal = value === null || value === undefined ? '' : String(value).trim();
        if (kbForm.visibilityScope === 'DEPARTMENT' && !strVal) {
          callback(new Error(t('aiRag.departmentRequired')));
          return;
        }
        if (strVal && !/^\d+$/.test(strVal)) {
          callback(new Error(t('aiRag.departmentIdPlaceholder')));
          return;
        }
        callback();
      },
      trigger: 'change',
    },
  ],
  allowedRoles: [
    {
      validator: (_rule, value: string[], callback) => {
        if (kbForm.visibilityScope === 'ROLE_RESTRICTED' && (!value || value.length === 0)) {
          callback(new Error(t('aiRag.allowedRolesRequired')));
          return;
        }
        callback();
      },
      trigger: 'change',
    },
  ],
  chunkOverlap: [
    {
      validator: (_rule, value: number, callback) => {
        if (value >= kbForm.chunkSize) {
          callback(new Error(t('aiRag.chunkOverlapError')));
          return;
        }
        callback();
      },
      trigger: 'change',
    },
  ],
}));

function openCreateKbDialog(): void {
  editingKbId.value = null;
  kbForm.kbCode = '';
  kbForm.kbName = '';
  kbForm.description = '';
  kbForm.departmentId = authStore.subject?.departmentId ?? null;
  kbForm.visibilityScope = 'PUBLIC';
  kbForm.allowedRoles = [];
  kbForm.chunkSize = 500;
  kbForm.chunkOverlap = 80;
  kbDialogVisible.value = true;
}

function openEditKbDialog(kb: RagKnowledgeBase): void {
  editingKbId.value = kb.id;
  kbForm.kbCode = kb.kbCode;
  kbForm.kbName = kb.kbName;
  kbForm.description = kb.description || '';
  kbForm.departmentId = kb.departmentId ?? null;
  const scope = (kb.visibilityScope || 'PUBLIC').toUpperCase() as RagVisibilityScope;
  kbForm.visibilityScope = RAG_VISIBILITY_SCOPES.includes(scope) ? scope : 'PUBLIC';
  kbForm.allowedRoles = normalizeAllowedRoles(kb.allowedRoles);
  kbForm.chunkSize = kb.chunkSize || 500;
  kbForm.chunkOverlap = kb.chunkOverlap ?? 80;
  kbDialogVisible.value = true;
}

async function handleSaveKb(): Promise<void> {
  if (!kbFormRef.value || kbSaving.value) return;
  const valid = await kbFormRef.value.validate().catch(() => false);
  if (!valid) return;

  kbSaving.value = true;
  try {
    const payload: RagKnowledgeBasePayload = {
      kbCode: kbForm.kbCode.trim(),
      kbName: kbForm.kbName.trim(),
      description: kbForm.description.trim() || undefined,
      departmentId: kbForm.departmentId ?? undefined,
      visibilityScope: kbForm.visibilityScope,
      allowedRoles:
        kbForm.visibilityScope === 'ROLE_RESTRICTED'
          ? formatAllowedRolesCsv(kbForm.allowedRoles)
          : '',
      chunkSize: kbForm.chunkSize,
      chunkOverlap: kbForm.chunkOverlap,
    };

    let saved: RagKnowledgeBase;
    if (isEditKb.value && editingKbId.value !== null) {
      saved = await ragApi.updateKnowledgeBase(editingKbId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      saved = await ragApi.createKnowledgeBase(payload);
      ElMessage.success(t('common.createSuccess'));
    }

    kbDialogVisible.value = false;
    await fetchKnowledgeBases(saved.id);
  } finally {
    kbSaving.value = false;
  }
}

async function handleDeleteKb(kb: RagKnowledgeBase): Promise<void> {
  await ragApi.deleteKnowledgeBase(kb.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchKnowledgeBases();
}

// ============================================================================
// Tab 1: Permission-Aware QA & Citation Grounding
// ============================================================================
const qaQuestion = ref('');
const qaTopK = ref<number>(5);
const qaProviderCode = ref<string>('');
const qaModelName = ref<string>('');
const qaStreaming = ref<boolean>(true);
const qaLoading = ref(false);
const qaTurns = ref<QaTurnRecord[]>([]);
const activeTurnId = ref<string | null>(null);
const expandedSnippets = reactive<Record<string, boolean>>({});
const copiedMarker = ref<string | null>(null);
let qaAbortController: AbortController | null = null;
let qaGenerationSeq = 0;

function stopQaStream(silent = false): void {
  if (silent) {
    qaGenerationSeq += 1;
  }
  if (qaAbortController) {
    qaAbortController.abort();
    qaAbortController = null;
  }
}

const activeQaTurn = computed(() => {
  if (qaTurns.value.length === 0) return null;
  if (activeTurnId.value) {
    return qaTurns.value.find((item) => item.id === activeTurnId.value) ?? qaTurns.value[0];
  }
  return qaTurns.value[0];
});

const qaStarterCards = computed(() => [
  {
    key: 'policy',
    title: t('aiRag.qaStarters.policyTitle'),
    prompt: t('aiRag.qaStarters.policyPrompt'),
  },
  {
    key: 'arch',
    title: t('aiRag.qaStarters.archTitle'),
    prompt: t('aiRag.qaStarters.archPrompt'),
  },
  {
    key: 'rbac',
    title: t('aiRag.qaStarters.rbacTitle'),
    prompt: t('aiRag.qaStarters.rbacPrompt'),
  },
]);

watch(qaProviderCode, (code) => {
  if (!code) {
    qaModelName.value = '';
    return;
  }
  const found = enabledProviders.value.find((p) => p.providerCode === code);
  if (found) {
    qaModelName.value = found.defaultModel;
  }
});

function snippetKey(prefix: string, citation: RagCitation, idx: number): string {
  return `${prefix}-${citation.chunkId}-${idx}`;
}

function isSnippetExpanded(key: string): boolean {
  return Boolean(expandedSnippets[key]);
}

function toggleSnippet(key: string): void {
  expandedSnippets[key] = !expandedSnippets[key];
}

function setAllCitationsExpanded(prefix: string, list: RagCitation[], expanded: boolean): void {
  list.forEach((citation, idx) => {
    expandedSnippets[snippetKey(prefix, citation, idx)] = expanded;
  });
}

function jumpToCitation(index: number): void {
  const turn = activeQaTurn.value;
  if (!turn) return;
  const citation = turn.response.citations[index];
  if (!citation) return;
  const key = snippetKey(turn.id, citation, index);
  expandedSnippets[key] = true;
  const el = document.getElementById(`bf-rag-citation-${turn.id}-${index}`);
  el?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
}

async function handleRunQa(customQuestion?: string): Promise<void> {
  const question = (customQuestion ?? qaQuestion.value).trim();
  if (!question || qaLoading.value) {
    return;
  }

  qaQuestion.value = question;
  qaLoading.value = true;
  const startedAt = performance.now();
  const scopeKbIds = selectedKbIds.value.length > 0 ? [...selectedKbIds.value] : undefined;
  const payload = {
    question,
    kbIds: scopeKbIds,
    topK: qaTopK.value,
    providerCode: qaProviderCode.value || undefined,
    modelName: qaModelName.value.trim() || undefined,
  };

  if (qaStreaming.value) {
    const seq = ++qaGenerationSeq;
    const turnId = `qa-${Date.now()}`;
    const record = reactive<QaTurnRecord>({
      id: turnId,
      question,
      kbIds: scopeKbIds ?? [],
      topK: qaTopK.value,
      latencyMs: 0,
      createdAt: new Date().toISOString(),
      isStreaming: true,
      reasoning: '',
      response: {
        answer: '',
        vectorEngine: activeVectorEngine.value || 'VECTOR',
        citations: [],
        retrievedCount: 0,
        providerCode: qaProviderCode.value || undefined,
        modelName: qaModelName.value.trim() || undefined,
      },
    });
    qaTurns.value = [record, ...qaTurns.value].slice(0, 12);
    activeTurnId.value = turnId;
    qaQuestion.value = '';

    const controller = new AbortController();
    qaAbortController = controller;
    let streamBlocked = false;
    try {
      await ragApi.streamQuery(
        payload,
        {
          onCitations(evt) {
            if (seq !== qaGenerationSeq) return;
            record.response.citations = evt.citations ?? [];
            record.response.retrievedCount = evt.retrievedCount;
            if (evt.vectorEngine) {
              record.response.vectorEngine = evt.vectorEngine;
              activeVectorEngine.value = evt.vectorEngine;
            }
          },
          onReasoning(delta) {
            if (seq !== qaGenerationSeq || streamBlocked) return;
            record.reasoning = (record.reasoning ?? '') + delta;
          },
          onDelta(delta) {
            if (seq !== qaGenerationSeq || streamBlocked) return;
            record.response.answer += delta;
          },
          onMeta(meta) {
            if (seq !== qaGenerationSeq) return;
            if (meta.providerCode) record.response.providerCode = meta.providerCode;
            if (meta.modelName) record.response.modelName = meta.modelName;
            if (meta.eventLogId !== undefined) record.response.eventLogId = meta.eventLogId;
          },
          onDone(doneEvt) {
            if (seq !== qaGenerationSeq || streamBlocked) return;
            // Post-Guard REPLACE 会通过 doneEvt.content 下发清洗后的完整文本，需无条件覆写增量缓冲区
            if (doneEvt.content) {
              record.response.answer = doneEvt.content;
            }
            if (doneEvt.reasoningContent) {
              record.reasoning = doneEvt.reasoningContent;
            }
            if (doneEvt.providerCode) record.response.providerCode = doneEvt.providerCode;
            if (doneEvt.modelName) record.response.modelName = doneEvt.modelName;
            if (doneEvt.eventLogId !== undefined) record.response.eventLogId = doneEvt.eventLogId;
            if (doneEvt.vectorEngine) {
              record.response.vectorEngine = doneEvt.vectorEngine;
              activeVectorEngine.value = doneEvt.vectorEngine;
            }
            if (typeof doneEvt.retrievedCount === 'number') {
              record.response.retrievedCount = doneEvt.retrievedCount;
            }
            record.latencyMs = Math.max(1, Math.round(performance.now() - startedAt));
            record.isStreaming = false;
          },
          onBlocked(blockedEvt) {
            if (seq !== qaGenerationSeq) return;
            streamBlocked = true;
            // 同步清空已流式输出的思考链，防止合规拦截后敏感推理片段残留在前端面板
            record.reasoning = '';
            record.response.answer = `⚠️ ${blockedEvt.message}`;
            if (blockedEvt.eventLogId !== undefined) {
              record.response.eventLogId = blockedEvt.eventLogId;
            }
            record.latencyMs = Math.max(1, Math.round(performance.now() - startedAt));
            record.isStreaming = false;
            ElMessage.warning(blockedEvt.message);
          },
        },
        controller.signal,
      );
      if (seq !== qaGenerationSeq) return;
      if (record.isStreaming) {
        record.latencyMs = Math.max(1, Math.round(performance.now() - startedAt));
        record.isStreaming = false;
      }
    } catch (err) {
      record.latencyMs = Math.max(1, Math.round(performance.now() - startedAt));
      record.isStreaming = false;
      if (seq !== qaGenerationSeq) return;
      const isUnauthorized =
        err instanceof ApiClientError && (err.code === 'A0100' || err.code === 'HTTP_401');
      if (err instanceof DOMException && err.name === 'AbortError') {
        ElMessage.info(t('aiRag.qaStopped'));
      } else if (!isUnauthorized) {
        ElMessage.error(err instanceof Error ? err.message : String(err));
      }
    } finally {
      if (seq === qaGenerationSeq) {
        qaLoading.value = false;
        qaAbortController = null;
      }
    }
    return;
  }

  try {
    const response = await ragApi.query(payload);

    const latencyMs = Math.max(1, Math.round(performance.now() - startedAt));
    if (response.vectorEngine) {
      activeVectorEngine.value = response.vectorEngine;
    }

    const turnId = `qa-${Date.now()}`;
    const record: QaTurnRecord = {
      id: turnId,
      question,
      kbIds: scopeKbIds ?? [],
      topK: qaTopK.value,
      latencyMs,
      createdAt: new Date().toISOString(),
      response,
    };

    qaTurns.value = [record, ...qaTurns.value].slice(0, 12);
    activeTurnId.value = turnId;
    qaQuestion.value = '';
  } finally {
    qaLoading.value = false;
  }
}

function handleQaKeydown(event: KeyboardEvent): void {
  // 兼容中文输入法组词阶段（IME composition），避免回车选词误触发检索问答
  if (event.isComposing) {
    return;
  }
  if (event.key === 'Enter' && !event.shiftKey) {
    event.preventDefault();
    void handleRunQa();
  }
}

function clearQaHistory(): void {
  qaTurns.value = [];
  activeTurnId.value = null;
}

// ============================================================================
// Tab 2: Documents Management (List, Add Text/Markdown, Upload File, Delete)
// ============================================================================
const docsLoading = ref(false);
const documents = ref<RagDocument[]>([]);
const docKeyword = ref('');

const filteredDocuments = computed(() => {
  const kw = docKeyword.value.trim().toLowerCase();
  if (!kw) return documents.value;
  return documents.value.filter(
    (doc) =>
      doc.title.toLowerCase().includes(kw) ||
      (doc.fileName || '').toLowerCase().includes(kw) ||
      (doc.sourceType || '').toLowerCase().includes(kw),
  );
});

let docsSeq = 0;

async function fetchDocuments(kbId?: number | null): Promise<void> {
  const targetKbId = kbId ?? activeKbId.value;
  if (targetKbId === null) {
    docsSeq += 1;
    documents.value = [];
    docsLoading.value = false;
    return;
  }
  const seq = ++docsSeq;
  docsLoading.value = true;
  try {
    const res = await ragApi.listDocuments(targetKbId);
    if (seq !== docsSeq) return;
    documents.value = res;
  } finally {
    if (seq === docsSeq) {
      docsLoading.value = false;
    }
  }
}

// Add Text / Markdown Document Dialog
const textDialogVisible = ref(false);
const textSaving = ref(false);
const textFormRef = ref<FormInstance>();

const textForm = reactive<{
  title: string;
  content: string;
  departmentId: number | string | null;
  visibilityScope: RagVisibilityScope;
  allowedRoles: string[];
}>({
  title: '',
  content: '',
  departmentId: null,
  visibilityScope: 'PUBLIC',
  allowedRoles: [],
});

const textRules = computed<FormRules>(() => ({
  title: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  content: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  departmentId: [
    {
      validator: (_rule, value: number | string | null | undefined, callback) => {
        const strVal = value === null || value === undefined ? '' : String(value).trim();
        if (textForm.visibilityScope === 'DEPARTMENT' && !strVal) {
          callback(new Error(t('aiRag.departmentRequired')));
          return;
        }
        if (strVal && !/^\d+$/.test(strVal)) {
          callback(new Error(t('aiRag.departmentIdPlaceholder')));
          return;
        }
        callback();
      },
      trigger: 'change',
    },
  ],
  allowedRoles: [
    {
      validator: (_rule, value: string[], callback) => {
        if (textForm.visibilityScope === 'ROLE_RESTRICTED' && (!value || value.length === 0)) {
          callback(new Error(t('aiRag.allowedRolesRequired')));
          return;
        }
        callback();
      },
      trigger: 'change',
    },
  ],
}));

const estimatedTextChunks = computed(() => {
  const len = textForm.content.trim().length;
  if (len === 0) return 0;
  const size = Math.max(100, activeKb.value?.chunkSize || 500);
  const overlap = Math.min(size - 1, Math.max(0, activeKb.value?.chunkOverlap ?? 80));
  const step = Math.max(1, size - overlap);
  return Math.max(1, Math.ceil(Math.max(0, len - overlap) / step));
});

function openTextDocDialog(): void {
  if (!activeKb.value) return;
  textForm.title = '';
  textForm.content = '';
  textForm.departmentId = activeKb.value.departmentId ?? authStore.subject?.departmentId ?? null;
  const scope = (activeKb.value.visibilityScope || 'PUBLIC').toUpperCase() as RagVisibilityScope;
  textForm.visibilityScope = RAG_VISIBILITY_SCOPES.includes(scope) ? scope : 'PUBLIC';
  textForm.allowedRoles = normalizeAllowedRoles(activeKb.value.allowedRoles);
  textDialogVisible.value = true;
}

async function handleSaveTextDoc(): Promise<void> {
  if (!activeKb.value || !textFormRef.value || textSaving.value) return;
  const valid = await textFormRef.value.validate().catch(() => false);
  if (!valid) return;

  textSaving.value = true;
  try {
    const created = await ragApi.addTextDocument(activeKb.value.id, {
      title: textForm.title.trim(),
      content: textForm.content,
      departmentId: textForm.departmentId ?? undefined,
      visibilityScope: textForm.visibilityScope,
      allowedRoles:
        textForm.visibilityScope === 'ROLE_RESTRICTED'
          ? formatAllowedRolesCsv(textForm.allowedRoles)
          : undefined,
    });
    ElMessage.success(
      t('aiRag.docAddSuccess', { title: created.title, chunks: created.chunkCount ?? 0 }),
    );
    textDialogVisible.value = false;
    await fetchKnowledgeBases(activeKb.value.id);
  } finally {
    textSaving.value = false;
  }
}

// Upload File (.pdf / .docx / .xlsx / .pptx / .md / .txt) Document Dialog
const uploadDialogVisible = ref(false);
const uploadSaving = ref(false);
const uploadRef = ref<UploadInstance>();
const uploadSelectedFile = ref<File | null>(null);

const uploadForm = reactive<{
  title: string;
  departmentId: number | string | null;
  visibilityScope: RagVisibilityScope;
  allowedRoles: string[];
}>({
  title: '',
  departmentId: null,
  visibilityScope: 'PUBLIC',
  allowedRoles: [],
});

function openUploadDocDialog(): void {
  if (!activeKb.value) return;
  uploadSelectedFile.value = null;
  uploadRef.value?.clearFiles();
  uploadForm.title = '';
  uploadForm.departmentId = activeKb.value.departmentId ?? authStore.subject?.departmentId ?? null;
  const scope = (activeKb.value.visibilityScope || 'PUBLIC').toUpperCase() as RagVisibilityScope;
  uploadForm.visibilityScope = RAG_VISIBILITY_SCOPES.includes(scope) ? scope : 'PUBLIC';
  uploadForm.allowedRoles = normalizeAllowedRoles(activeKb.value.allowedRoles);
  uploadDialogVisible.value = true;
}

function handleUploadFileChange(uploadFile: UploadFile): void {
  const raw = uploadFile.raw ?? null;
  uploadSelectedFile.value = raw;
  if (raw && !uploadForm.title.trim()) {
    uploadForm.title = raw.name.replace(/\.(pdf|docx|xlsx|pptx|md|markdown|txt|html|csv|json)$/i, '');
  }
}

function handleUploadFileRemove(): void {
  uploadSelectedFile.value = null;
}

function handleUploadExceed(files: File[]): void {
  uploadRef.value?.clearFiles();
  const nextFile = files[0] as UploadRawFile | undefined;
  if (nextFile) {
    uploadRef.value?.handleStart(nextFile);
  }
}

async function handleSubmitUploadDoc(): Promise<void> {
  if (!activeKb.value || uploadSaving.value) return;
  if (!uploadSelectedFile.value) {
    ElMessage.warning(t('aiRag.docUploadFileRequired'));
    return;
  }
  const uploadDeptStr =
    uploadForm.departmentId === null || uploadForm.departmentId === undefined
      ? ''
      : String(uploadForm.departmentId).trim();
  if (uploadForm.visibilityScope === 'DEPARTMENT' && !uploadDeptStr) {
    ElMessage.warning(t('aiRag.departmentRequired'));
    return;
  }
  if (uploadDeptStr && !/^\d+$/.test(uploadDeptStr)) {
    ElMessage.warning(t('aiRag.departmentIdPlaceholder'));
    return;
  }
  if (uploadForm.visibilityScope === 'ROLE_RESTRICTED' && uploadForm.allowedRoles.length === 0) {
    ElMessage.warning(t('aiRag.allowedRolesRequired'));
    return;
  }

  uploadSaving.value = true;
  try {
    const created = await ragApi.uploadDocument(activeKb.value.id, {
      file: uploadSelectedFile.value,
      title: uploadForm.title.trim() || undefined,
      departmentId: uploadForm.departmentId ?? undefined,
      visibilityScope: uploadForm.visibilityScope,
      allowedRoles:
        uploadForm.visibilityScope === 'ROLE_RESTRICTED'
          ? formatAllowedRolesCsv(uploadForm.allowedRoles)
          : undefined,
    });
    ElMessage.success(
      t('aiRag.docAddSuccess', { title: created.title, chunks: created.chunkCount ?? 0 }),
    );
    uploadDialogVisible.value = false;
    uploadSelectedFile.value = null;
    await fetchKnowledgeBases(activeKb.value.id);
  } finally {
    uploadSaving.value = false;
  }
}

async function handleDeleteDoc(doc: RagDocument): Promise<void> {
  await ragApi.deleteDocument(doc.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchKnowledgeBases(activeKbId.value ?? undefined);
}

// Document Chunks Inspector / Editor Drawer
const chunksDrawerVisible = ref(false);
const chunksLoading = ref(false);
const chunksDoc = ref<RagDocument | null>(null);
const chunksList = ref<RagChunk[]>([]);
const editingChunkId = ref<number | null>(null);
const editingChunkContent = ref('');
const chunkSaving = ref(false);

async function openChunksDrawer(doc: RagDocument): Promise<void> {
  chunksDoc.value = doc;
  editingChunkId.value = null;
  editingChunkContent.value = '';
  chunksDrawerVisible.value = true;
  await fetchDocumentChunks(doc.id);
}

let chunksSeq = 0;

async function fetchDocumentChunks(docId: number): Promise<void> {
  const seq = ++chunksSeq;
  chunksLoading.value = true;
  try {
    const res = await ragApi.listDocumentChunks(docId);
    if (seq !== chunksSeq) return;
    chunksList.value = res;
  } finally {
    if (seq === chunksSeq) {
      chunksLoading.value = false;
    }
  }
}

function startEditChunk(chunk: RagChunk): void {
  editingChunkId.value = chunk.id;
  editingChunkContent.value = chunk.content;
}

function cancelEditChunk(): void {
  editingChunkId.value = null;
  editingChunkContent.value = '';
}

async function handleSaveChunk(chunk: RagChunk): Promise<void> {
  const content = editingChunkContent.value.trim();
  if (!content || chunkSaving.value) return;
  chunkSaving.value = true;
  try {
    const updated = await ragApi.updateChunk(chunk.id, content);
    const idx = chunksList.value.findIndex((item) => item.id === chunk.id);
    if (idx !== -1) {
      chunksList.value[idx] = updated;
    }
    editingChunkId.value = null;
    editingChunkContent.value = '';
    ElMessage.success(t('aiRag.chunkUpdateSuccess'));
  } finally {
    chunkSaving.value = false;
  }
}

async function handleDeleteChunk(chunk: RagChunk): Promise<void> {
  await ragApi.deleteChunk(chunk.id);
  chunksList.value = chunksList.value.filter((item) => item.id !== chunk.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchKnowledgeBases(activeKbId.value ?? undefined);
}

// ============================================================================
// Tab 3: Vector Retrieval Inspector (Direct /rag/search)
// ============================================================================
const inspectorQuery = ref('');
const inspectorTopK = ref<number>(5);
const inspectorLoading = ref(false);
const inspectorHasRun = ref(false);
const inspectorHits = ref<RagCitation[]>([]);
const inspectorLatencyMs = ref<number | null>(null);
const inspectorVectorEngine = ref<string | null>(null);

const inspectorTopScorePct = computed(() => {
  if (inspectorHits.value.length === 0) return 0;
  return Math.max(...inspectorHits.value.map((hit) => scoreToPercent(hit.score)));
});

async function handleRunInspectorSearch(): Promise<void> {
  const query = inspectorQuery.value.trim();
  if (!query || inspectorLoading.value) {
    return;
  }
  inspectorLoading.value = true;
  const startedAt = performance.now();
  try {
    const scopeKbIds = selectedKbIds.value.length > 0 ? [...selectedKbIds.value] : undefined;
    const res = await ragApi.search({
      query,
      kbIds: scopeKbIds,
      topK: inspectorTopK.value,
    });
    inspectorHits.value = res.hits ?? [];
    inspectorVectorEngine.value = res.vectorEngine || null;
    if (res.vectorEngine) {
      activeVectorEngine.value = res.vectorEngine;
    }
    inspectorLatencyMs.value = Math.max(1, Math.round(performance.now() - startedAt));
    inspectorHasRun.value = true;
  } finally {
    inspectorLoading.value = false;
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
    // 非安全上下文可能拒绝剪贴板 API
  }
}

async function fetchReferenceDataSilently(): Promise<void> {
  const [deptsRes, rolesRes, providersRes] = await Promise.allSettled([
    systemApi.getDepartmentTree(true),
    systemApi.listRoles(true),
    aiApi.listModels(true),
  ]);

  if (deptsRes.status === 'fulfilled') {
    deptList.value = flattenTree(deptsRes.value);
  }
  if (rolesRes.status === 'fulfilled') {
    roleList.value = rolesRes.value;
  }
  if (providersRes.status === 'fulfilled') {
    providers.value = providersRes.value;
  }
}

onMounted(() => {
  void Promise.all([fetchReferenceDataSilently(), fetchKnowledgeBases()]);
});

onBeforeUnmount(() => {
  stopQaStream(true);
});
</script>

<template>
  <div class="space-y-5">
    <!-- Top Zone: Page Header, Vector Engine Status & Active RBAC Security Scope -->
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <BookMarked class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('aiRag.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('aiRag.subtitle') }}
        </p>
      </div>

      <div class="flex flex-wrap items-center gap-2">
        <!-- Active Vector Engine Badge -->
        <el-tooltip :content="vectorEngineTooltip(activeVectorEngine)" placement="bottom">
          <div
            class="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium border"
            :class="vectorEngineBadgeClass(activeVectorEngine)"
          >
            <Database class="w-3.5 h-3.5 shrink-0" />
            <span>{{ t('aiRag.vectorEngineLabel') }}:</span>
            <span class="font-mono font-semibold">
              {{ activeVectorEngine || t('aiRag.vectorEngineStandby') }}
            </span>
          </div>
        </el-tooltip>

        <!-- RBAC Scope Info Pill with Popover Details -->
        <el-popover v-if="authStore.subject" placement="bottom-end" :width="330" trigger="click">
          <template #reference>
            <button
              type="button"
              class="inline-flex items-center gap-2 px-3 py-1.5 rounded-lg text-xs font-medium border cursor-pointer transition-colors hover:opacity-90"
              style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-primary);"
            >
              <ShieldCheck class="w-3.5 h-3.5 text-emerald-500 shrink-0" />
              <span class="font-mono text-[11px]" style="color: var(--bf-accent);">
                {{ authStore.roles[0] || authStore.subject.username }}
              </span>
              <span style="color: var(--bf-text-muted);">·</span>
              <span class="max-w-[140px] truncate" style="color: var(--bf-text-secondary);">
                {{ currentUserDeptLabel }}
              </span>
              <Info class="w-3 h-3 shrink-0" style="color: var(--bf-text-muted);" />
            </button>
          </template>

          <div class="space-y-3 text-xs">
            <div class="flex items-center justify-between gap-2 pb-2 border-b" style="border-color: var(--bf-border-subtle);">
              <span class="font-semibold flex items-center gap-1.5" style="color: var(--bf-text-primary);">
                <ShieldCheck class="w-4 h-4 text-emerald-500" />
                {{ t('aiRag.rbacScopeTitle') }}
              </span>
              <span class="bf-mono-pill !text-[10px]">@{{ authStore.subject.username }}</span>
            </div>

            <div class="space-y-2">
              <div class="flex items-start justify-between gap-2">
                <span style="color: var(--bf-text-muted);">{{ t('aiRag.rbacRolesLabel') }}</span>
                <div class="flex flex-wrap justify-end gap-1">
                  <el-tag
                    v-for="role in authStore.roles"
                    :key="role"
                    size="small"
                    effect="plain"
                    class="font-mono"
                  >
                    {{ role }}
                  </el-tag>
                </div>
              </div>

              <div class="flex items-center justify-between gap-2">
                <span style="color: var(--bf-text-muted);">{{ t('aiRag.rbacDeptLabel') }}</span>
                <span class="font-medium" style="color: var(--bf-text-primary);">
                  {{ currentUserDeptLabel }}
                </span>
              </div>

              <div class="flex items-center justify-between gap-2">
                <span style="color: var(--bf-text-muted);">{{ t('aiRag.rbacDataScopeLabel') }}</span>
                <el-tag size="small" type="success" effect="plain">
                  {{ currentDataScopeLabel }}
                </el-tag>
              </div>

              <div v-if="accessibleDeptLabels.length > 0" class="space-y-1">
                <div style="color: var(--bf-text-muted);">{{ t('aiRag.rbacAccessibleDepts') }}</div>
                <div class="flex flex-wrap gap-1">
                  <span
                    v-for="label in accessibleDeptLabels"
                    :key="label"
                    class="bf-mono-pill !text-[11px]"
                  >
                    {{ label }}
                  </span>
                </div>
              </div>
            </div>

            <div
              class="p-2.5 rounded-lg text-[11px] leading-relaxed border"
              style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
            >
              {{ t('aiRag.rbacEnforcementNote') }}
            </div>
          </div>
        </el-popover>
      </div>
    </section>

    <!-- 3-Zone Main Split Layout: Left KB Sidebar + Center/Right Tabbed Workspace -->
    <div class="flex flex-col lg:flex-row gap-4 items-start">
      <!-- ================================================================ -->
      <!-- Left Zone: Visible Knowledge Bases & Multi-Select QA Scope        -->
      <!-- ================================================================ -->
      <aside class="w-full lg:w-[292px] xl:w-[308px] shrink-0 bf-card overflow-hidden flex flex-col">
        <!-- Sidebar Header -->
        <div class="p-3.5 border-b space-y-2.5" style="border-color: var(--bf-border-subtle);">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div class="flex items-center gap-1.5 min-w-0">
              <span class="text-sm font-semibold whitespace-nowrap">{{ t('aiRag.kbListTitle') }}</span>
              <span class="bf-mono-pill !text-[11px] shrink-0 whitespace-nowrap">
                {{ t('aiRag.kbCountBadge', { count: knowledgeBases.length }) }}
              </span>
            </div>

            <div class="flex items-center gap-1.5 shrink-0">
              <el-button
                size="small"
                circle
                :loading="kbsLoading"
                :title="t('common.refresh')"
                @click="fetchKnowledgeBases()"
              >
                <RefreshCw class="w-3.5 h-3.5" />
              </el-button>
              <el-button
                v-permission="'ai:rag:write'"
                type="primary"
                size="small"
                class="!px-2.5"
                @click="openCreateKbDialog"
              >
                <Plus class="w-3.5 h-3.5 mr-1" />
                {{ t('aiRag.newKb') }}
              </el-button>
            </div>
          </div>

          <!-- Search KBs -->
          <el-input
            v-model="kbKeyword"
            size="small"
            clearable
            :placeholder="t('aiRag.searchKbPlaceholder')"
          >
            <template #prefix>
              <Search class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
            </template>
          </el-input>

          <!-- QA Scope Multi-Select Helper Bar -->
          <div
            class="flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-lg border text-[11px]"
            style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
          >
            <el-tooltip :content="t('aiRag.scopeTooltip')" placement="top">
              <div class="inline-flex items-center gap-1.5 min-w-0">
                <Filter class="w-3 h-3 shrink-0" style="color: var(--bf-accent);" />
                <span class="font-medium truncate" style="color: var(--bf-text-secondary);">
                  {{
                    selectedKbIds.length > 0
                      ? t('aiRag.scopeSelectedCount', {
                          count: selectedKbIds.length,
                          total: knowledgeBases.length,
                        })
                      : t('aiRag.scopeAllVisible', { count: knowledgeBases.length })
                  }}
                </span>
              </div>
            </el-tooltip>

            <div class="flex items-center gap-2 shrink-0">
              <button
                v-if="knowledgeBases.length > 0 && selectedKbIds.length < knowledgeBases.length"
                type="button"
                class="font-medium hover:underline cursor-pointer"
                style="color: var(--bf-accent);"
                @click="selectAllKbs"
              >
                {{ t('common.selectAll') }}
              </button>
              <button
                v-if="selectedKbIds.length > 0"
                type="button"
                class="font-medium hover:underline cursor-pointer"
                style="color: var(--bf-text-muted);"
                @click="clearSelectedKbs"
              >
                {{ t('common.clearAll') }}
              </button>
            </div>
          </div>
        </div>

        <!-- KB List Items -->
        <div
          v-loading="kbsLoading"
          class="p-3 space-y-2.5 max-h-[680px] overflow-y-auto"
          style="background: var(--bf-bg-canvas);"
        >
          <div
            v-if="!kbsLoading && filteredKbs.length === 0"
            class="py-10 px-4 text-center space-y-2"
            style="color: var(--bf-text-muted);"
          >
            <BookMarked class="w-8 h-8 mx-auto opacity-40" />
            <div class="text-xs font-medium" style="color: var(--bf-text-secondary);">
              {{ t('aiRag.emptyKbs') }}
            </div>
            <p class="text-[11px] leading-relaxed">{{ t('aiRag.emptyKbsHint') }}</p>
          </div>

          <div
            v-for="kb in filteredKbs"
            :key="kb.id"
            role="button"
            tabindex="0"
            class="group rounded-xl p-3 border transition-all cursor-pointer space-y-2"
            :style="
              activeKbId === kb.id
                ? 'background: var(--bf-bg-surface); border-color: color-mix(in srgb, var(--bf-accent) 55%, transparent); box-shadow: 0 2px 10px -4px color-mix(in srgb, var(--bf-accent) 28%, transparent);'
                : 'background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);'
            "
            @click="selectActiveKb(kb)"
            @keyup.enter="selectActiveKb(kb)"
          >
            <!-- Top Row: Checkbox + Name + Edit/Delete -->
            <div class="flex items-start gap-2.5">
              <div class="pt-0.5 shrink-0" @click.stop>
                <el-checkbox
                  :model-value="isKbChecked(kb.id)"
                  @change="toggleKbSelection(kb.id)"
                />
              </div>

              <div class="min-w-0 flex-1">
                <div class="flex items-center justify-between gap-1.5">
                  <span
                    class="text-sm font-semibold truncate"
                    :style="activeKbId === kb.id ? 'color: var(--bf-accent);' : 'color: var(--bf-text-primary);'"
                  >
                    {{ kb.kbName }}
                  </span>

                  <div class="flex items-center gap-0.5 shrink-0" @click.stop>
                    <el-button
                      v-permission="'ai:rag:write'"
                      link
                      type="primary"
                      size="small"
                      :title="t('common.edit')"
                      @click="openEditKbDialog(kb)"
                    >
                      <Pencil class="w-3.5 h-3.5" />
                    </el-button>

                    <span v-permission="'ai:rag:write'" class="inline-flex">
                      <el-popconfirm
                        :title="t('aiRag.deleteKbConfirm', { name: kb.kbName })"
                        :confirm-button-text="t('common.confirm')"
                        :cancel-button-text="t('common.cancel')"
                        @confirm="handleDeleteKb(kb)"
                      >
                        <template #reference>
                          <el-button link type="danger" size="small" :title="t('common.delete')">
                            <Trash2 class="w-3.5 h-3.5" />
                          </el-button>
                        </template>
                      </el-popconfirm>
                    </span>
                  </div>
                </div>

                <div class="font-mono text-[11px] truncate mt-0.5" style="color: var(--bf-text-muted);">
                  {{ kb.kbCode }}
                </div>
              </div>
            </div>

            <!-- Visibility Scope & Department / Allowed Roles Badges -->
            <div class="flex flex-wrap items-center gap-1.5 pl-6">
              <span
                class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[11px] font-medium border"
                :class="visibilityBadgeClass(kb.visibilityScope)"
              >
                <component :is="visibilityIcon(kb.visibilityScope)" class="w-3 h-3 shrink-0" />
                {{ visibilityLabel(kb.visibilityScope) }}
              </span>

              <span
                v-if="kb.departmentId !== null && kb.departmentId !== undefined"
                class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded-md text-[10px] border max-w-[160px] truncate"
                style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
              >
                <Building2 class="w-2.5 h-2.5 shrink-0" />
                <span class="truncate">{{ formatDepartment(kb.departmentId) }}</span>
              </span>

              <span
                v-for="role in normalizeAllowedRoles(kb.allowedRoles)"
                :key="role"
                class="inline-flex items-center px-1.5 py-0.5 rounded-md text-[10px] font-mono border border-violet-500/25 bg-violet-500/5 text-violet-600 dark:text-violet-400"
              >
                {{ role }}
              </span>
            </div>

            <!-- Description -->
            <p
              v-if="kb.description"
              class="pl-6 text-xs leading-relaxed line-clamp-2"
              style="color: var(--bf-text-secondary);"
            >
              {{ kb.description }}
            </p>

            <!-- Metrics Footer -->
            <div
              class="pl-6 pt-2 border-t flex items-center justify-between gap-2 text-[11px]"
              style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
            >
              <div class="flex items-center gap-2 font-mono">
                <span class="inline-flex items-center gap-1">
                  <FileText class="w-3 h-3" />
                  {{ t('aiRag.docsMetric', { count: kb.documentCount ?? 0 }) }}
                </span>
                <span>·</span>
                <span class="inline-flex items-center gap-1">
                  <Layers class="w-3 h-3" />
                  {{ t('aiRag.chunksMetric', { count: kb.chunkCount ?? 0 }) }}
                </span>
              </div>

              <button
                type="button"
                class="text-[11px] font-medium hover:underline cursor-pointer"
                style="color: var(--bf-accent);"
                @click.stop="selectActiveKb(kb, true)"
              >
                {{ t('aiRag.manageDocsAction') }} →
              </button>
            </div>
          </div>
        </div>
      </aside>

      <!-- ================================================================ -->
      <!-- Center/Right Zone: 3-Tab RAG Workbench                           -->
      <!-- ================================================================ -->
      <section class="flex-1 min-w-0 w-full bf-card p-5">
        <el-tabs v-model="activeTab">
          <!-- ============================================================ -->
          <!-- Tab 1: Permission-Aware QA & Citation Grounding              -->
          <!-- ============================================================ -->
          <el-tab-pane name="qa">
            <template #label>
              <span class="inline-flex items-center gap-1.5">
                <Sparkles class="w-3.5 h-3.5" />
                <span>{{ t('aiRag.tabQa') }}</span>
              </span>
            </template>

            <div class="space-y-4 pt-2">
              <!-- Control Strip: Scope, Top-K, Provider, Model, Vector Engine -->
              <div
                class="p-3.5 rounded-xl border flex flex-wrap items-center gap-2.5 justify-between"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div class="flex flex-wrap items-center gap-2">
                  <!-- Top-K Selector -->
                  <div class="inline-flex items-center gap-1.5 text-xs">
                    <span class="font-medium" style="color: var(--bf-text-secondary);">
                      {{ t('aiRag.qaTopK') }}
                    </span>
                    <el-select v-model="qaTopK" size="small" class="!w-20">
                      <el-option v-for="k in [3, 5, 8, 10, 15]" :key="k" :label="`Top ${k}`" :value="k" />
                    </el-select>
                  </div>

                  <!-- Provider Selector -->
                  <el-select
                    v-model="qaProviderCode"
                    size="small"
                    class="!w-44"
                    clearable
                    :placeholder="t('aiRag.qaProvider')"
                  >
                    <el-option :label="t('aiRag.qaAutoRoute')" value="" />
                    <el-option
                      v-for="provider in enabledProviders"
                      :key="provider.providerCode"
                      :label="`${provider.providerName} (P${provider.priority})`"
                      :value="provider.providerCode"
                    />
                  </el-select>

                  <!-- Model Override -->
                  <el-input
                    v-model="qaModelName"
                    size="small"
                    class="!w-48"
                    clearable
                    :placeholder="t('aiRag.qaModelPlaceholder')"
                  >
                    <template #prefix>
                      <Cpu class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
                    </template>
                  </el-input>

                  <!-- SSE Streaming Toggle -->
                  <div
                    class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg border text-xs"
                    style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
                  >
                    <Radio
                      v-if="qaStreaming"
                      class="w-3.5 h-3.5"
                      style="color: var(--bf-accent);"
                    />
                    <Zap v-else class="w-3.5 h-3.5 text-amber-500" />
                    <span class="font-medium" style="color: var(--bf-text-secondary);">
                      {{ qaStreaming ? t('aiRag.qaStreamMode') : t('aiRag.qaSyncMode') }}
                    </span>
                    <el-switch v-model="qaStreaming" size="small" />
                  </div>
                </div>

                <!-- Selected KB Scope Pill Summary -->
                <div class="flex flex-wrap items-center gap-1.5 text-xs">
                  <span style="color: var(--bf-text-muted);">{{ t('aiRag.scopeLabel') }}:</span>
                  <template v-if="selectedKbObjects.length > 0">
                    <el-tag
                      v-for="kb in selectedKbObjects"
                      :key="kb.id"
                      size="small"
                      closable
                      effect="plain"
                      @close="toggleKbSelection(kb.id)"
                    >
                      {{ kb.kbName }}
                    </el-tag>
                  </template>
                  <el-tag v-else size="small" type="info" effect="plain">
                    {{ t('aiRag.scopeAllVisible', { count: knowledgeBases.length }) }}
                  </el-tag>
                </div>
              </div>

              <!-- Question Input Composer -->
              <div
                class="rounded-xl border p-3.5 space-y-3"
                style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
              >
                <el-input
                  v-model="qaQuestion"
                  type="textarea"
                  :rows="3"
                  resize="none"
                  :disabled="qaLoading"
                  :placeholder="t('aiRag.qaQuestionPlaceholder')"
                  @keydown="handleQaKeydown"
                />

                <div class="flex flex-wrap items-center justify-between gap-2">
                  <div class="flex flex-wrap items-center gap-2 text-[11px]" style="color: var(--bf-text-muted);">
                    <span class="inline-flex items-center gap-1 text-emerald-600 dark:text-emerald-400 font-medium">
                      <ShieldCheck class="w-3.5 h-3.5" />
                      {{ t('aiRag.rbacScopePill') }}
                    </span>
                    <span>·</span>
                    <span>
                      {{ t('aiRag.rbacDeptLabel') }}: {{ currentUserDeptLabel }}
                    </span>
                  </div>

                  <div class="flex items-center gap-2">
                    <el-button
                      v-if="qaTurns.length > 0"
                      size="small"
                      text
                      @click="clearQaHistory"
                    >
                      {{ t('aiRag.qaClearHistory') }}
                    </el-button>
                    <el-button
                      v-if="qaLoading && qaStreaming"
                      type="danger"
                      plain
                      size="small"
                      @click="stopQaStream"
                    >
                      <Square class="w-3.5 h-3.5 mr-1 fill-current" />
                      {{ t('aiChat.stop') }}
                    </el-button>
                    <el-button
                      v-else
                      type="primary"
                      :loading="qaLoading"
                      :disabled="!qaQuestion.trim()"
                      @click="handleRunQa()"
                    >
                      <Send v-if="!qaLoading" class="w-3.5 h-3.5 mr-1.5" />
                      {{ qaLoading ? t('aiRag.qaAsking') : t('aiRag.qaAskButton') }}
                    </el-button>
                  </div>
                </div>
              </div>

              <!-- Recent Session Turn Switcher -->
              <div v-if="qaTurns.length > 1" class="flex flex-wrap items-center gap-1.5 text-xs">
                <span class="font-medium mr-1" style="color: var(--bf-text-muted);">
                  {{ t('aiRag.qaRecentTurns', { count: qaTurns.length }) }}:
                </span>
                <button
                  v-for="turn in qaTurns"
                  :key="turn.id"
                  type="button"
                  class="px-2.5 py-1 rounded-lg border text-xs max-w-[220px] truncate cursor-pointer transition-colors"
                  :style="
                    activeQaTurn?.id === turn.id
                      ? 'background: var(--bf-accent-soft); border-color: var(--bf-accent); color: var(--bf-accent);'
                      : 'background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);'
                  "
                  @click="activeTurnId = turn.id"
                >
                  {{ turn.question }}
                </button>
              </div>

              <!-- Empty Welcome State with Quick Starters -->
              <div
                v-if="!activeQaTurn && !qaLoading"
                class="rounded-2xl border p-6 sm:p-8 text-center space-y-5"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div
                  class="w-12 h-12 mx-auto rounded-2xl flex items-center justify-center text-white shadow-sm"
                  style="background: linear-gradient(135deg, #2563eb, #0ea5e9);"
                >
                  <BookMarked class="w-6 h-6" />
                </div>

                <div class="max-w-xl mx-auto space-y-1.5">
                  <h2 class="text-base font-bold" style="color: var(--bf-text-primary);">
                    {{ t('aiRag.qaWelcomeTitle') }}
                  </h2>
                  <p class="text-xs leading-relaxed" style="color: var(--bf-text-secondary);">
                    {{ t('aiRag.qaWelcomeSubtitle') }}
                  </p>
                </div>

                <div class="grid grid-cols-1 md:grid-cols-3 gap-3 text-left pt-1">
                  <button
                    v-for="starter in qaStarterCards"
                    :key="starter.key"
                    type="button"
                    class="p-3.5 rounded-xl border transition-all cursor-pointer hover:shadow-sm"
                    style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
                    @click="handleRunQa(starter.prompt)"
                  >
                    <div class="flex items-center gap-1.5 text-xs font-semibold mb-1.5" style="color: var(--bf-accent);">
                      <Sparkles class="w-3.5 h-3.5 shrink-0" />
                      <span>{{ starter.title }}</span>
                    </div>
                    <p class="text-xs leading-relaxed line-clamp-2" style="color: var(--bf-text-secondary);">
                      {{ starter.prompt }}
                    </p>
                  </button>
                </div>
              </div>

              <!-- Loading Skeleton -->
              <div
                v-else-if="qaLoading && !activeQaTurn?.isStreaming"
                class="rounded-2xl border p-6 space-y-4"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div class="flex items-center gap-2 text-xs font-medium" style="color: var(--bf-accent);">
                  <Sparkles class="w-4 h-4 animate-pulse" />
                  <span>{{ t('aiRag.qaAsking') }}</span>
                </div>
                <el-skeleton :rows="4" animated />
              </div>

              <!-- Grounded Answer + Numbered Citation Cards -->
              <div v-else-if="activeQaTurn" class="space-y-5">
                <!-- Question Pill Echo -->
                <div
                  class="px-4 py-3 rounded-xl border flex items-start gap-2.5"
                  style="background: var(--bf-accent-soft); border-color: color-mix(in srgb, var(--bf-accent) 28%, transparent);"
                >
                  <Quote class="w-4 h-4 shrink-0 mt-0.5" style="color: var(--bf-accent);" />
                  <div class="min-w-0 flex-1">
                    <div class="text-sm font-semibold" style="color: var(--bf-text-primary);">
                      {{ activeQaTurn.question }}
                    </div>
                    <div class="text-[11px] font-mono mt-0.5" style="color: var(--bf-text-muted);">
                      {{ formatDateTime(activeQaTurn.createdAt) }} · Top-{{ activeQaTurn.topK }} ·
                      {{ formatDurationMs(activeQaTurn.latencyMs) }}
                    </div>
                  </div>
                </div>

                <!-- Answer Card -->
                <div
                  class="rounded-2xl border overflow-hidden"
                  style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
                >
                  <div
                    class="px-4 py-3 border-b flex flex-wrap items-center justify-between gap-2"
                    style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
                  >
                    <div class="flex flex-wrap items-center gap-2">
                      <span class="text-xs font-semibold flex items-center gap-1.5" style="color: var(--bf-text-primary);">
                        <Sparkles class="w-3.5 h-3.5" style="color: var(--bf-accent);" />
                        {{ t('aiRag.qaAnswerTitle') }}
                      </span>

                      <span
                        v-if="activeQaTurn.response.providerCode || activeQaTurn.response.modelName"
                        class="bf-mono-pill !text-[11px]"
                      >
                        <Cpu class="w-3 h-3 mr-1" style="color: var(--bf-accent);" />
                        {{ activeQaTurn.response.providerCode ? `${activeQaTurn.response.providerCode} / ` : '' }}{{ activeQaTurn.response.modelName || '-' }}
                      </span>

                      <span
                        class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[11px] font-mono font-medium border"
                        :class="vectorEngineBadgeClass(activeQaTurn.response.vectorEngine)"
                      >
                        <Database class="w-3 h-3" />
                        {{ activeQaTurn.response.vectorEngine }}
                      </span>

                      <span class="bf-mono-pill !text-[11px]">
                        {{ t('aiRag.qaRetrievedBadge', { count: activeQaTurn.response.retrievedCount ?? activeQaTurn.response.citations.length }) }}
                      </span>

                      <span v-if="activeQaTurn.response.eventLogId" class="bf-mono-pill !text-[11px]">
                        {{ t('aiRag.qaEventLogBadge', { id: activeQaTurn.response.eventLogId }) }}
                      </span>
                    </div>

                    <el-button
                      size="small"
                      text
                      @click="copyText(activeQaTurn.response.answer, `answer-${activeQaTurn.id}`)"
                    >
                      <Check
                        v-if="copiedMarker === `answer-${activeQaTurn.id}`"
                        class="w-3.5 h-3.5 mr-1 text-emerald-500"
                      />
                      <Copy v-else class="w-3.5 h-3.5 mr-1" />
                      {{ t('aiRag.copyAnswer') }}
                    </el-button>
                  </div>

                  <!-- XSS-Safe Markdown Answer -->
                  <div class="p-5 space-y-3">
                    <details
                      v-if="activeQaTurn.reasoning"
                      :open="activeQaTurn.isStreaming && !activeQaTurn.response.answer"
                      class="rounded-lg border px-3 py-2 text-xs"
                      style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                    >
                      <summary class="cursor-pointer select-none font-medium flex items-center justify-between gap-2">
                        <span>{{ t('aiChat.reasoningPanelTitle') }}</span>
                        <span class="font-mono text-[11px]" style="color: var(--bf-text-muted);">
                          {{ t('aiChat.reasoningChars', { count: activeQaTurn.reasoning.length }) }}
                        </span>
                      </summary>
                      <div class="mt-2 pt-2 border-t whitespace-pre-wrap leading-relaxed" style="border-color: var(--bf-border-subtle);">
                        {{ activeQaTurn.reasoning }}
                      </div>
                    </details>
                    <div
                      v-if="activeQaTurn.isStreaming && !activeQaTurn.response.answer && !activeQaTurn.reasoning"
                      class="flex items-center gap-2 text-xs py-1"
                      style="color: var(--bf-text-muted);"
                    >
                      <Sparkles class="w-3.5 h-3.5 animate-pulse" style="color: var(--bf-accent);" />
                      <span>{{ t('aiRag.qaAsking') }}</span>
                    </div>
                    <div v-else-if="activeQaTurn.response.answer || activeQaTurn.isStreaming" class="bf-markdown">
                      <!-- eslint-disable-next-line vue/no-v-html -->
                      <div v-html="renderSafeMarkdown(activeQaTurn.response.answer)" />
                      <span v-if="activeQaTurn.isStreaming" class="bf-stream-cursor" />
                    </div>

                    <!-- Inline Citation Quick-Jump Chips -->
                    <div
                      v-if="activeQaTurn.response.citations.length > 0"
                      class="mt-4 pt-3 border-t flex flex-wrap items-center gap-1.5"
                      style="border-color: var(--bf-border-subtle);"
                    >
                      <span class="text-[11px] font-medium mr-1" style="color: var(--bf-text-muted);">
                        {{ t('aiRag.qaCitationsTitle') }}:
                      </span>
                      <button
                        v-for="(citation, idx) in activeQaTurn.response.citations"
                        :key="`jump-${citation.chunkId}-${idx}`"
                        type="button"
                        class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[11px] font-medium border cursor-pointer transition-colors hover:opacity-85"
                        style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle); color: var(--bf-text-primary);"
                        @click="jumpToCitation(idx)"
                      >
                        <span class="font-mono font-bold" style="color: var(--bf-accent);">[{{ citation.index ?? idx + 1 }}]</span>
                        <span class="max-w-[160px] truncate">{{ citation.documentTitle }}</span>
                        <span class="font-mono text-[10px]" style="color: var(--bf-text-muted);">
                          {{ scoreToPercent(citation.score) }}%
                        </span>
                      </button>
                    </div>
                  </div>
                </div>

                <!-- Numbered Citation Cards -->
                <div class="space-y-3">
                  <div class="flex flex-wrap items-center justify-between gap-2">
                    <div class="flex items-center gap-2">
                      <span class="text-sm font-semibold" style="color: var(--bf-text-primary);">
                        {{ t('aiRag.qaCitationsTitle') }}
                      </span>
                      <span class="bf-mono-pill !text-[11px]">
                        {{ t('aiRag.qaCitationsCount', { count: activeQaTurn.response.citations.length }) }}
                      </span>
                    </div>

                    <div v-if="activeQaTurn.response.citations.length > 0" class="flex items-center gap-2 text-xs">
                      <el-button
                        size="small"
                        text
                        @click="setAllCitationsExpanded(activeQaTurn.id, activeQaTurn.response.citations, true)"
                      >
                        {{ t('common.expandAll') }}
                      </el-button>
                      <el-button
                        size="small"
                        text
                        @click="setAllCitationsExpanded(activeQaTurn.id, activeQaTurn.response.citations, false)"
                      >
                        {{ t('common.collapseAll') }}
                      </el-button>
                    </div>
                  </div>

                  <div
                    v-if="activeQaTurn.response.citations.length === 0"
                    class="rounded-xl border p-4 flex items-start gap-2.5 text-xs"
                    style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                  >
                    <AlertCircle class="w-4 h-4 shrink-0 text-amber-500 mt-0.5" />
                    <span>{{ t('aiRag.qaNoCitations') }}</span>
                  </div>

                  <div v-else class="grid grid-cols-1 gap-3">
                    <article
                      v-for="(citation, idx) in activeQaTurn.response.citations"
                      :id="`bf-rag-citation-${activeQaTurn.id}-${idx}`"
                      :key="snippetKey(activeQaTurn.id, citation, idx)"
                      class="rounded-xl border p-4 space-y-3 transition-colors"
                      style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
                    >
                      <div class="flex flex-wrap items-start justify-between gap-3">
                        <div class="flex items-start gap-2.5 min-w-0 flex-1">
                          <span
                            class="w-6 h-6 rounded-lg flex items-center justify-center text-xs font-mono font-bold text-white shrink-0 mt-0.5"
                            style="background: var(--bf-accent);"
                          >
                            {{ citation.index ?? idx + 1 }}
                          </span>

                          <div class="min-w-0 flex-1 space-y-1.5">
                            <div class="flex flex-wrap items-center gap-2">
                              <span class="text-sm font-semibold break-words" style="color: var(--bf-text-primary);">
                                {{ citation.documentTitle }}
                              </span>
                              <span class="bf-mono-pill !text-[10px]">
                                {{ kbMap.get(citation.kbId)?.kbName || `KB #${citation.kbId}` }}
                              </span>
                              <span class="font-mono text-[11px]" style="color: var(--bf-text-muted);">
                                {{ t('aiRag.docBadge', { id: citation.documentId }) }} ·
                                {{ t('aiRag.chunkBadge', { id: citation.chunkId }) }}
                              </span>
                            </div>

                            <div class="flex flex-wrap items-center gap-1.5">
                              <span
                                class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[11px] font-medium border"
                                :class="visibilityBadgeClass(citation.visibilityScope)"
                              >
                                <component :is="visibilityIcon(citation.visibilityScope)" class="w-3 h-3" />
                                {{ visibilityLabel(citation.visibilityScope) }}
                              </span>

                              <span
                                v-if="citation.departmentId !== null && citation.departmentId !== undefined"
                                class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[11px] border"
                                style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                              >
                                <Building2 class="w-3 h-3" />
                                {{ formatDepartment(citation.departmentId) }}
                              </span>
                            </div>
                          </div>
                        </div>

                        <!-- Cosine Similarity Percentage Bar -->
                        <el-tooltip
                          :content="t('aiRag.rawScoreTooltip', { score: formatRawScore(citation.score) })"
                          placement="top"
                        >
                          <div class="w-36 sm:w-44 shrink-0 space-y-1">
                            <div class="flex items-center justify-between text-[11px]">
                              <span style="color: var(--bf-text-muted);">{{ t('aiRag.similarity') }}</span>
                              <span class="font-mono font-semibold" style="color: var(--bf-text-primary);">
                                {{ scoreToPercent(citation.score) }}%
                              </span>
                            </div>
                            <div
                              class="h-2 w-full rounded-full overflow-hidden"
                              style="background: var(--bf-bg-subtle);"
                            >
                              <div
                                class="h-full rounded-full transition-all duration-300"
                                :style="{
                                  width: `${scoreToPercent(citation.score)}%`,
                                  backgroundColor: scoreBarColor(citation.score),
                                }"
                              />
                            </div>
                          </div>
                        </el-tooltip>
                      </div>

                      <!-- Expandable Chunk Snippet -->
                      <div
                        class="rounded-lg border p-3 space-y-2"
                        style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
                      >
                        <p
                          class="text-xs leading-relaxed whitespace-pre-wrap break-words"
                          :class="
                            isSnippetExpanded(snippetKey(activeQaTurn.id, citation, idx))
                              ? ''
                              : 'line-clamp-3'
                          "
                          style="color: var(--bf-text-secondary);"
                        >
                          {{ citation.snippet || citation.content || '' }}
                        </p>

                        <div class="flex items-center justify-between pt-1">
                          <button
                            type="button"
                            class="inline-flex items-center gap-1 text-[11px] font-medium cursor-pointer hover:underline"
                            style="color: var(--bf-accent);"
                            @click="toggleSnippet(snippetKey(activeQaTurn.id, citation, idx))"
                          >
                            <ChevronUp
                              v-if="isSnippetExpanded(snippetKey(activeQaTurn.id, citation, idx))"
                              class="w-3.5 h-3.5"
                            />
                            <ChevronDown v-else class="w-3.5 h-3.5" />
                            {{
                              isSnippetExpanded(snippetKey(activeQaTurn.id, citation, idx))
                                ? t('aiRag.collapseSnippet')
                                : t('aiRag.expandSnippet')
                            }}
                          </button>

                          <button
                            type="button"
                            class="inline-flex items-center gap-1 text-[11px] cursor-pointer hover:opacity-80"
                            style="color: var(--bf-text-muted);"
                            @click="copyText(citation.snippet || citation.content || '', snippetKey(activeQaTurn.id, citation, idx))"
                          >
                            <Check
                              v-if="copiedMarker === snippetKey(activeQaTurn.id, citation, idx)"
                              class="w-3 h-3 text-emerald-500"
                            />
                            <Copy v-else class="w-3 h-3" />
                            {{ t('aiRag.copySnippet') }}
                          </button>
                        </div>
                      </div>
                    </article>
                  </div>
                </div>
              </div>
            </div>
          </el-tab-pane>

          <!-- ============================================================ -->
          <!-- Tab 2: Documents Management                                  -->
          <!-- ============================================================ -->
          <el-tab-pane name="documents">
            <template #label>
              <span class="inline-flex items-center gap-1.5">
                <FileText class="w-3.5 h-3.5" />
                <span>{{ t('aiRag.tabDocuments') }}</span>
                <span
                  v-if="activeKb"
                  class="px-1.5 py-0.2 rounded text-[10px] font-mono"
                  style="background: var(--bf-bg-subtle); color: var(--bf-text-secondary);"
                >
                  {{ documents.length }}
                </span>
              </span>
            </template>

            <div class="space-y-4 pt-2">
              <div
                v-if="!activeKb"
                class="rounded-xl border p-10 text-center space-y-2"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
              >
                <FileText class="w-8 h-8 mx-auto opacity-40" />
                <div class="text-sm font-medium" style="color: var(--bf-text-secondary);">
                  {{ t('aiRag.noKbSelected') }}
                </div>
              </div>

              <template v-else>
                <!-- Selected KB Context Summary Banner -->
                <div
                  class="p-4 rounded-xl border flex flex-wrap items-center justify-between gap-3"
                  style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
                >
                  <div class="space-y-1 min-w-0">
                    <div class="flex flex-wrap items-center gap-2">
                      <span class="text-xs font-medium" style="color: var(--bf-text-muted);">
                        {{ t('aiRag.selectedKbLabel') }}:
                      </span>
                      <span class="text-sm font-bold" style="color: var(--bf-text-primary);">
                        {{ activeKb.kbName }}
                      </span>
                      <span class="bf-mono-pill !text-[11px]">{{ activeKb.kbCode }}</span>
                      <span
                        class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[11px] font-medium border"
                        :class="visibilityBadgeClass(activeKb.visibilityScope)"
                      >
                        <component :is="visibilityIcon(activeKb.visibilityScope)" class="w-3 h-3" />
                        {{ visibilityLabel(activeKb.visibilityScope) }}
                      </span>
                    </div>

                    <div class="flex flex-wrap items-center gap-3 text-xs" style="color: var(--bf-text-secondary);">
                      <span>{{ t('aiRag.chunkSpec', { size: activeKb.chunkSize, overlap: activeKb.chunkOverlap }) }}</span>
                      <span>·</span>
                      <span>{{ t('aiRag.docsMetric', { count: activeKb.documentCount ?? documents.length }) }}</span>
                      <span>·</span>
                      <span>{{ t('aiRag.chunksMetric', { count: activeKb.chunkCount ?? 0 }) }}</span>
                      <template v-if="activeKb.departmentId !== null && activeKb.departmentId !== undefined">
                        <span>·</span>
                        <span>{{ formatDepartment(activeKb.departmentId) }}</span>
                      </template>
                    </div>
                  </div>

                  <div class="flex flex-wrap items-center gap-2">
                    <el-button
                      v-permission="'ai:rag:write'"
                      type="primary"
                      plain
                      size="small"
                      @click="openTextDocDialog"
                    >
                      <Plus class="w-3.5 h-3.5 mr-1" />
                      {{ t('aiRag.addTextDoc') }}
                    </el-button>
                    <el-button
                      v-permission="'ai:rag:write'"
                      type="primary"
                      size="small"
                      @click="openUploadDocDialog"
                    >
                      <Upload class="w-3.5 h-3.5 mr-1" />
                      {{ t('aiRag.uploadFileDoc') }}
                    </el-button>
                  </div>
                </div>

                <!-- Documents Filter & Refresh -->
                <div class="flex flex-wrap items-center gap-3">
                  <el-input
                    v-model="docKeyword"
                    size="small"
                    clearable
                    class="!w-72"
                    :placeholder="t('aiRag.searchDocsPlaceholder')"
                  >
                    <template #prefix>
                      <Search class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
                    </template>
                  </el-input>

                  <el-button size="small" class="ml-auto" :loading="docsLoading" @click="fetchDocuments(activeKb.id)">
                    <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                    {{ t('common.refresh') }}
                  </el-button>
                </div>

                <!-- Documents Table -->
                <el-table
                  v-loading="docsLoading"
                  :data="filteredDocuments"
                  row-key="id"
                  class="w-full"
                  :empty-text="t('aiRag.emptyDocs')"
                >
                  <el-table-column :label="t('aiRag.docTitle')" min-width="155">
                    <template #default="{ row }">
                      <div class="flex items-start gap-2 min-w-0">
                        <FileText class="w-4 h-4 shrink-0 mt-0.5" style="color: var(--bf-accent);" />
                        <div class="min-w-0">
                          <div class="text-sm font-medium truncate" :title="row.title" style="color: var(--bf-text-primary);">
                            {{ row.title }}
                          </div>
                          <div
                            class="text-[11px] font-mono truncate"
                            style="color: var(--bf-text-muted);"
                          >
                            <template v-if="row.fileName || row.originalFilename">
                              {{ row.fileName || row.originalFilename }} ·
                            </template>
                            {{ formatDateTime(row.createdAt) }}
                          </div>
                        </div>
                      </div>
                    </template>
                  </el-table-column>

                  <el-table-column :label="t('aiRag.docSource')" width="94">
                    <template #default="{ row }">
                      <el-tag size="small" effect="plain" class="font-mono">
                        {{ row.sourceType || 'TEXT' }}
                      </el-tag>
                    </template>
                  </el-table-column>

                  <el-table-column :label="t('aiRag.docScope')" min-width="115">
                    <template #default="{ row }">
                      <div class="flex flex-wrap items-center gap-1">
                        <span
                          class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded-md text-[11px] font-medium border"
                          :class="visibilityBadgeClass(row.visibilityScope)"
                        >
                          <component :is="visibilityIcon(row.visibilityScope)" class="w-3 h-3" />
                          {{ visibilityLabel(row.visibilityScope) }}
                        </span>

                        <span
                          v-if="row.departmentId !== null && row.departmentId !== undefined"
                          class="text-[11px] font-mono"
                          style="color: var(--bf-text-muted);"
                        >
                          {{ formatDepartment(row.departmentId) }}
                        </span>

                        <span
                          v-for="role in normalizeAllowedRoles(row.allowedRoles)"
                          :key="role"
                          class="px-1.5 py-0.5 rounded text-[10px] font-mono border border-violet-500/25 bg-violet-500/5 text-violet-600 dark:text-violet-400"
                        >
                          {{ role }}
                        </span>
                      </div>
                    </template>
                  </el-table-column>

                  <el-table-column :label="t('aiRag.docChunks')" width="68" align="right">
                    <template #default="{ row }">
                      <span class="bf-mono-pill !text-[11px]">{{ row.chunkCount ?? 0 }}</span>
                    </template>
                  </el-table-column>

                  <el-table-column :label="t('common.status')" width="76">
                    <template #default="{ row }">
                      <el-tag :type="docStatusTagType(row.status || row.indexStatus)" size="small" effect="plain" round>
                        {{ docStatusLabel(row.status || row.indexStatus) }}
                      </el-tag>
                    </template>
                  </el-table-column>

                  <el-table-column :label="t('common.actions')" width="136">
                    <template #default="{ row }">
                      <div class="flex items-center gap-1.5 flex-wrap">
                        <el-button
                          link
                          type="primary"
                          size="small"
                          @click="openChunksDrawer(row)"
                        >
                          <Layers class="w-3.5 h-3.5 mr-1" />
                          {{ t('aiRag.manageChunksBtn') }}
                        </el-button>

                        <span v-permission="'ai:rag:write'" class="inline-flex">
                          <el-popconfirm
                            :title="t('aiRag.deleteDocConfirm', { title: row.title })"
                            :confirm-button-text="t('common.confirm')"
                            :cancel-button-text="t('common.cancel')"
                            @confirm="handleDeleteDoc(row)"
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
              </template>
            </div>
          </el-tab-pane>

          <!-- ============================================================ -->
          <!-- Tab 3: Vector Retrieval Inspector (Direct /rag/search)       -->
          <!-- ============================================================ -->
          <el-tab-pane name="inspector">
            <template #label>
              <span class="inline-flex items-center gap-1.5">
                <Search class="w-3.5 h-3.5" />
                <span>{{ t('aiRag.tabInspector') }}</span>
              </span>
            </template>

            <div class="space-y-4 pt-2">
              <!-- Inspector Explanation & RBAC Banner -->
              <div
                class="p-4 rounded-xl border flex flex-wrap items-start justify-between gap-3"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div class="space-y-1 max-w-2xl">
                  <div class="text-sm font-semibold flex items-center gap-1.5" style="color: var(--bf-text-primary);">
                    <Database class="w-4 h-4" style="color: var(--bf-accent);" />
                    {{ t('aiRag.inspectorTitle') }}
                  </div>
                  <p class="text-xs leading-relaxed" style="color: var(--bf-text-secondary);">
                    {{ t('aiRag.inspectorSubtitle') }}
                  </p>
                </div>

                <div class="flex flex-wrap items-center gap-1.5 text-[11px]">
                  <span class="bf-mono-pill">
                    <ShieldCheck class="w-3 h-3 mr-1 text-emerald-500" />
                    {{ authStore.roles.join(', ') || '-' }}
                  </span>
                  <span class="bf-mono-pill">
                    <Building2 class="w-3 h-3 mr-1" style="color: var(--bf-accent);" />
                    {{ currentUserDeptLabel }}
                  </span>
                </div>
              </div>

              <!-- Search Controls -->
              <div class="flex flex-wrap items-center gap-2.5">
                <el-input
                  v-model="inspectorQuery"
                  clearable
                  class="flex-1 min-w-[240px]"
                  :placeholder="t('aiRag.inspectorQueryPlaceholder')"
                  @keyup.enter="handleRunInspectorSearch"
                >
                  <template #prefix>
                    <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                  </template>
                </el-input>

                <div class="inline-flex items-center gap-1.5 text-xs">
                  <span style="color: var(--bf-text-secondary);">{{ t('aiRag.qaTopK') }}</span>
                  <el-select v-model="inspectorTopK" class="!w-24">
                    <el-option v-for="k in [1, 3, 5, 8, 10, 20]" :key="k" :label="`Top ${k}`" :value="k" />
                  </el-select>
                </div>

                <el-button
                  type="primary"
                  :loading="inspectorLoading"
                  :disabled="!inspectorQuery.trim()"
                  @click="handleRunInspectorSearch"
                >
                  <Search v-if="!inspectorLoading" class="w-4 h-4 mr-1.5" />
                  {{ inspectorLoading ? t('aiRag.inspectorRunning') : t('aiRag.inspectorRun') }}
                </el-button>
              </div>

              <!-- Active KB Scope Indicator -->
              <div class="flex flex-wrap items-center gap-1.5 text-xs">
                <span style="color: var(--bf-text-muted);">{{ t('aiRag.scopeLabel') }}:</span>
                <template v-if="selectedKbObjects.length > 0">
                  <el-tag
                    v-for="kb in selectedKbObjects"
                    :key="kb.id"
                    size="small"
                    closable
                    effect="plain"
                    @close="toggleKbSelection(kb.id)"
                  >
                    {{ kb.kbName }}
                  </el-tag>
                </template>
                <el-tag v-else size="small" type="info" effect="plain">
                  {{ t('aiRag.scopeAllVisible', { count: knowledgeBases.length }) }}
                </el-tag>
              </div>

              <!-- Inspector Summary Telemetry -->
              <div
                v-if="inspectorHasRun"
                class="px-3.5 py-2.5 rounded-xl border flex flex-wrap items-center justify-between gap-2 text-xs"
                style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
              >
                <div class="flex flex-wrap items-center gap-2">
                  <span class="font-semibold" style="color: var(--bf-text-primary);">
                    {{ t('aiRag.inspectorHitsSummary', { count: inspectorHits.length }) }}
                  </span>
                  <span
                    v-if="inspectorVectorEngine"
                    class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md font-mono font-semibold border"
                    :class="vectorEngineBadgeClass(inspectorVectorEngine)"
                  >
                    <Database class="w-3 h-3" />
                    {{ inspectorVectorEngine }}
                  </span>
                  <span v-if="inspectorHits.length > 0" class="bf-mono-pill !text-[11px]">
                    {{ t('aiRag.inspectorTopScore', { pct: inspectorTopScorePct }) }}
                  </span>
                  <span v-if="inspectorLatencyMs !== null" class="bf-mono-pill !text-[11px]">
                    {{ t('aiRag.inspectorLatency', { duration: formatDurationMs(inspectorLatencyMs) }) }}
                  </span>
                </div>

                <div v-if="inspectorHits.length > 0" class="flex items-center gap-1">
                  <el-button
                    size="small"
                    text
                    @click="setAllCitationsExpanded('inspector', inspectorHits, true)"
                  >
                    {{ t('common.expandAll') }}
                  </el-button>
                  <el-button
                    size="small"
                    text
                    @click="setAllCitationsExpanded('inspector', inspectorHits, false)"
                  >
                    {{ t('common.collapseAll') }}
                  </el-button>
                </div>
              </div>

              <!-- Idle or Empty State -->
              <div
                v-if="!inspectorHasRun && !inspectorLoading"
                class="rounded-xl border p-8 text-center space-y-3"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <Search class="w-8 h-8 mx-auto opacity-35" style="color: var(--bf-accent);" />
                <p class="text-xs max-w-lg mx-auto leading-relaxed" style="color: var(--bf-text-secondary);">
                  {{ t('aiRag.inspectorEmptyIdle') }}
                </p>
                <p class="text-[11px] max-w-lg mx-auto leading-relaxed" style="color: var(--bf-text-muted);">
                  {{ t('aiRag.inspectorVerifyTip') }}
                </p>
              </div>

              <div
                v-else-if="!inspectorLoading && inspectorHits.length === 0"
                class="rounded-xl border p-6 flex items-start gap-3 text-xs"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
              >
                <ShieldCheck class="w-5 h-5 shrink-0 text-emerald-500 mt-0.5" />
                <div class="space-y-1">
                  <p class="font-medium" style="color: var(--bf-text-primary);">
                    {{ t('aiRag.inspectorEmptyNoHits') }}
                  </p>
                  <p style="color: var(--bf-text-muted);">{{ t('aiRag.inspectorVerifyTip') }}</p>
                </div>
              </div>

              <!-- Inspector Vector Hit Cards -->
              <div v-else v-loading="inspectorLoading" class="space-y-3">
                <article
                  v-for="(hit, idx) in inspectorHits"
                  :key="snippetKey('inspector', hit, idx)"
                  class="rounded-xl border p-4 space-y-3"
                  style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
                >
                  <div class="flex flex-wrap items-start justify-between gap-3">
                    <div class="flex items-start gap-2.5 min-w-0 flex-1">
                      <span
                        class="w-7 h-7 rounded-lg flex items-center justify-center text-xs font-mono font-bold border shrink-0"
                        style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-accent);"
                      >
                        #{{ idx + 1 }}
                      </span>

                      <div class="min-w-0 flex-1 space-y-1.5">
                        <div class="flex flex-wrap items-center gap-2">
                          <span class="text-sm font-semibold break-words" style="color: var(--bf-text-primary);">
                            {{ hit.documentTitle }}
                          </span>
                          <span class="bf-mono-pill !text-[10px]">
                            {{ kbMap.get(hit.kbId)?.kbName || `KB #${hit.kbId}` }}
                          </span>
                        </div>

                        <div class="flex flex-wrap items-center gap-1.5 text-[11px]">
                          <span
                            class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md font-medium border"
                            :class="visibilityBadgeClass(hit.visibilityScope)"
                          >
                            <component :is="visibilityIcon(hit.visibilityScope)" class="w-3 h-3" />
                            {{ visibilityLabel(hit.visibilityScope) }}
                          </span>

                          <span
                            v-if="hit.departmentId !== null && hit.departmentId !== undefined"
                            class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md border"
                            style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                          >
                            <Building2 class="w-3 h-3" />
                            {{ formatDepartment(hit.departmentId) }}
                          </span>

                          <span class="font-mono inline-flex items-center gap-1" style="color: var(--bf-text-muted);">
                            <Hash class="w-3 h-3" />
                            {{ t('aiRag.docBadge', { id: hit.documentId }) }} /
                            {{ t('aiRag.chunkBadge', { id: hit.chunkId }) }}
                          </span>
                        </div>
                      </div>
                    </div>

                    <!-- Exact Score & Progress Bar -->
                    <div class="w-44 shrink-0 space-y-1">
                      <div class="flex items-center justify-between text-[11px]">
                        <span class="font-mono" style="color: var(--bf-text-muted);">
                          cos={{ formatRawScore(hit.score) }}
                        </span>
                        <span class="font-mono font-bold" style="color: var(--bf-text-primary);">
                          {{ scoreToPercent(hit.score) }}%
                        </span>
                      </div>
                      <div class="h-2 w-full rounded-full overflow-hidden" style="background: var(--bf-bg-subtle);">
                        <div
                          class="h-full rounded-full transition-all duration-300"
                          :style="{
                            width: `${scoreToPercent(hit.score)}%`,
                            backgroundColor: scoreBarColor(hit.score),
                          }"
                        />
                      </div>
                    </div>
                  </div>

                  <div
                    class="rounded-lg border p-3 space-y-2"
                    style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
                  >
                    <p
                      class="text-xs font-mono leading-relaxed whitespace-pre-wrap break-words"
                      :class="isSnippetExpanded(snippetKey('inspector', hit, idx)) ? '' : 'line-clamp-3'"
                      style="color: var(--bf-text-secondary);"
                    >
                      {{ hit.snippet || hit.content || '' }}
                    </p>

                    <div class="flex items-center justify-between">
                      <button
                        type="button"
                        class="inline-flex items-center gap-1 text-[11px] font-medium cursor-pointer hover:underline"
                        style="color: var(--bf-accent);"
                        @click="toggleSnippet(snippetKey('inspector', hit, idx))"
                      >
                        <ChevronUp
                          v-if="isSnippetExpanded(snippetKey('inspector', hit, idx))"
                          class="w-3.5 h-3.5"
                        />
                        <ChevronDown v-else class="w-3.5 h-3.5" />
                        {{
                          isSnippetExpanded(snippetKey('inspector', hit, idx))
                            ? t('aiRag.collapseSnippet')
                            : t('aiRag.expandSnippet')
                        }}
                      </button>

                      <button
                        type="button"
                        class="inline-flex items-center gap-1 text-[11px] cursor-pointer hover:opacity-80"
                        style="color: var(--bf-text-muted);"
                        @click="copyText(hit.snippet || hit.content || '', snippetKey('inspector', hit, idx))"
                      >
                        <Check
                          v-if="copiedMarker === snippetKey('inspector', hit, idx)"
                          class="w-3 h-3 text-emerald-500"
                        />
                        <Copy v-else class="w-3 h-3" />
                        {{ t('aiRag.copySnippet') }}
                      </button>
                    </div>
                  </div>
                </article>
              </div>
            </div>
          </el-tab-pane>
        </el-tabs>
      </section>
    </div>

    <!-- ================================================================== -->
    <!-- Dialog 1: Create / Edit Knowledge Base                             -->
    <!-- ================================================================== -->
    <el-dialog
      v-model="kbDialogVisible"
      :title="isEditKb ? t('aiRag.editKb') : t('aiRag.newKb')"
      width="580px"
      destroy-on-close
    >
      <el-form ref="kbFormRef" :model="kbForm" :rules="kbRules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('aiRag.kbCode')" prop="kbCode">
            <el-input
              v-model="kbForm.kbCode"
              :disabled="isEditKb"
              :placeholder="t('aiRag.kbCodePlaceholder')"
            />
          </el-form-item>

          <el-form-item :label="t('aiRag.kbName')" prop="kbName">
            <el-input v-model="kbForm.kbName" :placeholder="t('aiRag.kbNamePlaceholder')" />
          </el-form-item>
        </div>

        <el-form-item :label="t('aiRag.description')" prop="description">
          <el-input
            v-model="kbForm.description"
            type="textarea"
            :rows="2"
            :placeholder="t('aiRag.descriptionPlaceholder')"
          />
        </el-form-item>

        <el-form-item :label="t('aiRag.visibilityScope')" prop="visibilityScope">
          <div class="grid grid-cols-1 sm:grid-cols-2 gap-2.5 w-full">
            <button
              v-for="scope in RAG_VISIBILITY_SCOPES"
              :key="scope"
              type="button"
              class="p-2.5 rounded-xl border text-left transition-all cursor-pointer"
              :style="
                kbForm.visibilityScope === scope
                  ? 'background: var(--bf-accent-soft); border-color: var(--bf-accent);'
                  : 'background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);'
              "
              @click="kbForm.visibilityScope = scope"
            >
              <div class="flex items-center gap-1.5 text-xs font-semibold" style="color: var(--bf-text-primary);">
                <component :is="visibilityIcon(scope)" class="w-3.5 h-3.5" style="color: var(--bf-accent);" />
                <span>{{ visibilityLabel(scope) }}</span>
              </div>
              <div class="text-[11px] mt-1 leading-snug" style="color: var(--bf-text-muted);">
                {{ t(`aiRag.visibility.${scope}_DESC`) }}
              </div>
            </button>
          </div>
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('aiRag.department')" prop="departmentId">
            <el-select
              v-if="deptList.length > 0"
              v-model="kbForm.departmentId"
              clearable
              filterable
              class="w-full"
              :placeholder="t('aiRag.departmentPlaceholder')"
            >
              <el-option
                v-for="dept in deptList"
                :key="dept.id"
                :label="`${dept.deptName} (#${dept.id})`"
                :value="dept.id"
              />
            </el-select>
            <el-input
              v-else
              :model-value="kbForm.departmentId == null ? '' : String(kbForm.departmentId)"
              clearable
              class="!w-full"
              :placeholder="t('aiRag.departmentIdPlaceholder')"
              @update:model-value="
                (val: string) => {
                  const trimmed = val.trim();
                  kbForm.departmentId = trimmed === '' ? null : trimmed;
                }
              "
            />
          </el-form-item>

          <el-form-item
            v-if="kbForm.visibilityScope === 'ROLE_RESTRICTED'"
            :label="t('aiRag.allowedRoles')"
            prop="allowedRoles"
          >
            <el-select
              v-model="kbForm.allowedRoles"
              multiple
              filterable
              allow-create
              default-first-option
              class="w-full"
              :placeholder="t('aiRag.allowedRolesPlaceholder')"
            >
              <el-option
                v-for="code in roleCodeOptions"
                :key="code"
                :label="code"
                :value="code"
              />
            </el-select>
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('aiRag.chunkSize')" prop="chunkSize">
            <el-input-number
              v-model="kbForm.chunkSize"
              :min="100"
              :max="4000"
              :step="50"
              controls-position="right"
              class="!w-full"
            />
          </el-form-item>

          <el-form-item :label="t('aiRag.chunkOverlap')" prop="chunkOverlap">
            <el-input-number
              v-model="kbForm.chunkOverlap"
              :min="0"
              :max="1000"
              :step="10"
              controls-position="right"
              class="!w-full"
            />
          </el-form-item>
        </div>
      </el-form>

      <template #footer>
        <el-button @click="kbDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="kbSaving" @click="handleSaveKb">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ================================================================== -->
    <!-- Dialog 2: Add Text / Markdown Document                             -->
    <!-- ================================================================== -->
    <el-dialog
      v-model="textDialogVisible"
      :title="t('aiRag.addTextDoc')"
      width="640px"
      destroy-on-close
    >
      <el-form ref="textFormRef" :model="textForm" :rules="textRules" label-position="top">
        <el-form-item :label="t('aiRag.docTitle')" prop="title">
          <el-input v-model="textForm.title" :placeholder="t('aiRag.docTitlePlaceholder')" />
        </el-form-item>

        <el-form-item :label="t('aiRag.docContent')" prop="content">
          <el-input
            v-model="textForm.content"
            type="textarea"
            :rows="8"
            :placeholder="t('aiRag.docContentPlaceholder')"
          />
          <div class="w-full text-right text-[11px] font-mono mt-1" style="color: var(--bf-text-muted);">
            {{ t('aiRag.docContentStats', { chars: textForm.content.length, chunks: estimatedTextChunks }) }}
          </div>
        </el-form-item>

        <div
          class="p-3.5 rounded-xl border space-y-3"
          style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
        >
          <div class="text-xs font-medium" style="color: var(--bf-text-secondary);">
            {{ t('aiRag.docOverrideHint') }}
          </div>

          <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <el-form-item :label="t('aiRag.visibilityScope')" prop="visibilityScope" class="!mb-0">
              <el-select v-model="textForm.visibilityScope" class="w-full">
                <el-option
                  v-for="scope in RAG_VISIBILITY_SCOPES"
                  :key="scope"
                  :label="visibilityLabel(scope)"
                  :value="scope"
                />
              </el-select>
            </el-form-item>

            <el-form-item :label="t('aiRag.department')" prop="departmentId" class="!mb-0">
              <el-select
                v-if="deptList.length > 0"
                v-model="textForm.departmentId"
                clearable
                filterable
                class="w-full"
                :placeholder="t('aiRag.departmentPlaceholder')"
              >
                <el-option
                  v-for="dept in deptList"
                  :key="dept.id"
                  :label="`${dept.deptName} (#${dept.id})`"
                  :value="dept.id"
                />
              </el-select>
              <el-input
                v-else
                :model-value="textForm.departmentId == null ? '' : String(textForm.departmentId)"
                clearable
                class="!w-full"
                :placeholder="t('aiRag.departmentIdPlaceholder')"
                @update:model-value="
                  (val: string) => {
                    const trimmed = val.trim();
                    textForm.departmentId = trimmed === '' ? null : trimmed;
                  }
                "
              />
            </el-form-item>
          </div>

          <el-form-item
            v-if="textForm.visibilityScope === 'ROLE_RESTRICTED'"
            :label="t('aiRag.allowedRoles')"
            prop="allowedRoles"
            class="!mb-0"
          >
            <el-select
              v-model="textForm.allowedRoles"
              multiple
              filterable
              allow-create
              default-first-option
              class="w-full"
              :placeholder="t('aiRag.allowedRolesPlaceholder')"
            >
              <el-option
                v-for="code in roleCodeOptions"
                :key="code"
                :label="code"
                :value="code"
              />
            </el-select>
          </el-form-item>
        </div>
      </el-form>

      <template #footer>
        <el-button @click="textDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="textSaving" @click="handleSaveTextDoc">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ================================================================== -->
    <!-- Dialog 3: Upload File (.pdf / .docx / .xlsx / .pptx / .md / .txt)  -->
    <!-- ================================================================== -->
    <el-dialog
      v-model="uploadDialogVisible"
      :title="t('aiRag.docUploadTitle')"
      width="580px"
      destroy-on-close
    >
      <div class="space-y-4">
        <el-upload
          ref="uploadRef"
          drag
          :auto-upload="false"
          :limit="1"
          accept=".pdf,.docx,.xlsx,.pptx,.md,.txt,.html"
          :on-change="handleUploadFileChange"
          :on-remove="handleUploadFileRemove"
          :on-exceed="handleUploadExceed"
          class="w-full"
        >
          <div class="py-5 flex flex-col items-center gap-2">
            <FileUp class="w-9 h-9" style="color: var(--bf-accent);" />
            <div class="text-sm font-medium" style="color: var(--bf-text-primary);">
              {{ t('aiRag.docUploadDropHint') }}
            </div>
            <div class="text-xs px-4 text-center" style="color: var(--bf-text-muted);">
              {{ t('aiRag.docUploadDropSubHint') }}
            </div>
          </div>
        </el-upload>

        <div
          v-if="uploadSelectedFile"
          class="px-3 py-2 rounded-lg border flex items-center justify-between text-xs"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
        >
          <span class="font-medium truncate" style="color: var(--bf-text-primary);">
            {{ uploadSelectedFile.name }}
          </span>
          <span class="font-mono shrink-0 ml-2" style="color: var(--bf-text-muted);">
            {{ formatFileSize(uploadSelectedFile.size) }}
          </span>
        </div>

        <el-form label-position="top">
          <el-form-item :label="t('aiRag.docTitle')">
            <el-input v-model="uploadForm.title" :placeholder="t('aiRag.docTitleAutoHint')" />
          </el-form-item>

          <div
            class="p-3.5 rounded-xl border space-y-3"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
          >
            <div class="text-xs font-medium" style="color: var(--bf-text-secondary);">
              {{ t('aiRag.docOverrideHint') }}
            </div>

            <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <el-form-item :label="t('aiRag.visibilityScope')" class="!mb-0">
                <el-select v-model="uploadForm.visibilityScope" class="w-full">
                  <el-option
                    v-for="scope in RAG_VISIBILITY_SCOPES"
                    :key="scope"
                    :label="visibilityLabel(scope)"
                    :value="scope"
                  />
                </el-select>
              </el-form-item>

              <el-form-item :label="t('aiRag.department')" class="!mb-0">
                <el-select
                  v-if="deptList.length > 0"
                  v-model="uploadForm.departmentId"
                  clearable
                  filterable
                  class="w-full"
                  :placeholder="t('aiRag.departmentPlaceholder')"
                >
                  <el-option
                    v-for="dept in deptList"
                    :key="dept.id"
                    :label="`${dept.deptName} (#${dept.id})`"
                    :value="dept.id"
                  />
                </el-select>
                <el-input
                  v-else
                  :model-value="uploadForm.departmentId == null ? '' : String(uploadForm.departmentId)"
                  clearable
                  class="!w-full"
                  :placeholder="t('aiRag.departmentIdPlaceholder')"
                  @update:model-value="
                    (val: string) => {
                      const trimmed = val.trim();
                      uploadForm.departmentId = trimmed === '' ? null : trimmed;
                    }
                  "
                />
              </el-form-item>
            </div>

            <el-form-item
              v-if="uploadForm.visibilityScope === 'ROLE_RESTRICTED'"
              :label="t('aiRag.allowedRoles')"
              class="!mb-0"
            >
              <el-select
                v-model="uploadForm.allowedRoles"
                multiple
                filterable
                allow-create
                default-first-option
                class="w-full"
                :placeholder="t('aiRag.allowedRolesPlaceholder')"
              >
                <el-option
                  v-for="code in roleCodeOptions"
                  :key="code"
                  :label="code"
                  :value="code"
                />
              </el-select>
            </el-form-item>
          </div>
        </el-form>
      </div>

      <template #footer>
        <el-button @click="uploadDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button
          type="primary"
          :loading="uploadSaving"
          :disabled="!uploadSelectedFile"
          @click="handleSubmitUploadDoc"
        >
          <Upload v-if="!uploadSaving" class="w-3.5 h-3.5 mr-1.5" />
          {{ t('aiRag.docUploadSubmit') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ================================================================== -->
    <!-- Drawer 4: Document Chunks Manager (Inspect / Edit & Re-embed / Del) -->
    <!-- ================================================================== -->
    <el-drawer
      v-model="chunksDrawerVisible"
      :title="
        chunksDoc
          ? t('aiRag.chunksDrawerTitle', { title: chunksDoc.title, count: chunksList.length })
          : t('aiRag.manageChunksBtn')
      "
      size="min(620px, 94vw)"
      append-to-body
      destroy-on-close
    >
      <div v-loading="chunksLoading" class="space-y-3">
        <div
          v-if="!chunksLoading && chunksList.length === 0"
          class="py-12 text-center text-xs"
          style="color: var(--bf-text-muted);"
        >
          {{ t('aiRag.emptyChunks') }}
        </div>

        <article
          v-for="chunk in chunksList"
          :key="chunk.id"
          class="rounded-xl border p-3.5 space-y-2.5"
          style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
        >
          <div class="flex items-center justify-between gap-2 text-xs">
            <div class="flex items-center gap-2">
              <span class="bf-mono-pill !text-[11px]">#{{ chunk.chunkIndex + 1 }}</span>
              <span class="font-mono text-[11px]" style="color: var(--bf-text-muted);">
                ID {{ chunk.id }}
              </span>
              <span v-if="chunk.tokenCount" class="font-mono text-[11px]" style="color: var(--bf-text-muted);">
                · {{ chunk.tokenCount }} tokens
              </span>
            </div>

            <div class="flex items-center gap-1">
              <el-button
                v-if="editingChunkId !== chunk.id"
                v-permission="'ai:rag:write'"
                link
                type="primary"
                size="small"
                @click="startEditChunk(chunk)"
              >
                <Pencil class="w-3.5 h-3.5 mr-1" />
                {{ t('aiRag.chunkEditBtn') }}
              </el-button>

              <span v-permission="'ai:rag:write'" class="inline-flex">
                <el-popconfirm
                  :title="t('aiRag.chunkDeleteConfirm', { index: chunk.chunkIndex + 1 })"
                  :confirm-button-text="t('common.confirm')"
                  :cancel-button-text="t('common.cancel')"
                  @confirm="handleDeleteChunk(chunk)"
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
          </div>

          <div v-if="editingChunkId === chunk.id" class="space-y-2">
            <el-input
              v-model="editingChunkContent"
              type="textarea"
              :rows="5"
              resize="vertical"
            />
            <div class="flex items-center justify-between text-[11px]">
              <span style="color: var(--bf-text-muted);">{{ t('aiRag.chunkReembedHint') }}</span>
              <div class="flex items-center gap-2">
                <el-button size="small" @click="cancelEditChunk">{{ t('common.cancel') }}</el-button>
                <el-button
                  size="small"
                  type="primary"
                  :loading="chunkSaving"
                  :disabled="!editingChunkContent.trim()"
                  @click="handleSaveChunk(chunk)"
                >
                  {{ t('aiRag.chunkSaveReembedBtn') }}
                </el-button>
              </div>
            </div>
          </div>

          <p
            v-else
            class="text-xs leading-relaxed whitespace-pre-wrap break-words font-mono p-2.5 rounded-lg border"
            style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
          >
            {{ chunk.content }}
          </p>
        </article>
      </div>
    </el-drawer>
  </div>
</template>
