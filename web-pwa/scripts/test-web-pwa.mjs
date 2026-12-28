import assert from "node:assert/strict";
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

import { DEFAULT_ECC_BYTES, rsDecodeWithStats, rsEncode } from "../src/acoustic/reedSolomon.js";
import {
  SYNC_0,
  SYNC_V2_1,
  TYPE_CHAT,
  TYPE_SOS,
  decodeV1FrameBytes,
  decodeV2EncryptedFrameBytes,
  demodulateSamples,
  encodeV1FrameBytes,
  encodeV2EncryptedFrameBytes,
  modulateFrameToFloat32
} from "../src/acoustic/bell202v2.js";
import {
  DR_PREFIX_V3,
  decryptAccountVault,
  decryptChannelPayload,
  decryptDmEcdh,
  deriveChannelAesKeyBytes,
  deriveHashedNtfyTopic,
  deriveLegacy100kVaultUnlockProof,
  deriveVaultUnlockProof,
  deriveWifiAwarePassphrase,
  deriveWifiDirectGroupCredentials,
  deriveX3dhRootKeyInitiator,
  deriveX3dhRootKeyResponder,
  doubleRatchetDecrypt,
  doubleRatchetDecryptV3,
  doubleRatchetEncrypt,
  ecdhSharedBits,
  encryptAccountVault,
  encryptChannelPayload,
  encryptDmEcdh,
  encryptLegacyV2ChannelForTest,
  encryptLegacyV2VaultForTest,
  generateIdentityKeyPair,
  generatePairLinkSecretBase64,
  generateRandomChannelKey,
  generateSignedPreKey,
  initDoubleRatchetInitiator,
  initDoubleRatchetResponder,
  initDoubleRatchetV3Initiator,
  isValidPairLinkSecret,
  isValidChannelSecret,
  tryHealResponderAndDecrypt,
  verifySignedPreKey
} from "../src/crypto/doubleRatchet.js";
import { isValidUniversalAccountSecret } from "../src/net/cloudflareRealtime.js";
import {
  buildVerificationQrPayload,
  compute60DigitSafetyNumber,
  verifyScannedQrPayload,
  safetyNumberFor
} from "../src/crypto/safetyNumber.js";
import {
  exportEncryptedBackup,
  importEncryptedBackup
} from "../src/crypto/encryptedBackup.js";
import { parsePulseMeshQrUri } from "../src/qr/qrScanner.js";
import { readTileConfig } from "../src/map/tacticalMap.js";
import { inboxPostQuery } from "../src/net/webPush.js";
import { testPeerKeyRules } from "./test-peer-keys.mjs";
import { testCalls } from "./test-calls.mjs";
import { testWalkieAndChannel } from "./test-walkie.mjs";
import { testPortalState } from "./test-portal-state.mjs";
import { testRepeatedChat } from "./test-repeated-chat.mjs";
import { testMessageChanges } from "./test-changes.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "..", "..");

async function testReedSolomon() {
  const payload = new TextEncoder().encode("PulseMesh RS(255,k) tactical FEC test payload 12345!");
  const cw = rsEncode(payload, DEFAULT_ECC_BYTES);
  assert.equal(cw.length, payload.length + 8);

  const clean = rsDecodeWithStats(cw, DEFAULT_ECC_BYTES);
  assert.ok(clean);
  assert.deepEqual(clean.data, payload);
  assert.equal(clean.correctedErrors, 0);

  const errPositions = [0, 7, 23, cw.length - 1];
  for (let k = 1; k <= 4; k++) {
    const noisy = cw.slice();
    for (let i = 0; i < k; i++) {
      noisy[errPositions[i]] ^= 0x3d + i * 17;
    }
    const fixed = rsDecodeWithStats(noisy, DEFAULT_ECC_BYTES);
    assert.ok(fixed, `Expected ${k} corrupted bytes to repair`);
    assert.deepEqual(fixed.data, payload);
    assert.equal(fixed.correctedErrors, k);
  }

  const uncorrectable = cw.slice();
  for (const pos of [0, 5, 11, 21, 31]) {
    uncorrectable[pos] ^= 0xa5;
  }
  assert.equal(rsDecodeWithStats(uncorrectable, DEFAULT_ECC_BYTES), null);

  // Deterministic cross-platform parity vector for "PulseMesh"
  const vec = rsEncode(new TextEncoder().encode("PulseMesh"), 8);
  const parityHex = Array.from(vec.subarray(9), (b) => b.toString(16).padStart(2, "0")).join("");
  assert.equal(parityHex.length, 16);
  console.log(`PASS testReedSolomon (RS parity("PulseMesh")=${parityHex})`);
}

async function testAcousticV2() {
  const pass = "alpha-team-secret";
  const secret = "Rally at Ridge 4 @ 1800Z";
  const frame = await encodeV2EncryptedFrameBytes(TYPE_CHAT, "0x4F2A", secret, pass);
  assert.equal(frame[0], SYNC_0);
  assert.equal(frame[1], SYNC_V2_1);

  const clean = await decodeV2EncryptedFrameBytes(frame, pass);
  assert.ok(clean);
  assert.equal(clean.isEncrypted, true);
  assert.equal(clean.fecCorrectedBytes, 0);
  assert.equal(clean.srcNodeIdHex, "0x4F2A");
  assert.equal(clean.text, secret);

  const noisy = frame.slice();
  noisy[6] ^= 0x55;
  noisy[14] ^= 0xff;
  noisy[noisy.length - 2] ^= 0x0f;
  const repaired = await decodeV2EncryptedFrameBytes(noisy, pass);
  assert.ok(repaired);
  assert.equal(repaired.text, secret);
  assert.equal(repaired.fecCorrectedBytes, 3);

  const lenCorrupted = frame.slice();
  lenCorrupted[2] ^= 0x10;
  const lenOk = await decodeV2EncryptedFrameBytes(lenCorrupted, pass);
  assert.ok(lenOk);
  assert.equal(lenOk.text, secret);

  assert.equal(await decodeV2EncryptedFrameBytes(frame, "wrong-pass"), null);
  assert.equal(await decodeV2EncryptedFrameBytes(frame, "pulsemesh-tactical"), null);
  assert.equal(await decodeV2EncryptedFrameBytes(frame, ""), null);

  // Reject blank or legacy default "pulsemesh-tactical" passphrase on encode
  let rejectedDefault = false;
  try {
    await encodeV2EncryptedFrameBytes(TYPE_CHAT, "0x4F2A", secret, "pulsemesh-tactical");
  } catch {
    rejectedDefault = true;
  }
  assert.equal(rejectedDefault, true);

  // Per-message salt: same passphrase + different nonces produce different ciphertexts
  const f1 = await encodeV2EncryptedFrameBytes(TYPE_CHAT, "0x4F2A", secret, pass, new Uint8Array([1, 2, 3, 4, 5, 6, 7, 8]));
  const f2 = await encodeV2EncryptedFrameBytes(TYPE_CHAT, "0x4F2A", secret, pass, new Uint8Array([8, 7, 6, 5, 4, 3, 2, 1]));
  assert.notDeepEqual(f1, f2);

  // Full Float32 PCM modulation -> Goertzel demodulation round-trip
  const pcmV2 = modulateFrameToFloat32(frame, 44100);
  const demodV2 = await demodulateSamples(pcmV2, 44100, pass);
  assert.ok(demodV2 && demodV2.frame);
  assert.equal(demodV2.frame.isEncrypted, true);
  assert.equal(demodV2.frame.text, secret);
  assert.equal(await demodulateSamples(pcmV2, 44100, "wrong-pass"), null);

  // Legacy v1 "PM" frame decode compatibility
  const v1 = encodeV1FrameBytes(TYPE_SOS, "0x1A2B", "LEGACY SOS");
  const decV1 = decodeV1FrameBytes(v1);
  assert.ok(decV1);
  assert.equal(decV1.text, "LEGACY SOS");
  const demodV1 = await demodulateSamples(modulateFrameToFloat32(v1, 44100), 44100, pass);
  assert.ok(demodV1 && demodV1.frame);
  assert.equal(demodV1.frame.text, "LEGACY SOS");
  console.log("PASS testAcousticV2");
}

