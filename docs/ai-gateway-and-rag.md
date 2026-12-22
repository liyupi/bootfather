# AI 网关、安全护栏与权限感知 RAG（AI Gateway & RAG）

> [返回总览](../README.md) · [系统架构](./architecture.md) · [MCP 与 Agent Graph](./mcp-and-agent-graph.md) · [新增模型 Provider Cookbook](./cookbook/add-ai-model-provider.md)

BootFather 将企业落地大模型最关键的三大痛点——**多模型路由与容灾、敏感数据安全合规、跨部门知识库防越权**——沉淀为开箱即用的 `bootfather-core-ai` 内核与唯一的 `bootfather-ai-adapter-springai` 防腐层。

---

## 1. 多模型渠道路由与动态配置

模型渠道配置持久化在 `bf_ai_provider` 表中，支持通过管理台 **「AI 治理 ➔ 模型路由管理」** 或 REST API（`/api/v1/ai/providers`）动态增删改与优先级排序，**API Key 落库自动采用国密 SM4-CBC 加密**，前端列表查询仅返回脱敏掩码。

### 原生支持的 `providerType`

| `providerType` | 底层适配实现 | 默认 Base URL | 典型模型示例 |
| :--- | :--- | :--- | :--- |
| `DEEPSEEK` | `DeepSeekChatModel`（Spring AI 2.1） | `https://api.deepseek.com` | `deepseek-chat`, `deepseek-reasoner` |
| `DASHSCOPE` | `DashScopeChatModel`（Spring AI Alibaba 2.1） | `https://dashscope.aliyuncs.com` | `qwen-plus`, `qwen-max`, `qwen-turbo` |
| `VOLCENGINE` | `OpenAiChatModel`（OpenAI 兼容） | 火山方舟推理接入点 URL | `doubao-pro-32k` / 推理接入点 ID |
| `ZHIPU` | `OpenAiChatModel`（OpenAI 兼容） | `https://open.bigmodel.cn/api/paas/v4` | `glm-4-plus`, `glm-4-flash` |
| `KIMI` | `OpenAiChatModel`（OpenAI 兼容） | `https://api.moonshot.cn/v1` | `moonshot-v1-32k` |
| `OPENAI_COMPATIBLE` | `OpenAiChatModel`（OpenAI 兼容） | `https://api.openai.com/v1` 或企业自建 vLLM | `gpt-4o-mini`, 自托管兼容模型 |
| `OLLAMA` | `OllamaChatModel`（Spring AI 2.1） | `http://127.0.0.1:11434` | `qwen2.5:14b`, `deepseek-r1:8b` |
| `OFFLINE_MOCK` | `OfflineMockLlmProvider`（零外网依赖） | — | `bootfather-mock-v1`（默认演示/CI 兜底） |

> **关键设计**：`SpringAiMultiModelProvider` 显式关闭底层 SDK 隐式重试（`RetryPolicy.withMaxRetries(0)` / `maxRetries(0)`），将故障降级控制权统一交回网关层 `AiGatewayService`。当主模型超时或返回 HTTP 503 时，网关自动按优先级切换至下一个已启用的备用渠道，并在事件审计中清晰记录降级链路。

### 同步与 SSE 流式对话接口

- **可用模型列表**：`GET /api/v1/ai/models`（需 `ai:chat:use`）
- **会话管理**：`GET / POST / DELETE /api/v1/ai/conversations`、`GET /api/v1/ai/conversations/{id}/messages`
- **同步补全**：`POST /api/v1/ai/chat/completions`
- **SSE 流式补全**：`POST /api/v1/ai/chat/stream`（`Accept: text/event-stream`，运行于 JDK 21 虚拟线程并显式透传 `TenantContext` 与 `TraceContext`，顺序发射 `delta` → `meta` → `done` / `error` 事件）

---

## 2. Guard 护栏瀑布流与不可篡改审计流

所有大模型请求（包括普通对话、RAG 问答、低代码自然语言起草）均必须穿过 `AiGuardInterceptor` 护栏瀑布流，任何一环熔断即刻终止请求并落库审计：

```mermaid
flowchart LR
    REQ["用户 Prompt / 上下文"] --> G1["Order 10\nPromptInjectionGuard\n拦截注入攻击 -> HTTP 400 AI0100"]
    G1 --> G2["Order 20\nPiiRedactionGuard\n脱敏手机号/身份证/银行卡/邮箱"]
    G2 --> G3["Order 30\nTokenQuotaGuard\n核验部门/租户日与月配额 -> HTTP 429 AI0101"]
    G3 --> GW["AiGatewayService\n按优先级路由 + 503 自动 Fallback"]
    GW --> LOG["bf_ai_event_log & bf_ai_usage_ledger\nModel-Visible ⟺ Logged 不可篡改落库"]
```

### 内置 3 大核心护栏

1. **`PromptInjectionGuard`（Order 10）**：识别中英文越狱与系统提示词探测特征（如尝试覆盖 System Prompt、诱导泄露系统指令等），命中直接抛出 `AI_GUARD_BLOCKED`（HTTP 400 `AI0100`）并记录 `BLOCKED` 审计事件。
2. **`PiiRedactionGuard`（Order 20）**：在文本离开企业内网发往任何外部模型之前，自动脱敏中国大陆手机号、18 位身份证号、银行卡号与电子邮箱，确保原始个人隐私信息（PII）绝不触达上游供应商，同时向前端流式返回脱敏命中徽章提示。
3. **`TokenQuotaGuard`（Order 30）**：实时核对 `bf_ai_quota_policy` 中配置的**部门级 / 租户全局**日配额与月配额；超额立即返回 `AI_QUOTA_EXCEEDED`（HTTP 429 `AI0101`），避免异常调用导致账单失控。

