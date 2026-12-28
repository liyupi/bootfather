<div align="center">

# BootFather

### 面向 AI 时代的新一代企业级开源快速开发平台与 AI 应用底座

**Java 21 · Spring Boot 4 · Spring AI · Spring AI Alibaba · Vue 3.5 · MIT 永久免费商用 · 默认零静默遥测**

<p>
  <a href="https://bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=badge"><img src="https://img.shields.io/badge/官方网站-bootfather.com-0A84FF?style=flat-square" alt="BootFather 官方网站" /></a>
  <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=badge-demo"><img src="https://img.shields.io/badge/在线演示-demo.bootfather.com-0D9488?style=flat-square" alt="BootFather 在线演示站" /></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/License-MIT%20免费商用-2563eb?style=flat-square" alt="MIT 开源协议" /></a>
  <a href="https://openjdk.org/"><img src="https://img.shields.io/badge/JDK-21%20LTS-f59e0b?style=flat-square" alt="JDK 21 LTS" /></a>
  <a href="https://spring.io/projects/spring-boot"><img src="https://img.shields.io/badge/Spring%20Boot-4.2.0-16a34a?style=flat-square" alt="Spring Boot 4.2.0" /></a>
  <a href="https://spring.io/projects/spring-ai"><img src="https://img.shields.io/badge/Spring%20AI-2.1.0-0284c7?style=flat-square" alt="Spring AI 2.1.0" /></a>
  <a href="https://java2ai.com/"><img src="https://img.shields.io/badge/Spring%20AI%20Alibaba-2.1.0.1-f97316?style=flat-square" alt="Spring AI Alibaba 2.1.0.1" /></a>
  <a href="https://vuejs.org/"><img src="https://img.shields.io/badge/Vue-3.5%20%7C%20Element%20Plus%20%7C%20TailwindCSS-42b883?style=flat-square" alt="Vue 3.5 前端栈" /></a>
  <a href="./docs/architecture.md"><img src="https://img.shields.io/badge/Telemetry-Zero%20by%20Default-111827?style=flat-square" alt="默认零遥测" /></a>
</p>

<p>
  <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=top-cta"><b>在线体验演示站</b></a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=top-nav">官方网站</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/docs?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=top-docs">免费在线文档</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/solutions?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=top-solutions">行业解决方案</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/compare?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=top-compare">架构选型对比</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/templates?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=top-templates">商业项目模板</a> &nbsp;·&nbsp;
  <a href="https://gitee.com/liyupi/bootfather">Gitee 国内镜像</a> &nbsp;·&nbsp;
  <a href="./README_EN.md">English</a> &nbsp;·&nbsp;
  <a href="./llms.txt">llms.txt</a>
</p>

</div>

## 项目简介

BootFather 是由程序员鱼皮与上海鱼鸢网络技术有限公司团队原创打造的开源企业级 Java 快速开发平台、后台脚手架与 AI 应用开发底座。整个项目的后端基于 JDK 21 虚拟线程、Spring Boot 4.2、Spring AI 2.1、Spring AI Alibaba 2.1、MyBatis-Plus、Sa-Token 以及 Redisson 4 构建，前端基于 Vue 3.5、TypeScript、Vite 8、Element Plus、TailwindCSS v4 和 ECharts 6 构建。仓库内的全部核心底座源码、参考业务插件以及十二篇完整技术文档均遵循 MIT 协议永久免费商用，全部源码坚持净室原创，并且系统默认关闭一切外部遥测上报，企业可以直接在私有化机房或纯物理隔离内网环境中安心部署。

在过去几年的项目实战里，许多研发团队在推进大模型应用落地时都会遇到同一个困境。传统的 Java 后台开发脚手架虽然提供了用户权限、菜单管理和基础增删改查功能，但是缺乏系统化的 AI 安全治理能力，业务代码一旦直接调用大模型接口，很快就会面临模型切换困难、敏感数据外泄和调用成本失控的问题。另一方面，独立的 AI 编排平台虽然能够快速搭建对话工作流，却很难复用企业现有的组织部门树、五级行级数据权限、SaaS 多租户隔离、关系型数据库事务以及审批支付闭环。BootFather 正是为了解决这套架构割裂问题而诞生的，它将成熟的企业后台基础设施与生产级 AI 治理中台融合在同一套工程体系之中。

在能力覆盖上，BootFather 一站式内置了多模型主备容灾与敏感信息脱敏网关（统一接入 DeepSeek、通义千问、火山方舟豆包、智谱、Kimi 与内网 Ollama）、权限感知企业级 RAG 知识库、双向受控 MCP 工具中枢、Agent Graph 断点审批工作流、AST 语法树安全问数 ChatBI、Dify 与 RAGFlow 外部智能体纳管、AI 自然语言动态表单、双数据库全栈代码生成器、国密 SM2/SM3/SM4 安全基线以及微信支付、支付宝与 Stripe 统一收银对账中心，同时原生兼容 MySQL 8、PostgreSQL pgvector 以及达梦 DM8 与人大金仓国产信创数据库。

借助这套统一底座，企业内部研发团队可以快速建设安全可控的私有知识库与智能业务中台，软件外包与系统集成团队能够以更低成本交付高质量的定制项目，独立开发者可以直接孵化支持订阅计费的 AI SaaS 产品，高校师生也可以把这套工程当作高质量的架构参考与实战实验基线。为了方便你在阅读源码之前先建立直观感受，下方展示了 BootFather 企业管理控制台的实时运行概览界面，你也可以随时打开[在线演示站](https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=intro-demo)亲自体验。

<p align="center">
  <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=hero-overview">
    <img src="https://bootfather.com/media/readme/overview" width="100%" alt="BootFather 企业级 AI 应用开发平台管理控制台实拍界面，展示 AI Token 消耗趋势、多模型调用分布、JVM 虚拟线程与数据库运行状态" />
  </a>
</p>

## 为什么选择 BootFather