async function testDoubleRatchetAndZeroTrustDm() {
  const alice = await generateIdentityKeyPair();
  const bob = await generateIdentityKeyPair();

  // Standard ECDH V2 DM + zero plaintext downgrade
  const dmCt = await encryptDmEcdh("Hello Bob", alice.privKeyB64, bob.pubKeyB64);
  assert.ok(dmCt && dmCt.startsWith("E2EE_ECDH_V2:"));
  assert.equal(await decryptDmEcdh(dmCt, bob.privKeyB64, alice.pubKeyB64), "Hello Bob");
  assert.equal(
    await decryptDmEcdh("PLAINTEXT:forged", bob.privKeyB64, alice.pubKeyB64),
    "[Encrypted / Key Verification Failed]"
  );

  // Double Ratchet PMDR2 bidirectional multi-message round-trip
  const rootAlice = await ecdhSharedBits(alice.privKeyB64, bob.pubKeyB64);
  const rootBob = await ecdhSharedBits(bob.privKeyB64, alice.pubKeyB64);
  let sAlice = await initDoubleRatchetInitiator("BOB", rootAlice, bob.pubKeyB64);
  let sBob = await initDoubleRatchetResponder("ALICE", rootBob, bob.privKeyB64, bob.pubKeyB64);

  const m1 = await doubleRatchetEncrypt(sAlice, "Msg 1 from Alice");
  sAlice = m1.session;
  assert.ok(m1.payload.startsWith("PMDR2:"));
  const d1 = await doubleRatchetDecrypt(sBob, m1.payload);
  assert.ok(d1);
  sBob = d1.session;
  assert.equal(d1.plaintext, "Msg 1 from Alice");

  const m2 = await doubleRatchetEncrypt(sBob, "Reply from Bob");
  sBob = m2.session;
  const d2 = await doubleRatchetDecrypt(sAlice, m2.payload);
  assert.ok(d2);
  sAlice = d2.session;
  assert.equal(d2.plaintext, "Reply from Bob");

  // Double Ratchet failure (blank cks and blank dhrPub) must return null and never silently downgrade
  const brokenSess = { ...sAlice, cks: "", dhrPub: "" };
  const brokenOut = await doubleRatchetEncrypt(brokenSess, "Must fail closed");
  assert.equal(brokenOut, null, "Broken ratchet session must return null rather than static ECDH");

  // v2.1.2 Dual-initiator glare & reinstall responder self-healing verification
  const glareAlice = await initDoubleRatchetInitiator("BOB", rootAlice, bob.pubKeyB64);
  const glareBob = await initDoubleRatchetInitiator("ALICE", rootBob, alice.pubKeyB64);
  const glareOut = await doubleRatchetEncrypt(glareAlice, "Glare message after reinstall");
  assert.equal(await doubleRatchetDecrypt(glareBob, glareOut.payload), null);
  const healed = await tryHealResponderAndDecrypt(
    "ALICE",
    glareOut.payload,
    bob.privKeyB64,
    bob.pubKeyB64,
    alice.pubKeyB64
  );
  assert.ok(healed, "Responder self-healing must recover authentically");
  assert.equal(healed.plaintext, "Glare message after reinstall");
  console.log("PASS testDoubleRatchetAndZeroTrustDm");
}

function testCompiledBundleParity() {
  const androidHtml = path.join(repoRoot, "app", "src", "main", "assets", "pulsemesh_web.html");
  const docsHtml = path.join(repoRoot, "docs", "web", "index.html");
  assert.ok(fs.existsSync(androidHtml), "Android pulsemesh_web.html missing");
  assert.ok(fs.existsSync(docsHtml), "docs/web/index.html missing");

  const bufA = fs.readFileSync(androidHtml);
  const bufB = fs.readFileSync(docsHtml);
  const hashA = crypto.createHash("sha256").update(bufA).digest("hex");
  const hashB = crypto.createHash("sha256").update(bufB).digest("hex");
  assert.equal(hashA, hashB, "Compiled HTML SHA-256 mismatch between Android asset and docs/web/index.html");

  const htmlStr = bufA.toString("utf8");
  assert.ok(htmlStr.includes("PulseMesh"), "Bundle must contain PulseMesh");
  assert.ok(!htmlStr.includes("PLAINTEXT:"), "Zero plaintext downgrade strings allowed in bundle");
  assert.ok(!htmlStr.includes("/ca.mobileconfig"), "Unconstrained Root CA .mobileconfig link must not exist in bundle");
  console.log(`PASS testCompiledBundleParity (SHA-256=${hashA.slice(0, 16)}..., ${(bufA.length / 1024).toFixed(1)} KB)`);
}

async function testTask1LinkSecretHkdfAndQr() {
  // Golden deterministic vector shared byte-for-byte with Android Task1LocalSecretsHardeningTest.kt
  const fixedSecret = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";
  assert.equal(isValidPairLinkSecret(fixedSecret), true);
  assert.equal(isValidPairLinkSecret("short"), false);
  assert.equal(
    await deriveWifiAwarePassphrase(fixedSecret, "SESSION_01"),
    "nMcUDRl3YfWqf_LRK2-3UlUudV79gG5h"
  );
  const p2p = await deriveWifiDirectGroupCredentials(fixedSecret, "SESSION_01");
  assert.equal(p2p.ssid, "DIRECT-PM-8A7DA1F9");
  assert.equal(p2p.passphrase, "xakWvcWOR5MMHxjU7rpSHti6");

  // Fresh CSPRNG secret produces distinct credentials per session salt
  const randSecret = generatePairLinkSecretBase64();
  assert.equal(isValidPairLinkSecret(randSecret), true);
  const p2pA = await deriveWifiDirectGroupCredentials(randSecret, "SALT_A");
  const p2pB = await deriveWifiDirectGroupCredentials(randSecret, "SALT_B");
  assert.notEqual(p2pA.ssid, p2pB.ssid);
  assert.notEqual(p2pA.passphrase, p2pB.passphrase);

  const parsedPeer = parsePulseMeshQrUri(
    `pulsemesh://peer?id=0x4F2A&callsign=Scout&ws=${encodeURIComponent(fixedSecret)}&tlsfp=AA:BB:CC`
  );
  assert.equal(parsedPeer.kind, "peer");
  assert.equal(parsedPeer.pairLinkSecret, fixedSecret);
  assert.equal(parsedPeer.tlsCertFingerprint, "AA:BB:CC");
  console.log("PASS testTask1LinkSecretHkdfAndQr");
}

