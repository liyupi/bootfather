import { http } from '@/utils/http';
import type {
  AgentWorkflowCheckpoint,
  AgentWorkflowDef,
  AgentWorkflowPayload,
  AgentWorkflowRun,
  LaunchWorkflowRunRequest,
  McpAgentRunRequest,
  McpAgentRunResult,
  McpRemoteToolInvokeRequest,
  McpServerItem,
  McpServerPayload,
  McpToolInvokeRequest,
  McpToolInvokeResult,
  McpToolItem,
  ResumeWorkflowRunRequest,
} from '@/types/mcpAgent';

/**
 * Stage 6 双向受控 MCP 中枢与 Agent Graph 工作流接口封装。
 *
 * 所有请求均经统一 `http` 客户端自动注入 Sa-Token Bearer 认证与 `X-Tenant-Id` 多租户头；
 * Agent 多步推理、工具执行与工作流恢复接口放宽超时阈值以适配模型与远程 MCP 延迟。
 */
export const mcpAgentApi = {
  // ============================================================================
  // Controlled MCP Hub (/api/v1/ai/mcp)
  // ============================================================================
  listTools(): Promise<McpToolItem[]> {
    return http.get<McpToolItem[]>('/ai/mcp/tools');
  },

  invokeTool(toolName: string, payload: McpToolInvokeRequest): Promise<McpToolInvokeResult> {
    return http.post<McpToolInvokeResult>(
      `/ai/mcp/tools/${encodeURIComponent(toolName)}/invoke`,
      payload,
      { timeout: 60000 },
    );
  },

  listServers(): Promise<McpServerItem[]> {
    return http.get<McpServerItem[]>('/ai/mcp/servers');
  },

  createServer(payload: McpServerPayload): Promise<McpServerItem> {
    return http.post<McpServerItem>('/ai/mcp/servers', payload);
  },

  updateServer(id: number, payload: McpServerPayload): Promise<McpServerItem> {
    return http.put<McpServerItem>(`/ai/mcp/servers/${id}`, payload);
  },

  deleteServer(id: number): Promise<void> {
    return http.delete<void>(`/ai/mcp/servers/${id}`);
  },

  listServerTools(id: number): Promise<McpToolItem[]> {
    return http.get<McpToolItem[]>(`/ai/mcp/servers/${id}/tools`, {
      timeout: 45000,
    });
  },

  invokeServerTool(
    id: number,
    payload: McpRemoteToolInvokeRequest,
  ): Promise<McpToolInvokeResult> {
    return http.post<McpToolInvokeResult>(`/ai/mcp/servers/${id}/invoke`, payload, {
      timeout: 60000,
    });
  },

  runAgent(payload: McpAgentRunRequest): Promise<McpAgentRunResult> {
    return http.post<McpAgentRunResult>('/ai/mcp/agent-run', payload, {
      timeout: 120000,
    });
  },

  // ============================================================================
  // Agent Graph Workflows & Checkpoints (/api/v1/ai/workflows)
  // ============================================================================
  listWorkflows(): Promise<AgentWorkflowDef[]> {
    return http.get<AgentWorkflowDef[]>('/ai/workflows');
  },

  createWorkflow(payload: AgentWorkflowPayload): Promise<AgentWorkflowDef> {
    return http.post<AgentWorkflowDef>('/ai/workflows', payload);
  },

  updateWorkflow(id: number, payload: AgentWorkflowPayload): Promise<AgentWorkflowDef> {
    return http.put<AgentWorkflowDef>(`/ai/workflows/${id}`, payload);
  },

  deleteWorkflow(id: number): Promise<void> {
    return http.delete<void>(`/ai/workflows/${id}`);
  },

  launchWorkflowRun(
    workflowId: number,
    payload: LaunchWorkflowRunRequest,
  ): Promise<AgentWorkflowRun> {
    return http.post<AgentWorkflowRun>(`/ai/workflows/${workflowId}/runs`, payload, {
      timeout: 120000,
    });
  },

  listWorkflowRuns(): Promise<AgentWorkflowRun[]> {
    return http.get<AgentWorkflowRun[]>('/ai/workflows/runs');
  },

  getWorkflowRun(runId: string): Promise<AgentWorkflowRun> {
    return http.get<AgentWorkflowRun>(`/ai/workflows/runs/${encodeURIComponent(runId)}`);
  },

  listRunCheckpoints(runId: string): Promise<AgentWorkflowCheckpoint[]> {
    return http.get<AgentWorkflowCheckpoint[]>(
      `/ai/workflows/runs/${encodeURIComponent(runId)}/checkpoints`,
    );
  },

  resumeWorkflowRun(
    runId: string,
    payload: ResumeWorkflowRunRequest = {},
  ): Promise<AgentWorkflowRun> {
    return http.post<AgentWorkflowRun>(
      `/ai/workflows/runs/${encodeURIComponent(runId)}/resume`,
      payload,
      { timeout: 120000 },
    );
  },
};
