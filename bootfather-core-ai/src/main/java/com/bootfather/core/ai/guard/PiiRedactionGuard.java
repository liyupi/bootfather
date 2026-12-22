package com.bootfather.core.ai.guard;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 个人敏感信息（PII）前置脱敏护栏（优先级 20）。
 *
 * <p>在任何文本送往外部或本地大模型前，自动将中国大陆 18 位身份证号、16–19 位银行卡号、
 * 11 位手机号与电子邮箱替换为标准占位符，防止企业敏感数据泄露给第三方模型供应商。</p>
 *
 * <p>为何严格采用“身份证号 → 银行卡号 → 手机号 → 邮箱”的替换顺序并配合数字前后瞻 {@code (?<!\\d)...(?!\\d)}：
 * 避免 18 位身份证或 16–19 位银行卡被 11 位手机号正则误截断，同时兼容中文字符紧邻数字的无空格场景。</p>
 */
@Component
public class PiiRedactionGuard implements AiGuardInterceptor {

    public static final String PLACEHOLDER_IDCARD = "[REDACTED_IDCARD]";
    public static final String PLACEHOLDER_BANKCARD = "[REDACTED_BANKCARD]";
    public static final String PLACEHOLDER_PHONE = "[REDACTED_PHONE]";
    public static final String PLACEHOLDER_EMAIL = "[REDACTED_EMAIL]";

    private static final Pattern ID_CARD_PATTERN = Pattern.compile(
            "(?<!\\d)[1-9]\\d{5}(?:18|19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}[\\dXx](?!\\d)");
    private static final Pattern BANK_CARD_PATTERN = Pattern.compile(
            "(?<!\\d)(?:\\d{16,19}|\\d{4}(?:[ -]\\d{4}){3}(?:[ -]\\d{1,3})?)(?!\\d)");
    private static final Pattern CN_MOBILE_PATTERN = Pattern.compile(
            "(?<!\\d)(?:\\+?86[ -]?)?1[3-9]\\d(?:[ -]?\\d{4}){2}(?!\\d)");
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?![A-Za-z0-9._%+-])");

    @Override
    public int order() {
        return 20;
    }

    @Override
    public void preExecute(AiGuardContext context) {
        String source = context.getSanitizedPrompt() != null
                ? context.getSanitizedPrompt() : context.getOriginalPrompt();
        RedactionResult result = redactText(source);
        context.setSanitizedPrompt(result.text());
        int totalRedacted = result.redactedCount();
        // 同步脱敏客户端可控的 systemPrompt，确保敏感信息不会借由系统提示词外发给上游大模型
        if (context.getSystemPrompt() != null && !context.getSystemPrompt().isBlank()) {
            RedactionResult sysResult = redactText(context.getSystemPrompt());
            context.setSystemPrompt(sysResult.text());
            totalRedacted += sysResult.redactedCount();
        }
        context.incrementPiiRedactedCount(totalRedacted);
        if (totalRedacted > 0) {
            context.addDecision("PII_REDACTION:REDACTED(" + totalRedacted + ")");
        } else {
            context.addDecision("PII_REDACTION:CLEAN");
        }
    }

    /**
     * 对任意输入文本执行标准化 PII 脱敏。
     *
     * @param input 原始文本
     * @return 脱敏后文本及命中次数
     */
    public RedactionResult redactText(String input) {
        if (input == null || input.isEmpty()) {
            return new RedactionResult(input == null ? "" : input, 0);
        }
        int totalCount = 0;

        RedactionResult step1 = applyPattern(input, ID_CARD_PATTERN, PLACEHOLDER_IDCARD);
        totalCount += step1.redactedCount();

        RedactionResult step2 = applyPattern(step1.text(), BANK_CARD_PATTERN, PLACEHOLDER_BANKCARD);
        totalCount += step2.redactedCount();

        RedactionResult step3 = applyPattern(step2.text(), CN_MOBILE_PATTERN, PLACEHOLDER_PHONE);
        totalCount += step3.redactedCount();

        RedactionResult step4 = applyPattern(step3.text(), EMAIL_PATTERN, PLACEHOLDER_EMAIL);
        totalCount += step4.redactedCount();

        return new RedactionResult(step4.text(), totalCount);
    }

    private RedactionResult applyPattern(String input, Pattern pattern, String placeholder) {
        Matcher matcher = pattern.matcher(input);
        StringBuilder sb = new StringBuilder();
        int count = 0;
        while (matcher.find()) {
            count++;
            matcher.appendReplacement(sb, Matcher.quoteReplacement(placeholder));
        }
        if (count == 0) {
            return new RedactionResult(input, 0);
        }
        matcher.appendTail(sb);
        return new RedactionResult(sb.toString(), count);
    }

    /**
     * PII 脱敏结果值对象。
     *
     * @param text          脱敏后文本
     * @param redactedCount 本次脱敏替换总次数
     */
    public record RedactionResult(String text, int redactedCount) {
    }
}
