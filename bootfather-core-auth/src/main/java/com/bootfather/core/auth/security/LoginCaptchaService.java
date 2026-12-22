package com.bootfather.core.auth.security;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.RuntimeParamSeam;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 零宿主字体依赖的登录矢量 SVG 算术图形验证码服务（满足等保防机刷且兼容无头 Linux/Alpine 容器）。
 *
 * <p>为何采用纯矢量 {@code <path>} 笔画字形而非 {@code <text>} 文本标签或 AWT 位图：
 * ① 彻底杜绝 {@code base64 -d | grep} 直接提取明文算式的绕过漏洞（SVG 中零 {@code <text>} 元素）；
 * ② 在精简版 Linux / Alpine / ARM64 Docker 镜像中无需 {@code libfontconfig} 或系统字体包，100% 稳定高清。</p>
 */
public class LoginCaptchaService {

    /** 运行时动态开关参数键（与 {@code bf_infra_param} 种子 722 对齐）。 */
    public static final String PARAM_CAPTCHA_ENABLED = "security.captcha.enabled";

    private static final Duration CAPTCHA_TTL = Duration.ofSeconds(120);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String[] GLYPH_PALETTE = {
            "#0f172a", "#1e293b", "#1d4ed8", "#0f766e", "#7c2d12", "#4338ca"
    };

    /**
     * 归一化 (0..10 x 0..16) 矢量笔画字形表（纯几何坐标路径，无任何文本字符暴露）。
     */
    private static final Map<Character, String> VECTOR_GLYPHS = Map.ofEntries(
            Map.entry('0', "M1 2 L9 2 L9 14 L1 14 Z M2 13 L8 3"),
            Map.entry('1', "M3 4 L6 1 L6 15 M3 15 L9 15"),
            Map.entry('2', "M1 4 L3 1 L8 1 L9 4 L9 7 L1 14 L10 14"),
            Map.entry('3', "M1 2 L9 2 L5 7 L9 9 L9 13 L6 15 L1 14"),
            Map.entry('4', "M8 15 L8 1 L1 10 L10 10"),
            Map.entry('5', "M9 2 L2 2 L1 7 L7 7 L9 10 L8 14 L2 15"),
            Map.entry('6', "M8 2 L3 2 L1 6 L1 13 L4 15 L8 14 L9 10 L6 8 L1 9"),
            Map.entry('7', "M1 2 L10 2 L4 15 M3 8 L8 8"),
            Map.entry('8', "M2 4 L5 1 L8 4 L5 8 L2 11 L5 15 L8 11 L5 8 Z"),
            Map.entry('9', "M9 7 L6 9 L2 8 L1 4 L4 1 L8 2 L9 7 L8 13 L3 15"),
            Map.entry('+', "M5 3 L5 13 M1 8 L9 8"),
            Map.entry('-', "M1 8 L9 8"),
            Map.entry('=', "M1 6 L9 6 M1 10 L9 10"),
            Map.entry('?', "M2 4 L4 1 L8 2 L9 5 L6 8 L5 10 M5 13 L5 15")
    );

    private final MultiLevelCacheService cacheService;
    private final SecurityBaselineProperties properties;
    private final ObjectProvider<RuntimeParamSeam> runtimeParamSeamProvider;

    public LoginCaptchaService(MultiLevelCacheService cacheService, SecurityBaselineProperties properties) {
        this(cacheService, properties, null);
    }

    public LoginCaptchaService(MultiLevelCacheService cacheService,
                               SecurityBaselineProperties properties,
                               ObjectProvider<RuntimeParamSeam> runtimeParamSeamProvider) {
        this.cacheService = cacheService;
        this.properties = properties;
        this.runtimeParamSeamProvider = runtimeParamSeamProvider;
    }

    /**
     * 判断当前登录图形验证码是否处于激活状态。
     *
     * <p>优先经 {@link RuntimeParamSeam} 读取系统参数 {@code security.captcha.enabled}，
     * 使管理员可在系统参数页面免重启实时开关验证码；未配置或运行时参数服务不可用时安全回退至静态属性。</p>
     *
     * @return 激活返回 {@code true}
     */
    public boolean isCaptchaActive() {
        boolean fallback = properties.isCaptchaEnabled();
        if (runtimeParamSeamProvider == null) {
            return fallback;
        }
        RuntimeParamSeam seam = runtimeParamSeamProvider.getIfAvailable();
        if (seam == null) {
            return fallback;
        }
        try {
            return seam.getBoolean(PARAM_CAPTCHA_ENABLED, fallback);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    /**
     * 生成一次性登录算术验证码挑战；若未开启开关则直接返回 {@code enabled=false}。
     *
     * @return 验证码挑战载荷
     */
    public CaptchaChallenge generate() {
        if (!isCaptchaActive()) {
            return new CaptchaChallenge(false, "", "", 0L);
        }
        int a = 1 + RANDOM.nextInt(19);
        int b = 1 + RANDOM.nextInt(9);
        boolean plus = RANDOM.nextBoolean();
        int answer;
        String expression;
        if (plus) {
            answer = a + b;
            expression = a + " + " + b + " = ?";
        } else {
            int high = Math.max(a, b);
            int low = Math.min(a, b);
            answer = high - low;
            expression = high + " - " + low + " = ?";
        }

        String captchaId = UUID.randomUUID().toString().replace("-", "");
        cacheService.put(cacheKey(captchaId), String.valueOf(answer), CAPTCHA_TTL);
        String svgDataUri = renderSvgDataUri(expression);
        return new CaptchaChallenge(true, captchaId, svgDataUri, CAPTCHA_TTL.toSeconds());
    }

    /**
     * 校验登录验证码并立即一次性消费销毁（防重放攻击）；开关关闭时自动放行。
     *
     * @param captchaId   验证码唯一标识
     * @param captchaCode 用户输入答案
     */
    public void verifyOrThrow(String captchaId, String captchaCode) {
        if (!isCaptchaActive()) {
            return;
        }
        if (captchaId == null || captchaId.isBlank() || captchaCode == null || captchaCode.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "请输入图形验证码");
        }
        String key = cacheKey(captchaId.trim());
        // 原子读取并删除一次性验证码（Redis getAndDelete / 本地原子 remove），杜绝并发重放同一 captchaId
        Optional<String> expectedOpt = cacheService.getAndDelete(key, String.class);
        if (expectedOpt.isEmpty() || !expectedOpt.get().equalsIgnoreCase(captchaCode.trim())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "图形验证码错误或已过期，请刷新重试");
        }
    }

