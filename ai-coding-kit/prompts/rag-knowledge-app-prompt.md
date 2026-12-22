# 实战提示词模板：基于 BootFather 搭建部门权限感知 RAG 知识问答应用

> 适用于企业内部制度问答、技术文档助手、财务合规检索、客服知识库等场景。利用 BootFather 内置的 **PostgreSQL `pgvector` + MySQL 双原生向量检索**、**行级部门权限过滤**与 **AI 护栏瀑布流**，确保绝不跨部门泄密。

```text
请先阅读仓库根目录的 `AGENTS.md`，严格遵守 AI 防腐层红线（业务层严禁直接导入 `org.springframework.ai.*` 或 `com.alibaba.cloud.ai.*`，必须复用 `bootfather-core-ai` 中的 `RagService`、`AiGatewayService` 与 `McpService`）。

请基于 BootFather 现有能力帮我落地一个【{{例如：研发架构与运维应急知识问答助手}}】：

1. 知识库隔离规划：
   - 公开知识库（`visibilityScope = PUBLIC`）：{{例如：公司全员安全规范与值班流程}}
   - 部门私有知识库（`visibilityScope = DEPARTMENT`，绑定对应 `departmentId`）：{{例如：研发工程中心核心架构与故障预案}}
   - 角色受限知识库（`visibilityScope = ROLE_RESTRICTED`，配置 `allowedRoles`）：{{例如：财务合规与薪酬审计制度}}

2. 业务编排能力：
   - 复用 `POST /api/v1/rag/kbs` 与 `POST /api/v1/rag/kbs/{kbId}/documents/upload` 完成 Markdown / PDF / TXT 文档切分入库；
   - 新增领域问答接口或 Agent 工作流节点，先走 `RagService` 在当前 `AuthSubject` 授权部门范围内召回 Top-K 切片（严禁绕过权限过滤），再把带来源编号的上下文送入 `AiGatewayService.complete(...)`，并强制保留引用溯源（文档标题 + 切片序号 + 相似度）；
   - 如需让 Agent 主动检索知识库或查询业务状态，请参照 `ai-coding-kit/skills/bootfather-mcp-tool/SKILL.md` 注册带 `@BootFatherMcpTool` 注解的只读工具。

3. 安全与测试验收（必做）：
   - 编写集成测试验证【跨部门防越权】：使用财务部门普通员工（`fin_staff`）检索研发私有知识库机密关键词时，返回 0 条私有切片且回答中严禁泄露任何研发文档原文；
   - 验证 PII 手机号/邮箱脱敏与 `bf_ai_event_log` 审计落库；
   - 运行 `mvn clean test` 确保 MySQL 8 与 PostgreSQL 17（原生 `pgvector`）双库集成测试及 ArchUnit 全部通过。
```
