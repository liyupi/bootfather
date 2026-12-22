<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage } from 'element-plus';
import {
  AlertTriangle,
  ArrowRightLeft,
  BookMarked,
  Bot,
  Brain,
  ChevronDown,
  ChevronUp,
  Clock,
  Copy,
  Cpu,
  FileText,
  History,
  MessageSquare,
  Plus,
  Radio,
  RefreshCw,
  Search,
  Send,
  ShieldAlert,
  ShieldCheck,
  SlidersHorizontal,
  Sparkles,
  Square,
  Trash2,
  User,
  Wand2,
  Zap,
} from '@lucide/vue';
import { aiApi } from '@/api/ai';
import { ragApi } from '@/api/rag';
import { useAuthStore } from '@/stores/auth';
import type {
  AiChatReply,
  AiCitationItem,
  AiConversation,
  AiMessage,
  AiModelOption,
  EntityId,
} from '@/types/ai';
import type { RagKnowledgeBase } from '@/types/rag';
import { formatDateTime, formatDurationMs } from '@/utils/format';
import { ApiClientError } from '@/utils/http';
import { renderSafeMarkdown } from '@/utils/markdown';

defineOptions({ name: 'AiChatView' });

interface DisplayMessage extends AiMessage {
  clientKey: string;
  isStreaming?: boolean;
  isPendingSync?: boolean;
  errorText?: string;
}

const { t } = useI18n();
const authStore = useAuthStore();

// Sidebar conversation state
const conversations = ref<AiConversation[]>([]);
const conversationsLoading = ref(false);
const conversationKeyword = ref('');
const activeConversationId = ref<EntityId | null>(null);
const mobileHistoryOpen = ref(false);

// Provider, RAG & inference settings
const modelOptions = ref<AiModelOption[]>([]);
const knowledgeBases = ref<RagKnowledgeBase[]>([]);
const selectedKbIds = ref<number[]>([]);
const selectedPresetKey = ref<string>('default');
const selectedProviderCode = ref<string>('');
const selectedModelName = ref<string>('');
const streamingEnabled = ref<boolean>(true);
const systemPrompt = ref<string>('');
const temperature = ref<number>(0.7);
const expandedReasoningKeys = ref<Set<string>>(new Set());
const expandedCitationKeys = ref<Set<string>>(new Set());

const promptPresets = computed(() => [
  { key: 'default', label: t('aiChat.presets.default'), prompt: '' },
  {
    key: 'architect',
    label: t('aiChat.presets.architect'),
    prompt: t('aiChat.presets.architectPrompt'),
  },
  {
    key: 'reviewer',
    label: t('aiChat.presets.reviewer'),
    prompt: t('aiChat.presets.reviewerPrompt'),
  },
  {
    key: 'sqlAnalyst',
    label: t('aiChat.presets.sqlAnalyst'),
    prompt: t('aiChat.presets.sqlAnalystPrompt'),
  },
  {
    key: 'techWriter',
    label: t('aiChat.presets.techWriter'),
    prompt: t('aiChat.presets.techWriterPrompt'),
  },
]);

function applyPromptPreset(key: string): void {
  const matched = promptPresets.value.find((item) => item.key === key);
  if (matched) {
    systemPrompt.value = matched.prompt;
  }
}

// Chat message stream state
const messages = ref<DisplayMessage[]>([]);
const messagesLoading = ref(false);
const promptInput = ref('');
const generating = ref(false);
const messagesContainerRef = ref<HTMLElement | null>(null);

let activeAbortController: AbortController | null = null;
let clientSeq = 0;
let conversationLoadSeq = 0;
let generationSeq = 0;

function isAbortError(err: unknown): boolean {
  if (err instanceof DOMException && err.name === 'AbortError') return true;
  if (err && typeof err === 'object') {
    const rec = err as { name?: string; code?: string };
    return rec.name === 'AbortError' || rec.name === 'CanceledError' || rec.code === 'ERR_CANCELED';
  }
  return false;
}

const enabledProviders = computed(() =>
  [...modelOptions.value].sort((a, b) => a.priority - b.priority),
);

const activeProvider = computed(() => {
  if (selectedProviderCode.value) {
    return enabledProviders.value.find((p) => p.providerCode === selectedProviderCode.value) ?? null;
  }
  return enabledProviders.value[0] ?? null;
});

const filteredConversations = computed(() => {
  const kw = conversationKeyword.value.trim().toLowerCase();
  if (!kw) return conversations.value;
  return conversations.value.filter(
    (c) =>
      (c.title || '').toLowerCase().includes(kw) ||
      (c.modelName || '').toLowerCase().includes(kw) ||
      (c.providerCode || '').toLowerCase().includes(kw),
  );
});

const starterCards = computed(() => [
  {
    key: 'arch',
    title: t('aiChat.starters.archTitle'),
    prompt: t('aiChat.starters.archPrompt'),
  },
  {
    key: 'pii',
    title: t('aiChat.starters.piiTitle'),
    prompt: t('aiChat.starters.piiPrompt'),
  },
  {
    key: 'sql',
    title: t('aiChat.starters.sqlTitle'),
    prompt: t('aiChat.starters.sqlPrompt'),
  },
  {
    key: 'policy',
    title: t('aiChat.starters.policyTitle'),
    prompt: t('aiChat.starters.policyPrompt'),
  },
]);

let restoringConversation = false;

watch(
  selectedProviderCode,
  (code) => {
    if (restoringConversation) {
      return;
    }
    if (!code) {
      selectedModelName.value = '';
      return;
    }
    const found = enabledProviders.value.find((p) => p.providerCode === code);
    if (found) {
      selectedModelName.value = found.defaultModel;
    }
  },
  { flush: 'sync' },
);

