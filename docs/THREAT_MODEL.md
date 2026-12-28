# PulseMesh Threat Model (`docs/THREAT_MODEL.md`)

> **Audit Status**: **Not independently audited.** PulseMesh combines standard platform cryptographic primitives (Android JCA/BoringSSL and W3C WebCrypto) in a custom protocol (`PMDR3:`, `PM3:`, `PV3:`). Treat this software as experimental and evaluate these threat boundaries before using it in high-risk environments.

---

## 1. Summary: What IS and IS NOT Protected

| Threat / Property | Protected? | Technical Mechanism / Limitation |
| :--- | :---: | :--- |
| **Passive eavesdropping on 1-to-1 DM content** | **Yes** | `PMDR3:` Double Ratchet (`P-256` X3DH signed prekeys + `HKDF-SHA256` + `AES-256-GCM`) with fail-closed send policy. |
| **First-message forward secrecy on `PMDR3:` DMs** | **Yes (after SPK rotation)** | Initiator destroys `EK_A_priv` immediately; once responder rotates/purges `SPK_B_priv`, compromising both `(IK_A_priv, IK_B_priv)` cannot decrypt Message 0. |
| **Post-compromise recovery on active DM sessions** | **Yes** | Each reply performs a fresh `P-256` DH ratchet step (`PULSEMESH_DR_RK_V3`). |
| **Team channel content over internet/mesh (`PM3:`)** | **Yes (against non-members)** | `AES-256-GCM` with 210k-iteration `PBKDF2-HMAC-SHA256` (or 256-bit random `PMCK3:` key) and no default shared passphrase. |
| **Identity vault confidentiality at Cloudflare Worker (`PV3:`)** | **Yes (subject to passphrase strength)** | `PV3:` vaults require `>= 12` char non-numeric passphrases (`600,000` PBKDF2-HMAC-SHA256 iterations), are never published to public topics, and sit behind a 5-failure Worker lockout. |
| **Hiding BLE/Wi-Fi/LoRa physical presence or callsign** | **No** | BLE `0xCAFE`/`0xCAFF` beacons and Wi-Fi Direct SSIDs broadcast unencrypted node IDs, callsigns, battery, and optional GPS coordinates. |
| **Hiding Double Ratchet message headers & traffic patterns** | **No** | `PMDR3:` headers (`dh`, `n`, `pn`, and handshake `ik`/`ek`/`spkId`), message sizes, and timestamps are visible to relays and local mesh forwarders. |
| **Hiding IP addresses from the Cloudflare relay** | **No** | When Hybrid Internet Mode is enabled, the relay sees client IPs, `pm3_` topic subscriptions, `@username` inbox fetches, and timing correlation. |
| **Silent replacement of a contact's key** | **Phones: yes. Web app contacts: partly** | A phone's ID is the hash of its key, so no other key is accepted under it. A web app ID is not: if you checked that contact's safety number, a new key pauses sending until you check again. If you never checked it, a swap is visible ("Security key changed"), not impossible. See 3.1. |
| **Defense against a compromised OS, malware, or live unlocked seizure** | **No** | Malware with root/accessibility access or an adversary who seizes an unlocked device can read active chat history and session keys. |
| **Post-quantum confidentiality ("harvest now, decrypt later")** | **No** | `PMDR3:` uses classical NIST `P-256` ECDH/ECDSA (no ML-KEM / hybrid PQ layer yet). |

---

## 2. Metadata Leakage

### 2.1 Local Radio Beacons (BLE, Wi-Fi Direct, LoRa)
- **BLE Advertising (`0xCAFE` / `0xCAFF`)**: Nearby BLE scanners within radio range can observe your 64-bit `nodeId`, operator callsign, battery percentage, SOS flag, and (unless Location Share Mode is set to `OFF`) exact or coarse (`~1 km`) GPS coordinates.
- **Wi-Fi Direct / Local Hotspot**: Hosting a hotspot advertises a `DIRECT-PM-...` SSID and serves local mDNS/UDP discovery packets on the LAN.
- **Mitigation**: Set Location Share Mode to `OFF (Stealth)` and use a non-identifying callsign when physical privacy matters.

