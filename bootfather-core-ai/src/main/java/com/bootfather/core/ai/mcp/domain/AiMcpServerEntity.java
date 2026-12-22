package com.bootfather.core.ai.mcp.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 外部 MCP Server 连接注册实体（对应表 {@code bf_ai_mcp_server}，认证头采用国密 SM4-CBC 加密落库）。
 */
@TableName("bf_ai_mcp_server")
public class AiMcpServerEntity extends AuditableEntity {

    /** 外部 MCP 服务唯一编码（同租户唯一）。 */
    private String serverCode;

    /** 外部 MCP 服务展示名称。 */
    private String serverName;

    /** 远端 JSON-RPC 2.0 端点 URL。 */
    private String endpointUrl;

    /** 传输协议类型（HTTP_JSONRPC / STREAMABLE_HTTP / SSE）。 */
    private String transportType;

    /** 国密 SM4-CBC 加密后的认证请求头（例如 {@code Authorization: Bearer ...}）。 */
    private String authHeaderEncrypted;

    /** 是否启用（1=启用，0=停用）。 */
    private Integer enabled;

    /** 远端调用超时时间（秒）。 */
    private Integer timeoutSeconds;

    /** 默认最大工具步数限制。 */
    private Integer maxSteps;

    /** 备注说明。 */
    private String remark;

    public String getServerCode() {
        return serverCode;
    }

    public void setServerCode(String serverCode) {
        this.serverCode = serverCode;
    }

    public String getServerName() {
        return serverName;
    }

    public void setServerName(String serverName) {
        this.serverName = serverName;
    }

    public String getEndpointUrl() {
        return endpointUrl;
    }

    public void setEndpointUrl(String endpointUrl) {
        this.endpointUrl = endpointUrl;
    }

    public String getTransportType() {
        return transportType;
    }

    public void setTransportType(String transportType) {
        this.transportType = transportType;
    }

    public String getAuthHeaderEncrypted() {
        return authHeaderEncrypted;
    }

    public void setAuthHeaderEncrypted(String authHeaderEncrypted) {
        this.authHeaderEncrypted = authHeaderEncrypted;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public Integer getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(Integer timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public Integer getMaxSteps() {
        return maxSteps;
    }

    public void setMaxSteps(Integer maxSteps) {
        this.maxSteps = maxSteps;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
