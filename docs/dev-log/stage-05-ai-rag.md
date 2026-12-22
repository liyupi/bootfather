# Stage 5 开发与验收日志：权限感知企业级 RAG 与双库向量引擎 (`v0.5.0-ai-rag`)

## 1. 本阶段核心架构与设计决策

1. **防越权双保险机制（SQL 预过滤 + `RagAccessEvaluator` 纵深复核）**：
   - 支持 4 级细粒度可见范围：`PUBLIC`、`DEPARTMENT`、`ROLE_RESTRICTED`、`PRIVATE`（未知配置值按 Fail-Closed 拒绝），并叠加 `tenant_id` 多租户隔离。
   - 任何向量召回在进入相似度排序之前，先经参数化 `RagSqlAccessFilterBuilder` 在 SQL 层剔除非授权切片，再经 `RagAccessEvaluator` 内存级二次兜底校验，确保跨部门机密文档切片绝不会进入 LLM 上下文。
2. **双原生向量存储 Seam（PG `pgvector` 一等公民 + MySQL 零运维降级）**：
   - `RoutingVectorStoreSeam` 依据 `DatabaseDialectDetector` 自动路由：
     - **PostgreSQL 17 (`PGVECTOR_NATIVE`)**：`bf_rag_chunk` 原生落库 `vector(256)` 并建 HNSW `vector_cosine_ops` 索引，直接执行 `<=>` 余弦距离排序。
     - **MySQL 8 / 信创方言 (`JDBC_COSINE`)**：同一套实体与表结构存储归一化向量 JSON，SQL 层权限预筛后计算余弦相似度与词面重叠微调，无需额外运维 Milvus 即可跑通完整 RAG。
   - **离线确定性向量与可选云端 Embedding**：内置 256 维支持中英文 N-Gram 的 `DeterministicHashEmbeddingProvider` 实现零密钥本地跑通，同时在 `bootfather-ai-adapter-springai` 预留 `SpringAiEmbeddingBridge` 可选切换真实 EmbeddingModel。
3. **文档解析与带引用溯源问答闭环**：
   - `DocumentTextExtractor` 支持 `.txt` / `.md` / `.csv` / `.json` 与 Apache PDFBox 3.0.8 真实 `.pdf` 提取；`SemanticTextChunker` 按段落/句子边界滑动切片。
   - `POST /api/v1/rag/query` 复用 `AiGatewayService` 无状态调用路径，自动继承 PII 脱敏、Prompt 注入拦截、部门配额限制与 `bf_ai_event_log` 不可变审计落库。
4. **前端三栏权限知识库工作台**：
   - 交付 `AiRagView.vue`（左：可见知识库范围多选与维护；中/右：权限感知问答与编号引用卡片、文档文本/PDF 上传管理、向量检索检视器），649 项中英双语键 100% 对齐。

## 2. 验收命令与实测结果

```bash
# 1. 后端连续两轮全量构建与测试（含 MySQL 8 与 PostgreSQL 17 pgvector 双库跨部门防越权集成测试）
mvn clean test
# 结果：BUILD SUCCESS — 0 Checkstyle violations，62/62 tests passed（连续两轮 100% 幂等绿灯）
# - bootfather-core-ai: 14/14 (RagUnitTest 4 + AiGuardWaterfallTest 10)
# - bootfather-ai-adapter-springai: 4/4 (SpringAiEmbeddingBridgeTest 1 + WireMockTest 3)
# - bootfather-server: 26/26 (RagPermissionMysqlIntegrationTest 2 + RagPermissionPostgresIntegrationTest 1 + ArchUnit 5/5 + 其余 18 项)

# 2. 前端类型检查与生产构建
cd ui-admin && pnpm typecheck && pnpm build
# 结果：vue-tsc 0 errors，vite 8.4.1 build 455ms 通过
```
