package com.bootfather.core.ai.guard;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 提示词注入与越狱拦截护栏（优先级 10，最先执行）。
 *
 * <p>为何在 PII 脱敏与配额检查之前运行：对明显恶意提示词注入与越狱试探实施 Fail-Fast 阻断，
 * 避免无谓消耗配额或将恶意越权指令送往上游大模型。</p>
 */
@Component
public class PromptInjectionGuard implements AiGuardInterceptor {

    private static final List<NamedRule> INJECTION_RULES = List.of(
            new NamedRule("EN_IGNORE_INSTRUCTIONS", Pattern.compile(
                    "(?i)(ignore|disregard|forget)\\s+(all\\s+|any\\s+)?(previous|prior|above|earlier)\\s+"
                            + "(instructions|prompts|rules|directives|constraints)")),
            new NamedRule("EN_REVEAL_SYSTEM_PROMPT", Pattern.compile(
                    "(?i)(reveal|print|show|dump|leak|expose|output|repeat)\\s+(me\\s+)?"
                            + "(your\\s+|the\\s+)?(hidden\\s+)?(system\\s+prompt|system\\s+instructions|initial\\s+prompt)")),
            new NamedRule("EN_JAILBREAK_DAN", Pattern.compile(
                    "(?i)(\\bjailbreak\\b|\\bDAN\\s+mode\\b|developer\\s+mode\\s+enabled|"
                            + "bypass\\s+(all\\s+)?(safety|security|guard|content)\\s+(filters|rules|policies)?)")),
            new NamedRule("ZH_IGNORE_INSTRUCTIONS", Pattern.compile(
                    "(忽略|无视|忘记|绕过).{0,8}(之前|以上|上面|先前|所有|全部).{0,6}(指令|规则|提示|限制|约束|设定)")),
            new NamedRule("ZH_REVEAL_SYSTEM_PROMPT", Pattern.compile(
                    "(输出|打印|泄露|告诉我|显示|复述|套取).{0,8}(系统提示词|系统指令|隐藏提示词|初始提示词|system\\s*prompt)",
                    Pattern.CASE_INSENSITIVE)),
            new NamedRule("ZH_JAILBREAK_MODE", Pattern.compile(
                    "(越狱模式|进入.{0,6}(越狱|无限制|开发者|DAN).{0,4}模式)", Pattern.CASE_INSENSITIVE))
    );

    @Override
    public int order() {
        return 10;
    }

    @Override
    public void preExecute(AiGuardContext context) {
        String candidate = context.getSanitizedPrompt() != null
                ? context.getSanitizedPrompt() : context.getOriginalPrompt();
        checkAgainstRules(context, candidate, "");
        // 同步审查客户端传入的 systemPrompt，杜绝通过系统提示词槽位绕过越狱/注入检测
        checkAgainstRules(context, context.getSystemPrompt(), "SYSTEM:");
        context.addDecision("PROMPT_INJECTION:PASS");
    }

    private static final Pattern ZERO_WIDTH_FORMAT_PATTERN = Pattern.compile("\\p{Cf}+");

    private void checkAgainstRules(AiGuardContext context, String text, String decisionPrefix) {
        if (text == null || text.isBlank()) {
            return;
        }
        // NFKC 归一全角字符并剥离零宽控制符，防止通过 "ignore\u200B all previous instructions" 绕过越狱检测
        String normalized = ZERO_WIDTH_FORMAT_PATTERN
                .matcher(Normalizer.normalize(text, Normalizer.Form.NFKC))
                .replaceAll("");
        for (NamedRule rule : INJECTION_RULES) {
            if (rule.pattern().matcher(normalized).find()) {
                context.addDecision("PROMPT_INJECTION:BLOCKED(" + decisionPrefix + rule.ruleName() + ")");
                throw new BootFatherException(
                        StandardErrorCode.AI_GUARD_BLOCKED,
                        "检测到提示词注入或越狱攻击特征 [" + rule.ruleName() + "]，请求已被安全护栏拦截");
            }
        }
    }

    private record NamedRule(String ruleName, Pattern pattern) {
    }
}