### 2.2 Unencrypted Double Ratchet Headers
- `PMDR3:` envelopes authenticate headers via `AES-256-GCM` AAD, but the header fields themselves (`dh`, `n`, `pn`, and on pre-reply messages `ik`, `ek`, `spkId`) are Base64-encoded JSON, **not** encrypted with a header-encryption key.
- Mesh forwarders and internet relays can therefore correlate which public keys are communicating, how many messages were sent in a chain, and when a session reset occurred.

### 2.3 Internet Relay & Push Metadata (Cloudflare Relay, UnifiedPush, VAPID Web Push)
- **Off-Grid Mode**: Hard-blocks all outbound internet sockets (relays, map tile fetches, update checks).
- **One relay, off switch included**: From 2.3.0 the app talks to a single relay, the PulseMesh Cloudflare Worker. Self-hosted relays and custom relay URLs were removed; the Go server is kept on the `archive/go-relay` branch. New installs start with it on and say so at first run; Settings turns it off. The relay is blind (it cannot read messages) but it can see IP addresses, timing, sizes and who sends to whom, and one operator sees all of it.
- **Operator-Visible Metadata on Any `/v1` Relay**: Even though the relay is blind to message contents (`PMDR3:`, `PM3:`, `PV3:`, `PMB2:` are opaque ciphertext), the relay operator can observe:
  - Client IP addresses and connection timestamps.
  - Registered local usernames (`name@relay-host`), public identity keys, and claim/update timestamps.
  - Inbox recipient usernames, queued envelope counts, ciphertext sizes, and delivery/ACK timing.
  - WebSocket active-session timing and WebRTC TURN credential requests.
- **Push Delivery Metadata**:
  - **Android (UnifiedPush)**: Wakeup pings transit the user's chosen FOSS UnifiedPush distributor (no Firebase / FCM). The distributor sees wakeup timing and the client's IP, never message plaintext.
  - **iOS 16.4+ & Desktop PWA (VAPID Web Push)**: Wakeup pings transit Apple Push Notification service (APNs) or Mozilla/Google browser push gateways. Those gateways observe push timing and device registration tokens, never message plaintext.

---

## 3. Malicious or Compromised Relays

If the Cloudflare Worker is compromised or operated by an adversary:

- **What a malicious relay CAN do**:
  - Drop, delay, reorder, or deny delivery of messages and `@username` lookups (availability attack).
  - Log IP addresses, connection times, social graph edges (`srcUsername` -> `dstUsername`), and payload sizes.
  - Attempt a key-substitution MitM attack on first contact if users never verify 60-digit Safety Numbers or pair via QR/NFC.
- **What a malicious relay CANNOT do**:
  - Read `PMDR3:` DM plaintexts, `PM3:` channel plaintexts, or `PV3:` vault contents.
  - Forge an ECDSA `P-256` `PM_CLAIM_V2` claim signature or a `PM_SPK_V3` signed prekey signature for an identity key it does not control.
  - Silently downgrade a `v2.1.6+` sender to static ECDH (`E2EE_ECDH_V2:`) or plaintext (senders fail closed on invalid prekeys or broken ratchet state).

### 3.1 When a contact's key or @username changes

| What changed | What the app does |
| :--- | :--- |
| A contact whose safety number you checked, or the new holder of their @username | The chat says "Security key changed" and nothing is encrypted to them until you check the safety number or scan their code again: no messages, calls, Wi-Fi details or group keys. Waiting messages stay on the phone. Restoring a backup does not end this. |
| Any other contact or @username | The chat says "Security key changed. This can be a new phone, or someone else." Messages work. Calls with that contact wait until you check. Messages written before the change are not sent to the new key by themselves. |
| A new key with a proof signed by the old one | A note in the chat. |

The warning is only as good as the check. For a contact nobody verified, someone who can offer a key can swap it, and you see that it happened only if you read the warning. A first key is trusted as it arrives. Compare the 60 digit safety number, or scan the code, for anyone who matters.

---

## 4. Physical Device Seizure

- **Private Keys at Rest**: `ecPrivateKey`, active `SPK_priv`, up to 3 retained historical `SPK` private keys, and account auth tokens are wrapped with `AES-256-GCM` under an Android Keystore master key (`KeystoreMasterKeyManager`).
- **Message Database at Rest**:
  - **`Full` Edition**: SQLCipher full-database encryption backed by an Android Keystore-wrapped passphrase.
  - **`Lite` Edition**: Standard Room SQLite with Android Keystore field-level `AES-256-GCM` wrapping on sensitive columns (`ratchet_sessions`, messages).
