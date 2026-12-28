<div align="center">

# BootFather

### AI-Native Enterprise Open-Source Application Core (Java Edition)

**JDK 21 · Spring Boot 4 · Spring AI · Spring AI Alibaba · Vue 3.5 · MIT Licensed · Zero Telemetry by Default**

<p>
  <a href="https://bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=badge"><img src="https://img.shields.io/badge/Website-bootfather.com-0A84FF?style=flat-square" alt="BootFather Website" /></a>
  <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=badge-demo"><img src="https://img.shields.io/badge/Live%20Demo-demo.bootfather.com-0D9488?style=flat-square" alt="Live Demo" /></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/License-MIT-2563eb?style=flat-square" alt="MIT License" /></a>
  <a href="https://openjdk.org/"><img src="https://img.shields.io/badge/JDK-21%20LTS-f59e0b?style=flat-square" alt="JDK 21 LTS" /></a>
  <a href="https://spring.io/projects/spring-boot"><img src="https://img.shields.io/badge/Spring%20Boot-4.2.0-16a34a?style=flat-square" alt="Spring Boot 4.2.0" /></a>
  <a href="https://spring.io/projects/spring-ai"><img src="https://img.shields.io/badge/Spring%20AI-2.1.0-0284c7?style=flat-square" alt="Spring AI 2.1.0" /></a>
  <a href="https://java2ai.com/"><img src="https://img.shields.io/badge/Spring%20AI%20Alibaba-2.1.0.1-f97316?style=flat-square" alt="Spring AI Alibaba 2.1.0.1" /></a>
  <a href="https://vuejs.org/"><img src="https://img.shields.io/badge/Vue-3.5%20%7C%20Element%20Plus%20%7C%20TailwindCSS-42b883?style=flat-square" alt="Vue 3.5 Frontend" /></a>
  <a href="./docs/architecture.md"><img src="https://img.shields.io/badge/Telemetry-Zero%20by%20Default-111827?style=flat-square" alt="Zero Telemetry" /></a>
</p>

<p>
  <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=top-cta"><b>Live Demo</b></a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=top-nav">Website</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/docs?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=top-docs">Free Docs</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/solutions?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=top-solutions">Solutions</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/compare?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=top-compare">Architecture Comparisons</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/templates?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=top-templates">Commercial Templates</a> &nbsp;·&nbsp;
  <a href="https://gitee.com/liyupi/bootfather">Gitee Mirror</a> &nbsp;·&nbsp;
  <a href="./README.md">简体中文</a> &nbsp;·&nbsp;
  <a href="./llms.txt">llms.txt</a>
</p>

</div>

## Overview

BootFather is an open-source, clean-room enterprise Java rapid development platform and AI application core built by liyupi and the YuYuan team. Its backend leverages JDK 21 virtual threads, Spring Boot 4.2, Spring AI 2.1, Spring AI Alibaba 2.1, MyBatis-Plus, Sa-Token, and Redisson 4, paired with a modern Vue 3.5, TypeScript, Vite 8, Element Plus, TailwindCSS v4, and ECharts 6 admin console. Every core module, optional reference plugin, and official guide in this repository is permanently free for commercial use under the MIT license, with zero silent telemetry by default so engineering teams can safely run it on-premise or in air-gapped networks.

Most enterprise teams run into the same architectural gap when bringing LLMs into production. Traditional Java admin scaffolds cover users, roles, and menus well, yet lack structured AI governance, causing business services to couple tightly to raw SDKs without PII redaction or cost guardrails. Standalone AI builders make prototyping conversational flows quick, yet struggle to inherit real organizational hierarchies, five-tier row-level data scopes, multi-tenant isolation, database transactions, and approval workflows. BootFather brings both worlds together into a single clean codebase so teams can ship governed enterprise AI applications, agency client deliveries, AI SaaS products, and academic research prototypes from one unified foundation. You can explore the running console directly on the [Live Demo](https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=intro-demo).

<p align="center">
  <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=hero-overview">
    <img src="https://bootfather.com/media/readme/overview" width="100%" alt="BootFather Enterprise Admin Console Overview showing AI token trends, model usage distribution, JVM virtual threads, and system health" />
  </a>
</p>

## Why Teams Choose BootFather

When evaluating architecture choices, teams typically compare BootFather with traditional Java admin scaffolds and standalone AI orchestration platforms such as Dify or RAGFlow. Rather than asking you to throw away existing investments, BootFather gives Java engineering teams a complete enterprise core that can also wrap external AI workflows under unified RBAC and auditing.

