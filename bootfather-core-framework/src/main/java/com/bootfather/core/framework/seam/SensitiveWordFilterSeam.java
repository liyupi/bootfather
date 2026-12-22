package com.bootfather.core.framework.seam;

import java.util.List;

/**
 * 敏感词 DFA 过滤能力缝隙（解耦框架/AI 护栏与基础设施敏感词库维护模块）。
 *
 * <p>当 {@code bootfather-core-infra} 注册实现后，AI Post-Guard 输出合规检查与业务表单提交
 * 可零耦合复用统一的敏感词拦截与替换能力。</p>
 */
public interface SensitiveWordFilterSeam {

    /**
     * 检查并按策略脱敏给定文本中的敏感词。
     *
     * @param text 原始文本
     * @return 检查与替换结果
     */
    SensitiveCheckResult inspect(String text);

    /**
     * 返回当前租户生效敏感词库中的最长词长（用于流式输出合规前瞻窗口自适应，避免截断长词）。
     *
     * @return 最长敏感词字符数（无词库时返回 {@code 0}）
     */
    default int maxWordLength() {
        return 0;
    }

    /**
     * 敏感词检查结果值对象。
     *
     * @param matchedWords 命中的敏感词列表（去重）
     * @param blockAction  是否命中拦截级（BLOCK）敏感词
     * @param sanitized    替换脱敏后的安全文本
     */
    record SensitiveCheckResult(
            List<String> matchedWords,
            boolean blockAction,
            String sanitized
    ) {
        public static SensitiveCheckResult clean(String text) {
            return new SensitiveCheckResult(List.of(), false, text == null ? "" : text);
        }

        public boolean hasMatches() {
            return matchedWords != null && !matchedWords.isEmpty();
        }
    }
}
