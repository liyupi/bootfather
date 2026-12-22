---
title: "生产部署、Nginx SSE 配置与国产信创指南 - 达梦 DM8、人大金仓 KingbaseES 与上线安全清单"
description: "BootFather 生产部署与国产信创官方指南：提供 Spring Boot 4 后端与 Vue 3 前端标准构建命令、Nginx 零缓冲 SSE 流式对话反向代理配置、等保上线前六项安全自检清单，以及达梦 DM8 与人大金仓 KingbaseES 国产数据库完整初始化步骤。"
keywords:
  - Spring Boot Vue 3 生产部署
  - Nginx SSE 流式对话配置
  - 达梦 DM8 数据库部署
  - 人大金仓 KingbaseES 适配
  - 国产信创 Java 脚手架
  - 等保上线安全自检
slug: /docs/guide/production-deploy
canonical: https://bootfather.com/docs/guide/production-deploy
---

# 生产部署与上线前安全自检清单

> [← 上一篇：5 大业务插件使用与一键关闭指南](./09-plugins-guide.md) | [文档总览](./00-index.md) | [下一篇：新手高频报错与排查急救手册 →](./11-faq.md)

在上一篇中，你已经完成了 5 大可插拔业务插件的体验与按需裁剪，至此全套核心功能均已在本地验证完毕。当项目准备离开本地开发环境并正式上线时，运维与安全细节往往会成为最容易出现疏漏的环节，例如前端子页面刷新返回 404 错误、AI 流式对话因代理层缓冲而无法逐字输出、遗漏替换默认密钥与演示账号引发安全风险，或者在国产信创环境中不熟悉达梦与人大金仓数据库的初始化流程。

BootFather 采用标准的 Spring Boot 4（JDK 21）可执行 JAR 与 Vue 3 静态产物前后端分离部署架构，原生支持 MySQL 8 与 PostgreSQL 17，并内置达梦 DM8 与人大金仓 KingbaseES 国产信创数据库方言及全量初始化脚本。本篇为你系统梳理了可直接复用的生产构建命令、Nginx 零缓冲 SSE 流式对话反向代理模板、上线前必须逐项确认的等保安全核查清单，以及达梦 DM8 与人大金仓 KingbaseES 的完整部署步骤。你可以在本地开发机或持续集成服务器上完成编译与构建，再将后端可执行 JAR 包与前端 `dist/` 静态产物部署至生产服务器。

---

## 一、三步完成标准生产构建与部署

标准生产环境部署依次包含后端可执行包构建与启动、前端静态产物打包以及 Nginx 反向代理配置三个步骤，你可以按照下面顺序稳步推进。

### 1. 打包并启动后端可执行 JAR（JDK 21）

你先在代码仓库根目录执行 Maven 编译打包命令。如果希望在打包阶段同步运行全部单元测试以做最终回归验证，你可以去掉命令末尾的 `-DskipTests` 参数：

```bash
# 完整编译并打包后端应用（如需同步运行单元测试，请去掉 -DskipTests）
mvn clean package -DskipTests
```

打包完成后，可执行成品会输出至 `bootfather-server/target/bootfather-server-1.2.0.jar`。你可以将该 JAR 文件上传到生产服务器，并在同一目录下单独准备一份外部 `application-prod.yml` 文件，专门存放生产数据库连接与安全密钥，避免将敏感配置打包进 JAR 文件内部。随后你可以执行以下命令启动后端服务；如果生产环境采用 PostgreSQL 数据库，你只需将参数中的 `mysql` 替换为 `pg`：

```bash
# 使用 MySQL 生产数据库启动（若使用 PostgreSQL，请将 mysql 替换为 pg）
java -Xms512m -Xmx1024m -jar bootfather-server-1.2.0.jar \
  --spring.profiles.active=mysql,prod
```

在生产环境中，我们建议你使用 `systemd` 服务单元或 Docker 容器守护进程托管 Java 应用，从而避免断开 SSH 终端会话后后端服务意外终止。

### 2. 构建前端静态资源（`ui-admin/dist/`）

后端打包完成后，你进入 `ui-admin` 目录，按锁文件安装依赖并执行严格的 TypeScript 类型检查与生产构建命令：

```bash
cd ui-admin
pnpm install --frozen-lockfile
pnpm typecheck && pnpm build
```

构建完成后，全部静态资源都会生成在 `ui-admin/dist/` 目录中。你需要将整个 `dist/` 目录中的内容上传至生产服务器的 Nginx 静态站点目录（例如 `/var/www/bootfather-admin`）。

### 3. 配置 Nginx 反向代理与 SSE 流式转发

