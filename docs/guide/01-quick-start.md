---
title: 5 分钟快速启动 BootFather - Java 21、Spring Boot 4 与 MySQL/PostgreSQL 本地部署指南
description: BootFather 本地 5 分钟快速启动指南，详解 Java 21 环境检查、Docker Compose 启动 MySQL 8.0 或 PostgreSQL pgvector 数据库与 Redis、运行 Spring Boot 4 后端及 Vue 3 Vite 管理台。
keywords:
  - BootFather 快速启动
  - Spring Boot 4 快速启动
  - Java 21 脚手架安装
  - Docker Compose MySQL 8
  - PostgreSQL pgvector
  - Vue 3 Vite 启动
  - 开源 AI 框架本地部署
slug: /docs/guide/quick-start
canonical: https://bootfather.com/docs/guide/quick-start
---

# 零基础 5 分钟跑通指南

[← 返回文档总览](./00-index.md) · [下一篇：首次登录 10 分钟上手导览 →](./02-first-tour.md)

在了解完 BootFather 的整体功能版图之后，现在让我们把这套基于 Java 21、Spring Boot 4、Spring AI 与 Vue 3.5 的 MIT 开源企业级 AI 快速开发框架在本地电脑上运行起来。许多开发者在初次部署 Java 与 Vue 前后端分离项目时，往往会被缺失初始化 SQL 脚本、本地数据库端口冲突或尚未申请大模型 API Key 等问题拦在门外。BootFather 通过预置 MySQL 8.0 与 PostgreSQL（`pgvector`）双方案的 Docker Compose 编排文件、Flyway 自动迁移数据表以及内置离线演示模型，将首次启动全栈服务的流程精简到了三条核心命令；在正常网络环境下，你大约五分钟即可完成数据库、Spring Boot 4 后端与 Vue 3 Vite 管理台的本地部署。

接下来的所有命令，你都可以在 macOS 终端、Windows PowerShell 或 Git Bash 中进入 BootFather 代码根目录后依次执行。当前后端服务均顺利运行之后，你只需要在浏览器中打开 `http://localhost:5173`，即可访问管理台登录界面，并在无需配置任何大模型 API Key 的情况下体验全部基础能力。

---

## 一、环境前置检查

在正式启动服务之前，你需要先打开终端依次执行以下四条命令，确认本机已经安装了达标的基础运行环境。

```bash
java -version           # 需要 JDK 21 LTS（例如 21.0.x）
mvn -version            # 需要 Maven 3.9 及以上版本
docker compose version  # 需要支持 docker compose 的 Docker Desktop 或 Docker Engine
node -v && pnpm -v      # 需要 Node.js 20 及以上（推荐 Node 22）与 pnpm 9 及以上
```

如果终端提示某项命令不存在或版本偏低，你可以参考下表的版本基线与安装建议完成环境补齐。

| 软件名称 | 最低版本 | 推荐版本 | 安装说明与用途 |
| :--- | :---: | :---: | :--- |
| JDK | 21 | 21 LTS（如 Amazon Corretto 21） | 必须使用 JDK 21，因为 BootFather 默认启用了 JDK 21 虚拟线程特性 |
| Maven | 3.9+ | 3.9.x | 你可以从 Apache Maven 官网下载安装，macOS 用户也可以执行 `brew install maven` |
| Docker | Engine 24+ | Docker Desktop 最新版 | 用于快速启动 MySQL、PostgreSQL 与 Redis 容器，免去手动安装和初始化中间件的麻烦 |
| Node.js | 20+ | 22 LTS | 运行前端管理台 `ui-admin` 所需的 JavaScript 运行时 |
| pnpm | 9+ | 9+ | 完成 Node.js 安装之后，你可以直接执行 `npm install -g pnpm` 完成安装 |

如果你暂时不打算在本机安装 Docker 或启动 Redis，BootFather 也支持直接连接你本机已有的 MySQL 或 PostgreSQL，并在关闭 Redis 后以单机内存模式启动，具体操作方式可以参考本文末尾的常见问题解答。

---

## 二、端口规划说明

很多开发者的电脑上原本就已经安装了本地 MySQL（默认端口 `3306`）、PostgreSQL（默认端口 `5432`）或 Redis（默认端口 `6379`）。为了避免容器启动时与本机原有软件发生端口冲突，BootFather 的 Docker 编排模板特意在默认端口号前增加了一位数字 `1`，让新旧环境能够和平共存。

下表整理了整套平台涉及的五个服务端口、对应环境变量及默认凭据，方便你在启动和排查时随时对照。

