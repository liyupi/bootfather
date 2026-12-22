/**
 * Stage 4 AI 网关、多模型路由、会话流式对话与企业级 AI 治理核心契约类型。
 *
 * 字段命名严格对齐后端 OpenAPI 3.1 响应 DTO（100% 净室原创领域模型）。
 */

export type AiProviderType =
  | 'OFFLINE_MOCK'
  | 'DEEPSEEK'
  | 'DASHSCOPE'
  | 'VOLCENGINE'
  | 'ZHIPU'
  | 'OPENAI_COMPATIBLE'
  | 'OLLAMA';

export const AI_PROVIDER_TYPES: readonly AiProviderType[] = [
  'DEEPSEEK',
  'DASHSCOPE',
  'VOLCENGINE',
  'ZHIPU',
  'OPENAI_COMPATIBLE',
  'OLLAMA',
  'OFFLINE_MOCK',
] as const;

/**
 * 模型服务商配置实体（对应 `/api/v1/ai/providers`）。
 */
/**
 * 后端主键类型：小号种子主键为 JSON number，超过 JS 安全整数上限（2^53 - 1）的 64 位雪花主键为 JSON string。
 */
export type EntityId = number | string;

export interface AiProvider {
  id: EntityId;
  providerCode: string;
  providerName: string;
  providerType: AiProviderType | string;
  baseUrl: string;
  apiKeyMasked?: string | null;
  hasApiKey?: boolean;
  defaultModel: string;
  priority: number;
  enabled: boolean;
  timeoutSeconds: number;
  inputPricePer1m?: number | null;
  outputPricePer1m?: number | null;
  remark?: string | null;
  createdAt?: string | null;
  updatedAt?: string | null;
}

/**
 * 新增或编辑模型服务商请求体；编辑时若不修改密钥可省略 `apiKey`。
 */
export interface AiProviderPayload {
  providerCode: string;
  providerName: string;
  providerType: AiProviderType | string;
  baseUrl: string;
  apiKey?: string;
  defaultModel: string;
  priority: number;
  enabled: boolean;
  timeoutSeconds: number;
  inputPricePer1m?: number;
  outputPricePer1m?: number;
  remark?: string;
}

/**
 * 当前用户可用的轻量模型选项（对应 `GET /api/v1/ai/models`，仅需 `ai:chat:use` 权限）。
 */
export interface AiModelOption {
  providerCode: string;
  providerName: string;
  providerType: AiProviderType | string;
  defaultModel: string;
  priority: number;
}

/**
 * RAG 知识库引用片段（对应同步 `reply.citations` 或 SSE `event: citations`）。
 */
export interface AiCitationItem {
  index?: number;
  chunkId?: EntityId | null;
  documentId?: EntityId | null;
  kbId?: EntityId | null;
  kbName?: string | null;
  documentTitle?: string | null;
  title?: string | null;
  snippet?: string | null;
  content?: string | null;
  score?: number | null;
}

/**
 * 模型提供方实时连通性探测结果（对应 `POST /api/v1/ai/providers/{id}/test`）。
 */
export interface ProviderConnectivityResult {
  providerId: EntityId;
  providerCode: string;
  providerType: string;
  modelName: string;
  reachable: boolean;
  status: string;
  latencyMs: number;
  replyPreview?: string | null;
  message: string;
}

/**
 * AI 对话会话摘要（对应 `/api/v1/ai/conversations`）。
 */
export interface AiConversation {
  id: EntityId;
  title: string;
  providerCode?: string | null;
  modelName?: string | null;
  messageCount: number;
  updatedAt?: string | null;
}

export interface CreateConversationPayload {
  title?: string;
  providerCode?: string;
  modelName?: string;
}

/**
 * 单条会话消息记录（对应 `/api/v1/ai/conversations/{id}/messages`）。
 */