async function testSafetyNumberAndBackup() {
  const snA = await compute60DigitSafetyNumber("0xAAA1", "PUB_ALICE_BASE64", "0xBBB2", "PUB_BOB_BASE64");
  const snB = await compute60DigitSafetyNumber("0xBBB2", "PUB_BOB_BASE64", "0xAAA1", "PUB_ALICE_BASE64");
  assert.equal(snA, snB, "60-digit Safety Number must be symmetric across peers");
  assert.equal(snA.split(" ").length, 12);
  const qr = buildVerificationQrPayload("0xAAA1", "0xBBB2", snA);
  assert.equal(verifyScannedQrPayload(qr, snB), true);
  assert.equal(verifyScannedQrPayload(qr + "1", snB), false);

  // The same vector is in app/src/test/.../KeyChangeNoticeTest.kt.
  const alice = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEfixedKeyOfAlice==";
  const bob = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEfixedKeyOfBob==";
  const phonePeer = { nodeId: "0x99AABBCCDDEEFF00", publicKeyBase64: bob };
  assert.equal(
    await safetyNumberFor("0x1122334455667788", alice, phonePeer),
    "00130 06911 81731 94727 06056 79756 01811 80585 80068 40569 89941 95709",
    "Web and Android must show the same digits"
  );
  assert.equal(await safetyNumberFor("0x1122334455667788", alice, { nodeId: "0x99AABBCCDDEEFF00" }), null, "no key, no digits");
  assert.equal(await safetyNumberFor("0x1122334455667788", "", phonePeer), null, "no own key, no digits");
  assert.equal(await safetyNumberFor("0x1122334455667788", alice, undefined), null, "no contact, no digits");

  const env = await exportEncryptedBackup({
    operatorCallsign: "WebRanger",
    nodeId: "0xDEAD1234",
    claimedUsername: "webranger",
    x25519PublicKey: "PUB_W",
    x25519PrivateKey: "PRIV_W"
  }, "correct-horse-battery", 10000);
  assert.ok(env.startsWith("PMBK2:"));
  const restored = await importEncryptedBackup(env, "correct-horse-battery", 10000);
  assert.equal(restored.operatorCallsign, "WebRanger");
  assert.equal(restored.claimedUsername, "webranger");
  let failedWrongPass = false;
  try {
    await importEncryptedBackup(env, "wrong-passphrase", 10000);
  } catch {
    failedWrongPass = true;
  }
  assert.equal(failedWrongPass, true, "Wrong passphrase must fail closed");

  const parsed = parsePulseMeshQrUri("pulsemesh://join?id=0x1234&name=Alpha&user=alpha");
  assert.equal(parsed.kind, "peer");
  assert.equal(parsed.nodeId, "0x1234");
  console.log(`PASS testSafetyNumberAndBackup (SN=${snA.slice(0, 17)}...)`);
}

async function testUniversalUsernameSecretAndVault() {
  assert.equal(isValidUniversalAccountSecret("1234"), false);
  assert.equal(isValidUniversalAccountSecret("202601"), false);
  assert.equal(isValidUniversalAccountSecret("12345678"), false);
  assert.equal(isValidUniversalAccountSecret("123456789012"), false);
  assert.equal(isValidUniversalAccountSecret("myPass"), false);
  assert.equal(isValidUniversalAccountSecret("password1234"), false);
  assert.equal(isValidUniversalAccountSecret("PulseMesh!2026"), true);
  assert.equal(isValidUniversalAccountSecret("123"), false);
  assert.equal(isValidUniversalAccountSecret("short"), false);

  const kp = await generateIdentityKeyPair();
  const payload = { priv: kp.privKeyB64, pub: kp.pubKeyB64, nid: "0xABCD1234", dn: "@kostas", tok: "tok123", ep: 1 };
  const saltHex = "0123456789abcdef0123456789abcdef";

  let rejectedWeak = false;
  try {
    await encryptAccountVault("kostas", saltHex, "2026", payload);
  } catch {
    rejectedWeak = true;
  }
  assert.equal(rejectedWeak, true, "Weak 4-digit PIN must be rejected for vault creation");

  // Legacy PV2: vault encrypted with older PIN must still decrypt for migration
  const legacyVault = await encryptLegacyV2VaultForTest("kostas", saltHex, "2026", payload);
  assert.ok(legacyVault.startsWith("PV2:"));
  const decLegacy = await decryptAccountVault("kostas", saltHex, "2026", legacyVault);
  assert.equal(decLegacy.nid, "0xABCD1234");

  const passVault = await encryptAccountVault("kostas", saltHex, "StrongPass!2026", payload);
  assert.ok(passVault.startsWith("PV3:"));
  const decPass = await decryptAccountVault("kostas", saltHex, "StrongPass!2026", passVault);
  assert.equal(decPass.nid, "0xABCD1234");
  assert.equal(await decryptAccountVault("kostas", saltHex, "wrong", passVault), null);

  // Task 5: 600,000-iteration unlock proof matches Android byte-for-byte
  assert.equal(
    await deriveVaultUnlockProof("kostas", "PulseMesh!2026"),
    "e467261b423a68b66dcd957667f5514f0cd11104930ee2fc17e2ad7af9c394af"
  );
  assert.equal(
    await deriveLegacy100kVaultUnlockProof("kostas", "PulseMesh!2026"),
    "6d94d81943f67306302a10229c470f1ce6ddd42d5f779f75f49ca1915adb4f8a"
  );
  console.log("PASS testUniversalUsernameSecretAndVault");
}

