# Cookbook：基于 BootFather Core 构建行业商业模板（80% 复用 / 0 内核分叉）

> [返回总览](../../README.md) · [系统架构](../architecture.md) · [新增标准模块](./add-new-module.md) · [BootFather 行业模板市场](https://bootfather.com/templates)

无论是独立开发者孵化垂直 AI SaaS、外包团队交付客户项目，还是构建标准行业商业模板（如 AI 智能客服、企业私域知识库、智慧医疗/教培/电商运营系统），最怕陷入**“改烂开源底座导致以后永远无法升级”**的维护泥潭。

本手册给出一套经过验证的 **「80% 底座复用 + 20% 垂直领域扩展 + 0 内核分叉」** 工程范式。

---

## 1. 黄金架构原则：以依赖方式消费 Core，绝不魔改 Core

```mermaid
flowchart TB
    subgraph CORE["BootFather Core (MIT 开源底座 - 零分叉只读依赖)"]
        FW["core-framework / core-auth / core-tenant"]
        SYS["core-system / core-infra / core-codegen"]
        AI["core-ai + ai-adapter-springai"]
        PLUGINS["按需勾选 0..5 个 bootfather-module-* 插件"]
    end

    subgraph TPL["行业模板独立私有仓 (例如 bootfather-tpl-ai-crm)"]
        BIZ["tpl-crm-biz\n20% 垂直领域实体 / 状态机 / MCP 工具 / 专属 RAG 场景"]
        APP["tpl-crm-server\n聚合 Core + 所需插件 + tpl-crm-biz + 独立 Flyway V100+ 迁移"]
        WEB["tpl-crm-ui\n基于 ui-admin 扩展垂直行业菜单与业务视图"]
    end

    BIZ --> CORE
    APP --> BIZ
    APP --> CORE
    WEB --> APP
```

### 为什么严禁直接修改 `bootfather-core-*` 源码？

- **平滑升级红利**：当 `BootFather Core` 升级 Spring Boot / Spring AI 补丁或发布新安全加固时，行业模板只需把父 POM / 依赖版本号从 `1.0.0` 提升至 `1.1.0`，即可零冲突继承全套能力；
- **多项目复用**：同一家团队维护 10 个行业项目时，只需维护 1 份内核版本，彻底消除 10 份历史魔改分支的同步灾难；
- **清晰商业交付**：交付给企业客户的是 **100% 无加密完整源码**，且内核（MIT）与行业专属业务代码边界清晰，法务审计一目了然。

---

## 2. 六步标准化落地流程

### Step 1：按场景分层裁剪底座能力与插件（官方商业模板实证范式）
不必在每个下游项目中一刀切保留全部 15 个模块，在模板启动模块 `tpl-<industry>-server/pom.xml` 中按真实业务边界精准选装：

| 装配档位 | 适用业务场景 | 多租户与 AI 策略 | 官方实证样例 |
| :--- | :--- | :--- | :--- |
| **企业 / SaaS 旗舰多租户档** | 客服 RAG、AI SaaS 计费、ChatBI、政企审批中台、AI Agent 评测归因、现代 C+B 双端业务（电商、网校、预约、医疗、餐饮 KDS、招聘 ATS、内容社区、企业 CMS）与现代工作台（CRM、ERP/WMS） | 开启多租户（`bootfather.tenant.enabled=true`），仅保留场景必需的 1–2 个 `bootfather-module-*` 插件，摘除无关插件降低攻击面 | 模板 #1–#4、#9–#19（15 套旗舰级企业与商业应用模板） |
| **纯金融 / 传统业务零 AI 精简档** | 聚合支付中台、财务对账、传统 ERP/CRM | **完全不引入 `bootfather-core-ai` 与 `bootfather-ai-adapter-springai`**，并通过 ArchUnit + Classpath 测试校验零大模型依赖 | 模板 #5（微信/支付宝/Stripe 收银与 T+1 对账） |
| **极简单租户入门与科研档** | 个人/小组工具、垂直效率应用、乡村振兴助农与高校科研参考 | 默认 `bootfather.tenant.enabled=false`（支持通过 `BF_TENANT_ENABLED=true` 一行热切多租户），去除冗余插件，10 分钟可读懂全栈链路 | 模板 #6–#8、#20（AI 文档笔记、动态表单工单、科研助教、国密溯源助农商城） |

### Step 2：集中化定制客户品牌（零散落硬编码）
- **后端**：在模板的 `application.yml` 或 `.env` 中覆写 `bootfather.brand.*`（`name`、`subtitle`、`homepage`），OpenAPI/Scalar 标题与 `/api/v1/public/meta` 自动同步更新；
- **前端**：仅修改 `ui-admin/src/config/brand.ts` 即可全局切换 Logo、标题、主题色与中英双语品牌名。

### Step 3：隔离数据库迁移版本段（`V100+`）
- `BootFather Core` 占用 Flyway `V1` – `V99` 迁移段；
- 行业模板专属表统一使用 `V100__init_<industry>_core.sql` 起步，表前缀统一采用 `bf_<industry>_*`，并同步提供 `mysql/` 与 `postgresql/` 双原生脚本（如需信创交付，同步补充达梦/金仓初始化脚本）。

### Step 4：用 Capability Seams 扩展，而非改动内核
| 扩展诉求 | 正确做法（0 内核修改） |
| :--- | :--- |
| 定制审批/高危工具风控 | 在行业模块声明 `@Primary` Bean 实现 `HighRiskToolApprovalSeam` |
| 对接客户现有 LDAP/CAS 账号 | 实现 `IdentityDirectorySeam` 覆盖默认 IAM 目录 |
| 增加行业专属敏感词脱敏规则 | 新增 `AiGuardInterceptor` Bean（如 `order() = 25`），自动织入护栏瀑布流 |
| 暴露行业业务给 AI Agent | 在行业 Service/Component 上标注 `@BootFatherMcpTool` |
| 扩展对象存储或短信通道 | 实现 `ObjectStorageProvider` 或 `NotificationChannelSeam` |

### Step 5：沉淀行业专属 `ai-coding-kit` 与生产手册
在模板仓库根目录提供：
- 继承自 BootFather 的 `AGENTS.md`（补充本行业领域术语与状态机不变量）；
- 行业专属 AI 魔改 Prompt 包（方便购买模板的团队用 Cursor / Claude Code / Antigravity 快速二次定制）；
- `DEPLOY.md` 生产部署与运维避坑清单（含 HTTPS、Redis 持久化、备份与日志归档）。

### Step 6：执行发布级双门禁 + 安全合规终审
1. 复用 `ArchitectureGuardTest` 校验行业模块同样遵守 AI 防腐层、分层隔离与 Jakarta EE 11 纯净性；
2. 确认所有默认演示密码与开发 Webhook 密钥在生产配置中均要求通过环境变量注入；
3. 执行全量门禁测试（可选 `pnpm build:demo` 构建基于 MSW v2 的纯前端独立交互演示包，生产常规构建自动通过零残留门禁彻底剔除模拟代码）并输出清洁无加密源码交付包：

```bash
mvn clean test
cd ui-admin && pnpm typecheck && pnpm build
```

> 了解更多官方商业模板架构规范与企业商用授权体系，请访问 [https://bootfather.com/templates](https://bootfather.com/templates) 与 [https://bootfather.com/enterprise](https://bootfather.com/enterprise)。