- **Active Prekey Window**: Up to 3 recently rotated `SPK` private keys are retained so delayed DTN / offline inbox `PMDR3:` packets can still decrypt. If a device is seized and its Keystore unlocked before those prekeys rotate out, an attacker with recorded wire traffic for those `spkId`s could decrypt Message 0 for those sessions.
- **App Lock vs Account Vault**: A short 4-8 digit numeric App Lock PIN (`100,000` PBKDF2-HMAC-SHA256 iterations) only gates the local app UI and does **not** protect against offline forensic extraction if the OS lockscreen/Keystore is already bypassed. Always rely on a strong Android device passcode plus a `>= 12` character `PV3:` account passphrase.
- **Duress Wipe**: Duress mode purges local chat history, account credentials, identity keys, and retained signed prekeys, generating a fresh anonymous identity.

---

## 5. Legacy Interoperability Risks

- **Legacy `PMDR2:` Peers (`v2.1.4` and earlier)**: When messaging a peer that has not yet advertised a `PMDR3:` signed prekey, PulseMesh marks the bubble `"legacy PMDR2: peer has no signed prekey"`. In `PMDR2:`, Message 0 lacks forward secrecy against responder identity-key compromise until the responder replies.
- **Incoming `E2EE_ECDH_V2:` DMs (`v1.x`)**: Decrypted read-only and explicitly labeled `"legacy, no forward secrecy"`. Outgoing DMs never emit `E2EE_ECDH_V2:`.
- **Legacy `PV2:` / `PV1:` Vaults**: Accounts created before `v2.1.5` with short PINs can still log in during recovery so users are not locked out; users should rotate to a 12+ character `PV3:` passphrase.

### 5.1 v2.2.2 Discovery & Compatibility Tradeoffs
- **Unknown-Nearby-Device BLE Handshake**: Accepting unresolved V2 beacons allows two unpaired `2.2.2` devices to discover each other and exchange identity keys + signed prekeys (`PMDR3:`) without prior QR scanning. To prevent battery-drain or connection-flood DoS from rogue advertisers, `BleHandshakeGuard` enforces max 3 concurrent handshakes, per-MAC exponential backoff (`5 s` to `5 min`), a global 20/min ceiling, and a 10-minute failure blacklist. First-contact peers remain visibly labeled `Unverified contact` until Safety Numbers or QR/NFC pairing is confirmed, and unsigned `SOS` packets are strictly dropped before alarms or map pins.
- **2.1.x Compatibility Mode Privacy Cost**: Enabled by default in `v2.2.2` so `2.1.x` phones can still discover `2.2.2` phones during rollout. While enabled, Slot B alternates a legacy `0xCAFE` advertisement carrying a static 16-bit node ID and callsign (GPS remains governed by `locationShareMode`, default `OFF`). Users see a one-time notice with a 1-tap option to switch to V2-only rotating ephemeral beacons immediately. Planned default OFF in `v2.3.0`.
- **2.1.x Hybrid Relay Migration**: Fresh `2.2.2` installs keep zero silent default relay (`Internet relay: not configured`) with a 1-step setup prompt. Existing `2.1.x` users who previously claimed a `@username` or enabled Hybrid mode with no explicit `username_relay_url` are migrated once to the explicit Cloudflare blind relay endpoint and shown a one-time notice allowing them to keep, replace, or clear it.


## App-wide relay channel key (2.4.1)
Unless a team key was scanned from a QR code, every phone uses one public channel key (`TacticalE2eeManager.APP_WIDE_CHANNEL_KEY`) so Hybrid phones meet on the same relay channel without setup. The key is in the open-source app, so it gives no confidentiality for what is broadcast on that channel (presence and shared location) against anyone running PulseMesh or the relay. Direct chats, groups and calls with one contact are end-to-end encrypted with their own keys and do not use it. Group calls and the walkie-talkie are not encrypted: anyone nearby can listen, and with the internet on also anyone who has the channel key, which is public unless a team key was scanned. The app says so on those screens (see `docs/PROTOCOL.md`, section 11). A scanned team key replaces it and keeps that channel private to the team.