async function testPmdr3SignedPrekeyHandshakeAndInterop() {
  // Golden deterministic vector shared byte-for-byte with Android V200UiAndFeaturesTest.kt
  const ikAPriv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgdtGPBVBk1DTTqAQVfDx9MNM5cEE0GTv5tZ9+PHiojTOhRANCAAQt6qpHcOHFgApEv6/xisA2TYl5QxNkhip9dnYWebAWPNO5kl77XdlVX85sLWKWajG4kcJcrcqbbMrYKLgCWMAx";
  const ikAPub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAELeqqR3DhxYAKRL+v8YrANk2JeUMTZIYqfXZ2FnmwFjzTuZJe+13ZVV/ObC1ilmoxuJHCXK3Km2zK2Ci4AljAMQ==";
  const ikBPriv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgaC5ZgmZ+txGG2KVPsAars6aqYxoXUGpzUVzovILMAFqhRANCAARJiHX6hvpFKMJoexfy743iWT0Fx43n2tJCXxbQBH19pn2czq8CEJj07VFOebX1U7FcL994U0wXPK2IdGFvgZYG";
  const ikBPub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAESYh1+ob6RSjCaHsX8u+N4lk9BceN59rSQl8W0AR9faZ9nM6vAhCY9O1RTnm19VOxXC/feFNMFzytiHRhb4GWBg==";
  const spkId = "A1B2C3D4";
  const spkBPub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwp2jzAV6YqXipnVLhIWlpPkdE4cbQHpV3tg6QAv41fq+fPtBZiCvvTwn9xmJqtKQdHaOUy51FeQ/WMCQ+w1QFA==";
  const spkBPriv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQggCtCFPFdQjYcY9YHrppc8znPCKX8eI5ty4pyWVOU6SqhRANCAATCnaPMBXpipeKmdUuEhaWk+R0ThxtAelXe2DpAC/jV+r58+0FmIK+9PCf3GYmq0pB0do5TLnUV5D9YwJD7DVAU";
  const spkBSigP1363 = "JHxvCPQLOu8uNwTel5AQHxhnIAMl7cvLOII3YZrEVsf3xebMdoQGbPLd9rbYV0DxQRfb6ouYi5z+2jJPM8Kuaw==";
  const spkBSigDer = "MEQCIE4JV2uaDijq4doopfUN7GdlQmNmr6a267xJENofmTcSAiA12DDn1xe4uFe1xMkDIkmVGAxPfzvfZNRp7Kzpe68H3Q==";
  const ekAPriv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgYzVmaNUrd9oW/e6o0PhAoClp+4Kg1GrHJqBoO4Xq6CyhRANCAARs6sJPZmygSMGs8Z0TMe0MW34j2MgtqJ7VzR1l8M83ehEMaC/cGeIEEuIJELPoPL5TjWQ/Tdghc8OcKbM/7NMJ";
  const ekAPub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEbOrCT2ZsoEjBrPGdEzHtDFt+I9jILaie1c0dZfDPN3oRDGgv3BniBBLiCRCz6Dy+U41kP03YIXPDnCmzP+zTCQ==";
  const dhsA0Priv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgZ34or1KDf4oCewKr/PqpFqqZ02TAvDkx5+qljlZHxHKhRANCAASG33pUNunpp2aVt23RVE9wQzD11oNalXsAkLOVvac9zyrITCtZMYTZrwlbwk1m/lkf13/Q7Ua6LKWc2NOj0/Do";
  const dhsA0Pub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEht96VDbp6admlbdt0VRPcEMw9daDWpV7AJCzlb2nPc8qyEwrWTGE2a8JW8JNZv5ZH9d/0O1GuiylnNjTo9Pw6A==";
  const expectedRk0Hex = "5d3bccf4b4a242340457673f09264e0788c4aeba45891af11420dead998373a0";
  const expectedPayload0 = "PMDR3:eyJ2IjozLCJpayI6Ik1Ga3dFd1lIS29aSXpqMENBUVlJS29aSXpqMERBUWNEUWdBRUxlcXFSM0RoeFlBS1JMK3Y4WXJBTmsySmVVTVRaSVlxZlhaMkZubXdGanpUdVpKZSsxM1pWVi9PYkMxaWxtb3h1SkhDWEszS20yeksyQ2k0QWxqQU1RPT0iLCJlayI6Ik1Ga3dFd1lIS29aSXpqMENBUVlJS29aSXpqMERBUWNEUWdBRWJPckNUMlpzb0VqQnJQR2RFekh0REZ0K0k5aklMYWllMWMwZFpmRFBOM29SREdndjNCbmlCQkxpQ1JDejZEeStVNDFrUDAzWUlYUERuQ216UCt6VENRPT0iLCJzcGtJZCI6IkExQjJDM0Q0IiwiZGgiOiJNRmt3RXdZSEtvWkl6ajBDQVFZSUtvWkl6ajBEQVFjRFFnQUVodDk2VkRicDZhZG1sYmR0MFZSUGNFTXc5ZGFEV3BWN0FKQ3psYjJuUGM4cXlFd3JXVEdFMmE4Slc4Sk5adjVaSDlkLzBPMUd1aXlsbk5qVG85UHc2QT09IiwibiI6MCwicG4iOjAsImN0IjoiQVFJREJBVUdCd2dKQ2dzTVBuMEV4RWdlTDZvVzdnMWhzWUJWZ0QxWFppcHVKYmJ4ZHN4QWR2RjFuQ0N6eG5EOEJ3cmpPaUFXIn0=";

  // Both WebCrypto P1363 and Android ASN.1 DER signatures must verify
  assert.equal(await verifySignedPreKey(ikBPub, spkId, spkBPub, spkBSigP1363), true);
  assert.equal(await verifySignedPreKey(ikBPub, spkId, spkBPub, spkBSigDer), true);
  assert.equal(await verifySignedPreKey(ikAPub, spkId, spkBPub, spkBSigDer), false);

  const rkInit = await deriveX3dhRootKeyInitiator(ikAPriv, ikBPub, ekAPriv, spkBPub);
  const rkResp = await deriveX3dhRootKeyResponder(ikBPriv, spkBPriv, ikAPub, ekAPub);
  assert.equal(Buffer.from(rkInit).toString("hex"), expectedRk0Hex);
  assert.equal(Buffer.from(rkResp).toString("hex"), expectedRk0Hex);

  const sessA = await initDoubleRatchetV3Initiator(
    "B0B2",
    ikAPriv,
    ikAPub,
    ikBPub,
    spkId,
    spkBPub,
    spkBSigDer,
    {
      ephemeralKeyPair: { privKeyB64: ekAPriv, pubKeyB64: ekAPub },
      initialRatchetKeyPair: { privKeyB64: dhsA0Priv, pubKeyB64: dhsA0Pub }
    }
  );
  const enc0 = await doubleRatchetEncrypt(sessA, "Cross-platform PMDR3 msg 0", null, new Uint8Array([1,2,3,4,5,6,7,8,9,10,11,12]));
  assert.equal(enc0.payload, expectedPayload0);

  // Responder bootstraps from PMDR3 msg 0 and decrypts
  const dec0 = await doubleRatchetDecryptV3({
    peerId: "A11C",
    existingSession: null,
    payload: enc0.payload,
    localIdentityPrivB64: ikBPriv,
    acceptedPeerIdentityPubs: [ikAPub],
    resolveLocalSignedPreKey: (id) => (id === spkId ? { privateKeyBase64: spkBPriv, publicKeyBase64: spkBPub } : null)
  });
  assert.ok(dec0);
  assert.equal(dec0.plaintext, "Cross-platform PMDR3 msg 0");

  // Responder replies (no handshake fields needed) -> Initiator decrypts & clears pending handshake
  const reply1 = await doubleRatchetEncrypt(dec0.session, "Bob PMDR3 reply");
  assert.ok(reply1.payload.startsWith(DR_PREFIX_V3));
  const decReply1 = await doubleRatchetDecryptV3({
    peerId: "B0B2",
    existingSession: enc0.session,
    payload: reply1.payload,
    localIdentityPrivB64: ikAPriv,
    acceptedPeerIdentityPubs: [ikBPub],
    resolveLocalSignedPreKey: () => null
  });
  assert.ok(decReply1);
  assert.equal(decReply1.plaintext, "Bob PMDR3 reply");
  assert.equal(decReply1.session.pek, "");

  // Forward secrecy check: once SPK_B is rotated/purged, possessing both IK_A_priv and IK_B_priv CANNOT decrypt msg 0
  const postCompromiseAttempt = await doubleRatchetDecryptV3({
    peerId: "ATTACKER",
    existingSession: null,
    payload: enc0.payload,
    localIdentityPrivB64: ikBPriv,
    acceptedPeerIdentityPubs: [ikAPub],
    resolveLocalSignedPreKey: () => ({ privateKeyBase64: ikBPriv, publicKeyBase64: ikBPub })
  });
  assert.equal(postCompromiseAttempt, null, "First PMDR3 message must remain undecryptable after SPK_B deletion even if IK_B is compromised");

  // Tampered SPK signature must fail closed
  let rejectedInvalidSpk = false;
  try {
    await initDoubleRatchetV3Initiator("B0B2", ikAPriv, ikAPub, ikBPub, spkId, spkBPub, spkBSigDer.slice(0, -4) + "AAAA");
  } catch {
    rejectedInvalidSpk = true;
  }
  assert.equal(rejectedInvalidSpk, true, "Invalid SPK signature must fail closed");
  console.log("PASS testPmdr3SignedPrekeyHandshakeAndInterop");
}

