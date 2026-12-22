# Stage 6 开发与验收日志：双向受控 MCP 引擎与 Spring AI Alibaba 2.1 Graph 断点工作流 (`v0.6.0-ai-mcp-agent`)

## 1. 本阶段核心架构与设计决策

1. **双向受控 MCP 引擎（拒绝无鉴权裸奔与工具死循环）**：
   - **注解化受控 MCP Server**：新增 `@BootFatherMcpTool`（声明 `name`、`description`、`requiredPermission`、`riskLevel`、`requireApproval`），由 `McpToolRegistry` 在启动时自动扫描并生成标准 JSON Schema 入参定义，统一通过强制鉴权的 JSON-RPC 2.0 端点 `POST /api/v1/mcp/rpc` 与管理接口 `/api/v1/ai/mcp/**` 对外暴露。
   - **防越权与步数熔断**：每次本地/远程 MCP 工具调用均校验当前 `AuthSubject` 权限码（未授权返回 HTTP 403 `A0101` 并写入 `bf_ai_event_log`）；受控 ReAct 循环执行器强制携带 `maxSteps` 预算，超限立即熔断并抛出 HTTP 400 `AI0201`（`AI_MCP_STEP_LIMIT`）。
   - **高危工具人工审批缝隙**：在 `bootfather-core-ai` 中预留 `HighRiskToolApprovalSeam` 扩展点，为 Stage 8 `bootfather-module-workflow` 人工审批插拔打好基础。
2. **Spring AI Alibaba 2.1 `StateGraph` 与 Checkpoint 持久化恢复**：
   - `bootfather-core-ai` 仅定义纯净 `AgentGraphEngineSeam` 契约，保持 **0 导入** `com.alibaba.cloud.ai.*`；
   - `bootfather-ai-adapter-springai` 基于真实的 `StateGraph` / `CompiledGraph` / `OverAllState` / `AsyncNodeAction` / `AsyncEdgeAction` 实现 `SpringAiAlibabaGraphEngine`，支持条件边短路暂停（`PAUSED_CHECKPOINT`）与断点续传（从 `bf_ai_workflow_checkpoint` 恢复状态快照并严格跳过已完成节点，绝不重复执行前置节点）。
3. **前端 MCP 与 Agent Graph 工作流控制台**：
   - 交付 `AiMcpView.vue`（本地受控工具抽屉式联调、外部 MCP 服务发现/调用、步数熔断 Agent 演练台）与 `AiWorkflowsView.vue`（水平 DAG 节点流水线、运行与一键 Checkpoint 审批恢复抽屉），890 项中英双语键 100% 对齐。

## 2. 验收命令与实测结果

```bash
# 1. 后端连续两轮全量构建与测试（含 MCP 匿名拒访/越权阻断/步数熔断/远程发现 + StateGraph 断点续传 + 双库 V6 迁移）
mvn clean test
# 结果：BUILD SUCCESS — 0 Checkstyle violations，65/65 tests passed（连续两轮 100% 幂等绿灯）
# - bootfather-ai-adapter-springai: 6/6 (含 SpringAiAlibabaGraphEngineTest 2/2)
# - bootfather-server: 27/27 (含 McpAndAgentIntegrationTest + PostgresProfileIntegrationTest V6 + ArchUnit 5/5)

# 2. 前端类型检查与生产构建
cd ui-admin && pnpm typecheck && pnpm build
# 结果：vue-tsc 0 errors，vite 8.4.1 build 通过
```