| 服务名称 | 默认端口 | 对应环境变量 | 默认账号、密码与数据库名称 | 服务用途 |
| :--- | :---: | :--- | :--- | :--- |
| 前端管理台（`ui-admin`） | `5173` | 无 | 无 | 浏览器中的管理台交互界面，开发服务器会自动将 `/api` 请求代理转发至后端 `8080` 端口 |
| 后端服务（`bootfather-server`） | `8080` | `SERVER_PORT` | 无 | 承载全部业务接口、OpenAPI 接口文档以及 AI 治理网关 |
| Docker MySQL 8.0 | `13306` | `BF_MYSQL_PORT` | 账号 `root`、密码 `bootfather123`、数据库名称 `bootfather` | 平台默认主力关系型数据库 |
| Docker PostgreSQL 17（`pgvector`） | `15432` | `BF_PG_PORT` | 账号 `bootfather`、密码 `bootfather123`、数据库名称 `bootfather` | 内置向量扩展的关系型数据库，适合大规模 RAG 检索 |
| Docker Redis 7 | `16379` | `BF_REDIS_PORT` | 密码 `bootfather123` | 用于分布式锁、登录会话缓存以及等保防暴力破解锁定计数 |

---

## 三、三步启动全站服务

确认基础环境与端口规划无误后，我们现在开始正式启动整套系统。首先，你需要在代码根目录复制一份本地环境变量模板文件，这一步无需填写任何大模型 API Key。

```bash
cp .env.example .env
```

如果你使用的是 Windows PowerShell，可以改用 `Copy-Item .env.example .env` 来完成文件复制。环境变量文件准备妥当后，你可以依次完成以下三个步骤。

### 第 1 步：启动数据库与 Redis

你可以根据自己在上一篇中确定的数据库选型，在方案 A 与方案 B 中任选其一执行即可。

如果你希望采用最省心的默认配置，可以选择方案 A 启动 MySQL 8.0 与 Redis 7。

```bash
# 启动 MySQL 8.0（端口 13306）与 Redis 7（端口 16379）
docker compose -f deploy/docker-compose.mysql.yml up -d
```

命令执行完成后，你等待大约 10 至 15 秒，然后执行 `docker ps` 查看容器状态。当 `bootfather-mysql` 和 `bootfather-redis-mysql` 两个容器的状态都显示为 `healthy` 时，基础设施便已准备就绪。

如果你计划深度使用大规模 RAG 知识库并需要原生向量索引加速，可以选择方案 B 启动内置 `pgvector` 的 PostgreSQL 17 与 Redis 7。

```bash
# 启动内置 pgvector 的 PostgreSQL 17（端口 15432）与 Redis 7（端口 16379）
docker compose -f deploy/docker-compose.pg.yml up -d
```

你同样等待大约 10 秒后，执行 `docker ps` 确认 `bootfather-pgvector` 和 `bootfather-redis-pg` 两个容器的状态均为 `healthy`，随后即可进入下一步。

### 第 2 步：启动后端服务

数据库与缓存容器就绪之后，你需要根据第 1 步选择的数据库类型，运行对应的 Maven 命令启动后端服务。

如果你在第 1 步选择了方案 A（MySQL 8.0），可以直接运行以下命令。

```bash
# 默认激活 mysql 配置，系统会自动创建 50 张数据表并初始化演示账号与示例数据
mvn -pl bootfather-server spring-boot:run
```

如果你在第 1 步选择了方案 B（PostgreSQL 17 搭配 `pgvector`），则需要在启动命令中显式指定 `pg` 配置。

```bash
# 显式指定 pg 配置，系统会自动启用 vector 扩展并创建 HNSW 向量索引
mvn -pl bootfather-server spring-boot:run -Dspring-boot.run.profiles=pg
```

当后端控制台最终打印出 `Started BootFatherServerApplication in x.xxx seconds` 且没有出现红色异常堆栈时，后端服务就已经顺利启动了。在启动过程中，Flyway 已经自动执行完毕 `V1` 到 `V8` 的全部数据表迁移与初始数据导入脚本，你无需手动执行任何 SQL 文件。

### 第 3 步：启动前端管理台

你需要保持运行后端服务的终端窗口处于开启状态，然后新打开一个终端窗口并进入 `ui-admin` 目录，依次执行依赖安装与开发服务器启动命令。

```bash
cd ui-admin
pnpm install
pnpm dev
```

当终端输出 `Local: http://localhost:5173/` 时，前端管理台就已经启动完成了。

---

## 四、服务启动后的三项核验

前后端服务全部启动后，你可以打开浏览器依次访问以下三个网址。如果三个页面都能正常响应，说明你的本地运行环境已经完全就绪。

| 序号 | 核验网址 | 正常响应内容 | 核验目的 |
| :---: | :--- | :--- | :--- |
| 1 | `http://localhost:5173` | 页面展示完整的 BootFather 登录界面，下方提供三个「内置演示账号」一键填充卡片 | 验证前端管理台正常运行并进入日常操作主入口 |
| 2 | `http://localhost:8080/api/v1/public/meta` | 返回 JSON 格式元数据，其中 `code` 字段为 `"0"`，包含当前数据库类型（`MYSQL` 或 `POSTGRESQL`）与 `telemetryEnabled: false` 字段 | 验证后端服务连通正常，并确认当前连接的是预期数据库 |
| 3 | `http://localhost:8080/scalar` | 打开交互式 OpenAPI 3.1 接口文档页面（系统同时也保留了经典版地址 `http://localhost:8080/swagger-ui.html`） | 验证接口文档生成正常，方便后续前后端联调与在线调试接口 |

