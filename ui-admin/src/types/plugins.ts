import type { AuthSubject } from '@/types/iam';

/**
 * Stage 8 可插拔业务扩展插件契约类型。
 *
 * 覆盖 5 大企业高频扩展插件：
 * 1. AI Ecosystem Bridge (`/plugins/ai-bridge`) — Dify / RAGFlow / 百炼纳管与脱敏调用
 * 2. Secure ChatBI (`/plugins/chatbi`) — AST 只读安全问数与 ECharts 可视化
 * 3. Unified Pay Center (`/plugins/pay`) — 微信 / 支付宝 / Stripe 统一收银与对账
 * 4. Social & Enterprise SSO (`/plugins/social`) — 微信 / 企微 / 钉钉 / 飞书绑定与机器人通知
 * 5. Approval Workflow & AI HITL (`/plugins/workflow`) — 会签 / 或签审批流与高危 AI 工具人工介入
 */

// ============================================================================
// 1. AI Ecosystem Bridge (/api/v1/plugins/ai-bridge)
// ============================================================================

export type AiBridgePlatformType = 'DIFY_WORKFLOW' | 'RAGFLOW_RETRIEVER' | 'BAILIAN_APP';

export const AI_BRIDGE_PLATFORM_TYPES: readonly AiBridgePlatformType[] = [
  'DIFY_WORKFLOW',
  'RAGFLOW_RETRIEVER',
  'BAILIAN_APP',
] as const;

/**
 * 外部 AI 生态连接器实体（对应 `GET /plugins/ai-bridge/connectors`）。
 */
export interface AiBridgeConnector {
  id: number;
  connectorCode: string;
  connectorName: string;
  platformType: AiBridgePlatformType | string;
  endpointUrl: string;
  appId?: string | null;
  apiKeyMasked?: string | null;
  piiMaskingEnabled?: boolean;
  timeoutSeconds?: number;
  enabled: boolean;
  remark?: string | null;
  updatedAt?: string | null;
  createdAt?: string | null;
}

/**
 * 新增或编辑 AI 生态连接器请求体；编辑时留空 `apiKey` 保留原有密钥。
 */
export interface AiBridgeConnectorPayload {
  connectorCode: string;
  connectorName: string;
  platformType: AiBridgePlatformType | string;
  endpointUrl: string;
  appId?: string;
  apiKey?: string;
  piiMaskingEnabled?: boolean;
  timeoutSeconds?: number;
  enabled: boolean;
  remark?: string;
}

/**
 * 连接器在线调测请求体（对应 `POST /plugins/ai-bridge/connectors/{id}/invoke`）。
 */
export interface AiBridgeInvokeRequest {
  query: string;
  inputs?: Record<string, unknown>;
}

/**
 * 连接器调测响应回执（包含 PII 脱敏拦截计数、耗时与平台原始元数据）。
 */
export interface AiBridgeInvokeResult {
  connectorId?: number;
  connectorCode: string;
  platformType: AiBridgePlatformType | string;
  output: string;
  outputText?: string;
  sanitizedQuery?: string;
  piiRedactedCount: number;
  latencyMs: number;
  simulated?: boolean;
  eventLogId?: number | null;
  traceId?: string | null;
  rawMetadata?: Record<string, unknown> | null;
  rawOutputs?: Record<string, unknown> | null;
}

// ============================================================================
// 2. Secure ChatBI (/api/v1/plugins/chatbi)
// ============================================================================

export type ChatBiChartType = 'AUTO' | 'BAR' | 'LINE' | 'PIE' | 'TABLE';

export const CHATBI_CHART_TYPES: readonly ChatBiChartType[] = [
  'AUTO',
  'BAR',
  'LINE',
  'PIE',
  'TABLE',
] as const;

/**
 * ChatBI 授权可查数据表白名单策略（对应 `GET /plugins/chatbi/policies`）。
 */
export interface ChatBiTablePolicy {
  id: number;
  tableName: string;
  displayName?: string | null;
  allowedColumns?: string | string[] | null;
  description?: string | null;
  maxRows?: number;
  enabled: boolean;
  remark?: string | null;
  updatedAt?: string | null;
  createdAt?: string | null;
}

/**
 * 新增或编辑 ChatBI 授权表白名单请求体。
 */
export interface ChatBiTablePolicyPayload {
  tableName: string;
  displayName?: string;
  allowedColumns?: string;
  description?: string;
  maxRows?: number;
  enabled: boolean;
  remark?: string;
}