| Capability | Traditional Java Scaffolds | Standalone AI Builders (Dify / RAGFlow) | BootFather |
| :--- | :--- | :--- | :--- |
| Enterprise Backend Foundation | Mature RBAC and CRUD, often tightly coupled | Focused on prompt flows without enterprise multi-tenancy or payment workflows | 15 cleanly layered Maven modules with 5 physically removable business plugins |
| AI Governance & Isolation | Minimal native AI support; business code imports SDKs directly | Separate runtime disconnected from core Java transactions | Sole ArchUnit-enforced AI anti-corruption layer with failover, PII redaction, quotas, and immutable auditing |
| Permission-Aware RAG | Rarely built in | Difficult to inherit live corporate department trees and data scopes | Pre-retrieval tenant, department, and role filtering on both PostgreSQL pgvector and MySQL |
| Existing AI Integration | Not supported | Limited to its own runtime | Built-in `module-ai-bridge` wraps existing Dify, RAGFlow, and Bailian apps under enterprise audit |
| Database Portability | Usually MySQL-centric | Heavy dependency on PostgreSQL and separate vector stores | Native MySQL 8 and PostgreSQL 17 (`pgvector`) plus 50-table Dameng DM8 and KingbaseES scripts |
| Open-Source Transparency | Some paywall core guides | Some editions ship default telemetry | MIT core, 12 free technical guides, zero silent telemetry, and clean-room verified source |

## Layered Architecture & Core Design

BootFather organizes its fifteen Maven modules around clean boundaries and explicit capability seams so projects stay maintainable over multi-year lifecycles.

<p align="center">
  <img src="https://bootfather.com/media/readme/architecture-overview" width="100%" alt="BootFather Enterprise AI Architecture Diagram" />
</p>

To protect your business logic from breaking changes in rapidly evolving upstream AI SDKs, `bootfather-ai-adapter-springai` is the sole module allowed to import Spring AI or Spring AI Alibaba packages, enforced automatically by ArchUnit rules during CI. Five optional domain plugins—external AI orchestration bridge, AST-guarded ChatBI, multi-channel payments, enterprise social SSO, and approval workflows—can be switched off in configuration or removed from `pom.xml` without breaking compilation. At the data layer, the platform runs smoothly out of the box on MySQL 8, switches seamlessly to native `pgvector` HNSW indexing on PostgreSQL 17, and ships complete idempotent SQL scripts for Dameng DM8 and KingbaseES deployments.

## Enterprise AI Security & Governance

Before any prompt reaches an external LLM, BootFather routes the request through a five-stage governance pipeline that enforces tenant and role authorization, blocks prompt injections, redacts outbound PII such as phone numbers, emails, and ID numbers, filters RAG document chunks by department and role permissions at the SQL layer, handles multi-model failover across DeepSeek, Qwen, Doubao, and local Ollama, and checks streamed outputs against DFA compliance rules. Every event and token cost ledger stays strictly inside your own database.

<p align="center">
  <img src="https://bootfather.com/media/readme/ai-governance-pipeline" width="100%" alt="BootFather AI Security and Governance Pipeline" />
</p>

All governance capabilities ship with production-ready console screens captured directly from the live platform below.

<table>
  <tr>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-chat"><img src="https://bootfather.com/media/readme/ai-chat" width="100%" alt="Guarded AI Chat Workbench" /></a><br/>
      <b>Guarded AI Chat & SSE Streaming</b><br/>
      <sub>Automatic outbound PII redaction, knowledge base mounting, and real-time streaming responses.</sub>
    </td>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-rag"><img src="https://bootfather.com/media/readme/rag" width="100%" alt="Permission-Aware Enterprise RAG" /></a><br/>
      <b>Permission-Aware Enterprise RAG</b><br/>
      <sub>Four-level visibility isolation with clickable source citations on PostgreSQL pgvector and MySQL.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-chatbi"><img src="https://bootfather.com/media/readme/chatbi" width="100%" alt="AST-Guarded Safe ChatBI" /></a><br/>
      <b>AST-Guarded Safe ChatBI</b><br/>
      <sub>JSqlParser read-only whitelist blocking writes and sensitive columns with automated ECharts visualizations.</sub>
    </td>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-models"><img src="https://bootfather.com/media/readme/ai-models" width="100%" alt="Multi-Model Failover Gateway" /></a><br/>
      <b>Multi-Model Failover Gateway</b><br/>
      <sub>Unified management for DeepSeek, DashScope, Volcengine, local Ollama, and offline mock providers with automatic fallback.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-mcp"><img src="https://bootfather.com/media/readme/mcp-tools" width="100%" alt="Controlled MCP Tool Center" /></a><br/>
      <b>Controlled MCP Tool Center</b><br/>
      <sub>Authenticated JSON-RPC 2.0 MCP server, per-tool RBAC authorization, step circuit breakers, and remote MCP discovery.</sub>
    </td>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-workflows"><img src="https://bootfather.com/media/readme/ai-workflows" width="100%" alt="Agent Graph Workflow Studio" /></a><br/>
      <b>Agent Graph & Checkpoint Studio</b><br/>
      <sub>Stateful multi-step DAG execution on Spring AI Alibaba StateGraph with human-in-the-loop pause and resume.</sub>
    </td>
  </tr>
