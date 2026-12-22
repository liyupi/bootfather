package com.bootfather.core.auth.security;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.util.Locale;
import java.util.Set;

/**
 * 等保三级强口令复杂度校验器。
 */
public class PasswordPolicyValidator {

    private static final Set<String> COMMON_WEAK_PASSWORDS = Set.of(
            "123456", "12345678", "password", "admin123", "qwerty123", "bootfather", "root1234"
    );

    private final SecurityBaselineProperties properties;

    public PasswordPolicyValidator(SecurityBaselineProperties properties) {
        this.properties = properties;
    }

    /**
     * 校验口令是否满足长度、字符种类与弱口令黑名单要求，不满足时抛出 {@link BootFatherException}。
     *
     * @param rawPassword 明文口令
     */
    public void validateOrThrow(String rawPassword) {
        if (rawPassword == null || rawPassword.length() < properties.getPasswordMinLength()) {
            throw new BootFatherException(StandardErrorCode.AUTH_WEAK_PASSWORD,
                    "密码长度不得少于 " + properties.getPasswordMinLength() + " 位");
        }
        if (COMMON_WEAK_PASSWORDS.contains(rawPassword.toLowerCase(Locale.ROOT))) {
            throw new BootFatherException(StandardErrorCode.AUTH_WEAK_PASSWORD, "禁止使用常见弱口令");
        }
        if (properties.isRequireComplexPassword()) {
            boolean hasUpper = rawPassword.chars().anyMatch(Character::isUpperCase);
            boolean hasLower = rawPassword.chars().anyMatch(Character::isLowerCase);
            boolean hasDigit = rawPassword.chars().anyMatch(Character::isDigit);
            boolean hasSpecial = rawPassword.chars().anyMatch(ch -> !Character.isLetterOrDigit(ch));
            if (!(hasUpper && hasLower && hasDigit && hasSpecial)) {
                throw new BootFatherException(StandardErrorCode.AUTH_WEAK_PASSWORD,
                        "密码必须同时包含大写字母、小写字母、数字和特殊符号");
            }
        }
    }
}
