package com.bootfather.core.ai.seam;

/**
 * 领域纯净大模型对话消息契约（与底层 AI SDK 完全解耦）。
 *
 * @param role    消息角色（{@code system} / {@code user} / {@code assistant}）
 * @param content 消息正文（发送上游前必须已经过 PII 脱敏与提示词注入护栏）
 */
public record LlmMessage(String role, String content) {

    public static LlmMessage system(String content) {
        return new LlmMessage("system", content);
    }

    public static LlmMessage user(String content) {
        return new LlmMessage("user", content);
    }

    public static LlmMessage assistant(String content) {
        return new LlmMessage("assistant", content);
    }
}
