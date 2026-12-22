<p align="center">
  <a href="https://bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=hero">
    <img src="./docs/assets/screenshots/ai-chat.webp" width="100%" alt="BootFather — AI-Native Enterprise Open-Source Scaffold Console" />
  </a>
</p>

<div align="center">

<img src="./docs/assets/logo.png" width="76" height="76" alt="BootFather Logo" />

# BootFather

### AI-Native Enterprise Open-Source Application Core (Java Edition)

**Enterprise AI Scaffold & Template Platform · MIT Licensed · 100% Clean-Room Original · Zero Telemetry by Default**

<p>
  <a href="https://bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=badge"><img src="https://img.shields.io/badge/bootfather.com-0A84FF?style=flat-square&logoColor=white" alt="BootFather Website" /></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/License-MIT-2563eb?style=flat-square" alt="MIT License" /></a>
  <a href="https://openjdk.org/"><img src="https://img.shields.io/badge/JDK-21%20LTS%20Virtual%20Threads-f59e0b?style=flat-square" alt="JDK 21 LTS" /></a>
  <a href="https://spring.io/projects/spring-boot"><img src="https://img.shields.io/badge/Spring%20Boot-4.2.0-16a34a?style=flat-square" alt="Spring Boot 4.2.0" /></a>
  <a href="https://spring.io/projects/spring-ai"><img src="https://img.shields.io/badge/Spring%20AI-2.1.0-0284c7?style=flat-square" alt="Spring AI 2.1.0" /></a>
  <a href="https://java2ai.com/"><img src="https://img.shields.io/badge/Spring%20AI%20Alibaba-2.1.0.1-f97316?style=flat-square" alt="Spring AI Alibaba 2.1.0.1" /></a>
  <a href="https://vuejs.org/"><img src="https://img.shields.io/badge/Vue-3.5%2B%20TS%20%7C%20Element%20Plus%20%7C%20Tailwind%20v4-42b883?style=flat-square" alt="Vue 3.5+" /></a>
  <a href="./docs/quickstart.md"><img src="https://img.shields.io/badge/Dual--DB-MySQL%208%20%2B%20PG%2017%20pgvector-336791?style=flat-square" alt="Dual DB" /></a>
  <a href="./docs/architecture.md"><img src="https://img.shields.io/badge/Telemetry-Zero%20by%20Default-111827?style=flat-square" alt="Zero Telemetry" /></a>
</p>

<p>
  <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=top-cta"><b>▶ Live Demo</b></a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=top-nav">Website</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/docs?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=top-docs">Free Docs</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/templates?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=top-templates">Commercial Templates</a> &nbsp;·&nbsp;
  <a href="./README.md">简体中文</a> &nbsp;·&nbsp;
  <a href="./llms.txt">llms.txt</a>
</p>

</div>

**BootFather** is a clean-room, **MIT-licensed enterprise AI application core** built on **JDK 21 LTS (Virtual Threads), Spring Boot 4.2, Spring AI 2.1, Spring AI Alibaba 2.1, MyBatis-Plus, Sa-Token, Redisson 4, and Vue 3.5 + TypeScript + Element Plus + TailwindCSS v4**.

It fuses production-grade enterprise backend foundations (**5-tier row-level RBAC, toggleable SaaS multi-tenancy, SM2/SM3/SM4 cryptography, dual native MySQL 8 & PostgreSQL 17 `pgvector`, Dameng DM8 & KingbaseES portability**) with a governed AI platform (**multi-model failover gateway, outbound PII redaction, prompt-injection & DFA compliance guards, permission-aware RAG, authenticated JSON-RPC 2.0 MCP Server with HITL approval, Spring AI Alibaba `StateGraph` checkpoints, AST-guarded ChatBI, and 5 physically reversible plugins**)—all with **zero silent telemetry by default**.

---

## Live Console Gallery

All 44 Vue 3.5 views use `<script setup lang="ts">` with dark/light tokens, 2,046 100%-aligned `zh-CN` / `en-US` i18n keys, `<KeepAlive>` multi-tabs, `Cmd/Ctrl+K` command palette, and full responsive drawers. [Explore the Live Demo →](https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=gallery)

