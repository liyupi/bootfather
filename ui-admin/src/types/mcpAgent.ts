/**
 * Stage 6 双向受控 MCP 工具中枢、外部 MCP Server 代理与 Agent Graph 工作流契约类型。
 *
 * 字段命名严格对齐后端 OpenAPI 3.1 响应 DTO（100% 净室原创领域模型）。
 */

export type McpRiskLevel = 'LOW' | 'MEDIUM' | 'HIGH';

export const MCP_RISK_LEVELS: readonly McpRiskLevel[] = ['LOW', 'MEDIUM', 'HIGH'] as const;

export type McpTransportType = 'HTTP_JSON' | 'STREAMABLE_HTTP' | 'SSE' | 'MOCK';

export const MCP_TRANSPORT_TYPES: readonly McpTransportType[] = [
  'STREAMABLE_HTTP',
  'HTTP_JSON',
  'SSE',
  'MOCK',
] as const;

/**
 * 受控 MCP 工具元数据视图（对应 `GET /ai/mcp/tools` 与 `GET /ai/mcp/servers/{id}/tools`）。
 */
export interface McpToolItem {
  name: string;
  description?: string | null;
  /** 访问该工具所需的 Sa-Token 权限码（空表示登录态即可调用） */
  requiredPermission?: string | null;
  riskLevel: McpRiskLevel | string;
  /** 高危操作是否需要显式审批门禁 */
  requireApproval: boolean;
  /** 工具来源标识（本地 `@BootFatherMcpTool` 或外部 MCP Server 编码） */
  source: string;
  /** 当前登录主体是否具备调用该工具的 RBAC 授权 */
  authorized: boolean;
  /** JSON Schema（兼容后端以对象或序列化字符串返回） */
  inputSchema?: Record<string, unknown> | string | null;
}

/**
 * 本地受控 MCP 工具直接调用请求体（对应 `POST /ai/mcp/tools/{toolName}/invoke`）。
 */
export interface McpToolInvokeRequest {
  arguments: Record<string, unknown>;
}

/**
 * 外部 MCP Server 远程工具调用请求体（对应 `POST /ai/mcp/servers/{id}/invoke`）。
 */
export interface McpRemoteToolInvokeRequest {
  toolName: string;
  arguments: Record<string, unknown>;
}

/**
 * MCP 工具单次调用结果与治理回执（对应本地与远程 invoke 接口）。
 */
export interface McpToolInvokeResult {
  toolName: string;
  success: boolean;
  output?: unknown;
  latencyMs: number;
  eventLogId?: number | null;
  errorMessage?: string | null;
}

/**
 * 外部 MCP Server 注册配置（对应 `GET /ai/mcp/servers`）。
 */
export interface McpServerItem {
  id: number;
  serverCode: string;
  serverName: string;
  endpointUrl: string;
  transportType: McpTransportType | string;
  authHeaderMasked?: string | null;
  enabled: boolean;
  timeoutSeconds: number;
  maxSteps: number;
  remark?: string | null;
  updatedAt?: string | null;
}

/**
 * 新增或编辑外部 MCP Server 请求体；编辑时留空 `authHeader` 保持既有凭证不变。
 */
export interface McpServerPayload {
  serverCode: string;
  serverName: string;
  endpointUrl: string;
  transportType: McpTransportType | string;
  authHeader?: string;
  enabled: boolean;
  timeoutSeconds: number;
  maxSteps: number;
  remark?: string;
}

/**
 * 受控 Agent Tool-Loop 运行请求体（对应 `POST /ai/mcp/agent-run`）。
 */
export interface McpAgentRunRequest {
  prompt: string;
  providerCode?: string;
  modelName?: string;
  /** 最大工具调用步数熔断上限（防死循环与费用失控） */
  maxSteps: number;
}

/**
 * Agent Tool-Loop 单步工具执行轨迹。
 */
export interface McpAgentStepTrace {
  step: number;
  toolName: string;
  argumentsJson?: string | null;
  output?: string | null;
  status: string;
  latencyMs: number;
}

/**
 * 受控 Agent Tool-Loop 运行响应体（对应 `POST /ai/mcp/agent-run`）。
 */
export interface McpAgentRunResult {
  finalAnswer: string;
  stepsExecuted: number;
  traces: McpAgentStepTrace[];
  providerCode?: string | null;
  modelName?: string | null;
  eventLogId?: number | null;
}

export type WorkflowStatus = 'ACTIVE' | 'DRAFT' | 'DISABLED';

