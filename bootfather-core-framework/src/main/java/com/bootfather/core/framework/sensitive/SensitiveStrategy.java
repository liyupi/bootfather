package com.bootfather.core.framework.sensitive;

/**
 * 面向 Jackson 3 DTO 序列化输出的标准敏感字段脱敏策略枚举（满足等保三级与个人信息保护合规要求）。
 */
public enum SensitiveStrategy {

    /** 手机号脱敏：保留前 3 位与后 4 位（如 {@code 138****8000}）。 */
    PHONE {
        @Override
        public String mask(String raw) {
            if (isBlank(raw)) {
                return raw;
            }
            String trimmed = raw.trim();
            if (trimmed.length() < 4) {
                return "****";
            }
            if (trimmed.length() < 8) {
                return trimmed.substring(0, 2) + "****" + trimmed.substring(trimmed.length() - 2);
            }
            return trimmed.substring(0, 3) + "****" + trimmed.substring(trimmed.length() - 4);
        }
    },

    /** 身份证号脱敏：保留前 3 位与后 4 位，隐藏中间出生日期与校验段。 */
    ID_CARD {
        @Override
        public String mask(String raw) {
            if (isBlank(raw)) {
                return raw;
            }
            String trimmed = raw.trim();
            if (trimmed.length() >= 10) {
                int maskLen = trimmed.length() - 7;
                return trimmed.substring(0, 3) + "*".repeat(maskLen) + trimmed.substring(trimmed.length() - 4);
            }
            if (trimmed.length() >= 4) {
                return trimmed.charAt(0) + "*".repeat(trimmed.length() - 2) + trimmed.charAt(trimmed.length() - 1);
            }
            return "****";
        }
    },

    /** 电子邮箱脱敏：保留前缀前 1–2 位与完整域名后缀（如 {@code al***@bootfather.com}）。 */
    EMAIL {
        @Override
        public String mask(String raw) {
            if (isBlank(raw)) {
                return raw;
            }
            String trimmed = raw.trim();
            int atIndex = trimmed.indexOf('@');
            if (atIndex <= 0) {
                return NAME.mask(trimmed);
            }
            String local = trimmed.substring(0, atIndex);
            String domain = trimmed.substring(atIndex);
            if (local.length() == 1) {
                return "*" + domain;
            }
            if (local.length() == 2) {
                return local.charAt(0) + "*" + domain;
            }
            return local.substring(0, 2) + "***" + domain;
        }
    },

    /** 银行卡号脱敏：保留前 4 位与后 4 位（如 {@code 6222********1234}）。 */
    BANK_CARD {
        @Override
        public String mask(String raw) {
            if (isBlank(raw)) {
                return raw;
            }
            String trimmed = raw.trim();
            if (trimmed.length() < 9) {
                return "****";
            }
            int maskLen = Math.max(4, trimmed.length() - 8);
            return trimmed.substring(0, 4) + "*".repeat(maskLen) + trimmed.substring(trimmed.length() - 4);
        }
    },

    /** 详细地址脱敏：仅保留省市行政区划前缀，隐去门牌与楼栋明细。 */
    ADDRESS {
        @Override
        public String mask(String raw) {
            if (isBlank(raw)) {
                return raw;
            }
            String trimmed = raw.trim();
            if (trimmed.length() <= 2) {
                return "****";
            }
            int keep = trimmed.length() > 6 ? 6 : 2;
            return trimmed.substring(0, keep) + "****";
        }
    },

    /** 姓名脱敏：2 字保留姓氏（如 {@code 张*}），3 字及以上保留首尾字（如 {@code 欧**明}）。 */
    NAME {
        @Override
        public String mask(String raw) {
            if (isBlank(raw)) {
                return raw;
            }
            String trimmed = raw.trim();
            if (trimmed.length() == 1) {
                return "*";
            }
            if (trimmed.length() == 2) {
                return trimmed.charAt(0) + "*";
            }
            return trimmed.charAt(0) + "*".repeat(trimmed.length() - 2) + trimmed.charAt(trimmed.length() - 1);
        }
    };

    /**
     * 对原始明文执行当前策略对应的脱敏转换；空值或全空白字符串原样安全返回。
     *
     * @param raw 原始字符串
     * @return 脱敏后的安全字符串
     */
    public abstract String mask(String raw);

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }
}
