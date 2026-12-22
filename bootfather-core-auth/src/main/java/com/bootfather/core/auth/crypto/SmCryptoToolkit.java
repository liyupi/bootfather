package com.bootfather.core.auth.crypto;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Security;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import org.bouncycastle.asn1.gm.GMNamedCurves;
import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.BufferedBlockCipher;
import org.bouncycastle.crypto.digests.SM3Digest;
import org.bouncycastle.crypto.engines.SM2Engine;
import org.bouncycastle.crypto.engines.SM4Engine;
import org.bouncycastle.crypto.modes.CBCBlockCipher;
import org.bouncycastle.crypto.paddings.PaddedBufferedBlockCipher;
import org.bouncycastle.crypto.params.ECDomainParameters;
import org.bouncycastle.crypto.params.ECPrivateKeyParameters;
import org.bouncycastle.crypto.params.ECPublicKeyParameters;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.crypto.params.ParametersWithIV;
import org.bouncycastle.crypto.params.ParametersWithRandom;
import org.bouncycastle.crypto.signers.SM2Signer;
import org.bouncycastle.jcajce.provider.asymmetric.ec.BCECPrivateKey;
import org.bouncycastle.jcajce.provider.asymmetric.ec.BCECPublicKey;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.math.ec.ECPoint;

/**
 * 国密密码学工具套件（SM2 非对称加解密与签名、SM3 摘要与加盐口令、SM4-CBC 敏感字段对称加密）。
 *
 * <p>基于 BouncyCastle 原生密码学原语 100% 独立实现，满足等保三级敏感数据落库加密与防彩虹表哈希要求。</p>
 */
public final class SmCryptoToolkit {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();
    private static final int SM4_BLOCK_SIZE = 16;
    private static final int PASSWORD_ITERATIONS = 10_000;
    private static final String PASSWORD_SCHEME_PREFIX = "SM3$";

    private static final ECDomainParameters SM2_DOMAIN_PARAMS;

    static {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
        X9ECParameters ecParams = GMNamedCurves.getByName("sm2p256v1");
        SM2_DOMAIN_PARAMS = new ECDomainParameters(
                ecParams.getCurve(), ecParams.getG(), ecParams.getN(), ecParams.getH());
    }

    private SmCryptoToolkit() {
    }

    /**
     * 计算字节数组的国密 SM3 摘要（32 字节 / 64 位十六进制）。
     *
     * @param input 原始字节
     * @return 小写十六进制 SM3 摘要
     */
    public static String sm3Hex(byte[] input) {
        SM3Digest digest = new SM3Digest();
        digest.update(input, 0, input.length);
        byte[] output = new byte[digest.getDigestSize()];
        digest.doFinal(output, 0);
        return HEX.formatHex(output);
    }

