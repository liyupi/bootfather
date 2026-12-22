package com.bootfather.core.auth;

import com.bootfather.core.auth.security.LoginCaptchaService;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.RuntimeParamSeam;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 零宿主字体依赖矢量路径 SVG 登录算术验证码服务单元测试。
 */
class LoginCaptchaTest {

    @Test
    @DisplayName("Disabled captcha returns enabled=false and verifyOrThrow passes transparently")
    void disabledCaptchaIsTransparent() {
        SecurityBaselineProperties props = new SecurityBaselineProperties();
        props.setCaptchaEnabled(false);
        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "cap-off", 100, Duration.ofMinutes(2));
        LoginCaptchaService service = new LoginCaptchaService(cache, props);

        LoginCaptchaService.CaptchaChallenge challenge = service.generate();
        assertThat(challenge.enabled()).isFalse();
        service.verifyOrThrow(null, null);
    }

    @Test
    @DisplayName("Enabled SVG captcha renders vector <path> glyphs with zero <text> tags and blocks replay")
    void enabledCaptchaUsesVectorPathsOnlyAndBlocksReplay() {
        SecurityBaselineProperties props = new SecurityBaselineProperties();
        props.setCaptchaEnabled(true);
        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "cap-on", 100, Duration.ofMinutes(2));
        LoginCaptchaService service = new LoginCaptchaService(cache, props);

        LoginCaptchaService.CaptchaChallenge challenge = service.generate();
        assertThat(challenge.enabled()).isTrue();
        assertThat(challenge.captchaId()).isNotBlank();
        assertThat(challenge.imageBase64()).startsWith("data:image/svg+xml;base64,");

        String svg = new String(
                Base64.getDecoder().decode(challenge.imageBase64().substring("data:image/svg+xml;base64,".length())),
                StandardCharsets.UTF_8);
        assertThat(svg).contains("<path");
        assertThat(svg).doesNotContain("<text");
        assertThat(svg).doesNotContain("= ?");

        String answer = cache.get("auth:captcha:" + challenge.captchaId(), String.class).orElseThrow();

        // First verification with correct answer succeeds
        service.verifyOrThrow(challenge.captchaId(), answer);

        // Replay of the same captchaId must fail
        assertThatThrownBy(() -> service.verifyOrThrow(challenge.captchaId(), answer))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("验证码");

        // Wrong answer fails and immediately invalidates the challenge
        LoginCaptchaService.CaptchaChallenge second = service.generate();
        assertThatThrownBy(() -> service.verifyOrThrow(second.captchaId(), "999999"))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("验证码");
        assertThat(cache.get("auth:captcha:" + second.captchaId(), String.class)).isEmpty();
    }

    @Test
    @DisplayName("RuntimeParamSeam toggles security.captcha.enabled live without restarting service")
    @SuppressWarnings("unchecked")
    void runtimeParamSeamTogglesCaptchaLive() {
        SecurityBaselineProperties props = new SecurityBaselineProperties();
        props.setCaptchaEnabled(false);
        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "cap-live", 100, Duration.ofMinutes(2));

        AtomicReference<String> runtimeValue = new AtomicReference<>("false");
        RuntimeParamSeam seam = key -> LoginCaptchaService.PARAM_CAPTCHA_ENABLED.equals(key)
                ? Optional.ofNullable(runtimeValue.get()) : Optional.empty();
        ObjectProvider<RuntimeParamSeam> seamProvider = mock(ObjectProvider.class);
        when(seamProvider.getIfAvailable()).thenReturn(seam);

        LoginCaptchaService service = new LoginCaptchaService(cache, props, seamProvider);
        assertThat(service.isCaptchaActive()).isFalse();
        assertThat(service.generate().enabled()).isFalse();
        service.verifyOrThrow(null, null);

        // Toggle live to true via System Parameters
        runtimeValue.set("true");
        assertThat(service.isCaptchaActive()).isTrue();
        LoginCaptchaService.CaptchaChallenge activeChallenge = service.generate();
        assertThat(activeChallenge.enabled()).isTrue();
        assertThatThrownBy(() -> service.verifyOrThrow(null, null))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("验证码");

        // Toggle live back to false
        runtimeValue.set("false");
        assertThat(service.isCaptchaActive()).isFalse();
        service.verifyOrThrow(null, null);
    }
}