async function testStretchedChannelKeysAndTopics() {
  assert.equal(isValidChannelSecret(""), false);
  assert.equal(isValidChannelSecret("pulsemesh-tactical"), false);
  assert.equal(isValidChannelSecret("short"), false);
  assert.equal(await deriveHashedNtfyTopic(""), "");
  assert.equal(await deriveHashedNtfyTopic("pulsemesh-tactical"), "");
  assert.equal(await encryptChannelPayload('{"msg":"blocked"}', ""), "");
  assert.equal(await encryptChannelPayload('{"msg":"blocked"}', "pulsemesh-tactical"), "");

  const pass = "BravoRidge!2026";
  const topic = await deriveHashedNtfyTopic(pass);
  const keyHex = Buffer.from(await deriveChannelAesKeyBytes(pass)).toString("hex");
  assert.equal(topic, "pm3_e0038e7422217b4495c79f98");
  assert.equal(keyHex, "bd200edbb2d7c488a9ffb550d6b52fe232b046e2223e4381ba4ab69ba7b4c033");
  assert.equal(keyHex.includes(topic.slice(4)), false);

  const sealed = await encryptChannelPayload('{"msg":"hello-pm3"}', pass);
  assert.ok(sealed.startsWith("PM3:"));
  assert.equal(await decryptChannelPayload(sealed, pass), '{"msg":"hello-pm3"}');
  assert.equal(await decryptChannelPayload(sealed, "wrong-passphrase"), null);

  const legacyPm2 = await encryptLegacyV2ChannelForTest('{"msg":"legacy-pm2"}', pass);
  assert.ok(legacyPm2.startsWith("PM2:"));
  assert.equal(await decryptChannelPayload(legacyPm2, pass), '{"msg":"legacy-pm2"}');

  const fixedPmck = "PMCK3:AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA=";
  assert.equal(await deriveHashedNtfyTopic(fixedPmck), "pm3_574301452b3490ea6bc72ee2");
  assert.equal(
    Buffer.from(await deriveChannelAesKeyBytes(fixedPmck)).toString("hex"),
    "ad98a38be5e29656ee208a9ae49c24c8422883a28d2adfd9f07bc344b25e9ba5"
  );

  const rndKey = generateRandomChannelKey();
  const parsedQr = parsePulseMeshQrUri(`pulsemesh://channel?ck=${encodeURIComponent(rndKey)}&ch=ops_delta`);
  assert.equal(parsedQr.kind, "channel");
  assert.equal(parsedQr.channelKey, rndKey);
  console.log("PASS testStretchedChannelKeysAndTopics");
}

function testTileSourcePolicy() {
  const cfg = readTileConfig();
  assert.ok(cfg.url.startsWith("https://tiles.maps.eox.at/"), "built-in keyless EOX source");
  assert.ok(cfg.attribution.includes("EOX"), "attribution shown");
  assert.ok(!cfg.url.includes("openstreetmap.org") && !cfg.url.includes("arcgisonline.com"));
  const src = fs.readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), "../src/map/tacticalMap.js"), "utf8");
  assert.ok(!/tile\.openstreetmap\.org\/\$\{/.test(src), "must not hard-code the public OSM tile server");
  console.log("PASS testTileSourcePolicy");
}

// The page stores the position as userLat/userLon; reading other names sent "GPS 0, 0" in the SOS.
function testSosTextReadsStoredPosition() {
  const src = fs.readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), "../src/main.js"), "utf8");
  const sos = src.split("\n").find((l) => l.includes("EMERGENCY SOS from"));
  assert.ok(sos.includes("state.userLat?.toFixed(5)") && sos.includes("state.userLon?.toFixed(5)"));
  assert.ok(!/\bstate\.(lat|lon)\b/.test(src), "no reads of a position that is never stored");
  console.log("PASS testSosTextReadsStoredPosition");
}

async function testAppWideChannelKeyMatchesAndroid() {
  const dr = await import("../src/crypto/doubleRatchet.js");
  const here = path.dirname(fileURLToPath(import.meta.url));
  const kt = fs.readFileSync(
    path.join(here, "../../app/src/main/java/com/kostadinosk/pulsemesh/crypto/TacticalE2eeManager.kt"),
    "utf8"
  );
  const androidKey = /APP_WIDE_CHANNEL_KEY = "([^"]+)"/.exec(kt)?.[1];
  assert.ok(androidKey, "Android app-wide key constant must exist");
  assert.equal(dr.APP_WIDE_CHANNEL_KEY, androidKey, "PWA and Android must share the same app-wide channel key");
  assert.ok(dr.isRandomChannelKey(dr.APP_WIDE_CHANNEL_KEY));
  assert.equal(dr.effectiveChannelSecret(""), dr.APP_WIDE_CHANNEL_KEY);
  assert.equal(dr.effectiveChannelSecret("short"), dr.APP_WIDE_CHANNEL_KEY);
  assert.equal(dr.effectiveChannelSecret("my team passphrase"), "my team passphrase");
  const topic = await dr.deriveHashedNtfyTopic(dr.APP_WIDE_CHANNEL_KEY);
  assert.match(topic, /^pm3_[0-9a-f]{24}$/);
  const sealed = await dr.encryptChannelPayload('{"type":"HEARTBEAT"}', dr.APP_WIDE_CHANNEL_KEY);
  assert.equal(await dr.decryptChannelPayload(sealed, dr.APP_WIDE_CHANNEL_KEY), '{"type":"HEARTBEAT"}');
  console.log("PASS testAppWideChannelKeyMatchesAndroid");
}

async function testCallSignatureInteropWithAndroid() {
  const dr = await import("../src/crypto/doubleRatchet.js");
  const pub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwBomcLZFBe7qEDsfQPqNvWvWWKASj5hPciLgBWtKngQrfY3XB42cNd7EYe3NfL7tcvlXXHKq007pfOMCXQoXyw==";
  const priv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgSM25zuBgexX7YbNPS6PofAafA+AF/ESFaig0CPPYyimhRANCAATAGiZwtkUF7uoQOx9A+o29a9ZYoBKPmE9yIuAFa0qeBCt9jdcHjZw13sRh7c18vu1y+VdccqrTTul84wJdChfL";
  const androidSig = "MEUCIQCE9Ccbi5o/CsUna0ZrL5J7PQ8WcC1/9Adjr5/G087w6wIgG6qDV8J6gEHsPC9TVdcGhNPM48bSO+uRZn4ApM/bZMA=";
  const pkt = { srcNodeId: "0xAAA1", packetId: "c_1", type: "CALL_END", timestamp: 1700000000000, payload: "CALL_END" };
  assert.equal(await dr.verifyCallHeader(pub, { ...pkt, sig: androidSig }), true, "Android signature must verify on the web");
  assert.equal(await dr.verifyCallHeader(pub, { ...pkt, sig: androidSig, type: "CALL_RING" }), false, "type is signed");
  assert.equal(await dr.verifyCallHeader(pub, { ...pkt, sig: androidSig, payload: "x" }), false, "payload is signed");
  assert.equal(await dr.verifyCallHeader(pub, pkt), false, "unsigned must fail");
  const other = await dr.generateIdentityKeyPair();
  assert.equal(await dr.verifyCallHeader(other.pubKeyB64, { ...pkt, sig: androidSig }), false, "someone else's key must fail");
  const mine = await dr.signCallHeader(priv, pkt);
  assert.equal(await dr.verifyCallHeader(pub, { ...pkt, sig: mine }), true, "own signature round trip");
  console.log("PASS testCallSignatureInteropWithAndroid");
}