前端静态产物上传完毕后，你需要配置 Nginx 作为统一入口，同时兼顾 Vue 3 单页应用路由回退、后端接口反向代理以及 Spring AI 流式对话（Server-Sent Events，简称 SSE）的零缓冲转发。针对 `/api/v1/ai/chat/stream` 流式接口，Nginx 必须同时配置 `proxy_http_version 1.1;`、清空 `Connection` 请求头并显式关闭 `proxy_buffering` 与 `proxy_cache`，同时将 `proxy_read_timeout` 延长至 `300s`，服务端推送的每一个 Token 分片才能零延迟逐字抵达浏览器。你可以将下方模板保存为 `/etc/nginx/conf.d/bootfather.conf`，并将其中的 `admin.yourcompany.com` 替换为你的正式域名，再配合企业证书开启 HTTPS 访问：

```nginx
server {
    listen 80;
    server_name admin.yourcompany.com;
    # 生产环境建议配置 SSL 证书，并将 80 端口请求强制 301 重定向至 443 HTTPS

    root /var/www/bootfather-admin;
    index index.html;

    # 1. 前端 SPA 路由回退（解决刷新子页面出现 404 的核心配置）
    location / {
        try_files $uri $uri/ /index.html;
    }

    # 2. AI 流式对话 SSE 专用代理（必须关闭缓冲，避免打字机流式输出被阻塞后整段弹出）
    location /api/v1/ai/chat/stream {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Connection "";
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_buffering off;
        proxy_cache off;
        chunked_transfer_encoding on;
        proxy_read_timeout 300s;
    }

    # 3. 其余后端业务接口反向代理
    location /api/ {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        client_max_body_size 50m;
        proxy_read_timeout 120s;
    }

    # 4. 生产环境禁止公网访问 Swagger、Scalar 与 OpenAPI 文档（双重防护）
    location ~ ^/(scalar|swagger-ui|v3/api-docs) {
        return 404;
    }
}
```

配置文件保存后，你在服务器上执行 `sudo nginx -t && sudo nginx -s reload` 检查配置语法并重载 Nginx，前端页面与后端接口就会正式连通。

完成应用部署与反向代理配置后，系统在功能上已经能够正常访问。但在正式向业务用户开放之前，你务必逐项落实下方的安全加固清单，彻底消除默认凭据与开发配置带来的隐患。

---

## 二、上线前必须核验的安全自检清单

上线前请你参照等保三级基础安全基线，逐项核对以下六项生产安全检查（涵盖默认演示账号清理、国密 SM4 密钥轮换、数据库与支付回调密钥替换、公开接口文档关闭、Origin 跨域白名单以及零静默遥测确认），任何一项遗漏都可能给生产系统留下安全风险。

- [ ] 修改并停用全部内置演示账号

  你登录管理台并进入「系统管理 ➔ 用户管理」，立即将 `admin` 账号的密码修改为符合等保复杂度要求的高强度生产密码，同时停用或删除 `eng_lead` 与 `fin_staff` 两个内置演示账号。

- [ ] 替换国密 SM4 字段加密密钥

  系统默认的开发密钥 `0123456789abcdef0123456789abcdef` 绝对不可用于生产环境。你应当执行 `openssl rand -hex 16` 生成一把全新的 32 位十六进制随机密钥，并通过环境变量注入 `bootfather.security.field-sm4-key`。这把密钥在首次上线前确定后需要妥善离线备份，并且上线后不要随意更换。

- [ ] 替换默认数据库、Redis 与支付回调密钥

  你必须修改 `BF_DB_PASSWORD` 与 `BF_REDIS_PASSWORD` 环境变量，切勿保留开发默认的 `bootfather123` 密码。如果项目启用了统一支付中心插件，你还需要同步替换 `BF_PAY_WECHAT_WEBHOOK_SECRET`、`BF_PAY_ALIPAY_WEBHOOK_SECRET` 与 `BF_PAY_STRIPE_WEBHOOK_SECRET` 三个支付渠道的回调验签密钥。

- [ ] 关闭生产环境的公开 Swagger 与 Scalar 接口文档

  除了在 Nginx 中拦截文档路径之外，你还应当在 `application-prod.yml` 中显式关闭接口文档暴露，形成应用层与网关层的双重防护：

  ```yaml
  springdoc:
    api-docs:
      enabled: false
    swagger-ui:
      enabled: false
    scalar:
      enabled: false
  ```

- [ ] 配置正式前端域名的 `allowed-origins` 白名单

  你需要保持 `bootfather.security.enforce-origin-check` 为 `true`，并将正式上线的前端域名填入 `allowed-origins` 白名单中，否则系统会拦截来自未授权域名的写操作请求并返回 `403`：

  ```yaml
  bootfather:
    security:
      enforce-origin-check: true
      allowed-origins:
        - https://admin.yourcompany.com
  ```

