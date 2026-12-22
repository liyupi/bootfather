# Cookbook：10 行代码暴露受控企业级 `@BootFatherMcpTool`（含 HITL 审批）

> [返回总览](../../README.md) · [MCP 与 Agent Graph](../mcp-and-agent-graph.md) · [扩展插件与信创部署](../plugins-and-xinchuang.md)

当你需要把企业内部业务查询或高危写操作安全开放给内部 AI Agent 或外部 MCP 客户端时，只需一个 `@BootFatherMcpTool` 注解，即可自动获得 **Sa-Token 鉴权、逐工具 RBAC 权限码校验、高危人工审批（HITL）以及 `bf_ai_event_log` 不可篡改审计**。

---

## 1. 10 行代码暴露标准只读工具

在任意受 Spring 管理的 `@Component` Bean 中声明方法（**严禁引入任何 Spring AI 包**）：

```java
package com.bootfather.module.asset.mcp;

import com.bootfather.core.ai.mcp.annotation.BootFatherMcpTool;
import com.bootfather.core.auth.model.AuthSubject;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class AssetMcpTools {

    @BootFatherMcpTool(
            name = "biz.asset.lookup",
            description = "按资产编码查询当前登录人授权部门范围内的资产摘要",
            requiredPermission = "asset:item:read",
            riskLevel = "LOW",
            requireApproval = false
    )
    public Map<String, Object> lookupAsset(Map<String, Object> args, AuthSubject subject) {
        String code = String.valueOf(args.getOrDefault("assetCode", "")).trim();
        return Map.of(
                "assetCode", code,
                "operator", subject.username(),
                "authorizedDeptIds", subject.accessibleDeptIds()
        );
    }
}
```

### 支持的方法签名

`McpToolRegistry` 启动时自动扫描并支持以下三种参数绑定，自动向 MCP `tools/list` 导出 JSON Schema：
- `public Map<String, Object> myTool()`
- `public Map<String, Object> myTool(Map<String, Object> args)`
- `public Map<String, Object> myTool(Map<String, Object> args, AuthSubject subject)` *(推荐，便于落实行级数据权限)*

---

## 2. 暴露高危工具并自动接入 HITL 人工审批

涉及资金退款、批量清理、停用账号等高危动作时，将 `riskLevel` 设为 `"HIGH"` 且 `requireApproval = true`：

```java
@BootFatherMcpTool(
        name = "biz.asset.scrap",
        description = "提交固定资产报废指令（高危操作，需人工审批放行）",
        requiredPermission = "asset:item:write",
        riskLevel = "HIGH",
        requireApproval = true
)
public Map<String, Object> scrapAsset(Map<String, Object> args, AuthSubject subject) {
    String assetCode = String.valueOf(args.getOrDefault("assetCode", "")).trim();
    return Map.of("assetCode", assetCode, "status", "SCRAPPED", "approvedBy", subject.username());
}
```

### 运行时审批流转行为

| 场景 | 实际执行行为 |
| :--- | :--- |
| 普通授权员工调用 + 已启用 `bootfather-module-workflow` | `WorkflowHighRiskToolApprovalAdapter` 自动阻塞执行，在 `bf_wf_instance` 生成 `MCP_HIGH_RISK_TOOL` 审批单并返回唯一审批流水号 `instanceNo` |
| `SUPER_ADMIN` 调用 | 启用紧急 Break-Glass 放行权执行工具，同时强制生成备案审批单并落库 `bf_ai_event_log` |
| 关闭 `bootfather-module-workflow` 插件 | 自动退回 `core-ai` 默认记录态实现，生成备案单号并落库审计，零报错降级 |
| 无权限员工调用 | 在进入审批与业务代码之前即被拦截，返回 **HTTP 403 `A0101`** 并写入 `status = 'BLOCKED'` 审计 |

---

## 3. 安全红线检查清单

1. **三段点分命名**：`<domain>.<resource>.<action>`（如 `biz.asset.lookup`），保证全平台唯一；
2. **行级数据隔离**：查询类工具务必通过 `subject.accessibleDeptIds()` / `subject.departmentId()` 过滤结果，严禁 AI 代理替低权限用户越权查数；
3. **敏感信息脱敏**：工具输出若含手机号、身份证或邮箱，注入 `PiiRedactionGuard` 进行脱敏后再返回；
4. **保持快速幂等**：Agent 循环调用受 `maxSteps` 步数上限保护，超时或重复死循环会触发 `AI0201` 熔断。

---

## 4. 三步联调验证

```bash
# 1. 查看新注册的工具与当前账号授权状态
curl -H "Authorization: Bearer <TOKEN>" \
  http://localhost:8080/api/v1/ai/mcp/tools

# 2. 通过标准 JSON-RPC 2.0 端点执行 tools/call
curl -X POST http://localhost:8080/api/v1/mcp/rpc \
  -H "Authorization: Bearer <TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{
    "jsonrpc": "2.0",
    "id": "call-1",
    "method": "tools/call",
    "params": {
      "name": "biz.asset.lookup",
      "arguments": { "assetCode": "AST-2026-001" }
    }
  }'

# 3. 核验不可篡改 AI 审计流记录
curl -H "Authorization: Bearer <ADMIN_TOKEN>" \
  "http://localhost:8080/api/v1/ai/events?page=1&pageSize=10"
```