<table>
  <tr>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-chat"><img src="./docs/assets/screenshots/ai-chat.webp" width="100%" alt="AI Guarded Chat Workbench" /></a><br/>
      <b>Guarded AI Chat & SSE Streaming</b><br/>
      <sub>Outbound PII redaction, prompt-injection blocking, and real-time compliance guardrails.</sub>
    </td>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-rag"><img src="./docs/assets/screenshots/rag.webp" width="100%" alt="Permission-Aware Enterprise RAG" /></a><br/>
      <b>Permission-Aware Enterprise RAG</b><br/>
      <sub>Pre-retrieval tenant/dept/role filtering with clickable citations on PG pgvector & MySQL.</sub>
    </td>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-chatbi"><img src="./docs/assets/screenshots/chatbi.webp" width="100%" alt="AST-Guarded Safe ChatBI" /></a><br/>
      <b>AST-Guarded Safe ChatBI</b><br/>
      <sub>JSqlParser 5.4 read-only whitelist blocking writes/PII columns with auto ECharts rendering.</sub>
    </td>
  </tr>
  <tr>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-models"><img src="./docs/assets/screenshots/ai-models.webp" width="100%" alt="Multi-Model Failover Gateway" /></a><br/>
      <b>Multi-Model Failover Gateway</b><br/>
      <sub>DeepSeek, DashScope, Volcengine, Zhipu, Kimi, OpenAI-compatible & local Ollama failover.</sub>
    </td>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-mcp"><img src="./docs/assets/screenshots/mcp-tools.webp" width="100%" alt="Controlled MCP Server & HITL Approvals" /></a><br/>
      <b>Controlled MCP & HITL Approvals</b><br/>
      <sub>Authenticated JSON-RPC 2.0 MCP server, per-tool RBAC, step circuit breakers & approvals.</sub>
    </td>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-overview"><img src="./docs/assets/screenshots/overview.webp" width="100%" alt="Enterprise Admin Cockpit" /></a><br/>
      <b>Enterprise Cockpit & Observability</b><br/>
      <sub>5-tier RBAC, toggleable multi-tenancy, slow-API/SQL telemetry & JVM virtual-thread monitor.</sub>
    </td>
  </tr>
</table>

---

## Why BootFather?

| Dimension | Traditional Admin Scaffolds | Standalone AI Builders (Dify / RAGFlow) | **BootFather** |
| :--- | :--- | :--- | :--- |
| **Enterprise Foundation** | Strong CRUD/RBAC, often tightly coupled | Weak native RBAC, billing & tenant isolation | **15 modular crates + 22 Capability Seams + 5 reversible plugins** |
| **AI Governance & ACL** | Rarely built-in; leaks upstream SDKs into biz logic | Separate runtime disconnected from Java DB transactions | **Sole AI ACL (ArchUnit-enforced) + PII/Injection/Quota/Compliance guards + immutable audit** |
| **RAG Security** | None | Hard to inherit real corporate dept/role trees | **Two-layer pre-SQL + domain Fail-Closed RBAC on PG `pgvector` & MySQL** |
| **Existing AI Investment** | None | Closed to own engine | **`module-ai-bridge` wraps existing Dify / RAGFlow / Bailian apps under enterprise audit** |
| **Database Portability** | Mostly MySQL-only | Requires PG + external vector store | **Dual native MySQL 8 & PG 17 `pgvector` + 50-table DM8 & KingbaseES scripts** |
| **Transparency & Privacy** | Sometimes paywalls core docs | Often ships telemetry or gated enterprise auth | **100% MIT Core + free docs + zero silent telemetry + clean-room audited** |

---

## 5-Minute Quick Start (Zero API Key Required)

BootFather includes a deterministic `offline-mock` LLM provider and auto-seeded dual-DB migrations (`V1–V14`, 50 tables) so you can test the entire platform locally without any external API keys.

**Prerequisites**: JDK 21 LTS, Maven 3.9+, Docker, Node.js 20+, pnpm 9+.

```bash
# 1. Clone the repository (Gitee mirror also available at https://gitee.com/liyupi/bootfather.git)
git clone https://github.com/liyupi/bootfather.git
cd bootfather && cp .env.example .env

# 2. Start MySQL 8 (port 13306) + Redis 7 (port 16379)
#    Swap `mysql` -> `pg` for PostgreSQL 17 + pgvector (port 15432)
docker compose -f deploy/docker-compose.mysql.yml up -d

# 3. Install reactor modules and run backend (add -Dspring-boot.run.profiles=pg for PostgreSQL)
mvn -q install -DskipTests && mvn -pl bootfather-server spring-boot:run

# 4. Start Vue 3.5 Admin Console
cd ui-admin && pnpm install && pnpm dev
```

- **Admin UI**: `http://localhost:5173`
- **Scalar OpenAPI 3.1 (173 paths)**: `http://localhost:8080/scalar`
- **Demo Accounts**: `admin` / `Admin@2026!` (`ALL`) · `eng_lead` / `Lead@2026!` (`DEPT_AND_CHILDREN`) · `fin_staff` / `Staff@2026!` (`SELF_ONLY`)
- **Full 6-Gate Anti-Regression Suite (279+ tests incl. ArchUnit, Dual-DB & 200-VT Stress)**: `./scripts/verify-all.sh`
- **Interactive Scaffolder CLI**: `create-bootfather` (interactive DB/tenancy/plugin pruning generator) is coming soon to npm.