/**
 * 自然语言安全问数请求体（对应 `POST /plugins/chatbi/ask`）。
 */
export interface ChatBiAskRequest {
  question: string;
  customSql?: string;
  chartType?: ChatBiChartType | string;
}

/**
 * 自然语言问数结果（包含生成的只读 SQL、二维表格数据、ECharts Option 与业务洞察）。
 */
export interface ChatBiAskResult {
  question: string;
  sql: string;
  columns: string[];
  rows: Array<Record<string, unknown>>;
  chartType: string;
  echartsOption?: Record<string, unknown> | null;
  insight?: string | null;
  latencyMs: number;
  rowCount: number;
}

/**
 * JSqlParser AST 安全校验请求体（对应 `POST /plugins/chatbi/validate-sql`）。
 */
export interface ChatBiValidateSqlRequest {
  sql: string;
}

/**
 * JSqlParser AST 安全校验结果：仅放行授权表白名单内的只读 SELECT。
 */
export interface ChatBiValidateSqlResult {
  safe: boolean;
  normalizedSql?: string | null;
  referencedTables: string[];
  reason?: string | null;
}

/**
 * ChatBI 历史问数审计日志（对应 `GET /plugins/chatbi/history`）。
 */
export interface ChatBiQueryLog {
  id: number;
  question?: string | null;
  sql?: string | null;
  generatedSql?: string | null;
  chartType?: string | null;
  rowCount?: number | null;
  latencyMs?: number | null;
  status?: string | null;
  safe?: boolean | null;
  username?: string | null;
  errorMessage?: string | null;
  createdAt?: string | null;
}

// ============================================================================
// 3. Unified Pay Center (/api/v1/plugins/pay)
// ============================================================================

export type PayChannelCode = 'WECHAT_PAY' | 'ALIPAY' | 'STRIPE';

export const PAY_CHANNEL_CODES: readonly PayChannelCode[] = [
  'WECHAT_PAY',
  'ALIPAY',
  'STRIPE',
] as const;

export type PayOrderType = 'ONE_TIME' | 'SUBSCRIPTION';

export const PAY_ORDER_TYPES: readonly PayOrderType[] = ['ONE_TIME', 'SUBSCRIPTION'] as const;

export type PayOrderStatus = 'PENDING' | 'PAID' | 'REFUNDED' | 'CLOSED' | 'FAILED';

/**
 * 统一支付订单记录（金额统一以最小货币单位「分」存储，避免浮点精度误差）。
 */
export interface PayOrder {
  id: number;
  orderNo: string;
  channelCode: PayChannelCode | string;
  productTitle: string;
  amountCents: number;
  currency?: string | null;
  orderType: PayOrderType | string;
  status: PayOrderStatus | string;
  channelTradeNo?: string | null;
  payUrlOrQr?: string | null;
  refundReason?: string | null;
  paidAt?: string | null;
  refundedAt?: string | null;
  remark?: string | null;
  createdAt?: string | null;
  updatedAt?: string | null;
}

/**
 * 发起统一支付下单请求体（对应 `POST /plugins/pay/orders`）。
 */
export interface CreatePayOrderRequest {
  channelCode: PayChannelCode | string;
  productTitle: string;
  amountCents: number;
  currency?: string;
  orderType: PayOrderType | string;
  remark?: string;
}

/**
 * 下单成功回执（1:1 匹配后端扁平 `PayCenterService.CreateOrderView`）。
 */
export interface CreatePayOrderResult {
  id: number;
  orderNo: string;
  channelCode: PayChannelCode | string;
  productTitle: string;
  amountCents: number;
  currency: string;
  orderType: PayOrderType | string;
  status: PayOrderStatus | string;
  checkoutUrl?: string | null;
  qrCodeContent?: string | null;
  prepayId?: string | null;
  simulated: boolean;
  createdAt?: string | null;
}

/**
 * 订单原路退款请求体（对应 `POST /plugins/pay/orders/{orderNo}/refund`）。
 */
export interface RefundPayOrderRequest {
  reason?: string;
}

/**
 * 订单退款结果回执（匹配 `PayCenterService.RefundOrderView`）。
 */
export interface RefundPayOrderResult {
  orderNo: string;
  channelCode: string;
  status: string;
  refundNo: string;
  amountCents: number;
  reason: string;
  message: string;
}

