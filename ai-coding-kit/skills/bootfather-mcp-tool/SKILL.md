---
name: bootfather-mcp-tool
description: Expose controlled, RBAC-gated, and audit-logged enterprise business capabilities as MCP tools using @BootFatherMcpTool.
---

# BootFather 受控企业级 MCP 工具开发技能

当需要将企业内部业务查询或受控动作安全暴露给 AI Agent（本地 `/api/v1/mcp/rpc` 或外部 MCP 客户端）时，按本技能通过 `@BootFatherMcpTool` 声明工具，自动接入逐跳 RBAC 权限校验、高危审批缝隙与 `bf_ai_event_log` 不可篡改审计。

## 1. 标准工具声明范式

在任意受 Spring 管理的 `@Component` Bean 中声明公开方法，**严禁在工具类中直接依赖 Spring AI 包**：

```java
package com.bootfather.biz.asset.mcp;

import com.bootfather.core.ai.mcp.annotation.BootFatherMcpTool;
import com.bootfather.core.auth.model.AuthSubject;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class AssetMcpTools {

    @BootFatherMcpTool(
            name = "biz.asset.lookup",
            description = "按资产编号或关键字查询当前部门授权范围内的资产台账摘要",
            requiredPermission = "asset:requisition:read",
            riskLevel = "LOW",
            requireApproval = false
    )
    public Map<String, Object> lookupAsset(Map<String, Object> args, AuthSubject subject) {
        String code = args != null && args.get("assetCode") != null
                ? String.valueOf(args.get("assetCode")).trim() : "";
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("assetCode", code);
        result.put("operator", subject.username());
        result.put("departmentId", subject.departmentId());
        result.put("authorizedDeptIds", subject.accessibleDeptIds());
        return result;
    }
}
```

## 2. 支持的方法签名约定
`McpToolRegistry` 启动时自动扫描并支持以下安全参数绑定：
- 无参：`public Map<String, Object> myTool()`
- 仅入参字典：`public Map<String, Object> myTool(Map<String, Object> args)`
- 入参字典 + 当前认证主体：`public Map<String, Object> myTool(Map<String, Object> args, AuthSubject subject)`

## 3. 安全红线检查清单（Checklist）
1. **工具命名**：采用点分三段式 `<domain>.<resource>.<action>`（如 `biz.asset.lookup`），全局唯一。
2. **最小权限**：`requiredPermission` 必须填写精确的 Sa-Token 权限码；只读工具设 `riskLevel = "LOW"`，写操作设 `"MEDIUM"`，涉及清理/资金/批量修改必须设 `riskLevel = "HIGH"` 且 `requireApproval = true`。
3. **行级数据隔离**：涉及多部门业务数据时，务必读取 `subject.accessibleDeptIds()` 与 `subject.dataScope()` 过滤查询结果，杜绝 AI 代理替低权限员工越权查数。
4. **PII 脱敏**：如工具返回中包含手机号、邮箱或身份证号，请注入 `PiiRedactionGuard` 进行脱敏输出。
5. **步数熔断兼容**：工具应保持幂等与快速响应，Agent 循环调用受 `maxSteps` 上限保护，超限自动触发 `AI0201` 熔断并记录审计日志。

## 4. 验证方式
- 列表验证：`GET /api/v1/ai/mcp/tools` 检查新工具已注册且低权限角色正确显示 `authorized: false`；
- 协议验证：`POST /api/v1/mcp/rpc` 发送 `tools/call` 并核验 `bf_ai_event_log` 写入审计记录；
- 越权验证：使用无权限普通员工 Token 调用返回 HTTP `403` + `A0101` 并写入 `status = 'BLOCKED'` 审计。