</table>

Exposing any Spring Bean method as an authenticated, RBAC-protected, human-approved enterprise MCP tool requires only a single annotation.

```java
@Component
public class OrderMcpTools {

    @BootFatherMcpTool(
        name = "biz.order.refund_preview",
        description = "Check refund eligibility with mandatory RBAC and supervisor HITL approval",
        requiredPermission = "biz:order:refund",
        highRisk = true
    )
    public Map<String, Object> previewRefund(String orderNo) {
        return Map.of("orderNo", orderNo, "eligible", true, "approvalRequired", true);
    }
}
```

## Enterprise Foundation, Low-Code & Plugins

Beyond AI governance, BootFather delivers a complete enterprise admin system built on modern Vue 3.5 TypeScript composition syntax with light and dark themes, fully synchronized English and Chinese localization, built-in MSW v2 offline static demo mode (`pnpm build:demo` with zero-residue production build guards), five-tier row-level data permissions, SM2/SM3/SM4 cryptography, natural-language dynamic forms, a dual-database full-stack code generator, and a unified payment reconciliation hub.

<table>
  <tr>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-rbac"><img src="https://bootfather.com/media/readme/rbac-users" width="100%" alt="Enterprise RBAC and Row-Level Data Scopes" /></a><br/>
      <b>Five-Tier RBAC & Row-Level Data Scopes</b><br/>
      <sub>Granular user, role, department, position, and button-level permissions with FastExcel import/export.</sub>
    </td>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-forms"><img src="https://bootfather.com/media/readme/dynamic-forms" width="100%" alt="AI Dynamic Forms Engine" /></a><br/>
      <b>AI Dynamic Forms Engine</b><br/>
      <sub>Declarative JSON Schema forms drafted via natural language with dual client and server validation.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-codegen"><img src="https://bootfather.com/media/readme/codegen" width="100%" alt="Dual-DB Full-Stack Code Generator" /></a><br/>
      <b>Dual-DB Full-Stack Code Generator</b><br/>
      <sub>Introspects live MySQL or PostgreSQL tables to output compliant Java, Flyway SQL, tests, and Vue 3 views.</sub>
    </td>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=shot-pay"><img src="https://bootfather.com/media/readme/pay-center" width="100%" alt="Unified Payment Reconciliation Hub" /></a><br/>
      <b>Unified Payment & Reconciliation Hub</b><br/>
      <sub>Integrates WeChat Pay, Alipay, and Stripe with idempotent callbacks, QR preview, and audited refunds.</sub>
    </td>
  </tr>
</table>

## Built for AI Coding Agents

BootFather follows an AI-Coding-First repository design tailored for Cursor, Claude Code, Codex, and Antigravity. Root [AGENTS.md](./AGENTS.md) (`CLAUDE.md` symlink), [REPO_MAP.md](./REPO_MAP.md), reusable Agent Skills inside `ai-coding-kit/`, and a six-gate verification script (`./scripts/verify-all.sh`) ensure that AI-generated features automatically respect architectural boundaries, Checkstyle rules, dual-database migrations, and bilingual localization parity.

<p align="center">
  <img src="https://bootfather.com/media/readme/ai-coding-workflow" width="100%" alt="BootFather AI-Coding-First Developer Workflow" />
</p>

## 5-Minute Quick Start

BootFather ships with a deterministic `offline-mock` model provider and automatic dual-database Flyway migrations (`V1–V14`, 50 tables), allowing you to explore the full platform locally without preparing any external LLM API keys. Make sure JDK 21 LTS, Maven 3.9+, Docker, Node.js 20+, and pnpm 9+ are installed before running the commands below.

