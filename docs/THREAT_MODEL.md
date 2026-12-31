# PulseMesh Threat Model (`docs/THREAT_MODEL.md`)

> **Audit Status**: **Not independently audited.** PulseMesh combines standard platform cryptographic primitives (Android JCA/BoringSSL and W3C WebCrypto) in a custom protocol (`PMDR3:`, `PM3:`, `PV3:`). Treat this software as experimental and evaluate these threat boundaries before using it in high-risk environments.

---

## 1. Summary: What IS and IS NOT Protected

| Threat / Property | Protected? | Technical Mechanism / Limitation |
| :--- | :---: | :--- |
| **Passive eavesdropping on 1-to-1 DM content** | **Yes** | `PMDR3:` Double Ratchet (`P-256` X3DH signed prekeys + `HKDF-SHA256` + `AES-256-GCM`) with fail-closed send policy. |
| **First-message forward secrecy on `PMDR3:` DMs** | **Yes (after SPK rotation)** | Initiator destroys `EK_A_priv` immediately; once responder rotates/purges `SPK_B_priv`, compromising both `(IK_A_priv, IK_B_priv)` cannot decrypt Message 0. |
| **Post-compromise recovery on active DM sessions** | **Yes** | Each reply performs a fresh `P-256` DH ratchet step (`PULSEMESH_DR_RK_V3`). |
| **Team channel content over internet/mesh (`PM3:`)** | **Only with a team key** | `AES-256-GCM` with 210k-iteration `PBKDF2-HMAC-SHA256` or a 256-bit `PMCK3:` key. Without one, phones use a public app-wide key, which keeps nothing private. |
| **Identity vault confidentiality at the relay (`PV3:`)** | **Yes (subject to passphrase strength)** | `>= 12` character non-numeric passphrase, `600,000` PBKDF2-HMAC-SHA256 iterations, lockout on wrong guesses. Older accounts with a short PIN are weaker until their passphrase is changed. |
| **Hiding BLE/Wi-Fi/LoRa presence, name or position** | **No** | See 2.1. |
| **Hiding Double Ratchet message headers & traffic patterns** | **No** | `PMDR3:` headers (`dh`, `n`, `pn`, and handshake `ik`/`ek`/`spkId`), message sizes, and timestamps are visible to relays and local mesh forwarders. |
| **Hiding IP addresses from the relay** | **No** | The relay sees client IPs, room names, inbox use and timing. It stores only keyed hashes of networks. |
| **Calls with one contact** | **Yes (2.5.0 on both sides)** | Own keys for every call, or no call. Who calls whom, when and for how long is visible. |
| **Group calls, walkie-talkie, Everyone chat, SOS** | **No** | Anyone nearby can hear or read them, and online anyone with the channel key. |
| **Silent replacement of a contact's key** | **Phones: yes. Web app contacts: partly** | A phone's ID is the hash of its key, so no other key is accepted under it. A web app ID is not: if you checked that contact's safety number, a new key pauses sending until you check again. If you never checked it, a swap is visible ("Security key changed"), not impossible. See 3.1. |
| **Defense against a compromised OS, malware, or live unlocked seizure** | **No** | Malware with root/accessibility access or an adversary who seizes an unlocked device can read active chat history and session keys. |
| **Post-quantum confidentiality ("harvest now, decrypt later")** | **No** | `PMDR3:` uses classical NIST `P-256` ECDH/ECDSA (no ML-KEM / hybrid PQ layer yet). |

---

## 2. Metadata Leakage

### 2.1 Local Radio Beacons (BLE, Wi-Fi Direct, LoRa)
- **BLE Advertising**: The compatibility beacon (`0xCAFE` / `0xCAFF`, on by default) shows anyone in range the node ID, name, battery, call and hotspot state, short public text, and, with location sharing on, your position (rounded to about 1.1 km in Coarse, exact in Exact). The newer rotating beacon carries none of these. New installs share in Coarse.
- **Presence messages**: Phones also send your name, node ID, battery, local network address and, with sharing on, position to everyone they reach, not only to contacts.
- **Wi-Fi Direct / Local Hotspot**: Hosting a hotspot advertises a `DIRECT-PM-...` SSID and serves local mDNS/UDP discovery packets on the LAN.
- **Mitigation**: Set Location Share Mode to `OFF (Stealth)`, turn off the 2.1.x compatibility beacon and use a name that does not identify you. An SOS still carries your position in its text.