看过控制台的整体界面之后，许多研发负责人在技术选型阶段往往会把 BootFather 与传统 Java 后台脚手架以及 Dify、RAGFlow 等独立 AI 编排工具进行比较。其实这三类产品的定位边界非常清晰，BootFather 并不是要替代团队已经投产的编排平台，而是为 Java 企业研发团队提供一套既能独立承接企业级 AI 业务、又能把现有外部 AI 资产统一纳入权限与审计体系的完整主工程。下表从六个关键工程维度梳理了三者之间的真实差异，方便团队快速评估落地路径。

| 核心对比维度 | 传统 Java 后台脚手架 | Dify / RAGFlow 等独立编排平台 | BootFather（本仓库） |
| :--- | :--- | :--- | :--- |
| 企业后台基础设施 | 具备成熟的权限、菜单与基础增删改查功能，但模块耦合度通常偏高 | 聚焦单点 AI 应用编排，缺少企业级 RBAC、多租户与支付审批体系 | 提供 15 个清晰分层的 Maven 模块与 5 个可物理移除的业务插件 |
| 大模型治理与防腐设计 | 多数没有原生 AI 治理能力，业务代码往往直接依赖第三方模型 SDK | 独立运行时与企业核心 Java 数据库事务相互隔离 | 通过唯一 AI 防腐层隔离上游框架，内置主备容灾、数据脱敏、配额与不可篡改审计 |
| 企业知识库权限隔离 | 缺乏原生向量检索与知识库隔离方案 | 难以直接继承企业现有的部门树、角色权限与行级数据范围 | 在数据库检索前先按租户、部门和角色过滤，同时兼容 PostgreSQL pgvector 与 MySQL |
| 已有 AI 资产纳管能力 | 通常不支持外部 AI 工作流纳管 | 只能管理自身生态内部创建的流程 | 内置外部编排桥接插件，能够在五分钟内接入现有 Dify、RAGFlow 与百炼应用 |
| 数据库与国产信创兼容 | 普遍偏重单一 MySQL 数据库，迁移到国产数据库往往需要大量手工改造 | 强依赖 PostgreSQL 与独立向量数据库，整体运维复杂度较高 | 原生支持 MySQL 8 与 PostgreSQL 17，并同步提供达梦 DM8 与人大金仓全量建表脚本 |
| 开源透明度与隐私边界 | 部分框架锁定基础文档，或者在代码里暗藏商业限制 | 部分社区版本默认开启数据遥测，或者限制企业认证功能 | 核心底座与全部十二篇基础文档遵循 MIT 协议免费开放，默认零遥测且坚持净室原创 |

## 整体分层架构与核心设计理念

看清了定位差异之后，我们再来看 BootFather 的内部工程骨架。优秀的企业级底座不仅要功能完备，更要做到边界清晰、可长期演进，并且不能让团队背上沉重的技术包袱。BootFather 在设计时吸收了现代插件化架构与能力缝隙的思想，将整个系统清晰地划分为前端与 AI 编程套件层、核心领域底座层、唯一 AI 防腐适配与可逆插件层以及底层的双数据库与多模型生态层。

<p align="center">
  <img src="https://bootfather.com/media/readme/architecture-overview-zh" width="100%" alt="BootFather 企业级 AI 分层架构全景图，展示 Vue 3.5 管理台、AI 编程套件、9 大核心领域模块、唯一 Spring AI 防腐层、5 大可逆插件以及双原生数据库与多模型生态" />
</p>

在这套分层体系里，最核心的架构护栏是唯一的 AI 防腐层设计。上游 AI 框架的接口迭代速度非常快，如果让业务模块到处直接引入 Spring AI 或 Spring AI Alibaba 的类，未来每一次大版本升级都会演变成灾难性的全仓重构。因此 BootFather 在整个仓库里只允许 `bootfather-ai-adapter-springai` 这一个模块依赖上游 AI 框架，所有核心领域模块和业务插件都只面向纯净的领域接口编程，并且通过 ArchUnit 自动化测试在持续集成阶段强制阻断任何越界导入。

与此同时，BootFather 把常见的重型行业扩展能力抽离成了五个相互独立的可逆插件，分别覆盖外部 AI 编排桥接、ChatBI 安全问数、多渠道支付中心、企业微信与钉钉飞书单点登录以及企业审批工作流。业务团队不需要为用不到的功能买单，你可以直接在配置文件里一键关闭任意插件，也可以在 `pom.xml` 中将不需要的模块物理移除，核心系统依然能够零报错编译并稳定运行。

在数据存储层面，BootFather 兼顾了中小团队的低门槛启动体验与中大型企业的国产化信创要求。平台默认支持 MySQL 8.0，让开发者无需额外安装向量数据库就能通过余弦检索跑通完整的企业 RAG 知识库；当你将配置文件切换到 PostgreSQL 17 时，系统会自动启用原生 `pgvector` HNSW 向量索引以获得更高的检索性能；针对政企国产化场景，仓库还提供了达梦 DM8 与人大金仓数据库的五十张全量幂等初始化脚本和方言适配方案，确保项目从第一天起就具备向信创环境平滑迁移的能力。

如果你需要快速查阅仓库内部每个模块的职责分工，可以参考下方的十五模块全景清单。