/**
 * 订单状态同步回执（匹配 `PayCenterService.OrderSyncView`）。
 */
export interface PayOrderSyncResult {
  order: PayOrder;
  statusChanged: boolean;
  simulated: boolean;
  message: string;
}

/**
 * 按支付渠道聚合的对账明细项（匹配 `PayCenterService.ChannelReconcileItem`）。
 */
export interface PayChannelReconcileItem {
  channelCode: PayChannelCode | string;
  totalOrders: number;
  paidOrders: number;
  refundedOrders: number;
  paidAmountCents: number;
  refundedAmountCents: number;
}

/**
 * 支付中心汇总对账看板数据（1:1 匹配 `PayCenterService.PayReconcileSummaryView`）。
 */
export interface PayReconcileSummary {
  totalOrders: number;
  pendingOrders: number;
  paidOrders: number;
  refundedOrders: number;
  closedOrders: number;
  paidAmountCents: number;
  refundedAmountCents: number;
  grossReceivedAmountCents: number;
  verifiedWebhookEvents: number;
  byChannel: PayChannelReconcileItem[];
}

// ============================================================================
// 4. Social & Enterprise SSO (/api/v1/plugins/social)
// ============================================================================

export type SocialProviderCode = 'WECHAT_MP' | 'WECOM' | 'DINGTALK' | 'FEISHU';

export const SOCIAL_PROVIDER_CODES: readonly SocialProviderCode[] = [
  'WECHAT_MP',
  'WECOM',
  'DINGTALK',
  'FEISHU',
] as const;

/**
 * 社交与企业身份提供商元数据（对应 `GET /plugins/social/providers`）。
 * 同时兼容后端标准字段（`displayName` / `botNotificationSupported`）与扩展别名。
 */
export interface SocialProviderInfo {
  providerCode: SocialProviderCode | string;
  displayName?: string | null;
  providerName?: string | null;
  category?: string | null;
  enabled?: boolean;
  configured?: boolean;
  appIdMasked?: string | null;
  botNotificationSupported?: boolean;
  supportsBotNotify?: boolean;
  authorizeEndpoint?: string | null;
  description?: string | null;
}

/**
 * 用户与外部身份平台的绑定关系（对应 `GET /plugins/social/bindings`）。
 */
export interface SocialBindingItem {
  id: number;
  userId?: number | null;
  username?: string | null;
  providerCode: SocialProviderCode | string;
  externalUserId?: string | null;
  openId?: string | null;
  unionId?: string | null;
  externalNickname?: string | null;
  avatarUrl?: string | null;
  boundAt?: string | null;
  createdAt?: string | null;
}

/**
 * 生成 OAuth2 / 扫码授权跳转链接请求体。
 */
export interface SocialAuthorizeUrlRequest {
  providerCode: SocialProviderCode | string;
  redirectUri: string;
}

/**
 * 授权链接响应体（兼容 `authorizeUrl` 与 `url` 字段命名）。
 */
export interface SocialAuthorizeUrlResult {
  providerCode?: string;
  authorizeUrl?: string;
  url?: string;
  state?: string;
}

/**
 * 离线联调模拟 OAuth 回调绑定请求体（无真实企业 AppSecret 时的闭环验证通道）。
 */
export interface SocialCallbackSimulateRequest {
  providerCode: SocialProviderCode | string;
  authCode: string;
  externalNickname?: string;
}

/**
 * 企业群机器人 Webhook 通知推送请求体（对应 `POST /plugins/social/bot/notify`）。
 */
export interface SocialBotNotifyRequest {
  channelCode: SocialProviderCode | string;
  webhookUrl: string;
  bindingId?: number;
  title: string;
  markdownContent: string;
}

/**
 * 登录页公开社交 SSO 渠道精简视图（对应 `GET /api/v1/public/social/providers`）。
 */
export interface PublicSocialProvider {
  providerCode: string;
  displayName: string;
  enabled?: boolean;
  botNotificationSupported: boolean;
}

/**
 * 公开社交授权码登录请求（对应 `POST /api/v1/public/social/login`）。
 */
export interface PublicSocialLoginRequest {
  providerCode: string;
  authCode: string;
  state?: string;
  deviceType?: string;
  tenantId?: number | string;
  externalNickname?: string;
  redirectUri?: string;
}

/**
 * 公开社交授权登录回执（匹配 `SocialSsoService.SocialLoginView`）。
 */