### 2.2 Unencrypted Double Ratchet Headers
- `PMDR3:` envelopes authenticate headers via `AES-256-GCM` AAD, but the header fields themselves (`dh`, `n`, `pn`, and on pre-reply messages `ik`, `ek`, `spkId`) are Base64-encoded JSON, **not** encrypted with a header-encryption key.
- Mesh forwarders and internet relays can therefore correlate which public keys are communicating, how many messages were sent in a chain, and when a session reset occurred.

### 2.3 Internet Relay & Push Metadata (Cloudflare Relay, VAPID Web Push)
- **Off-Grid Mode**: Blocks the app's internet use (relay, online map tiles, update checks).
- **Location and the relay**: Positions attached to beacons and messages are removed before anything enters the public room, also for packets relayed for others. SOS and waypoints keep theirs. Text you type is sent as written. In chat text that your phone passes on for someone else, and in check-ins the app wrote, coordinates are replaced by "Location not shared". Local network addresses and map tile requests do not go into the room either. In a room with a team key your position goes as your setting says.
- **One relay, off switch included**: From 2.3.0 the app talks to a single relay, the PulseMesh Cloudflare Worker. Self-hosted relays and custom relay URLs were removed; the Go server is kept on the `archive/go-relay` branch. New installs start with it on and say so at first run; Settings turns it off. The relay is blind (it cannot read messages) but it can see IP addresses, timing, sizes and who sends to whom, and one operator sees all of it. Settings can also rule out every connection to it ("Do not use the PulseMesh server").
- **Independent servers (off by default)**: Private messages can go over public or self-hosted Nostr relays instead. What their operators see, and what the envelope does not protect, is in [INDEPENDENT_SERVERS.md](INDEPENDENT_SERVERS.md).
- **Operator-Visible Metadata on Any `/v1` Relay**: Even though the relay is blind to message contents (`PMDR3:`, `PM3:`, `PV3:`, `PMB2:` are opaque ciphertext), the relay operator can observe:
  - Client IP addresses and connection timestamps.
  - Registered local usernames (`name@relay-host`), public identity keys, and claim/update timestamps.
  - Inbox recipient usernames, queued envelope counts, ciphertext sizes, and delivery/ACK timing.
  - WebSocket active-session timing and WebRTC TURN credential requests.
- **Push Delivery Metadata**:
  - **Android**: The app uses no push service.
  - **Web app (VAPID Web Push)**: A push has no body, name or key. It passes through the browser vendor's push server (Apple, Google, Mozilla or Microsoft), which sees the timing and the subscription. The relay sends at most one a minute per account.

---

## 3. Malicious or Compromised Relays

If the Cloudflare Worker is compromised or operated by an adversary:

- **What a malicious relay CAN do**:
  - Drop, delay, reorder, or deny delivery of messages and `@username` lookups (availability attack).
  - Log IP addresses, connection times, social graph edges (`srcUsername` -> `dstUsername`), and payload sizes.
  - Attempt a key-substitution MitM attack on first contact if users never verify 60-digit Safety Numbers or pair via QR/NFC.
- **What a malicious relay CANNOT do**:
  - Read `PMDR3:` DM plaintexts, `PM3:` channel plaintexts of a team key, or `PV3:` vault contents without guessing the passphrase.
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
- **Duress Wipe**: Entering the duress PIN on the App Lock screen (it needs an App Lock PIN) purges chats, contacts, groups, files, account credentials, identity keys and retained signed prekeys, and generates a fresh anonymous identity. Deleted data is not overwritten on flash storage, and backups already on the relay stay there.

---

## 5. Legacy Interoperability Risks

