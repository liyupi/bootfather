# Third-Party Notices & Open-Source License Audit

## Clean-Room Originality & Zero-GPL-Source Attestation

1. **100% Clean-Room Originality**: All source code, SQL schemas, FreeMarker templates, frontend views, and documentation authored under the `com.bootfather` namespace (`BootFather Core`) are 100% independently designed and written from scratch under the **[MIT License](./LICENSE)**. BootFather does **not** copy, fork, translate, or derive source code, database scripts, or signature naming from any competing scaffold or admin template.
2. **Zero GPL/AGPL Source Contamination**: BootFather source code contains **zero** GPL or AGPL copyleft code. All compile-time backend and frontend dependencies are consumed strictly as unmodified upstream packages from official registries (Maven Central & npm) under permissive business-friendly licenses (`Apache-2.0`, `MIT`, `BSD-2-Clause`, `ISC`, or dual-licensed `Apache-2.0`).
3. **Optional Runtime JDBC Driver Note**: `com.mysql:mysql-connector-j` is declared strictly in `runtime` scope inside `bootfather-server` under **GPL-2.0 with Universal FOSS Exception** (which explicitly permits distribution and linking with MIT/Apache-2.0 open-source applications). Enterprise deployments requiring pure BSD/Apache database drivers may run natively on PostgreSQL (`org.postgresql:postgresql`, `BSD-2-Clause`) or swap the MySQL runtime driver to MariaDB Connector/J (`LGPL-2.1`) without changing any Java source code.
4. **Zero Silent Telemetry**: BootFather disables telemetry by default (`bootfather.telemetry.enabled=false`) and does not bundle any third-party analytics, tracking, or phone-home SDKs.

---

## 1. Backend Direct Dependencies (Maven — Root `pom.xml` & Submodules)

Every direct upstream Maven dependency declared in root `pom.xml` (`<parent>`, `<dependencyManagement>`, `<pluginManagement>`) and active submodules is audited below with its exact verified version:

### 1.1 Runtime & Compile Dependencies

| Library | Maven Coordinate | Verified Version | Scope | License |
| :--- | :--- | :---: | :---: | :--- |
| Spring Boot Parent & Starters | `org.springframework.boot:spring-boot-starter-parent`<br>`spring-boot-starter-webmvc`, `spring-boot-starter-jdbc`, `spring-boot-starter-validation`, `spring-boot-starter-actuator`, `spring-boot-starter-flyway`, `spring-boot-starter-mail`, `spring-boot-configuration-processor` | `4.2.0` *(Spring Framework `7.1.0`)* | compile | Apache-2.0 |
| Spring AI BOM & Model SDKs | `org.springframework.ai:spring-ai-bom`<br>`spring-ai-client-chat`, `spring-ai-openai`, `spring-ai-deepseek`, `spring-ai-ollama` | `2.1.0` | compile *(ACL only)* | Apache-2.0 |
| Spring AI Alibaba BOM, DashScope & Graph | `com.alibaba.cloud.ai:spring-ai-alibaba-bom`<br>`spring-ai-alibaba-dashscope`, `spring-ai-alibaba-graph-core` | `2.1.0.1` | compile *(ACL only)* | Apache-2.0 |
| MyBatis-Plus (Spring Boot 4) | `com.baomidou:mybatis-plus-spring-boot4-starter`<br>`com.baomidou:mybatis-plus-jsqlparser` | `3.5.19` | compile | Apache-2.0 |
| Sa-Token (Spring Boot 4) | `cn.dev33:sa-token-bom`<br>`cn.dev33:sa-token-spring-boot4-starter` | `1.46.0` | compile | Apache-2.0 |
| Redisson | `org.redisson:redisson` | `4.8.0` | compile | Apache-2.0 |
| springdoc-openapi & Scalar | `org.springdoc:springdoc-openapi-starter-webmvc-scalar`<br>`org.springdoc:springdoc-openapi-starter-webmvc-ui` | `3.2.1` | compile | Apache-2.0 |
| Bouncy Castle Provider (SM2/SM3/SM4) | `org.bouncycastle:bcprov-jdk18on` | `1.87` | compile | MIT-style (Bouncy Castle License) |
| Flyway Database Migrations | `org.flywaydb:flyway-mysql`<br>`org.flywaydb:flyway-database-postgresql` | `12.11.0` *(Boot 4.2.0 BOM)* | compile | Apache-2.0 |
| Caffeine Cache | `com.github.ben-manes.caffeine:caffeine` | `3.3.1` | compile | Apache-2.0 |
| FastExcel | `cn.idev.excel:fastexcel` | `1.3.0` | compile | Apache-2.0 |
| JSqlParser | `com.github.jsqlparser:jsqlparser` | `5.4` | compile | Dual Apache-2.0 / LGPL-2.1 *(used under Apache-2.0)* |
| Apache FreeMarker | `org.freemarker:freemarker` | `2.3.35` | compile | Apache-2.0 |
| MinIO Java SDK (S3-Compatible OSS) | `io.minio:minio` | `9.0.4` | compile | Apache-2.0 |
| OkHttp JVM (MinIO & DNS-Pinned Safe Outbound HTTP) | `com.squareup.okhttp3:okhttp-jvm` | `5.5.1` | compile | Apache-2.0 |
| Apache PDFBox | `org.apache.pdfbox:pdfbox` | `3.0.8` | compile | Apache-2.0 |
| Apache POI OOXML | `org.apache.poi:poi-ooxml` | `5.4.1` | compile | Apache-2.0 |
| pgvector Java | `com.pgvector:pgvector` | `0.1.6` | managed | MIT |
| PostgreSQL JDBC Driver | `org.postgresql:postgresql` | `42.7.14` *(Boot 4.2.0 BOM)* | runtime | BSD-2-Clause |
| MySQL Connector/J | `com.mysql:mysql-connector-j` | `26.10.0` *(Boot 4.2.0 BOM)* | runtime *(optional)* | GPL-2.0 with Universal FOSS Exception |

