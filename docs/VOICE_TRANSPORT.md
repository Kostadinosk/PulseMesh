# PulseMesh Voice Transport & Codec Comparison (`docs/VOICE_TRANSPORT.md`)

> **Scope**: Design analysis for off-grid voice calls and Push-to-Talk (PTT) across Wi-Fi Aware / Wi-Fi Direct, BLE L2CAP CoC, and constrained fallback links. Section 1 describes 2.5.0; the comparison and the plan after it were written earlier, when Bluetooth calls used G.711.

## 1. Current State

- **Call between two phones (Wi-Fi, Bluetooth, relay room)**: IMA-ADPCM at 8 kHz in frames of 80 to 160 ms, each sealed with AES-256-GCM under keys made for that call (`docs/PROTOCOL.md`, section 11). Sealing adds 21 bytes to a frame.
- **Call with the web app (`Full` flavor)**: Native FOSS WebRTC (`libjingle_peerconnection_so.so`) using **Opus**, with Acoustic Echo Cancellation (AEC3) and NetEQ jitter buffering. There is no fallback to mesh frames.
- **Group calls and the walkie-talkie**: IMA-ADPCM or G.711 u-law at 8 kHz, **not encrypted**, for everyone in range and, with the internet on, the channel's relay room.
- **BLE GATT / LoRa / Acoustic**: Voice is **unavailable** (`VoiceDegradationMode.UNAVAILABLE` in `LinkCostRouter.kt`); users are shown an explicit status message rather than silently dropping audio.

## 2. Codec Comparison Matrix

| Metric | G.711 (Current BLE Voice) | Low-Bitrate Opus (SILK / Hybrid) | Codec2 (3200 / 1600 / 1200 bps) |
| :--- | :--- | :--- | :--- |
| **Bitrate** | **64 kbps** (fixed) | **6 to 12 kbps** (DTX + VBR, narrowband/wideband speech) | **1.2 to 3.2 kbps** (fixed mode) |
| **Payload per 20 ms frame** | 160 bytes | 15 to 30 bytes | 6 to 8 bytes (per 20 to 40 ms) |
| **BLE L2CAP CoC Fit (25 to 120 KB/s)** | Marginal (saturates link on 2M/1M PHY with interference or multi-hop) | **Excellent** (~1 to 2 KB/s leaves >90% link headroom for chat, beacons, and retries) | **Excellent** (<0.5 KB/s; could even carry async voice clips over LoRa in theory, though live streaming still needs L2CAP) |
| **Speech Quality & Intelligibility** | Toll quality (clean), degrades harshly on packet loss (no PLC) | **High intelligibility** even at 6 to 8 kbps; built-in Packet Loss Concealment (PLC) and optional LBRR FEC | Robotic/synthetic vocoder quality; intelligible for callsigns/tactical brevity, fatiguing for long calls |
| **CPU & Battery Cost (ARM64 Android)** | Negligible (<1% CPU) | Low (~2 to 4% CPU at complexity 5; already compiled inside `Full` WebRTC lib) | Very low (~1 to 2% CPU in C, requires new JNI `.so` build + 16KB ELF alignment) |
| **Native Packaging Impact** | Pure Kotlin (0 KB extra APK size) | Already bundled in `Full` via WebRTC; requires thin JNI wrapper or pure-AOSP `MediaCodec` (`audio/opus`, API 29+ encoder / API 21+ decoder) | Requires compiling & maintaining `libcodec2.so` (`arm64-v8a`, `x86_64`) with 16KB `PT_LOAD` alignment |
| **License & GPL-3.0-only Compatibility** | Public domain / ITU-T | **BSD-3-Clause** (100% GPL-3.0-only compatible) | **LGPL-2.1-only** (100% GPL-3.0-only compatible) |

## 3. Recommendation

**Adopt Low-Bitrate Opus (6 to 8 kbps mono, 20 ms frames, `OPUS_APPLICATION_VOIP`, DTX + LBRR FEC enabled) as the unified PulseMesh voice codec for BLE L2CAP and Wi-Fi links.**

### Rationale
1. **8x to 10x Bandwidth Reduction over G.711**: Dropping BLE L2CAP voice from 64 kbps to 6 to 8 kbps eliminates L2CAP saturation during multi-peer sessions and allows voice + encrypted text + DTN sync to coexist on a single BLE 5 link.
2. **Superior Loss Resilience**: Built-in Opus PLC and Low-Bitrate Redundancy (LBRR) handle bursty BLE radio fades far better than uncompensated G.711 frames.
3. **Zero New Native Dependencies for `Full` (and API 29+ AOSP `MediaCodec` for `Lite`)**: `Full` already ships Opus inside FOSS WebRTC, and Android 10+ (API 29+) provides a platform `MediaCodec` Opus encoder/decoder without adding another 16KB-aligned JNI `.so`.
4. **Why Not Codec2 as Primary**: Codec2's 1.2 to 3.2 kbps bitrate is impressive for HF/VHF digital radio, but on BLE L2CAP (25 to 120 KB/s) the extra 4 to 6 kbps saved over 6 kbps Opus does not justify synthetic voice quality or maintaining a custom cross-compiled `libcodec2.so` across Android ABIs. Codec2 remains a future optional experiment only if short store-and-forward voice clips over LoRa are ever explicitly requested.

## 4. Proposed Rollout Plan (Future Release)
1. Negotiate codec capability (`OPUS_6K`, `G711_LEGACY`) in the `PM_L2CAP_HS_V2` signed handshake.
2. Default BLE L2CAP PTT and calls to **Opus 6 to 8 kbps** (20 ms frames, ~20 bytes/frame) with `G.711` fallback only when paired with pre-`v2.2` peers (and surface `"Legacy G.711 BLE voice"` in the call HUD).
3. Keep voice explicitly **disabled** (`UNAVAILABLE`) on BLE GATT, LoRa, and 50-baud acoustic links.
