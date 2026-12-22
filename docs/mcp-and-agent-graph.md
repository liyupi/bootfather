# 双向受控 MCP 与 Agent Graph 工作流（MCP & Agent Graph）

> [返回总览](../README.md) · [AI 网关与 RAG](./ai-gateway-and-rag.md) · [暴露受控 MCP 工具 Cookbook](./cookbook/add-mcp-tool.md) · [扩展插件与信创部署](./plugins-and-xinchuang.md)

企业将 AI Agent 接入内部业务系统时，最常见的两大风险是 **无鉴权 MCP 端点裸奔** 与 **工具死循环/失控写操作**。BootFather 在 `bootfather-core-ai` 与 `bootfather-ai-adapter-springai` 中构建了**双向受控 MCP 引擎**与基于 **Spring AI Alibaba 2.1 `StateGraph`** 的持久化断点工作流。

---

## 1. 注解化暴露受控 MCP 工具（`@BootFatherMcpTool`）

任意 Spring `@Component` Bean 中的公开方法，只需添加 `@BootFatherMcpTool` 即可在启动时由 `McpToolRegistry` 自动扫描注册并生成标准 JSON Schema 入参契约：

```java
@BootFatherMcpTool(
        name = "platform.health.summary",
        description = "查询当前租户平台运行健康摘要与模块装配状态",
        requiredPermission = "ai:mcp:use",
        riskLevel = "LOW",
        requireApproval = false
)
public Map<String, Object> healthSummary(Map<String, Object> args, AuthSubject subject) {
    // 业务逻辑可读取 subject.departmentId() / subject.accessibleDeptIds() 施加行级数据隔离
}
```

### 注解属性说明

| 属性 | 类型 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- |
| `name` | `String` | 必填 | 工具全局唯一标识，推荐三段点分命名（如 `biz.order.refund`） |
| `description` | `String` | 必填 | 工具语义说明，供 LLM 决策与 `tools/list` 返回 |
| `requiredPermission` | `String` | `"ai:mcp:use"` | 调用该工具必须持有的 Sa-Token 权限码（`SUPER_ADMIN` 自动放行） |
| `riskLevel` | `String` | `"LOW"` | 风险等级：`LOW`（只读）、`MEDIUM`（受控写）、`HIGH`（资金/清理/高危操作） |
| `requireApproval` | `boolean` | `false` | 为 `true` 时接入 `HighRiskToolApprovalSeam` 审批缝隙 |

### 强制安全链（零裸奔）

每次调用本地或远端 MCP 工具，都会按以下顺序强制执行：

```mermaid
flowchart LR
    CALL["POST /api/v1/mcp/rpc\n或 /api/v1/ai/mcp/tools/{name}/invoke"] --> AUTH["Sa-Token @SaCheckLogin\n匿名请求返回 HTTP 401 A0100"]
    AUTH --> RBAC["逐工具 RBAC 权限码校验\n无权返回 HTTP 403 A0101 + 落库 BLOCKED"]
    RBAC --> HITL["HighRiskToolApprovalSeam\nrequireApproval=true 时走人工审批单"]
    HITL --> EXEC["安全执行工具方法\n注入 Map args + AuthSubject"]
    EXEC --> AUDIT["bf_ai_event_log 不可篡改审计\n记录操作人/脱敏入参/输出/耗时"]
```

---

## 2. 入站鉴权 JSON-RPC 2.0 MCP Server（`/api/v1/mcp/rpc`）

`McpServerRpcController` 在 `POST /api/v1/mcp/rpc` 提供标准 JSON-RPC 2.0 协议入口，**默认强制 `@SaCheckLogin`**（携带 `Authorization: Bearer <token>`），支持三种标准方法：

1. **`initialize`**：协商协议版本与 BootFather 服务端能力清单；
2. **`tools/list`**：返回本地已注册工具的描述、JSON Schema、风险等级与当前账号的授权状态；
3. **`tools/call`**：校验目标工具 `requiredPermission` ➔ 触发高危审批缝隙 ➔ 执行方法并写入 `bf_ai_event_log`。

示例调用（`tools/call`）：

```bash
curl -X POST http://localhost:8080/api/v1/mcp/rpc \
  -H "Authorization: Bearer <YOUR_SA_TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{
    "jsonrpc": "2.0",
    "id": "req-001",
    "method": "tools/call",
    "params": {
      "name": "platform.health.summary",
      "arguments": {}
    }
  }'
```

---

## 3. 步数熔断 Agent 循环与外部 MCP Server 纳管

### 步数熔断（Max-Step Loop Circuit Breaker）

通过 `POST /api/v1/ai/mcp/agent-run` 启动受控 ReAct 工具循环时，执行器强制施加 `maxSteps` 步数预算（默认 `5`，范围 `1–20`）：

