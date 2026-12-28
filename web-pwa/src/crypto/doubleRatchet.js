// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * PulseMesh Zero-Trust WebCrypto Engine:
 * - Signal-style Double Ratchet (`PMDR2:`) byte-compatible with Android DoubleRatchetEngine.kt
 * - ECDH P-256 + AES-256-GCM Direct Messages (`E2EE_ECDH_V2:`) with ZERO plaintext downgrades
 * - AES-256-GCM Tactical Broadcast Channels (`PM2:`)
 * - PBKDF2-HMAC-SHA256 Encrypted Account Vaults (`PV1:`)
 */

const SUBTLE = globalThis.crypto.subtle;
const encUtf8 = (s) => new TextEncoder().encode(String(s || ""));
const decUtf8 = (b) => new TextDecoder().decode(b);

export const DM_PREFIX_ECDH = "E2EE_ECDH_V2:";
export const DR_PREFIX_V3 = "PMDR3:";
export const DR_PREFIX = "PMDR2:";
export const CHANNEL_PREFIX_V3 = "PM3:";
export const CHANNEL_KEY_PREFIX = "PMCK3:";
export const CHANNEL_PREFIX = "PM2:";
export const VAULT_PREFIX_V3 = "PV3:";
export const VAULT_PREFIX = "PV2:";
export const VAULT_PREFIX_LEGACY = "PV1:";
export const MIN_VAULT_PASSPHRASE_LENGTH = 12;

const WEAK_COMMON_PASSPHRASES = new Set([
  "password1234", "password12345", "1234567890ab", "qwertyuiop12",
  "pulsemesh123", "letmein12345", "changeme1234", "admin1234567"
]);

export function isValidVaultPassphrase(raw) {
  const s = String(raw || "").trim();
  if (s.length < MIN_VAULT_PASSPHRASE_LENGTH || s.length > 128) return false;
  if (/^\d+$/.test(s)) return false;
  if (new Set(s).size < 4) return false;
  if (WEAK_COMMON_PASSPHRASES.has(s.toLowerCase())) return false;
  return true;
}

export function isValidRecoveryKey(raw) {
  const norm = String(raw || "").trim().toUpperCase().replace(/[^A-Z0-9]/g, "");
  return norm.startsWith("PMRK") && norm.length === 36 && /^[0-9A-F]{32}$/.test(norm.slice(4));
}

export function isStrongVaultDerivationSecret(raw) {
  return isValidVaultPassphrase(raw) || isValidRecoveryKey(raw);
}

const ECDH_KDF_INFO = "PULSEMESH_ECDH_HKDF_V2";
const DEFAULT_DM_AAD = encUtf8("PM_DM_V2");
const CHANNEL_AES_SALT = "PULSEMESH_CHANNEL_AES_V2:";
const CHANNEL_KEY_KDF_SALT_V3 = "PULSEMESH_CHANNEL_ENC_KEY_V3";
const CHANNEL_TOPIC_KDF_SALT_V3 = "PULSEMESH_CHANNEL_TOPIC_KDF_V3";
const CHANNEL_KDF_ITERATIONS = 210000;
const LEGACY_DEFAULT_CHANNEL_PASSPHRASE = "pulsemesh-tactical";
const DEFAULT_CHANNEL_AAD_V3 = encUtf8("PM_CHANNEL_V3");
const DEFAULT_CHANNEL_AAD_V2 = encUtf8("PM_CHANNEL_V2");
const DR_INIT_INFO = "PM_DR_INIT_RK";
const X3DH_INFO_V3 = "PULSEMESH_X3DH_P256_V3";
const DR_RK_INFO_V3 = "PULSEMESH_DR_RK_V3";
const DR_RK_INFO = "PULSEMESH_DR_RK_V2";
const PBKDF2_ITERATIONS = 600000;
const PBKDF2_LEGACY_ITERATIONS = 65536;
const MAX_SKIP = 100;

export function bytesToB64(bytes) {
  const arr = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  let bin = "";
  const chunk = 0x8000;
  for (let i = 0; i < arr.length; i += chunk) {
    bin += String.fromCharCode(...arr.subarray(i, i + chunk));
  }
  return btoa(bin);
}