export interface AiMessage {
  id: EntityId;
  conversationId: EntityId;
  role: 'user' | 'assistant' | 'system' | string;
  content: string;
  providerCode?: string | null;
  modelName?: string | null;
  promptTokens?: number | null;
  completionTokens?: number | null;
  piiRedactedCount?: number | null;
  createdAt?: string | null;
  /** 实时对话响应附带的扩展治理遥测字段（本地会话态透传展示） */
  totalTokens?: number | null;
  latencyMs?: number | null;
  eventLogId?: EntityId | null;
  fallbackUsed?: boolean;
  reasoningContent?: string | null;
  citations?: AiCitationItem[] | null;
  blockedMessage?: string | null;
}

/**
 * 对话补全与 SSE 流式对话请求体。
 */
export interface AiChatRequest {
  conversationId?: EntityId;
  providerCode?: string;
  modelName?: string;
  prompt: string;
  systemPrompt?: string;
  temperature?: number;
  maxTokens?: number;
  kbIds?: number[];
}

/**
 * 同步对话补全或 SSE `done` 事件返回的标准回复结构。
 */
export interface AiChatReply {
  conversationId: EntityId;
  content: string;
  reasoningContent?: string | null;
  citations?: AiCitationItem[] | null;
  providerCode: string;
  modelName: string;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  latencyMs: number;
  piiRedactedCount: number;
  eventLogId?: EntityId | null;
  fallbackUsed: boolean;
  guardSummary?: string | null;
  traceId?: string | null;
}

/**
 * SSE 流式事件联合类型（严格匹配后端 `delta` / `reasoning` / `citations` / `blocked` / `done` / `error` 事件）。
 */
export type AiStreamEvent =
  | { type: 'delta'; delta: string }
  | { type: 'reasoning'; reasoning: string }
  | { type: 'citations'; citations: AiCitationItem[] }
  | { type: 'blocked'; code?: string; message: string; content?: string }
  | { type: 'done'; reply: AiChatReply }
  | { type: 'error'; code: string; message: string };

/**
 * 不可篡改 AI 事件审计日志（`Model-Visible ⟺ Logged`，严格落库于企业自有数据库）。
 */
export interface AiEventLog {
  id: EntityId;
  traceId: string;
  conversationId?: EntityId | null;
  username: string;
  departmentId?: EntityId | null;
  providerCode: string;
  modelName: string;
  sanitizedInput?: string | null;
  modelOutput?: string | null;
  guardSummary?: string | null;
  piiRedactedCount: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  latencyMs: number;
  status: string;
  errorMessage?: string | null;
  fallbackUsed: boolean;
  createdAt: string;
}

/**
 * 部门级 Token 配额策略（对应 `/api/v1/ai/quotas`）。
 */
export interface AiQuotaPolicy {
  id: EntityId;
  departmentId: EntityId;
  dailyTokenLimit: number;
  monthlyTokenLimit: number;
  enabled: boolean;
  remark?: string | null;
  updatedAt?: string | null;
}

export interface AiQuotaPolicyPayload {
  departmentId: EntityId;
  dailyTokenLimit: number;
  monthlyTokenLimit: number;
  enabled: boolean;
  remark?: string;
}

export interface AiModelUsageItem {
  providerCode?: string;
  modelName: string;
  promptTokens?: number;
  completionTokens?: number;
  totalTokens: number;
  requests: number;
  requestCount?: number;
  estimatedCostRmb?: number;
}

export interface AiDepartmentUsageItem {
  departmentId: EntityId | null;
  promptTokens?: number;
  completionTokens?: number;
  totalTokens: number;
  requests: number;
  requestCount?: number;
}

/**
 * AI 网关 Token 消耗与模型/部门分布聚合视图（对应 `/api/v1/ai/usage/summary`）。
 */
export interface AiUsageSummary {
  totalTokens: number;
  totalPromptTokens: number;
  totalCompletionTokens: number;
  totalRequests: number;
  todayTokens?: number;
  monthTokens?: number;
  totalBlockedEvents?: number;
  totalPiiRedactions?: number;
  totalEstimatedCostRmb?: number;
  byModel: AiModelUsageItem[];
  byDepartment: AiDepartmentUsageItem[];
}

/**
 * AI 网关每日 Token 用量与估算人民币成本趋势项（对应 `/api/v1/ai/usage/trend`）。
 */
export interface DailyUsageTrendItem {
  date: string;
  requestCount: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  estimatedCostRmb: number;
}