    /**
     * 计算 UTF-8 字符串的国密 SM3 摘要。
     *
     * @param text 明文
     * @return 小写十六进制 SM3 摘要
     */
    public static String sm3Hex(String text) {
        return sm3Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 生成高强度加盐拉伸 SM3 口令哈希（格式：{@code SM3$<iterations>$<saltHex>$<digestHex>}）。
     *
     * @param rawPassword 明文口令
     * @return 可安全落库的加盐哈希串
     */
    public static String hashPassword(String rawPassword) {
        byte[] salt = new byte[16];
        SECURE_RANDOM.nextBytes(salt);
        byte[] derived = stretchSm3(rawPassword.getBytes(StandardCharsets.UTF_8), salt, PASSWORD_ITERATIONS);
        return PASSWORD_SCHEME_PREFIX + PASSWORD_ITERATIONS + "$"
                + HEX.formatHex(salt) + "$" + HEX.formatHex(derived);
    }

    /**
     * 使用常量时间比对校验明文口令与 SM3 加盐哈希是否一致（防时序侧信道攻击）。
     *
     * @param rawPassword 明文口令
     * @param storedHash  库中存储的哈希串
     * @return 匹配返回 {@code true}
     */
    public static boolean verifyPassword(String rawPassword, String storedHash) {
        if (rawPassword == null || storedHash == null || !storedHash.startsWith(PASSWORD_SCHEME_PREFIX)) {
            return false;
        }
        String[] parts = storedHash.split("\\$");
        if (parts.length != 4) {
            return false;
        }
        final int iterations;
        final byte[] salt;
        final byte[] expected;
        try {
            iterations = Integer.parseInt(parts[1]);
            salt = HEX.parseHex(parts[2]);
            expected = HEX.parseHex(parts[3]);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        if (iterations < 1 || iterations > 1_000_000 || salt.length == 0 || expected.length != 32) {
            return false;
        }
        byte[] actual = stretchSm3(rawPassword.getBytes(StandardCharsets.UTF_8), salt, iterations);
        return MessageDigest.isEqual(expected, actual);
    }

    /**
     * 使用 SM4-CBC + PKCS7 填充加密敏感文本（自动生成随机 16 字节 IV 并前置拼接后 Base64 输出）。
     *
     * @param plainText 明文（如手机号、身份证号、API 密钥）
     * @param hexKey32  32 位十六进制（128 bit）SM4 密钥
     * @return Base64(IV || CipherText)
     */
    public static String sm4EncryptCbc(String plainText, String hexKey32) {
        if (plainText == null) {
            return null;
        }
        byte[] key = validateSm4Key(hexKey32);
        byte[] iv = new byte[SM4_BLOCK_SIZE];
        SECURE_RANDOM.nextBytes(iv);
        byte[] cipherBytes = runSm4Cbc(true, key, iv, plainText.getBytes(StandardCharsets.UTF_8));
        byte[] combined = new byte[SM4_BLOCK_SIZE + cipherBytes.length];
        System.arraycopy(iv, 0, combined, 0, SM4_BLOCK_SIZE);
        System.arraycopy(cipherBytes, 0, combined, SM4_BLOCK_SIZE, cipherBytes.length);
        return Base64.getEncoder().encodeToString(combined);
    }

    /**
     * 解密由 {@link #sm4EncryptCbc(String, String)} 生成的密文。
     *
     * @param base64Cipher Base64 密文
     * @param hexKey32     32 位十六进制 SM4 密钥
     * @return 解密后的明文
     */
    public static String sm4DecryptCbc(String base64Cipher, String hexKey32) {
        if (base64Cipher == null) {
            return null;
        }
        byte[] key = validateSm4Key(hexKey32);
        byte[] combined = Base64.getDecoder().decode(base64Cipher);
        if (combined.length <= SM4_BLOCK_SIZE) {
            throw new IllegalArgumentException("Invalid SM4 ciphertext payload");
        }
        byte[] iv = Arrays.copyOfRange(combined, 0, SM4_BLOCK_SIZE);
        byte[] cipherBytes = Arrays.copyOfRange(combined, SM4_BLOCK_SIZE, combined.length);
        byte[] plainBytes = runSm4Cbc(false, key, iv, cipherBytes);
        return new String(plainBytes, StandardCharsets.UTF_8);
    }

    /**
     * 生成国密 SM2 非对称密钥对（十六进制编码公钥与私钥）。
     *
     * @return SM2 密钥对
     */
    public static Sm2KeyPair generateSm2KeyPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC", BouncyCastleProvider.PROVIDER_NAME);
            kpg.initialize(new ECGenParameterSpec("sm2p256v1"), SECURE_RANDOM);
            KeyPair pair = kpg.generateKeyPair();
            BCECPrivateKey priv = (BCECPrivateKey) pair.getPrivate();
            BCECPublicKey pub = (BCECPublicKey) pair.getPublic();
            String pubHex = HEX.formatHex(pub.getQ().getEncoded(false));
            String privHex = String.format("%064x", priv.getD());
            return new Sm2KeyPair(pubHex, privHex);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to generate SM2 key pair", ex);
        }
    }

    /**
     * 使用 SM2 公钥加密数据（C1C3C2 标准模式）。
     *
     * @param plainText    明文
     * @param publicKeyHex 非压缩公钥十六进制串
     * @return 十六进制密文
     */
    public static String sm2Encrypt(String plainText, String publicKeyHex) {
        try {
            ECPoint point = SM2_DOMAIN_PARAMS.getCurve().decodePoint(HEX.parseHex(publicKeyHex));
            ECPublicKeyParameters pubParams = new ECPublicKeyParameters(point, SM2_DOMAIN_PARAMS);
            SM2Engine engine = new SM2Engine(SM2Engine.Mode.C1C3C2);
            engine.init(true, new ParametersWithRandom(pubParams, SECURE_RANDOM));
            byte[] data = plainText.getBytes(StandardCharsets.UTF_8);
            return HEX.formatHex(engine.processBlock(data, 0, data.length));
        } catch (Exception ex) {
            throw new IllegalStateException("SM2 encryption failed", ex);
        }
    }