async function testOutboxStoreAndForward() {
  const ob = await import("../src/net/outbox.js");
  assert.equal(ob.statusFromOutcome("none"), "WAITING");
  assert.equal(ob.statusFromOutcome("inbox"), "ON ITS WAY");
  assert.equal(ob.statusFromOutcome("room"), "SENT");
  assert.equal(ob.statusFromOutcome("local"), "SENT");
  const now = 1_000_000_000_000;
  const base = { isSelf: true, outPkt: { type: "E2EE_DM", dstNodeId: "0xBBB2" }, ts: now - 60_000, tries: 1, lastTry: now - 60_000, deliveryStatus: "WAITING" };
  const msgs = [
    { ...base, packetId: "due" },
    { ...base, packetId: "sent", deliveryStatus: "SENT" },
    { ...base, packetId: "relay", deliveryStatus: "ON ITS WAY" },
    { ...base, packetId: "got", deliveryStatus: "RECEIVED" },
    { ...base, packetId: "read", deliveryStatus: "READ" },
    { ...base, packetId: "recent", lastTry: now - 5_000 },
    { ...base, packetId: "old", ts: now - 73 * 3600 * 1000 },
    { ...base, packetId: "tired", tries: 8 },
    { ...base, packetId: "other", outPkt: { type: "E2EE_DM", dstNodeId: "0xCCC3" } },
    { ...base, packetId: "group", outPkt: { type: "GROUP_CHAT", dstNodeId: "g1" } },
    { ...base, packetId: "incoming", isSelf: false }
  ];
  const ids = (list) => list.map((m) => m.packetId).sort().join(",");
  assert.equal(ids(ob.selectDueOutbox(msgs, now)), "due,other,sent");
  assert.equal(ids(ob.selectDueOutbox(msgs, now, "0xBBB2")), "due,sent");
  console.log("PASS testOutboxStoreAndForward");
}

// The relay refuses a direct message with 507 (inbox full) or 429 (limit). It holds nothing then, so the message
// must stay WAITING. Runs routeRelayPacket exactly as main.js has it, with the real contacts and the page around it
// stubbed.
async function testRefusedInboxPostStaysWaiting() {
  const { statusFromOutcome } = await import("../src/net/outbox.js");
  const { createContacts } = await import("../src/net/contacts.js");
  const { copiesTo, inboxForm } = await import("../src/net/oldAddress.js");
  const { createPeerKeyBook } = await import("../src/crypto/peerKeyBook.js");
  const { signPacket } = await import("../src/net/signedPacket.js");
  const dr = await import("../src/crypto/doubleRatchet.js");
  const main = fs.readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), "../src/main.js"), "utf8");
  const slice = (from, to) => {
    const start = main.indexOf(from);
    const end = main.indexOf(to, start);
    assert.ok(start > 0 && end > start, `${from} not found in main.js`);
    return main.slice(start, end);
  };
  const code = slice("const WRITTEN_TYPES", "const sendRawIfAllowed") + slice("function copiesOf(pkt)", "async function sendLocalHostPacket");

  const me = await dr.generateIdentityKeyPair();
  const bob = await dr.generateIdentityKeyPair();
  const record = {
    username: "bob", nodeId: "0xBBB2", publicKeyBase64: bob.pubKeyB64, claimedAt: 7,
    sig: await dr.signMessageWithEcKey(bob.privKeyB64, `PM_CLAIM_V2|bob|0xBBB2|${bob.pubKeyB64}|7`)
  };
  const book = createPeerKeyBook();
  await book.offer("0xBBB2", bob.pubKeyB64);
  // A name a packet gave that is not checked yet: the first send has to wait for the check.
  book.describe("0xBBB2", { claimed: "bob" });
  let now = 1_000_000;
  let relayLimited = false;
  let lookups = 0;
  const contacts = createContacts({
    book, now: () => now, hasChat: () => true,
    lookup: async () => {
      lookups += 1;
      if (relayLimited) throw new Error("lookup 429");
      return record;
    }
  });
  let status = 0;
  const posted = [];
  const deps = {
    state: { claimedUsername: "alice", authToken: "t", nodeId: "0xAAA1", privKeyB64: me.privKeyB64, pubKeyB64: me.pubKeyB64 },
    contacts, copiesTo, inboxForm, signPacket, inboxPostQuery,
    normalizeInboxUsername: dr.normalizeInboxUsername,
    PRIVATE_SIGNAL_TYPES: new Set(),
    encryptInboxEnvelope: async () => "PMU2:sealed",
    DEFAULT_CLOUDFLARE_RELAY: "https://relay.test",
    fetch: async (url) => { posted.push(url); return new Response("{}", { status }); }
  };
  const route = new Function(...Object.keys(deps), `${code}\nreturn routeRelayPacket;`)(...Object.values(deps));
  const send = () => route({ dstNodeId: "0xBBB2", type: "E2EE_DM", payload: "x" });
  for (const [code, expected] of [[507, "WAITING"], [429, "WAITING"], [201, "ON ITS WAY"]]) {
    status = code;
    assert.equal(statusFromOutcome(await send()), expected, `HTTP ${code}`);
  }
  assert.equal(posted.length, 3);
  assert.equal(lookups, 1, "the name is checked before the first send");

  // Later, a refusal checks the name again. Whether the relay answers or not, the message waits for the same inbox.
  for (const limited of [false, true]) {
    now += 11 * 60 * 1000;
    relayLimited = limited;
    status = 429;
    assert.equal(statusFromOutcome(await send()), "WAITING", `recheck, lookup ${limited ? "refused" : "answered"}`);
    assert.equal(contacts.route("0xBBB2").username, "bob");
  }
  assert.equal(lookups, 3);
  assert.equal(posted.length, 5);
  assert.ok(posted.every((url) => url === "https://relay.test/v1/inbox/bob"));
  console.log("PASS testRefusedInboxPostStaysWaiting");
}

// The relay refuses an account vault over 16,384 characters and another field over 512 (worker.js).
async function testAccountClaimFitsRelayLimits() {
  const { claimUsernameAccount } = await import("../src/net/cloudflareRealtime.js");
  const dr = await import("../src/crypto/doubleRatchet.js");
  const keys = await dr.generateIdentityKeyPair();
  const realFetch = globalThis.fetch;
  let sent;
  let account;
  globalThis.fetch = async (url, init) => {
    sent = JSON.parse(init.body);
    return new Response("{}", { status: 201 });
  };
  try {
    account = await claimUsernameAccount({
      relayBase: "https://relay.test",
      username: "u".repeat(24),
      pin: "a long enough passphrase",
      nodeId: "0x" + "F".repeat(24),
      displayName: "\u03A9".repeat(64),
      privKeyB64: keys.privKeyB64,
      pubKeyB64: keys.pubKeyB64
    });
  } finally {
    globalThis.fetch = realFetch;
  }
  for (const field of ["pinVault", "recoveryVault"]) {
    assert.ok(sent[field].startsWith("PV3:") && sent[field].length <= 16384, `${field} is ${sent[field].length}`);
  }
  for (const field of ["publicKeyBase64", "sig", "saltHex", "nodeId", "authVerifierHash", "unlockVerifierHash"]) {
    assert.ok(sent[field].length <= 512, `${field} is ${sent[field].length}`);
  }
  // As Android: the Recovery Key alone, as typed without dashes, opens the account on a new device.
  const proof = await dr.deriveVaultUnlockProof("u".repeat(24), account.recoveryKey.replace(/-/g, ""));
  assert.equal(sent.recoveryVerifierHash, await dr.hashVaultUnlockProof(proof));
  console.log("PASS testAccountClaimFitsRelayLimits");
}