export function b64ToBytes(b64) {
  const bin = atob(String(b64 || "").replace(/\s+/g, ""));
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

export async function sha256Bytes(data) {
  const buf = typeof data === "string" ? encUtf8(data) : data;
  return new Uint8Array(await SUBTLE.digest("SHA-256", buf));
}

export async function sha256LowerHex(data) {
  const digest = await sha256Bytes(data);
  return Array.from(digest, (b) => b.toString(16).padStart(2, "0")).join("");
}

export function format12HexFingerprint(hashBytes) {
  const hex = Array.from(new Uint8Array(hashBytes).slice(0, 6))
    .map((b) => b.toString(16).padStart(2, "0").toUpperCase())
    .join("");
  return `${hex.slice(0, 4)}-${hex.slice(4, 8)}-${hex.slice(8, 12)}`;
}

export async function generateIdentityKeyPair() {
  const kp = await SUBTLE.generateKey({ name: "ECDH", namedCurve: "P-256" }, true, ["deriveBits"]);
  const spki = new Uint8Array(await SUBTLE.exportKey("spki", kp.publicKey));
  const pkcs8 = new Uint8Array(await SUBTLE.exportKey("pkcs8", kp.privateKey));
  const privKeyB64 = bytesToB64(pkcs8);
  const pubKeyB64 = bytesToB64(spki);
  const fingerprint = format12HexFingerprint(await sha256Bytes(spki));
  return { privKeyB64, pubKeyB64, fingerprint };
}

export async function aesGcmEncryptB64(plainBytes, rawKeyBytesOrCryptoKey, aadBytes = null) {
  const key = rawKeyBytesOrCryptoKey instanceof Uint8Array
    ? await SUBTLE.importKey("raw", rawKeyBytesOrCryptoKey, { name: "AES-GCM" }, false, ["encrypt"])
    : rawKeyBytesOrCryptoKey;
  const iv = globalThis.crypto.getRandomValues(new Uint8Array(12));
  const params = aadBytes && aadBytes.length
    ? { name: "AES-GCM", iv, additionalData: aadBytes, tagLength: 128 }
    : { name: "AES-GCM", iv, tagLength: 128 };
  const ct = new Uint8Array(await SUBTLE.encrypt(params, key, plainBytes));
  const combined = new Uint8Array(12 + ct.length);
  combined.set(iv, 0);
  combined.set(ct, 12);
  return bytesToB64(combined);
}

export async function aesGcmDecryptBytes(b64, rawKeyBytesOrCryptoKey, aadBytes = null) {
  const combined = b64ToBytes(b64);
  if (combined.length <= 12) throw new Error("Ciphertext too short");
  const key = rawKeyBytesOrCryptoKey instanceof Uint8Array
    ? await SUBTLE.importKey("raw", rawKeyBytesOrCryptoKey, { name: "AES-GCM" }, false, ["decrypt"])
    : rawKeyBytesOrCryptoKey;
  const iv = combined.subarray(0, 12);
  const ct = combined.subarray(12);
  const params = aadBytes && aadBytes.length
    ? { name: "AES-GCM", iv, additionalData: aadBytes, tagLength: 128 }
    : { name: "AES-GCM", iv, tagLength: 128 };
  return new Uint8Array(await SUBTLE.decrypt(params, key, ct));
}

// =========================================================================
// CHANNEL AES & STRETCHED DOMAIN-SEPARATED TOPICS (PM3: + LEGACY PM2: READ)
// =========================================================================

const _channelKeyCache = new Map();
const _channelTopicCache = new Map();

/**
 * The same public app-wide channel key the Android app uses (TacticalE2eeManager.APP_WIDE_CHANNEL_KEY), so the
 * PWA lands in the same relay room as Android phones with no setup. It only lets phones find each other; it
 * does not keep that channel private from anyone running PulseMesh or from the relay.
 */
export const APP_WIDE_CHANNEL_KEY = "PMCK3:vrlL4A+QwIBtJRup+JhN4eg6qWY0Cl6Qmx6AwlTYaR8=";

/** The team passphrase or key when one is set, otherwise the app-wide key. */
export function effectiveChannelSecret(passphrase) {
  const s = String(passphrase || "").trim();
  return isValidChannelSecret(s) ? s : APP_WIDE_CHANNEL_KEY;
}

export function generateRandomChannelKey() {
  const raw = globalThis.crypto.getRandomValues(new Uint8Array(32));
  return CHANNEL_KEY_PREFIX + bytesToB64(raw);
}

export function isRandomChannelKey(secret) {
  const s = String(secret || "").trim();
  if (!s.startsWith(CHANNEL_KEY_PREFIX)) return false;
  try {
    return b64ToBytes(s.slice(CHANNEL_KEY_PREFIX.length)).length === 32;
  } catch {
    return false;
  }
}

export function isValidChannelSecret(secret) {
  const s = String(secret || "").trim();
  if (!s) return false;
  if (s.toLowerCase() === LEGACY_DEFAULT_CHANNEL_PASSPHRASE) return false;
  if (isRandomChannelKey(s)) return true;
  return s.length >= 8 && s.length <= 128;
}

async function deriveChannelKdfBytes(secret, saltLabel, outputBytes, iterations = CHANNEL_KDF_ITERATIONS) {
  const clean = String(secret || "").trim();
  if (!isValidChannelSecret(clean)) {
    throw new Error("Channel passphrase (8+ chars) or PMCK3: key required; default passphrase is forbidden");
  }
  if (isRandomChannelKey(clean)) {
    const raw32 = b64ToBytes(clean.slice(CHANNEL_KEY_PREFIX.length));
    return hkdfDeriveBytes(raw32, encUtf8(saltLabel), encUtf8(`PM_CHANNEL_RAW_V3:${saltLabel}`), outputBytes);
  }
  const baseKey = await SUBTLE.importKey("raw", encUtf8(clean), "PBKDF2", false, ["deriveBits"]);
  const bits = await SUBTLE.deriveBits(
    { name: "PBKDF2", salt: encUtf8(saltLabel), iterations, hash: "SHA-256" },
    baseKey,
    outputBytes * 8
  );
  return new Uint8Array(bits);
}

export async function deriveHashedNtfyTopic(passphrase) {
  const clean = String(passphrase || "").trim();
  if (!isValidChannelSecret(clean)) return "";
  if (_channelTopicCache.has(clean)) return _channelTopicCache.get(clean);
  const bytes = await deriveChannelKdfBytes(clean, CHANNEL_TOPIC_KDF_SALT_V3, 16);
  const topic = "pm3_" + Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("").slice(0, 24);
  _channelTopicCache.set(clean, topic);
  return topic;
}

export async function deriveChannelAesKeyBytes(passphrase) {
  const clean = String(passphrase || "").trim();
  if (!isValidChannelSecret(clean)) {
    throw new Error("Channel passphrase (8+ chars) or PMCK3: key required");
  }
  if (_channelKeyCache.has(clean)) return _channelKeyCache.get(clean);
  const bytes = await deriveChannelKdfBytes(clean, CHANNEL_KEY_KDF_SALT_V3, 32);
  _channelKeyCache.set(clean, bytes);
  return bytes;
}

export async function deriveChannelAesKey(passphrase) {
  const keyBytes = await deriveChannelAesKeyBytes(passphrase);
  return SUBTLE.importKey("raw", keyBytes, { name: "AES-GCM" }, false, ["encrypt", "decrypt"]);
}

async function deriveLegacyV2ChannelAesKey(passphrase) {
  const clean = String(passphrase || "").trim();
  if (!clean || clean.toLowerCase() === LEGACY_DEFAULT_CHANNEL_PASSPHRASE) {
    throw new Error("Legacy channel passphrase required");
  }
  const keyBytes = await sha256Bytes(CHANNEL_AES_SALT + clean);
  return SUBTLE.importKey("raw", keyBytes, { name: "AES-GCM" }, false, ["encrypt", "decrypt"]);
}

export async function encryptChannelPayload(jsonStr, passphrase) {
  const clean = String(passphrase || "").trim();
  if (!isValidChannelSecret(clean)) return "";
  const key = await deriveChannelAesKey(clean);
  return CHANNEL_PREFIX_V3 + (await aesGcmEncryptB64(encUtf8(jsonStr), key, DEFAULT_CHANNEL_AAD_V3));
}

export async function encryptLegacyV2ChannelForTest(jsonStr, passphrase) {
  const key = await deriveLegacyV2ChannelAesKey(passphrase);
  return CHANNEL_PREFIX + (await aesGcmEncryptB64(encUtf8(jsonStr), key, DEFAULT_CHANNEL_AAD_V2));
}

export async function decryptChannelPayload(envelope, passphrase) {
  const trimmed = String(envelope || "").trim();
  const clean = String(passphrase || "").trim();
  if (!clean || clean.toLowerCase() === LEGACY_DEFAULT_CHANNEL_PASSPHRASE) return null;
  if (trimmed.startsWith(CHANNEL_PREFIX_V3)) {
    if (!isValidChannelSecret(clean)) return null;
    try {
      const key = await deriveChannelAesKey(clean);
      const plain = await aesGcmDecryptBytes(trimmed.slice(CHANNEL_PREFIX_V3.length), key, DEFAULT_CHANNEL_AAD_V3);
      return decUtf8(plain);
    } catch {
      return null;
    }
  }
  if (trimmed.startsWith(CHANNEL_PREFIX)) {
    try {
      const key = await deriveLegacyV2ChannelAesKey(clean);
      const plain = await aesGcmDecryptBytes(trimmed.slice(CHANNEL_PREFIX.length), key, DEFAULT_CHANNEL_AAD_V2);
      return decUtf8(plain);
    } catch {
      return null;
    }
  }
  return null;
}

export async function derivePbkdf2VaultKeyWithDomain(domainPrefix, username, saltHex, secret, iterations = PBKDF2_ITERATIONS) {
  const norm = String(username || "").trim().replace(/^@/, "").toLowerCase();
  const saltBytes = encUtf8(`${domainPrefix}:${norm}:${saltHex}`);
  const baseKey = await SUBTLE.importKey("raw", encUtf8(secret), "PBKDF2", false, ["deriveKey"]);
  return SUBTLE.deriveKey(
    { name: "PBKDF2", salt: saltBytes, iterations, hash: "SHA-256" },
    baseKey,
    { name: "AES-GCM", length: 256 },
    true,
    ["encrypt", "decrypt"]
  );
}

export async function derivePbkdf2VaultKey(username, saltHex, secret, iterations = PBKDF2_ITERATIONS) {
  return derivePbkdf2VaultKeyWithDomain("PM_VAULT_V2", username, saltHex, secret, iterations);
}

export async function deriveVaultUnlockProof(username, secret) {
  const norm = String(username || "").trim().replace(/^@/, "").toLowerCase();
  const salt = `PM_UNLOCK_SALT_V3:${norm}`;
  const key = await derivePbkdf2VaultKey(norm, salt, String(secret || "").trim(), PBKDF2_ITERATIONS);
  const raw = new Uint8Array(await SUBTLE.exportKey("raw", key));
  return Array.from(raw, (b) => b.toString(16).padStart(2, "0")).join("");
}

export async function deriveLegacy100kVaultUnlockProof(username, secret) {
  const norm = String(username || "").trim().replace(/^@/, "").toLowerCase();
  const salt = `PM_UNLOCK_SALT_V3:${norm}`;
  const key = await derivePbkdf2VaultKey(norm, salt, String(secret || "").trim(), 100000);
  const raw = new Uint8Array(await SUBTLE.exportKey("raw", key));
  return Array.from(raw, (b) => b.toString(16).padStart(2, "0")).join("");
}

export async function hashVaultUnlockProof(unlockProof) {
  return sha256LowerHex(`PM_VAULT_PROOF_V3:${String(unlockProof || "").trim()}`);
}

function derToP1363(der) {
  if (der.length === 64 && der[0] !== 0x30) return der;
  if (der.length < 8 || der[0] !== 0x30) return null;
  let offset = 2;
  if (der[1] & 0x80) offset += der[1] & 0x7f;
  if (der[offset] !== 0x02) return null;
  const rLen = der[offset + 1];
  const rStart = offset + 2;
  const rBytes = der.slice(rStart, rStart + rLen);
  offset = rStart + rLen;
  if (der[offset] !== 0x02) return null;
  const sLen = der[offset + 1];
  const sStart = offset + 2;
  const sBytes = der.slice(sStart, sStart + sLen);

  const out = new Uint8Array(64);
  const copyPadded = (src, destOffset) => {
    const trimmed = src.length > 32 ? src.slice(src.length - 32) : src;
    out.set(trimmed, destOffset + (32 - trimmed.length));
  };
  copyPadded(rBytes, 0);
  copyPadded(sBytes, 32);
  return out;
}

export async function signMessageWithEcKey(privKeyB64, message) {
  const ecdhPriv = await SUBTLE.importKey(
    "pkcs8",
    b64ToBytes(privKeyB64),
    { name: "ECDH", namedCurve: "P-256" },
    true,
    ["deriveBits"]
  );
  const jwk = await SUBTLE.exportKey("jwk", ecdhPriv);
  delete jwk.key_ops;
  const ecdsaPriv = await SUBTLE.importKey(
    "jwk",
    jwk,
    { name: "ECDSA", namedCurve: "P-256" },
    false,
    ["sign"]
  );
  // A raw signature that starts with 0x30 is taken for DER by whoever verifies it (also 2.4.9): sign again then.
  let sig;
  do {
    sig = new Uint8Array(await SUBTLE.sign({ name: "ECDSA", hash: "SHA-256" }, ecdsaPriv, encUtf8(message)));
  } while (sig[0] === 0x30);
  return bytesToB64(sig);
}

export async function verifyEcSignature(pubSpkiB64, message, sigB64) {
  try {
    const pubBytes = b64ToBytes(pubSpkiB64);
    const sigP1363 = derToP1363(b64ToBytes(sigB64));
    if (!sigP1363) return false;
    const key = await SUBTLE.importKey(
      "spki",
      pubBytes,
      { name: "ECDSA", namedCurve: "P-256" },
      false,
      ["verify"]
    );
    return await SUBTLE.verify(
      { name: "ECDSA", hash: "SHA-256" },
      key,
      sigP1363,
      encUtf8(message)
    );
  } catch {
    return false;
  }
}

export function canonicalSignedPreKeyString(spkId, spkPublicKeyBase64) {
  return `PM_SPK_V3|${String(spkId || "").trim()}|${String(spkPublicKeyBase64 || "").trim()}`;
}

export async function generateSignedPreKey(identityPrivKeyB64, spkIdOverride = "", createdAtMs = Date.now()) {
  const kp = await generateIdentityKeyPair();
  let spkId = String(spkIdOverride || "").trim();
  if (!spkId) {
    const idBytes = globalThis.crypto.getRandomValues(new Uint8Array(4));
    spkId = Array.from(idBytes, (b) => b.toString(16).toUpperCase().padStart(2, "0")).join("");
  }
  const transcript = canonicalSignedPreKeyString(spkId, kp.pubKeyB64);
  const signatureBase64 = await signMessageWithEcKey(identityPrivKeyB64, transcript);
  return {
    spkId,
    publicKeyBase64: kp.pubKeyB64,
    privateKeyBase64: kp.privKeyB64,
    signatureBase64,
    createdAtMs
  };
}

export async function verifySignedPreKey(identityPublicKeyBase64, spkId, spkPublicKeyBase64, signatureBase64) {
  const cleanId = String(spkId || "").trim();
  if (!/^[A-Za-z0-9_-]{4,32}$/.test(cleanId)) return false;
  if (!identityPublicKeyBase64 || !spkPublicKeyBase64 || !signatureBase64) return false;
  const transcript = canonicalSignedPreKeyString(cleanId, spkPublicKeyBase64);
  return verifyEcSignature(identityPublicKeyBase64, transcript, signatureBase64);
}

export function buildKeyAnnouncePayload(identityPublicKeyBase64, signedPreKey = null) {
  const cleanIk = String(identityPublicKeyBase64 || "").trim();
  if (!signedPreKey || !signedPreKey.spkId || !signedPreKey.publicKeyBase64 || !signedPreKey.signatureBase64) {
    return cleanIk;
  }
  return JSON.stringify({
    v: 3,
    ik: cleanIk,
    spkId: signedPreKey.spkId,
    spkPub: signedPreKey.publicKeyBase64,
    spkSig: signedPreKey.signatureBase64
  });
}

export function parseKeyAnnouncePayload(rawPayload, fallbackSenderPubKey = "") {
  const trimmed = String(rawPayload || "").trim();
  if (trimmed.startsWith("{")) {
    try {
      const obj = JSON.parse(trimmed);
      const ik = String(obj.ik || fallbackSenderPubKey || "").trim();
      if (ik) {
        return {
          identityPublicKeyBase64: ik,
          spkId: String(obj.spkId || "").trim(),
          spkPublicKeyBase64: String(obj.spkPub || "").trim(),
          spkSignatureBase64: String(obj.spkSig || "").trim()
        };
      }
    } catch {}
  }
  const legacyIk = String(fallbackSenderPubKey || trimmed || "").trim();
  if (!legacyIk) return null;
  return { identityPublicKeyBase64: legacyIk, spkId: "", spkPublicKeyBase64: "", spkSignatureBase64: "" };
}

export async function encryptAccountVault(username, saltHex, secret, payloadObj) {
  const cleanSecret = String(secret || "").trim();
  if (!isStrongVaultDerivationSecret(cleanSecret)) {
    throw new Error(`Vault key derivation requires a strong passphrase (${MIN_VAULT_PASSPHRASE_LENGTH}+ chars, non-numeric) or a 128-bit Recovery Key`);
  }
  const norm = String(username || "").trim().replace(/^@/, "").toLowerCase();
  const key = await derivePbkdf2VaultKeyWithDomain("PM_VAULT_V3", norm, saltHex, cleanSecret, PBKDF2_ITERATIONS);
  const aad = encUtf8(`PM_VAULT_AAD_V3:${norm}:${saltHex}`);
  return VAULT_PREFIX_V3 + (await aesGcmEncryptB64(encUtf8(JSON.stringify(payloadObj)), key, aad));
}

export async function encryptLegacyV2VaultForTest(username, saltHex, legacySecret, payloadObj) {
  const norm = String(username || "").trim().replace(/^@/, "").toLowerCase();
  const key = await derivePbkdf2VaultKeyWithDomain("PM_VAULT_V2", norm, saltHex, String(legacySecret || "").trim(), PBKDF2_ITERATIONS);
  const aad = encUtf8(`PM_VAULT_V3:${norm}:${saltHex}`);
  return VAULT_PREFIX + (await aesGcmEncryptB64(encUtf8(JSON.stringify(payloadObj)), key, aad));
}

export async function decryptAccountVault(username, saltHex, secret, encVault) {
  const trimmed = String(encVault || "").trim();
  const norm = String(username || "").trim().replace(/^@/, "").toLowerCase();
  const cleanSecret = String(secret || "").trim();
  if (!saltHex || !cleanSecret) return null;
  const isV3 = trimmed.startsWith(VAULT_PREFIX_V3);
  const isV2 = trimmed.startsWith(VAULT_PREFIX);
  const isV1 = trimmed.startsWith(VAULT_PREFIX_LEGACY);
  if (!isV3 && !isV2 && !isV1) return null;
  try {
    const iters = isV1 ? PBKDF2_LEGACY_ITERATIONS : PBKDF2_ITERATIONS;
    const saltDomain = isV3 ? "PM_VAULT_V3" : "PM_VAULT_V2";
    const prefix = isV3 ? VAULT_PREFIX_V3 : isV2 ? VAULT_PREFIX : VAULT_PREFIX_LEGACY;
    const aad = isV3
      ? encUtf8(`PM_VAULT_AAD_V3:${norm}:${saltHex}`)
      : isV2
        ? encUtf8(`PM_VAULT_V3:${norm}:${saltHex}`)
        : null;
    const key = await derivePbkdf2VaultKeyWithDomain(saltDomain, norm, saltHex, cleanSecret, iters);
    const plain = await aesGcmDecryptBytes(trimmed.slice(prefix.length), key, aad);
    const obj = JSON.parse(decUtf8(plain));
    if (!obj.priv || !obj.pub || !obj.nid) return null;
    return obj;
  } catch {
    return null;
  }
}

// =========================================================================
// ECDH P-256 DIRECT MESSAGES (ZERO PLAINTEXT DOWNGRADE)
// =========================================================================

export async function ecdhSharedBits(myPrivB64, peerPubB64) {
  const priv = await SUBTLE.importKey("pkcs8", b64ToBytes(myPrivB64), { name: "ECDH", namedCurve: "P-256" }, false, ["deriveBits"]);
  const pub = await SUBTLE.importKey("spki", b64ToBytes(peerPubB64), { name: "ECDH", namedCurve: "P-256" }, false, []);
  return new Uint8Array(await SUBTLE.deriveBits({ name: "ECDH", public: pub }, priv, 256));
}

export async function deriveEcdhAesKey(myPrivB64, peerPubB64) {
  const shared = await ecdhSharedBits(myPrivB64, peerPubB64);
  const aesBytes = await hkdfDeriveBytes(shared, new Uint8Array(0), encUtf8(ECDH_KDF_INFO), 32);
  return SUBTLE.importKey("raw", aesBytes, { name: "AES-GCM" }, false, ["encrypt", "decrypt"]);
}

export async function encryptDmEcdh(plaintext, myPrivB64, peerPubB64) {
  if (!myPrivB64 || !peerPubB64) return null;
  try {
    const key = await deriveEcdhAesKey(myPrivB64, peerPubB64);
    return DM_PREFIX_ECDH + (await aesGcmEncryptB64(encUtf8(plaintext), key, DEFAULT_DM_AAD));
  } catch {
    return null;
  }
}

export async function decryptDmEcdh(payload, myPrivB64, peerPubB64) {
  const trimmed = String(payload || "").trim();
  if (!trimmed) return "";
  if (!trimmed.startsWith(DM_PREFIX_ECDH)) {
    return "[Encrypted / Key Verification Failed]";
  }
  if (!myPrivB64 || !peerPubB64) return "[E2EE DM - Key Exchange Pending]";
  try {
    const key = await deriveEcdhAesKey(myPrivB64, peerPubB64);
    const plain = await aesGcmDecryptBytes(trimmed.slice(DM_PREFIX_ECDH.length), key, DEFAULT_DM_AAD);
    return decUtf8(plain);
  } catch {
    return "[Encrypted / Key Verification Failed]";
  }
}

// =========================================================================
// DOUBLE RATCHET ENGINE (PMDR2: - EXACT PARITY WITH ANDROID)
// =========================================================================

// =========================================================================
// USERNAME INBOX ENVELOPES (PMU2: ephemeral-static ECDH + HKDF + AES-GCM), same wire format as Android
// =========================================================================

export const INBOX_PREFIX_PMU2 = "PMU2:";

export function normalizeInboxUsername(raw) {
  return String(raw || "").trim().replace(/^@+/, "").toLowerCase();
}

async function deriveInboxAesKey(myPrivB64, peerPubB64, username) {
  const shared = await ecdhSharedBits(myPrivB64, peerPubB64);
  const keyBytes = await hkdfDeriveBytes(
    shared,
    encUtf8(username),
    encUtf8(`PULSEMESH_INBOX_HKDF_V2:${username}`),
    32
  );
  return SUBTLE.importKey("raw", keyBytes, { name: "AES-GCM" }, false, ["encrypt", "decrypt"]);
}

export async function encryptInboxEnvelope(jsonString, recipientPubB64, recipientUsername) {
  const user = normalizeInboxUsername(recipientUsername);
  if (!recipientPubB64 || !user) return "";
  try {
    const eph = await generateIdentityKeyPair();
    const key = await deriveInboxAesKey(eph.privKeyB64, recipientPubB64, user);
    const aad = encUtf8(`PMU2:${user}:${eph.pubKeyB64}`);
    const cipher = await aesGcmEncryptB64(encUtf8(jsonString), key, aad);
    return `${INBOX_PREFIX_PMU2}${eph.pubKeyB64}:${cipher}`;
  } catch {
    return "";
  }
}

export async function decryptInboxEnvelope(envelope, myPrivB64, myUsername) {
  const trimmed = String(envelope || "").trim();
  if (!trimmed.startsWith(INBOX_PREFIX_PMU2) || !myPrivB64) return null;
  const user = normalizeInboxUsername(myUsername);
  const body = trimmed.slice(INBOX_PREFIX_PMU2.length);
  const sep = body.indexOf(":");
  if (sep <= 0 || sep >= body.length - 1) return null;
  const ephPub = body.slice(0, sep);
  try {
    const key = await deriveInboxAesKey(myPrivB64, ephPub, user);
    const plain = await aesGcmDecryptBytes(body.slice(sep + 1), key, encUtf8(`PMU2:${user}:${ephPub}`));
    return decUtf8(plain);
  } catch {
    return null;
  }
}

// ---------------------------------------------------------------------------
// Signed call signals (same header transcript as Android's SignedMeshPacketGuard)
// ---------------------------------------------------------------------------
async function sha256Hex(text) {
  const d = new Uint8Array(await SUBTLE.digest("SHA-256", encUtf8(text)));
  return Array.from(d, (b) => b.toString(16).padStart(2, "0")).join("");
}

/** `PM_HDR_V2|<ephemeral or node id>|<packet id>|<TYPE>|<timestamp>|<sha256 hex of payload>` */
export async function callHeaderTranscript(pkt) {
  const src = String(pkt.ep || pkt.srcEphemeralId || pkt.srcNodeId || pkt.srcId || "").trim();
  const id = String(pkt.packetId || pkt.id || "").trim();
  const type = String(pkt.type || pkt.t || "").trim().toUpperCase();
  const ts = Number(pkt.timestamp ?? pkt.ts ?? 0);
  const payload = String(pkt.payload ?? pkt.p ?? "");
  return `PM_HDR_V2|${src}|${id}|${type}|${ts}|${await sha256Hex(payload)}`;
}

export async function signCallHeader(privKeyB64, pkt) {
  if (!privKeyB64) return "";
  return signMessageWithEcKey(privKeyB64, await callHeaderTranscript(pkt));
}

export async function verifyCallHeader(pubKeyB64, pkt) {
  const sig = String(pkt.sig || pkt.headerSig || "");
  if (!pubKeyB64 || !sig) return false;
  return verifyEcSignature(pubKeyB64, await callHeaderTranscript(pkt), sig);
}

// ---------------------------------------------------------------------------
// Sealed call signals for the shared channel room (same format as Android's SealedSignal.kt)
// ---------------------------------------------------------------------------
export const SEALED_SIGNAL_TYPE = "SEALED_SIGNAL";
export const PRIVATE_SIGNAL_TYPES = new Set([
  "CALL_RING", "CALL_RINGING", "CALL_ACCEPT", "CALL_ACCEPT_ACK", "CALL_END", "CALL_DECLINE", "CALL_BUSY",
  "WEBRTC_SIGNAL", "RTC_OFFER", "RTC_ANSWER", "RTC_ICE"
]);

export function sealedNodeLabel(nodeId) {
  return "node-" + String(nodeId || "").trim().toLowerCase().replace(/^0x/, "").replace(/[^a-z0-9]/g, "").slice(0, 18);
}

/** Wraps a private call signal for the channel room, or returns null if it must not go there. */
export async function sealSignalForChannelRoom(inner, recipientPubB64) {
  const dst = String(inner?.dstNodeId || "");
  if (!dst || /^(ALL|BROADCAST)$/i.test(dst) || !recipientPubB64) return null;
  const envelope = await encryptInboxEnvelope(JSON.stringify(inner), recipientPubB64, sealedNodeLabel(dst));
  if (!envelope) return null;
  return {
    packetId: inner.packetId,
    srcNodeId: inner.srcNodeId,
    srcCallsign: inner.srcCallsign,
    dstNodeId: dst,
    type: SEALED_SIGNAL_TYPE,
    payload: envelope,
    ttl: inner.ttl ?? 7,
    hops: inner.hops ?? 0,
    timestamp: inner.timestamp || Date.now()
  };
}

/** The inner packet of a sealed signal addressed to us, or null. */
export async function openSealedSignal(sealed, myNodeId, myPrivB64) {
  const dst = sealed?.dstNodeId || sealed?.dstId || "";
  // A phone may address us by the four character form of our ID, and then seals under that label.
  const mine = sealedNodeLabel(myNodeId);
  const label = sealedNodeLabel(dst);
  if (label !== mine && !(label.length === 9 && mine.endsWith(label.slice(5)))) return null;
  const plain = await decryptInboxEnvelope(sealed.payload || sealed.p || "", myPrivB64, label);
  if (!plain || !plain.startsWith("{")) return null;
  try { return JSON.parse(plain); } catch { return null; }
}

async function hkdfDeriveBytes(ikmBytes, saltBytes, infoBytes, length = 32) {
  const baseKey = await SUBTLE.importKey("raw", ikmBytes, "HKDF", false, ["deriveBits"]);
  const bits = await SUBTLE.deriveBits(
    {
      name: "HKDF",
      hash: "SHA-256",
      salt: saltBytes && saltBytes.length ? saltBytes : new Uint8Array(0),
      info: infoBytes
    },
    baseKey,
    length * 8
  );
  return new Uint8Array(bits);
}

async function kdfRootKey(rootKeyBytes, dhOutBytes, protocolVersion = 2) {
  const infoStr = protocolVersion >= 3 ? DR_RK_INFO_V3 : DR_RK_INFO;
  const out = await hkdfDeriveBytes(dhOutBytes, rootKeyBytes, encUtf8(infoStr), 64);
  return [out.subarray(0, 32), out.subarray(32, 64)];
}

async function kdfChainKey(chainKeyBytes) {
  const macKey = await SUBTLE.importKey("raw", chainKeyBytes, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const msgKey = new Uint8Array(await SUBTLE.sign("HMAC", macKey, new Uint8Array([0x01])));
  const nextChain = new Uint8Array(await SUBTLE.sign("HMAC", macKey, new Uint8Array([0x02])));
  return [nextChain, msgKey];
}

function buildHeaderAad(dhPub, n, pn, extraAad = null) {
  const head = encUtf8(`PMDR2|${dhPub}|${n}|${pn}|`);
  if (!extraAad || !extraAad.length) return head;
  const out = new Uint8Array(head.length + extraAad.length);
  out.set(head, 0);
  out.set(extraAad, head.length);
  return out;
}

function buildHeaderAadV3(ikPub, ekPub, spkId, dhPub, n, pn, extraAad = null) {
  const head = encUtf8(`PMDR3|${ikPub || ""}|${ekPub || ""}|${spkId || ""}|${dhPub}|${n}|${pn}|`);
  if (!extraAad || !extraAad.length) return head;
  const out = new Uint8Array(head.length + extraAad.length);
  out.set(head, 0);
  out.set(extraAad, head.length);
  return out;
}

export async function deriveX3dhRootKeyInitiator(localIdentityPrivB64, peerIdentityPubB64, ephemeralPrivB64, peerSpkPubB64) {
  const dh1 = await ecdhSharedBits(localIdentityPrivB64, peerSpkPubB64);
  const dh2 = await ecdhSharedBits(ephemeralPrivB64, peerIdentityPubB64);
  const dh3 = await ecdhSharedBits(ephemeralPrivB64, peerSpkPubB64);
  const ikm = new Uint8Array(32 + dh1.length + dh2.length + dh3.length);
  ikm.fill(0xff, 0, 32);
  ikm.set(dh1, 32);
  ikm.set(dh2, 32 + dh1.length);
  ikm.set(dh3, 32 + dh1.length + dh2.length);
  try {
    return await hkdfDeriveBytes(ikm, new Uint8Array(32), encUtf8(X3DH_INFO_V3), 32);
  } finally {
    dh1.fill(0);
    dh2.fill(0);
    dh3.fill(0);
    ikm.fill(0);
  }
}

export async function deriveX3dhRootKeyResponder(localIdentityPrivB64, localSpkPrivB64, peerIdentityPubB64, peerEphemeralPubB64) {
  const dh1 = await ecdhSharedBits(localSpkPrivB64, peerIdentityPubB64);
  const dh2 = await ecdhSharedBits(localIdentityPrivB64, peerEphemeralPubB64);
  const dh3 = await ecdhSharedBits(localSpkPrivB64, peerEphemeralPubB64);
  const ikm = new Uint8Array(32 + dh1.length + dh2.length + dh3.length);
  ikm.fill(0xff, 0, 32);
  ikm.set(dh1, 32);
  ikm.set(dh2, 32 + dh1.length);
  ikm.set(dh3, 32 + dh1.length + dh2.length);
  try {
    return await hkdfDeriveBytes(ikm, new Uint8Array(32), encUtf8(X3DH_INFO_V3), 32);
  } finally {
    dh1.fill(0);
    dh2.fill(0);
    dh3.fill(0);
    ikm.fill(0);
  }
}

export async function initDoubleRatchetV3Initiator(
  peerId,
  localIdentityPrivB64,
  localIdentityPubB64,
  peerIdentityPubB64,
  peerSpkId,
  peerSpkPubB64,
  peerSpkSigB64,
  overrides = {}
) {
  const validSig = await verifySignedPreKey(peerIdentityPubB64, peerSpkId, peerSpkPubB64, peerSpkSigB64);
  if (!validSig) {
    const err = new Error("Peer signed prekey ECDSA verification failed");
    err.name = "SignatureException";
    throw err;
  }
  const ek = overrides.ephemeralKeyPair || (await generateIdentityKeyPair());
  const initialRk = await deriveX3dhRootKeyInitiator(
    localIdentityPrivB64,
    peerIdentityPubB64,
    ek.privKeyB64,
    peerSpkPubB64
  );
  const dhs = overrides.initialRatchetKeyPair || (await generateIdentityKeyPair());
  const dhOut = await ecdhSharedBits(dhs.privKeyB64, peerSpkPubB64);
  const [rk, cks] = await kdfRootKey(initialRk, dhOut, 3);
  initialRk.fill(0);
  dhOut.fill(0);
  return {
    peerId,
    pv: 3,
    rk: bytesToB64(rk),
    cks: bytesToB64(cks),
    ckr: "",
    dhsPriv: dhs.privKeyB64,
    dhsPub: dhs.pubKeyB64,
    dhrPub: peerSpkPubB64.trim(),
    ns: 0,
    nr: 0,
    pn: 0,
    pik: localIdentityPubB64.trim(),
    pek: ek.pubKeyB64.trim(),
    pspk: peerSpkId.trim(),
    skipped: {}
  };
}

export async function initDoubleRatchetInitiator(peerId, rootSharedSecretBytes, peerDhPubB64) {
  const dhs = await generateIdentityKeyPair();
  const dhOut = await ecdhSharedBits(dhs.privKeyB64, peerDhPubB64);
  const initialRk = await hkdfDeriveBytes(rootSharedSecretBytes, new Uint8Array(0), encUtf8(DR_INIT_INFO), 32);
  const [rk, cks] = await kdfRootKey(initialRk, dhOut, 2);
  return {
    peerId,
    pv: 2,
    rk: bytesToB64(rk),
    cks: bytesToB64(cks),
    ckr: "",
    dhsPriv: dhs.privKeyB64,
    dhsPub: dhs.pubKeyB64,
    dhrPub: peerDhPubB64.trim(),
    ns: 0,
    nr: 0,
    pn: 0,
    skipped: {}
  };
}

export async function initDoubleRatchetResponder(peerId, rootSharedSecretBytes, localDhPrivB64, localDhPubB64) {
  const initialRk = await hkdfDeriveBytes(rootSharedSecretBytes, new Uint8Array(0), encUtf8(DR_INIT_INFO), 32);
  return {
    peerId,
    pv: 2,
    rk: bytesToB64(initialRk),
    cks: "",
    ckr: "",
    dhsPriv: localDhPrivB64.trim(),
    dhsPub: localDhPubB64.trim(),
    dhrPub: "",
    ns: 0,
    nr: 0,
    pn: 0,
    skipped: {}
  };
}

export async function doubleRatchetEncrypt(session, plaintextUtf8OrBytes, extraAad = null, ivOverride = null) {
  let s = { ...session, skipped: { ...(session.skipped || {}) } };
  const pv = s.pv || 2;
  if (!s.cks) {
    if (!s.dhrPub) return null;
    const nextDh = await generateIdentityKeyPair();
    const dhOut = await ecdhSharedBits(nextDh.privKeyB64, s.dhrPub);
    const [newRk, newCks] = await kdfRootKey(b64ToBytes(s.rk), dhOut, pv);
    s.rk = bytesToB64(newRk);
    s.cks = bytesToB64(newCks);
    s.dhsPriv = nextDh.privKeyB64;
    s.dhsPub = nextDh.pubKeyB64;
    s.pn = s.ns;
    s.ns = 0;
  }

  const [nextCks, msgKey] = await kdfChainKey(b64ToBytes(s.cks));
  const n = s.ns;
  const isV3 = pv >= 3;
  const includeHandshake = isV3 && !s.ckr && Boolean(s.pek && s.pspk);
  const hsIk = includeHandshake ? s.pik || "" : "";
  const hsEk = includeHandshake ? s.pek || "" : "";
  const hsSpkId = includeHandshake ? s.pspk || "" : "";

  const aad = isV3
    ? buildHeaderAadV3(hsIk, hsEk, hsSpkId, s.dhsPub, n, s.pn, extraAad)
    : buildHeaderAad(s.dhsPub, n, s.pn, extraAad);
  const plain = typeof plaintextUtf8OrBytes === "string" ? encUtf8(plaintextUtf8OrBytes) : plaintextUtf8OrBytes;

  let ctB64;
  if (ivOverride && ivOverride.length === 12) {
    const key = await SUBTLE.importKey("raw", msgKey, { name: "AES-GCM" }, false, ["encrypt"]);
    const ct = new Uint8Array(
      await SUBTLE.encrypt({ name: "AES-GCM", iv: ivOverride, additionalData: aad, tagLength: 128 }, key, plain)
    );
    const combined = new Uint8Array(12 + ct.length);
    combined.set(ivOverride, 0);
    combined.set(ct, 12);
    ctB64 = bytesToB64(combined);
  } else {
    ctB64 = await aesGcmEncryptB64(plain, msgKey, aad);
  }
  msgKey.fill(0);

  s.cks = bytesToB64(nextCks);
  s.ns = n + 1;

  if (isV3) {
    const envObj = { v: 3 };
    if (includeHandshake) {
      envObj.ik = hsIk;
      envObj.ek = hsEk;
      envObj.spkId = hsSpkId;
    }
    envObj.dh = s.dhsPub;
    envObj.n = n;
    envObj.pn = s.pn;
    envObj.ct = ctB64;
    const payload = DR_PREFIX_V3 + bytesToB64(encUtf8(JSON.stringify(envObj)));
    return { payload, session: s };
  }

  const envJson = JSON.stringify({ dh: s.dhsPub, n, pn: s.pn, ct: ctB64 });
  const payload = DR_PREFIX + bytesToB64(encUtf8(envJson));
  return { payload, session: s };
}

async function skipMessageKeys(s, untilN) {
  if (untilN - s.nr > MAX_SKIP) return null;
  if (!s.ckr) {
    return untilN === s.nr ? s : null;
  }
  let curCk = b64ToBytes(s.ckr);
  let curN = s.nr;
  while (curN < untilN) {
    const [nextCk, mk] = await kdfChainKey(curCk);
    curCk = nextCk;
    s.skipped[`${s.dhrPub}|${curN}`] = bytesToB64(mk);
    const keys = Object.keys(s.skipped);
    if (keys.length > MAX_SKIP) {
      delete s.skipped[keys[0]];
    }
    curN++;
  }
  s.ckr = bytesToB64(curCk);
  s.nr = curN;
  return s;
}

async function dhRatchetStep(s, newRemoteDhPub) {
  const pv = s.pv || 2;
  const dhRecv = await ecdhSharedBits(s.dhsPriv, newRemoteDhPub);
  const [rk1, ckr] = await kdfRootKey(b64ToBytes(s.rk), dhRecv, pv);
  const nextDh = await generateIdentityKeyPair();
  const dhSend = await ecdhSharedBits(nextDh.privKeyB64, newRemoteDhPub);
  const [rk2, cks] = await kdfRootKey(rk1, dhSend, pv);
  return {
    ...s,
    rk: bytesToB64(rk2),
    cks: bytesToB64(cks),
    ckr: bytesToB64(ckr),
    dhsPriv: nextDh.privKeyB64,
    dhsPub: nextDh.pubKeyB64,
    dhrPub: newRemoteDhPub,
    pn: s.ns,
    ns: 0,
    nr: 0
  };
}

async function tryDecryptSessionInternal(session, env, aad, clearPendingHandshake) {
  let s = { ...session, skipped: { ...(session.skipped || {}) } };
  const skipKey = `${env.dh}|${env.n}`;
  if (s.skipped[skipKey]) {
    try {
      const plain = await aesGcmDecryptBytes(env.ct, b64ToBytes(s.skipped[skipKey]), aad);
      delete s.skipped[skipKey];
      return { plaintextBytes: plain, plaintext: decUtf8(plain), session: s };
    } catch {
      return null;
    }
  }
  try {
    if (env.dh !== s.dhrPub) {
      s = await skipMessageKeys(s, env.pn || 0);
      if (!s) return null;
      s = await dhRatchetStep(s, env.dh);
    }
    s = await skipMessageKeys(s, env.n);
    if (!s || !s.ckr) return null;
    const [nextCkr, msgKey] = await kdfChainKey(b64ToBytes(s.ckr));
    const plain = await aesGcmDecryptBytes(env.ct, msgKey, aad);
    msgKey.fill(0);
    s.ckr = bytesToB64(nextCkr);
    s.nr = s.nr + 1;
    if (clearPendingHandshake) {
      s.pik = "";
      s.pek = "";
      s.pspk = "";
    }
    return { plaintextBytes: plain, plaintext: decUtf8(plain), session: s };
  } catch {
    return null;
  }
}

export async function doubleRatchetDecryptV3({
  peerId,
  existingSession = null,
  payload,
  localIdentityPrivB64,
  acceptedPeerIdentityPubs = [],
  resolveLocalSignedPreKey,
  extraAad = null
}) {
  const trimmed = String(payload || "").trim();
  if (!trimmed.startsWith(DR_PREFIX_V3)) return null;
  let env;
  try {
    env = JSON.parse(decUtf8(b64ToBytes(trimmed.slice(DR_PREFIX_V3.length))));
  } catch {
    return null;
  }
  if (!env || !env.dh || typeof env.n !== "number" || !env.ct) return null;
  const hsIk = String(env.ik || "").trim();
  const hsEk = String(env.ek || "").trim();
  const hsSpkId = String(env.spkId || "").trim();
  const aad = buildHeaderAadV3(hsIk, hsEk, hsSpkId, env.dh, env.n, env.pn || 0, extraAad);

  if (existingSession && (existingSession.pv || 2) >= 3) {
    const res = await tryDecryptSessionInternal(existingSession, env, aad, !hsIk);
    if (res) return res;
  }

  if (!hsIk || !hsEk || !hsSpkId || !localIdentityPrivB64 || typeof resolveLocalSignedPreKey !== "function") {
    return null;
  }
  if (acceptedPeerIdentityPubs.length > 0 && !acceptedPeerIdentityPubs.some((k) => String(k || "").trim() === hsIk)) {
    return null;
  }
  const spkPair = resolveLocalSignedPreKey(hsSpkId);
  if (!spkPair || !spkPair.privateKeyBase64 || !spkPair.publicKeyBase64) return null;

  try {
    const initialRk = await deriveX3dhRootKeyResponder(
      localIdentityPrivB64,
      spkPair.privateKeyBase64,
      hsIk,
      hsEk
    );
    const candidate = {
      peerId,
      pv: 3,
      rk: bytesToB64(initialRk),
      cks: "",
      ckr: "",
      dhsPriv: spkPair.privateKeyBase64.trim(),
      dhsPub: spkPair.publicKeyBase64.trim(),
      dhrPub: "",
      ns: 0,
      nr: 0,
      pn: 0,
      skipped: { ...(existingSession?.skipped || {}) }
    };
    initialRk.fill(0);
    return await tryDecryptSessionInternal(candidate, env, aad, true);
  } catch {
    return null;
  }
}

export async function doubleRatchetDecrypt(session, payload, extraAad = null) {
  const trimmed = String(payload || "").trim();
  if (!trimmed.startsWith(DR_PREFIX)) return null;
  if ((session?.pv || 2) !== 2) return null;
  let env;
  try {
    env = JSON.parse(decUtf8(b64ToBytes(trimmed.slice(DR_PREFIX.length))));
  } catch {
    return null;
  }
  if (!env || !env.dh || typeof env.n !== "number" || !env.ct) return null;
  const aad = buildHeaderAad(env.dh, env.n, env.pn || 0, extraAad);
  return tryDecryptSessionInternal(session, env, aad, false);
}

/**
 * Cryptographically authenticated Double Ratchet responder self-healing (parity with Android v2.1.2).
 * Recovers from dual-initiator glare or peer reinstall ONLY when 128-bit AES-GCM + header AAD verifies.
 */
export async function tryHealResponderAndDecrypt(
  peerId,
  payload,
  localIdentityPrivB64,
  localIdentityPubB64,
  peerIdentityPubB64,
  extraAad = null
) {
  if (!localIdentityPrivB64 || !localIdentityPubB64 || !peerIdentityPubB64) return null;
  try {
    const root = await ecdhSharedBits(localIdentityPrivB64, peerIdentityPubB64);
    const freshResponder = await initDoubleRatchetResponder(
      peerId,
      root,
      localIdentityPrivB64,
      localIdentityPubB64
    );
    return await doubleRatchetDecrypt(freshResponder, payload, extraAad);
  } catch {
    return null;
  }
}

// =========================================================================
// PER-PAIR LOCAL LINK SECRETS & HKDF WI-FI KEY EXPANSION (v2.1.8 Task 1)
// Byte-compatible with Android TacticalE2eeManager.kt
// =========================================================================

const LINK_SALT_PREFIX_V1 = "PM_LINK_SALT_V1|";
const WIFI_AWARE_PSK_INFO_V1 = "PULSEMESH_WIFI_AWARE_PSK_V1";
const WIFI_DIRECT_SSID_INFO_V1 = "PULSEMESH_WIFI_DIRECT_SSID_V1";
const WIFI_DIRECT_PASS_INFO_V1 = "PULSEMESH_WIFI_DIRECT_PASS_V1";

function bytesToB64UrlNoPad(bytes) {
  return bytesToB64(bytes).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

export function generatePairLinkSecretBase64() {
  const raw = globalThis.crypto.getRandomValues(new Uint8Array(32));
  return bytesToB64UrlNoPad(raw);
}

export function decodePairLinkSecretBytes(secretB64) {
  const clean = String(secretB64 || "").trim();
  if (clean.length < 40 || clean.length > 128) return null;
  let std = clean.replace(/-/g, "+").replace(/_/g, "/");
  const rem = std.length % 4;
  if (rem !== 0) std += "=".repeat(4 - rem);
  try {
    const raw = b64ToBytes(std);
    return raw.length >= 32 ? raw : null;
  } catch {
    return null;
  }
}

export function isValidPairLinkSecret(secretB64) {
  return decodePairLinkSecretBytes(secretB64) !== null;
}

export async function deriveWifiAwarePassphrase(pairSecretB64, sessionSalt = "") {
  const ikm = decodePairLinkSecretBytes(pairSecretB64);
  if (!ikm) {
    throw new Error("Valid 256-bit per-pair link secret required for Wi-Fi Aware PSK");
  }
  const salt = encUtf8(`${LINK_SALT_PREFIX_V1}${String(sessionSalt || "").trim()}`);
  const out = await hkdfDeriveBytes(ikm, salt, encUtf8(WIFI_AWARE_PSK_INFO_V1), 24);
  return bytesToB64UrlNoPad(out);
}

export async function deriveWifiDirectGroupCredentials(groupSecretB64, sessionSalt) {
  const ikm = decodePairLinkSecretBytes(groupSecretB64);
  if (!ikm) {
    throw new Error("Valid 256-bit link secret required for Wi-Fi Direct credentials");
  }
  const cleanSalt = String(sessionSalt || "").trim();
  if (!cleanSalt) {
    throw new Error("Per-session salt required for Wi-Fi Direct credentials");
  }
  const salt = encUtf8(`${LINK_SALT_PREFIX_V1}${cleanSalt}`);
  const ssidBytes = await hkdfDeriveBytes(ikm, salt, encUtf8(WIFI_DIRECT_SSID_INFO_V1), 6);
  const passBytes = await hkdfDeriveBytes(ikm, salt, encUtf8(WIFI_DIRECT_PASS_INFO_V1), 18);
  const hex = Array.from(ssidBytes, (b) => b.toString(16).padStart(2, "0").toUpperCase()).join("").slice(0, 8);
  return {
    ssid: `DIRECT-PM-${hex}`,
    passphrase: bytesToB64UrlNoPad(passBytes)
  };
}
