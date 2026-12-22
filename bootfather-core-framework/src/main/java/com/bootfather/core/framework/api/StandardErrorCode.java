package com.bootfather.core.framework.api;

/**
 * BootFather 平台标准错误码体系（净室原创分段编码：A=鉴权，B=业务参数，T=多租户，AI=人工智能治理，S=系统内部）。
 */
public enum StandardErrorCode implements ErrorCode {

    /** 请求成功。 */
    OK("0", "操作成功", 200),

    /** 鉴权类错误（A 段）。 */
    AUTH_UNAUTHORIZED("A0100", "未登录或登录凭证已失效", 401),
    AUTH_FORBIDDEN("A0101", "当前账号无权执行该操作", 403),
    AUTH_ACCOUNT_LOCKED("A0102", "账号因多次登录失败已临时锁定", 423),
    AUTH_INVALID_CREDENTIALS("A0103", "用户名或密码不正确", 401),
    AUTH_WEAK_PASSWORD("A0104", "密码不符合等保复杂度策略要求", 400),

    /** 业务与输入类错误（B 段）。 */
    BAD_REQUEST("B0100", "请求参数不合法", 400),
    VALIDATION_FAILED("B0101", "参数校验未通过", 400),
    RESOURCE_NOT_FOUND("B0404", "请求的资源不存在", 404),
    METHOD_NOT_ALLOWED("B0405", "不支持该 HTTP 请求方法", 405),
    RESOURCE_CONFLICT("B0409", "数据冲突或记录已存在", 409),
    UNSUPPORTED_MEDIA_TYPE("B0415", "不支持的请求内容类型", 415),
    RATE_LIMITED("B0429", "请求过于频繁，请稍后重试", 429),

    /** 多租户隔离类错误（T 段）。 */
    TENANT_MISSING("T0100", "缺少有效租户上下文标识", 400),
    TENANT_ISOLATION_VIOLATION("T0101", "禁止跨租户访问或修改资源", 403),
    TENANT_SUSPENDED("T0102", "当前租户已被停用或已过期", 403),

    /** AI 治理、安全护栏与 MCP 类错误（AI 段）。 */
    AI_GUARD_BLOCKED("AI0100", "请求已被 AI 安全护栏拦截", 400),
    AI_QUOTA_EXCEEDED("AI0101", "当前部门或租户 AI Token 配额不足", 429),
    AI_PROVIDER_UNAVAILABLE("AI0102", "上游模型服务暂不可用", 503),
    AI_MCP_STEP_LIMIT("AI0201", "MCP 工具调用超过最大步数阈值，已触发熔断", 400),
    AI_CHATBI_UNSAFE_SQL("AI0301", "仅允许执行授权表范围内的只读查询语句", 403),

    /** 平台内部异常（S 段）。 */
    LOCK_ACQUIRE_FAILED("S0423", "系统繁忙，获取分布式锁超时", 423),
    INTERNAL_ERROR("S0500", "系统内部异常，请联系管理员并提供 TraceId", 500);

    private final String code;
    private final String defaultMessage;
    private final int httpStatus;

    StandardErrorCode(String code, String defaultMessage, int httpStatus) {
        this.code = code;
        this.defaultMessage = defaultMessage;
        this.httpStatus = httpStatus;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public String defaultMessage() {
        return defaultMessage;
    }

    @Override
    public int httpStatus() {
        return httpStatus;
    }
}
