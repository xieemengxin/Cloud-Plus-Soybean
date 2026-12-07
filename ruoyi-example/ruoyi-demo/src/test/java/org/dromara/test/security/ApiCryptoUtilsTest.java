package org.dromara.test.security;

import org.dromara.common.encrypt.utils.ApiCryptoUtils;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 接口加密第 2 版（X25519 + HKDF-SHA256 + AES-256-GCM）
 */
@Tag("dev")
class ApiCryptoUtilsTest {

    private static final HexFormat HEX = HexFormat.of();

    /**
     * RFC 7748 第 6.1 节的测试向量：由私钥推公钥、双方算出同一个共享密钥
     */
    @Test
    void rfc7748测试向量() {
        byte[] alicePriv = HEX.parseHex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a");
        byte[] bobPriv = HEX.parseHex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb");
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a",
            HEX.formatHex(ApiCryptoUtils.publicKeyOf(alicePriv)));
        assertEquals("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f",
            HEX.formatHex(ApiCryptoUtils.publicKeyOf(bobPriv)));
        // 服务端（Bob）用 Alice 的公钥派生会话密钥，应等于用 RFC 给出的共享密钥独立算出的 HKDF 结果
        byte[] alicePub = ApiCryptoUtils.publicKeyOf(alicePriv);
        byte[] bobPub = ApiCryptoUtils.publicKeyOf(bobPriv);
        byte[] shared = HEX.parseHex("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742");
        ApiCryptoUtils.SessionKeys keys = ApiCryptoUtils.deriveSessionKeys(bobPriv, bobPub, alicePub);
        byte[] salt = new byte[64];
        System.arraycopy(alicePub, 0, salt, 0, 32);
        System.arraycopy(bobPub, 0, salt, 32, 32);
        byte[] prk = hmac(salt, shared);
        assertArrayEquals(hmac(prk, concat(ApiCryptoUtils.INFO_REQUEST.getBytes(StandardCharsets.UTF_8), new byte[]{1})), keys.requestKey());
        assertArrayEquals(hmac(prk, concat(ApiCryptoUtils.INFO_RESPONSE.getBytes(StandardCharsets.UTF_8), new byte[]{1})), keys.responseKey());
        assertNotEquals(HEX.formatHex(keys.requestKey()), HEX.formatHex(keys.responseKey()));
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    @Test
    void 往返加解密() {
        byte[] key = new byte[32];
        key[0] = 1;
        String text = "{\"username\":\"admin\",\"password\":\"p@ss 中文\"}";
        String cipher = ApiCryptoUtils.encrypt(key, text.getBytes(StandardCharsets.UTF_8));
        assertEquals(text, new String(ApiCryptoUtils.decrypt(key, cipher), StandardCharsets.UTF_8));
        // 每次加密用随机 nonce，同样的明文得到不同的密文
        assertNotEquals(cipher, ApiCryptoUtils.encrypt(key, text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void 密文被改动或密钥不对都解不开() {
        byte[] key = new byte[32];
        String cipher = ApiCryptoUtils.encrypt(key, "hello".getBytes(StandardCharsets.UTF_8));
        byte[] raw = Base64.getDecoder().decode(cipher);
        raw[raw.length - 1] ^= 1;
        assertThrows(IllegalArgumentException.class,
            () -> ApiCryptoUtils.decrypt(key, Base64.getEncoder().encodeToString(raw)));
        byte[] other = new byte[32];
        other[0] = 9;
        assertThrows(IllegalArgumentException.class, () -> ApiCryptoUtils.decrypt(other, cipher));
        assertThrows(IllegalArgumentException.class, () -> ApiCryptoUtils.decrypt(key, "短"));
    }

    @Test
    void 拒绝格式不对和低阶点的公钥() {
        byte[] priv = HEX.parseHex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a");
        byte[] pub = ApiCryptoUtils.publicKeyOf(priv);
        assertThrows(IllegalArgumentException.class, () -> ApiCryptoUtils.decodeKey("YWJj", "k"));
        assertThrows(IllegalArgumentException.class, () -> ApiCryptoUtils.decodeKey("不是base64", "k"));
        // 全零公钥是低阶点，算出的共享密钥是全零，必须拒绝
        assertThrows(IllegalArgumentException.class,
            () -> ApiCryptoUtils.deriveSessionKeys(priv, pub, new byte[32]));
    }

}