---

## AI-Coding-First Workspace

Built for **Claude Code, Cursor, Codex, Antigravity, and TRAE**:
- Root [AGENTS.md](./AGENTS.md) (`CLAUDE.md` symlink) + [REPO_MAP.md](./REPO_MAP.md) (15-module graph, 50-table registry, seed ID reservations, 22 Capability Seams).
- `ai-coding-kit/` ships `.cursorrules`, 3 reusable Agent Skills, and structured customization prompts.
- 5 ArchUnit redlines in CI prevent Spring AI leakage, Controller-to-Mapper shortcuts, legacy `javax.*`, competitor identifiers, and cross-plugin coupling.

---

## Architecture & 15-Module Matrix

| Layer | Modules | Highlights |
| :--- | :--- | :--- |
| **Core (9)** | `parent`, `core-framework`, `core-auth`, `core-tenant`, `core-system`, `core-infra`, `core-ai`, `ai-adapter-springai`, `core-codegen` | OpenAPI 3.1, Sa-Token, SM2/3/4, toggleable multi-tenancy, 5-tier data scopes, dynamic OSS/S3, SSE notices, DFA sensitive words, sole Spring AI ACL, permission-aware RAG, controlled MCP, JSON Schema forms & 9-file codegen |
| **Reversible Plugins (5)** | `module-ai-bridge`, `module-chatbi`, `module-pay`, `module-social-sso`, `module-workflow` | Toggle via config or remove from `pom.xml` with zero compile errors: Dify/RAGFlow/Bailian bridge, JSqlParser AST ChatBI, WeChat/Alipay/Stripe pay, WeCom/DingTalk/Feishu SSO, AND/OR approval workflow + MCP HITL |
| **Server (1)** | `bootfather-server` | Spring Boot 4.2 executable JAR (ZIP layout for external JDBC drivers), Flyway `V1–V14` dual-DB migrations, ArchUnit & integration test suite |

---

## Expose a Governed MCP Tool in 10 Lines

```java
@Component
public class OrderMcpTools {

    @BootFatherMcpTool(
        name = "biz.order.refund_preview",
        description = "Check refund eligibility with mandatory RBAC & HITL supervisor approval",
        requiredPermission = "biz:order:refund",
        highRisk = true
    )
    public Map<String, Object> previewRefund(String orderNo) {
        return Map.of("orderNo", orderNo, "eligible", true, "approvalRequired", true);
    }
}
```

---

## Documentation & Ecosystem

- **Technical Docs**: [Quick Start](./docs/quickstart.md) · [Architecture](./docs/architecture.md) · [AI Gateway & RAG](./docs/ai-gateway-and-rag.md) · [MCP & Agent Graph](./docs/mcp-and-agent-graph.md) · [Low-Code & Codegen](./docs/lowcode-and-codegen.md) · [Plugins & Enterprise DBs](./docs/plugins-and-xinchuang.md) · [12-Part User Guide (zh-CN)](./docs/guide/00-index.md)
- **Cookbooks**: [Add a Module](./docs/cookbook/add-new-module.md) · [Add an MCP Tool](./docs/cookbook/add-mcp-tool.md) · [Add an LLM Provider](./docs/cookbook/add-ai-model-provider.md) · [Build Commercial Templates](./docs/cookbook/build-industry-template.md)
- **Transparent Open-Core & 8 Ready Commercial Templates**: **`BootFather Core`** is permanently free under the **[MIT License](./LICENSE)** ([THIRD_PARTY_NOTICES.md](./THIRD_PARTY_NOTICES.md)). **8 production-verified, 100% unencrypted commercial & starter templates** (built zero-fork on top of Core with selective module pruning — including AI Customer Service RAG, Multi-Tenant AI SaaS Billing, AST-Guarded ChatBI Cockpit, Enterprise Knowledge & Compliance Approval, **Zero-AI Lean Payment Reconciliation Hub**, AI Doc Q&A Notes, Dynamic Form & Smart Ticket, and Campus Research RAG Tutor) live on [bootfather.com/templates](https://bootfather.com/templates?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=footer).
- **By [liyupi](https://github.com/liyupi)** — Creator of [ai-guide](https://github.com/liyupi/ai-guide), [codefather](https://github.com/liyupi/codefather), [mianshiya](https://github.com/liyupi/mianshiya), and [vibefather](https://github.com/liyupi/vibefather).
