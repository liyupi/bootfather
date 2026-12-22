package com.bootfather.core.ai.mcp.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.ai.domain.AiEventLogEntity;
import com.bootfather.core.ai.guard.PiiRedactionGuard;
import com.bootfather.core.ai.mapper.AiEventLogMapper;
import com.bootfather.core.ai.mcp.client.McpRemoteClient;
import com.bootfather.core.ai.mcp.domain.AiMcpServerEntity;
import com.bootfather.core.ai.mcp.mapper.AiMcpServerMapper;
import com.bootfather.core.ai.mcp.model.McpAgentRunRequest;
import com.bootfather.core.ai.mcp.model.McpAgentRunResponse;
import com.bootfather.core.ai.mcp.model.McpJsonRpcRequest;
import com.bootfather.core.ai.mcp.model.McpJsonRpcResponse;
import com.bootfather.core.ai.mcp.model.McpStepTrace;
import com.bootfather.core.ai.mcp.model.McpToolDescriptor;
import com.bootfather.core.ai.mcp.model.McpToolInvokeResult;
import com.bootfather.core.ai.mcp.model.McpToolView;
import com.bootfather.core.ai.mcp.registry.McpToolRegistry;
import com.bootfather.core.ai.mcp.seam.HighRiskToolApprovalSeam;
import com.bootfather.core.ai.service.AiGatewayService;
import com.bootfather.core.ai.service.AiProviderService;
import com.bootfather.core.auth.crypto.SmCryptoToolkit;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.config.BrandProperties;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.framework.trace.TraceContext;
import com.bootfather.core.tenant.context.TenantContext;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * BootFather 双向受控 MCP 引擎核心编排服务。
 *
 * <p>统一承载：
 * <ul>
 *   <li>本地 {@code @BootFatherMcpTool} 权限校验、高危审批缝隙介入与 {@code bf_ai_event_log} 不可篡改审计；</li>
 *   <li>入站鉴权 JSON-RPC 2.0 MCP Server 协议处理（{@code initialize} / {@code tools/list} / {@code tools/call}）；</li>
 *   <li>外部 MCP Server SM4 加密凭证管理、工具发现与受控远端调用；</li>
 *   <li>带强制最大步数熔断（{@code AI0201}）与逐跳 RBAC 拦截的受控 Agent 工具循环。</li>
 * </ul>
 * </p>
 */
@Service
public class McpService {

    private static final int DEFAULT_MAX_STEPS = 5;
    private static final int MIN_MAX_STEPS = 1;
    private static final int MAX_ALLOWED_STEPS = 20;
    private static final Set<String> ALLOWED_TRANSPORTS = Set.of(
            "HTTP_JSONRPC", "HTTP_JSON", "STREAMABLE_HTTP", "SSE", "MOCK");
    private static final Pattern TOOL_CALL_PATTERN = Pattern.compile(
            "(?m)^\\s*TOOL_CALL:\\s*([A-Za-z0-9._-]+)(?:\\s+(.*))?\\s*$");
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final McpToolRegistry toolRegistry;
    private final HighRiskToolApprovalSeam approvalSeam;
    private final AiMcpServerMapper serverMapper;
    private final McpRemoteClient remoteClient;
    private final AiGatewayService aiGatewayService;
    private final AiEventLogMapper eventLogMapper;
    private final PiiRedactionGuard piiRedactionGuard;
    private final SecurityBaselineProperties securityProperties;
    private final BrandProperties brandProperties;
    private final ObjectMapper objectMapper;
    private final OutboundUrlGuard outboundUrlGuard;

    public McpService(McpToolRegistry toolRegistry,
                      HighRiskToolApprovalSeam approvalSeam,
                      AiMcpServerMapper serverMapper,
                      McpRemoteClient remoteClient,
                      AiGatewayService aiGatewayService,
                      AiEventLogMapper eventLogMapper,
                      PiiRedactionGuard piiRedactionGuard,
                      SecurityBaselineProperties securityProperties,
                      BrandProperties brandProperties,
                      ObjectMapper objectMapper) {
        this(toolRegistry, approvalSeam, serverMapper, remoteClient, aiGatewayService,
                eventLogMapper, piiRedactionGuard, securityProperties, brandProperties,
                objectMapper, OutboundUrlGuard.strictDefault());
    }