| 架构分层 | 模块名称 | 核心职责与能力范围 | 装配方式 |
| :--- | :--- | :--- | :---: |
| 核心底座 | `bootfather-parent` | 统一管理父工程依赖版本清单（Spring Boot 4.2、Spring AI 2.1、Boot 4 生态）与 Checkstyle 代码规范 | 核心必选 |
| 核心底座 | `bootfather-core-framework` | 提供统一响应契约、分页模型、语义错误码、双数据库方言、Redisson 分布式锁、多级缓存与 Scalar 接口文档 | 核心必选 |
| 核心底座 | `bootfather-core-auth` | 集成 Sa-Token 多端认证、路径归一化安全加固、图形验证码热开关、登录防暴力破解以及国密 SM2/SM3/SM4 算法 | 核心必选 |
| 核心底座 | `bootfather-core-tenant` | 提供可开关的 SaaS 多租户行级隔离、租户套餐与菜单边界控制以及请求头租户标识防伪造校验 | 核心必选 |
| 核心底座 | `bootfather-core-system` | 实现用户、角色、部门、岗位与动态菜单管理、五级行级数据权限、FastExcel 表格导入导出以及不可篡改操作审计 | 核心必选 |
| 核心底座 | `bootfather-core-infra` | 封装数据字典、系统参数、动态多存储源对象存储（本地磁盘、S3、OSS、COS 与 MinIO）、分布式定时任务、实时站内信与 DFA 敏感词 | 核心必选 |
| 核心底座 | `bootfather-core-ai` | 定义不依赖 Spring AI 的纯净领域契约，实现多模型主备路由、四层安全护栏、权限感知 RAG、受控 MCP 与断点状态管理 | 核心必选 |
| 防腐适配 | `bootfather-ai-adapter-springai` | 全仓库唯一的 Spring AI 2.1 与 Spring AI Alibaba 2.1 适配器，统一封装 DeepSeek、通义千问、火山方舟、智谱、Kimi 与 Ollama | 核心必选 |
| 核心底座 | `bootfather-core-codegen` | 提供无需重新发布版本的 JSON Schema 动态表单引擎、自然语言表单起草、双数据库表结构解析以及九文件全栈代码生成器 | 核心必选 |
| 可逆插件 | `bootfather-module-ai-bridge` | 统一纳管外部 Dify Workflow、RAGFlow 与阿里云百炼智能体，在转发请求前强制执行敏感信息脱敏并写入本地审计日志 | 可热开关或移除 |
| 可逆插件 | `bootfather-module-chatbi` | 支持自然语言安全问数，使用 JSqlParser 5.4 AST 语法树只读白名单拦截写操作与越权列，并自动推荐 ECharts 可视化图表 | 可热开关或移除 |
| 可逆插件 | `bootfather-module-pay` | 整合微信支付、支付宝与 Stripe 统一收银接口，具备回调防重放签名校验、分布式锁幂等入账、原路退款与对账能力 | 可热开关或移除 |
| 可逆插件 | `bootfather-module-social-sso` | 支持微信、企业微信、钉钉与飞书 OAuth2 第三方单点登录，以及 Markdown 格式的企业审批通知机器人推送 | 可热开关或移除 |
| 可逆插件 | `bootfather-module-workflow` | 提供支持会签、或签、转办与退回的轻量多步骤审批引擎，并与高危 MCP 工具调用打通人工审批介入闭环 | 可热开关或移除 |
| 运行入口 | `bootfather-server` | 负责 Spring Boot 4.2 可执行部署包装配、双数据库 Flyway 全量迁移脚本管理、ArchUnit 架构门禁以及全链路集成测试 | 启动入口 |

## 企业级 AI 安全治理与可控能力

了解了整体架构之后，我们来看看企业在实际落地大模型时最关心的问题，也就是数据安全、权限隔离与调用可控性。很多企业迟迟不敢把大模型接到内部业务系统里，并不是因为模型不够聪明，而是担心员工把客户手机号和身份证号直接发给公网大模型，或者担心普通员工通过知识库问答套取出财务和研发部门的机密文档。

BootFather 在底层建立了一条完整的五阶段 AI 安全治理流水线。每当一条用户请求进入系统，平台首先会校验当前登录用户的租户、部门和角色权限，接着由输入安全护栏拦截提示词注入攻击，并在请求离开企业服务器之前自动将手机号、身份证号、银行卡号和邮箱地址替换为脱敏占位符。如果请求挂载了企业知识库，检索引擎会在数据库查询层面先完成租户与部门边界过滤，确保无权限的文档切片绝对不会进入大模型上下文。随后请求会经过支持主备容灾的多模型网关发往 DeepSeek、通义千问、火山方舟或内网 Ollama，生成的内容在流式返回前端之前还会经过 DFA 合规词滑窗检测。整条链路的每一次调用、脱敏记录和 Token 费用都会完整保存在企业自己的本地数据库中，绝不向任何外部服务器静默上报数据。

<p align="center">
  <img src="https://bootfather.com/media/readme/ai-governance-pipeline-zh" width="100%" alt="BootFather 企业级 AI 安全治理流水线示意图，展示请求鉴权、提示词注入与 PII 脱敏、权限感知 RAG、多模型容灾网关、输出合规检测以及本地不可篡改审计账本" />
</p>

这套安全治理能力并不是停留在概念图里，而是全部落成了开箱即用的可视化工作台。下方六张截图均直接拍摄自 BootFather 的真实运行环境，你可以直观看到 AI 脱敏对话、权限感知企业知识库、AST 安全问数 ChatBI、多模型主备路由网关、受控 MCP 工具中枢以及 Agent Graph 断点工作流的实际交互效果。

<table>
  <tr>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-chat"><img src="https://bootfather.com/media/readme/ai-chat" width="100%" alt="BootFather AI 安全脱敏对话工作台实拍界面" /></a><br/>
      <b>AI 安全脱敏对话与推理工作台</b><br/>
      <sub>系统在请求发出前会自动脱敏手机号、邮箱与身份证号，同时支持挂载企业知识库并实现 SSE 实时流式输出。</sub>
    </td>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-rag"><img src="https://bootfather.com/media/readme/rag" width="100%" alt="BootFather 权限感知企业 RAG 知识库实拍界面" /></a><br/>
      <b>权限感知企业级 RAG 知识库</b><br/>
      <sub>知识库支持全租户公开、部门隔离、角色限定与私有四级可见范围，问答结果附带可点击核验的原文切片溯源。</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-chatbi"><img src="https://bootfather.com/media/readme/chatbi" width="100%" alt="BootFather AST 安全问数 ChatBI 实拍界面" /></a><br/>
      <b>AST 语法树安全问数 ChatBI</b><br/>
      <sub>平台通过只读 SQL 白名单拦截一切删改语句与敏感字段，并自动注入多租户条件来生成 ECharts 数据图表。</sub>
    </td>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-models"><img src="https://bootfather.com/media/readme/ai-models" width="100%" alt="BootFather 多模型主备容灾路由网关实拍界面" /></a><br/>
      <b>多模型主备容灾与成本路由网关</b><br/>
      <sub>网关统一纳管 DeepSeek、通义千问、豆包、本地 Ollama 与离线模拟节点，系统会在主节点超时或报错时自动切换到备用节点。</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-mcp"><img src="https://bootfather.com/media/readme/mcp-tools" width="100%" alt="BootFather 双向受控 MCP 工具中枢实拍界面" /></a><br/>
      <b>双向受控 MCP 工具中枢</b><br/>
      <sub>工具中枢既支持将内部业务方法安全暴露为受鉴权保护的 MCP Server，也能够统一纳管外部 MCP 服务并内置最大执行步数熔断保护。</sub>
    </td>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-workflows"><img src="https://bootfather.com/media/readme/ai-workflows" width="100%" alt="BootFather Agent Graph 断点工作流编排台实拍界面" /></a><br/>
      <b>Agent Graph 断点工作流编排台</b><br/>
      <sub>编排台基于 Spring AI Alibaba StateGraph 构建可视化的多步骤执行管线，支持在高危节点挂起人工审批并从检查点一键恢复。</sub>
    </td>
  </tr>
