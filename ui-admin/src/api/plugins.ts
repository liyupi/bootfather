import { http, type PageResult } from '@/utils/http';
import type {
  AiBridgeConnector,
  AiBridgeConnectorPayload,
  AiBridgeInvokeRequest,
  AiBridgeInvokeResult,
  ChatBiAskRequest,
  ChatBiAskResult,
  ChatBiQueryLog,
  ChatBiTablePolicy,
  ChatBiTablePolicyPayload,
  ChatBiValidateSqlRequest,
  ChatBiValidateSqlResult,
  CreatePayOrderRequest,
  CreatePayOrderResult,
  LaunchWorkflowInstanceRequest,
  PayOrder,
  PayOrderSyncResult,
  PayReconcileSummary,
  RefundPayOrderRequest,
  RefundPayOrderResult,
  SocialAuthorizeUrlRequest,
  SocialAuthorizeUrlResult,
  SocialBindTicketRequest,
  SocialBindingItem,
  SocialBotNotifyRequest,
  SocialBotNotifyResult,
  SocialCallbackSimulateRequest,
  SocialProviderInfo,
  WorkflowDefinition,
  WorkflowDefinitionPayload,
  WorkflowInstance,
  WorkflowTask,
  WorkflowTaskActionRequest,
} from '@/types/plugins';

/**
 * Stage 8 五大可插拔业务扩展插件统一 HTTP 客户端。
 *
 * 所有接口统一经由 `http` 实例自动附加 `Authorization: Bearer <token>` 与 `X-Tenant-Id`；
 * AI 桥接调用与 ChatBI 问数接口放宽超时阈值，确保复杂推理或聚合查询平稳返回。
 */