// The realtime socket is opened with a single-use login code, never with the account token in the URL.
async function testRealtimeLoginUsesSingleUseCodes() {
  const { buildRealtimeUrl, createCloudflareRealtimeClient } = await import("../src/net/cloudflareRealtime.js");
  const dr = await import("../src/crypto/doubleRatchet.js");
  const keys = await dr.generateIdentityKeyPair();
  const nonces = [];
  let challengeStatus = 200;
  const fetchImpl = async (url, init) => {
    assert.equal(url, "https://relay.test/v1/users/alice/challenge");
    assert.equal(init.method, "POST");
    const nonce = `nonce-number-${nonces.length}-abcdefgh`;
    if (challengeStatus === 200) nonces.push(nonce);
    return new Response(JSON.stringify({ nonce }), { status: challengeStatus });
  };
  const url = new URL(await buildRealtimeUrl({
    relayBase: "https://relay.test", username: "alice", privKeyB64: keys.privKeyB64, room: "inbox:alice", fetchImpl
  }));
  assert.equal(url.protocol, "wss:");
  assert.equal(url.pathname, "/v1/realtime/ws");
  assert.equal(url.searchParams.get("token"), null);
  assert.equal(url.searchParams.get("nonce"), nonces[0]);
  assert.equal(url.searchParams.get("room"), "inbox:alice");
  const pub = crypto.createPublicKey({ key: Buffer.from(keys.pubKeyB64, "base64"), format: "der", type: "spki" });
  const sig = Buffer.from(url.searchParams.get("sig"), "base64");
  const signed = Buffer.from(`PM_AUTH_CHALLENGE|alice|${nonces[0]}`);
  assert.ok(
    crypto.verify("sha256", signed, { key: pub, dsaEncoding: sig[0] === 0x30 ? "der" : "ieee-p1363" }, sig),
    "the signature verifies"
  );

  const realSocket = globalThis.WebSocket;
  const realTimeout = globalThis.setTimeout;
  const sockets = [];
  const delays = [];
  const timers = [];
  globalThis.WebSocket = class {
    static CONNECTING = 0;
    static OPEN = 1;
    constructor(u) { this.url = u; this.readyState = 0; sockets.push(this); }
    send() {}
    close() { this.readyState = 3; this.onclose?.(); }
  };
  globalThis.setTimeout = (fn, ms) => {
    if (ms < 1000 || ms === 8000) return realTimeout(fn, ms); // 8000: the wait for a login code
    delays.push(ms);
    timers.push(fn);
    return 0;
  };
  const settle = () => new Promise((r) => realTimeout(r, 100));
  const statuses = [];
  const client = createCloudflareRealtimeClient({
    relayBase: "https://relay.test",
    getCredentials: () => ({ username: "alice", authToken: "secret-token", privKeyB64: keys.privKeyB64 }),
    onStatus: (s) => statuses.push(s),
    fetchImpl
  });
  try {
    client.connect();
    client.connect();
    await settle();
    assert.equal(sockets.length, 1, "two connects open one socket");
    assert.ok(!sockets[0].url.includes("secret-token"));
    sockets[0].close();
    assert.deepEqual(delays, [2000]);
    timers.pop()();
    await settle();
    assert.equal(sockets.length, 2);
    assert.notEqual(new URL(sockets[1].url).searchParams.get("nonce"), new URL(sockets[0].url).searchParams.get("nonce"));
    client.disconnect();

    delays.length = 0;
    challengeStatus = 429;
    client.connect();
    await settle();
    assert.equal(sockets.length, 2, "no socket without a login code");
    assert.equal(delays.length, 1, "a failed challenge waits and tries again");
    client.disconnect();

    challengeStatus = 200;
    client.connect();
    client.disconnect();
    await settle();
    assert.equal(sockets.length, 2, "disconnect while the challenge is loading opens nothing");
    assert.equal(statuses.at(-1), "offline");
  } finally {
    globalThis.WebSocket = realSocket;
    globalThis.setTimeout = realTimeout;
  }
  console.log("PASS testRealtimeLoginUsesSingleUseCodes");
}

async function testUndecryptableInboxRowsStayOnRelay() {
  const { drainInbox } = await import("../src/net/inbox.js");
  const store = new Map();
  const storage = { getItem: (k) => store.get(k) ?? null, setItem: (k, v) => store.set(k, String(v)), removeItem: (k) => store.delete(k) };
  let rows = [];
  const add = (from, to, envelope) => { for (let id = from; id <= to; id++) rows.push({ id, envelope }); };
  const ids = () => rows.map((r) => r.id);
  const fetchImpl = async (url, init) => {
    const u = new URL(url);
    if (init.method === "DELETE") {
      rows = rows.filter((r) => r.id > Number(u.searchParams.get("upToId")));
      return new Response("{}");
    }
    return new Response(JSON.stringify({ messages: rows.filter((r) => r.id > Number(u.searchParams.get("after"))).slice(0, 100) }));
  };
  let delivered = 0;
  let replaced = false;
  const drain = (key = "old-key") => drainInbox({
    relayBase: "https://relay.test", user: "alice", authToken: "t", privKeyB64: key, pubKeyB64: `${key}-pub`, storage, fetchImpl,
    decrypt: async (envelope, priv) => (envelope === priv ? "{}" : null),
    handle: async () => delivered++,
    isKeyReplaced: async () => replaced
  });

  add(1, 1, "junk");
  add(2, 2, "old-key");
  assert.equal((await drain()).held, false);
  assert.deepEqual(ids(), [], "junk under the account's own key does not block");

  replaced = null;
  add(3, 3, "new-key");
  await drain();
  replaced = true;
  assert.deepEqual(ids(), [3], "not dropped while the relay cannot say");

  add(4, 4, "old-key");
  delivered = 0;
  assert.equal((await drain()).held, true);
  assert.deepEqual(ids(), [3, 4]);
  await drain();
  assert.equal(delivered, 1, "not delivered twice");
  // Signed in again: the held row is read with the new key.
  replaced = false;
  delivered = 0;
  await drain("new-key");
  assert.equal(delivered, 1);
  assert.deepEqual(ids(), []);

  replaced = true;
  add(5, 260, "junk");
  for (let i = 0; i < 3; i++) await drain("new-key");
  assert.deepEqual(ids(), [], "the hold is bounded");
  console.log("PASS testUndecryptableInboxRowsStayOnRelay");
}