- [ ] 核查多实例文件存储、AI 兜底演示模型与零遥测配置

  如果后端部署了 2 台及以上实例组成负载均衡集群，你务必将 `bootfather.storage.provider` 从 `local` 切换为 `s3`（对接 MinIO、阿里云 OSS 或腾讯云 COS），避免文件上传至某一台节点后其他节点无法读取。同时，请你前往「AI 治理中台 ➔ 模型网关与路由」停用 `offline-mock` 演示模型，避免生产环境在主模型波动时意外降级回复仿真文案；最后你需要确认 `bootfather.telemetry.enabled` 始终保持为 `false`，使系统维持默认零静默遥测状态。

### 生产环境 `application-prod.yml` 参考模板

你可以直接参考下方模板编写生产环境的外部配置文件 `application-prod.yml`，并通过环境变量安全注入所有密钥与对象存储凭据：

```yaml
springdoc:
  api-docs:
    enabled: false
  swagger-ui:
    enabled: false
  scalar:
    enabled: false

bootfather:
  telemetry:
    enabled: false
  security:
    max-login-failures: 5
    lock-duration-minutes: 15
    password-min-length: 8
    require-complex-password: true
    field-sm4-key: ${BF_SM4_KEY}
    enforce-origin-check: true
    allowed-origins:
      - https://admin.yourcompany.com
  storage:
    provider: s3
    s3-endpoint: ${BF_S3_ENDPOINT}
    s3-access-key: ${BF_S3_ACCESS_KEY}
    s3-secret-key: ${BF_S3_SECRET_KEY}
    s3-bucket: ${BF_S3_BUCKET}
```

如果你的部署目标是政企国产信创环境，而非标准的 MySQL 或 PostgreSQL 数据库，BootFather 同样已经为你内置了完备的国产数据库方言适配与初始化脚本。

---

## 三、国产信创数据库部署步骤（达梦 DM8 与人大金仓 KingbaseES）

面向政企国产信创交付场景，BootFather 内置了达梦 `DM8` 与人大金仓 `KingbaseES`（V8 与 V9）双国产数据库方言自动识别能力，并在代码仓库的 `docs/sql/` 目录中提供了与 MySQL 和 PostgreSQL 结构完全对齐的 50 张全量幂等初始化数据表脚本，支持安全重复执行；同时，当系统运行在国产信创数据库上时，权限感知 RAG 知识库会自动路由至零外部依赖的 `JDBC_COSINE` 检索引擎，无需额外部署向量扩展。此外，`bootfather-server/src/main/resources/` 目录中已经预置了 `application-dm8.yml` 与 `application-kingbase.yml` 两份配置模板，你可以直接复用或按生产环境覆盖。

### 1. 达梦 DM8 部署流程

你在达梦 DM8 环境中完成部署只需以下四个步骤。

1. 在创建达梦数据库实例时，你需要先与数据库管理员确认关键初始化参数：请启用 `LENGTH_IN_CHAR=1`（按字符计算列长度，避免中文字符被截断）和 `CASE_SENSITIVE=0`（不区分大小写，与底座的小写表名及列名保持对齐）。如果实例启用了严格保留字检查，你还需要在 `dm.ini` 中补充 `EXCLUDE_RESERVED_WORDS=COMMENT`。
2. 数据库实例就绪后，你打开达梦管理工具（DM Management Tool）或 `disql` 命令行工具，直接执行代码仓库中的全量初始化脚本 [`docs/sql/dm8/bootfather-dm8-init.sql`](../sql/dm8/bootfather-dm8-init.sql)。
3. 由于达梦官方 JDBC 驱动受商业许可条款限制、未直接打包在 MIT 开源发行包中，你需要在 `bootfather-server/pom.xml` 中引入企业私有 Maven 仓库中的达梦官方驱动依赖（例如 `com.dameng:DmJdbcDriver18`），或者在启动服务时通过 `-Dloader.path` 挂载驱动 JAR 文件。
4. 信创项目通常由数据库管理员审校并手动导入脚本，因此运行期需要关闭 Flyway 自动迁移。你可以直接复用或按需覆盖 `application-dm8.yml` 中的数据源配置，参考内容如下：

```yaml
spring:
  datasource:
    driver-class-name: dm.jdbc.driver.DmDriver
    url: jdbc:dm://${BF_DM8_HOST:127.0.0.1}:${BF_DM8_PORT:5236}/${BF_DM8_SCHEMA:BOOTFATHER}?schema=${BF_DM8_SCHEMA:BOOTFATHER}&zeroDateTimeBehavior=convertToNull&useUnicode=true&characterEncoding=utf-8
    username: ${BF_DM8_USER:SYSDBA}
    password: ${BF_DM8_PASSWORD}
  flyway:
    enabled: false
```