    @Autowired
    public McpService(McpToolRegistry toolRegistry,
                      HighRiskToolApprovalSeam approvalSeam,
                      AiMcpServerMapper serverMapper,
                      McpRemoteClient remoteClient,
                      AiGatewayService aiGatewayService,
                      AiEventLogMapper eventLogMapper,
                      PiiRedactionGuard piiRedactionGuard,
                      SecurityBaselineProperties securityProperties,
                      BrandProperties brandProperties,
                      ObjectMapper objectMapper,
                      ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        this(toolRegistry, approvalSeam, serverMapper, remoteClient, aiGatewayService,
                eventLogMapper, piiRedactionGuard, securityProperties, brandProperties,
                objectMapper, outboundUrlGuardProvider == null
                        ? OutboundUrlGuard.strictDefault()
                        : outboundUrlGuardProvider.getIfAvailable(OutboundUrlGuard::strictDefault));
    }

    public McpService(McpToolRegistry toolRegistry,
                      HighRiskToolApprovalSeam approvalSeam,
                      AiMcpServerMapper serverMapper,
                      McpRemoteClient remoteClient,
                      AiGatewayService aiGatewayService,
                      AiEventLogMapper eventLogMapper,
                      PiiRedactionGuard piiRedactionGuard,
                      SecurityBaselineProperties securityProperties,
                      BrandProperties brandProperties,
                      ObjectMapper objectMapper,
                      OutboundUrlGuard outboundUrlGuard) {
        this.toolRegistry = toolRegistry;
        this.approvalSeam = approvalSeam;
        this.serverMapper = serverMapper;
        this.remoteClient = remoteClient;
        this.aiGatewayService = aiGatewayService;
        this.eventLogMapper = eventLogMapper;
        this.piiRedactionGuard = piiRedactionGuard;
        this.securityProperties = securityProperties;
        this.brandProperties = brandProperties;
        this.objectMapper = objectMapper;
        this.outboundUrlGuard = outboundUrlGuard == null ? OutboundUrlGuard.strictDefault() : outboundUrlGuard;
    }

    /**
     * 列出全部本地已注册 MCP 工具，并按当前主体角色与权限码实时标注 {@code authorized} 状态。
     *
     * @param subject 当前登录主体
     * @return 本地工具视图列表
     */
    public List<McpToolView> listLocalTools(AuthSubject subject) {
        return toolRegistry.listDescriptors().stream()
                .map(desc -> McpToolView.from(desc, hasPermission(subject, desc.requiredPermission())))
                .toList();
    }

    /**
     * 受控执行单个本地 MCP 工具（强制 RBAC 权限校验 → 高危审批缝隙 → 执行 → 不可篡改审计落库）。
     *
     * @param subject   当前登录主体
     * @param toolName  工具名称
     * @param arguments 调用参数
     * @return 工具执行结果及审计事件主键
     */
    public McpToolInvokeResult invokeLocalTool(AuthSubject subject,
                                               String toolName,
                                               Map<String, Object> arguments) {
        if (toolName == null || toolName.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "toolName 不能为空");
        }
        String normalizedName = toolName.trim();
        McpToolDescriptor descriptor = toolRegistry.findDescriptor(normalizedName)
                .orElseThrow(() -> new BootFatherException(
                        StandardErrorCode.RESOURCE_NOT_FOUND, "MCP 工具不存在: " + normalizedName));

        Map<String, Object> safeArgs = arguments == null ? Collections.emptyMap() : arguments;
        String safeInputJson = sanitizeJson(safeArgs);