```bash
# 1. Clone the repository (Gitee mirror: https://gitee.com/liyupi/bootfather.git)
git clone https://github.com/liyupi/bootfather.git
cd bootfather && cp .env.example .env

# 2. Start MySQL 8 (port 13306) and Redis 7 (port 16379)
# Replace `mysql` with `pg` to run PostgreSQL 17 + pgvector (port 15432)
docker compose -f deploy/docker-compose.mysql.yml up -d

# 3. Install reactor modules and launch the Spring Boot 4 backend
# Append -Dspring-boot.run.profiles=pg when using PostgreSQL
mvn -q install -DskipTests && mvn -pl bootfather-server spring-boot:run

# 4. Launch the Vue 3.5 Admin Console in a second terminal
cd ui-admin && pnpm install && pnpm dev
```

Once started, open `http://localhost:5173` for the admin console and `http://localhost:8080/scalar` for the interactive OpenAPI 3.1 documentation covering 173 endpoints. Three seeded accounts (`admin` / `Admin@2026!`, `eng_lead` / `Lead@2026!`, and `fin_staff` / `Staff@2026!`) let you test row-level data scopes and cross-department RAG isolation immediately. Run `./scripts/verify-all.sh` to execute the complete six-gate anti-regression suite including ArchUnit, dual-database integration tests, and 200-concurrency virtual thread benchmarks. All 15 Java modules (`com.bootfather:bootfather-parent:1.2.0`) are published to Maven Central for zero-setup inheritance, and you can also scaffold customized projects via `npx bootfather my-ai-app` (or `npm create bootfather my-ai-app`).

## Documentation & Transparent Open-Core Ecosystem

All core documentation is completely free and available inside this repository as well as online at [bootfather.com/docs](https://bootfather.com/docs?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=docs-section), covering [Quick Start](./docs/quickstart.md), [Architecture](./docs/architecture.md), [AI Gateway & RAG](./docs/ai-gateway-and-rag.md), [MCP & Agent Graph](./docs/mcp-and-agent-graph.md), [Low-Code & Codegen](./docs/lowcode-and-codegen.md), [Plugins & Enterprise DBs](./docs/plugins-and-xinchuang.md), twelve in-depth user guides in `./docs/guide/`, and four practical cookbooks in `./docs/cookbook/`. For teams planning production rollouts or architecture trade-offs, we also publish twenty illustrated engineering deep-dives online across [Enterprise Solutions](https://bootfather.com/solutions?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=docs-solutions) (12 implementation guides) and [Architecture Comparisons](https://bootfather.com/compare?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=docs-compare) (8 technical comparisons).

<p align="center">
  <img src="https://bootfather.com/media/readme/open-core-ecosystem" width="100%" alt="BootFather Open-Core and Modular Ecosystem Diagram" />
</p>

`BootFather Core` remains permanently open source under the [MIT License](./LICENSE) (full dependency notices in [THIRD_PARTY_NOTICES.md](./THIRD_PARTY_NOTICES.md)). To fund ongoing open-source maintenance, twenty production-verified, 100% unencrypted vertical commercial and starter templates built zero-fork on top of BootFather Core (each with its own login-free interactive live sandbox at `demo.bootfather.com/t/<slug>/`)—spanning Dual-Portal New Retail E-Commerce, AI Knowledge Academy, Local Service Multi-Store Booking, Intelligent B2B CRM Pipeline, Smart Community Health & Chronic Care AI, Smart Dining QR Ordering & Kitchen KDS, AI Talent Recruit & HR ATS, Lightweight Multi-Warehouse ERP/WMS, Creator Community & Paid Planet, Bilingual Corporate CMS & AI Pre-Sales LeadGen, Rural Commerce with SM3 Anti-Tamper Traceability, plus AI Customer Service RAG, Multi-Tenant AI SaaS Billing, AST-Guarded ChatBI Cockpit, Enterprise Knowledge Approval, Agent EvalOps Studio, Zero-AI Payment Hub, and 3 academic/starter templates—are available on [bootfather.com/templates](https://bootfather.com/templates?utm_source=github&utm_medium=readme_en&utm_campaign=bootfather&utm_content=footer).

BootFather is maintained by [liyupi](https://github.com/liyupi) and the YuYuan team, creators of [ai-guide](https://github.com/liyupi/ai-guide), [codefather](https://github.com/liyupi/codefather), [mianshiya](https://github.com/liyupi/mianshiya), and [vibefather](https://github.com/liyupi/vibefather). See [CONTRIBUTING.md](./CONTRIBUTING.md) and [SECURITY.md](./SECURITY.md) to get involved—and if BootFather saves your team weeks of foundational engineering, a Star on GitHub is always deeply appreciated.