export interface SocialLoginView {
  status: 'AUTHENTICATED' | 'UNBOUND' | string;
  accessToken?: string | null;
  expiresInSeconds: number;
  subject?: AuthSubject | null;
  tempBindToken?: string | null;
  providerCode: string;
  openId?: string | null;
  externalNickname?: string | null;
  simulated: boolean;
}

/**
 * 登录后通过临时绑定票据一键完成社交账号绑定请求体（对应 `POST /plugins/social/bind-ticket`）。
 */
export interface SocialBindTicketRequest {
  tempBindToken: string;
}

/**
 * 企业群机器人通知推送回执（对齐后端 `EnterpriseBotNotifier.BotNotifyResult`）。
 */
export interface SocialBotNotifyResult {
  channelCode?: string;
  webhookUrl?: string;
  delivered?: boolean;
  simulated?: boolean;
  httpStatus?: number;
  responseBody?: string;
  message?: string;
  success?: boolean;
  providerCode?: string;
  statusCode?: number;
  latencyMs?: number;
  deliveredAt?: string;
}

// ============================================================================
// 5. Approval Workflow & AI HITL (/api/v1/plugins/workflow)
// ============================================================================

export type ApprovalMode = 'OR_SIGN' | 'AND_SIGN';

export const APPROVAL_MODES: readonly ApprovalMode[] = ['OR_SIGN', 'AND_SIGN'] as const;

export type WorkflowInstanceStatus =
  | 'PENDING'
  | 'RUNNING'
  | 'APPROVED'
  | 'REJECTED'
  | 'RETURNED'
  | 'WITHDRAWN'
  | 'CANCELLED';

export type WorkflowTaskStatus =
  | 'PENDING'
  | 'APPROVED'
  | 'REJECTED'
  | 'TRANSFERRED'
  | 'RETURNED';

/**
 * 轻量审批流程定义（对应 `GET /plugins/workflow/definitions`）。
 */
export interface WorkflowDefinition {
  id: number;
  processCode: string;
  processName: string;
  category?: string | null;
  approvalMode: ApprovalMode | string;
  nodesJson?: string | null;
  description?: string | null;
  enabled?: boolean;
  status?: string | null;
  updatedAt?: string | null;
  createdAt?: string | null;
}

/**
 * 新增或编辑审批流程定义请求体。
 */
export interface WorkflowDefinitionPayload {
  processCode: string;
  processName: string;
  category?: string;
  approvalMode: ApprovalMode | string;
  nodesJson?: string;
  description?: string;
  enabled?: boolean;
  status?: string;
}

/**
 * 审批节点配置项（用于可视化编辑 `nodesJson`）。
 */
export interface ApprovalNodeSpec {
  nodeName: string;
  assignees: string[];
  approvalMode: ApprovalMode | string;
}

/**
 * 审批流运行实例（支持人工发起与 AI HITL 高危工具审批工单双源识别）。
 */
export interface WorkflowInstance {
  id: number;
  instanceNo?: string | null;
  definitionId?: number | null;
  processCode: string;
  processName?: string | null;
  title: string;
  businessKey?: string | null;
  businessType?: string | null;
  sourceType?: string | null;
  aiHitl?: boolean | null;
  applicantId?: number | null;
  applicantName?: string | null;
  initiator?: string | null;
  initiatorName?: string | null;
  currentNodeName?: string | null;
  currentStep?: number | null;
  status: WorkflowInstanceStatus | string;
  businessPayloadJson?: string | null;
  payloadJson?: string | null;
  remark?: string | null;
  completedAt?: string | null;
  createdAt?: string | null;
  updatedAt?: string | null;
  tasks?: WorkflowTask[];
}

/**
 * 发起审批实例请求体（对应 `POST /plugins/workflow/instances`）。
 */
export interface LaunchWorkflowInstanceRequest {
  definitionId?: number;
  processCode: string;
  title: string;
  businessKey?: string;
  sourceType?: string;
  payloadJson?: string;
  remark?: string;
}

/**
 * 审批任务节点项（对应 `GET /plugins/workflow/instances/{id}/tasks`）。
 */
export interface WorkflowTask {
  id: number;
  instanceId: number;
  nodeName?: string | null;
  stepOrder?: number | null;
  approvalMode?: ApprovalMode | string | null;
  assigneeId?: number | null;
  assignee?: string | null;
  assigneeName?: string | null;
  decision?: string | null;
  status: WorkflowTaskStatus | string;
  comment?: string | null;
  actedAt?: string | null;
  createdAt?: string | null;
  updatedAt?: string | null;
}

