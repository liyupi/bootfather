package com.bootfather.module.social.bot;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.framework.security.SafeOutboundHttpFactory;
import com.bootfather.module.social.config.SocialSsoPluginProperties;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * 企业协作群机器人 Markdown 卡片推送器（支持企业微信 / 钉钉 / 飞书 Webhook 及 {@code mock://} 离线仿真）。
 */
@Component
@ConditionalOnProperty(
        prefix = "bootfather.plugins.social-sso",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class EnterpriseBotNotifier {

    private static final Set<String> SUPPORTED_BOT_CHANNELS = Set.of("WECOM", "DINGTALK", "FEISHU");

    private final ObjectMapper objectMapper;
    private final SocialSsoPluginProperties properties;
    private final OutboundUrlGuard outboundUrlGuard;

    public EnterpriseBotNotifier(ObjectMapper objectMapper, SocialSsoPluginProperties properties) {
        this(objectMapper, properties, OutboundUrlGuard.strictDefault());
    }

    @Autowired
    public EnterpriseBotNotifier(ObjectMapper objectMapper,
                                 SocialSsoPluginProperties properties,
                                 ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        this(objectMapper, properties,
                outboundUrlGuardProvider == null
                        ? OutboundUrlGuard.strictDefault()
                        : outboundUrlGuardProvider.getIfAvailable(OutboundUrlGuard::strictDefault));
    }

    public EnterpriseBotNotifier(ObjectMapper objectMapper,
                                 SocialSsoPluginProperties properties,
                                 OutboundUrlGuard outboundUrlGuard) {
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.outboundUrlGuard = outboundUrlGuard == null ? OutboundUrlGuard.strictDefault() : outboundUrlGuard;
    }

    /**
     * 按目标渠道协议格式封装 Markdown 卡片并推送至企业群机器人 Webhook。
     *
     * @param channelCode     机器人渠道（WECOM / DINGTALK / FEISHU）
     * @param webhookUrl      机器人 Webhook 地址（支持 {@code mock://} 离线确定性仿真）
     * @param title           卡片标题
     * @param markdownContent Markdown 正文
     * @return 推送结果回执
     */
    public BotNotifyResult sendMarkdownCard(String channelCode,
                                            String webhookUrl,
                                            String title,
                                            String markdownContent) {
        String normalizedChannel = normalizeBotChannel(channelCode);
        if (webhookUrl == null || webhookUrl.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "webhookUrl 机器人地址不能为空");
        }
        String safeTitle = (title == null || title.isBlank()) ? "BootFather 平台通知" : title.trim();
        String safeContent = (markdownContent == null || markdownContent.isBlank()) ? safeTitle : markdownContent.trim();

        Map<String, Object> payload = buildChannelPayload(normalizedChannel, safeTitle, safeContent);
        String payloadJson = objectMapper.writeValueAsString(payload);
        String trimmedUrl = webhookUrl.trim();

        if (trimmedUrl.toLowerCase(Locale.ROOT).startsWith("mock://")) {
            return new BotNotifyResult(
                    normalizedChannel,
                    trimmedUrl,
                    true,
                    true,
                    200,
                    payloadJson,
                    "mock:// 离线模拟机器人卡片推送成功"
            );
        }

        // 防 SSRF：所有真实出站 Webhook 在发起 HTTP POST 前必须通过统一出站 URL 安全守卫与 DNS 固定解析工厂校验
        URI safeUri = outboundUrlGuard.validateAndParse(trimmedUrl, "企业群机器人 Webhook");

        int timeout = properties == null ? 10 : Math.min(60, Math.max(2, properties.getBotTimeoutSeconds()));
        RestClient client = RestClient.builder()
                .requestFactory(SafeOutboundHttpFactory.createRequestFactory(
                        outboundUrlGuard, "企业群机器人 Webhook", Duration.ofSeconds(timeout)))
                .build();

        String maskedUrl = maskWebhookUrl(trimmedUrl);
        try {
            ResponseEntity<String> response = client.post()
                    .uri(safeUri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payloadJson)
                    .retrieve()
                    .toEntity(String.class);

            int statusCode = response.getStatusCode().value();
            String respBody = response.getBody() == null ? "" : response.getBody();
            boolean delivered = statusCode >= 200 && statusCode < 300;
            return new BotNotifyResult(
                    normalizedChannel,
                    maskedUrl,
                    delivered,
                    false,
                    statusCode,
                    respBody,
                    delivered ? "企业群机器人卡片推送成功" : "企业群机器人返回非 2xx 状态码: " + statusCode
            );
        } catch (Exception ex) {
            String safeErr = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            safeErr = safeErr.replace(trimmedUrl, maskedUrl);
            int queryIdx = trimmedUrl.indexOf('?');
            if (queryIdx > 0 && queryIdx + 1 < trimmedUrl.length()) {
                safeErr = safeErr.replace(trimmedUrl.substring(queryIdx + 1), "***");
            }
            if (safeErr.length() > 240) {
                safeErr = safeErr.substring(0, 240);
            }
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "推送企业群机器人消息失败 [" + normalizedChannel + "]: " + safeErr, ex);
        }
    }

    private static String maskWebhookUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        String trimmed = rawUrl.trim();
        if (trimmed.toLowerCase(Locale.ROOT).startsWith("mock://")) {
            return trimmed;
        }
        int queryIdx = trimmed.indexOf('?');
        if (queryIdx > 0) {
            return trimmed.substring(0, queryIdx) + "?***";
        }
        int lastSlash = trimmed.lastIndexOf('/');
        if (lastSlash > 8 && trimmed.length() - lastSlash > 8) {
            return trimmed.substring(0, lastSlash + 1) + "***";
        }
        return trimmed;
    }

    private String normalizeBotChannel(String rawChannel) {
        if (rawChannel == null || rawChannel.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "channelCode 机器人渠道不能为空");
        }
        String normalized = rawChannel.trim().toUpperCase(Locale.ROOT);
        if (!SUPPORTED_BOT_CHANNELS.contains(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "不支持的群机器人渠道: " + rawChannel + "（仅支持 WECOM / DINGTALK / FEISHU）");
        }
        return normalized;
    }

    private Map<String, Object> buildChannelPayload(String channelCode, String title, String markdownContent) {
        return switch (channelCode) {
            case "WECOM" -> {
                Map<String, Object> markdown = new LinkedHashMap<>();
                markdown.put("content", "### " + title + "\n" + markdownContent);
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("msgtype", "markdown");
                body.put("markdown", markdown);
                yield body;
            }
            case "DINGTALK" -> {
                Map<String, Object> markdown = new LinkedHashMap<>();
                markdown.put("title", title);
                markdown.put("text", "### " + title + "\n" + markdownContent);
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("msgtype", "markdown");
                body.put("markdown", markdown);
                yield body;
            }
            case "FEISHU" -> {
                Map<String, Object> titleNode = new LinkedHashMap<>();
                titleNode.put("tag", "plain_text");
                titleNode.put("content", title);
                Map<String, Object> header = new LinkedHashMap<>();
                header.put("title", titleNode);
                Map<String, Object> element = new LinkedHashMap<>();
                element.put("tag", "markdown");
                element.put("content", markdownContent);
                Map<String, Object> card = new LinkedHashMap<>();
                card.put("header", header);
                card.put("elements", List.of(element));
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("msgtype", "interactive");
                body.put("card", card);
                yield body;
            }
            default -> throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "不支持的群机器人渠道: " + channelCode);
        };
    }

    public record BotNotifyResult(
            String channelCode,
            String webhookUrl,
            boolean delivered,
            boolean simulated,
            int httpStatus,
            String responseBody,
            String message
    ) {
    }
}
