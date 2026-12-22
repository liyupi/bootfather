package com.bootfather.core.auth.security;

import java.util.Locale;

/**
 * 零外部依赖的轻量级 HTTP {@code User-Agent} 解析器（提取浏览器名称与操作系统名称用于登录审计落库）。
 */
public final class UserAgentParser {

    private UserAgentParser() {
    }

    /**
     * 解析原始 User-Agent 字符串，永不抛出异常。
     *
     * @param userAgent HTTP User-Agent 头
     * @return 解析后的浏览器与操作系统标识
     */
    public static ParsedUserAgent parse(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return new ParsedUserAgent("Unknown", "Unknown");
        }
        String lower = userAgent.toLowerCase(Locale.ROOT);
        return new ParsedUserAgent(detectBrowser(lower), detectOs(lower));
    }

    private static String detectBrowser(String lower) {
        if (lower.contains("wxwork")) {
            return "WeCom";
        }
        if (lower.contains("micromessenger")) {
            return "WeChat";
        }
        if (lower.contains("dingtalk")) {
            return "DingTalk";
        }
        if (lower.contains("edg/") || lower.contains("edge/")) {
            return "Edge";
        }
        if (lower.contains("opr/") || lower.contains("opera")) {
            return "Opera";
        }
        if (lower.contains("firefox/")) {
            return "Firefox";
        }
        if (lower.contains("chrome/") || lower.contains("crios/")) {
            return "Chrome";
        }
        if (lower.contains("safari/") && !lower.contains("chrome/")) {
            return "Safari";
        }
        if (lower.contains("postman")) {
            return "Postman";
        }
        if (lower.contains("curl/")) {
            return "curl";
        }
        if (lower.contains("java") || lower.contains("apache-httpclient") || lower.contains("okhttp")) {
            return "API Client";
        }
        return "Unknown";
    }

    private static String detectOs(String lower) {
        if (lower.contains("harmonyos")) {
            return "HarmonyOS";
        }
        if (lower.contains("android")) {
            return "Android";
        }
        if (lower.contains("iphone") || lower.contains("ipad") || lower.contains("cpu os")) {
            return "iOS";
        }
        if (lower.contains("windows nt 10.0")) {
            return "Windows 10/11";
        }
        if (lower.contains("windows")) {
            return "Windows";
        }
        if (lower.contains("mac os x") || lower.contains("macintosh")) {
            return "macOS";
        }
        if (lower.contains("linux")) {
            return "Linux";
        }
        return "Unknown";
    }

    /**
     * 解析结果值对象。
     *
     * @param browser 浏览器/客户端名称
     * @param osName  操作系统名称
     */
    public record ParsedUserAgent(String browser, String osName) {
    }
}
