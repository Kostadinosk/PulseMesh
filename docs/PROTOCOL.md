# PulseMesh Cryptographic Wire Protocol Specification (`docs/PROTOCOL.md`)

> **Audit Status**: Not independently audited. PulseMesh relies on standard platform cryptographic primitives (Android JCA/BoringSSL and W3C WebCrypto) and should be evaluated against [THREAT_MODEL.md](file:///Users/konstantinoskourtis/antigravity/Untitled/docs/THREAT_MODEL.md) for high-risk deployments.

---

## 1. Overview and Compatibility Requirements

PulseMesh implements end-to-end encryption across three cooperating runtimes:

1. **Android Native App** (`app/src/main/java/com/kostadinosk/pulsemesh/crypto/`)
2. **Offline Single-File Web PWA / Local Hotspot Portal** (`web-pwa/src/crypto/doubleRatchet.js`, compiled into `app/src/main/assets/pulsemesh_web.html` and `docs/web/index.html`)
3. **Cloudflare Username & Inbox Relay Worker** (`cloudflare-username-relay/worker.js`, which verifies ECDSA challenge/claim signatures and stores opaque E2EE envelopes without access to private keys)

Every cryptographic envelope carries an explicit version prefix so peers can distinguish protocol generations, reject silent downgrades, and preserve read compatibility for historical messages where appropriate.

---

## 2. Legacy `PMDR2:` Double Ratchet Handshake and Its Limits

### 2.1 How `PMDR2:` Bootstrapped Sessions

Prior to `PMDR3:`, 1-to-1 direct messages used the `PMDR2:` Double Ratchet envelope format over NIST `P-256` (`secp256r1`), `RFC 5869 HKDF-SHA256`, and `AES-256-GCM`:

1. Each node generated a long-term NIST `P-256` identity keypair `(IK_priv, IK_pub)` encoded as PKCS#8 and X.509 SPKI DER Base64. (Historically, several Kotlin properties in `DevicePreferences` and `MeshViewModel` were misnamed `x25519PrivateKey` / `x25519PublicKey` even though the underlying algorithm was always `EC` on `secp256r1`.)
2. Upon learning a peer's `IK_B_pub` (via `KEY_ANNOUNCE`, QR scan, NFC, or `@username` directory), the initiator Alice computed:
   - `rawShared = ECDH_P256(IK_A_priv, IK_B_pub)`
   - `initialRk = HKDF-SHA256(ikm = rawShared, salt = 0x00*32, info = "PM_DR_INIT_RK", len = 32)`
3. Alice generated an ephemeral ratchet keypair `DHs_A0`, used **`IK_B_pub` directly as the initial remote ratchet public key `DHr_0`**, and stepped the root KDF:
   - `dhOut = ECDH_P256(DHs_A0_priv, IK_B_pub)`
   - `(rk_1, cks_0) = HKDF-SHA256(ikm = dhOut, salt = initialRk, info = "PULSEMESH_DR_RK_V2", len = 64)`
4. Alice encrypted Message 0 with `msgKey_0 = HMAC-SHA256(cks_0, 0x01)` under `AES-256-GCM` with header AAD `"PMDR2|<dh>|<n>|<pn>|"`.

### 2.2 Cryptographic Limits of `PMDR2:`

1. **No Forward Secrecy on Initial Messages Prior to Responder Reply**:
   Because `IK_B_pub` doubled as the responder's initial ratchet key `DHr_0` and no ephemeral or rotating prekey existed on the responder side, every secret feeding Message 0 (`ECDH(IK_A_priv, IK_B_pub)` and `ECDH(DHs_A0_priv, IK_B_pub)`, where `IK_A_pub` and `DHs_A0_pub` appear on the wire) could be recomputed by an adversary who passively recorded Message 0 and later compromised **only the responder's long-term identity key `IK_B_priv`**. True ephemeral-ephemeral forward secrecy was achieved only after Bob replied with a fresh `DHs_B1` ratchet public key.
2. **Identity Key Reuse Across Roles**:
   The same `P-256` long-term key served simultaneously for ECDSA claim signing, static `IK x IK` agreement, and initial responder DH ratchet agreement (`DHr_0`).
3. **Dual-Initiator Glare Vulnerability Without Ephemeral Binding**:
   Because `initialRk` depended solely on static `(IK_A, IK_B)`, simultaneous session resets relied on static-root responder self-healing (`tryHealResponderAndDecrypt`), which could replay against the same static root if `IK_B_priv` was ever exposed.
4. **Misleading Identifier Naming**:
   Variables named `x25519PrivateKey`, `x25519PublicKey`, and `x25519Fingerprint` obscured that all keys are NIST `P-256` (`secp256r1`).

---

## 3. Evaluation of Handshake Replacements

Before implementing `PMDR3:`, three candidate designs were evaluated against PulseMesh's architectural constraints (`100% FOSS GPL-3.0`, Android 15/16 `16KB` ELF page alignment, ~3.3 MB Lite APK budget, offline store-and-forward DTN mesh routing, and zero-dependency single-file HTML Web PWA parity):

| Criterion | Option A: `libsignal-client` (`libsignal-android` + WASM) | Option B: Interactive `Noise_XX` (`-> e`, `<- e, ee, s, es`, `-> s, se`) | Option C: `Noise_IK` / X3DH-Style Signed-Prekey Handshake on `P-256` (`PMDR3:`) |
| :--- | :--- | :--- | :--- |
| **First-message forward secrecy** | Yes (X3DH with signed + one-time prekeys) | Yes (after 1.5 RTT interactive exchange completes) | **Yes** (`EK_A` deleted immediately; rotating `SPK_B` deleted on rotation) |
| **Zero-RTT async / offline DTN delivery** | Yes (requires central prekey server for one-time prekeys; signed prekey works offline) | **No**: requires live 3-message interactive handshake before sending ciphertext | **Yes**: works over 1-way QR scan, NFC tap, BLE `KEY_ANNOUNCE`, and multi-hop DTN |
| **Single-file offline Web PWA (`crypto.subtle`)** | Poor: requires bundling Curve25519/Rust WASM into `pulsemesh_web.html` | Medium: requires custom JS Noise state machine + buffering queued DMs | **Native**: uses built-in WebCrypto `P-256` `ECDH`, `ECDSA`, `HKDF`, and `AES-GCM` |
| **Android APK size & 16KB page alignment** | Heavy: adds ~5 to 8 MB Rust JNI `.so` per ABI | Zero native `.so` if written in pure Kotlin | **Zero native `.so`**; uses Android platform BoringSSL/Conscrypt JCA |
| **Compatibility with existing `P-256` accounts** | Breaks existing `P-256` identity keys and 60-digit safety numbers (uses Curve25519) | Preserves `P-256` if instantiated as `Noise_XX_P256_AESGCM_SHA256` | **100% compatible** with existing `P-256` identity keys and safety numbers |

### Recommendation

We recommend and implement **Option C: X3DH-Style Signed-Prekey Bootstrap over NIST `P-256` (`PMDR3:`)** (structurally equivalent to Signal's 3-DH signed-prekey X3DH handshake / non-interactive `Noise_IK` augmented with a signed prekey).

- Why not `libsignal-client`? Bundling Rust JNI binaries + WASM into the ~3.3 MB Lite APK and single-file offline HTML portal adds megabytes of native/WASM code and breaks existing `P-256` account keys and safety numbers, whereas `P-256` `ECDH` + `ECDSA` + `HKDF-SHA256` + `AES-256-GCM` are hardware-accelerated and natively available in both Android JCA and W3C `crypto.subtle`.
- Why not `Noise_XX`? In off-grid disaster/trail meshes, peers frequently scan a contact QR code once or forward store-and-forward DTN bundles across 3 to 7 hops when the recipient is out of direct range. Interactive 3-message handshakes stall message transmission whenever a live bidirectional channel is unavailable.
- Why `PMDR3:` Signed Prekeys? Every node publishes an ECDSA-signed medium-term `P-256` Signed Prekey (`SPK`) alongside its `IK` in QR codes, NFC payloads, `KEY_ANNOUNCE` broadcasts, `/api/state`, and `@username` claim records. The initiator generates a single-use ephemeral keypair `EK_A`, computes 3 Diffie-Hellman agreements (`IK_A x SPK_B`, `EK_A x IK_B`, `EK_A x SPK_B`), initializes the Double Ratchet against `SPK_B` (never `IK_B`), and immediately destroys `EK_A_priv`. Once `SPK_B` rotates and its old private key expires from the bounded retention window, compromising both long-term identity keys `(IK_A_priv, IK_B_priv)` cannot decrypt recorded `PMDR3:` Message 0 ciphertexts.

---

## 4. `PMDR3:` Specification

### 4.1 Key Types and Encoding

All elliptic-curve keys use NIST `P-256` (`secp256r1`):

- **Public keys**: X.509 `SubjectPublicKeyInfo` (SPKI) DER, Base64-encoded without line wraps.
- **Private keys**: PKCS#8 `PrivateKeyInfo` DER, Base64-encoded without line wraps (wrapped at rest on Android using `AES-256-GCM` under an Android Keystore hardware-backed master key).
- **ECDSA signatures**: `ECDSA` with `SHA-256` over UTF-8 canonical transcripts. Verifiers on both Android and Web PWA accept both ASN.1 DER `(r, s)` (emitted by JCA `SHA256withECDSA`) and 64-byte IEEE P1363 `r || s` (emitted by WebCrypto `crypto.subtle.sign`).

### 4.2 Signed Prekey (`SPK`) Lifecycle and Signature Transcript

Each node maintains an active `SignedPreKeyRecord`:

- `spkId`: 8-character uppercase hexadecimal identifier (e.g. `"A1B2C3D4"`), derived from 4 CSPRNG bytes.
- `spkPub`: Base64 SPKI `P-256` public key.
- `spkPriv`: Base64 PKCS#8 `P-256` private key (local keystore-wrapped only; never transmitted).
- `createdAtMs`: Unix epoch timestamp in milliseconds.
- `spkSig`: `ECDSA-SHA256(IK_priv, UTF8("PM_SPK_V3|" + spkId + "|" + spkPub))`.

**Verification Rule**:
Before accepting or using any peer's `SPK_B`, the initiator MUST verify:
1. `spkPub` is a valid `P-256` SPKI public key, and `spkId` is non-empty (`1..32` ASCII hex/alphanumeric chars).
2. `ECDSA_Verify(IK_B_pub, UTF8("PM_SPK_V3|" + spkId + "|" + spkPub), spkSig) == true`.
If `SPK_B` fails signature verification, session setup MUST **fail closed** (`SignatureException`). It MUST NEVER downgrade to `PMDR2:` or static ECDH.

**Rotation Policy**:
- Active `SPK` rotates automatically every **7 days** (`604,800,000 ms`) and immediately whenever `rotateEncryptionKey()` is invoked.
- Up to **3 previous `SPK` private keys** are retained in a FIFO ring buffer so delayed store-and-forward DTN or offline inbox messages referencing a recently rotated `spkId` still decrypt cleanly; older `SPK` private keys are permanently purged.

### 4.3 `PMDR3:` X3DH-P256 Session Bootstrap

Let Alice (`IK_A`) initiate a session to Bob (`IK_B`, verified `SPK_B` with identifier `spkId`):

1. **Ephemeral Generation**:
   Alice generates a fresh single-use `P-256` keypair `(EK_A_priv, EK_A_pub)`.
2. **Triple Diffie-Hellman (3-DH)**:
   ```text
   DH1 = ECDH_P256(IK_A_priv,  SPK_B_pub)   // 32 bytes: mutual auth (Alice IK -> Bob SPK)
   DH2 = ECDH_P256(EK_A_priv,  IK_B_pub)    // 32 bytes: mutual auth (Alice EK -> Bob IK)
   DH3 = ECDH_P256(EK_A_priv,  SPK_B_pub)   // 32 bytes: forward secrecy (Alice EK -> Bob SPK)
   FF  = 0xFF repeated 32 times             // domain-separation prefix per X3DH spec
   IKM = FF || DH1 || DH2 || DH3            // 128 bytes total
   ```
3. **Initial Root Key Derivation**:
   ```text
   initialRk = HKDF-SHA256(
       ikm    = IKM,
       salt   = 0x00 repeated 32 times,
       info   = UTF8("PULSEMESH_X3DH_P256_V3"),
       length = 32
   )
   ```
   Alice immediately zeroes and discards `EK_A_priv` (only `EK_A_pub` is retained in session metadata until Bob's first ratchet reply arrives).
4. **Initial Double Ratchet Step (Against `SPK_B_pub`, Never `IK_B_pub`)**:
   Alice generates her first Double Ratchet keypair `(DHs_A0_priv, DHs_A0_pub)` and computes:
   ```text
   dhOut          = ECDH_P256(DHs_A0_priv, SPK_B_pub)
   (rk_1, cks_0)  = HKDF-SHA256(
       ikm    = dhOut,
       salt   = initialRk,
       info   = UTF8("PULSEMESH_DR_RK_V3"),
       length = 64
   )
   ```
   Alice sets `dhRemotePub = SPK_B_pub` and `pendingHandshake = (ik = IK_A_pub, ek = EK_A_pub, spkId = spkId)`.
   While `recvChainKey` is empty (before Bob's first reply is received), Alice attaches `ik`, `ek`, and `spkId` to outgoing `PMDR3:` envelopes (mirroring Signal's `PreKeySignalMessage` so out-of-order mesh delivery of Message 1 before Message 0 still bootstraps cleanly). Once Alice decrypts a reply from Bob (`recvChainKey` non-empty), `pendingHandshake` is cleared and subsequent envelopes omit `ik`, `ek`, and `spkId`.

5. **Responder Bootstrap (Bob)**:
   When Bob receives a `PMDR3:` envelope containing `ik`, `ek`, and `spkId` (and either has no session with Alice or is authenticating a fresh session reset):
   - Bob verifies `ik` matches Alice's trusted `IK_A_pub` (or TOFU-verifies `IK_A_pub`) and validates `ek` as a valid `P-256` SPKI key.
   - Bob looks up `SPK_B` by `spkId` in `(activeSpk + retainedHistoricalSpks)`. If `spkId` is unknown, decryption fails closed.
   - Bob computes:
     ```text
     DH1 = ECDH_P256(SPK_B_priv, IK_A_pub)
     DH2 = ECDH_P256(IK_B_priv,  EK_A_pub)
     DH3 = ECDH_P256(SPK_B_priv, EK_A_pub)
     initialRk = HKDF-SHA256(0xFF*32 || DH1 || DH2 || DH3, 0x00*32, UTF8("PULSEMESH_X3DH_P256_V3"), 32)
     ```
   - Bob initializes his responder candidate state with `rk = initialRk` and `dhs = (SPK_B_priv, SPK_B_pub)`, performs the standard receiving DH ratchet step against header `dh = DHs_A0_pub` (`info = "PULSEMESH_DR_RK_V3"`), verifies the 128-bit `AES-256-GCM` authentication tag over the `PMDR3:` header AAD, and commits the session state only if AEAD decryption succeeds.

### 4.4 `PMDR3:` Wire Envelope and AEAD AAD

Every `PMDR3:` message is formatted as:

```text
PMDR3:<Base64_NoWrap(UTF8(JSON))>
```

JSON fields:
```json
{
  "v": 3,
  "ik": "<Base64 SPKI IK_A_pub, present only on pre-reply handshake messages>",
  "ek": "<Base64 SPKI EK_A_pub, present only on pre-reply handshake messages>",
  "spkId": "<8-hex Bob SPK ID, present only on pre-reply handshake messages>",
  "dh": "<Base64 SPKI current sender ratchet key DHs_pub>",
  "n": 0,
  "pn": 0,
  "ct": "<Base64(12-byte IV || AES-256-GCM ciphertext || 16-byte GCM tag)>"
}
```

**Header AAD**:
```text
UTF8("PMDR3|" + ik + "|" + ek + "|" + spkId + "|" + dh + "|" + n + "|" + pn + "|") || extraAad
```
(When `ik`, `ek`, and `spkId` are omitted on post-handshake envelopes, their slots in the pipe-delimited AAD are empty strings: `"PMDR3||||<dh>|<n>|<pn>|"`.)

**Chain KDF** (unchanged from Signal specification):
- `msgKey = HMAC-SHA256(chainKey, 0x01)` (32-byte `AES-256-GCM` message key, deleted immediately after single encrypt/decrypt use)
- `nextChainKey = HMAC-SHA256(chainKey, 0x02)`
- Up to `MAX_SKIP = 100` out-of-order skipped message keys cached per session, keyed by `"<dh>|<n>"`.

---

## 5. Transport Distribution of Signed Prekeys

Signed prekeys (`spkId`, `spkPub`, `spkSig`) are distributed across all pairing and discovery transports:

1. **QR Code Pairing (`QrPairingRouter.kt` & `web-pwa/src/qr/qrScanner.js`)**:
   `pulsemesh://join?id=<nodeId>&cs=<callsign>&pk=<IK_pub>&spkid=<spkId>&spk=<spkPub>&spksig=<spkSig>`
2. **NFC Tap-to-Pair & Contact JSON Cards**:
   `{"nodeId":"...","callsign":"...","publicKeyBase64":"...","spkId":"...","spkPub":"...","spkSig":"..."}`
3. **BLE / Wi-Fi / Relay `KEY_ANNOUNCE` Control Packets**:
   `senderPubKey` carries `IK_pub` (preserving read compatibility for `v2.1.4` nodes), while `payload` carries `{"ik":"<IK_pub>","spkId":"<spkId>","spkPub":"<spkPub>","spkSig":"<spkSig>"}`.
4. **Account Directory (`UsernameClaimRecord` & Cloudflare Worker `/v1/users/:username`)**:
   Public claim JSON carries `spkId`, `spkPub`, and `spkSig` verified against `publicKeyBase64`.

---

## 6. Legacy Interoperability and Non-Silent Warning Policy

1. **Outgoing DMs to `v2.1.5+` Peers (with `SPK`)**:
   Always use `PMDR3:`. If the peer's advertised `SPK` signature is invalid, encryption fails closed (`SessionFailed`) and surfaces `"secure session could not be established"`.
2. **Outgoing DMs to Legacy `v2.1.4` Peers (Identity Key Only, No `SPK` Yet)**:
   If a peer has published only a bare `IK_B_pub` with no `SPK`, `PMDR2:` is used **only with an explicit UI warning badge** (`"legacy PMDR2: no prekey forward secrecy on msg 1"`), and automatically upgrades to `PMDR3:` as soon as the peer advertises a valid `SPK`. Outgoing encryption **never** falls back to static ECDH (`E2EE_ECDH_V2:`) or plaintext.
3. **Incoming Legacy Messages**:
   - Incoming `PMDR2:` envelopes continue to decrypt for in-flight pre-upgrade sessions.
   - Incoming `E2EE_ECDH_V2:` envelopes from `v1.x` clients decrypt read-only and are prominently labeled `"legacy, no forward secrecy"` in both Android and Web PWA chat bubbles.

---

## 7. Key Derivation Portability and Iteration Alignment

1. **API 24+ Portable `PBKDF2-HMAC-SHA256` (Zero SHA-1 Fallback)**:
   Android's JCA `SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")` requires API 26 (`Android 8.0`), while PulseMesh targets `minSdk = 24` (`Android 7.0`). Rather than silently falling back to `PBKDF2WithHmacSHA1` (which broke cross-device vault portability), PulseMesh uses native JCA `PBKDF2WithHmacSHA256` on API 26+ and a bundled pure-Kotlin RFC 8018 Section 5.2 `PBKDF2-HMAC-SHA256` implementation over platform `HmacSHA256` (API 1+) on API 24-25.
2. **Iteration Counts**:
   - **`PV3:` Account Vaults & `deriveVaultUnlockProof`**: `600,000` iterations of `PBKDF2-HMAC-SHA256` across Android, Web PWA, and Cloudflare Worker. (Earlier builds derived `deriveVaultUnlockProof` at `100,000` iterations; during account recovery, clients send both the `600,000`-iteration proof and a secondary `100,000`-iteration legacy proof so pre-`v2.1.6` accounts can still recover under the same 5-attempt lockout.)
   - **`.pmbackup` Offline Archives (`PMBK2:`)**: `600,000` iterations of `PBKDF2-HMAC-SHA256`. Since 2.5.0 the encrypted JSON has two more fields, which older versions and the web app ignore: `account` (the account backup, with every message) and `media` (photos, recordings and files, in pieces, each with the messages it belongs to).
   - **`PM3:` Encrypted Channels & `pm3_` Topics**: `210,000` iterations of `PBKDF2-HMAC-SHA256` with independent domain-separated salts (`PULSEMESH_CHANNEL_ENC_KEY_V3` and `PULSEMESH_CHANNEL_TOPIC_KDF_V3`), or `HKDF-SHA256` when using a generated 256-bit `PMCK3:` random channel key.
   - **Local Device App Lock PIN**: `100,000` iterations of `PBKDF2-HMAC-SHA256` (local UI lock only; never used to derive identity vault keys).

---

## 8. Files and Photos in Private and Group Chats (2.5.0+)

The shared channel is public: files sent there travel as before (`FILE_OFFER` and `FILE_CHUNK` in plain Base64) and anyone who hears them can read them. Files in a contact chat or a group chat are encrypted as follows.

### 8.1 Offer

Each sending of a file has its own random 256-bit AES key. The transfer ID is `ft_` + the first 8 bytes, in hex, of `SHA-256("PMF1 id" || key)`. The offer is an ordinary chat message of the chat: `E2EE_DM` for a contact (the usual ratchet), `GROUP_CHAT` for a group (the group key). It adds no key exchange. Its plaintext is a readable sentence that says a file was sent and that PulseMesh 2.5.0 or newer is needed to open it, followed by the offer as Unicode variation selectors, one per byte, which screens do not draw (byte `b` below 16 is `U+FE00 + b`, otherwise `U+E0100 + b - 16`). Only the run of selectors at the very end of the text is read.

| Bytes | Field |
| --- | --- |
| 3 | `'P'`, `'F'`, version `1` |
| 1 | flags: bit 0 set if `ref` is present |
| 32 | AES-256 key |
| 4 | file size, big endian |
| 2 | chunk size, big endian |
| 6 | `ref`, only for a file that is offered again: first 6 bytes of `SHA-256(ID of the message that first offered it)` |
| 1 | type: 1 to 18 for a common MIME type (see `FileCrypto.TYPES`), or 0 |
| 1 + n | only if type is 0: length and MIME type, at most 32 bytes (a longer one is sent as `application/octet-stream`) |
| rest | file name in UTF-8 |

The literal MIME type and the name together take at most 48 bytes. A longer name is cut and keeps its ending. The chunk count is `max(1, ceil(size / chunk size))`.

The offer is this small because the whole wire packet has to stay under 2048 bytes: a 2.4.9 phone that only has Bluetooth LE GATT crashes when it forwards a longer one.

The offer names no chat. The receiver files it under the chat of the phone whose message opened. There is no version field for contacts, so a 2.5.0 phone sends the same thing to every contact. A 2.4.9 phone decrypts the message, shows the sentence, and ignores the chunks because it saw no `FILE_OFFER`. Copying that message on 2.4.9 also copies the hidden text, which includes the file key.

### 8.2 Chunks

Chunks keep the packet type `FILE_CHUNK` and the payload `{"tid", "idx", "total", "data"}`. `data` is Base64 of `nonce (12 bytes) || AES-256-GCM(chunk) || tag (16 bytes)`, with the associated data `PMF1|tid|idx|total`. A changed chunk, a chunk moved to another number or transfer, or a changed count does not open. A file is stored only when every chunk opened and each has the length that the size and chunk size give.

On air a chunk shows the sender and recipient IDs, the transfer ID, its number, the count and its length. It shows no name, type, hash or content.

A receiver keeps a chunk that arrives before its offer for up to 5 minutes: at most 64 such chunks, 32 from one sender ID.

### 8.3 Delivery and Sending Again

A `CHAT_ACK` or read receipt for the offer does not mark a file as delivered. Only `FILE_ACK` with `{"tid", "p"}` does, where `p` is the first 16 bytes, in hex, of `HMAC-SHA256(key, "PMF1 ack|" || tid)`. The receiver sends it when the file is complete, in a packet with the ID `fack_` + transfer ID + `_` + the first 8 digits of `p`, so that nobody who only heard the chunks can use up that ID first. A refused `FILE_ACK` does not count as seen.

A file that is sent again gets a new key, a new offer with `ref` and a new message ID (the first ID + `~r` + 4 hex digits), so that a phone that has the first offer processes it. The receiver keeps one entry per file: if it is complete it only answers with `FILE_ACK`, otherwise it takes the new chunks into the same entry. A 2.4.9 phone shows the sentence once more.

### 8.4 Limits

A file is sent up to 32 MiB over Wi-Fi and 2 MiB over Bluetooth alone, and not at all to someone who is only reachable over the internet; a larger offer is not taken. Unfinished incoming transfers have a rank: encrypted above plain, and within each, from a chat the user has dealt with above any other. A contact chat counts when the user has written to the contact or verified them, a group only when the user created it or has written in it, because anyone can send an invite to their own group. A plain offer for a group never counts.

Each rank has its own limits: one sender at most 4 transfers and 128 MiB of declared size, all senders together at most 16 transfers and 256 MiB. Within a rank, a transfer that got a new chunk in the last 60 seconds is never dropped. A new offer takes the place of stalled ones (without any chunk yet, or none for 60 seconds), the least advanced first. If the active ones alone leave no room, the new offer is refused; its sender can send the file again later.

Together, unfinished transfers hold at most 256 MiB of received bytes in memory. Beyond that, a transfer of a higher rank takes from lower ones, or from stalled ones of its own rank; if there are none, the one that is receiving is dropped. A transfer that gets no chunk for 30 minutes is dropped. Unfinished transfers are kept in memory only.

Chunks of an offered file have their own flood allowance (400 per 10 seconds); chunks are not relayed over further hops, and chunks are never sent over the internet relay. A 2.4.9 phone does not forward `FILE_CHUNK`, `FILE_OFFER`, `FILE_ACK` or `FILE_RESUME`. A large file, or a file for a contact who is only reachable over the internet, therefore stays incomplete and the chat says so.

### 8.5 Older Senders

A plain `FILE_OFFER` needs the SHA-256 of the file as 64 hex digits, as 2.4.9 sends it, and the received bytes must match it. One from a 2.4.9 phone that is addressed to this phone's ID, in full or by its last four characters (which is how 2.4.9 addresses a private chat), is shown in that sender's chat, marked "Not encrypted". Plain files for other phones or for groups are not saved. A plain file or voice note never counts as a message of the contact. A chunked voice note is stored only if the text inside opens with the sender's key (contact chat) or the group key (group chat) and is a voice note.

---

## 9. Edits, Unsends, Reactions and Receipts (2.5.0+)

### 9.1 Packet and Encryption

A change to a stored message is a `MSG_CHANGE` packet. Its payload is encrypted the way the message was: the direct message ratchet for a private chat, the group key for a group, the `ENC:` form for `#TacNet-Encrypted`. In the public channel it is not encrypted. The plaintext is `[[PM_CHANGE_V1]]:` followed by JSON:

| Field | Meaning |
|---|---|
| `op` | `edit`, `unsend` or `react` |
| `id` | ID of the message |
| `at` | Time of the change in milliseconds. An edit or reaction that is not newer than the last one is ignored |
| `text` | New text (`edit`) |
| `emoji`, `on` | Reaction, and whether it is set or taken back (`react`) |
| `to`, `by`, `pk`, `sig` | Group and public channel only, see 9.2 |

A text that starts with `[[PM_CHANGE` is never shown or stored as a message, whatever packet carried it. A sender puts an invisible U+2060 in front of typed text that starts this way, so that it stays a message.

### 9.2 Who May Change What

* Private chat: only the contact whose session decrypted the change, only in the chat with them, and `edit` and `unsend` only for their own messages.
* Group and public channels: a group key or a channel does not say who wrote, so the change is signed. `to` is the group ID, `ALL` or `ENC_TACNET`, `by` is the signer's node ID, `pk` their public key, and `sig` is ECDSA (SHA-256) over the JSON array `["PM_CHANGE_V1", to, by, op, id, at, text, emoji, on]` (empty string or `false` for absent fields). The receiver takes it only if `by` is a full node ID that is derived from `pk`, and, for `edit` and `unsend`, only if the message was received under that same full ID. No other key counts, however long it has been known. A message received under a short ID (such as the Bluetooth beacon copy of a short public message) or under an ID that is not derived from a key (browser guests) cannot be edited or unsent by anyone else, also if the short ID is resolved later. The full copy of a beacon message is a message of its own and can be. In a group `by` must be a member.
* Edit and unsend apply to the signer's own message only. Files, media, SOS and entries the app writes cannot be edited.
* Reactions in the two public channels stay the clear `REACTION` packet, which counts nowhere else (except for a web portal guest in the guest's own chat).

`MSG_EDIT`, `MSG_UNSEND`, `MSG_READ` and `DTN_CUSTODY_ACK` are ignored. A change that cannot be encrypted yet waits on the sender's phone.

A change that arrives before its message is checked when it arrives, kept encrypted for 72 hours by chat, author and message ID, and applied when the message is stored. An unsent message is then stored as unsent: its text or file is never shown, counted as unread or announced. At most 20 changes are kept per author, 100 for contacts, 40 for other private and group senders and 40 for the public channels, so one kind cannot push out another.

Unsending a file stops its chunks and retries, removes its queued copies (including the `~r` offers), stops an incoming transfer of the same author in the same chat and deletes the stored file if no other entry uses it. Private changes are handed to the same neighbours as private messages.

### 9.3 Receipts

A receipt says that the message was opened. A private or group message that did not open with the key of the contact or group is confirmed to nobody, not even without proof, and a public channel packet is never confirmed with proof. In a private chat only the guests of the web portal, who write in the clear, get a receipt for such a message, without proof.

The payload of `CHAT_ACK` and `CHAT_READ` stays the message ID. The proof is at the end of the packet ID and names the payload that was opened: `hash` is the SHA-256, in hex, of the payload string exactly as it arrived. A proof is the first 16 bytes, in hex, of an HMAC-SHA256 over one of these texts, where `acker` is the acker's node ID in upper case hex without `0x`:

| Where | Packet ID ends in | Secret | Text |
|:---|:---|:---|:---|
| Private chat | `_p<proof>` | P-256 ECDH of the two identity keys | `PM_RCPT_V1|type|message ID|acker|hash` |
| Group, every member | `_p<proof>` | group key | `PM_RCPT_G1|type|group ID|message ID|acker|hash` |
| Group, a member with a certified key of the author | `_m<proof>_p<group proof>` | P-256 ECDH of the two identity keys | `PM_RCPT_M1|type|group ID|message ID|acker|hash` |

The author keeps the hashes of the payloads it sent under each message ID (up to 16 for each, also after a re-encryption or a re-send, across restarts; the records of about the last 1,000 private or 500 group messages, and none of a message or group that was deleted or a message that expired) and accepts a proof only for one of them. There is no proof for a public channel. A receipt for a private or group message counts only from who it was sent to, whatever transport brought it. Once a contact has proved something that only they can (a private receipt, a member proof, or a group tag of section 10), a receipt of theirs without proof is ignored.

A member uses for the author the key that the message brought, if it is certified as the author's ID or as a member's, or else a certified key it already has. The author decides for each entry of its member table that a receipt is for, whatever node ID the receipt names. It knows a key for an entry if a public key it has seen certifies an ID of the entry (for an entry of four characters: a full ID ending in them), or if it has the key of a contact the user chose under such an ID, as for an ID made from a name. Only a member proof with one of these keys ends the waiting for that entry, and a receipt without proof does not count for it once one of them has proved. The group proof alone then says only that some member has the message: the chat shows it as delivered and the message goes on waiting. For an entry without a known key the group proof is enough.

A receipt without a valid proof shows a message as delivered at most. It never marks it as read. It ends the quick retries, as before, but the message is still sent again after a key change while its copy is queued. Only a private message can be marked as read. Receipts for `chg_` IDs are ignored.

The queued courier copy of a private message is removed by a proven receipt, and that of a public channel message by any accepted receipt. A copy that was confirmed without proof is kept for 1 hour at most, only the newest 3 per destination, behind everything else in the queue.

**Group messages and group states.** A queued `GROUP_CHAT`, `GROUP_INVITE` or `MSG_CHANGE` of a group waits for the members who were in the group when it was written (for an invitation: those it wraps the key for) and are still in. A member who was removed and added again counts as one who came later. A `GROUP_CHAT` or `GROUP_INVITE` is removed when every member it waits for has confirmed it with proof, or it expires. A receipt without proof from a member does not end the waiting; once nothing but such receipts is missing, the copy is treated like any copy that was confirmed without proof. From a contact who has proved a receipt in a private chat it is ignored. Changes are not confirmed and wait until they expire. A newer state of a group takes the place of the queued one for each member it is for. Who is still waited for is stored with the queued copy on the sending phone only, and is not sent.

A member who is added later is not waited for, also if the copy is made again or the message first had to wait for a key. A group copy queued by 2.4.9 is given the members who are in when it is first looked at. Messages that a web portal guest writes to a group have no such list.

A queued group packet is not handed to a phone that has confirmed it, was removed, or was added later. Other phones may get it and carry it. Under a key that is no longer live it is handed to nobody: a message or change is encrypted again with the key in use, under the same ID, or waits until there is one, and an old state waits for the newer one that takes its place. A waiting message is also encrypted again when the group gets a new key and nobody came in since it was written. There is one group key, so a member who came in later can overhear such a copy, although it is not handed to them. A phone that is given a new live key sends the newest of these messages (at most 5, of the last 10 minutes) at once.

The queue is handed over, both on connect and in answer to `DTN_BLOOM_SYNC`, in this order: SOS and group invites; up to 12 of this phone's newest queued edits and unsends for each chat, each directly behind its message if that is still queued; other messages; copies confirmed without proof. Which message a queued change is about is stored on the sending phone only and is not sent.

### 9.4 Copies That Arrive Again

Packet IDs seen are only remembered while the app runs. For message and group packets the ID alone does not count: the same ID with other content (type, sender, destination, group, payload, attached key or wrapped keys) is another packet, also for the radios and for relaying. A packet that does not open therefore never uses up the ID of a message.

A received message is also noted with its author's ID and, if it opened, the hashes of the payloads that opened (the first and the latest 7). A packet that matches a stored message of the same author is not opened, counted or announced again; only the `CHAT_ACK` is sent, with proof if that payload had opened. The notes about a stored message stand at the end of its badge, behind the writer's note; `|`, `[` and `]` are removed from everything a sender chooses before it is put into a badge. A message that opens and has the text of the stored one, or whose stored one was edited or unsent, is confirmed with proof of the new payload and shows nothing again.

The text of a stored message changes only with a `MSG_CHANGE`, which names the message inside its encryption. Another private message that opens under the ID of a stored one is stored as `id~1`, whatever its time: the ID and the time of a packet are not encrypted. A sender who edits a message that may be re-sent queues the change as well, and a proven edit of the entry `id`, also one older than the edit that is applied already, removes every `id~n` of the same author that had opened and has the text of that edit. A proven unsend of `id` applies to `id` and to every `id~n` of the same author that had opened, in whatever order they arrive. An edit that arrives after an unsend changes nothing. A change is also kept for later when the message under its ID is someone else's, so that it still applies to the author's message that arrives after it; kept reactions make room before kept edits and unsends. A reaction of this phone to an `id~n` names `id`.

One limit is accepted: if someone who relays passes a later message of the sender off as `id` before the real `id` arrives, the real one is stored as `id~1`, and an edit of `id` can then leave the older text there as an extra entry.

A packet that does not open but whose ID is that of a message the same contact proved before neither resets the session nor asks for a re-send, and is not confirmed. An entry that 2.4.9 stored is confirmed with proof if its packet opens now, and else without proof if it is encrypted for this chat. An entry that was stored without opening gives up its ID to a message that opens, and changes are never applied to it.


### 9.5 Older Versions

Phones up to 2.4.9 ignore `MSG_CHANGE` and do not forward it, so they keep the old text. Their `MSG_EDIT` and `MSG_UNSEND` are ignored. Their receipts carry no proof, so their messages show as delivered and never as read, the courier copy of a private message stays for up to 1 hour (that of a group message as long as other members have not confirmed it, then for up to 1 hour), and anyone who can send packets under their node ID can forge that delivery mark.

---

## 10. Groups (2.5.0+)

### 10.1 Who Is a Sender and Who Is a Member

The group ID, the name and the member IDs are on the air, so the source ID of a packet proves nothing. A sender is proven by the key that made their wrapped key or tag, and only if that key matches their full node ID, or is the key of a contact the user verified or wrote to (and that has not changed unasked).

A phone records a full member ID as proven only for a contact the user chose (verified, wrote to, or picked as a member), or from a state of 2.5.0 whose tag is good. In a list of 2.4.9 every other entry, of four characters or of sixteen, is kept as four characters: it cannot change the group, and it gets no key unless it becomes a contact the user chose. This also holds for groups stored by 2.4.9. If such a member changes the group, the user is told once to write to them or verify them.

**This phone's own ID.** In groups a phone always goes by the ID that its key certifies, and uses it as the source of its group packets other than messages. After signing up a phone uses an ID made from its name until its next start. That is only another name for the same member: it changes no state, and group packets for it are taken. A member picked by such an ID is entered with the ID of the key in their name claim. For 2.4.9 the key is also wrapped under the last four characters of the name's ID, and every group packet with a member list (`GROUP_INVITE`, `GROUP_CHAT`, `MSG_CHANGE`) names both IDs: a 2.4.9 phone drops one that does not have the ID it uses at the time.

A group stored by 2.4.9 can list a member by the last four characters of their name's ID. They are linked to the ID of the key only if the name belongs to a contact the user chose and the key in the claim is the one this phone already has for that contact. A claim alone links nobody.

When a phone gets a new key and the old one can sign for it, it records its own new ID like any replacement. If a member then adds the new ID as somebody new, because nobody heard the proof, the phone drops its own record and takes theirs.

### 10.2 The State of a Group

Every packet about a group carries the whole state as its sender knows it, never only a change. A phone merges it into its own state. The result does not depend on order, repetition or missed packets.

**Members.** One entry per person, keyed by the first ID they had in the group, with two parts that are merged separately:

* a number: odd while they are in, even when they are out. Adding, removing and adding again each raise it by 1. The larger number wins. At most 1,000,000.
* the ID they use now and how many times it changed. The larger count wins, then the greater ID. An accepted identity replacement (`NODE_REPLACED`) raises only this count, also for someone who is out, so a new ID never undoes a removal and a member who missed the replacement cannot undo it. A move from a four character ID (a web app up to 2.4.9) changes no group entry.

Entries of people who are out are kept as long as the group. Both the first ID and the ID in use of an entry that is out are out, also if another entry has the same ID. Adding someone raises every entry that has their ID as either of the two. If another ID would come back in by that, its entry is raised too, to out. At most 250 entries.

Four characters stand for nobody any more once a full ID with that ending is or was in the group. Removing four characters also removes the full IDs with that ending whose number is not higher. Four characters that are linked to the ID of a key (10.1) are written like an ID that changed, and the full ID gets an entry of its own. They stand for nobody as long as that entry exists. Without it the link counts for nothing.

**The sender's own entry.** About themselves a sender can only say that they are out. A higher odd number for their own ID, or their ID in another entry, is ignored, and the rest is merged. A new entry with their ID is ignored too unless they are in already: then it is needed to know who goes out with them. A removal of either entry puts that ID out, also if the other phone has another ID for them by then. A state counts only if its sender is in the group on the phone that receives it.

**The name** has its own number. The larger wins, then the greater text.

**Keys.** Each key has a number, and the *outs* it was made with: the first 12 bytes of the SHA-256 of all entries that are out or whose ID changed, sorted by first ID and joined with commas, or empty if there are none. Each is `<first ID>`, then `:<number>` if they are out, then `><ID now>@<count>` if the ID changed. The ID in use is part of it because whoever else is listed with the ID of someone who is out is out as well. Linked four characters are left out while the person they stand for is in. A key is live only while the outs of the state are the same, that is, while nobody went out and no ID was replaced since it was made. The key in use is the live one with the highest number, then the greater text. Numbers go up to 1,000,000.

A key in a packet is taken only if the outs of the sender's table equal those of the merged state and the sender is still in. The outs are worked out from the table and never sent. A key that a phone knows with one outs is not taken again with another, unless its number is 0. After a removal or a leave no old key counts, whatever its number, and the next one is numbered after the highest known number below 500,000.

A phone keeps up to 6 keys. It sends with the one in use, and reads messages with any live one, so that messages in flight are not lost. A key that is not live opens nothing.

Who gave a number to an entry and who made a key are also sent. No tag proves who did it, only who says so. They do not decide who is in, a number or a key, and no phone shows them as the one who did it (10.8). A phone does not store a claim that its own user, by any of their IDs or the four characters of one, gave an entry its number, unless it already has that from its own change. It keeps what it had for that number, or nobody. Otherwise it would pass the claim on in its own name.

### 10.3 When a Phone Sends What

* **A change by the user** (new group, member added or removed, new key): the new state with a new key, to all members as a `GROUP_INVITE`.
* **No live key** (someone left, an ID was replaced, or two removals met): the phone that wants to write next makes a key and sends it to all members, then the message. A group for which a phone was never given a key gets none this way.
* **The sender of a state is behind**: this phone's state, for that member only.
* **A message does not open**: this phone's state goes to its writer, or to all members if the writer is not known as one. Whichever of the two is behind catches up by it.
* **A message uses an older live key**: the state goes to its writer.
* **Someone who is out sends something for the group**: only their own entry, with an empty name, so that they learn that they are out and nothing else.

The answers go to the same member at most once in 10 minutes for the same state. A phone remembers at most 500 answers, and apart from those at most 500 to people who ask to join (10.6), so that strangers cannot use up the places of members. An answer without a live key travels as a `GROUP_JOIN` with `payload` = `state`.

What a phone has queued for a group goes out under a live key only (9.3). The chat shows a group message as delivered once one member has confirmed it, and the message goes on waiting for the others.

A member added by `@name` must be a contact the user chose, under the key that the claim of that name has. Otherwise nobody is added and the user is told.

A member whose key the phone does not know is named on its screen and gets the state when the key arrives. One whose key is known but proves nothing is named too, with the advice to write to them or verify them, and gets it then.

### 10.4 Format

`payload`, `groupName`, `memberIds` and the wrapped keys (`GW2:`, one per member under the last four characters of the ID) of a `GROUP_INVITE` are as in 2.4.9. `ekeys` also holds a block that 2.4.9 does not read:

```json
"pm3": {"m": "<ID>:3/1,<ID>,<ID>><ID now>@1", "n": 1, "k": 4, "w": "<ID>", "t": ["<tag>", ""]}
```

* `m` is the table: `<first ID>[:<number>][/<position>][><ID now>@<count>]`, sorted by first ID and joined with commas. IDs are 16 hex digits in upper case, or the last four where nobody is proven. The number 1 is left out. The position is that of the entry of whoever gave the number, from 0.
* `n` is the number of the name, `k` that of the key, and `w` the ID of who made the key.
* `t` has one tag for each full ID that is in, in the order of the IDs in use, or an empty string for one this packet is not for. A packet addressed to one phone has a single tag.

A tag is the Base64 of the first 16 bytes of `HMAC-SHA256(secret, text)`. `secret` is the P-256 ECDH secret of the sender's and that member's identity keys. `text` is the JSON array `["PM_GROUP_V3", kind, groupId, sender ID, member ID, groupName, m, n, k, w, hex SHA-256 of the group key]`, with an empty string as the last element if there is no key. The kinds:

| Kind | Packet | Table | Key |
| --- | --- | --- | --- |
| `invite` | `GROUP_INVITE` | whole | the one in use |
| `state` | `GROUP_JOIN`, `payload` = `state` | whole, or one entry for someone who is out | none |
| `leave` | `GROUP_LEAVE` | whole, with the sender out | none |
| `join` | `GROUP_JOIN`, `payload` = `join` | empty | see 10.6 |
| `join_no` | `GROUP_JOIN`, `payload` = `no` | empty | none |

**Marked keys.** A group key made by 2.5.0 is 24 random bytes followed by the first 8 bytes of `SHA-256("PM_GROUP_KEY_V3" + those 24)`. To 2.4.9 it is an ordinary AES-256 key. An invitation without `pm3` whose wrapped key carries the mark had its proof taken off, and is refused.

A refused invitation does not use up its packet ID.

### 10.5 Invitations to a Group a Phone Does Not Have

An invitation is taken only if the wrapped key opens with the sender's proven key and both the sender and this phone are in. With `pm3`, from a contact the user wrote to or verified, it joins at once. From anyone else, and from anyone at all without `pm3`, it waits as a request, with no notification, unread count or stored message. A request without `pm3` says that the name and the members are not confirmed, and accepting it records only the sender and this phone as proven.

There is one request for each group. The sender of the waiting one and members it proves add their state to it, and accepting takes the result. A contact's invitation takes a stranger's place. Strangers have 5 places, one each, and a new stranger takes the oldest stranger's place. Contacts have 10.

A group that was left or deleted is not made again by a `GROUP_CHAT`. An invitation to it is shown as a request only if it comes from someone who was in it and this phone's own number in it is higher than it was, that is, if someone added this phone again. A declined invitation stays away until this phone's number is higher, or for good if the user chose to ignore the sender.

A backup does not change the key, members or name of a group that is on the phone, and neither does a QR code.

### 10.6 Joining by QR Code

The code of a group carries its ID, name and key and the ID and key of the phone that shows it. The phone that scans it sends that phone a `GROUP_JOIN` (`payload` = `join`) with an empty table, `k` = 0, and two lists of tags of the kind `join`: `t` with the group key's hash and `i` with an empty one. `i` proves who asks, `t` that they have the key in use. If the code was on screen within the last hour, the shower adds them with a normal change. Otherwise, within a day of showing it, it answers `payload` = `no`, and both users are told that a member must add them. A code ends when anyone goes out of the group.

### 10.7 Leaving

A `GROUP_LEAVE` is the leaver's state with themselves out. The other members then have no live key until one of them writes.

### 10.8 Messages and Lines in the Chat

A `GROUP_CHAT` never makes or changes a group, whatever member list it carries. One that no live key opens is not stored, and a later copy is looked at again; the chat gets one notice for each key, with a count, the time of the last one, and the advice to ask a member to add this phone again if it goes on. A message written while the phone has no key waits, and is sent when the key arrives.

Each addition, removal, leave, new ID or new key that another phone made leaves one line in the chat. The line says what changed and whose message it was, never who did it: any member can name anybody, and others pass that on. If the message says that the user of this phone did it, by any of their IDs or the four characters of one, and this phone did not, the line says so. "Left the group" is said only if the packet of that member themselves says that they are out. A new ID that this phone took from the proof itself (`NODE_REPLACED`) needs nobody's word, and that line names no sender.

The line about someone who comes in says whose message brought them in. If the sender of the state had not heard of a removal that this phone knows, the line says that and who is out.

A line that says that a member who is listed by four characters changed the group, without this phone taking the change, is written only if the packet opens with that sender's key or has a good tag of theirs. A packet that does not is not remembered for that line.

If someone who is not in the group on this phone proves who they are and sends a state or invitation for it, nothing is taken, and the chat says once who it is and what to do: add them, and leave an entry with another ID of theirs as it is. Another phone can have linked the two IDs, and then a removal of the old one puts the new one out as well. For people who are no contacts the user chose, there are at most 3 such lines for each group in a day.

### 10.9 2.4.9

An invitation without `pm3` and without a marked key comes from 2.4.9. For a group a phone has, it can only offer a key to a phone that was never given one, from a current member; this too waits as a request. For a group a phone does not have, see 10.5. A `GROUP_LEAVE` of 2.4.9 cannot be proven: nobody is removed, but the user is told who may have left, and that this is not confirmed. They can remove the member, or keep them, and then only a proven leave counts. 2.4.9 phones take changes made by 2.5.0, without checking them, and do not learn that they were removed.

### 10.10 Limits

* Any member can add and remove others. A member can also spoil a group on purpose, for example by filling the table or using up numbers. Nobody else is locked in: a new group without them is the way out.
* Whoever was removed by one phone while another added them again on purpose stays in. If two members remove each other at the same time, both are out.
* Someone added only by a member who was being removed at that moment, or who left before anyone else heard of it, is not taken by the others: that cannot be told from a removed member who brings someone in. They must be added again. Their own phone and those that refuse them say so (10.8).
* Someone who was removed can still bring in a second identity through a member who has not heard of the removal, and that identity gets the key. This is not prevented: the same person could have been brought in just before the removal, and a rule about who told whom would split honest groups. The chat says whose message brought them in, and that the sender had not heard of the removal (10.8). It does not say who added them, because nobody can check that. Any member can remove them.
* A member who is listed by the ID of their name, and whose key cannot be linked to it (10.1), has to be added again by the ID of their key.
* A group proof shows that a member made the receipt, not which one: any member can confirm in another's name, and that member is then no longer handed the message.
* Who is in a group reads what is sent under its key. A message that waits for someone and is encrypted again after a removal can be overheard by a member who came in after it was written; it is not handed to them. A member who missed an addition can miss the key of a message written just after it, if another addition follows before they are back.
* A phone that has heard nothing of a removal goes on using the last key until it hears one packet of a member who has.

## 11. Calls (2.5.0+)

A call with one contact is encrypted from phone to phone, or it does not take place. A call to several people and the walkie-talkie are open to everyone who receives them, and the screens say so before anyone talks. There is no step from the first to the second: no answer, timeout or error turns a private call into an open one.

Vectors for everything in 11.1 to 11.5 are in `app/src/test/resources/call_vectors.json`. They come from a separate program, not from the app.

### 11.1 Call Signals

A call signal is a packet of type `CALL_RING`, `CALL_RINGING`, `CALL_ACCEPT`, `CALL_ACCEPT_ACK`, `CALL_DECLINE`, `CALL_BUSY`, `CALL_END`, `GROUP_CALL_INVITE`, `CALL_INVITE` or `WEBRTC_SIGNAL`. It carries the header signature `PM_HDR_V2` of its sender, over `srcId`, `id`, `type`, `ts` and the SHA-256 of the payload. One without a signature is dropped.

The signature does not cover the destination. For this reason the payload of a ring and of an accept names the receiver. The payload is text with `|` between its parts:

| Type | Payload with a phone (`PMC1`) | Payload with the web app (`PMW1`) | Payload of an open call |
| :--- | :--- | :--- | :--- |
| `CALL_RING` | `RING\|PMC1\|callId\|to\|callKey` | `RING\|PMW1\|callId\|to` | `RING\|OPEN` |
| `CALL_ACCEPT` | `ACCEPT\|PMC1\|callId\|to\|callKey` | `ACCEPT\|PMW1\|callId\|to` | `ACCEPT\|OPEN` |
| `CALL_ACCEPT_ACK` | `ACK\|PMC1\|callId\|keyHash` | `ACK\|PMW1\|callId` | `ACK\|OPEN` |
| `CALL_RINGING` | `RINGING\|PMC1\|callId` | `RINGING\|PMW1\|callId` | `RINGING\|OPEN` |
| `CALL_BUSY` | `BUSY\|PMC1\|callId` | `BUSY\|PMW1\|callId` | `BUSY\|OPEN` |
| `CALL_DECLINE` | `DECLINE\|PMC1\|callId`, or with `\|KEY` at the end | the same with `PMW1` | `DECLINE\|OPEN` |
| `CALL_END` | `END\|PMC1\|callId` | `END\|PMW1\|callId` | `END\|OPEN` |

* `callId`: 16 random bytes as 32 lower case hex digits, new for every call. The caller chooses it.
* `to`: the 16 upper case hex digits of the ID that belongs to the receiver's identity key (without `0x`).
* `callKey`: a P-256 public key made for this call only, SPKI in Base64 with padding, 124 characters.
* `keyHash`: the first 8 bytes of the SHA-256 of the DER bytes of the `callKey` that the caller took, as 16 upper case hex digits.

A text with a mark that does not have exactly this form is ignored; so are other marks. A text without `|` comes from 2.4.9 or before (11.8).

A receiver acts on a `PMC1` or `PMW1` signal only if the signature is good under the key it holds for that contact, `ts` is present and fresh, and:

* a ring or accept names the receiver's own key in `to`. A ring for another key is answered with `DECLINE|...|KEY`, and the receiver announces its key again;
* everything else has the `callId` of the running call and comes from the contact in it.

A `callId` that was used up is not taken again. A ring with the `callId` of the running call and the same `callKey` is a repetition: the callee sends the same accept once more, with the same key.

The callee stays connected only if the `keyHash` in the ACK is that of its own call key. If the contact has a second phone and the caller took that one, this one ends.

### 11.2 Keys

Both sides compute, with `|` between the parts and all keys as Base64 text in the form in which they were sent:

```
secret = ECDH(call key, call key) || ECDH(identity key, identity key)        (32 + 32 bytes, X coordinate)
salt   = SHA-256("PM_CALL_V1|" + callId + "|" + caller identity key + "|" + callee identity key
                 + "|" + caller call key + "|" + callee call key)
keys   = HKDF-SHA256(secret, salt, info = "PULSEMESH_CALL_V1", 64 bytes)
```

The first 32 bytes are the key for sound from the caller to the callee, the last 32 for the other direction. The call keys are kept in memory only and are gone with the call, so a recorded call stays closed even if an identity key is lost later.

### 11.3 Sound

A frame is

```
kind (1 byte) | counter (4 bytes, big endian) | AES-256-GCM(sound) | tag (16 bytes)
```

`kind` is `0x11` for IMA-ADPCM at 8 kHz and `0x10` for a frame without sound. The nonce is 8 zero bytes and the counter. The additional data is the text `PM_CALL_F1` and then the 5 bytes before the encrypted part. The counter begins at 0 and never repeats under a key; a call that reaches 2^31 frames ends.

It travels as a packet of type `CALL_AUDIO`, with the payload `=` and the Base64 of the frame. No Base64 begins with `=`, so a 2.4.9 phone, which plays every voice packet that reaches it during a call, reads nothing. The packet ID is `c`, the first 3 digits of the `callId`, a letter for the side that sent it (`r` for the caller, `t` for the callee), `_` and the counter in hex. The letter is needed because both sides count from 0, and a 2.4.9 phone between them passes each packet ID on only once. There is no callsign, time or signature in it.

A receiver:

* looks at the size, the kind, the source and the counter before it decrypts, and stops decrypting for the rest of a second after 2000 frames that did not open. The limit is this high because the real frames stop with the others;
* takes each counter once, up to 64 behind the newest that opened;
* does not drop a frame because its packet ID was seen. The IDs can be guessed, and anyone can send something else under them. Phones that pass frames on compare the content as well as the ID. They pass on the frames of one source once, over the two-hop voice relay, and never count them against what the hotspot host forwards for that source;
* plays nothing else during a private call: no open voice packet of any type, no frame from the hotspot page and no binary voice datagram.

Sealed frames go over Wi-Fi, Bluetooth and the channel's relay room. They never go to a relay inbox, which stores what it gets, nor to guests of the hotspot page.

For 12 seconds after connecting, both sides send a frame without sound every second. If none that opens arrives in that time, no link carries sound between the two, and the call ends with a message.

### 11.4 Both Call at Once, and Calling Again

If two people ring each other at the same moment, the one whose ID (as in `to`) is smaller stays the caller. The other phone answers that ring without a tap, but only if it is fresh, signed with the contact's key, and this phone is ringing exactly that contact then.

A new ring from the contact in the running call takes the place of that call without a tap only if its signed `ts` is later than that of the ring or accept of the running call. Otherwise it is an old one that somebody kept, and is ignored. The keys, the recording and the WebRTC connection of the call before it are closed first, and a new WebRTC call has its own 20 seconds.

### 11.5 Calls With the Web App

The web app has no sealed frames: it uses WebRTC, whose keys are bound to the two people through the signature over the set-up. An Android phone rings with `PMC1`, because it does not know what answers. The web app answers with `PMW1`, and rings with `PMW1`; the phone answers such a ring with `PMW1`.

1. In a call with a phone, whoever called, the web app sends the offer, right after its accept, or after the phone's accept. Between two web apps the one that called sends it, and the other sends the answer; the one that rang is told from a phone by its ring, which is `PMW1`. It is a `WEBRTC_SIGNAL` whose payload is the JSON object `{"kind":"offer","callId":"...","sdp":"..."}`, signed like every call signal. The phone sends `{"kind":"answer",...}` and both send `{"kind":"ice",...}` with the same `callId`.
2. Each side takes these only from the contact in the call and only with its `callId`. A second offer in the same call is ignored. A candidate can arrive before the accept or the offer: it is kept, up to 64 for a call, until the offer has been applied.
3. The phone accepts one offer that arrives before the web app's accept, while it still rings, as that accept.
4. If WebRTC is not connected after 20 seconds, or fails, the call ends. It never goes on with frames of the mesh.

The web app rings, as a phone does, for a sender whose key it holds, but not for one whose key arrived with that very ring, nor when that ring is repeated. A contact's key that was replaced without the user's doing stops calls until the user has looked at the safety number or scanned their code.

What a client for `PMW1` has to do is to make and check the signatures and texts under `PMW1` in the vectors: `phoneRing`, `webAccept`, `phoneAck` and `webOffer` for a call from the phone, `webRing` and `phoneAccept` for a call to it, `end`, and `refused`, a list of texts that must be ignored. The types `WEBRTC_OFFER`, `WEBRTC_ANSWER` and `WEBRTC_ICE` are no longer used.

### 11.6 Open Calls and the Walkie-Talkie

`GROUP_CALL_INVITE`, or a ring to `ALL`, starts an open call. Its sound is ordinary `VOICE` to `ALL`: anyone near can listen, and with the internet on also anyone who has the key of the channel. The app shows this while it rings, during the call, and on the walkie-talkie. Someone who joined follows an end only from the one who called.

A phone never sends open sound to a single person.

### 11.7 Guests of the Hotspot Page

A browser on the hotspot page has no key that a phone could check, so there are no private calls with it. A ring from there is refused with a text, and nothing about calls between others is sent to it. The walkie-talkie works for guests and goes to everyone.

### 11.8 2.4.9

2.4.9 rings and answers with bare words, such as `RING`, and sends its sound in the clear. A 2.5.0 phone declines such a ring and ends a call that is answered in that way. The chat says that the contact needs 2.5.0. No sound is sent. Open calls and the walkie-talkie work between both versions.

2.4.9 does not sign `GROUP_CALL_INVITE`, the invitation to a group call with picked people. A 2.5.0 phone lets an unsigned one ring only if it is addressed to that phone, and only as an open, unencrypted call with the open label. The key, name and position it carries change nothing about a contact. It does not ring in the name of a contact who was verified, whose key is in question, or who has signed a `PMC1` or `PMW1` signal, and it does nothing while there is another call. Anyone who can send packets can forge such an invitation. An unsigned `CALL_INVITE` is dropped.

Because 2.5.0 answers an old phone with a signed bare word, and the signature does not cover the destination, somebody in between could send that word on to another 2.5.0 phone that is ringing the same person. So a phone remembers, for each identity key, that it has signed a `PMC1` or `PMW1` signal, and from then on ignores bare words under that key outside open calls.

### 11.9 Limits

* Until a contact has signed a first `PMC1` or `PMW1` signal for this phone, a bare word of theirs that was meant for an old phone can end a call that rings them. A contact who goes back to 2.4.9 with the same key can no longer decline or answer, and their ring is not shown.
* Who calls whom, when and for how long can be seen by anyone who receives the packets, and by a relay.
* Encrypted sound shows when somebody talks only through its size: a frame without sound is shorter.
* The first ring of a call to a contact whose key was never compared can be from whoever gave this phone that key. Comparing the safety number settles that.
* A phone that passes packets on can change the destination of a bare `RING` of a 2.4.9 phone to `ALL`. It then rings as an open call, with the open label.