</table>

在开发体验上，BootFather 也尽可能消除了繁琐的协议胶水代码。假如你的团队想把订单退款资格查询接口暴露给外部智能体调用，同时又希望强制校验调用者权限并要求主管审批高危操作，你只需要在普通的 Spring Bean 方法上添加一个 `@BootFatherMcpTool` 注解即可完成全部鉴权、步数限制与人工审批接入。

```java
@Component
public class OrderMcpTools {

    @BootFatherMcpTool(
        name = "biz.order.refund_preview",
        description = "查询订单退款资格，仅返回脱敏摘要并在高危场景下触发主管人工审批",
        requiredPermission = "biz:order:refund",
        highRisk = true
    )
    public Map<String, Object> previewRefund(String orderNo) {
        return Map.of("orderNo", orderNo, "eligible", true, "approvalRequired", true);
    }
}
```

## 企业后台基建、低代码与业务插件

除了前文介绍的企业级 AI 安全治理与智能体编排能力之外，一套真正能够直接投入生产的开发平台，还必须把日常研发中占比高达百分之八十的基础后台模块打磨扎实。BootFather 的管理后台全部采用现代 Vue 3.5 组合式 TypeScript 语法编写，原生提供浅色与暗黑主题切换、超过两千项严格对齐的中英文国际化词条、多标签页保活、快捷键全局检索、手机和平板端自适应抽屉布局，以及面向售前演示的 MSW v2 纯前端离线交互演示模式（执行 `pnpm build:demo` 即可生成免后端静态沙箱，正常生产构建则通过门禁自动彻底剔除模拟代码）。

在业务开发提效方面，平台内置了完整的 RBAC 组织权限体系与五级行级数据权限过滤，集成了国密 SM2、SM3 与 SM4 算法满足等保安全基线要求，同时配备了双模低代码工具链。当业务部门需要快速上线一张临时信息收集或资产领用表单时，管理员可以直接用自然语言让 AI 起草表单结构并实时发布；当研发团队需要开发标准企业业务模块时，双模代码生成器能够自动读取 MySQL 或 PostgreSQL 表结构，一键生成涵盖后端实体、Mapper、服务、控制器、单元测试、双数据库建表脚本以及 Vue 3 前端页面的全套规范源码。此外，统一支付与对账中心插件也已经打通微信支付、支付宝与 Stripe 收银模型，帮助商业项目快速形成营收闭环。

<table>
  <tr>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-rbac"><img src="https://bootfather.com/media/readme/rbac-users" width="100%" alt="BootFather 企业级用户权限与行级数据范围管理实拍界面" /></a><br/>
      <b>五级行级数据权限与组织架构管理</b><br/>
      <sub>权限中心精细管控用户、角色、部门、岗位与按钮级别权限，同时支持 FastExcel 批量导入导出与手机号国密脱敏存储。</sub>
    </td>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-forms"><img src="https://bootfather.com/media/readme/dynamic-forms" width="100%" alt="BootFather AI 动态表单引擎实拍界面" /></a><br/>
      <b>AI 自然语言动态表单引擎</b><br/>
      <sub>动态表单引擎通过声明式 Schema 驱动实时界面渲染与前后端双层校验，团队无需重新发布版本即可快速上线业务填报与台账流程。</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-codegen"><img src="https://bootfather.com/media/readme/codegen" width="100%" alt="BootFather 双数据库表结构解析与全栈代码生成器实拍界面" /></a><br/>
      <b>双数据库表结构解析与全栈代码生成器</b><br/>
      <sub>代码生成器同时支持逆向解析现有数据库表与 AI 自然语言建模，开发者可以一键预览并下载符合仓库规范的完整前后端工程源码。</sub>
    </td>
    <td width="50%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-pay"><img src="https://bootfather.com/media/readme/pay-center" width="100%" alt="BootFather 统一支付与多渠道对账中心实拍界面" /></a><br/>
      <b>多渠道统一支付与对账中心</b><br/>
      <sub>支付中心聚合了微信支付、支付宝与 Stripe 国际支付渠道，完整提供幂等下单、二维码收银预览、状态同步以及原路退款记录留痕。</sub>
    </td>
  </tr>
</table>

## 专为 AI 编程助手打造的工程体验

扎实的基础后台和低代码工具能够显著提升人工编写代码的效率，而在 AI 辅助编程已经成为主流研发方式的今天，一个开源脚手架好不好用，很大程度上还取决于 Cursor、Claude Code、Codex 或 Antigravity 这类智能编程代理能不能快速读懂仓库规则并且不破坏原有代码。BootFather 从第一行代码起就按照 AI-Coding-First 的工程治理思路来组织整个仓库，让人类工程师和 AI 助手协作起来同样顺手。

<p align="center">
  <img src="https://bootfather.com/media/readme/ai-coding-workflow-zh" width="100%" alt="BootFather AI-Coding-First 开发者工作流示意图，展示上下文地图、可复用 Agent Skills、零分叉安全生成以及六道自动化防回归门禁" />
</p>