async function testHungLoginCodeDoesNotBlockReconnects() {
  const { createCloudflareRealtimeClient } = await import("../src/net/cloudflareRealtime.js");
  const dr = await import("../src/crypto/doubleRatchet.js");
  const keys = await dr.generateIdentityKeyPair();
  const realTimeout = globalThis.setTimeout;
  const retries = [];
  globalThis.setTimeout = (fn, ms) => (ms === 2000 ? retries.push(fn) : realTimeout(fn, ms));
  const client = createCloudflareRealtimeClient({
    relayBase: "https://relay.test",
    getCredentials: () => ({ username: "alice", authToken: "t", privKeyB64: keys.privKeyB64 }),
    fetchImpl: () => new Promise(() => {}),
    challengeTimeoutMs: 50
  });
  try {
    client.connect();
    await new Promise((r) => realTimeout(r, 300));
    assert.equal(retries.length, 1, "a challenge without an answer is given up and tried again");
  } finally {
    client.disconnect();
    globalThis.setTimeout = realTimeout;
  }
  console.log("PASS testHungLoginCodeDoesNotBlockReconnects");
}

async function testSealedSignalForChannelRoom() {
  const dr = await import("../src/crypto/doubleRatchet.js");
  assert.equal(dr.sealedNodeLabel("0xA1B2C3D4"), "node-a1b2c3d4");
  assert.equal(dr.sealedNodeLabel("0xA1B2C3D4E5F60718293A4B5C"), "node-a1b2c3d4e5f6071829");
  const bob = await dr.generateIdentityKeyPair();
  const inner = { packetId: "p1", srcNodeId: "0xAAA1", srcCallsign: "A", dstNodeId: "0xBBB2", type: "CALL_RING", payload: "x", ttl: 7, hops: 0, timestamp: 1 };
  assert.equal(await dr.sealSignalForChannelRoom(inner, ""), null, "no key: must not be sent");
  assert.equal(await dr.sealSignalForChannelRoom({ ...inner, dstNodeId: "ALL" }, bob.pubKeyB64), null, "broadcast: must not be sent");
  const sealed = await dr.sealSignalForChannelRoom(inner, bob.pubKeyB64);
  assert.equal(sealed.type, "SEALED_SIGNAL");
  assert.ok(!JSON.stringify(sealed).includes("CALL_RING"), "inner type must not leak");
  const opened = await dr.openSealedSignal(sealed, "0xBBB2", bob.privKeyB64);
  assert.equal(opened.type, "CALL_RING");
  assert.equal(await dr.openSealedSignal(sealed, "0xCCC3", bob.privKeyB64), null, "wrong recipient");
  const eve = await dr.generateIdentityKeyPair();
  assert.equal(await dr.openSealedSignal(sealed, "0xBBB2", eve.privKeyB64), null, "wrong key");
  console.log("PASS testSealedSignalForChannelRoom");
}

async function testInboxEnvelopeInteropWithAndroid() {
  const dr = await import("../src/crypto/doubleRatchet.js");
  const priv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgSM25zuBgexX7YbNPS6PofAafA+AF/ESFaig0CPPYyimhRANCAATAGiZwtkUF7uoQOx9A+o29a9ZYoBKPmE9yIuAFa0qeBCt9jdcHjZw13sRh7c18vu1y+VdccqrTTul84wJdChfL";
  const pub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwBomcLZFBe7qEDsfQPqNvWvWWKASj5hPciLgBWtKngQrfY3XB42cNd7EYe3NfL7tcvlXXHKq007pfOMCXQoXyw==";
  const json = "{\"packetId\":\"pwa_1\",\"type\":\"CHAT\",\"payload\":\"hello from the web\"}";
  // Sealed by the Android app (WebInboxEnvelopeInteropTest prints it); the web app must open it.
  const androidEnvelope = "PMU2:MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEITqk9YyvbNT4uOIxramGcu9INGstqwhMwKkMtNNZX3ohbj18JUGBnVksDr8FliflmGCmK/5+eZPau64yLRV0QQ==:GTjQVP7kTzGO/hyWIsQf/r3M+uxt0koK8sgphLf09fmkYY3p1x1UY1iJyvTKcfFuSvIRFziCWUXplJT9uQRV4/ygbBWmeqjiFqlIJFwuWqim1f+7228nWTAzJ9CG";
  assert.equal(await dr.decryptInboxEnvelope(androidEnvelope, priv, "@ZZFixture"), json);
  const mine = await dr.encryptInboxEnvelope(json, pub, "zzfixture");
  assert.ok(mine.startsWith("PMU2:"));
  assert.equal(await dr.decryptInboxEnvelope(mine, priv, "zzfixture"), json);
  assert.equal(await dr.decryptInboxEnvelope(mine, priv, "someoneelse"), null);
  console.log("PASS testInboxEnvelopeInteropWithAndroid");
}

await testReedSolomon();
testTileSourcePolicy();
testSosTextReadsStoredPosition();
await testAcousticV2();
await testDoubleRatchetAndZeroTrustDm();
await testSafetyNumberAndBackup();
await testUniversalUsernameSecretAndVault();
await testPmdr3SignedPrekeyHandshakeAndInterop();
await testStretchedChannelKeysAndTopics();
await testTask1LinkSecretHkdfAndQr();
await testAppWideChannelKeyMatchesAndroid();
await testInboxEnvelopeInteropWithAndroid();
await testSealedSignalForChannelRoom();
await testCallSignatureInteropWithAndroid();
await testOutboxStoreAndForward();
await testRefusedInboxPostStaysWaiting();
await testAccountClaimFitsRelayLimits();
await testRealtimeLoginUsesSingleUseCodes();
await testHungLoginCodeDoesNotBlockReconnects();
await testUndecryptableInboxRowsStayOnRelay();
await testCalls();
await testWalkieAndChannel();
testPortalState();
testRepeatedChat();
await testPeerKeyRules();
await testMessageChanges();
testCompiledBundleParity();
console.log("ALL WEB PWA TESTS PASSED.");

// The chat screens use plain words, in English and Greek; the audit warning stays in the details and in Settings.
{
  const { TRANSLATIONS, label } = await import("../src/i18n.js");
  const page = (await import("node:fs")).readFileSync(new URL("../index.html", import.meta.url), "utf8");
  const shown = page.slice(page.indexOf("<body")).replace(/<!--[\s\S]*?-->|<svg[\s\S]*?<\/svg>/g, "");
  const technical = /AES-256|PMDR|PM2|PM3|0xNodeId|KEY_REQ/;
  const settingsOnly = new Set(["backupNote", "backupExported"]);
  for (const lang of ["en", "el"]) {
    const words = TRANSLATIONS[lang];
    assert.deepEqual(Object.keys(words).filter((k) => !settingsOnly.has(k) && technical.test(words[k])), [], lang);
  }
  assert.ok(!technical.test(shown.replace(/<[^>]*data-i18n="backupNote"[^<]*/g, "")), "technical words on the page");
  assert.equal(TRANSLATIONS.en.cryptoBadge, "Encrypted (tap for details)");
  assert.equal(TRANSLATIONS.en.verifyKey, "Check safety number");
  assert.equal(shown.match(/data-i18n="auditTitle"/g)?.length, 2, "audit warning in the details and in Settings");
  assert.match(TRANSLATIONS.en.auditTitle, /not been independently audited/);
  // What is stored with a message stays; only the words shown for it are plain.
  for (const stored of ["PM2 E2EE", "PMDR3 E2EE", "legacy PMDR2: peer has no signed prekey"]) {
    assert.ok(!technical.test(label(stored)), stored);
  }
  console.log("Plain words OK");
}