/**
 * 任务审批操作请求体（通过 / 驳回 / 转交 / 退回）。
 */
export interface WorkflowTaskActionRequest {
  comment?: string;
  targetAssignee?: string;
  transferTo?: string;
  targetNodeName?: string;
}

// ============================================================================
// Pure Formatting & Normalization Helpers
// ============================================================================

/**
 * 将整数「分」格式化为带货币符号的展示金额（兼容 CNY / USD / EUR 等常见币种）。
 */
export function formatCentsAmount(cents?: number | null, currency?: string | null): string {
  const safeCents = typeof cents === 'number' && Number.isFinite(cents) ? cents : 0;
  const code = (currency || 'CNY').toUpperCase();
  const symbol = code === 'USD' ? '$' : code === 'EUR' ? '€' : code === 'GBP' ? '£' : '¥';
  const major = (safeCents / 100).toLocaleString('en-US', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });
  return `${symbol}${major}`;
}

/**
 * 规范化 ChatBI 策略中的允许列清单（兼容逗号分隔字符串或字符串数组）。
 */
export function normalizeAllowedColumns(raw?: string | string[] | null): string[] {
  if (!raw) return [];
  if (Array.isArray(raw)) {
    return raw.map((c) => String(c).trim()).filter(Boolean);
  }
  return raw
    .split(/[,，\s]+/)
    .map((c) => c.trim())
    .filter(Boolean);
}

/**
 * 安全美化打印任意 JSON 对象或 JSON 字符串。
 */
export function prettyFormatJson(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (typeof value === 'string') {
    const trimmed = value.trim();
    if (!trimmed) return '';
    try {
      return JSON.stringify(JSON.parse(trimmed), null, 2);
    } catch {
      return value;
    }
  }
  try {
    return JSON.stringify(value, null, 2);
  } catch {
    return String(value);
  }
}

/**
 * 识别审批流实例是否由 AI Agent 高危工具拦截触发（AI HITL 工单）。
 */
export function isAiHitlInstance(instance?: WorkflowInstance | null): boolean {
  if (!instance) return false;
  if (instance.aiHitl === true) return true;
  const source = (instance.sourceType || '').toUpperCase();
  const code = (instance.processCode || '').toUpperCase();
  const key = (instance.businessKey || '').toUpperCase();
  return (
    source.includes('AI') ||
    source.includes('HITL') ||
    source.includes('MCP') ||
    code.includes('HITL') ||
    code.includes('AI_TOOL') ||
    key.startsWith('HITL') ||
    key.startsWith('MCP')
  );
}

/**
 * 从审批流程定义的 `nodesJson` 安全解析审批节点列表，支持编辑表单双向同步。
 */
export function parseApprovalNodes(nodesJson?: string | null): ApprovalNodeSpec[] {
  if (!nodesJson || !nodesJson.trim()) return [];
  try {
    const parsed: unknown = JSON.parse(nodesJson);
    const list = Array.isArray(parsed)
      ? parsed
      : parsed && typeof parsed === 'object' && Array.isArray((parsed as { nodes?: unknown }).nodes)
        ? (parsed as { nodes: unknown[] }).nodes
        : [];
    return list
      .filter((item): item is Record<string, unknown> => Boolean(item && typeof item === 'object'))
      .map((item, idx) => {
        const rawAssignees = item.approverUserIds ?? item.assignees ?? item.approvers;
        let assignees: string[] = [];
        if (Array.isArray(rawAssignees)) {
          assignees = rawAssignees.map((v) => String(v).trim()).filter(Boolean);
        } else if (typeof rawAssignees === 'string') {
          assignees = rawAssignees
            .split(/[,，\s]+/)
            .map((v) => v.trim())
            .filter(Boolean);
        }
        return {
          nodeName:
            typeof item.nodeName === 'string' && item.nodeName.trim()
              ? item.nodeName.trim()
              : typeof item.name === 'string' && item.name.trim()
                ? item.name.trim()
                : `Step ${idx + 1}`,
          assignees,
          approvalMode:
            typeof item.approvalMode === 'string' && item.approvalMode.trim()
              ? item.approvalMode.trim().toUpperCase()
              : 'OR_SIGN',
        };
      });
  } catch {
    return [];
  }
}