export const WORKFLOW_STATUSES: readonly WorkflowStatus[] = ['ACTIVE', 'DRAFT', 'DISABLED'] as const;

export type WorkflowRunStatus = 'RUNNING' | 'PAUSED_CHECKPOINT' | 'COMPLETED' | 'FAILED';

export const WORKFLOW_RUN_STATUSES: readonly WorkflowRunStatus[] = [
  'PAUSED_CHECKPOINT',
  'RUNNING',
  'COMPLETED',
  'FAILED',
] as const;

/**
 * Agent Graph 工作流定义（对应 `GET /ai/workflows`）。
 */
export interface AgentWorkflowDef {
  id: number;
  workflowCode: string;
  workflowName: string;
  description?: string | null;
  nodesJson: string;
  maxSteps: number;
  status: WorkflowStatus | string;
  engineName?: string | null;
  updatedAt?: string | null;
}

/**
 * 新增或编辑 Agent Graph 工作流请求体（对应 `POST /ai/workflows` 与 `PUT /ai/workflows/{id}`）。
 */
export interface AgentWorkflowPayload {
  workflowCode: string;
  workflowName: string;
  description?: string;
  nodesJson: string;
  maxSteps: number;
  status?: WorkflowStatus | string;
}

/**
 * 启动工作流实例请求体（对应 `POST /ai/workflows/{id}/runs`）。
 */
export interface LaunchWorkflowRunRequest {
  input: string;
  /** 为 false 时在 HUMAN_APPROVAL 节点自动挂起并落库 Checkpoint，等待人工审批恢复 */
  autoApprove?: boolean;
}

/**
 * 从持久化 Checkpoint 恢复工作流请求体（对应 `POST /ai/workflows/runs/{runId}/resume`）。
 */
export interface ResumeWorkflowRunRequest {
  approved?: boolean;
  approvalComment?: string;
  additionalInput?: string;
}

/**
 * Agent Graph 工作流运行实例（对应 `GET /ai/workflows/runs` 与 `GET /ai/workflows/runs/{runId}`）。
 */
export interface AgentWorkflowRun {
  id: number;
  runId: string;
  workflowId: number;
  workflowCode: string;
  workflowName?: string | null;
  status: WorkflowRunStatus | string;
  currentNodeId?: string | null;
  stateJson?: string | null;
  stepsExecuted?: number;
  stepCount: number;
  inputPrompt?: string | null;
  outputSummary?: string | null;
  engineName?: string | null;
  startedAt?: string | null;
  completedAt?: string | null;
  checkpoints?: AgentWorkflowCheckpoint[];
}

/**
 * 持久化到 `bf_ai_workflow_checkpoint` 的状态机检查点快照。
 */
export interface AgentWorkflowCheckpoint {
  id: number;
  runId: string;
  stepIndex?: number;
  checkpointSeq: number;
  nodeId: string;
  nodeName?: string | null;
  nodeType?: string | null;
  checkpointStatus?: string | null;
  stateSnapshotJson?: string | null;
  resumeToken?: string | null;
  note?: string | null;
  createdAt?: string | null;
}

/**
 * 从 `nodesJson` 解析出的标准化 DAG 节点模型，用于水平流程图预览与节点状态高亮。
 */
export interface ParsedWorkflowNode {
  id: string;
  name: string;
  type: string;
  isApprovalGate: boolean;
  interruptBefore?: boolean;
  toolName?: string;
  description?: string;
  prompt?: string;
  next?: string;
  config?: Record<string, unknown>;
  raw: Record<string, unknown>;
}

export interface ParsedWorkflowGraph {
  nodes: ParsedWorkflowNode[];
  valid: boolean;
  error?: string;
}

function asRecord(value: unknown): Record<string, unknown> | null {
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    return value as Record<string, unknown>;
  }
  return null;
}

function pickString(record: Record<string, unknown>, keys: string[]): string | undefined {
  for (const key of keys) {
    const val = record[key];
    if (typeof val === 'string' && val.trim().length > 0) {
      return val.trim();
    }
  }
  return undefined;
}

/**
 * 将后端返回的 `inputSchema`（对象或 JSON 字符串）安全规整为普通对象。
 */
export function normalizeInputSchema(
  raw?: Record<string, unknown> | string | null,
): Record<string, unknown> | null {
  if (!raw) {
    return null;
  }
  if (typeof raw === 'string') {
    try {
      return asRecord(JSON.parse(raw));
    } catch {
      return null;
    }
  }
  return asRecord(raw);
}