### 不可篡改审计与治理接口（`AiGovernanceController`）

| 端点 | 权限码 | 说明 |
| :--- | :--- | :--- |
| `GET /api/v1/ai/events` | `ai:audit:read` | 分页查询 `bf_ai_event_log`（支持按 `status`、`providerCode` 筛选，查看脱敏后真实输入、输出、护栏摘要与延迟） |
| `GET / POST / PUT / DELETE /api/v1/ai/quotas` | `ai:quota:read` / `write` | 维护部门级与租户全局日/月 Token 配额策略 |
| `GET /api/v1/ai/usage/summary` | `ai:audit:read` | 查询按部门与按模型维度拆解的 Token 消耗统计（驱动前端 ECharts 看板） |

---

## 3. 权限感知企业级 RAG（Permission-Aware RAG）

普通 RAG 方案把全公司文档塞进同一个向量库，极易引发“普通员工问出高管薪资方案或财务机密”的严重越权事故。BootFather 采用 **「SQL 预过滤 + 内存纵深复核」双保险架构**，确保未授权文档切片在进入相似度排序和 LLM 上下文之前即被彻底剔除。

### 四级可见性范围（叠加 `tenant_id` 多租户隔离）

知识库（`bf_rag_knowledge_base`）与单个文档（`bf_rag_document`）及每个向量切片（`bf_rag_chunk`）均携带冗余权限元数据，支持以下 4 级访问控制（未知策略值默认按 **Fail-Closed** 拒绝）：

| `visibilityScope` | 访问放行条件 | 典型业务场景 |
| :--- | :--- | :--- |
| `PUBLIC` | 当前租户内所有已登录用户可见 | 员工手册、公开产品文档、通用 SOP |
| `DEPARTMENT` | 仅限目标部门及具备对应行级部门范围的成员可见（匹配 `subject.accessibleDeptIds()` / `departmentId`） | 研发架构设计、财务报销制度、人事部门内部规范 |
| `ROLE_RESTRICTED` | 仅限拥有 `allowedRoles` 指定角色之一的用户可见 | 管理层经营月报、法务合同审查规范 |
| `PRIVATE` | 仅限文档上传者本人与超级管理员可见 | 个人工作笔记、待定草稿 |

### 双原生向量引擎自动路由（`RoutingVectorStoreSeam`）

```mermaid
flowchart TB
    DOC["文档入库 (.txt / .md / .csv / .json / .pdf)\nDocumentTextExtractor (PDFBox 3.0.8) + SemanticTextChunker"]
    EMB["EmbeddingProviderSeam\n默认 256 维确定性中英文 N-Gram | 可选 SpringAiEmbeddingBridge"]
    ROUTE["RoutingVectorStoreSeam\n依据 DatabaseDialectDetector 自动路由"]
    PG["PostgreSQL 17 (PGVECTOR_NATIVE)\nbf_rag_chunk.embedding vector(256)\nHNSW vector_cosine_ops + SQL 权限预过滤 + <=> 排序"]
    MYSQL["MySQL 8 / 信创方言 (JDBC_COSINE)\nbf_rag_chunk.embedding_json\nSQL 权限预过滤 + 余弦相似度与词面重叠微调"]
    EVAL["RagAccessEvaluator 纵深二次校验\nFail-Closed 确保零跨部门泄露"]
    ANS["AiGatewayService 带编号引用溯源问答\n继承全套 Guard 护栏与 bf_ai_event_log 审计"]

    DOC --> EMB --> ROUTE
    ROUTE --> PG --> EVAL
    ROUTE --> MYSQL --> EVAL
    EVAL --> ANS
```

### RAG 核心 REST API（`RagController`）

| 端点 | 权限码 | 说明 |
| :--- | :--- | :--- |
| `GET /api/v1/rag/meta` | `ai:rag:read` | 查看当前生效的向量引擎（`PGVECTOR_NATIVE` 或 `JDBC_COSINE`）与 Embedding 提供方 |
| `GET / POST / PUT / DELETE /api/v1/rag/kbs` | `ai:rag:read` / `write` | 维护知识库元数据、默认可见范围、分块大小与重叠长度 |
| `POST /api/v1/rag/kbs/{kbId}/documents/text` | `ai:rag:write` | 直接入库纯文本 / Markdown 并自动切片向量化 |
| `POST /api/v1/rag/kbs/{kbId}/documents/upload` | `ai:rag:write` | 上传 `.txt` / `.md` / `.csv` / `.json` / `.pdf`（Apache PDFBox 3.0.8 解析）并可指定文档级覆盖可见范围 |
| `POST /api/v1/rag/search` | `ai:rag:read` | 纯向量相似度检视器（返回 TopK 命中切片、相似度分数与所属文档/部门信息） |
| `POST /api/v1/rag/query` | `ai:rag:read` | 权限感知带引用溯源问答，返回答案、编号引用卡片与命中护栏元数据 |

### 快速验证跨部门防越权

使用内置演示账号可直接复现双保险隔离效果：
1. 以 `admin` 登录，创建一个 `DEPARTMENT` 范围、归属 `ENG`（部门 ID `101`）的研发机密知识库并上传文档；
2. 切换 `eng_lead`（研发主管，部门 `101`）调用 `POST /api/v1/rag/search` 或 `/query` ➔ **成功召回并带引用回答**；
3. 切换 `fin_staff`（财务专员，部门 `102`）查询完全相同关键词 ➔ **召回切片为 0，研发机密绝不进入 Prompt 上下文**。