如果你还需要将本服务接入监控系统进行存活探测，你可以访问健康检查端点 `http://localhost:8080/actuator/health`，服务正常时会返回 `{"status":"UP"}`。

---

## 五、核心启动配置项说明

在本地开发过程中，如果你需要调整端口或更改数据库连接信息，优先推荐修改根目录下的 `.env` 文件，也可以直接编辑 `bootfather-server/src/main/resources/application.yml`。数据库专用的连接参数则分别存放在同目录的 `application-mysql.yml` 与 `application-pg.yml` 文件中。

| YAML 配置键 | 对应环境变量 | 默认值 | 配置说明 |
| :--- | :--- | :--- | :--- |
| `server.port` | `SERVER_PORT` | `8080` | 后端服务的 HTTP 监听端口，如果该端口被其他进程占用，你可以修改此处 |
| `spring.profiles.default` | `SPRING_PROFILES_ACTIVE` | `mysql` | 默认激活的数据库配置，设置为 `pg` 即可切换到 PostgreSQL |
| `spring.datasource.url`（MySQL） | `BF_MYSQL_HOST` / `BF_MYSQL_PORT` / `BF_DB_NAME` | `127.0.0.1:13306/bootfather` | MySQL 数据库的主机地址、端口与数据库名称 |
| `spring.datasource.url`（PostgreSQL） | `BF_PG_HOST` / `BF_PG_PORT` / `BF_DB_NAME` | `127.0.0.1:15432/bootfather` | PostgreSQL 数据库的主机地址、端口与数据库名称 |
| `spring.datasource.password` | `BF_DB_PASSWORD` | `bootfather123` | 数据库登录密码；MySQL 默认用户名为 `root`，PostgreSQL 默认用户名为 `bootfather` |
| `bootfather.redis.enabled` | `BF_REDIS_ENABLED` | `true` | Redis 开关；将其设为 `false` 后，系统无需 Redis 即可单机启动，并自动降级为本地内存缓存与本地锁 |
| `bootfather.redis.address` | `BF_REDIS_HOST` / `BF_REDIS_PORT` | `127.0.0.1:16379` | Redis 的主机地址与端口，默认连接密码由 `BF_REDIS_PASSWORD=bootfather123` 指定 |
| `ui-admin/vite.config.ts` | `VITE_API_PROXY_TARGET` | `http://127.0.0.1:8080` | 前端开发代理目标地址；如果你将后端端口改为了 `9090` 等自定义端口，在启动前端前需要同步配置该环境变量 |

---

## 六、常见问题解答

### 不使用 Redis 能否运行 Spring Boot 4 后端服务并连接本机已有 MySQL

如果你不想安装 Redis，只想连接本机已有的 MySQL 实例快速启动系统，可以在启动后端命令中附加 `-DBF_REDIS_ENABLED=false`，或者在 `application.yml` 中将 `bootfather.redis.enabled` 修改为 `false`。随后，你将 `application-mysql.yml` 中的连接端口、用户名与密码修改为本机 MySQL 的实际参数，后端服务就会自动切换为本地内存缓存与本地锁模式，无需 Redis 也能正常启动。

### 首次运行 Maven 启动后端时提示找不到 `bootfather-core-*` 内部模块怎么办

当本机 Maven 仓库中尚未安装 BootFather 的内部子模块时，直接运行 `bootfather-server` 会触发依赖解析失败。你只需要先在代码根目录执行一次跳过测试的本地安装命令，然后再启动后端服务即可。

```bash
mvn install -DskipTests
mvn -pl bootfather-server spring-boot:run
```

### Docker Compose 拉取 `mysql:8.0` 或 `pgvector/pgvector:pg17` 镜像超时怎么解决

这通常是由于本地网络访问海外镜像源不稳定导致的。你可以为 Docker Desktop 配置国内镜像加速地址，具体的加速源配置与排障步骤请参考 [第 11 篇：新手高频报错与排查急救手册](./11-faq.md) 中的镜像拉取相关章节。

### 如何清空 Docker 演示数据库数据卷并重置 Flyway 初始数据

如果你在体验过程中修改了较多数据，希望将本地演示数据库恢复到刚初始化时的干净状态，可以在代码根目录执行以下命令，删除对应的容器与持久化数据卷后再重新启动。当你再次启动后端服务时，Flyway 会自动重新创建全部 50 张数据表并导入初始演示数据。

```bash
docker compose -f deploy/docker-compose.mysql.yml down -v
docker compose -f deploy/docker-compose.mysql.yml up -d
```

如果你使用的是 PostgreSQL 方案，你只需要将上述命令中的文件名 `docker-compose.mysql.yml` 替换为 `docker-compose.pg.yml` 即可。

---

至此，你已经在本地电脑上顺利完成了数据库、后端服务与前端管理台的启动和核验。接下来，你可以继续阅读 [第 02 篇：首次登录 10 分钟上手导览](./02-first-tour.md)，我们将通过登录页内置的三个不同权限级别的演示账号，带你亲手体验动态菜单裁剪、行级数据隔离以及无需 API Key 即可运行的 AI 核心功能。