function nextClientKey(prefix: string): string {
  clientSeq += 1;
  return `${prefix}-${Date.now()}-${clientSeq}`;
}

function scrollToBottom(smooth = false): void {
  void nextTick(() => {
    const el = messagesContainerRef.value;
    if (!el) return;
    el.scrollTo({
      top: el.scrollHeight,
      behavior: smooth ? 'smooth' : 'auto',
    });
  });
}

function isUserRole(role?: string | null): boolean {
  return (role || '').toLowerCase() === 'user';
}

function computeTotalTokens(msg: DisplayMessage): number | null {
  if (typeof msg.totalTokens === 'number' && msg.totalTokens > 0) {
    return msg.totalTokens;
  }
  const p = msg.promptTokens ?? 0;
  const c = msg.completionTokens ?? 0;
  return p + c > 0 ? p + c : null;
}

/**
 * 拆分推理模型的深度思考内容（同时支持 SSE `event: reasoning` / `reply.reasoningContent` 与行内 `<think>...</think>` 标签）。
 */
function resolveMessageParts(msg: DisplayMessage): {
  reasoning: string;
  answer: string;
  isThinkingOpen: boolean;
} {
  const raw = msg.content || '';
  const explicit = (msg.reasoningContent || '').trim();
  const inlineBlocks: string[] = [];
  let isThinkingOpen = false;

  let stripped = raw.replace(/<think>([\s\S]*?)<\/think>/gi, (_match, inner: string) => {
    const cleaned = inner.trim();
    if (cleaned) {
      inlineBlocks.push(cleaned);
    }
    return '';
  });

  const openTagIdx = stripped.search(/<think>/i);
  if (openTagIdx !== -1) {
    isThinkingOpen = true;
    const partialThought = stripped.slice(openTagIdx).replace(/^<think>/i, '').trim();
    if (partialThought) {
      inlineBlocks.push(partialThought);
    }
    stripped = stripped.slice(0, openTagIdx);
  }

  const inlineCombined = inlineBlocks.join('\n\n').trim();
  let reasoning = explicit;
  if (inlineCombined && !reasoning.includes(inlineCombined)) {
    reasoning = reasoning ? `${reasoning}\n\n${inlineCombined}` : inlineCombined;
  }
  return {
    reasoning: reasoning.trim(),
    answer: stripped.trimStart(),
    isThinkingOpen,
  };
}

function toggleReasoningPanel(clientKey: string): void {
  const next = new Set(expandedReasoningKeys.value);
  if (next.has(clientKey)) {
    next.delete(clientKey);
  } else {
    next.add(clientKey);
  }
  expandedReasoningKeys.value = next;
}

function toggleCitationsPanel(clientKey: string): void {
  const next = new Set(expandedCitationKeys.value);
  if (next.has(clientKey)) {
    next.delete(clientKey);
  } else {
    next.add(clientKey);
  }
  expandedCitationKeys.value = next;
}

function citationDisplayTitle(item: AiCitationItem, idx: number): string {
  return item.documentTitle || item.title || item.kbName || `#${item.index ?? idx + 1}`;
}

function citationSnippet(item: AiCitationItem): string {
  return (item.snippet || item.content || '').trim();
}

async function fetchModels(): Promise<void> {
  try {
    modelOptions.value = await aiApi.listModels(true);
  } catch {
    modelOptions.value = [];
  }
}

async function fetchKnowledgeBases(): Promise<void> {
  if (!authStore.hasPermission('ai:rag:read')) {
    knowledgeBases.value = [];
    return;
  }
  try {
    knowledgeBases.value = await ragApi.listKnowledgeBases();
  } catch {
    knowledgeBases.value = [];
  }
}

async function fetchConversations(silent = false): Promise<void> {
  if (!silent) {
    conversationsLoading.value = true;
  }
  try {
    conversations.value = await aiApi.listConversations();
  } finally {
    if (!silent) {
      conversationsLoading.value = false;
    }
  }
}

async function selectConversation(conversation: AiConversation): Promise<void> {
  const loadSeq = ++conversationLoadSeq;
  // 递增 generationSeq 并中止在途请求，确保切换会话后不会把旧会话回复注入新会话
  generationSeq += 1;
  stopGeneration();
  generating.value = false;

  activeConversationId.value = conversation.id;
  restoringConversation = true;
  try {
    if (conversation.providerCode) {
      const exists = enabledProviders.value.some((p) => p.providerCode === conversation.providerCode);
      if (exists) {
        selectedProviderCode.value = conversation.providerCode;
      }
    }
    if (conversation.modelName) {
      selectedModelName.value = conversation.modelName;
    }
  } finally {
    restoringConversation = false;
  }

  messagesLoading.value = true;
  try {
    const list = await aiApi.listMessages(conversation.id);
    if (loadSeq !== conversationLoadSeq) return;
    messages.value = list.map((m) => ({
      ...m,
      clientKey: `srv-${m.id}`,
    }));
    scrollToBottom(false);
  } finally {
    if (loadSeq === conversationLoadSeq) {
      messagesLoading.value = false;
    }
  }
}

function startNewChat(): void {
  conversationLoadSeq += 1;
  generationSeq += 1;
  stopGeneration();
  generating.value = false;
  messagesLoading.value = false;
  activeConversationId.value = null;
  messages.value = [];
  promptInput.value = '';
}

async function handleDeleteConversation(conv: AiConversation): Promise<void> {
  await aiApi.deleteConversation(conv.id);
  ElMessage.success(t('common.deleteSuccess'));
  if (activeConversationId.value !== null && String(activeConversationId.value) === String(conv.id)) {
    startNewChat();
  }
  await fetchConversations(true);
}

function stopGeneration(): void {
  if (activeAbortController) {
    activeAbortController.abort();
    activeAbortController = null;
  }
}

