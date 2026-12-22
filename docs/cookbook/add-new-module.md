# Cookbook：新增一个完全合规的净室 Maven 业务模块

> [返回总览](../../README.md) · [系统架构](../architecture.md) · [低代码与代码生成](../lowcode-and-codegen.md) · [构建行业商业模板](./build-industry-template.md)

本手册提供**查表式操作步骤**，指导开发者与 AI Agent 新增一个独立、可逆、100% 通过 Checkstyle 与 ArchUnit 5 条架构红线的 Maven 业务模块（以示例模块 `bootfather-module-asset` 固定资产管理为例）。

---

## 第一步：确认模块命名与包路径约定

| 项目 | 规范要求 | 示例 |
| :--- | :--- | :--- |
| Maven `artifactId` | 业务插件统一 `bootfather-module-<domain>` | `bootfather-module-asset` |
| Java 根包名 | `com.bootfather.module.<domain>` | `com.bootfather.module.asset` |
| 子包分层 | `config` / `domain` / `mapper` / `model` / `service` / `web` | 严格禁止 `..web..` 直接依赖 `..mapper..` |
| 数据库表前缀 | 业务表统一 `bf_<domain>_*` | `bf_asset_item` |
| 配置开关前缀 | `bootfather.plugins.<domain>.enabled` | `bootfather.plugins.asset.enabled=true` |

---

## 第二步：创建模块 `pom.xml` 并注册到父子工程

1. 新建 `bootfather-module-asset/pom.xml`（仅依赖所需的 `bootfather-core-*` 模块，**严禁依赖任何其他平级 `bootfather-module-*` 插件，也严禁直接依赖 Spring AI**）：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <parent>
        <groupId>com.bootfather</groupId>
        <artifactId>bootfather-parent</artifactId>
        <version>1.0.0-SNAPSHOT</version>
    </parent>

    <artifactId>bootfather-module-asset</artifactId>
    <name>BootFather Module Asset</name>
    <description>Pluggable enterprise asset management module.</description>

    <dependencies>
        <dependency>
            <groupId>com.bootfather</groupId>
            <artifactId>bootfather-core-framework</artifactId>
        </dependency>
        <dependency>
            <groupId>com.bootfather</groupId>
            <artifactId>bootfather-core-auth</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>
</project>
```

2. 在根 `pom.xml` 的 `<modules>` 与 `<dependencyManagement>` 中登记 `bootfather-module-asset`；
3. 在 `bootfather-server/pom.xml` 的 `<dependencies>` 中引入 `bootfather-module-asset`（如需可逆移除，仅删此项即可）。

---

## 第三步：编写可逆自动装配类与 Spring Boot 4 注册文件

1. 编写 `BootFatherAssetAutoConfiguration.java`：

```java
package com.bootfather.module.asset.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.ComponentScan;

/**
 * 资产管理可插拔模块自动装配入口（支持配置热关闭与物理摘除）。
 */
@AutoConfiguration
@ConditionalOnProperty(
        prefix = "bootfather.plugins.asset",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
@ComponentScan("com.bootfather.module.asset")
@MapperScan("com.bootfather.module.asset.mapper")
public class BootFatherAssetAutoConfiguration {
}
```

2. 新建 `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`：

```text
com.bootfather.module.asset.config.BootFatherAssetAutoConfiguration
```

> **重要踩坑点**：由于 `bootfather-server` 存在 `@SpringBootApplication(scanBasePackages = "com.bootfather")`，模块内的 `@Service`、`@RestController`、`@Component` **也必须**添加相同的 `@ConditionalOnProperty(prefix = "bootfather.plugins.asset", name = "enabled", havingValue = "true", matchIfMissing = true)`，才能保证关闭开关后 0 残余 Bean 注册！

---

## 第四步：按分层规范编写实体、Mapper、Service 与 Controller

- **Entity**：继承 `AuditableEntity`（自动获得雪花 `id`、`tenantId`、`createdAt/By`、`updatedAt/By`、`deleted`、`version`）；
- **Mapper**：继承 MyBatis-Plus `BaseMapper<AssetItemEntity>`；
- **Service**：承载事务、参数校验、行级数据范围过滤与错误码抛出（使用 `BootFatherException(StandardErrorCode.xxx, "...")`）；
- **Controller**：
  - 标注 `@Tag` / `@Operation`（OpenAPI 3.1）；
  - 每个方法必须标注 `@SaCheckPermission("asset:item:read")` 或 `write`；
  - 返回 `ApiResponse<T>` 或 `ApiResponse<PageResult<T>>`；
  - 仅注入 `AssetItemService`，**严禁注入 `AssetItemMapper`**；
  - 统一使用 `jakarta.validation.*` 与 Jackson 3 `tools.jackson.databind.*`（严禁 `javax.*`）。

> **提效捷径**：直接通过管理台 **「低代码与研发提效 ➔ 代码生成器」** 生成 9 件套初始源码（含 MySQL/PG 双库 DDL、Java 4 层、单测、TS API 与 Vue 3.5 页面），再解压到本模块中按业务精修。

---

## 第五步：编写双原生 Flyway 迁移脚本

在 `bootfather-server/src/main/resources/db/migration/` 下**同步**新增一对同版本幂等脚本（如 `V9__init_asset_module.sql`）：

- `mysql/V9__init_asset_module.sql`（使用 `CREATE TABLE IF NOT EXISTS` 与 `INSERT IGNORE INTO` 菜单权限种子）
- `postgresql/V9__init_asset_module.sql`（使用 `CREATE TABLE IF NOT EXISTS` 与 `INSERT ... ON CONFLICT DO NOTHING`）

---

## 第六步：Checkstyle & ArchUnit 验收清单

运行门禁命令：

```bash
# 1. 全量 Checkstyle + 编译 + 单元测试 + ArchUnit 5 红线 + 双库集成测试
mvn clean test

# 2. 若新增了前端管理页，同步校验 TypeScript 与 Vite 生产构建
cd ui-admin && pnpm typecheck && pnpm build
```

**上线前自检 Checklist**：
- [ ] 无 Tab 缩进、无通配符 `import xxx.*`、无未使用导入、单行不超过 `140` 字符（Checkstyle 规则 `config/checkstyle/checkstyle.xml`）
- [ ] 未导入 `org.springframework.ai.*`、`com.alibaba.cloud.ai.*`、`javax.servlet.*` 或 `javax.persistence.*`
- [ ] Controller 0 直接引用 Mapper
- [ ] 未横向依赖任何其他 `bootfather-module-*`
- [ ] 设置 `bootfather.plugins.asset.enabled=false` 后服务可正常启动且无残余接口