        if (!hasPermission(subject, descriptor.requiredPermission())) {
            String denyMsg = "无权调用 MCP 工具: " + normalizedName;
            appendMcpAuditEvent(
                    subject,
                    "MCP_LOCAL",
                    normalizedName,
                    safeInputJson,
                    "",
                    "MCP_RBAC_DENIED:" + descriptor.requiredPermission(),
                    0L,
                    "BLOCKED",
                    denyMsg
            );
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, denyMsg);
        }

        String ticketId = "";
        if (descriptor.requireApproval()) {
            if (approvalSeam.requiresExternalApproval(descriptor, subject, safeArgs)) {
                ticketId = approvalSeam.submitApprovalTicket(descriptor, subject, safeArgs);
                String blockMsg = "高危 MCP 工具需审批后执行 [" + normalizedName + "]，审批单号: " + ticketId;
                appendMcpAuditEvent(
                        subject,
                        "MCP_LOCAL",
                        normalizedName,
                        safeInputJson,
                        "",
                        "MCP_APPROVAL_REQUIRED:" + ticketId,
                        0L,
                        "BLOCKED",
                        blockMsg
                );
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, blockMsg);
            }
            // 当 requiresExternalApproval == false（例如平台 SUPER_ADMIN 或已消费一次性审批授权）时，
            // 直接放行并仅写入不可篡改 AI 审计日志，避免在审批表中产生无人处理的孤立 PENDING 工单。
        }

        long startNanos = System.nanoTime();
        try {
            Object output = toolRegistry.invoke(normalizedName, safeArgs, subject);
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            String outputJson = sanitizeJson(output);
            String guardSummary = ticketId.isBlank()
                    ? "MCP_LOCAL:PASS(" + descriptor.riskLevel() + ")"
                    : "MCP_LOCAL:PASS(" + descriptor.riskLevel() + ",ticket=" + ticketId + ")";
            Long eventLogId = appendMcpAuditEvent(
                    subject,
                    "MCP_LOCAL",
                    normalizedName,
                    safeInputJson,
                    outputJson,
                    guardSummary,
                    latencyMs,
                    "SUCCESS",
                    ""
            );
            return new McpToolInvokeResult(
                    normalizedName, descriptor.source(), true, output, latencyMs, eventLogId, ticketId, null);
        } catch (BootFatherException ex) {
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            appendMcpAuditEvent(
                    subject,
                    "MCP_LOCAL",
                    normalizedName,
                    safeInputJson,
                    "",
                    "MCP_LOCAL:FAILED",
                    latencyMs,
                    "FAILED",
                    ex.getMessage()
            );
            throw ex;
        } catch (Exception ex) {
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            String errMsg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            appendMcpAuditEvent(
                    subject,
                    "MCP_LOCAL",
                    normalizedName,
                    safeInputJson,
                    "",
                    "MCP_LOCAL:FAILED",
                    latencyMs,
                    "FAILED",
                    errMsg
            );
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "MCP 工具调用异常 [" + normalizedName + "]: " + errMsg, ex);
        }
    }

    /**
     * 处理认证后的标准 JSON-RPC 2.0 入站 MCP Server 请求（{@code initialize} / {@code tools/list} / {@code tools/call}）。
     *
     * <p>为何在 {@code tools/call} 鉴权失败时不吞掉异常：严格遵循企业安全默认拒绝红线，让
     * {@link BootFatherException}（HTTP 403 {@code A0101}）穿透至全局异常处理器并同时落库审计，
     * 防止越权探测被伪装成 200 OK。</p>
     *
     * @param subject 当前认证主体
     * @param request JSON-RPC 2.0 请求对象
     * @return JSON-RPC 2.0 响应对象
     */
    public McpJsonRpcResponse handleJsonRpc(AuthSubject subject, McpJsonRpcRequest request) {
        if (request == null || request.method() == null || request.method().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "JSON-RPC method 不能为空");
        }
        String method = request.method().trim();
        return switch (method) {
            case "initialize" -> {
                Map<String, Object> serverInfo = new LinkedHashMap<>();
                serverInfo.put("name", brandProperties.getName() + " MCP Server");
                serverInfo.put("version", brandProperties.getSpecVersion());

                Map<String, Object> capabilities = new LinkedHashMap<>();
                capabilities.put("tools", Map.of("listChanged", false));

                Map<String, Object> result = new LinkedHashMap<>();
                result.put("protocolVersion", "2025-03-26");
                result.put("capabilities", capabilities);
                result.put("serverInfo", serverInfo);
                yield McpJsonRpcResponse.success(request.id(), result);
            }
            case "tools/list" -> {
                List<Map<String, Object>> toolItems = listLocalTools(subject).stream()
                        .map(view -> {
                            Map<String, Object> item = new LinkedHashMap<>();
                            item.put("name", view.name());
                            item.put("description", view.description());
                            item.put("inputSchema", view.inputSchema());
                            item.put("requiredPermission", view.requiredPermission());
                            item.put("riskLevel", view.riskLevel());
                            item.put("requireApproval", view.requireApproval());
                            item.put("authorized", view.authorized());
                            return item;
                        })
                        .toList();
                yield McpJsonRpcResponse.success(request.id(), Map.of("tools", toolItems));
            }
            case "tools/call" -> {
                Map<String, Object> params = request.params() == null ? Map.of() : request.params();
                String toolName = params.get("name") == null ? null : String.valueOf(params.get("name"));
                Map<String, Object> arguments = extractMap(params.get("arguments"));
                McpToolInvokeResult invoked = invokeLocalTool(subject, toolName, arguments);

                Map<String, Object> textPart = new LinkedHashMap<>();
                textPart.put("type", "text");
                textPart.put("text", toJsonSafely(invoked.output()));

                Map<String, Object> result = new LinkedHashMap<>();
                result.put("content", List.of(textPart));
                result.put("structuredContent", invoked.output());
                result.put("isError", false);
                result.put("eventLogId", invoked.eventLogId());
                result.put("latencyMs", invoked.latencyMs());
                yield McpJsonRpcResponse.success(request.id(), result);
            }
            default -> throw new BootFatherException(
                    StandardErrorCode.BAD_REQUEST, "不支持的 MCP JSON-RPC 方法: " + method);
        };
    }

    /**
     * 查询当前租户已注册的全部外部 MCP Server 列表（认证头仅返回脱敏掩码）。
     *
     * @return 外部 MCP Server 视图列表
     */
    public List<AiMcpServerView> listServers() {
        return serverMapper.selectList(new LambdaQueryWrapper<AiMcpServerEntity>()
                        .orderByAsc(AiMcpServerEntity::getId))
                .stream()
                .map(this::toServerView)
                .toList();
    }

    /**
     * 新增外部 MCP Server 注册配置（认证头使用国密 SM4-CBC 加密落库）。
     *
     * @param command 保存命令
     * @return 新建服务视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiMcpServerView createServer(SaveMcpServerCommand command) {
        String code = requireTrimmed(command.serverCode(), "serverCode 不能为空");
        Long dup = serverMapper.selectCount(new LambdaQueryWrapper<AiMcpServerEntity>()
                .eq(AiMcpServerEntity::getServerCode, code));
        if (dup != null && dup > 0L) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "MCP Server 编码已存在: " + code);
        }
        String transport = normalizeTransport(command.transportType());
        String endpointUrl = requireTrimmed(command.endpointUrl(), "endpointUrl 不能为空");
        validateRemoteEndpointUrl(endpointUrl, transport);

        AiMcpServerEntity entity = new AiMcpServerEntity();
        entity.setServerCode(code);
        entity.setServerName(requireTrimmed(command.serverName(), "serverName 不能为空"));
        entity.setEndpointUrl(endpointUrl);
        entity.setTransportType(transport);
        entity.setAuthHeaderEncrypted(encryptSecret(command.authHeader()));
        entity.setEnabled(Boolean.FALSE.equals(command.enabled()) ? 0 : 1);
        entity.setTimeoutSeconds(normalizeTimeout(command.timeoutSeconds()));
        entity.setMaxSteps(normalizeMaxSteps(command.maxSteps()));
        entity.setRemark(command.remark() == null ? "" : command.remark().trim());
        serverMapper.insert(entity);
        return toServerView(entity);
    }

    /**
     * 更新外部 MCP Server 配置。
     *
     * @param id      主键
     * @param command 更新命令
     * @return 更新后视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiMcpServerView updateServer(Long id, SaveMcpServerCommand command) {
        AiMcpServerEntity entity = requireServer(id);
        if (command.serverName() != null && !command.serverName().isBlank()) {
            entity.setServerName(command.serverName().trim());
        }
        String resolvedTransport = (command.transportType() != null && !command.transportType().isBlank())
                ? normalizeTransport(command.transportType()) : entity.getTransportType();
        String previousEndpoint = entity.getEndpointUrl();
        String currentPlainAuth = decryptSecret(entity.getAuthHeaderEncrypted());
        String currentMasked = AiProviderService.maskApiKey(currentPlainAuth);
        boolean hasStoredSecret = !currentPlainAuth.isBlank();
        boolean clearedAuth = command.authHeader() != null && command.authHeader().trim().isEmpty();
        boolean freshAuthSupplied = command.authHeader() != null
                && !command.authHeader().trim().isEmpty()
                && !command.authHeader().trim().equals(currentMasked)
                && !command.authHeader().trim().equals("****");
        if (command.endpointUrl() != null && !command.endpointUrl().isBlank()) {
            String trimmedEndpoint = command.endpointUrl().trim();
            validateRemoteEndpointUrl(trimmedEndpoint, resolvedTransport);
            boolean wasMock = previousEndpoint != null
                    && previousEndpoint.trim().toLowerCase(Locale.ROOT).startsWith("mock://");
            if (hasStoredSecret && !wasMock && !freshAuthSupplied && !clearedAuth
                    && isEndpointOriginChanged(previousEndpoint, trimmedEndpoint)) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                        "变更已配置认证凭据的 MCP Server 主机/端口时，必须同步重新填写或清空认证头（防止存量凭据被重定向窃取）");
            }
            entity.setEndpointUrl(trimmedEndpoint);
        } else if (command.transportType() != null && !command.transportType().isBlank()) {
            // 当由 MOCK 切换为远端传输类型且未同步修改 endpointUrl 时，仍须校验存量 endpointUrl 合法性
            validateRemoteEndpointUrl(entity.getEndpointUrl(), resolvedTransport);
        }
        if (command.transportType() != null && !command.transportType().isBlank()) {
            entity.setTransportType(resolvedTransport);
        }
        if (clearedAuth) {
            entity.setAuthHeaderEncrypted("");
        } else if (freshAuthSupplied) {
            entity.setAuthHeaderEncrypted(encryptSecret(command.authHeader().trim()));
        }
        if (command.enabled() != null) {
            entity.setEnabled(command.enabled() ? 1 : 0);
        }
        if (command.timeoutSeconds() != null) {
            entity.setTimeoutSeconds(normalizeTimeout(command.timeoutSeconds()));
        }
        if (command.maxSteps() != null) {
            entity.setMaxSteps(normalizeMaxSteps(command.maxSteps()));
        }
        if (command.remark() != null) {
            entity.setRemark(command.remark().trim());
        }
        serverMapper.updateById(entity);
        return toServerView(entity);
    }

    /**
     * 逻辑删除外部 MCP Server 配置。
     *
     * @param id 主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteServer(Long id) {
        AiMcpServerEntity entity = requireServer(id);
        serverMapper.deleteById(entity.getId());
    }

    /**
     * 发现指定外部 MCP Server 暴露的远端工具目录。
     *
     * @param serverId 外部服务主键
     * @return 远端工具描述符列表
     */
    public List<McpToolDescriptor> discoverRemoteTools(Long serverId) {
        AiMcpServerEntity server = requireEnabledServer(serverId);
        validateRemoteEndpointUrl(server.getEndpointUrl(), server.getTransportType());
        return remoteClient.listTools(
                server.getServerCode(),
                server.getEndpointUrl(),
                decryptSecret(server.getAuthHeaderEncrypted()),
                normalizeTimeout(server.getTimeoutSeconds())
        );
    }

    /**
     * 受控调用已注册外部 MCP Server 的远端工具并落库 {@code bf_ai_event_log} 不可篡改审计。
     *
     * @param subject   当前登录主体
     * @param serverId  外部服务主键
     * @param toolName  远端工具名称
     * @param arguments 调用参数
     * @return 调用结果及审计事件 ID
     */
    public McpToolInvokeResult invokeRemoteTool(AuthSubject subject,
                                                Long serverId,
                                                String toolName,
                                                Map<String, Object> arguments) {
        if (toolName == null || toolName.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "远端工具名 toolName 不能为空");
        }
        AiMcpServerEntity server = requireEnabledServer(serverId);
        validateRemoteEndpointUrl(server.getEndpointUrl(), server.getTransportType());
        String normalizedTool = toolName.trim();
        Map<String, Object> safeArgs = arguments == null ? Collections.emptyMap() : arguments;
        String safeInputJson = sanitizeJson(safeArgs);
        String providerCode = "MCP_REMOTE:" + server.getServerCode();

        long startNanos = System.nanoTime();
        try {
            Object output = remoteClient.callTool(
                    server.getEndpointUrl(),
                    decryptSecret(server.getAuthHeaderEncrypted()),
                    normalizeTimeout(server.getTimeoutSeconds()),
                    normalizedTool,
                    safeArgs
            );
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            Long eventLogId = appendMcpAuditEvent(
                    subject,
                    providerCode,
                    normalizedTool,
                    safeInputJson,
                    sanitizeJson(output),
                    "MCP_REMOTE:PASS",
                    latencyMs,
                    "SUCCESS",
                    ""
            );
            return new McpToolInvokeResult(
                    normalizedTool, providerCode, true, output, latencyMs, eventLogId, "", null);
        } catch (BootFatherException ex) {
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            appendMcpAuditEvent(
                    subject,
                    providerCode,
                    normalizedTool,
                    safeInputJson,
                    "",
                    "MCP_REMOTE:FAILED",
                    latencyMs,
                    "FAILED",
                    ex.getMessage()
            );
            throw ex;
        }
    }

    /**
     * 运行受控 MCP Agent 多步决策循环（支持工具指令解析、每步 RBAC 校验与最大步数熔断）。
     *
     * <p>为何每次工具调用前必须检查 {@code stepCount >= maxSteps}：防范大模型陷入无限工具调用死循环，
     * 耗尽 Token 配额或压垮下游业务系统；一旦触达阈值立即写入 {@code CIRCUIT_BREAKER} 审计事件并抛出
     * HTTP 400 {@code AI0201} 熔断异常。</p>
     *
     * @param subject 当前登录主体
     * @param request Agent 执行请求
     * @return 包含最终回复、已执行步数与完整调用轨迹的响应
     */
    public McpAgentRunResponse runControlledAgentLoop(AuthSubject subject, McpAgentRunRequest request) {
        if (request == null || request.prompt() == null || request.prompt().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "prompt 指令内容不能为空");
        }
        int maxSteps = normalizeMaxSteps(request.maxSteps());
        Set<String> allowedSet = (request.allowedTools() == null || request.allowedTools().isEmpty())
                ? Collections.emptySet()
                : request.allowedTools().stream()
                        .filter(t -> t != null && !t.isBlank())
                        .map(String::trim)
                        .collect(java.util.stream.Collectors.toUnmodifiableSet());

        String systemPrompt = buildAgentSystemPrompt(subject, allowedSet, maxSteps);
        StringBuilder transcript = new StringBuilder();
        transcript.append("用户任务：").append(request.prompt().trim());

        int stepCount = 0;
        List<McpStepTrace> traces = new ArrayList<>();
        String lastProvider = "";
        String lastModel = "";

        while (true) {
            AiGatewayService.AiChatReply reply = aiGatewayService.complete(
                    subject,
                    new AiGatewayService.AiChatRequest(
                            null,
                            transcript.toString(),
                            systemPrompt,
                            request.providerCode(),
                            request.modelName(),
                            null,
                            null
                    )
            );
            lastProvider = reply.providerCode();
            lastModel = reply.modelName();

            ParsedToolDirective directive = parseToolDirective(reply.content());
            if (directive == null) {
                return new McpAgentRunResponse(
                        reply.content(),
                        stepCount,
                        traces,
                        lastProvider,
                        lastModel
                );
            }

            if (stepCount >= maxSteps) {
                String breakerMsg = "MCP 工具调用超过最大步数阈值(" + maxSteps + ")，已触发熔断: " + directive.toolName();
                appendMcpAuditEvent(
                        subject,
                        "MCP_AGENT",
                        directive.toolName(),
                        sanitizeJson(directive.arguments()),
                        "",
                        "CIRCUIT_BREAKER:maxSteps=" + maxSteps,
                        0L,
                        "BLOCKED",
                        breakerMsg
                );
                throw new BootFatherException(StandardErrorCode.AI_MCP_STEP_LIMIT, breakerMsg);
            }

            if (!allowedSet.isEmpty() && !allowedSet.contains(directive.toolName())) {
                String whitelistMsg = "MCP 工具不在本次 Agent 白名单内: " + directive.toolName();
                appendMcpAuditEvent(
                        subject,
                        "MCP_AGENT",
                        directive.toolName(),
                        sanitizeJson(directive.arguments()),
                        "",
                        "MCP_WHITELIST_DENIED",
                        0L,
                        "BLOCKED",
                        whitelistMsg
                );
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, whitelistMsg);
            }

            McpToolInvokeResult invoked = invokeLocalTool(subject, directive.toolName(), directive.arguments());
            stepCount++;
            traces.add(new McpStepTrace(
                    stepCount,
                    stepCount,
                    directive.toolName(),
                    directive.arguments(),
                    toJsonSafely(directive.arguments()),
                    invoked.output(),
                    invoked.latencyMs(),
                    "SUCCESS"
            ));

            transcript.append("\n\n[工具调用 #").append(stepCount).append("] ")
                    .append(directive.toolName())
                    .append("\n工具返回结果：")
                    .append(toJsonSafely(invoked.output()))
                    .append("\n请根据上述工具结果决定继续调用工具（格式：TOOL_CALL: <toolName> <jsonArgs>），或直接输出最终答案。");
        }
    }

    private String buildAgentSystemPrompt(AuthSubject subject, Set<String> allowedSet, int maxSteps) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是 BootFather 企业级受控 MCP Agent。最大允许工具调用步数为 ")
                .append(maxSteps)
                .append("。\n")
                .append("当需要调用平台工具时，请严格单独输出一行指令：TOOL_CALL: <toolName> <jsonArgs>（jsonArgs 为 JSON 对象）。\n")
                .append("若已有足够信息回答用户，请直接输出最终结论，不要包含 TOOL_CALL: 前缀。\n")
                .append("可用工具清单：\n");
        for (McpToolView tool : listLocalTools(subject)) {
            if (!allowedSet.isEmpty() && !allowedSet.contains(tool.name())) {
                continue;
            }
            sb.append("- ").append(tool.name())
                    .append(" [risk=").append(tool.riskLevel())
                    .append(", authorized=").append(tool.authorized())
                    .append("]: ").append(tool.description()).append('\n');
        }
        return sb.toString();
    }

    private ParsedToolDirective parseToolDirective(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        Matcher matcher = TOOL_CALL_PATTERN.matcher(content);
        if (!matcher.find()) {
            return null;
        }
        String toolName = matcher.group(1).trim();
        String rawArgs = matcher.group(2);
        Map<String, Object> args = Collections.emptyMap();
        if (rawArgs != null && !rawArgs.isBlank()) {
            String trimmedArgs = rawArgs.trim();
            if (trimmedArgs.startsWith("{")) {
                try {
                    args = objectMapper.readValue(trimmedArgs, MAP_TYPE);
                } catch (Exception ignored) {
                    args = Map.of("raw", trimmedArgs);
                }
            } else {
                args = Map.of("raw", trimmedArgs);
            }
        }
        return new ParsedToolDirective(toolName, args);
    }

    private Long appendMcpAuditEvent(AuthSubject subject,
                                     String providerCode,
                                     String toolName,
                                     String sanitizedInput,
                                     String modelOutput,
                                     String guardSummary,
                                     long latencyMs,
                                     String status,
                                     String errorMessage) {
        AiEventLogEntity event = new AiEventLogEntity();
        event.setTenantId(resolveTenantId(subject));
        event.setTraceId(currentOrNewTraceId());
        event.setConversationId(null);
        event.setUserId(subject == null ? null : subject.userId());
        event.setUsername(subject == null ? "anonymous" : subject.username());
        event.setDepartmentId(subject == null || subject.departmentId() == null ? 0L : subject.departmentId());
        event.setProviderCode(providerCode);
        event.setModelName(truncate(toolName, 128));
        event.setSanitizedInput(sanitizedInput == null ? "" : sanitizedInput);
        event.setModelOutput(modelOutput == null ? "" : modelOutput);
        event.setGuardSummary(truncate(guardSummary, 500));
        event.setPiiRedactedCount(0);
        event.setPromptTokens(0);
        event.setCompletionTokens(0);
        event.setTotalTokens(0);
        event.setLatencyMs(latencyMs);
        event.setStatus(status);
        event.setErrorMessage(truncate(errorMessage, 1000));
        event.setFallbackUsed(0);
        event.setCreatedAt(LocalDateTime.now());
        eventLogMapper.insert(event);
        return event.getId();
    }

    private AiMcpServerEntity requireServer(Long id) {
        AiMcpServerEntity entity = serverMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "MCP Server 不存在: " + id);
        }
        return entity;
    }

    private AiMcpServerEntity requireEnabledServer(Long id) {
        AiMcpServerEntity entity = requireServer(id);
        if (entity.getEnabled() == null || entity.getEnabled() != 1) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "目标外部 MCP Server 已停用: " + entity.getServerCode());
        }
        return entity;
    }

    private boolean hasPermission(AuthSubject subject, String requiredPermission) {
        if (requiredPermission == null || requiredPermission.isBlank()) {
            return true;
        }
        if (subject != null && subject.isPlatformSuperAdmin()) {
            return true;
        }
        return subject != null && subject.permissions() != null
                && subject.permissions().contains(requiredPermission);
    }

    private AiMcpServerView toServerView(AiMcpServerEntity entity) {
        String plain = decryptSecret(entity.getAuthHeaderEncrypted());
        return new AiMcpServerView(
                entity.getId(),
                entity.getServerCode(),
                entity.getServerName(),
                entity.getEndpointUrl(),
                entity.getTransportType(),
                AiProviderService.maskApiKey(plain),
                !plain.isBlank(),
                entity.getEnabled() != null && entity.getEnabled() == 1,
                normalizeTimeout(entity.getTimeoutSeconds()),
                normalizeMaxSteps(entity.getMaxSteps()),
                entity.getRemark(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private String encryptSecret(String plain) {
        if (plain == null || plain.isBlank()) {
            return "";
        }
        return SmCryptoToolkit.sm4EncryptCbc(plain.trim(), securityProperties.getFieldSm4Key());
    }

    private String decryptSecret(String encrypted) {
        if (encrypted == null || encrypted.isBlank()) {
            return "";
        }
        return SmCryptoToolkit.sm4DecryptCbc(encrypted, securityProperties.getFieldSm4Key());
    }

    private boolean isEndpointOriginChanged(String oldUrl, String newUrl) {
        if (oldUrl == null || oldUrl.isBlank()) {
            return false;
        }
        if (newUrl == null || newUrl.isBlank()) {
            return true;
        }
        try {
            java.net.URI u1 = java.net.URI.create(oldUrl.trim());
            java.net.URI u2 = java.net.URI.create(newUrl.trim());
            String s1 = u1.getScheme() == null ? "" : u1.getScheme().toLowerCase(Locale.ROOT);
            String s2 = u2.getScheme() == null ? "" : u2.getScheme().toLowerCase(Locale.ROOT);
            String h1 = u1.getHost() == null ? "" : u1.getHost().toLowerCase(Locale.ROOT);
            String h2 = u2.getHost() == null ? "" : u2.getHost().toLowerCase(Locale.ROOT);
            int p1 = u1.getPort() > 0 ? u1.getPort() : ("https".equals(s1) ? 443 : 80);
            int p2 = u2.getPort() > 0 ? u2.getPort() : ("https".equals(s2) ? 443 : 80);
            return !s1.equals(s2) || !h1.equals(h2) || p1 != p2;
        } catch (IllegalArgumentException ex) {
            return !oldUrl.trim().equals(newUrl.trim());
        }
    }

    private void validateRemoteEndpointUrl(String endpointUrl, String transportType) {
        if ("MOCK".equalsIgnoreCase(transportType)) {
            return;
        }
        if (endpointUrl != null && endpointUrl.trim().toLowerCase(Locale.ROOT).startsWith("mock://")) {
            return;
        }
        outboundUrlGuard.validateAndParse(endpointUrl, "外部 MCP Server");
    }

    private String normalizeTransport(String raw) {
        if (raw == null || raw.isBlank()) {
            return "HTTP_JSONRPC";
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_TRANSPORTS.contains(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "不支持的 MCP 传输协议类型: " + raw);
        }
        return normalized;
    }

    private int normalizeTimeout(Integer timeoutSeconds) {
        if (timeoutSeconds == null || timeoutSeconds <= 0) {
            return 30;
        }
        return Math.min(180, Math.max(2, timeoutSeconds));
    }

    private int normalizeMaxSteps(Integer requested) {
        if (requested == null) {
            return DEFAULT_MAX_STEPS;
        }
        return Math.min(MAX_ALLOWED_STEPS, Math.max(MIN_MAX_STEPS, requested));
    }

    private String requireTrimmed(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, message);
        }
        return value.trim();
    }

    private Map<String, Object> extractMap(Object raw) {
        if (raw == null) {
            return Collections.emptyMap();
        }
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put(String.valueOf(k), v));
            return copy;
        }
        throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                "MCP JSON-RPC arguments 必须为 JSON 对象类型");
    }

    private String sanitizeJson(Object value) {
        return piiRedactionGuard.redactText(toJsonSafely(value)).text();
    }

    private String toJsonSafely(Object value) {
        if (value == null) {
            return "{}";
        }
        if (value instanceof String str) {
            return str;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return String.valueOf(value);
        }
    }

    private Long resolveTenantId(AuthSubject subject) {
        Long explicit = TenantContext.getExplicitTenantId();
        if (explicit != null) {
            return explicit;
        }
        return subject == null || subject.tenantId() == null ? 0L : subject.tenantId();
    }

    private String currentOrNewTraceId() {
        String existing = TraceContext.currentTraceId();
        return (existing != null && !existing.isBlank()) ? existing : TraceContext.generateTraceId();
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    private record ParsedToolDirective(String toolName, Map<String, Object> arguments) {
    }

    public record SaveMcpServerCommand(
            String serverCode,
            String serverName,
            String endpointUrl,
            String transportType,
            String authHeader,
            Boolean enabled,
            Integer timeoutSeconds,
            Integer maxSteps,
            String remark
    ) {
    }

    public record AiMcpServerView(
            Long id,
            String serverCode,
            String serverName,
            String endpointUrl,
            String transportType,
            String authHeaderMasked,
            boolean hasAuthHeader,
            boolean enabled,
            int timeoutSeconds,
            int maxSteps,
            String remark,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }
}