完成配置后，你执行 `java -jar bootfather-server-1.2.0.jar --spring.profiles.active=dm8,prod` 启动后端服务。系统会自动识别 `DM8` 数据库方言，并将权限感知 RAG 知识库自动路由至零外部依赖的 `JDBC_COSINE` 检索引擎，无需额外部署向量插件。

### 2. 人大金仓 KingbaseES V8 与 V9 部署流程

你在人大金仓环境中完成部署同样遵循清晰的四步流程。

1. 你先确认人大金仓数据库实例运行在默认的 PostgreSQL 兼容模式下，整个部署过程无需安装 `pgvector` 扩展。
2. 接着你使用 `ksql` 命令行客户端或 KStudio 图形化工具，执行代码仓库中的全量初始化脚本 [`docs/sql/kingbase/bootfather-kingbase-init.sql`](../sql/kingbase/bootfather-kingbase-init.sql)。
3. 随后你在 `bootfather-server/pom.xml` 中引入企业私有 Maven 仓库中的人大金仓官方 JDBC 驱动（例如 `com.kingbase8:kingbase8` 或企业内部坐标 `cn.com.kingbase:kingbase8`），或者在启动时通过外置驱动路径挂载。
4. 最后你直接复用或按实际环境覆盖 `application-kingbase.yml` 中的数据源配置并关闭 Flyway 自动迁移，参考内容如下：

```yaml
spring:
  datasource:
    driver-class-name: com.kingbase8.Driver
    url: jdbc:kingbase8://${BF_KINGBASE_HOST:127.0.0.1}:${BF_KINGBASE_PORT:54321}/${BF_DB_NAME:bootfather}?currentSchema=${BF_KINGBASE_SCHEMA:public}
    username: ${BF_KINGBASE_USER:system}
    password: ${BF_KINGBASE_PASSWORD}
  flyway:
    enabled: false
```

配置就绪后，你执行 `java -jar bootfather-server-1.2.0.jar --spring.profiles.active=kingbase,prod` 启动服务，系统会自动识别 `KINGBASE` 方言并完成初始化。

在系统上线初期，部分团队可能会遇到子路由刷新异常、流式对话响应卡顿、国密密钥轮换报错或国产信创向量检索配置等典型问题，下面我们为你整理了四项高频问题的排查与解答。

---

## 四、常见问题解答

### Vue 3 前端部署到 Nginx 后，刷新子页面出现 404 错误怎么解决？

这种现象通常是由于 Nginx 配置中缺少前端单页应用的路由回退规则所引起的。当你在 `/ai/chat` 等子路径下按 F5 刷新浏览器时，Nginx 会直接去磁盘寻找对应的物理文件而返回 404。你只需在 `location /` 配置块中加上 `try_files $uri $uri/ /index.html;` 并重载 Nginx，问题便会立即解决。

### Nginx 代理 Spring AI 流式对话（SSE）没有打字机效果、延迟整段弹出怎么办？

流式对话无法逐字输出，大多是因为反向代理层缓存了服务端返回的响应流。你需要检查 Nginx 反向代理配置，确认针对 `/api/v1/ai/chat/stream` 路径已经明确添加了 `proxy_buffering off;`、`proxy_cache off;` 与 `proxy_http_version 1.1;`。如果你的服务器前方还接入了 CDN 或 WAF，你也需要同步针对 SSE 流式路径关闭响应缓存与缓冲机制。

### 生产环境更换国密 SM4 密钥 `field-sm4-key` 后大模型 API 密钥全部报错如何恢复？

数据库中已存储的旧密文是使用原先的 SM4 密钥加密的；当你更换新的 `field-sm4-key` 并重启服务后，后端无法使用新密钥解密历史密文。此时你只需登录管理台，进入「AI 治理中台 ➔ 模型网关与路由」，依次编辑每个模型服务商节点并重新粘贴保存一次 API 密钥，系统便会采用新密钥重新加密存储并立即恢复正常调用。

### 达梦 DM8 或人大金仓 KingbaseES 国产信创部署时必须安装向量扩展才能使用 RAG 知识库吗？

不需要安装任何第三方向量扩展。BootFather 在启动阶段会自动识别达梦 `DM8` 或人大金仓 `KINGBASE` 数据库方言，并将权限感知 RAG 知识库无缝路由至零外部依赖的 `JDBC_COSINE` 检索引擎，同时完整保留多租户与部门行级数据隔离校验。因此，纯内网国产信创环境只需导入对应的 50 张初始化数据表脚本，即可直接启用完整的企业知识库问答能力。

---

至此，你已经掌握了 BootFather 的标准生产构建、安全加固核验以及国产信创数据库部署全流程。如果在日常启动、接口联调、大模型接入或线上运维中遇到各类异常提示，你可以随时查阅全套手册的最后一篇 [第 11 篇：新手高频报错与排查急救手册](./11-faq.md)，快速定位原因并完成修复。