function applyReplyToMessage(target: DisplayMessage, reply: AiChatReply): void {
  target.conversationId = reply.conversationId;
  target.content = reply.content || target.content;
  if (reply.reasoningContent && reply.reasoningContent.trim()) {
    target.reasoningContent = reply.reasoningContent;
  }
  if (Array.isArray(reply.citations) && reply.citations.length > 0) {
    target.citations = reply.citations;
  }
  target.providerCode = reply.providerCode;
  target.modelName = reply.modelName;
  target.promptTokens = reply.promptTokens;
  target.completionTokens = reply.completionTokens;
  target.totalTokens = reply.totalTokens;
  target.latencyMs = reply.latencyMs;
  target.piiRedactedCount = reply.piiRedactedCount;
  target.eventLogId = reply.eventLogId ?? null;
  target.fallbackUsed = reply.fallbackUsed;
  target.isStreaming = false;
  target.isPendingSync = false;
  target.createdAt = new Date().toISOString();
}

async function handleSend(customPrompt?: string): Promise<void> {
  const text = (customPrompt ?? promptInput.value).trim();
  if (!text || generating.value) {
    return;
  }

  promptInput.value = '';
  const nowIso = new Date().toISOString();

  const userMsg: DisplayMessage = {
    id: -Date.now(),
    conversationId: activeConversationId.value ?? 0,
    role: 'user',
    content: text,
    createdAt: nowIso,
    clientKey: nextClientKey('user'),
  };

  const assistantMsg: DisplayMessage = {
    id: -(Date.now() + 1),
    conversationId: activeConversationId.value ?? 0,
    role: 'assistant',
    content: '',
    providerCode: selectedProviderCode.value || activeProvider.value?.providerCode || null,
    modelName: selectedModelName.value.trim() || activeProvider.value?.defaultModel || null,
    createdAt: nowIso,
    clientKey: nextClientKey('assistant'),
    isStreaming: streamingEnabled.value,
    isPendingSync: !streamingEnabled.value,
  };

  messages.value.push(userMsg, assistantMsg);
  const assistantIndex = messages.value.length - 1;
  const seq = ++generationSeq;
  const controller = new AbortController();
  activeAbortController = controller;
  generating.value = true;
  scrollToBottom(true);

  const requestPayload = {
    conversationId: activeConversationId.value ?? undefined,
    providerCode: selectedProviderCode.value || undefined,
    modelName: selectedModelName.value.trim() || undefined,
    prompt: text,
    systemPrompt: systemPrompt.value.trim() || undefined,
    temperature: temperature.value,
    kbIds: selectedKbIds.value.length > 0 ? [...selectedKbIds.value] : undefined,
  };

  try {
    if (streamingEnabled.value) {
      let receivedDone = false;

      await aiApi.streamChat(
        requestPayload,
        {
          onDelta(delta) {
            if (seq !== generationSeq) return;
            const target = messages.value[assistantIndex];
            if (!target || target.blockedMessage) return;
            target.content += delta;
            scrollToBottom(false);
          },
          onReasoning(reasoningChunk) {
            if (seq !== generationSeq) return;
            const target = messages.value[assistantIndex];
            if (!target || target.blockedMessage) return;
            target.reasoningContent = (target.reasoningContent || '') + reasoningChunk;
            if (!expandedReasoningKeys.value.has(target.clientKey)) {
              const next = new Set(expandedReasoningKeys.value);
              next.add(target.clientKey);
              expandedReasoningKeys.value = next;
            }
            scrollToBottom(false);
          },
          onCitations(citations) {
            if (seq !== generationSeq) return;
            const target = messages.value[assistantIndex];
            if (!target || !citations.length) return;
            target.citations = citations;
            scrollToBottom(false);
          },
          onBlocked(blocked) {
            if (seq !== generationSeq) return;
            receivedDone = true;
            const target = messages.value[assistantIndex];
            if (!target) return;
            target.content = '';
            target.reasoningContent = '';
            target.blockedMessage =
              blocked.message || blocked.content || t('aiChat.blockedDefaultMessage');
            target.isStreaming = false;
            target.isPendingSync = false;
            scrollToBottom(true);
          },
          onDone(reply) {
            if (seq !== generationSeq) return;
            receivedDone = true;
            const target = messages.value[assistantIndex];
            if (target && !target.blockedMessage) {
              applyReplyToMessage(target, reply);
            }
            activeConversationId.value = reply.conversationId;
            scrollToBottom(true);
          },
        },
        controller.signal,
      );

      if (seq !== generationSeq) return;
      if (!receivedDone) {
        const target = messages.value[assistantIndex];
        if (target) {
          target.isStreaming = false;
        }
      }
      await fetchConversations(true);
    } else {
      const reply = await aiApi.chatCompletions(requestPayload, controller.signal);
      if (seq !== generationSeq) return;
      const target = messages.value[assistantIndex];
      if (target) {
        applyReplyToMessage(target, reply);
      }
      activeConversationId.value = reply.conversationId;
      scrollToBottom(true);
      await fetchConversations(true);
    }
  } catch (err) {
    // 切换会话或新建对话导致的旧请求取消直接静默丢弃，不污染当前视图
    if (seq !== generationSeq) return;
    const target = messages.value[assistantIndex];
    if (isAbortError(err)) {
      if (target) {
        target.isStreaming = false;
        target.isPendingSync = false;
        if (!target.content.trim()) {
          target.errorText = t('aiChat.stoppedByUser');
        }
      }
      ElMessage.info(t('aiChat.stoppedByUser'));
    } else {
      const msgText = err instanceof Error ? err.message : String(err);
      if (target) {
        target.isStreaming = false;
        target.isPendingSync = false;
        target.errorText = msgText;
      }
      const isUnauthorized =
        err instanceof ApiClientError && (err.code === 'A0100' || err.code === 'HTTP_401');
      if (streamingEnabled.value && !isUnauthorized) {
        ElMessage.error(t('aiChat.streamErrorFallback', { message: msgText }));
      }
    }
  } finally {
    if (seq === generationSeq) {
      generating.value = false;
      activeAbortController = null;
    }
  }
}