当你使用任意 AI 编程工具打开本仓库时，根目录的 [AGENTS.md](./AGENTS.md)（同时通过软链接兼容 `CLAUDE.md`）与 [REPO_MAP.md](./REPO_MAP.md) 会立刻把全部十五个模块的依赖拓扑、五十张数据库表的迁移注册表、种子数据预留号段以及架构红线交代清楚，避免 AI 盲目扫描浪费上下文。仓库内置的 `ai-coding-kit` 目录还沉淀了现成的 `.cursorrules` 规范文件以及覆盖新增业务模块、暴露 MCP 工具和动态表单开发的三套标准化 Agent Skills。每次完成代码修改之后，开发者或 AI 助手只需运行根目录的 `./scripts/verify-all.sh`，六道自动化门禁便会依次完成净室扫描、AI 防腐边界检测、双数据库迁移脚本一致性校验、中英文词条编译检查、Checkstyle 代码规范、ArchUnit 架构红线以及前后端编译测试，把回归风险拦截在提交代码之前。

## 五分钟本地极速启动

了解完工程规范与协作方式之后，你只需要五分钟就可以在本地电脑上亲手把整套系统运行起来。为了让每一位开发者都能在零门槛的情况下体验完整功能，BootFather 内置了确定性的离线模拟大模型通道 `offline-mock` 以及全自动双数据库初始化脚本。即使你手头暂时没有配置任何商业大模型 API Key，也能够立刻在本地跑通 AI 脱敏对话、权限知识库问答、MCP 审批以及 ChatBI 安全问数。

在开始之前，请确认你的电脑已经安装了 JDK 21 LTS、Maven 3.9 及以上版本、Docker、Node.js 20 及以上版本以及 pnpm 9 及以上版本。接着打开终端依次执行下方四条命令即可启动完整的前后端开发环境，如果你身处国内网络环境，也可以把克隆地址中的 `github.com` 替换为 `gitee.com` 以获得更快的下载速度。

```bash
# 第一步 克隆开源仓库并初始化本地环境变量文件
git clone https://github.com/liyupi/bootfather.git
cd bootfather && cp .env.example .env

# 第二步 通过 Docker 启动本地 MySQL 8（端口 13306）与 Redis 7（端口 16379）
# 如果你希望切换为 PostgreSQL 17 与 pgvector，将命令中的 mysql 替换为 pg 即可（端口 15432）
docker compose -f deploy/docker-compose.mysql.yml up -d

# 第三步 安装本地多模块依赖并启动 Spring Boot 4 后端服务（自动执行全部 50 张数据库表迁移与演示数据初始化）
# 使用 PostgreSQL 时请在末尾追加参数 -Dspring-boot.run.profiles=pg
mvn -q install -DskipTests && mvn -pl bootfather-server spring-boot:run

# 第四步 新开一个终端窗口并启动 Vue 3.5 管理控制台
cd ui-admin && pnpm install && pnpm dev
```

服务启动完成后，你可以在浏览器中打开 `http://localhost:5173` 进入企业管理控制台，也可以访问 `http://localhost:8080/scalar` 浏览基于 OpenAPI 3.1 生成的 173 条实时交互式接口文档，或者通过 `http://localhost:8080/actuator/health` 检查系统健康状态。如果你准备在本地运行全套双数据库集成测试、ArchUnit 架构红线与两百并发虚拟线程压力测试，只需启动全量容器并执行 `docker compose -f deploy/docker-compose.all.yml up -d && ./scripts/verify-all.sh`。全部十五个 Java 模块（`com.bootfather:bootfather-parent:1.2.0`）也已正式发布至 Maven Central，基于底座做二次开发时无需手动安装到本地仓库即可直接自动拉取依赖；同时你可以直接使用官方脚手架命令 `npx bootfather my-ai-app`（等价于 `npm create bootfather my-ai-app`）交互式选择数据库、多租户开关、品牌名称以及可逆插件装配。

系统首次启动时会自动为三个不同权限层级的演示账号生成带独立随机盐的国密 SM3 口令哈希，你可以分别用它们登录控制台，亲自验证动态菜单、五级行级数据隔离以及跨部门知识库权限拦截效果。

| 体验账号 | 初始密码 | 系统角色 | 行级数据权限范围 | 所属业务部门 |
| :--- | :--- | :--- | :--- | :--- |
| `admin` | `Admin@2026!` | 超级管理员（`SUPER_ADMIN`） | 全平台数据（`ALL`） | 总部（`HQ`） |
| `eng_lead` | `Lead@2026!` | 部门主管（`DEPT_MANAGER`） | 本部门及子部门（`DEPT_AND_CHILDREN`） | 研发工程中心（`ENG`） |
| `fin_staff` | `Staff@2026!` | 普通成员（`STAFF_MEMBER`） | 仅本人数据（`SELF_ONLY`） | 财务合规中心（`FIN`） |

## 文档导航与开发手册