    private String renderSvgDataUri(String expr) {
        String compact = expr.replace(" ", "");
        int width = 148;
        int height = 44;
        StringBuilder svg = new StringBuilder(1024);
        svg.append("<svg xmlns='http://www.w3.org/2000/svg' width='").append(width)
                .append("' height='").append(height)
                .append("' viewBox='0 0 ").append(width).append(' ').append(height).append("'>");
        svg.append("<rect width='").append(width).append("' height='").append(height)
                .append("' rx='8' fill='#f1f5f9'/>");

        // 背景随机贝塞尔干扰弧线
        String[] noiseColors = {"#94a3b8", "#38bdf8", "#a78bfa"};
        for (String color : noiseColors) {
            int y1 = 6 + RANDOM.nextInt(height - 12);
            int y2 = 6 + RANDOM.nextInt(height - 12);
            int cx = 36 + RANDOM.nextInt(width - 72);
            int cy = 4 + RANDOM.nextInt(height - 8);
            svg.append("<path d='M4 ").append(y1)
                    .append(" Q ").append(cx).append(' ').append(cy)
                    .append(' ').append(width - 4).append(' ').append(y2)
                    .append("' stroke='").append(color)
                    .append("' stroke-width='1.2' fill='none' opacity='0.55'/>");
        }

        // 随机干扰微圆点
        for (int i = 0; i < 10; i++) {
            int dx = 8 + RANDOM.nextInt(width - 16);
            int dy = 6 + RANDOM.nextInt(height - 12);
            svg.append("<circle cx='").append(dx).append("' cy='").append(dy)
                    .append("' r='1.1' fill='#64748b' opacity='0.45'/>");
        }

        // 逐字形矢量路径渲染 + 随机偏转与微小抖动
        int count = Math.max(1, compact.length());
        int step = Math.min(20, (width - 20) / count);
        int startX = (width - step * count) / 2 + 2;
        for (int i = 0; i < compact.length(); i++) {
            char ch = compact.charAt(i);
            String pathData = VECTOR_GLYPHS.get(ch);
            if (pathData == null) {
                continue;
            }
            int tx = startX + i * step + RANDOM.nextInt(3) - 1;
            int ty = 13 + RANDOM.nextInt(5) - 2;
            int rot = RANDOM.nextInt(21) - 10;
            String color = GLYPH_PALETTE[RANDOM.nextInt(GLYPH_PALETTE.length)];
            svg.append("<path d='").append(jitterPath(pathData))
                    .append("' stroke='").append(color)
                    .append("' stroke-width='2.1' stroke-linecap='round' stroke-linejoin='round' fill='none'")
                    .append(" transform='translate(").append(tx).append(',').append(ty)
                    .append(") rotate(").append(rot).append(" 5 8)'/>");
        }

        svg.append("</svg>");
        String encoded = Base64.getEncoder().encodeToString(svg.toString().getBytes(StandardCharsets.UTF_8));
        return "data:image/svg+xml;base64," + encoded;
    }

    private String jitterPath(String template) {
        String[] tokens = template.split(" ");
        StringBuilder out = new StringBuilder(template.length() + 16);
        for (int i = 0; i < tokens.length; i++) {
            if (i > 0) {
                out.append(' ');
            }
            String token = tokens[i];
            if (!token.isEmpty() && Character.isDigit(token.charAt(0))) {
                double val = Double.parseDouble(token);
                double delta = (RANDOM.nextInt(7) - 3) * 0.15;
                out.append(String.format(java.util.Locale.ROOT, "%.1f", Math.max(0.0, val + delta)));
            } else {
                out.append(token);
            }
        }
        return out.toString();
    }

    private String cacheKey(String captchaId) {
        return "auth:captcha:" + captchaId;
    }

    /**
     * 登录图形验证码响应载荷。
     */
    public record CaptchaChallenge(
            boolean enabled,
            String captchaId,
            String imageBase64,
            long expiresInSeconds
    ) {
    }
}