function handleComposerKeydown(event: KeyboardEvent): void {
  // 兼容中文输入法组词阶段（IME composition），避免候选词回车误触发送
  if (event.isComposing) {
    return;
  }
  if (event.key === 'Enter' && !event.shiftKey) {
    event.preventDefault();
    void handleSend();
  }
}

async function copyText(text: string): Promise<void> {
  if (!text) return;
  try {
    await navigator.clipboard.writeText(text);
    ElMessage.success(t('common.copySuccess'));
  } catch {
    // 忽略非安全上下文剪贴板权限拒绝
  }
}

onMounted(() => {
  void Promise.all([fetchModels(), fetchConversations(), fetchKnowledgeBases()]);
});

onBeforeUnmount(() => {
  generationSeq += 1;
  stopGeneration();
});
</script>

<template>
  <div
    class="bf-card overflow-hidden flex flex-col lg:flex-row h-[calc(100vh-7.5rem)] min-h-[580px]"
  >
    <!-- Desktop Left Sidebar: Conversation History (hidden on < lg, available via slide-over drawer) -->
    <aside
      class="hidden lg:flex w-72 shrink-0 border-r flex-col"
      style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
    >
      <div class="p-3.5 border-b space-y-2.5" style="border-color: var(--bf-border-subtle);">
        <div class="flex items-center gap-2">
          <el-button type="primary" class="flex-1" @click="startNewChat">
            <Plus class="w-4 h-4 mr-1.5" />
            {{ t('aiChat.newChat') }}
          </el-button>
          <el-button
            circle
            :loading="conversationsLoading"
            :title="t('common.refresh')"
            @click="fetchConversations()"
          >
            <RefreshCw class="w-3.5 h-3.5" />
          </el-button>
        </div>

        <el-input
          v-model="conversationKeyword"
          size="small"
          clearable
          :placeholder="t('aiChat.searchConversations')"
        >
          <template #prefix>
            <Search class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
          </template>
        </el-input>
      </div>

      <div v-loading="conversationsLoading" class="flex-1 overflow-y-auto p-2.5 space-y-1.5">
        <div
          v-if="!conversationsLoading && filteredConversations.length === 0"
          class="px-3 py-8 text-center text-xs leading-relaxed"
          style="color: var(--bf-text-muted);"
        >
          <MessageSquare class="w-7 h-7 mx-auto mb-2 opacity-40" />
          <p>{{ t('aiChat.emptyConversations') }}</p>
        </div>

        <div
          v-for="conv in filteredConversations"
          :key="conv.id"
          role="button"
          tabindex="0"
          class="group rounded-xl px-3 py-2.5 transition-colors cursor-pointer border"
          :style="
            activeConversationId === conv.id
              ? 'background: var(--bf-accent-soft); border-color: color-mix(in srgb, var(--bf-accent) 40%, transparent);'
              : 'background: transparent; border-color: transparent;'
          "
          @click="selectConversation(conv)"
          @keyup.enter="selectConversation(conv)"
        >
          <div class="flex items-start justify-between gap-2">
            <div class="min-w-0 flex-1">
              <div
                class="text-xs font-semibold truncate"
                :style="
                  activeConversationId === conv.id
                    ? 'color: var(--bf-accent);'
                    : 'color: var(--bf-text-primary);'
                "
              >
                {{ conv.title || t('aiChat.untitledChat') }}
              </div>
              <div
                class="flex items-center gap-1.5 mt-1 text-[11px] truncate"
                style="color: var(--bf-text-muted);"
              >
                <span v-if="conv.modelName" class="font-mono truncate">{{ conv.modelName }}</span>
                <span v-if="conv.modelName">·</span>
                <span>{{ t('aiChat.messagesCount', { count: conv.messageCount }) }}</span>
              </div>
            </div>

            <span class="opacity-0 group-hover:opacity-100 transition-opacity shrink-0" @click.stop>
              <el-popconfirm
                :title="t('aiChat.deleteConversationConfirm', { title: conv.title || t('aiChat.untitledChat') })"
                :confirm-button-text="t('common.confirm')"
                :cancel-button-text="t('common.cancel')"
                @confirm="handleDeleteConversation(conv)"
              >
                <template #reference>
                  <el-button link type="danger" size="small">
                    <Trash2 class="w-3.5 h-3.5" />
                  </el-button>
                </template>
              </el-popconfirm>
            </span>
          </div>

          <div
            v-if="conv.updatedAt"
            class="mt-1 text-[10px] font-mono"
            style="color: var(--bf-text-muted);"
          >
            {{ formatDateTime(conv.updatedAt) }}
          </div>
        </div>
      </div>
    </aside>

    <!-- Mobile/Tablet Conversation History Slide-Over Drawer -->
    <el-drawer
      v-model="mobileHistoryOpen"
      :title="t('aiChat.historyDrawerTitle')"
      direction="ltr"
      size="296px"
      append-to-body
    >
      <div class="h-full flex flex-col gap-3">
        <div class="flex items-center gap-2">
          <el-button
            type="primary"
            class="flex-1"
            @click="startNewChat(); mobileHistoryOpen = false"
          >
            <Plus class="w-4 h-4 mr-1.5" />
            {{ t('aiChat.newChat') }}
          </el-button>
          <el-button
            circle
            :loading="conversationsLoading"
            :title="t('common.refresh')"
            @click="fetchConversations()"
          >
            <RefreshCw class="w-3.5 h-3.5" />
          </el-button>
        </div>

        <el-input
          v-model="conversationKeyword"
          size="small"
          clearable
          :placeholder="t('aiChat.searchConversations')"
        >
          <template #prefix>
            <Search class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
          </template>
        </el-input>

        <div class="flex-1 overflow-y-auto space-y-1.5">
          <div
            v-if="!conversationsLoading && filteredConversations.length === 0"
            class="px-3 py-8 text-center text-xs"
            style="color: var(--bf-text-muted);"
          >
            {{ t('aiChat.emptyConversations') }}
          </div>
          <div
            v-for="conv in filteredConversations"
            :key="`m-conv-${conv.id}`"
            class="rounded-xl px-3 py-2.5 border cursor-pointer"
            :style="
              activeConversationId === conv.id
                ? 'background: var(--bf-accent-soft); border-color: color-mix(in srgb, var(--bf-accent) 40%, transparent);'
                : 'background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);'
            "
            @click="selectConversation(conv); mobileHistoryOpen = false"
          >
            <div class="text-xs font-semibold truncate" style="color: var(--bf-text-primary);">
              {{ conv.title || t('aiChat.untitledChat') }}
            </div>
            <div class="text-[11px] mt-1 font-mono" style="color: var(--bf-text-muted);">
              {{ t('aiChat.messagesCount', { count: conv.messageCount }) }}
            </div>
          </div>
        </div>
      </div>
    </el-drawer>

    <!-- Main Chat Workspace -->
    <div class="flex-1 flex flex-col min-w-0 min-h-0" style="background: var(--bf-bg-surface);">
      <!-- Clean Single-Row Top Control Toolbar -->
      <header
        class="px-3.5 sm:px-4 py-2.5 border-b flex flex-wrap items-center gap-2 justify-between"
        style="border-color: var(--bf-border-subtle);"
      >
        <div class="flex flex-wrap items-center gap-2 min-w-0">
          <!-- Mobile History Toggle & Quick New Chat -->
          <el-button
            size="small"
            plain
            class="lg:!hidden"
            @click="mobileHistoryOpen = true"
          >
            <History class="w-3.5 h-3.5 mr-1" />
            {{ t('aiChat.historyShort') }}
          </el-button>

          <!-- Provider selector -->
          <el-select
            v-model="selectedProviderCode"
            size="small"
            class="!w-40 sm:!w-44"
            :placeholder="t('aiChat.providerPlaceholder')"
            clearable
          >
            <el-option :label="t('aiChat.autoRoute')" value="" />
            <el-option
              v-for="provider in enabledProviders"
              :key="provider.providerCode"
              :label="`${provider.providerName} (P${provider.priority})`"
              :value="provider.providerCode"
            >
              <div class="flex items-center justify-between gap-2 text-xs">
                <span class="font-medium truncate">{{ provider.providerName }}</span>
                <span class="font-mono text-[11px] opacity-65">{{ provider.defaultModel }}</span>
              </div>
            </el-option>
          </el-select>

          <!-- Prompt role preset template selector -->
          <el-select
            v-model="selectedPresetKey"
            size="small"
            class="!w-32 sm:!w-36"
            :placeholder="t('aiChat.presetPlaceholder')"
            @change="applyPromptPreset"
          >
            <template #prefix>
              <Wand2 class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
            </template>
            <el-option
              v-for="preset in promptPresets"
              :key="preset.key"
              :label="preset.label"
              :value="preset.key"
            />
          </el-select>

          <!-- Optional RAG Knowledge Base multi-select -->
          <el-select
            v-if="knowledgeBases.length > 0"
            v-model="selectedKbIds"
            multiple
            collapse-tags
            collapse-tags-tooltip
            clearable
            size="small"
            class="!w-36 sm:!w-44"
            :placeholder="t('aiChat.kbSelectPlaceholder')"
          >
            <template #prefix>
              <BookMarked class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
            </template>
            <el-option
              v-for="kb in knowledgeBases"
              :key="kb.id"
              :label="kb.kbName"
              :value="kb.id"
            />
          </el-select>
        </div>

        <div class="flex items-center gap-2 shrink-0">
          <!-- Unified Inference Parameters, Model Override & Streaming Mode Popover -->
          <el-popover placement="bottom-end" :width="340" trigger="click">
            <template #reference>
              <el-button size="small" plain>
                <SlidersHorizontal class="w-3.5 h-3.5 mr-1" />
                <span>{{ t('aiChat.advancedSettings') }}</span>
              </el-button>
            </template>

            <div class="space-y-3.5 text-xs">
              <!-- Streaming / Sync toggle -->
              <div
                class="flex items-center justify-between gap-2 px-3 py-2 rounded-lg border"
                style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
              >
                <div class="flex items-center gap-2 min-w-0">
                  <Radio
                    v-if="streamingEnabled"
                    class="w-3.5 h-3.5 shrink-0"
                    style="color: var(--bf-accent);"
                  />
                  <Zap v-else class="w-3.5 h-3.5 shrink-0 text-amber-500" />
                  <div class="min-w-0">
                    <div class="font-medium" style="color: var(--bf-text-primary);">
                      {{ streamingEnabled ? t('aiChat.streamingMode') : t('aiChat.syncMode') }}
                    </div>
                    <div class="text-[11px] truncate" style="color: var(--bf-text-muted);">
                      {{ streamingEnabled ? t('aiChat.streamingTooltip') : t('aiChat.syncTooltip') }}
                    </div>
                  </div>
                </div>
                <el-switch v-model="streamingEnabled" size="small" />
              </div>

              <!-- Optional Model Name Override -->
              <div>
                <div class="font-semibold mb-1.5" style="color: var(--bf-text-primary);">
                  {{ t('aiChat.modelLabel') }}
                </div>
                <el-input
                  v-model="selectedModelName"
                  size="small"
                  clearable
                  :placeholder="activeProvider?.defaultModel || t('aiChat.modelPlaceholder')"
                >
                  <template #prefix>
                    <Cpu class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
                  </template>
                </el-input>
              </div>

              <div>
                <div class="font-semibold mb-1.5" style="color: var(--bf-text-primary);">
                  {{ t('aiChat.systemPrompt') }}
                </div>
                <el-input
                  v-model="systemPrompt"
                  type="textarea"
                  :rows="3"
                  :placeholder="t('aiChat.systemPromptPlaceholder')"
                />
              </div>

              <div>
                <div class="flex items-center justify-between mb-1">
                  <span class="font-semibold" style="color: var(--bf-text-primary);">
                    {{ t('aiChat.temperature') }}
                  </span>
                  <span class="bf-mono-pill">{{ temperature.toFixed(1) }}</span>
                </div>
                <el-slider v-model="temperature" :min="0" :max="2" :step="0.1" />
                <div class="text-[11px]" style="color: var(--bf-text-muted);">
                  {{ t('aiChat.temperatureHint') }}
                </div>
              </div>
            </div>
          </el-popover>

          <!-- Compact PII Protection Shield Badge -->
          <el-tooltip :content="t('aiChat.piiTooltip')" placement="bottom">
            <div
              class="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-xs font-medium border border-emerald-500/30 bg-emerald-500/10 text-emerald-700 dark:text-emerald-400"
            >
              <ShieldCheck class="w-3.5 h-3.5 shrink-0" />
              <span class="hidden sm:inline">{{ t('aiChat.piiShortBadge') }}</span>
            </div>
          </el-tooltip>
        </div>
      </header>

      <!-- Message Stream Canvas -->
      <div
        ref="messagesContainerRef"
        v-loading="messagesLoading"
        class="flex-1 min-h-0 overflow-y-auto px-4 sm:px-6 py-4 pb-8 space-y-5"
      >
        <!-- Empty / Welcome State -->
        <div
          v-if="messages.length === 0 && !messagesLoading"
          class="max-w-3xl mx-auto py-4 pb-6 flex flex-col items-center text-center space-y-4"
        >
          <div
            class="w-12 h-12 rounded-2xl flex items-center justify-center text-white shadow-md"
            style="background: linear-gradient(135deg, #2563eb, #0ea5e9);"
          >
            <Bot class="w-6 h-6" />
          </div>

          <div class="space-y-1.5 max-w-xl">
            <h2 class="text-lg font-bold tracking-tight" style="color: var(--bf-text-primary);">
              {{ t('aiChat.welcomeTitle') }}
            </h2>
            <p class="text-xs sm:text-sm leading-relaxed" style="color: var(--bf-text-secondary);">
              {{ t('aiChat.welcomeSubtitle') }}
            </p>
            <div class="pt-1 flex flex-wrap items-center justify-center gap-2">
              <span class="bf-mono-pill">
                <Sparkles class="w-3 h-3 mr-1" style="color: var(--bf-accent);" />
                {{ activeProvider ? `${activeProvider.providerName} · ${selectedModelName || activeProvider.defaultModel}` : t('aiChat.autoRoute') }}
              </span>
            </div>
          </div>

          <div
            v-if="enabledProviders.length === 0"
            class="inline-flex items-center gap-2 px-3.5 py-2 rounded-xl text-xs border border-amber-500/30 bg-amber-500/10 text-amber-600 dark:text-amber-400"
          >
            <AlertTriangle class="w-4 h-4 shrink-0" />
            <span>{{ t('aiChat.noProvidersHint') }}</span>
          </div>

          <!-- Starter Prompts -->
          <div class="grid grid-cols-1 sm:grid-cols-2 gap-3 w-full text-left pt-1 pb-2">
            <button
              v-for="starter in starterCards"
              :key="starter.key"
              type="button"
              class="p-3.5 rounded-xl border transition-all text-left cursor-pointer hover:shadow-sm"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              @click="handleSend(starter.prompt)"
            >
              <div class="flex items-center gap-1.5 text-xs font-semibold mb-1" style="color: var(--bf-accent);">
                <Sparkles class="w-3.5 h-3.5 shrink-0" />
                <span>{{ starter.title }}</span>
              </div>
              <p class="text-xs leading-relaxed line-clamp-2" style="color: var(--bf-text-secondary);">
                {{ starter.prompt }}
              </p>
            </button>
          </div>
        </div>

        <!-- Conversation Messages -->
        <div
          v-for="msg in messages"
          :key="msg.clientKey"
          class="max-w-4xl mx-auto flex gap-3"
          :class="isUserRole(msg.role) ? 'justify-end' : 'justify-start'"
        >
          <!-- Assistant Avatar -->
          <div
            v-if="!isUserRole(msg.role)"
            class="w-8 h-8 rounded-xl flex items-center justify-center text-white shrink-0 mt-0.5 shadow-sm"
            style="background: linear-gradient(135deg, #2563eb, #0ea5e9);"
          >
            <Bot class="w-4 h-4" />
          </div>

          <!-- Bubble Content -->
          <div
            class="min-w-0 max-w-[85%] space-y-2"
            :class="isUserRole(msg.role) ? 'items-end flex flex-col' : 'flex-1'"
          >
            <div
              class="rounded-2xl px-4 py-3 border relative group"
              :style="
                isUserRole(msg.role)
                  ? 'background: var(--bf-accent); border-color: var(--bf-accent); color: #ffffff;'
                  : 'background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-primary);'
              "
            >
              <!-- User message text -->
              <div
                v-if="isUserRole(msg.role)"
                class="text-sm leading-relaxed whitespace-pre-wrap break-words"
              >
                {{ msg.content }}
              </div>

              <!-- Assistant Markdown, Reasoning & Blocked State -->
              <template v-else>
                <!-- Compliance-blocked SSE replacement alert -->
                <div
                  v-if="msg.blockedMessage"
                  class="flex items-start gap-2.5 text-xs px-3 py-2.5 rounded-xl bg-amber-500/10 text-amber-700 dark:text-amber-300 border border-amber-500/30"
                >
                  <ShieldAlert class="w-4 h-4 shrink-0 mt-0.5" />
                  <div class="space-y-0.5">
                    <div class="font-semibold">{{ t('aiChat.blockedBannerTitle') }}</div>
                    <div class="leading-relaxed">{{ msg.blockedMessage }}</div>
                  </div>
                </div>

                <div
                  v-else-if="msg.isPendingSync && !msg.content && !msg.reasoningContent"
                  class="flex items-center gap-2 text-xs py-1"
                  style="color: var(--bf-text-muted);"
                >
                  <Sparkles class="w-3.5 h-3.5 animate-pulse" style="color: var(--bf-accent);" />
                  <span>{{ t('aiChat.thinkingSync') }}</span>
                </div>

                <template v-else>
                  <!-- Collapsible Reasoning Panel (SSE event: reasoning or <think>...</think>) -->
                  <div
                    v-if="resolveMessageParts(msg).reasoning"
                    class="mb-3 rounded-xl border overflow-hidden"
                    style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
                  >
                    <button
                      type="button"
                      class="w-full px-3 py-2 flex items-center justify-between gap-2 text-xs font-medium cursor-pointer transition-colors hover:opacity-90"
                      style="color: var(--bf-text-secondary);"
                      @click="toggleReasoningPanel(msg.clientKey)"
                    >
                      <span class="inline-flex items-center gap-1.5">
                        <Brain
                          class="w-3.5 h-3.5"
                          :class="msg.isStreaming && resolveMessageParts(msg).isThinkingOpen ? 'animate-pulse' : ''"
                          style="color: var(--bf-accent);"
                        />
                        <span>{{ t('aiChat.reasoningPanelTitle') }}</span>
                        <span class="bf-mono-pill !text-[10px] !py-0">
                          {{ t('aiChat.reasoningChars', { count: resolveMessageParts(msg).reasoning.length }) }}
                        </span>
                      </span>
                      <ChevronUp v-if="expandedReasoningKeys.has(msg.clientKey)" class="w-3.5 h-3.5" />
                      <ChevronDown v-else class="w-3.5 h-3.5" />
                    </button>
                    <div
                      v-if="expandedReasoningKeys.has(msg.clientKey)"
                      class="px-3 pb-3 pt-1.5 border-t text-xs leading-relaxed whitespace-pre-wrap break-words"
                      style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
                    >
                      {{ resolveMessageParts(msg).reasoning }}
                    </div>
                  </div>

                  <div class="bf-markdown">
                    <!-- eslint-disable-next-line vue/no-v-html -->
                    <div v-html="renderSafeMarkdown(resolveMessageParts(msg).answer)" />
                    <span v-if="msg.isStreaming" class="bf-stream-cursor" />
                  </div>
                </template>

                <div
                  v-if="msg.errorText"
                  class="mt-2.5 flex items-center gap-1.5 text-xs px-2.5 py-1.5 rounded-lg bg-red-500/10 text-red-600 dark:text-red-400 border border-red-500/20"
                >
                  <AlertTriangle class="w-3.5 h-3.5 shrink-0" />
                  <span>{{ msg.errorText }}</span>
                </div>
              </template>
            </div>

            <!-- Collapsible RAG Citations Cards -->
            <div
              v-if="!isUserRole(msg.role) && msg.citations && msg.citations.length > 0"
              class="rounded-xl border overflow-hidden"
              style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
            >
              <button
                type="button"
                class="w-full px-3 py-2 flex items-center justify-between gap-2 text-xs font-medium cursor-pointer"
                style="color: var(--bf-text-secondary);"
                @click="toggleCitationsPanel(msg.clientKey)"
              >
                <span class="inline-flex items-center gap-1.5">
                  <BookMarked class="w-3.5 h-3.5" style="color: var(--bf-accent);" />
                  <span>{{ t('aiChat.citationsTitle', { count: msg.citations.length }) }}</span>
                </span>
                <ChevronUp v-if="expandedCitationKeys.has(msg.clientKey)" class="w-3.5 h-3.5" />
                <ChevronDown v-else class="w-3.5 h-3.5" />
              </button>

              <div
                v-if="expandedCitationKeys.has(msg.clientKey)"
                class="p-2.5 border-t grid grid-cols-1 sm:grid-cols-2 gap-2"
                style="border-color: var(--bf-border-subtle);"
              >
                <div
                  v-for="(cite, citeIdx) in msg.citations"
                  :key="`${msg.clientKey}-cite-${cite.chunkId ?? citeIdx}`"
                  class="rounded-lg border p-2.5 space-y-1 text-xs"
                  style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
                >
                  <div class="flex items-center justify-between gap-2">
                    <span class="inline-flex items-center gap-1.5 font-medium truncate">
                      <span class="bf-mono-pill !text-[10px] !py-0 !px-1.5">
                        [{{ cite.index ?? citeIdx + 1 }}]
                      </span>
                      <FileText class="w-3 h-3 shrink-0" style="color: var(--bf-accent);" />
                      <span class="truncate">{{ citationDisplayTitle(cite, citeIdx) }}</span>
                    </span>
                    <span
                      v-if="typeof cite.score === 'number'"
                      class="font-mono text-[10px] shrink-0"
                      style="color: var(--bf-text-muted);"
                    >
                      {{ (cite.score * 100).toFixed(1) }}%
                    </span>
                  </div>
                  <p
                    v-if="citationSnippet(cite)"
                    class="text-[11px] leading-relaxed line-clamp-3 m-0"
                    style="color: var(--bf-text-secondary);"
                  >
                    {{ citationSnippet(cite) }}
                  </p>
                </div>
              </div>
            </div>

            <!-- Per-reply Telemetry, Governance & Action Badges -->
            <div
              v-if="!isUserRole(msg.role) && !msg.isStreaming && !msg.isPendingSync"
              class="flex flex-wrap items-center gap-1.5 px-1 text-[11px]"
              style="color: var(--bf-text-muted);"
            >
              <span v-if="msg.modelName || msg.providerCode" class="bf-mono-pill !text-[11px] !py-0.5">
                <Cpu class="w-3 h-3 mr-1" style="color: var(--bf-accent);" />
                {{ msg.providerCode ? `${msg.providerCode} / ` : '' }}{{ msg.modelName || '-' }}
              </span>

              <el-tooltip
                v-if="computeTotalTokens(msg) !== null"
                :content="
                  t('aiChat.tokensDetail', {
                    prompt: msg.promptTokens ?? 0,
                    completion: msg.completionTokens ?? 0,
                  })
                "
                placement="top"
              >
                <span class="bf-mono-pill !text-[11px] !py-0.5">
                  {{ t('aiChat.tokensBadge', { total: computeTotalTokens(msg) }) }}
                </span>
              </el-tooltip>

              <span v-if="typeof msg.latencyMs === 'number'" class="bf-mono-pill !text-[11px] !py-0.5">
                <Clock class="w-3 h-3 mr-1" />
                {{ t('aiChat.latencyBadge', { duration: formatDurationMs(msg.latencyMs) }) }}
              </span>

              <span
                v-if="(msg.piiRedactedCount ?? 0) > 0"
                class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md font-medium border border-amber-500/30 bg-amber-500/10 text-amber-600 dark:text-amber-400"
              >
                <ShieldAlert class="w-3 h-3" />
                {{ t('aiChat.piiRedactedBadge', { count: msg.piiRedactedCount }) }}
              </span>

              <span
                v-if="msg.fallbackUsed"
                class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md font-medium border border-orange-500/30 bg-orange-500/10 text-orange-600 dark:text-orange-400"
              >
                <ArrowRightLeft class="w-3 h-3" />
                {{ t('aiChat.fallbackBadge') }}
              </span>

              <span v-if="msg.eventLogId" class="bf-mono-pill !text-[11px] !py-0.5">
                {{ t('aiChat.eventLogBadge', { id: msg.eventLogId }) }}
              </span>

              <button
                v-if="msg.content"
                type="button"
                class="inline-flex items-center gap-1 px-2 py-0.5 rounded-md hover:opacity-80 transition-opacity cursor-pointer ml-auto"
                style="color: var(--bf-text-secondary);"
                @click="copyText(msg.content)"
              >
                <Copy class="w-3 h-3" />
                <span>{{ t('aiChat.copyMarkdown') }}</span>
              </button>
            </div>
          </div>

          <!-- User Avatar -->
          <div
            v-if="isUserRole(msg.role)"
            class="w-8 h-8 rounded-xl flex items-center justify-center shrink-0 mt-0.5 border"
            style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
          >
            <User class="w-4 h-4" />
          </div>
        </div>
      </div>

      <!-- Bottom Prompt Composer -->
      <footer class="p-4 border-t" style="border-color: var(--bf-border-subtle);">
        <div
          class="max-w-4xl mx-auto rounded-2xl border p-2.5 transition-colors focus-within:border-[var(--bf-accent)]"
          style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
        >
          <el-input
            v-model="promptInput"
            type="textarea"
            :autosize="{ minRows: 2, maxRows: 6 }"
            resize="none"
            :placeholder="t('aiChat.composerPlaceholder')"
            :disabled="generating"
            class="bf-composer-input"
            @keydown="handleComposerKeydown"
          />

          <div class="flex items-center justify-between gap-2 pt-2 px-1">
            <div class="flex items-center gap-2 text-[11px]" style="color: var(--bf-text-muted);">
              <span>{{ t('aiChat.sendHint') }}</span>
              <span
                v-if="selectedKbIds.length > 0"
                class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded bg-blue-500/10 text-blue-600 dark:text-blue-400 font-medium"
              >
                <BookMarked class="w-3 h-3" />
                {{ t('aiChat.kbLinkedCount', { count: selectedKbIds.length }) }}
              </span>
              <span v-if="generating" class="inline-flex items-center gap-1 font-medium" style="color: var(--bf-accent);">
                <Sparkles class="w-3 h-3 animate-pulse" />
                {{ streamingEnabled ? t('aiChat.generating') : t('aiChat.thinkingSync') }}
              </span>
            </div>

            <div class="flex items-center gap-2">
              <el-button
                v-if="generating"
                type="danger"
                plain
                size="small"
                @click="stopGeneration"
              >
                <Square class="w-3.5 h-3.5 mr-1 fill-current" />
                {{ t('aiChat.stop') }}
              </el-button>

              <el-button
                v-else
                type="primary"
                size="small"
                :loading="generating"
                :disabled="!promptInput.trim()"
                @click="handleSend()"
              >
                <Send v-if="!generating" class="w-3.5 h-3.5 mr-1.5" />
                {{ t('aiChat.send') }}
              </el-button>
            </div>
          </div>
        </div>
      </footer>
    </div>
  </div>
</template>

<style scoped>
.bf-composer-input :deep(.el-textarea__inner) {
  background: transparent;
  box-shadow: none !important;
  border: none !important;
  padding: 4px 6px;
  color: var(--bf-text-primary);
  font-size: 14px;
  line-height: 1.6;
}
</style>