/**
 * 依据 MCP 工具的 JSON Schema `properties` 自动构造可编辑的默认参数样本对象，减少手工拼接错误。
 */
export function buildSampleArgumentsFromSchema(
  raw?: Record<string, unknown> | string | null,
): Record<string, unknown> {
  const schema = normalizeInputSchema(raw);
  const properties = schema ? asRecord(schema.properties) : null;
  if (!properties) {
    return {};
  }

  const sample: Record<string, unknown> = {};
  for (const [key, propRaw] of Object.entries(properties)) {
    const prop = asRecord(propRaw);
    if (!prop) {
      sample[key] = '';
      continue;
    }
    if ('default' in prop && prop.default !== undefined) {
      sample[key] = prop.default;
      continue;
    }
    if (Array.isArray(prop.enum) && prop.enum.length > 0) {
      sample[key] = prop.enum[0];
      continue;
    }
    const typeVal = Array.isArray(prop.type) ? prop.type[0] : prop.type;
    switch (typeVal) {
      case 'number':
      case 'integer':
        sample[key] = 0;
        break;
      case 'boolean':
        sample[key] = false;
        break;
      case 'array':
        sample[key] = [];
        break;
      case 'object':
        sample[key] = {};
        break;
      default:
        sample[key] = '';
        break;
    }
  }
  return sample;
}

/**
 * 安全格式化 JSON 字符串或任意值为易读缩进文本；非 JSON 文本原样返回。
 */
export function prettyPrintJson(raw?: unknown): string {
  if (raw === null || raw === undefined) {
    return '';
  }
  if (typeof raw === 'string') {
    const trimmed = raw.trim();
    if (!trimmed) {
      return '';
    }
    try {
      return JSON.stringify(JSON.parse(trimmed), null, 2);
    } catch {
      return raw;
    }
  }
  try {
    return JSON.stringify(raw, null, 2);
  } catch {
    return String(raw);
  }
}

/**
 * 解析工作流 `nodesJson` 为水平 DAG 节点序列。
 * 兼容顶层数组 `[{ id, type, name, ... }]` 与图对象 `{ nodes: [...], edges?: [...] }` 两种常见定义格式。
 */
export function parseWorkflowNodes(nodesJson?: string | null): ParsedWorkflowGraph {
  if (!nodesJson || !nodesJson.trim()) {
    return { nodes: [], valid: true };
  }

  let parsed: unknown;
  try {
    parsed = JSON.parse(nodesJson);
  } catch (err) {
    return {
      nodes: [],
      valid: false,
      error: err instanceof Error ? err.message : 'Invalid JSON',
    };
  }

  let rawNodes: unknown[] = [];
  if (Array.isArray(parsed)) {
    rawNodes = parsed;
  } else {
    const obj = asRecord(parsed);
    if (obj && Array.isArray(obj.nodes)) {
      rawNodes = obj.nodes;
    } else {
      return {
        nodes: [],
        valid: false,
        error: 'Expected a JSON array of nodes or an object with a "nodes" array',
      };
    }
  }

  const nodes: ParsedWorkflowNode[] = rawNodes.map((entry, idx) => {
    const rec = asRecord(entry) ?? {};
    const cfg = asRecord(rec.config) ?? undefined;
    const id = pickString(rec, ['nodeId', 'id', 'key', 'code']) || `node_${idx + 1}`;
    const type = (pickString(rec, ['nodeType', 'type', 'kind', 'role']) || 'STEP').toUpperCase();
    const name = pickString(rec, ['nodeName', 'name', 'label', 'title']) || id;
    const toolName =
      pickString(rec, ['toolName', 'tool', 'mcpTool']) ||
      (cfg ? pickString(cfg, ['toolName', 'tool']) : undefined);
    const description = pickString(rec, ['description', 'remark', 'summary']);
    const prompt =
      pickString(rec, ['prompt', 'instruction', 'systemPrompt']) ||
      (cfg ? pickString(cfg, ['systemPrompt', 'prompt']) : undefined);
    const next = pickString(rec, ['next', 'nextNodeId', 'target']);
    const interruptBefore = Boolean(rec.interruptBefore || rec.requireApproval);

    const isApprovalGate =
      type.includes('APPROVAL') ||
      type.includes('HUMAN') ||
      type === 'CHECKPOINT' ||
      interruptBefore ||
      rec.checkpoint === true;

    return {
      id,
      name,
      type,
      isApprovalGate,
      interruptBefore,
      toolName,
      description,
      prompt,
      next,
      config: cfg,
      raw: rec,
    };
  });

  return { nodes, valid: true };
}
