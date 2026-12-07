package org.dromara.common.encrypt.utils;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.NamedParameterSpec;
import java.security.spec.XECPrivateKeySpec;
import java.security.spec.XECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * 接口加密（第 2 版）：X25519 密钥交换 + HKDF-SHA256 派生 + AES-256-GCM。
 * <p>
 * 协议：
 * <ol>
 *     <li>服务端持有一把 X25519 私钥，前端只内置对应的公钥（前端不再有任何私钥）。</li>
 *     <li>前端每次请求临时生成一对 X25519 密钥，把临时公钥（32 字节，Base64）放在请求头里。</li>
 *     <li>双方用 X25519 算出同一个共享密钥，再用 HKDF-SHA256 派生出两把 32 字节的 AES 密钥：
 *     salt = 临时公钥 ‖ 服务端公钥，info 分别是 {@value #INFO_REQUEST} 和 {@value #INFO_RESPONSE}，请求和响应各用各的。</li>
 *     <li>请求体、响应体都用 AES-256-GCM 加密，格式为 Base64(12 字节随机 nonce ‖ 密文 ‖ 16 字节认证标签)。
 *     GCM 自带完整性校验，密文被改动会解密失败。</li>
 * </ol>
 * 生成密钥：{@code openssl genpkey -algorithm X25519 -out api.pem}，
 * 私钥 {@code openssl pkey -in api.pem -outform DER | tail -c 32 | base64}，
 * 公钥 {@code openssl pkey -in api.pem -pubout -outform DER | tail -c 32 | base64}。
 *
 * @author security-hardening
 */
public final class ApiCryptoUtils {

    /**
     * 请求方向的密钥派生标签
     */
    public static final String INFO_REQUEST = "api-encrypt-v2:request";

    /**
     * 响应方向的密钥派生标签
     */
    public static final String INFO_RESPONSE = "api-encrypt-v2:response";

    private static final int KEY_LENGTH = 32;
    private static final int NONCE_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * X25519 基点（u = 9），用私钥乘基点就是公钥
     */
    private static final byte[] BASE_POINT = new byte[KEY_LENGTH];

    static {
        BASE_POINT[0] = 9;
    }

    private ApiCryptoUtils() {
    }

    /**
     * 一次请求的两把会话密钥。
     *
     * @param requestKey  解密请求体用
     * @param responseKey 加密响应体用
     */
    public record SessionKeys(byte[] requestKey, byte[] responseKey) {
    }

    /**
     * 解析 Base64 编码的 32 字节 X25519 密钥。
     *
     * @param base64 Base64 文本
     * @param name   用于报错的名称
     * @return 32 字节原始密钥
     */
    public static byte[] decodeKey(String base64, String name) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(base64 == null ? "" : base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(name + " 不是合法的 Base64");
        }
        if (key.length != KEY_LENGTH) {
            throw new IllegalArgumentException(name + " 必须是 32 字节的 X25519 原始密钥（Base64 编码），当前 " + key.length + " 字节");
        }
        return key;
    }

    /**
     * 由私钥算出公钥。
     *
     * @param privateKey 32 字节私钥
     * @return 32 字节公钥
     */
    public static byte[] publicKeyOf(byte[] privateKey) {
        return x25519(privateKey, BASE_POINT);
    }

    /**
     * 服务端用自己的私钥和前端的临时公钥派生本次请求的会话密钥。
     *
     * @param serverPrivateKey 服务端私钥
     * @param serverPublicKey  服务端公钥
     * @param clientPublicKey  前端临时公钥
     * @return 会话密钥
     */
    public static SessionKeys deriveSessionKeys(byte[] serverPrivateKey, byte[] serverPublicKey, byte[] clientPublicKey) {
        byte[] shared = x25519(serverPrivateKey, clientPublicKey);
        byte[] salt = concat(clientPublicKey, serverPublicKey);
        byte[] prk = hmacSha256(salt, shared);
        Arrays.fill(shared, (byte) 0);
        return new SessionKeys(
            hkdfExpand(prk, INFO_REQUEST.getBytes(StandardCharsets.UTF_8)),
            hkdfExpand(prk, INFO_RESPONSE.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * AES-256-GCM 加密。
     *
     * @param key   32 字节密钥
     * @param plain 明文
     * @return Base64(nonce ‖ 密文 ‖ 标签)
     */
    public static String encrypt(byte[] key, byte[] plain) {
        try {
            byte[] nonce = new byte[NONCE_LENGTH];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, nonce));
            return Base64.getEncoder().encodeToString(concat(nonce, cipher.doFinal(plain)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("加密失败", e);
        }
    }

    /**
     * AES-256-GCM 解密，密文被改动或密钥不对都会失败。
     *
     * @param key    32 字节密钥
     * @param base64 Base64(nonce ‖ 密文 ‖ 标签)
     * @return 明文
     */
    public static byte[] decrypt(byte[] key, String base64) {
        try {
            byte[] data = Base64.getDecoder().decode(base64.trim());
            if (data.length < NONCE_LENGTH + TAG_BITS / 8) {
                throw new IllegalArgumentException("密文长度不对");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(TAG_BITS, data, 0, NONCE_LENGTH));
            return cipher.doFinal(data, NONCE_LENGTH, data.length - NONCE_LENGTH);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalArgumentException("解密失败", e);
        }
    }

    /**
     * X25519 标量乘（RFC 7748）。
     *
     * @param scalar 32 字节私钥
     * @param uRaw   32 字节对方公钥（小端 u 坐标）
     * @return 32 字节结果
     */
    private static byte[] x25519(byte[] scalar, byte[] uRaw) {
        try {
            KeyFactory kf = KeyFactory.getInstance("XDH");
            PrivateKey priv = kf.generatePrivate(new XECPrivateKeySpec(NamedParameterSpec.X25519, scalar));
            // 公钥是小端编码，RFC 7748 要求忽略最高位
            byte[] be = new byte[KEY_LENGTH];
            for (int i = 0; i < KEY_LENGTH; i++) {
                be[i] = uRaw[KEY_LENGTH - 1 - i];
            }
            be[0] &= 0x7f;
            PublicKey pub = kf.generatePublic(new XECPublicKeySpec(NamedParameterSpec.X25519, new BigInteger(1, be)));
            KeyAgreement ka = KeyAgreement.getInstance("XDH");
            ka.init(priv);
            ka.doPhase(pub, true);
            byte[] out = ka.generateSecret();
            // 低阶点会得到全零结果，拒绝
            boolean allZero = true;
            for (byte b : out) {
                allZero &= b == 0;
            }
            if (allZero) {
                throw new IllegalArgumentException("无效的公钥");
            }
            return out;
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("无效的公钥", e);
        }
    }

    /**
     * HKDF-Expand，只取一个分组（32 字节）。
     *
     * @param prk  HKDF-Extract 的结果
     * @param info 派生标签
     * @return 32 字节密钥
     */
    private static byte[] hkdfExpand(byte[] prk, byte[] info) {
        return hmacSha256(prk, concat(info, new byte[]{1}));
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

}