    /**
     * 使用 SM2 私钥解密数据（C1C3C2 标准模式）。
     *
     * @param cipherHex     十六进制密文
     * @param privateKeyHex 私钥十六进制串
     * @return 明文
     */
    public static String sm2Decrypt(String cipherHex, String privateKeyHex) {
        try {
            ECPrivateKeyParameters privParams = new ECPrivateKeyParameters(
                    new BigInteger(privateKeyHex, 16), SM2_DOMAIN_PARAMS);
            SM2Engine engine = new SM2Engine(SM2Engine.Mode.C1C3C2);
            engine.init(false, privParams);
            byte[] cipher = HEX.parseHex(cipherHex);
            return new String(engine.processBlock(cipher, 0, cipher.length), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("SM2 decryption failed", ex);
        }
    }

    /**
     * 使用 SM2 私钥对消息生成 SM3withSM2 数字签名。
     *
     * @param message       原文
     * @param privateKeyHex 私钥十六进制串
     * @return 十六进制签名
     */
    public static String sm2Sign(String message, String privateKeyHex) {
        try {
            ECPrivateKeyParameters privParams = new ECPrivateKeyParameters(
                    new BigInteger(privateKeyHex, 16), SM2_DOMAIN_PARAMS);
            SM2Signer signer = new SM2Signer();
            signer.init(true, new ParametersWithRandom(privParams, SECURE_RANDOM));
            byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
            signer.update(bytes, 0, bytes.length);
            return HEX.formatHex(signer.generateSignature());
        } catch (Exception ex) {
            throw new IllegalStateException("SM2 signing failed", ex);
        }
    }

    /**
     * 使用 SM2 公钥验签。
     *
     * @param message      原文
     * @param signatureHex 十六进制签名
     * @param publicKeyHex 公钥十六进制串
     * @return 验签通过返回 {@code true}
     */
    public static boolean sm2Verify(String message, String signatureHex, String publicKeyHex) {
        try {
            ECPoint point = SM2_DOMAIN_PARAMS.getCurve().decodePoint(HEX.parseHex(publicKeyHex));
            ECPublicKeyParameters pubParams = new ECPublicKeyParameters(point, SM2_DOMAIN_PARAMS);
            SM2Signer signer = new SM2Signer();
            signer.init(false, pubParams);
            byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
            signer.update(bytes, 0, bytes.length);
            return signer.verifySignature(HEX.parseHex(signatureHex));
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * SM2 密钥对值对象。
     *
     * @param publicKeyHex  非压缩公钥十六进制
     * @param privateKeyHex 私钥十六进制
     */
    public record Sm2KeyPair(String publicKeyHex, String privateKeyHex) {
    }

    private static byte[] stretchSm3(byte[] password, byte[] salt, int iterations) {
        SM3Digest digest = new SM3Digest();
        byte[] state = new byte[digest.getDigestSize()];
        digest.update(salt, 0, salt.length);
        digest.update(password, 0, password.length);
        digest.doFinal(state, 0);
        for (int i = 1; i < iterations; i++) {
            digest.update(state, 0, state.length);
            digest.update(salt, 0, salt.length);
            digest.doFinal(state, 0);
        }
        return state;
    }

    private static byte[] validateSm4Key(String hexKey32) {
        String normalized = hexKey32 == null ? null : hexKey32.trim();
        if (normalized == null || normalized.length() != 32) {
            throw new IllegalArgumentException("SM4 key must be a 32-character hex string (128-bit)");
        }
        return HEX.parseHex(normalized);
    }

    private static byte[] runSm4Cbc(boolean encrypt, byte[] key, byte[] iv, byte[] input) {
        try {
            BufferedBlockCipher cipher = new PaddedBufferedBlockCipher(
                    CBCBlockCipher.newInstance(new SM4Engine()));
            cipher.init(encrypt, new ParametersWithIV(new KeyParameter(key), iv));
            byte[] buffer = new byte[cipher.getOutputSize(input.length)];
            int len = cipher.processBytes(input, 0, input.length, buffer, 0);
            len += cipher.doFinal(buffer, len);
            return Arrays.copyOf(buffer, len);
        } catch (Exception ex) {
            throw new IllegalStateException("SM4 CBC operation failed", ex);
        }
    }
}
