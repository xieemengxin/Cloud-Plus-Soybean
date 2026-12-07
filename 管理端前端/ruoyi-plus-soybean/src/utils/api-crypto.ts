import { x25519 } from '@noble/curves/ed25519.js';
import { gcm } from '@noble/ciphers/aes.js';
import { hkdf } from '@noble/hashes/hkdf.js';
import { sha256 } from '@noble/hashes/sha2.js';
import { randomBytes } from '@noble/hashes/utils.js';

/**
 * 接口加密（第 2 版）：X25519 密钥交换 + HKDF-SHA256 + AES-256-GCM，和后端 ApiCryptoUtils 一一对应。
 *
 * 前端只内置服务端公钥（VITE_APP_API_PUBLIC_KEY），每次请求临时生成一对 X25519 密钥：
 * 临时公钥放在请求头里，双方各自算出同一个共享密钥，再派生出请求、响应各一把 AES 密钥。
 * 前端没有任何长期私钥，打包后的代码里也就没有能解密别人数据的东西。
 *
 * 不用 WebCrypto：它只在 HTTPS 或 localhost 下可用，内网 http 部署会直接报错。
 */

const INFO_REQUEST = 'api-encrypt-v2:request';
const INFO_RESPONSE = 'api-encrypt-v2:response';
const KEY_LENGTH = 32;
const NONCE_LENGTH = 12;

const encoder = new TextEncoder();
const decoder = new TextDecoder();

function toBase64(bytes: Uint8Array) {
  return btoa(Array.from(bytes, b => String.fromCharCode(b)).join(''));
}

function fromBase64(text: string) {
  return Uint8Array.from(atob(text.trim()), c => c.charCodeAt(0));
}

let serverPublicKey: Uint8Array | null = null;

function getServerPublicKey() {
  if (!serverPublicKey) {
    const raw = import.meta.env.VITE_APP_API_PUBLIC_KEY;
    if (!raw) {
      throw new Error('缺少接口加密公钥配置 VITE_APP_API_PUBLIC_KEY');
    }
    const key = fromBase64(raw);
    if (key.length !== KEY_LENGTH) {
      throw new Error('VITE_APP_API_PUBLIC_KEY 必须是 32 字节的 X25519 公钥（Base64）');
    }
    serverPublicKey = key;
  }
  return serverPublicKey;
}

export interface ApiCryptoSession {
  /** 放进加密请求头的临时公钥（Base64） */
  header: string;
  /** 加密请求体用 */
  requestKey: Uint8Array;
  /** 解密响应体用 */
  responseKey: Uint8Array;
}

/** 为一次请求创建加密会话 */
export function createApiCryptoSession(): ApiCryptoSession {
  const serverKey = getServerPublicKey();
  const secret = x25519.utils.randomSecretKey();
  const publicKey = x25519.getPublicKey(secret);
  const shared = x25519.getSharedSecret(secret, serverKey);
  const salt = new Uint8Array(KEY_LENGTH * 2);
  salt.set(publicKey, 0);
  salt.set(serverKey, KEY_LENGTH);
  const derive = (info: string) => hkdf(sha256, shared, salt, encoder.encode(info), KEY_LENGTH);
  const session: ApiCryptoSession = {
    header: toBase64(publicKey),
    requestKey: derive(INFO_REQUEST),
    responseKey: derive(INFO_RESPONSE)
  };
  secret.fill(0);
  shared.fill(0);
  return session;
}

/** AES-256-GCM 加密，输出 Base64(nonce ‖ 密文 ‖ 认证标签) */
export function encryptText(key: Uint8Array, text: string) {
  const nonce = randomBytes(NONCE_LENGTH);
  const cipherText = gcm(key, nonce).encrypt(encoder.encode(text));
  const out = new Uint8Array(NONCE_LENGTH + cipherText.length);
  out.set(nonce, 0);
  out.set(cipherText, NONCE_LENGTH);
  return toBase64(out);
}

/** AES-256-GCM 解密，密文被改动或密钥不对会抛错 */
export function decryptText(key: Uint8Array, text: string) {
  const data = fromBase64(text);
  return decoder.decode(gcm(key, data.subarray(0, NONCE_LENGTH)).decrypt(data.subarray(NONCE_LENGTH)));
}
