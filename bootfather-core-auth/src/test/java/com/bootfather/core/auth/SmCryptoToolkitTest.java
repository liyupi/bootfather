package com.bootfather.core.auth;

import com.bootfather.core.auth.crypto.SmCryptoToolkit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 国密算法套件单元测试（SM3 摘要与口令拉伸、SM4-CBC 加解密、SM2 密钥对加解密与签名验签）。
 */
class SmCryptoToolkitTest {

    @Test
    @DisplayName("SM3 digest and salted password verification succeed deterministically")
    void sm3DigestAndPasswordHashWork() {
        String digest = SmCryptoToolkit.sm3Hex("BootFather-Clean-Room");
        assertThat(digest).hasSize(64);
        assertThat(digest).isEqualTo(SmCryptoToolkit.sm3Hex("BootFather-Clean-Room"));

        String hash1 = SmCryptoToolkit.hashPassword("Admin@2026!");
        String hash2 = SmCryptoToolkit.hashPassword("Admin@2026!");
        assertThat(hash1).startsWith("SM3$").isNotEqualTo(hash2);
        assertThat(SmCryptoToolkit.verifyPassword("Admin@2026!", hash1)).isTrue();
        assertThat(SmCryptoToolkit.verifyPassword("WrongPass@1", hash1)).isFalse();
    }

    @Test
    @DisplayName("SM4-CBC encrypts with random IV and decrypts cleanly")
    void sm4CbcRoundTripWorks() {
        String keyHex = "0123456789abcdef0123456789abcdef";
        String c1 = SmCryptoToolkit.sm4EncryptCbc("13800138000", keyHex);
        String c2 = SmCryptoToolkit.sm4EncryptCbc("13800138000", keyHex);
        assertThat(c1).isNotEqualTo(c2);
        assertThat(SmCryptoToolkit.sm4DecryptCbc(c1, keyHex)).isEqualTo("13800138000");
        assertThat(SmCryptoToolkit.sm4DecryptCbc(c2, keyHex)).isEqualTo("13800138000");
    }

    @Test
    @DisplayName("SM2 keypair supports encryption/decryption and SM3withSM2 signature verification")
    void sm2EncryptAndSignWork() {
        SmCryptoToolkit.Sm2KeyPair keyPair = SmCryptoToolkit.generateSm2KeyPair();
        String cipher = SmCryptoToolkit.sm2Encrypt("BootFather-Secret-Payload", keyPair.publicKeyHex());
        String plain = SmCryptoToolkit.sm2Decrypt(cipher, keyPair.privateKeyHex());
        assertThat(plain).isEqualTo("BootFather-Secret-Payload");

        String sig = SmCryptoToolkit.sm2Sign("audit-log-digest-2026", keyPair.privateKeyHex());
        assertThat(SmCryptoToolkit.sm2Verify("audit-log-digest-2026", sig, keyPair.publicKeyHex())).isTrue();
        assertThat(SmCryptoToolkit.sm2Verify("tampered-log", sig, keyPair.publicKeyHex())).isFalse();
    }
}