export const pluginsApi = {
  // ============================================================================
  // 1. AI Ecosystem Bridge (/api/v1/plugins/ai-bridge)
  // ============================================================================
  listBridgeConnectors(): Promise<AiBridgeConnector[]> {
    return http.get<AiBridgeConnector[]>('/plugins/ai-bridge/connectors');
  },

  createBridgeConnector(payload: AiBridgeConnectorPayload): Promise<AiBridgeConnector> {
    return http.post<AiBridgeConnector>('/plugins/ai-bridge/connectors', payload);
  },

  updateBridgeConnector(id: number, payload: AiBridgeConnectorPayload): Promise<AiBridgeConnector> {
    return http.put<AiBridgeConnector>(`/plugins/ai-bridge/connectors/${id}`, payload);
  },

  deleteBridgeConnector(id: number): Promise<void> {
    return http.delete<void>(`/plugins/ai-bridge/connectors/${id}`);
  },

  async invokeBridgeConnector(
    id: number,
    payload: AiBridgeInvokeRequest,
  ): Promise<AiBridgeInvokeResult> {
    const raw = await http.post<AiBridgeInvokeResult>(
      `/plugins/ai-bridge/connectors/${id}/invoke`,
      payload,
      { timeout: 120000 },
    );
    return {
      ...raw,
      output: raw.output ?? raw.outputText ?? '',
      rawMetadata: raw.rawMetadata ?? raw.rawOutputs ?? null,
    };
  },

  // ============================================================================
  // 2. Secure ChatBI (/api/v1/plugins/chatbi)
  // ============================================================================
  listChatBiPolicies(): Promise<ChatBiTablePolicy[]> {
    return http.get<ChatBiTablePolicy[]>('/plugins/chatbi/policies');
  },

  createChatBiPolicy(payload: ChatBiTablePolicyPayload): Promise<ChatBiTablePolicy> {
    return http.post<ChatBiTablePolicy>('/plugins/chatbi/policies', payload);
  },

  updateChatBiPolicy(id: number, payload: ChatBiTablePolicyPayload): Promise<ChatBiTablePolicy> {
    return http.put<ChatBiTablePolicy>(`/plugins/chatbi/policies/${id}`, payload);
  },

  deleteChatBiPolicy(id: number): Promise<void> {
    return http.delete<void>(`/plugins/chatbi/policies/${id}`);
  },

  askChatBi(payload: ChatBiAskRequest): Promise<ChatBiAskResult> {
    return http.post<ChatBiAskResult>('/plugins/chatbi/ask', payload, {
      timeout: 120000,
    });
  },

  validateChatBiSql(payload: ChatBiValidateSqlRequest): Promise<ChatBiValidateSqlResult> {
    return http.post<ChatBiValidateSqlResult>('/plugins/chatbi/validate-sql', payload);
  },

  listChatBiHistory(): Promise<ChatBiQueryLog[]> {
    return http.get<ChatBiQueryLog[]>('/plugins/chatbi/history');
  },

  // ============================================================================
  // 3. Unified Pay Center (/api/v1/plugins/pay)
  // ============================================================================
  listPayOrders(
    params: {
      page?: number;
      pageSize?: number;
      keyword?: string;
      status?: string;
      channelCode?: string;
    } = {},
  ): Promise<PageResult<PayOrder>> {
    return http.get<PageResult<PayOrder>>('/plugins/pay/orders', {
      params: {
        page: params.page ?? 1,
        pageSize: params.pageSize ?? 20,
        keyword: params.keyword?.trim() || undefined,
        status: params.status || undefined,
        channelCode: params.channelCode || undefined,
      },
    });
  },

  createPayOrder(payload: CreatePayOrderRequest): Promise<CreatePayOrderResult> {
    return http.post<CreatePayOrderResult>('/plugins/pay/orders', payload);
  },

  refundPayOrder(
    orderNo: string,
    payload: RefundPayOrderRequest = {},
  ): Promise<RefundPayOrderResult> {
    return http.post<RefundPayOrderResult>(
      `/plugins/pay/orders/${encodeURIComponent(orderNo)}/refund`,
      payload,
    );
  },

  closePayOrder(idOrOrderNo: number | string, reason?: string): Promise<PayOrder> {
    return http.post<PayOrder>(
      `/plugins/pay/orders/${encodeURIComponent(String(idOrOrderNo))}/close`,
      reason ? { reason } : {},
    );
  },

  syncPayOrder(idOrOrderNo: number | string): Promise<PayOrderSyncResult> {
    return http.post<PayOrderSyncResult>(
      `/plugins/pay/orders/${encodeURIComponent(String(idOrOrderNo))}/sync`,
    );
  },

  getPayReconcileSummary(): Promise<PayReconcileSummary> {
    return http.get<PayReconcileSummary>('/plugins/pay/reconcile/summary');
  },

  // ============================================================================
  // 4. Social & Enterprise SSO (/api/v1/plugins/social)
  // ============================================================================
  listSocialProviders(): Promise<SocialProviderInfo[]> {
    return http.get<SocialProviderInfo[]>('/plugins/social/providers');
  },

  listSocialBindings(): Promise<SocialBindingItem[]> {
    return http.get<SocialBindingItem[]>('/plugins/social/bindings');
  },

  createSocialAuthorizeUrl(
    payload: SocialAuthorizeUrlRequest,
  ): Promise<SocialAuthorizeUrlResult | string> {
    return http.post<SocialAuthorizeUrlResult | string>(
      '/plugins/social/bindings/authorize-url',
      payload,
    );
  },

  simulateSocialCallback(payload: SocialCallbackSimulateRequest): Promise<SocialBindingItem> {
    return http.post<SocialBindingItem>('/plugins/social/bindings/callback-simulate', payload);
  },

  bindSocialTicket(payload: SocialBindTicketRequest): Promise<SocialBindingItem> {
    return http.post<SocialBindingItem>('/plugins/social/bind-ticket', payload);
  },

  deleteSocialBinding(id: number): Promise<void> {
    return http.delete<void>(`/plugins/social/bindings/${id}`);
  },

  sendSocialBotNotify(payload: SocialBotNotifyRequest): Promise<SocialBotNotifyResult> {
    return http.post<SocialBotNotifyResult>('/plugins/social/bot/notify', payload);
  },

  // ============================================================================
  // 5. Approval Workflow & AI HITL (/api/v1/plugins/workflow)
  // ============================================================================
  listWorkflowDefinitions(silent = false): Promise<WorkflowDefinition[]> {
    return http.get<WorkflowDefinition[]>(
      '/plugins/workflow/definitions',
      silent ? { headers: { 'X-Silent-Error': '1' } } : undefined,
    );
  },

  createWorkflowDefinition(payload: WorkflowDefinitionPayload): Promise<WorkflowDefinition> {
    return http.post<WorkflowDefinition>('/plugins/workflow/definitions', payload);
  },

  updateWorkflowDefinition(
    id: number,
    payload: WorkflowDefinitionPayload,
  ): Promise<WorkflowDefinition> {
    return http.put<WorkflowDefinition>(`/plugins/workflow/definitions/${id}`, payload);
  },

  deleteWorkflowDefinition(id: number): Promise<void> {
    return http.delete<void>(`/plugins/workflow/definitions/${id}`);
  },

  listWorkflowInstances(params?: {
    status?: string;
    businessType?: string;
    mineOnly?: boolean;
  }): Promise<WorkflowInstance[]> {
    return http.get<WorkflowInstance[]>('/plugins/workflow/instances', {
      params: {
        ...(params?.status ? { status: params.status } : {}),
        ...(params?.businessType ? { businessType: params.businessType } : {}),
        ...(params?.mineOnly ? { mineOnly: true } : {}),
      },
    });
  },

  listMyWorkflowTasks(scope: 'PENDING' | 'DONE' = 'PENDING'): Promise<WorkflowTask[]> {
    return http.get<WorkflowTask[]>('/plugins/workflow/tasks/my', {
      params: { scope },
    });
  },

  withdrawWorkflowInstance(id: number, comment?: string): Promise<WorkflowInstance> {
    return http.post<WorkflowInstance>(
      `/plugins/workflow/instances/${id}/withdraw`,
      comment ? { comment } : {},
    );
  },

  launchWorkflowInstance(payload: LaunchWorkflowInstanceRequest): Promise<WorkflowInstance> {
    return http.post<WorkflowInstance>('/plugins/workflow/instances', payload);
  },

  listWorkflowInstanceTasks(instanceId: number): Promise<WorkflowTask[]> {
    return http.get<WorkflowTask[]>(`/plugins/workflow/instances/${instanceId}/tasks`);
  },

  approveWorkflowTask(
    taskId: number,
    payload: WorkflowTaskActionRequest = {},
  ): Promise<WorkflowInstance> {
    return http.post<WorkflowInstance>(`/plugins/workflow/tasks/${taskId}/approve`, payload);
  },

  rejectWorkflowTask(
    taskId: number,
    payload: WorkflowTaskActionRequest = {},
  ): Promise<WorkflowInstance> {
    return http.post<WorkflowInstance>(`/plugins/workflow/tasks/${taskId}/reject`, payload);
  },

  transferWorkflowTask(
    taskId: number,
    payload: WorkflowTaskActionRequest,
  ): Promise<WorkflowInstance> {
    return http.post<WorkflowInstance>(`/plugins/workflow/tasks/${taskId}/transfer`, payload);
  },

  returnWorkflowTask(
    taskId: number,
    payload: WorkflowTaskActionRequest = {},
  ): Promise<WorkflowInstance> {
    return http.post<WorkflowInstance>(`/plugins/workflow/tasks/${taskId}/return`, payload);
  },
};