- **Legacy `PMDR2:` Peers (`v2.1.4` and earlier)**: When messaging a peer that has not yet advertised a `PMDR3:` signed prekey, PulseMesh marks the bubble `"legacy PMDR2: peer has no signed prekey"`. In `PMDR2:`, Message 0 lacks forward secrecy against responder identity-key compromise until the responder replies.
- **Incoming `E2EE_ECDH_V2:` DMs (`v1.x`)**: Decrypted read-only and explicitly labeled `"legacy, no forward secrecy"`. Outgoing DMs never emit `E2EE_ECDH_V2:`.
- **Legacy `PV2:` / `PV1:` Vaults**: Accounts created before `v2.1.5` with short PINs can still log in during recovery so users are not locked out; users should rotate to a 12+ character `PV3:` passphrase.

### 5.1 v2.2.2 Discovery & Compatibility Tradeoffs
- **Unknown-Nearby-Device BLE Handshake**: Accepting unresolved V2 beacons allows two unpaired `2.2.2` devices to discover each other and exchange identity keys + signed prekeys (`PMDR3:`) without prior QR scanning. To prevent battery-drain or connection-flood DoS from rogue advertisers, `BleHandshakeGuard` enforces max 3 concurrent handshakes, per-MAC exponential backoff (`5 s` to `5 min`), a global 20/min ceiling, and a 10-minute failure blacklist. First-contact peers remain visibly labeled `Unverified contact` until Safety Numbers or QR/NFC pairing is confirmed, and unsigned `SOS` packets are strictly dropped before alarms or map pins.
- **2.1.x Compatibility Mode**: Still on by default. It alternates a legacy advertisement with a fixed short node ID and name (see 2.1). A one-time notice offers to switch it off.

## App-wide relay channel key

Unless a team key was set or scanned, every phone uses one public channel key so that Hybrid phones meet on the same relay channel. The key is in the open source, so it gives no confidentiality for what is sent on that channel against anyone running PulseMesh or the relay. Direct chats, groups and calls with one contact have their own end-to-end keys. Group calls and the walkie-talkie are not encrypted (`PROTOCOL.md` section 11). A team key replaces the public one.

---

## 6. Other Limits in 2.5.0

**Keys and first contact**
- A first key is trusted as it arrives. Until you compare safety numbers or scan a code, whoever gave your phone that key could be in the middle, in chats and calls.
- A browser's ID is not derived from its key, and a browser on a hotspot page has no key a phone can check.

**Messages**
- Edits, unsends and read receipts are proven. Phones up to 2.4.9 ignore edits and unsends and keep the old text, and their delivery marks can be forged.
- Nothing can take back what someone has already read, copied or saved.
- A message waits up to 72 hours on the sender's phone and up to 30 days in the relay inbox. Delivery is never guaranteed.

**Groups**
- Any member can add and remove others, and can spoil a group. Start a new group without them.
- A removed person can get back in through a member who has not heard of the removal. The chat says whose message brought them in.
- A member who leaves keeps the old key until the key changes. A member who was out of reach can miss a new key.
- A member can confirm delivery in another member's name.
- Phones up to 2.4.9 are not told that they were removed, and their leaving cannot be proven.

**Files**
- Files and photos in private and group chats are encrypted. In the Everyone chat they are not.
- They travel only between phones that reach each other directly over Bluetooth (2 MB at most) or Wi-Fi (32 MB at most), not over the relay or further hops. A lost part means sending the file again.

**Calls** (details in [PROTOCOL.md](PROTOCOL.md) section 11)
- A call with someone on 2.4.9 does not connect.
- Guests of a hotspot page cannot make private calls.

**SOS**
- An SOS goes to PulseMesh users who can be reached, not to emergency services. It carries your name, your position even when sharing is off, and your emergency medical notes if you filled them in.

**Web app and hotspot page**
- The web app has no location sharing switch of its own. The browser's permission is the switch. Its SOS and check-in messages contain the position.
- Share the hotspot page's QR only with people you trust. The phone that hosts it sees what guests send.
- A guest's ID belongs to the browser that took it first, and only that browser is given its direct messages. The QR alone gives the channels and lets a guest send an SOS. The page files its guest secret under the host's ID, which it cannot check: a hostile hotspot that claims another host's ID could obtain that host's secret.

**Account data on a phone**
- Erasing an account that was made before 2.5.0 may not find everything an earlier account left on that phone. Wipe the app to be sure.