### 1.2 Test & Build-Time Dependencies (Not Bundled in Production Artifacts)

| Library / Plugin | Maven Coordinate | Verified Version | Scope | License |
| :--- | :--- | :---: | :---: | :--- |
| Spring Boot Test Starters | `org.springframework.boot:spring-boot-starter-test`<br>`org.springframework.boot:spring-boot-starter-webmvc-test` | `4.2.0` *(JUnit Jupiter `6.1.3`)* | test | Apache-2.0 |
| ArchUnit JUnit 5 | `com.tngtech.archunit:archunit-junit5` | `1.5.1` | test | Apache-2.0 |
| WireMock Standalone | `org.wiremock:wiremock-standalone` | `3.13.2` | test | Apache-2.0 |
| Maven Checkstyle Plugin | `org.apache.maven.plugins:maven-checkstyle-plugin` | `3.6.0` | build plugin | Apache-2.0 |

---

## 2. Frontend Direct Dependencies (npm / pnpm — `ui-admin/package.json`)

Every direct `dependencies` and `devDependencies` entry declared in `ui-admin/package.json` is audited below with both its declared semver specifier and lockfile-resolved version (`ui-admin/pnpm-lock.yaml`):

### 2.1 Production Dependencies (`dependencies`)

| Library | npm Package | Declared Specifier | Resolved Version | License |
| :--- | :--- | :---: | :---: | :--- |
| Vue 3 | `vue` | `^3.5.46` | `3.5.46` | MIT |
| Vue Router | `vue-router` | `^4.6.4` | `4.6.5` | MIT |
| Pinia | `pinia` | `^3.0.4` | `3.0.4` | MIT |
| Vue I18n | `vue-i18n` | `^11.4.25` | `11.4.25` | MIT |
| Element Plus | `element-plus` | `^2.14.9` | `2.14.9` | MIT |
| Element Plus Icons | `@element-plus/icons-vue` | `^2.3.2` | `2.3.2` | MIT |
| Lucide Icons for Vue | `@lucide/vue` | `^1.0.0` | `1.85.0` | ISC |
| Axios | `axios` | `^1.13.2` | `1.21.1` | MIT |
| Apache ECharts | `echarts` | `^6.1.0` | `6.1.0` | Apache-2.0 |
| Marked | `marked` | `^18.4.0` | `18.4.0` | MIT |
| QRCode Generator | `qrcode` | `^1.5.4` | `1.5.4` | MIT |

### 2.2 Build & Typecheck Tooling (`devDependencies`)

| Library | npm Package | Declared Specifier | Resolved Version | License |
| :--- | :--- | :---: | :---: | :--- |
| Vite | `vite` | `^8.4.1` | `8.4.1` | MIT |
| Vite Vue Plugin | `@vitejs/plugin-vue` | `^6.1.1` | `6.1.1` | MIT |
| Tailwind CSS v4 | `tailwindcss` | `^4.3.5` | `4.3.5` | MIT |
| Tailwind CSS Vite Plugin | `@tailwindcss/vite` | `^4.3.5` | `4.3.5` | MIT |
| TypeScript | `typescript` | `~5.9.3` | `5.9.3` | Apache-2.0 |
| vue-tsc | `vue-tsc` | `^3.3.14` | `3.3.14` | MIT |
| Node.js Type Definitions | `@types/node` | `^22.15.0` | `22.20.7` | MIT |
| QRCode Type Definitions | `@types/qrcode` | `^1.5.6` | `1.5.6` | MIT |

---

## 3. Compliance Verification Policy

- All direct dependency updates are audited before release to verify license compatibility and ensure zero unapproved copyleft obligations enter `BootFather Core`.
- Each component retains its respective upstream copyright notice and license terms inside the official Maven Central / npm package metadata.
- For commercial compliance reports or custom SBOM exports, visit [https://bootfather.com/enterprise](https://bootfather.com/enterprise).