本地环境顺利启动并完成初步体验后，你可以通过仓库内置的完整文档系统性地掌握各个模块的设计原理与生产部署方法。我们坚持透明开源的原则，绝不对基础技术文档设置付费门槛。仓库内部随源码完整开放了十二篇循序渐进的实战使用手册以及四篇面向二次开发的查表式实战指南，无论你是刚接触 Spring Boot 4 和 Spring AI 的开发者，还是准备直接投入生产环境的架构师，都可以按需直接查阅，也可以前往 [bootfather.com/docs](https://bootfather.com/docs?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=docs-section) 获得更舒适的在线阅读体验。

如果你是第一次上手 BootFather，我们建议你从[官方文档总览](./docs/guide/00-index.md)出发，沿着[五分钟快速启动](./docs/guide/01-quick-start.md)和[首次登录十分钟导览](./docs/guide/02-first-tour.md)跑通全流程，再按需深入阅读[权限与安全基线](./docs/guide/03-iam-and-security.md)、[多租户与基础设施](./docs/guide/04-tenant-and-infra.md)、[多模型网关与脱敏护栏](./docs/guide/05-ai-chat-and-models.md)、[权限感知 RAG 知识库](./docs/guide/06-rag-knowledge-base.md)、[受控 MCP 与 Agent 工作流](./docs/guide/07-mcp-and-agent-workflow.md)、[低代码与代码生成器](./docs/guide/08-lowcode-and-codegen.md)、[五大可逆插件实战](./docs/guide/09-plugins-guide.md)、[生产部署与信创手册](./docs/guide/10-production-deploy.md)以及[高频报错排障急救](./docs/guide/11-faq.md)。

当你需要基于底座开展具体业务定制时，这四篇针对性实战指南可以帮你少走很多弯路，内容涵盖[新增标准业务模块](./docs/cookbook/add-new-module.md)、[十行代码暴露受控 MCP 工具](./docs/cookbook/add-mcp-tool.md)、[扩展大模型服务商与离线回放测试](./docs/cookbook/add-ai-model-provider.md)以及[构建零分叉行业项目模板](./docs/cookbook/build-industry-template.md)。

如果你的团队正处于企业立项评估或架构选型阶段，官网还免费开放了二十篇配有架构原理图的深度工程专栏。你可以前往[行业解决方案专栏](https://bootfather.com/solutions?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=docs-solutions)查阅十二篇覆盖权限感知 RAG、ChatBI 安全问数、多租户隔离、AI 评测归因、国密信创与私有化部署的落地方案，也可以通过[架构选型对比专栏](https://bootfather.com/compare?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=docs-compare)了解八篇围绕技术栈升级、向量数据库选型、混合模型路由与多租户隔离模式的深度对比分析。

## 透明的 Open-Core 生态与官方商业模板

熟悉了免费开源的核心底座与文档体系之后，我们也希望把项目的开源与商业边界坦诚地告诉每一位开发者。本仓库对应的 `BootFather Core` 核心底座与十二篇基础技术文档始终采用 [MIT 协议](./LICENSE)永久免费商用，个人和企业都可以自由修改、闭源二次开发与私有化部署，全部直接开源依赖的许可证清单也已透明披露在 [THIRD_PARTY_NOTICES.md](./THIRD_PARTY_NOTICES.md) 中。

<p align="center">
  <img src="https://bootfather.com/media/readme/open-core-ecosystem-zh" width="100%" alt="BootFather Open-Core 模块化生态架构图，展示 MIT 开源核心底座、五个可开关可移除的扩展插件以及基于零分叉底座构建的行业项目模板" />
</p>

为了支撑开源底座长期高频迭代，团队在底座之上基于零分叉继承模式，按不同业务场景裁剪装配出了二十套开箱即用的垂直行业商业与实战项目模板，并统一聚合在 [bootfather.com/templates](https://bootfather.com/templates?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=footer-templates) 平台。每一套模板均提供免登录独立在线交互演示站、无加密完整源码、双数据库验证、四端响应式适配、专属生产运维手册以及配套的 AI 辅助二次开发提示词，企业客户还可以在 [bootfather.com/enterprise](https://bootfather.com/enterprise?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=footer-enterprise) 与[正版授权核验中心](https://bootfather.com/pricing/verify?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=footer-verify)获取正式商用授权与合规支持。

| 序号 | 官方无加密行业与实战项目模板 | 底座装配与裁剪策略 | 核心业务闭环亮点 | 演示与详情 |
| :-: | :--- | :--- | :--- | :---: |
| 1 | 企业级 AI 智能客服与权限感知 RAG 工单系统 | 多租户旗舰内核搭配审批工作流插件 | 坐席三栏协同、免登录嵌入式客服组件、敏感信息脱敏与大额退款人工审批 | [在线演示](https://demo.bootfather.com/t/ai-customer-service-rag/) · [详情](https://bootfather.com/templates/ai-customer-service-rag?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-1) |
| 2 | 全栈 AI SaaS 订阅计费与多租户变现模板 | 多租户旗舰内核搭配统一支付插件 | 团队空间隔离、订阅套餐与积分钱包、AI 工作台实时计量以及微信支付宝回调幂等 | [在线演示](https://demo.bootfather.com/t/ai-saas-billing-multitenant/) · [详情](https://bootfather.com/templates/ai-saas-billing-multitenant?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-2) |
| 3 | 企业安全问数 ChatBI 与经营分析驾驶舱 | 多租户旗舰内核搭配安全问数插件 | 自然语言转只读 SQL、语法树越权拦截、经营宽表可视化图表以及 FastExcel 导出 | [在线演示](https://demo.bootfather.com/t/chatbi-executive-cockpit/) · [详情](https://bootfather.com/templates/chatbi-executive-cockpit?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-3) |
| 4 | 企业知识中台与合规审批工作流系统 | 多租户旗舰内核搭配审批流与单点登录插件 | 企业制度四级隔离、AI 合规预审与风险标红、断点审批工作流、职责分离校验与国密印章 | [在线演示](https://demo.bootfather.com/t/enterprise-knowledge-approval/) · [详情](https://bootfather.com/templates/enterprise-knowledge-approval?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-4) |
| 5 | 多渠道微信支付宝与 Stripe 商业收银对账系统 | 彻底移除 AI 模块的纯净金融内核搭配支付插件 | 零大模型依赖轻量底座、国密 SM4 商户私钥托管、防重放签名校验、自动对账与退款复核 | [在线演示](https://demo.bootfather.com/t/unified-payment-reconciliation/) · [详情](https://bootfather.com/templates/unified-payment-reconciliation?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-5) |
| 6 | AI 智能文档问答与笔记助手实战模板 | 精简单租户内核，支持随时切换为多租户 | 双栏 Markdown 实时向量化、文档知识库管理、引用溯源问答以及一键五题自测 | [在线演示](https://demo.bootfather.com/t/ai-doc-qa-notes-starter/) · [详情](https://bootfather.com/templates/ai-doc-qa-notes-starter?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-6) |
| 7 | AI 动态表单与智能工单流转实战模板 | 轻量单租户内核搭配低代码与代码生成模块 | 自然语言一键生成表单 Schema、免登录公开填报门户、AI 智能分诊与工单流转 | [在线演示](https://demo.bootfather.com/t/ai-dynamic-form-ticket-starter/) · [详情](https://bootfather.com/templates/ai-dynamic-form-ticket-starter?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-7) |
| 8 | 校园科研文献检索与智能助教参考模板 | 轻量单租户内核搭配课题组权限隔离 | 课题组文献数据库级隔离、苏格拉底启发与精读双模式助教、难点热力图与多文献对比 | [在线演示](https://demo.bootfather.com/t/campus-research-rag-assistant/) · [详情](https://bootfather.com/templates/campus-research-rag-assistant?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-8) |
| 9 | 企业级 AI Agent 评测与坏例归因平台（EvalOps） | 多租户旗舰内核搭配 ChatBI AST 与 AI Bridge 插件 | 过程+结果双层评测、AST SQL 执行结果比对、内网离线 JSONL 导入、版本回归 Diff 与固定评测 Skill | [在线演示](https://demo.bootfather.com/t/ai-agent-eval-studio/) · [详情](https://bootfather.com/templates/ai-agent-eval-studio?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-9) |
| 10 | 新零售品牌电商商城与 AI 导购分销平台 | 多租户旗舰内核搭配统一支付插件（消费级前台与商家后台双端） | 暖砂瓷白品牌商城前台与手机五栏导航、并发下单防超卖、微信支付宝收银、售后退款自动回库、隐私脱敏 AI 导购以及商家经营驾驶舱 | [在线演示](https://demo.bootfather.com/t/ai-commerce-storefront/) · [详情](https://bootfather.com/templates/ai-commerce-storefront?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-10) |
| 11 | AI 知识付费专栏网校与伴学题库平台 | 多租户旗舰内核搭配统一支付插件（学员书院与教务后台双端） | 温润宣纸数字书院与手机五栏导航、后端防抓包付费墙、宽幅沉浸阅读与隐私脱敏 AI 伴学、自动判分错题本、高清结业证书以及 AI 章节一键出题 | [在线演示](https://demo.bootfather.com/t/ai-knowledge-academy/) · [详情](https://bootfather.com/templates/ai-knowledge-academy?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-11) |
| 12 | 连锁门店本地生活预约、排班与扫码核销平台 | 多租户旗舰内核搭配统一支付插件（顾客预约与门店核销双端） | 海岸美学预约前台与手机五栏导航、分布式锁防撞单与安全改期、会员次卡自动扣减与退还、高清电子票券、八位码扫码核销以及 AI 闲时坪效诊断 | [在线演示](https://demo.bootfather.com/t/local-service-booking-hub/) · [详情](https://bootfather.com/templates/local-service-booking-hub?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-12) |
| 13 | 智能 B2B CRM 客户公海、商机漏斗与 AI 销售助手 | 多租户旗舰内核（现代浅色生产力工作台架构） | 清爽浅色销售工作台、客户公海查重与并发防撞抢单、五阶段商机看板、客户全景跟进抽屉、全局快捷键搜索、分期回款对账以及自动隐藏隐私的 AI 销售助手 | [在线演示](https://demo.bootfather.com/t/ai-crm-sales-pipeline/) · [详情](https://bootfather.com/templates/ai-crm-sales-pipeline?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-13) |
| 14 | 智慧社区医疗慢病随访、挂号问诊与 AI 健康助手 | 多租户旗舰内核（支持按需切换单租户，患者与医生双端） | 柔和护眼的适老健康门户、名医七日分时段防撞挂号、血压血糖双轴趋势图与高风险自动预警、医生主动随访处置、每日用药打卡以及合规 AI 健康科普 | [在线演示](https://demo.bootfather.com/t/smart-health-clinic-ai/) · [详情](https://bootfather.com/templates/smart-health-clinic-ai?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-14) |
| 15 | 智慧餐饮扫码点餐、桌台排队与后厨 KDS 协同系统 | 多租户旗舰内核搭配统一支付插件（食客点餐、后厨大屏与门店三态） | 高食欲棚拍扫码点餐与多规格核价、微信支付宝与会员储值收银、在线排号取号、深炭高对比后厨实时出餐大屏超时提醒以及 AI 聚餐配菜助手 | [在线演示](https://demo.bootfather.com/t/smart-dining-order-pos/) · [详情](https://bootfather.com/templates/smart-dining-order-pos?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-15) |
| 16 | 智能招聘求职、AI 简历诊断与企业 ATS 人才库系统 | 多租户旗舰内核（求职前台与企业 HR 招聘看板双端） | 极简高信任度招聘门户、五维人岗匹配雷达实时测算、隐私脱敏 AI 简历逐段诊断与模拟面试官、企业 HR 四列招聘管道看板以及候选人名册导出 | [在线演示](https://demo.bootfather.com/t/ai-talent-recruit-portal/) · [详情](https://bootfather.com/templates/ai-talent-recruit-portal?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-16) |
| 17 | 轻量进销存 ERP、多仓 WMS 与 AI 补货预测系统 | 多租户旗舰内核（现代精工供应链工作台架构） | 清爽精工多仓库存水位驾驶舱、并发锁严格防止负库存与无死锁跨仓调拨、实盘盈亏校准、往来应收应付核销以及自动保护隐私的 AI 智能补货预测 | [在线演示](https://demo.bootfather.com/t/smart-erp-inventory-wms/) · [详情](https://bootfather.com/templates/smart-erp-inventory-wms?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-17) |
| 18 | 垂直内容社区、问答圈子与付费专栏星球平台 | 多租户旗舰内核搭配统一支付插件（社区前台与合规审核后台双端） | 舒展三栏创作者信息流与居中发帖导航、后端防抓包 220 字试读付费墙、双层敏感词防绕过审核、微信支付宝收银以及 AI 长文精华摘要 | [在线演示](https://demo.bootfather.com/t/creator-community-circle/) · [详情](https://bootfather.com/templates/creator-community-circle?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-18) |
| 19 | 企业级多端官网 CMS、产品展厅与 AI 售前获客门户 | 多租户旗舰内核（中英双语企业官网与零代码后台双端） | 零代码实时编辑首页标题、搜索关键词与双语动态、工业级产品参数展厅、全天候自动隐藏隐私的 AI 售前顾问以及按意向自动评级的商机线索池 | [在线演示](https://demo.bootfather.com/t/corporate-cms-ai-leadgen/) · [详情](https://bootfather.com/templates/corporate-cms-ai-leadgen?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-19) |
| 20 | 乡村振兴农产品防篡改溯源、助农商城与产销大数据平台 | 精简单租户内核（支持一键切换多租户）搭配统一支付插件 | 原产地田园风格助农商城、国家标准国密 SM3 防篡改链式溯源与高清防伪护照生成、产销可视化大数据驾驶舱以及 AI 农技与滞销帮扶卖点助手 | [在线演示](https://demo.bootfather.com/t/agri-trace-rural-commerce/) · [详情](https://bootfather.com/templates/agri-trace-rural-commerce?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-20) |

## 常见问题

在开源社区与企业技术交流中，开发者围绕商用许可边界、技术栈选型、数据库兼容与私有化部署提出过不少高频问题，下面为你逐一解答。

<details>
<summary><b>1. BootFather 开源底座真的可以免费用于商业项目吗？收费边界在哪里？</b></summary>

完全可以。本仓库中的全部十五个核心与参考插件模块、Vue 3.5 前端管理台以及十二篇官方使用文档均采用 MIT 协议永久开源，个人和企业都可以免费商用、闭源二次开发以及私有化部署。商业收费部分仅围绕基于底座扩展出来的二十套垂直行业无加密完整源码模板、生产运维避坑手册、信创合规增强插件以及企业正式商用授权服务展开，开源底座本身没有任何功能阉割或隐藏限制。
</details>

<details>
<summary><b>2. 为什么选择 JDK 21 与 Spring Boot 4.2 作为主力技术栈？</b></summary>

Spring Boot 3.5 的免费社区安全维护周期已经在 2026 年结束，面向未来数年的企业新项目更适合直接基于 JDK 21 LTS 与 Spring Boot 4 起步。开启 JDK 21 虚拟线程之后，大模型流式输出、知识库向量检索以及多步骤 MCP 工具调用这类高 I/O 等待场景能够以极低内存开销承接高并发流量，本仓库也内置了两百并发虚拟线程压力测试用例来持续守护运行稳定性。
</details>

<details>
<summary><b>3. 团队生产环境只有 MySQL 8，没有部署 PostgreSQL 或独立向量数据库，能使用企业 RAG 知识库吗？</b></summary>

可以顺利使用。BootFather 内置了自动方言向量路由机制，当项目连接 PostgreSQL 17 时会自动启用原生 `pgvector` HNSW 向量索引，而当项目运行在 MySQL 8、达梦 DM8 或人大金仓数据库上时，系统会自动切换为零额外运维成本的内置余弦向量检索引擎，并且同样享有在数据库查询阶段就预先生效的租户、部门和角色权限严格隔离。
</details>

<details>
<summary><b>4. 底座会不会偷偷向外部服务器上传业务数据？纯内网离线环境可以部署吗？</b></summary>

绝对不会。默认关闭一切遥测是 BootFather 的架构红线之一，并由自动化检查脚本长期守护，系统产生的所有对话记录、知识库切片溯源和工具调用审计日志都只保存在企业自己的数据库中。结合内网私有部署的 Ollama 或 vLLM 模型服务，以及仓库提供的达梦 DM8 与人大金仓脚本，整个平台可以在纯物理隔离的内网环境中稳定运行。
</details>

<details>
<summary><b>5. 公司之前已经搭建了 Dify 或 RAGFlow，引入 BootFather 需要推倒重来吗？</b></summary>

不需要推倒重来。你只需启用内置的 `bootfather-module-ai-bridge` 外部编排桥接插件，就可以把团队现有的 Dify 工作流、RAGFlow 知识库或阿里云百炼智能体统一接入 BootFather 管理控制台，让既有 AI 资产立刻获得企业级角色权限管控、多租户隔离、敏感数据脱敏以及部门 Token 费用统计能力。
</details>

## 作者与开源生态矩阵

如果你在使用过程中希望深入交流架构设计，或者正在寻找更多配套的开源工具与实战学习资源，也欢迎了解我们的研发团队与其他开源项目。BootFather 由程序员鱼皮与上海鱼鸢网络技术有限公司团队原创维护，团队长期深耕编程学习社区、AI 编程工具以及企业级开源基础设施。

| 项目与平台 | 核心定位与特色 | 访问入口 |
| :--- | :--- | :--- |
| BootFather | AI 时代企业级开源 Java 快速开发平台与项目模板市场 | [官方网站](https://bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=ecosystem) · [在线演示](https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=ecosystem-demo) |
| 鱼皮 AI 导航（`ai-guide`） | 累计获得超过两万三千颗 Star 的开源 AI 资源大全、大模型实战玩法与 Vibe Coding 零基础教程 | [GitHub](https://github.com/liyupi/ai-guide) · [ai.codefather.cn](https://ai.codefather.cn) |
| 编程导航（`codefather`） | 程序员一站式编程学习路线、企业级实战项目教程与开发者交流社区 | [GitHub](https://github.com/liyupi/codefather) · [codefather.cn](https://www.codefather.cn) |
| 面试鸭（`mianshiya`） | 收录上万道企业高频面试真题与 AI 模拟面试体验的刷题求职平台 | [GitHub](https://github.com/liyupi/mianshiya) · [mianshiya.com](https://www.mianshiya.com) |
| VibeFather | 汇聚数百套原创 Vibe Coding 网站模板、Agent Skill 与远程 MCP 服务的开发者平台 | [GitHub](https://github.com/liyupi/vibefather) · [vibefather.ai](https://vibefather.ai) |

我们欢迎每一位开发者阅读[贡献指南](./CONTRIBUTING.md)与[安全响应策略](./SECURITY.md)并参与开源共建。如果 BootFather 帮助你的团队节省了数周的企业级 AI 底座研发时间，欢迎点亮右上角的一颗 Star 支持开源生态持续演进。