- 模型每发起一次 `TOOL_CALL: <toolName> <jsonArgs>`，均实时校验当前用户 `AuthSubject` 权限；
- 若连续工具调用次数超过 `maxSteps`，执行器立即熔断并抛出 **`AI_MCP_STEP_LIMIT`（HTTP 400 `AI0201`）**，防止 Agent 陷入无限调用死循环与 Token 账单失控；
- 完整工具轨迹（`McpStepTrace`）与脱敏结果同步写入审计表。

### 外部 MCP Server 纳管（出站 Client）

通过管理台 **「AI 治理 ➔ MCP 工具与外部服务」** 或 `/api/v1/ai/mcp/servers` 可纳管企业内网或第三方 MCP Server（支持 `HTTP_JSONRPC`、`HTTP_JSON`、`STREAMABLE_HTTP`、`SSE` 与离线演示 `MOCK` 协议）：

- 外部服务鉴权 Header / Token 采用 **国密 SM4-CBC** 加密存储于 `bf_ai_mcp_server`；
- 支持一键发现远端工具清单（`GET /api/v1/ai/mcp/servers/{id}/tools`）并受控代理调用（`POST /api/v1/ai/mcp/servers/{id}/invoke`），所有调用统一落库 `bf_ai_event_log`。

---

## 4. 高危工具 Human-in-the-Loop（HITL）审批缝隙

`bootfather-core-ai` 仅定义极简能力缝隙 `HighRiskToolApprovalSeam`：

```java
public interface HighRiskToolApprovalSeam {
    boolean requiresExternalApproval(McpToolDescriptor descriptor, AuthSubject subject, Map<String, Object> args);
    String submitApprovalTicket(McpToolDescriptor descriptor, AuthSubject subject, Map<String, Object> args);
}
```

- **未启用工作流插件时**：使用 `core-ai` 内置默认记录态实现，生成备案单号并写入审计；
- **启用 `bootfather-module-workflow` 插件时**：`WorkflowHighRiskToolApprovalAdapter` 以 `@Primary` 自动接管，非 `SUPER_ADMIN` 调用 `requireApproval = true` 工具时立即阻塞执行，在 `bf_wf_instance` 中生成真实审批单（`businessType = "MCP_HIGH_RISK_TOOL"`）并返回唯一审批流水号 `instanceNo`；而 `SUPER_ADMIN` 拥有紧急 Break-Glass 通道（仍强制落库备案审批单）。整个过程 `core-ai` 对 `module-workflow` 保持 **0 依赖**。

---

## 5. Spring AI Alibaba 2.1 `StateGraph` 持久化断点工作流

长周期企业级 Agent 任务（如“拉取资料 ➔ 人工合规审批 ➔ 归档发布”）必须在人工审批等待或服务重启后能够**精确从断点恢复且不重复执行已完成节点**。

### 防腐层设计

- `bootfather-core-ai` 仅定义纯净契约 `AgentGraphEngineSeam`（0 导入 `com.alibaba.cloud.ai.*`）；
- `bootfather-ai-adapter-springai` 中的 `SpringAiAlibabaGraphEngine` 基于真实 Spring AI Alibaba 2.1.0.1 的 `StateGraph` / `CompiledGraph` / `OverAllState` / `AsyncNodeAction` / `AsyncEdgeAction` 实现图编译与执行。

```mermaid
flowchart LR
    START(["START"]) --> N1["Node 1: 数据采集\n写入 Checkpoint #1"]
    N1 --> N2["Node 2: 人工合规复核\n返回 PAUSED_CHECKPOINT"]
    N2 -- 条件短路边 stop --> END1(["暂停落库 bf_ai_workflow_checkpoint"])
    END1 -. "POST /runs/{runId}/resume\n传入审批结论与状态补丁" .-> RESUME["跳过已完成节点 N1\n仅从暂停节点往后动态构图"]
    RESUME --> N3["Node 3: 最终发布归档\n写入 Checkpoint #3"]
    N3 --> DONE(["COMPLETED"])
```

### 核心持久化表与 REST API（`AgentWorkflowController`）

持久化表：`bf_ai_workflow_def`（工作流定义）、`bf_ai_workflow_run`（运行实例）、`bf_ai_workflow_checkpoint`（逐节点不可变状态快照）。

| 端点 | 说明 |
| :--- | :--- |
| `GET / POST / PUT / DELETE /api/v1/ai/workflows` | 维护多节点 Agent Graph 流程定义 |
| `POST /api/v1/ai/workflows/{id}/runs` | 启动一次工作流实例（执行至终态或首个暂停节点） |
| `GET /api/v1/ai/workflows/runs` / `runs/{runId}` | 查询运行列表与单次运行状态快照 |
| `GET /api/v1/ai/workflows/runs/{runId}/checkpoints` | 查看每一步持久化的状态快照历史 |
| `POST /api/v1/ai/workflows/runs/{runId}/resume` | 审批放行并从断点恢复执行，严格跳过已完成节点（零重复执行） |
