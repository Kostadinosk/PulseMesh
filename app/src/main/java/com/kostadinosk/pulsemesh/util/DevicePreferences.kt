// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

import com.kostadinosk.pulsemesh.model.KeyNotice
import android.content.Context
import android.content.SharedPreferences
import com.kostadinosk.pulsemesh.crypto.AppLockTimeout
import com.kostadinosk.pulsemesh.crypto.KeystoreMasterKeyManager
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.model.LocationShareMode
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

enum class ThemePreset(val displayName: String, val subtitle: String) {
    LIQUID_GLASS("Glass", "Translucent layered glass, specular rims & adaptive tint"),
    PRACTICAL_TACTICAL("Practical Tactical", "Modern Material 3 Expressive tactical"),
    CLEAN_MESSENGER("Clean Messenger", "Minimal everyday messaging clarity"),
    FIELD_OPS_HUD("Field Ops HUD", "High-density tactical console & telemetry"),
    FRUTIGER_AERO("Frutiger Aero", "Luminous crystal glass & aqua highlights")
}

enum class ThemeBrightness(val displayName: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light")
}

enum class AppTheme(val displayName: String) {
    LIQUID_GLASS("Glass Light"),
    LIQUID_GLASS_DARK("Glass Dark"),
    ORIGINAL("Original Classic"),
    FRUTIGER_AERO("Frutiger Aero"),
    FRUTIGER_AERO_DARK("Aero Night"),
    MATERIAL3("Material 3"),
    TACTICAL_DARK("Tactical Dark"),
    TACTICAL_LIGHT("Daylight Light");

    fun toThemePreset(): ThemePreset = when (this) {
        LIQUID_GLASS, LIQUID_GLASS_DARK -> ThemePreset.LIQUID_GLASS
        ORIGINAL -> ThemePreset.FIELD_OPS_HUD
        FRUTIGER_AERO, FRUTIGER_AERO_DARK -> ThemePreset.FRUTIGER_AERO
        MATERIAL3 -> ThemePreset.CLEAN_MESSENGER
        TACTICAL_DARK, TACTICAL_LIGHT -> ThemePreset.PRACTICAL_TACTICAL
    }

    fun toThemeBrightness(): ThemeBrightness = when (this) {
        LIQUID_GLASS, FRUTIGER_AERO, TACTICAL_LIGHT -> ThemeBrightness.LIGHT
        MATERIAL3 -> ThemeBrightness.SYSTEM
        LIQUID_GLASS_DARK, ORIGINAL, FRUTIGER_AERO_DARK, TACTICAL_DARK -> ThemeBrightness.DARK
    }

    companion object {
        fun fromPresetAndBrightness(preset: ThemePreset, brightness: ThemeBrightness): AppTheme = when (preset) {
            ThemePreset.LIQUID_GLASS ->
                if (brightness == ThemeBrightness.LIGHT) LIQUID_GLASS else LIQUID_GLASS_DARK
            ThemePreset.PRACTICAL_TACTICAL ->
                if (brightness == ThemeBrightness.LIGHT) TACTICAL_LIGHT else TACTICAL_DARK
            ThemePreset.CLEAN_MESSENGER -> MATERIAL3
            ThemePreset.FIELD_OPS_HUD -> ORIGINAL
            ThemePreset.FRUTIGER_AERO ->
                if (brightness == ThemeBrightness.DARK) FRUTIGER_AERO_DARK else FRUTIGER_AERO
        }
    }
}

class DevicePreferences(context: Context) {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        context.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE)
    private val secureRandom = SecureRandom()

    var operatorCallsign: String
        get() = prefs.getString("callsign", "User-" + nodeId.takeLast(4)) ?: ("User-" + nodeId.takeLast(4))
        set(value) = prefs.edit().putString("callsign", value).apply()

    var nodeId: String
        get() {
            var id = prefs.getString("node_id", null)
            if (id.isNullOrBlank() || id == "0x4F2A") {
                id = if (TacticalE2eeManager.isValidEcPublicKeyBase64(ecPublicKey)) {
                    TacticalE2eeManager.derive64BitNodeId(ecPublicKey)
                } else {
                    generateRandomNodeId()
                }
                prefs.edit().putString("node_id", id).apply()
            }
            return id
        }
        set(value) = prefs.edit().putString("node_id", value).apply()

    /**
     * A new node ID now means a new key pair: the ID is the hash of the public key, and other phones drop
     * Wi-Fi packets whose ID does not match the key they carry (LanPeerProof).
     */
    fun regenerateNodeId(): String {
        rotateEncryptionKey()
        return nodeId
    }

    /** Makes the saved node ID equal the ID derived from the current key. Returns the new ID if it changed. */
    fun reconcileNodeIdWithKey(): String? {
        val pub = ecPublicKey
        if (!TacticalE2eeManager.isValidEcPublicKeyBase64(pub)) return null
        val derived = TacticalE2eeManager.derive64BitNodeId(pub)
        val stored = prefs.getString("node_id", null)?.trim().orEmpty()
        if (stored.uppercase().removePrefix("0X") == derived.uppercase().removePrefix("0X")) return null
        prefs.edit().putString("node_id", derived).apply()
        noteLocalAccount()
        return derived
    }

    private fun generateRandomNodeId(): String {
        val bytes = ByteArray(8)
        secureRandom.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02X".format(it) }
        return "0x$hex"
    }

    var themePreset: ThemePreset
        get() {
            val saved = prefs.getString("theme_preset_v2", null)
            if (saved != null) {
                return runCatching { ThemePreset.valueOf(saved) }
                    .getOrDefault(ThemePreset.LIQUID_GLASS)
            }
            return appTheme.toThemePreset()
        }
        set(value) {
            prefs.edit()
                .putString("theme_preset_v2", value.name)
                .putString("app_theme", AppTheme.fromPresetAndBrightness(value, themeBrightness).name)
                .apply()
        }

    var themeBrightness: ThemeBrightness
        get() {
            val saved = prefs.getString("theme_brightness_v2", null)
            if (saved != null) {
                return runCatching { ThemeBrightness.valueOf(saved) }
                    .getOrDefault(ThemeBrightness.SYSTEM)
            }
            return appTheme.toThemeBrightness()
        }
        set(value) {
            prefs.edit()
                .putString("theme_brightness_v2", value.name)
                .putString("app_theme", AppTheme.fromPresetAndBrightness(themePreset, value).name)
                .apply()
        }

    var appTheme: AppTheme
        get() {
            val saved = prefs.getString("app_theme", AppTheme.LIQUID_GLASS_DARK.name)
            return runCatching { AppTheme.valueOf(saved ?: AppTheme.LIQUID_GLASS_DARK.name) }
                .getOrDefault(AppTheme.LIQUID_GLASS_DARK)
        }
        set(value) {
            prefs.edit()
                .putString("app_theme", value.name)
                .putString("theme_preset_v2", value.toThemePreset().name)
                .putString("theme_brightness_v2", value.toThemeBrightness().name)
                .apply()
        }

    var meshChannel: String
        get() = prefs.getString("mesh_channel", "pulsemesh_live_primary") ?: "pulsemesh_live_primary"
        set(value) = prefs.edit().putString("mesh_channel", value).apply()

    var deviceProfileName: String
        get() = prefs.getString("device_profile", "OnePlus 15")
            ?: "OnePlus 15"
        set(value) = prefs.edit().putString("device_profile", value).apply()

    var selectedProfileId: String
        get() = prefs.getString("selected_profile_id", "oneplus_15") ?: "oneplus_15"
        set(value) = prefs.edit().putString("selected_profile_id", value).apply()

    var isMismatchOverrideConfirmed: Boolean
        get() = prefs.getBoolean("mismatch_override_confirmed", false)
        set(value) = prefs.edit().putBoolean("mismatch_override_confirmed", value).apply()

    var isPureOffGrid: Boolean
        get() = prefs.getBoolean("pure_off_grid", true)
        set(value) = prefs.edit().putBoolean("pure_off_grid", value).apply()

    var internetGatewayBridgeEnabled: Boolean
        get() = prefs.getBoolean("internet_gateway_bridge", false)
        set(value) = prefs.edit().putBoolean("internet_gateway_bridge", value).apply()

    var isInternetEnabled: Boolean
        get() = prefs.getBoolean("is_internet_enabled", false)
        set(value) = prefs.edit().putBoolean("is_internet_enabled", value).apply()

    var isHotspotAutoPopupEnabled: Boolean
        get() = prefs.getBoolean("hotspot_auto_popup_enabled", true)
        set(value) = prefs.edit().putBoolean("hotspot_auto_popup_enabled", value).apply()

    var autoCheckInIntervalMin: Int
        get() = prefs.getInt("auto_checkin_interval_min", 0)
        set(value) = prefs.edit().putInt("auto_checkin_interval_min", value).apply()

    var isSpokenCallerIdEnabled: Boolean
        get() = prefs.getBoolean("spoken_caller_id_enabled", false)
        set(value) = prefs.edit().putBoolean("spoken_caller_id_enabled", value).apply()

    var isFirstLaunchCompleted: Boolean
        get() = prefs.getBoolean("first_launch_done", false)
        set(value) {
            prefs.edit().putBoolean("first_launch_done", value).commit()
        }

    var isSimpleMode: Boolean
        get() = prefs.getBoolean("is_simple_mode", true)
        set(value) = prefs.edit().putBoolean("is_simple_mode", value).apply()

    var locationShareMode: LocationShareMode
        get() {
            val raw = prefs.getString("location_share_mode", null)
            if (raw.isNullOrBlank()) {
                return LocationShareMode.OFF
            }
            return runCatching { LocationShareMode.valueOf(raw) }
                .getOrDefault(LocationShareMode.OFF)
        }
        set(value) {
            prefs.edit()
                .putString("location_share_mode", value.name)
                .putBoolean("broadcast_coarse_location_ble", value == LocationShareMode.COARSE)
                .putBoolean("location_privacy_v218_prompt_acked", true)
                .apply()
        }

    /**
     * Existing users upgrading from < v2.1.8 who previously had EXACT/COARSE location sharing
     * receive a one-time opt-in/review prompt rather than a silent preference rewrite.
     */
    val needsLocationPrivacyMigrationPrompt: Boolean
        get() {
            if (prefs.getBoolean("location_privacy_v218_prompt_acked", false)) return false
            if (!isFirstLaunchCompleted) return false
            val saved = prefs.getString("location_share_mode", null) ?: return false
            return saved != LocationShareMode.OFF.name
        }

    fun acknowledgeLocationPrivacyPrompt(selectedMode: LocationShareMode) {
        locationShareMode = selectedMode
    }

    /**
     * Mixed-version legacy 0xCAFE/0xCAFF receive compatibility (v2.2.2: ON by default for 2.1.x interop;
     * legacy peers are marked unauthenticated with no SOS alarm or auto-join).
     */
    var legacyBleCafeBeaconEnabled: Boolean
        get() = prefs.getBoolean("legacy_ble_cafe_beacon_enabled", true)
        set(value) = prefs.edit().putBoolean("legacy_ble_cafe_beacon_enabled", value).apply()

    /**
     * Compatibility mode: also time-multiplexes the legacy 0xCAFE/0xCAFF advertisement so 2.1.x
     * devices can discover this 2.2.2 device. Default ON in 2.2.2 (planned default OFF in 2.3.0).
     * Location remains governed by [locationShareMode] (default OFF).
     */
    var compatibilityModeAdvertiseLegacy: Boolean
        get() = prefs.getBoolean("compat_mode_advertise_legacy_v222", true)
        set(value) = prefs.edit().putBoolean("compat_mode_advertise_legacy_v222", value).apply()

    var compatibilityModeNoticeAcked: Boolean
        get() = prefs.getBoolean("compat_mode_notice_acked_v222", false)
        set(value) = prefs.edit().putBoolean("compat_mode_notice_acked_v222", value).apply()

    val needsCompatibilityModePrivacyNotice: Boolean
        get() = compatibilityModeAdvertiseLegacy && !compatibilityModeNoticeAcked

    /** Auto-join Wi-Fi Direct / hotspot without popup ONLY for explicitly verified contacts (OFF by default). */
    var autoJoinVerifiedWifiEnabled: Boolean
        get() = prefs.getBoolean("auto_join_verified_wifi_v222", false)
        set(value) = prefs.edit().putBoolean("auto_join_verified_wifi_v222", value).apply()

    /** Gates experimental transports (IPv6 link-local multicast, USB/Ethernet tethering, 50-baud FSK acoustic). OFF by default. */
    var experimentalTransportsEnabled: Boolean
        get() = prefs.getBoolean("experimental_transports_enabled", false)
        set(value) = prefs.edit().putBoolean("experimental_transports_enabled", value).apply()

    var broadcastCoarseLocationInBle: Boolean
        get() = prefs.getBoolean("broadcast_coarse_location_ble", false)
        set(value) = prefs.edit().putBoolean("broadcast_coarse_location_ble", value).apply()

    /** True once the app-wide relay channel key has been applied (done once per install). */
    var appWideChannelKeyApplied: Boolean
        get() = prefs.getBoolean("app_wide_channel_key_applied_v1", false)
        set(value) = prefs.edit().putBoolean("app_wide_channel_key_applied_v1", value).apply()

    var meshPassphrase: String
        get() {
            val saved = prefs.getString("mesh_passphrase", "")?.trim().orEmpty()
            return if (saved.equals("pulsemesh-tactical", ignoreCase = true)) "" else saved
        }
        set(value) {
            val clean = value.trim()
            val stored = if (clean.equals("pulsemesh-tactical", ignoreCase = true)) "" else clean
            prefs.edit().putString("mesh_passphrase", stored).apply()
        }

    /** A passphrase someone chose, not the one that every copy of the app has. */
    val hasTeamPassphrase: Boolean
        get() = meshPassphrase.let { it.isNotBlank() && it != com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.APP_WIDE_CHANNEL_KEY }

    var ecPublicKey: String
        get() = prefs.getString("ec_p256_pub", null)
            ?.takeIf { it.isNotBlank() }
            ?: prefs.getString("x25519_pub", "") ?: ""
        set(value) = prefs.edit()
            .putString("ec_p256_pub", value)
            .remove("x25519_pub")
            .apply()

    /** Keys this phone had before, newest first: messages that waited for them can still be opened. */
    fun previousPrivateKeys(): List<String> = prefs.getString(PREVIOUS_KEYS, null)
        ?.let { KeystoreMasterKeyManager.unwrapString(appContext, it) }?.split("\n")?.filter { it.isNotBlank() }.orEmpty()

    /** The first waiting relay message that could not be opened. It and what follows are not acknowledged. */
    var inboxHeldFrom: Long
        get() = if (System.currentTimeMillis() - prefs.getLong("inbox_held_at", 0L) > INBOX_HOLD_MS) 0L
        else prefs.getLong("inbox_held_from", 0L)
        set(value) = prefs.edit().putLong("inbox_held_from", value).putLong("inbox_held_at", System.currentTimeMillis()).apply()

    var inboxHeldRows: Int
        get() = prefs.getInt("inbox_held_rows", 0)
        set(value) = prefs.edit().putInt("inbox_held_rows", value).apply()

    /** The key of this phone that the relay no longer has for the account. Stored so that closing a dialog or a restart keeps it. */
    var isAccountKeyStale: Boolean
        get() = prefs.getString("stale_account_key", "").let { !it.isNullOrBlank() && it == ecPublicKey }
        set(value) = prefs.edit().putString("stale_account_key", if (value) ecPublicKey else "").apply()

    var unsavedRecoveryKey: String
        get() = prefs.getString(UNSAVED_RECOVERY, null)?.let { KeystoreMasterKeyManager.unwrapString(appContext, it) }.orEmpty()
        set(value) {
            val wrapped = if (value.isBlank()) "" else KeystoreMasterKeyManager.wrapString(appContext, value)
            prefs.edit().putString(UNSAVED_RECOVERY, wrapped).apply()
        }

    var ecPrivateKey: String
        get() {
            val wrapped = prefs.getString("ks_ec_priv_v15", null)
            if (!wrapped.isNullOrBlank()) {
                val plain = KeystoreMasterKeyManager.unwrapString(appContext, wrapped)
                if (!plain.isNullOrBlank()) return plain
            }
            val legacy = prefs.getString("x25519_priv", "") ?: ""
            if (legacy.isNotBlank()) {
                val rewrapped = KeystoreMasterKeyManager.wrapString(appContext, legacy)
                prefs.edit().putString("ks_ec_priv_v15", rewrapped).remove("x25519_priv").apply()
                return legacy
            }
            return ""
        }
        set(value) {
            val clean = value.trim()
            val old = ecPrivateKey
            if (old.isNotBlank() && clean.isNotEmpty() && old != clean) keepPreviousKey(old)
            val wrapped = if (clean.isNotEmpty()) KeystoreMasterKeyManager.wrapString(appContext, clean) else ""
            prefs.edit().putString("ks_ec_priv_v15", wrapped).remove("x25519_priv").apply()
        }

    private fun keepPreviousKey(old: String) {
        val kept = (listOf(old) + previousPrivateKeys()).distinct().take(MAX_PREVIOUS_KEYS)
        val edit = prefs.edit().putString(PREVIOUS_KEYS, KeystoreMasterKeyManager.wrapString(appContext, kept.joinToString("\n")))
        // What could not be opened is read once more: the new key may be the one it was sealed to.
        val held = inboxHeldFrom
        if (held > 0L) {
            edit.remove("inbox_held_from")
        }
        edit.apply()
        if (held > 0L) lastUsernameInboxCursor = minOf(lastUsernameInboxCursor, held - 1)
    }

    var fingerprint: String
        get() = prefs.getString("ec_p256_fp", null)
            ?.takeIf { it.isNotBlank() }
            ?: prefs.getString("x25519_fp", "") ?: ""
        set(value) = prefs.edit()
            .putString("ec_p256_fp", value)
            .remove("x25519_fp")
            .apply()

    var encryptionKeyEpoch: Int
        get() = prefs.getInt("encryption_key_epoch", 1)
        set(value) = prefs.edit().putInt("encryption_key_epoch", value.coerceAtLeast(1)).apply()

    fun getActiveSignedPreKey(): com.kostadinosk.pulsemesh.crypto.SignedPreKeyRecord? {
        if (!TacticalE2eeManager.isValidEcPrivateKeyBase64(ecPrivateKey) ||
            !TacticalE2eeManager.isValidEcPublicKeyBase64(ecPublicKey)
        ) {
            return null
        }
        val wrapped = prefs.getString("ks_ec_spk_active_v3", null)
        if (!wrapped.isNullOrBlank()) {
            val json = KeystoreMasterKeyManager.unwrapString(appContext, wrapped)
            val parsed = json?.let { raw ->
                runCatching {
                    val obj = JSONObject(raw)
                    com.kostadinosk.pulsemesh.crypto.SignedPreKeyRecord(
                        spkId = obj.optString("spkId"),
                        publicKeyBase64 = obj.optString("pub"),
                        privateKeyBase64 = obj.optString("priv"),
                        signatureBase64 = obj.optString("sig"),
                        createdAtMs = obj.optLong("ts", 0L)
                    )
                }.getOrNull()
            }
            if (parsed != null &&
                TacticalE2eeManager.isValidEcPrivateKeyBase64(parsed.privateKeyBase64) &&
                TacticalE2eeManager.verifySignedPreKey(
                    ecPublicKey,
                    parsed.spkId,
                    parsed.publicKeyBase64,
                    parsed.signatureBase64
                )
            ) {
                val ageMs = System.currentTimeMillis() - parsed.createdAtMs
                if (ageMs < SIGNED_PREKEY_ROTATION_MS) {
                    return parsed
                }
            }
        }
        return rotateSignedPreKey()
    }

    fun rotateSignedPreKey(): com.kostadinosk.pulsemesh.crypto.SignedPreKeyRecord {
        val currentWrapped = prefs.getString("ks_ec_spk_active_v3", null)
        val currentJson = currentWrapped?.let { KeystoreMasterKeyManager.unwrapString(appContext, it) }
        val fresh = TacticalE2eeManager.generateSignedPreKey(ecPrivateKey)
        val freshJson = JSONObject().apply {
            put("spkId", fresh.spkId)
            put("pub", fresh.publicKeyBase64)
            put("priv", fresh.privateKeyBase64)
            put("sig", fresh.signatureBase64)
            put("ts", fresh.createdAtMs)
        }.toString()

        val histArr = JSONArray()
        if (!currentJson.isNullOrBlank()) {
            runCatching { histArr.put(JSONObject(currentJson)) }
        }
        val existingHistWrapped = prefs.getString("ks_ec_spk_hist_v3", null)
        val existingHistJson = existingHistWrapped?.let { KeystoreMasterKeyManager.unwrapString(appContext, it) }
        if (!existingHistJson.isNullOrBlank()) {
            runCatching {
                val prevArr = JSONArray(existingHistJson)
                for (i in 0 until prevArr.length()) {
                    if (histArr.length() >= MAX_HISTORICAL_SIGNED_PREKEYS) break
                    prevArr.optJSONObject(i)?.let { histArr.put(it) }
                }
            }
        }
        prefs.edit()
            .putString("ks_ec_spk_active_v3", KeystoreMasterKeyManager.wrapString(appContext, freshJson))
            .putString("ks_ec_spk_hist_v3", KeystoreMasterKeyManager.wrapString(appContext, histArr.toString()))
            .apply()
        return fresh
    }

    fun purgeHistoricalSignedPreKeys() {
        prefs.edit().remove("ks_ec_spk_hist_v3").apply()
    }

    fun resolveLocalSignedPreKeyPair(spkId: String): Pair<String, String>? {
        val cleanId = spkId.trim()
        if (cleanId.isEmpty()) return null
        val active = getActiveSignedPreKey()
        if (active != null && active.spkId == cleanId) {
            return active.privateKeyBase64 to active.publicKeyBase64
        }
        val histWrapped = prefs.getString("ks_ec_spk_hist_v3", null) ?: return null
        val histJson = KeystoreMasterKeyManager.unwrapString(appContext, histWrapped) ?: return null
        return runCatching {
            val arr = JSONArray(histJson)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("spkId") == cleanId) {
                    val priv = obj.optString("priv")
                    val pub = obj.optString("pub")
                    if (TacticalE2eeManager.isValidEcPrivateKeyBase64(priv) &&
                        TacticalE2eeManager.isValidEcPublicKeyBase64(pub)
                    ) {
                        return@runCatching priv to pub
                    }
                }
            }
            null
        }.getOrNull()
    }

    fun savePeerSignedPreKey(
        nodeId: String,
        identityPubKeyBase64: String,
        spkId: String,
        spkPubKeyBase64: String,
        spkSignatureBase64: String,
        allowUnverifiedForTamperTest: Boolean = false
    ): Boolean {
        val cleanIk = identityPubKeyBase64.trim()
        val cleanId = spkId.trim()
        val cleanPub = spkPubKeyBase64.trim()
        val cleanSig = spkSignatureBase64.trim()
        if (cleanIk.isEmpty() || cleanId.isEmpty() || cleanPub.isEmpty() || cleanSig.isEmpty()) return false
        // A prekey signed by a key that is not this contact's key is not this contact's prekey.
        getPeerPublicKey(nodeId)?.let { if (it != cleanIk) return false }
        val verified = TacticalE2eeManager.verifySignedPreKey(cleanIk, cleanId, cleanPub, cleanSig)
        val norm = normalizePeerKeyId(nodeId)
        if (!verified && !allowUnverifiedForTamperTest) {
            // If no valid prekey existed yet, record that the peer sent an invalid SPK so encryptDmResult fails closed
            val existing = getPeerSignedPreKey(nodeId)
            if (existing == null) {
                val badJson = JSONObject().apply {
                    put("spkId", cleanId)
                    put("spkPub", cleanPub)
                    put("spkSig", cleanSig)
                    put("ik", cleanIk)
                    put("ts", System.currentTimeMillis())
                }.toString()
                prefs.edit().putString("peer_spk_v3_$norm", badJson).apply()
            }
            return false
        }
        val json = JSONObject().apply {
            put("spkId", cleanId)
            put("spkPub", cleanPub)
            put("spkSig", cleanSig)
            put("ik", cleanIk)
            put("ts", System.currentTimeMillis())
        }.toString()
        prefs.edit().putString("peer_spk_v3_$norm", json).apply()
        return verified
    }

    fun getPeerSignedPreKey(nodeId: String): com.kostadinosk.pulsemesh.crypto.PeerSignedPreKey? {
        val raw = peerString(PeerIdBook.PREKEY, nodeId)
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val spkId = obj.optString("spkId").trim()
            val spkPub = obj.optString("spkPub").trim()
            val spkSig = obj.optString("spkSig").trim()
            val ik = obj.optString("ik").trim()
            if (spkId.isEmpty() || spkPub.isEmpty() || spkSig.isEmpty()) return@runCatching null
            com.kostadinosk.pulsemesh.crypto.PeerSignedPreKey(
                spkId = spkId,
                publicKeyBase64 = spkPub,
                signatureBase64 = spkSig,
                verifiedIdentityPubBase64 = ik,
                updatedAtMs = obj.optLong("ts", 0L)
            )
        }.getOrNull()
    }

    fun rotateEncryptionKey(): Int = useKeyPair(TacticalE2eeManager.generateKeyPair())

    private fun useKeyPair(kp: com.kostadinosk.pulsemesh.crypto.E2eeKeyPair): Int {
        ecPublicKey = kp.publicKeyBase64
        ecPrivateKey = kp.privateKeyBase64
        fingerprint = kp.fingerprint
        rotateSignedPreKey()
        // Keep the node ID equal to the hash of the new key so other phones keep accepting our Wi-Fi packets.
        prefs.edit().putString("node_id", TacticalE2eeManager.derive64BitNodeId(kp.publicKeyBase64)).apply()
        noteLocalAccount()
        val nextEpoch = encryptionKeyEpoch + 1
        prefs.edit().putInt("encryption_key_epoch", nextEpoch).apply()
        return nextEpoch
    }

    // A rotated key waits here until the relay has it. Keystore-wrapped like the current private key.
    fun stagePendingKeyPair(kp: com.kostadinosk.pulsemesh.crypto.E2eeKeyPair) {
        val json = JSONObject().put("pub", kp.publicKeyBase64).put("priv", kp.privateKeyBase64).put("fp", kp.fingerprint)
        prefs.edit().putString(PENDING_KEY, KeystoreMasterKeyManager.wrapString(appContext, json.toString())).commit()
    }

    fun pendingKeyPair(): com.kostadinosk.pulsemesh.crypto.E2eeKeyPair? {
        val json = prefs.getString(PENDING_KEY, null)?.let { KeystoreMasterKeyManager.unwrapString(appContext, it) } ?: return null
        return runCatching {
            val obj = JSONObject(json)
            com.kostadinosk.pulsemesh.crypto.E2eeKeyPair(
                publicKeyHex = obj.getString("pub"), privateKeyHex = obj.getString("priv"), fingerprint = obj.getString("fp")
            )
        }.getOrNull()
    }

    /** The claim with the new vaults and the new Recovery Key, saved together with the pending key. */
    fun stagePendingClaim(claim: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord, recoveryKey: String) {
        val json = JSONObject().put("claim", claim.toJson()).put("rk", recoveryKey)
        prefs.edit().putString(PENDING_CLAIM, KeystoreMasterKeyManager.wrapString(appContext, json.toString())).commit()
    }

    fun pendingClaim(): Pair<com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord, String>? {
        val json = prefs.getString(PENDING_CLAIM, null)?.let { KeystoreMasterKeyManager.unwrapString(appContext, it) } ?: return null
        return runCatching {
            val obj = JSONObject(json)
            com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord.fromJson(obj.getJSONObject("claim"))!! to obj.getString("rk")
        }.getOrNull()
    }

    fun commitPendingKeyPair(): Int {
        val kp = pendingKeyPair() ?: return encryptionKeyEpoch
        val staged = pendingClaim()
        val epoch = useKeyPair(kp)
        if (staged != null) {
            accountSaltHex = staged.first.saltHex
            accountRecoveryHash = staged.first.recoveryHash
            saveUsernameClaim(staged.first)
        }
        discardPendingKeyPair()
        return epoch
    }

    fun discardPendingKeyPair() {
        prefs.edit().remove(PENDING_KEY).remove(PENDING_CLAIM).apply()
    }

    /**
     * Local 256-bit CSPRNG link secret wrapped in Android Keystore.
     * Carried in `pulsemesh://join` / `pulsemesh://peer` QR & NFC payloads and expanded with HKDF
     * per Wi-Fi Aware / Wi-Fi Direct link and session. Never derived from beacons or node IDs.
     */
    fun getOrCreateLocalPairLinkSecret(): String {
        val wrapped = prefs.getString("ks_local_pair_link_secret_v1", null)
        if (!wrapped.isNullOrBlank()) {
            val plain = KeystoreMasterKeyManager.unwrapString(appContext, wrapped)
            if (!plain.isNullOrBlank() && TacticalE2eeManager.isValidPairLinkSecret(plain)) {
                return plain
            }
        }
        val fresh = TacticalE2eeManager.generatePairLinkSecretBase64()
        prefs.edit()
            .putString("ks_local_pair_link_secret_v1", KeystoreMasterKeyManager.wrapString(appContext, fresh))
            .apply()
        return fresh
    }

    fun rotateLocalPairLinkSecret(): String {
        val fresh = TacticalE2eeManager.generatePairLinkSecretBase64()
        prefs.edit()
            .putString("ks_local_pair_link_secret_v1", KeystoreMasterKeyManager.wrapString(appContext, fresh))
            .apply()
        return fresh
    }

    fun savePeerLinkSecret(nodeId: String, secretB64: String): Boolean {
        val clean = secretB64.trim()
        if (!TacticalE2eeManager.isValidPairLinkSecret(clean)) return false
        val norm = normalizePeerKeyId(nodeId)
        val wrapped = KeystoreMasterKeyManager.wrapString(appContext, clean)
        val edit = prefs.edit().putString("ks_peer_link_secret_v1_$norm", wrapped)
        // Pairing in person counts as verifying, also after an earlier mark was taken away.
        if (!prefs.getBoolean("peer_verified_$norm", false)) edit.remove("peer_verified_$norm")
        edit.apply()
        return true
    }

    fun getPeerLinkSecret(nodeId: String): String? {
        val wrapped = peerString(PeerIdBook.LINK_SECRET, nodeId)
        if (wrapped.isNullOrBlank()) return null
        return KeystoreMasterKeyManager.unwrapString(appContext, wrapped)
            ?.takeIf { TacticalE2eeManager.isValidPairLinkSecret(it) }
    }

    fun getAllPairedPeerLinkSecretBytes(): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        val prefix = "ks_peer_link_secret_v1_"
        for ((k, v) in prefs.all) {
            if (!k.startsWith(prefix)) continue
            val wrapped = v as? String ?: continue
            val plain = KeystoreMasterKeyManager.unwrapString(appContext, wrapped) ?: continue
            val raw = TacticalE2eeManager.decodePairLinkSecretBytes(plain) ?: continue
            val normId = k.removePrefix(prefix)
            out["0x$normId"] = raw
        }
        return out
    }

    /**
     * One-release compatibility flag (OFF by default): when false, unauthenticated cleartext
     * HOTSPOT_AUTO_JOIN / HOTSPOT_INFO passphrases over BLE or DNS-SD are rejected.
     */
    var legacyAcceptCleartextHotspotJoin: Boolean
        get() = prefs.getBoolean("legacy_accept_cleartext_hotspot_join", false)
        set(value) = prefs.edit().putBoolean("legacy_accept_cleartext_hotspot_join", value).apply()

    private fun normalizePeerKeyId(nodeId: String): String = peerIds.slotOf(nodeId)

    /** Told when the key of a contact was replaced, so its chat session with the old key ends. */
    var onPeerKeyReplaced: ((nodeId: String) -> Unit)? = null

    /** Told when data saved under a short ID moved to the full ID. */
    var onPeerIdAdopted: ((shortId: String, fullId: String) -> Unit)? = null

    /** Which full ID a short ID in the chat list stands for. */
    val peerIds = PeerIdBook(prefs) { short, full -> onPeerIdAdopted?.invoke(short, full) }

    /** A value saved for exactly this ID, or under its short form by an old version if that is this contact. */
    private fun peerString(prefix: String, nodeId: String): String? {
        val norm = normalizePeerKeyId(nodeId)
        return prefs.getString(prefix + norm, null)
            ?: if (peerIds.ownsShortData(norm)) prefs.getString(prefix + norm.takeLast(4), null) else null
    }

    fun getPeerPublicKey(nodeId: String): String? =
        peerString(PeerIdBook.KEY, nodeId)?.takeIf { TacticalE2eeManager.isValidEcPublicKeyBase64(it) }

    /** Edits, unsends and reactions that still have to be sent. No message text is in it. */
    var pendingMessageChanges: String
        get() = prefs.getString("pending_message_changes", "[]") ?: "[]"
        set(value) = prefs.edit().putString("pending_message_changes", value).apply()

    /** Changes that arrived before their message, encrypted. */
    var heldMessageChanges: String
        get() = prefs.getString("held_message_changes", "") ?: ""
        set(value) = prefs.edit().putString("held_message_changes", value).apply()

    /** When each reaction of someone else was last changed, so that an older copy does nothing. */
    var reactionTimes: String
        get() = prefs.getString("reaction_times", "{}") ?: "{}"
        set(value) = prefs.edit().putString("reaction_times", value).apply()

    /** True once [contact] (a key, or a group member) has sent a receipt that proves who sent it. */
    fun provesReceipts(contact: String): Boolean = prefs.getBoolean("receipt_proof_$contact", false)

    fun setProvesReceipts(contact: String) = prefs.edit().putBoolean("receipt_proof_$contact", true).apply()

    fun forgetProvesReceipts(contact: String) = prefs.edit().remove("receipt_proof_$contact").apply()

    /** True once the owner of [key] has signed a call signal of 2.5.0. Such a phone says a bare word only to an old one. */
    fun knowsEncryptedCalls(key: String): Boolean = prefs.getBoolean("encrypted_calls_$key", false)

    fun setKnowsEncryptedCalls(key: String) {
        if (!knowsEncryptedCalls(key)) prefs.edit().putBoolean("encrypted_calls_$key", true).apply()
    }

    /** True while a different key of a verified contact waits for the user's decision. The old key stays in use. */
    fun isPeerKeyChanged(nodeId: String): Boolean {
        val norm = normalizePeerKeyId(nodeId)
        return prefs.getBoolean("peer_key_changed_$norm", false)
    }

    /** When an unverified contact last moved to another key by itself, or 0. Cleared by [clearPeerKeyChangeNotice]. */
    fun peerKeyChangedAt(nodeId: String): Long = prefs.getLong(PeerIdBook.CHANGED_AT + normalizePeerKeyId(nodeId), 0L)

    fun clearPeerKeyChangeNotice(nodeId: String) = prefs.edit()
        .remove(PeerIdBook.CHANGED_AT + normalizePeerKeyId(nodeId))
        .remove(NAME_MOVED + normalizePeerKeyId(nodeId))
        .remove(NAME_MOVED_FROM + normalizePeerKeyId(nodeId))
        .apply()

    /** Forgets a key that waited for the user under [nodeId]. */
    fun dropHeldKey(nodeId: String) {
        val norm = normalizePeerKeyId(nodeId)
        prefs.edit().remove(PeerIdBook.CHANGED + norm).remove(PeerIdBook.PENDING + norm).apply()
        clearPeerKeyChangeNotice(nodeId)
    }

    /**
     * What the chat with [nodeId] says about its key. A verified contact, or the new holder of its @username, is
     * [KeyNotice.PAUSED] until the user checks. So is a contact whose offered key is the only one there is.
     */
    fun keyNotice(nodeId: String): KeyNotice {
        val norm = normalizePeerKeyId(nodeId)
        val moved = prefs.getString(NAME_MOVED + norm, null)
        val isHeld = isPeerKeyChanged(nodeId)
        return when {
            moved == MOVED_FROM_VERIFIED -> KeyNotice.PAUSED
            isHeld && (isPeerExplicitlyVerified(nodeId) || getPeerPublicKey(nodeId) == null) -> KeyNotice.PAUSED
            isHeld || moved != null || peerKeyChangedAt(nodeId) > 0L -> KeyNotice.CHANGED
            else -> KeyNotice.NONE
        }
    }

    fun getPendingChangedPeerPublicKey(nodeId: String): String? {
        val norm = normalizePeerKeyId(nodeId)
        return prefs.getString("peer_pending_pubkey_$norm", null)
            ?.takeIf { TacticalE2eeManager.isValidEcPublicKeyBase64(it) }
    }

    /**
     * Trust-On-First-Use (TOFU) verification.
     * Stores the peer's first-seen EC P-256 public key in SharedPreferences (`peer_pubkey_$nodeId`).
     * Returns Pair(isAcceptedForCrypto, isKeyChangedWarning).
     * If a previously stored key changes, keeps first-seen TOFU key until explicitly verified/trusted,
     * records pending key, and flags warning = true.
     */
    fun verifyOrTrustPeerPublicKey(nodeId: String, incomingPubKeyBase64: String): Pair<Boolean, Boolean> {
        val cleanKey = incomingPubKeyBase64.trim()
        if (!TacticalE2eeManager.isValidEcPublicKeyBase64(cleanKey)) return false to false
        val norm = normalizePeerKeyId(nodeId)
        val existing = prefs.getString("peer_pubkey_$norm", null)
        return if (existing.isNullOrBlank() || !TacticalE2eeManager.isValidEcPublicKeyBase64(existing)) {
            prefs.edit()
                .putString("peer_pubkey_$norm", cleanKey)
                .putBoolean("peer_key_changed_$norm", false)
                .remove("peer_pending_pubkey_$norm")
                .apply()
            true to false
        } else if (existing == cleanKey) {
            true to prefs.getBoolean("peer_key_changed_$norm", false)
        } else {
            prefs.edit()
                .putBoolean("peer_key_changed_$norm", true)
                .putString("peer_pending_pubkey_$norm", cleanKey)
                .apply()
            false to true
        }
    }

    /**
     * Every key that arrives without the user choosing it comes through here: packets, claims, the relay and
     * the web portal. [PeerKeyPolicy] decides; only KEEP, ACCEPT and ACCEPT_CHANGED mean the key is in use.
     */
    @Synchronized
    fun offerPeerPublicKey(nodeId: String, offeredKeyBase64: String, proven: Boolean = false): PeerKeyPolicy.Decision {
        val offered = offeredKeyBase64.trim()
        if (!TacticalE2eeManager.isValidEcPublicKeyBase64(offered)) return PeerKeyPolicy.Decision.REJECT
        if (peerIds.isUnknownContact(nodeId)) return PeerKeyPolicy.Decision.REJECT
        peerIds.adoptSaved(nodeId)
        val norm = normalizePeerKeyId(nodeId)
        val cached = getPeerPublicKey(nodeId)
        val isAskedFirst = isPeerExplicitlyVerified(nodeId) ||
            (peerIds.isClaimed(nodeId) && PeerKeyPolicy.certifies(nodeId, offered))
        val decision = PeerKeyPolicy.decide(
            nodeId, cached, offered, isAskedFirst, proven, isSomeonesChat = cached == null && peerIds.isSomeonesChat(nodeId)
        )
        when (decision) {
            PeerKeyPolicy.Decision.KEEP -> peerIds.settle(nodeId)
            PeerKeyPolicy.Decision.ACCEPT, PeerKeyPolicy.Decision.ACCEPT_CHANGED -> {
                val edit = prefs.edit()
                // A mark, or a pairing in person, was about the old key. Without a key it was about nobody known.
                if (cached != null || prefs.contains("peer_verified_$norm") || getPeerLinkSecret(nodeId) != null) {
                    edit.putBoolean("peer_verified_$norm", false)
                }
                if (cached != null) {
                    edit.putLong(PeerIdBook.CHANGED_AT + norm, System.currentTimeMillis())
                }
                edit.apply()
                storePeerKey(nodeId, offered)
                if (cached != null) onPeerKeyReplaced?.invoke(nodeId)
            }
            PeerKeyPolicy.Decision.HOLD_PENDING -> prefs.edit()
                .putBoolean("peer_key_changed_$norm", true)
                .putString("peer_pending_pubkey_$norm", offered)
                .apply()
            PeerKeyPolicy.Decision.REJECT -> Unit
        }
        return decision
    }

    private fun storePeerKey(nodeId: String, key: String, settle: Boolean = true) {
        val norm = normalizePeerKeyId(nodeId)
        prefs.edit()
            .putString("peer_pubkey_$norm", key)
            .putBoolean("peer_key_changed_$norm", false)
            .remove("peer_pending_pubkey_$norm")
            .apply()
        if (settle) peerIds.settle(nodeId)
    }

    /**
     * The user's own choice of a key (QR code scanned or accepted in person). It may replace a key that does
     * not match the ID, never one that does. Returns false if the key is not in use afterwards.
     */
    @Synchronized
    fun trustAndUpdatePeerPublicKey(
        nodeId: String, incomingPubKeyBase64: String, settle: Boolean = true, isChecked: Boolean = true
    ): Boolean {
        val cleanKey = incomingPubKeyBase64.trim()
        if (!TacticalE2eeManager.isValidEcPublicKeyBase64(cleanKey) || peerIds.isUnknownContact(nodeId)) return false
        val existing = getPeerPublicKey(nodeId)
        if (existing != null && existing != cleanKey && PeerKeyPolicy.certifies(nodeId, existing)) return false
        storePeerKey(nodeId, cleanKey, settle)
        // The user says whose key this is, so a contact an old version saved without its full ID is this one.
        if (settle && peerIds.unclaimedKey(nodeId) == cleanKey) peerIds.claim(nodeId)
        if (isChecked) clearPeerKeyChangeNotice(nodeId)
        if (existing != null && existing != cleanKey) onPeerKeyReplaced?.invoke(nodeId)
        return true
    }

    /**
     * The user checked [seenKey], the key that was on the screen: it is used from now on, and the contact is
     * verified. False, and nothing changes, if another key arrived in the meantime.
     */
    @Synchronized
    fun acceptChangedPeerPublicKey(nodeId: String, seenKey: String): Boolean {
        val norm = normalizePeerKeyId(nodeId)
        val pending = getPendingChangedPeerPublicKey(nodeId)
        val current = pending ?: getPeerPublicKey(nodeId)
        if (current != null && current != seenKey) return false
        // Also a key that was only known from a claim is saved now: the mark is about it.
        if (!trustAndUpdatePeerPublicKey(nodeId, seenKey)) return false
        prefs.edit().putBoolean("peer_verified_$norm", true).apply()
        return true
    }

    /** A mark says that this key was checked, so without a key there is none. */
    fun isPeerExplicitlyVerified(nodeId: String): Boolean {
        if (getPeerPublicKey(nodeId) == null) return false
        val norm = normalizePeerKeyId(nodeId)
        val slot = if (!prefs.contains("peer_verified_$norm") && peerIds.ownsShortData(norm)) norm.takeLast(4) else norm
        return if (prefs.contains("peer_verified_$slot")) {
            prefs.getBoolean("peer_verified_$slot", false)
        } else {
            getPeerLinkSecret(nodeId) != null
        }
    }

    /** For screens, which know a contact by the short ID of its chat. The mark is off while a change is unchecked. */
    fun isContactVerified(uiId: String): Boolean = peerIds.resolve(uiId).let {
        isPeerExplicitlyVerified(it) && !isPeerKeyChanged(it) && keyNotice(it) != KeyNotice.PAUSED
    }

    fun markPeerExplicitlyVerified(nodeId: String, verified: Boolean = true) {
        val norm = normalizePeerKeyId(nodeId)
        prefs.edit().putBoolean("peer_verified_$norm", verified).apply()
    }

    /** Time in the newest accepted NODE_REPLACED proof of an old ID. Each proof counts once. */
    fun lastReplacementAt(oldNodeId: String): Long = prefs.getLong("peer_replaced_at_" + PeerKeyPolicy.idHex(oldNodeId), 0L)

    fun markReplacementUsed(oldNodeId: String, timestamp: Long, newNodeId: String) =
        prefs.edit()
            .putLong("peer_replaced_at_" + PeerKeyPolicy.idHex(oldNodeId), timestamp)
            .putString("peer_replaced_to_" + PeerKeyPolicy.idHex(oldNodeId), PeerKeyPolicy.idHex(newNodeId))
            .apply()

    /** True if proofs by the old keys led from [fromNodeId] to [toNodeId]. */
    private fun wasReplacedBy(fromNodeId: String, toNodeId: String): Boolean {
        val to = PeerKeyPolicy.idHex(toNodeId)
        val seen = HashSet<String>()
        var at = PeerKeyPolicy.idHex(fromNodeId)
        while (seen.add(at)) {
            at = prefs.getString("peer_replaced_to_$at", null) ?: return false
            if (at == to) return true
        }
        return false
    }

    /** The IDs that a @username left when it came to [nodeId]. Only their own proof ends the notice about it. */
    private fun nameSources(nodeId: String): Set<String> =
        prefs.getString(NAME_MOVED_FROM + normalizePeerKeyId(nodeId), null)?.split(",")?.toSet().orEmpty()

    private fun nameState(nodeId: String): String? = prefs.getString(NAME_MOVED + normalizePeerKeyId(nodeId), null)

    private fun saveNameState(nodeId: String, state: String, sources: Set<String>) {
        val norm = normalizePeerKeyId(nodeId)
        val edit = prefs.edit().putString(NAME_MOVED + norm, state)
        if (sources.isEmpty()) edit.remove(NAME_MOVED_FROM + norm)
        else edit.putString(NAME_MOVED_FROM + norm, sources.joinToString(","))
        edit.apply()
    }

    /**
     * The key of [oldNodeId] signed that the contact is [newNodeId] now. That settles a warning about the old ID, and
     * one about the new ID only if it came from this move. A name that had moved to the old ID stays unchecked.
     */
    @Synchronized
    fun noteProvenReplacement(oldNodeId: String, newNodeId: String) {
        val old = PeerKeyPolicy.idHex(oldNodeId)
        val carried = nameSources(oldNodeId)
        val carriedState = nameState(oldNodeId)
        val sources = nameSources(newNodeId)
        if (old in sources) {
            val left = sources - old
            if (left.isEmpty()) clearPeerKeyChangeNotice(newNodeId)
            else saveNameState(newNodeId, nameState(newNodeId) ?: MOVED_FROM_VERIFIED, left)
        }
        // A name that came to the old ID from someone else still points there, and this proof does not speak for it.
        if ((carried - old).isEmpty()) clearPeerKeyChangeNotice(oldNodeId)
        else prefs.edit().remove(PeerIdBook.CHANGED_AT + normalizePeerKeyId(oldNodeId)).apply()
        val stillOpen = carried - PeerKeyPolicy.idHex(newNodeId)
        if (carriedState != null && stillOpen.isNotEmpty()) addNameMove(newNodeId, carriedState, stillOpen)
    }

    /** A warning never takes the place of a pause, and a pause ends only with the proofs of the verified IDs. */
    private fun addNameMove(nodeId: String, state: String, sources: Set<String>) {
        val before = nameState(nodeId)
        when {
            before == MOVED_FROM_VERIFIED && state != MOVED_FROM_VERIFIED -> return
            before == state -> saveNameState(nodeId, state, nameSources(nodeId) + sources)
            else -> saveNameState(nodeId, state, sources)
        }
    }

    fun getAllPeerPublicKeys(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((k, v) in prefs.all) {
            if (k.startsWith("peer_pubkey_") && v is String && TacticalE2eeManager.isValidEcPublicKeyBase64(v)) {
                out[k.removePrefix("peer_pubkey_")] = v.trim()
            }
        }
        return out
    }

    /** The caller settles afterwards who gets which short ID, when it knows all contacts and chats. */
    fun restorePeerPublicKeys(keys: Map<String, String>) {
        keys.forEach { (rawId, pubKey) ->
            // The mark is about the key that is here, not about the one in the backup.
            if (isPeerExplicitlyVerified(rawId)) return@forEach
            val noticeBefore = keyNotice(rawId)
            val hadWarning = noticeBefore != KeyNotice.NONE
            val before = getPeerPublicKey(rawId)
            if (!trustAndUpdatePeerPublicKey(rawId, pubKey, settle = false, isChecked = false)) return@forEach
            // Nobody checked anything, so no pause and no warning ends here.
            if (noticeBefore == KeyNotice.PAUSED && keyNotice(rawId) != KeyNotice.PAUSED) {
                saveNameState(rawId, MOVED_FROM_VERIFIED, nameSources(rawId))
            }
            if (before != null && (before != pubKey.trim() || (hadWarning && keyNotice(rawId) == KeyNotice.NONE))) {
                prefs.edit().putLong(PeerIdBook.CHANGED_AT + normalizePeerKeyId(rawId), System.currentTimeMillis()).apply()
            }
        }
    }

    fun getGroupAesKey(groupId: String): String? {
        val clean = groupId.trim()
        if (clean.isBlank()) return null
        return prefs.getString("group_aes_key_$clean", null)
            ?.takeIf { TacticalE2eeManager.isValidGroupAesKeyBase64(it) }
    }

    fun saveGroupAesKey(groupId: String, keyBase64: String) {
        val clean = groupId.trim()
        if (clean.isBlank() || !TacticalE2eeManager.isValidGroupAesKeyBase64(keyBase64)) return
        prefs.edit().putString("group_aes_key_$clean", keyBase64.trim()).apply()
    }

    /**
     * Store-and-Forward "Data Mule" Outbox (DTN):
     * Persists up to 50 recent CHAT / E2EE_DM packets in SharedPreferences so if a node is out of range,
     * messages are automatically carried and delivered when a peer enters range.
     */
    fun loadPendingDtnPackets(): List<com.kostadinosk.pulsemesh.service.WireMeshPacket> {
        val raw = prefs.getString("pending_dtn_packets_json", null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        val list = mutableListOf<com.kostadinosk.pulsemesh.service.WireMeshPacket>()
        runCatching {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val pkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = obj.optString("packetId"),
                    srcNodeId = obj.optString("srcNodeId"),
                    srcCallsign = obj.optString("srcCallsign"),
                    dstNodeId = obj.optString("dstNodeId", "ALL"),
                    type = obj.optString("type", "CHAT"),
                    payload = obj.optString("payload"),
                    ttl = obj.optInt("ttl", 7),
                    hops = obj.optInt("hops", 0),
                    lat = if (obj.has("lat")) obj.getDouble("lat") else null,
                    lng = if (obj.has("lng")) obj.getDouble("lng") else null,
                    altitude = if (obj.has("altitude")) obj.getDouble("altitude") else null,
                    battery = if (obj.has("battery")) obj.getInt("battery") else null,
                    timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                    groupId = obj.optString("groupId", ""),
                    groupName = obj.optString("groupName", ""),
                    memberIdsCsv = obj.optString("memberIdsCsv", ""),
                    senderPubKey = obj.optString("senderPubKey", ""),
                    encryptedKeysJson = obj.optString("encryptedKeysJson", "")
                )
                if (pkt.packetId.isNotBlank() && pkt.payload.isNotBlank()) {
                    list.add(pkt)
                }
            }
        }
        return list.takeLast(50)
    }

    fun savePendingDtnPackets(packets: List<com.kostadinosk.pulsemesh.service.WireMeshPacket>) {
        val capped = packets
            .filter {
                it.type == "CHAT" ||
                    it.type == "E2EE_DM" ||
                    it.type == "GROUP_CHAT" ||
                    it.type == "GROUP_INVITE" ||
                    it.type == "GROUP_JOIN"
            }
            .distinctBy { it.packetId }
            .takeLast(50)
        val arr = org.json.JSONArray()
        for (pkt in capped) {
            val obj = org.json.JSONObject().apply {
                put("packetId", pkt.packetId)
                put("srcNodeId", pkt.srcNodeId)
                put("srcCallsign", pkt.srcCallsign)
                put("dstNodeId", pkt.dstNodeId)
                put("type", pkt.type)
                put("payload", pkt.payload)
                put("ttl", pkt.ttl)
                put("hops", pkt.hops)
                pkt.lat?.let { put("lat", it) }
                pkt.lng?.let { put("lng", it) }
                pkt.altitude?.let { put("altitude", it) }
                pkt.battery?.let { put("battery", it) }
                put("timestamp", pkt.timestamp)
                if (pkt.groupId.isNotBlank()) put("groupId", pkt.groupId)
                if (pkt.groupName.isNotBlank()) put("groupName", pkt.groupName)
                if (pkt.memberIdsCsv.isNotBlank()) put("memberIdsCsv", pkt.memberIdsCsv)
                if (pkt.senderPubKey.isNotBlank()) put("senderPubKey", pkt.senderPubKey)
                if (pkt.encryptedKeysJson.isNotBlank()) put("encryptedKeysJson", pkt.encryptedKeysJson)
            }
            arr.put(obj)
        }
        prefs.edit().putString("pending_dtn_packets_json", arr.toString()).apply()
    }

    fun loadMeshGroups(): List<com.kostadinosk.pulsemesh.model.MeshGroup> {
        val raw = prefs.getString("mesh_groups_json", null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        val list = mutableListOf<com.kostadinosk.pulsemesh.model.MeshGroup>()
        runCatching {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val groupId = obj.optString("groupId").trim()
                val groupName = obj.optString("groupName").trim()
                val memberIdsCsv = obj.optString("memberIdsCsv").trim()
                val members = memberIdsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
                val groupKeyB64 = obj.optString("groupKeyBase64", "").ifBlank {
                    getGroupAesKey(groupId) ?: ""
                }
                if (groupId.isNotBlank() && groupName.isNotBlank()) {
                    if (groupKeyB64.isNotBlank()) {
                        saveGroupAesKey(groupId, groupKeyB64)
                    }
                    list.add(
                        com.kostadinosk.pulsemesh.model.MeshGroup(
                            groupId = groupId,
                            groupName = groupName,
                            memberIds = members,
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                            groupKeyBase64 = groupKeyB64,
                            state = com.kostadinosk.pulsemesh.model.GroupState.fromJson(obj.optString("state")),
                            log = com.kostadinosk.pulsemesh.model.GroupLog.fromJson(obj.optJSONObject("log"))
                        )
                    )
                }
            }
        }
        return list
    }

    fun saveMeshGroups(groups: List<com.kostadinosk.pulsemesh.model.MeshGroup>) {
        val arr = org.json.JSONArray()
        for (grp in groups.distinctBy { it.groupId }) {
            if (grp.groupKeyBase64.isNotBlank()) {
                saveGroupAesKey(grp.groupId, grp.groupKeyBase64)
            }
            val obj = org.json.JSONObject().apply {
                put("groupId", grp.groupId)
                put("groupName", grp.groupName)
                put("memberIdsCsv", grp.memberIds.joinToString(","))
                put("createdAt", grp.createdAt)
                if (grp.groupKeyBase64.isNotBlank()) {
                    put("groupKeyBase64", grp.groupKeyBase64)
                }
                grp.state?.let { put("state", it.toJson().toString()) }
                put("log", grp.log.toJson())
            }
            arr.put(obj)
        }
        prefs.edit().putString("mesh_groups_json", arr.toString()).apply()
    }

    private fun csv(value: String): List<String> = value.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()

    fun removeGroupAesKey(groupId: String) {
        prefs.edit().remove("group_aes_key_${groupId.trim()}").apply()
    }

    private fun jsonObject(name: String): org.json.JSONObject =
        runCatching { org.json.JSONObject(prefs.getString(name, null) ?: "{}") }.getOrDefault(org.json.JSONObject())

    /** A group the user left or deleted: this phone's own number in it then, and who was in it. */
    fun saveLeftGroup(groupId: String, number: Int, members: List<String>) {
        val entry = org.json.JSONObject().put("v", number).put("m", members.joinToString(","))
        prefs.edit().putString("left_groups_json", jsonObject("left_groups_json").put(groupId, entry).toString()).apply()
    }

    fun leftGroup(groupId: String): Pair<Int, List<String>>? =
        jsonObject("left_groups_json").optJSONObject(groupId)?.let { it.optInt("v") to csv(it.optString("m")) }

    fun forgetLeftGroup(groupId: String) {
        val all = jsonObject("left_groups_json").apply { remove(groupId) }
        prefs.edit().putString("left_groups_json", all.toString()).apply()
    }

    /** This phone's number in the group that the user declined from this sender, or null. */
    fun declinedInvite(groupId: String, senderId: String): Int? =
        jsonObject("declined_invites_json").let { if (it.has("$groupId|$senderId")) it.getInt("$groupId|$senderId") else null }

    fun saveDeclinedInvite(groupId: String, senderId: String, number: Int) {
        val all = jsonObject("declined_invites_json")
        if (all.length() >= MAX_DECLINED_INVITES) all.remove(all.keys().next())
        prefs.edit().putString("declined_invites_json", all.put("$groupId|$senderId", number).toString()).apply()
    }

    /** When this phone last showed the QR code of a group, which lets whoever scans it ask to be added. */
    fun groupCodeShownAt(groupId: String): Long = prefs.getLong("group_code_shown_$groupId", 0L)

    fun saveGroupCodeShownAt(groupId: String, at: Long) {
        prefs.edit().putLong("group_code_shown_$groupId", at).apply()
    }

    /** Everything about groups: for the emergency wipe and the deletion of the account. */
    private fun removeGroupData(editor: android.content.SharedPreferences.Editor) {
        prefs.all.keys.filter { it.startsWith("group_aes_key_") || it.startsWith("group_code_shown_") }
            .forEach { editor.remove(it) }
        listOf("mesh_groups_json", "group_requests_json", "left_groups_json", "declined_invites_json")
            .forEach { editor.remove(it) }
    }

    fun loadGroupRequests(): List<com.kostadinosk.pulsemesh.model.GroupRequest> = runCatching {
        val arr = org.json.JSONArray(prefs.getString("group_requests_json", null) ?: "[]")
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            com.kostadinosk.pulsemesh.model.GroupRequest(
                group = com.kostadinosk.pulsemesh.model.MeshGroup(
                    groupId = o.getString("groupId"),
                    groupName = o.getString("groupName"),
                    memberIds = csv(o.optString("memberIdsCsv")),
                    createdAt = o.optLong("createdAt"),
                    groupKeyBase64 = o.getString("groupKeyBase64"),
                    state = com.kostadinosk.pulsemesh.model.GroupState.fromJson(o.optString("state")),
                    log = com.kostadinosk.pulsemesh.model.GroupLog.fromJson(o.optJSONObject("log"))
                ),
                senderId = o.getString("senderId"),
                senderName = o.optString("senderName"),
                receivedAt = o.optLong("receivedAt"),
                isAskedAgain = o.optBoolean("again"),
                isUnconfirmed = o.optBoolean("unconfirmed"),
                isContact = o.optBoolean("contact")
            )
        }
    }.getOrDefault(emptyList())

    fun saveGroupRequests(requests: List<com.kostadinosk.pulsemesh.model.GroupRequest>) {
        val arr = org.json.JSONArray()
        for (r in requests) {
            arr.put(
                org.json.JSONObject()
                    .put("groupId", r.group.groupId).put("groupName", r.group.groupName)
                    .put("memberIdsCsv", r.group.memberIds.joinToString(",")).put("createdAt", r.group.createdAt)
                    .put("groupKeyBase64", r.group.groupKeyBase64)
                    .put("state", r.group.state?.toJson()?.toString().orEmpty())
                    .put("senderId", r.senderId).put("senderName", r.senderName)
                    .put("receivedAt", r.receivedAt).put("again", r.isAskedAgain)
                    .put("unconfirmed", r.isUnconfirmed).put("contact", r.isContact).put("log", r.group.log.toJson())
            )
        }
        prefs.edit().putString("group_requests_json", arr.toString()).apply()
    }

    private fun normalizeDeletedDmKey(peerId: String): String =
        peerId.trim().uppercase().removePrefix("0X").removePrefix("NODE-").removePrefix("PEER-").takeLast(4)

    fun getDeletedDmPeerIds(): Set<String> {
        return prefs.getStringSet("deleted_dm_peer_ids", emptySet())
            ?.map { normalizeDeletedDmKey(it) }
            ?.filter { it.isNotBlank() }
            ?.toSet()
            ?: emptySet()
    }

    fun addDeletedDmPeerId(peerId: String) {
        val norm = normalizeDeletedDmKey(peerId)
        if (norm.isBlank()) return
        val next = getDeletedDmPeerIds().toMutableSet().apply { add(norm) }
        prefs.edit().putStringSet("deleted_dm_peer_ids", next).apply()
    }

    fun removeDeletedDmPeerId(peerId: String) {
        val norm = normalizeDeletedDmKey(peerId)
        if (norm.isBlank()) return
        val current = getDeletedDmPeerIds()
        if (norm !in current) return
        val next = current.toMutableSet().apply { remove(norm) }
        prefs.edit().putStringSet("deleted_dm_peer_ids", next).apply()
    }

    // =========================================================================
    // UNIQUE USERNAME RESERVATION, PIN & RECOVERY KEY ACCOUNT PERSISTENCE
    // =========================================================================

    var claimedUsername: String
        get() = prefs.getString("claimed_username", "") ?: ""
        set(value) = prefs.edit().putString("claimed_username", TacticalE2eeManager.normalizeUsername(value)).apply()

    /**
     * The accounts that were logged in on this phone and every ID (hex) each of them used here. Only this phone writes
     * it: a claim that someone sent says nothing about who used this phone.
     */
    fun localAccounts(): Map<String, Set<String>> = runCatching {
        val saved = JSONObject(prefs.getString(LOCAL_ACCOUNTS, null) ?: return emptyMap())
        saved.keys().asSequence().associateWith { name ->
            val ids = saved.getJSONArray(name)
            (0 until ids.length()).mapTo(LinkedHashSet<String>()) { ids.getString(it) }
        }
    }.getOrDefault(emptyMap())

    fun addLocalAccount(username: String, nodeIds: Collection<String>) {
        val name = TacticalE2eeManager.normalizeUsername(username)
        if (name.isBlank()) return
        val accounts = localAccounts()
        val known = accounts[name].orEmpty()
        val all = known + nodeIds.filter { it.isNotBlank() }.map { PeerKeyPolicy.idHex(it) }
        if (name !in accounts || all.size > known.size) saveLocalAccounts(accounts + (name to all))
    }

    /** Call this when username, key and node ID all belong to the account that is logged in now. */
    fun noteLocalAccount() = addLocalAccount(claimedUsername, currentIds())

    /** For a name that was never ours after all. */
    fun forgetLocalAccount(username: String) = saveLocalAccounts(localAccounts() - TacticalE2eeManager.normalizeUsername(username))

    /** False until accounts from before this list existed were looked for. Once only: an erased account must stay away. */
    var isLocalAccountsFilled: Boolean
        get() = prefs.getBoolean(LOCAL_ACCOUNTS_FILLED, false)
        set(value) = prefs.edit().putBoolean(LOCAL_ACCOUNTS_FILLED, value).apply()

    /** The IDs this phone has now: the one it uses, and the one of its key, which it uses after the next start. */
    fun currentIds(): Set<String> = listOfNotNull(
        nodeId,
        ecPublicKey.takeIf { TacticalE2eeManager.isValidEcPublicKeyBase64(it) }?.let { TacticalE2eeManager.derive64BitNodeId(it) }
    ).mapTo(LinkedHashSet()) { PeerKeyPolicy.idHex(it) }

    private fun saveLocalAccounts(accounts: Map<String, Set<String>>) {
        val json = JSONObject()
        accounts.forEach { (name, ids) -> json.put(name, JSONArray(ids.toList())) }
        prefs.edit().putString(LOCAL_ACCOUNTS, json.toString()).apply()
    }

    var accountSaltHex: String
        get() = prefs.getString("account_salt_hex", "") ?: ""
        set(value) = prefs.edit().putString("account_salt_hex", value.trim()).apply()

    var accountPinHash: String
        get() = prefs.getString("account_pin_hash", "") ?: ""
        set(value) = prefs.edit().putString("account_pin_hash", value.trim()).apply()

    var accountRecoveryKey: String
        get() = prefs.getString("account_recovery_key", "") ?: ""
        set(value) = prefs.edit().putString("account_recovery_key", value.trim()).apply()

    var accountRecoveryHash: String
        get() = prefs.getString("account_recovery_hash", "") ?: ""
        set(value) = prefs.edit().putString("account_recovery_hash", value.trim()).apply()

    var pendingUsernameHold: String
        get() = prefs.getString("pending_username_hold", "") ?: ""
        set(value) = prefs.edit().putString("pending_username_hold", TacticalE2eeManager.normalizeUsername(value)).apply()

    var isUsernameOnHold: Boolean
        get() = prefs.getBoolean("is_username_on_hold", false)
        set(value) = prefs.edit().putBoolean("is_username_on_hold", value).apply()

    /**
     * Tracks whether an existing claimed account has confirmed/upgraded to a >= 12-character
     * PV3 vault passphrase (v2.1.8 upgrade prompt). Never re-prompts once true.
     */
    var vaultPassphraseV3Upgraded: Boolean
        get() = prefs.getBoolean("vault_passphrase_v3_upgraded", false)
        set(value) = prefs.edit().putBoolean("vault_passphrase_v3_upgraded", value).apply()

    val needsVaultPassphraseUpgradePrompt: Boolean
        get() = claimedUsername.isNotBlank() && !vaultPassphraseV3Upgraded

    data class RelayEndpointConfig(
        val url: String,
        val certPinSha256: String = "",
        val label: String = ""
    )

    data class ScopedUsername(
        val localName: String,
        val relayHost: String
    ) {
        fun formatted(): String = if (relayHost.isBlank()) "@$localName" else "$localName@$relayHost"
    }

    companion object {
        private const val MAX_DECLINED_INVITES = 200
        private const val NAME_MOVED = "peer_name_moved_"
        private const val NAME_MOVED_FROM = "peer_name_from_"
        private const val MAX_CLAIMS = 200
        private const val MOVED_FROM_VERIFIED = "verified"
        const val LEGACY_CLOUDFLARE_RELAY_URL = "https://pulsemesh-username-relay.pulsemesh.workers.dev"

        /** The only relay the app talks to (v2.3.0: no self-hosting). */
        fun isDefaultRelayUrl(url: String): Boolean {
            val clean = url.trim().trimEnd('/')
            if (clean.equals(LEGACY_CLOUDFLARE_RELAY_URL, ignoreCase = true)) return true
            val testUrl = testRelayUrl?.trim()?.trimEnd('/')
            return !testUrl.isNullOrEmpty() && clean.equals(testUrl, ignoreCase = true) && isRobolectricRuntime()
        }

        /** Unit tests only: lets a Robolectric test use a local mock relay. Ignored on real devices. */
        @Volatile
        var testRelayUrl: String? = null

        private fun isRobolectricRuntime(): Boolean =
            android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true) ||
                android.os.Build.MODEL.contains("robolectric", ignoreCase = true)
        private const val SIGNED_PREKEY_ROTATION_MS = 7L * 24L * 60L * 60L * 1000L
        private const val MAX_HISTORICAL_SIGNED_PREKEYS = 3

        fun extractRelayHost(relayUrl: String): String {
            val clean = relayUrl.trim()
            if (clean.isEmpty()) return ""
            return runCatching { java.net.URI(clean).host?.lowercase().orEmpty() }.getOrDefault("")
        }

        /**
         * Parses `name@relay-host` or legacy `@name` into a relay-scoped username.
         * Bare legacy names are mapped to [defaultRelayHost] when provided.
         */
        fun parseScopedUsername(raw: String, defaultRelayHost: String = ""): ScopedUsername? {
            val trimmed = raw.trim().lowercase().removePrefix("@")
            if (trimmed.isEmpty()) return null
            val parts = trimmed.split('@', limit = 2)
            val local = parts[0].replace(Regex("[^a-z0-9_-]"), "").take(24)
            if (local.length < 3) return null
            val host = if (parts.size == 2 && parts[1].isNotBlank()) {
                parts[1].trim().removePrefix("https://").removePrefix("http://").substringBefore('/')
            } else {
                defaultRelayHost.trim().lowercase()
            }
            return ScopedUsername(localName = local, relayHost = host)
        }

        fun migrateLegacyBareUsername(legacyName: String, configuredRelayUrl: String): String {
            val host = extractRelayHost(configuredRelayUrl)
            val parsed = parseScopedUsername(legacyName, host) ?: return ""
            return parsed.formatted()
        }

        /**
         * Parses a relay import URI such as `pulsemesh://relay?url=https://relay.example.org&pin=<sha256hex>&label=Team`.
         */
        fun parseRelayImportUri(rawUri: String): RelayEndpointConfig? {
            val uri = runCatching { java.net.URI(rawUri.trim()) }.getOrNull() ?: return null
            if (!uri.scheme.equals("pulsemesh", ignoreCase = true) || !uri.host.equals("relay", ignoreCase = true)) {
                return null
            }
            val query = uri.rawQuery ?: return null
            val params = query.split('&').mapNotNull { kv ->
                val idx = kv.indexOf('=')
                if (idx <= 0) null else {
                    val k = java.net.URLDecoder.decode(kv.substring(0, idx), "UTF-8")
                    val v = java.net.URLDecoder.decode(kv.substring(idx + 1), "UTF-8")
                    k to v
                }
            }.toMap()
            val url = params["url"]?.trim()?.trimEnd('/').orEmpty()
            if (!url.startsWith("https://") && !url.startsWith("http://127.0.0.1") && !url.startsWith("http://localhost")) {
                return null
            }
            val pin = params["pin"]?.trim()?.lowercase()?.replace(":", "").orEmpty()
            val label = params["label"]?.trim().orEmpty()
            return RelayEndpointConfig(url = url, certPinSha256 = pin, label = label)
        }
    }

    private val serverSettings by lazy { com.kostadinosk.pulsemesh.service.servers.ServerSettings(appContext).also { it.guard() } }

    /** The user wants no traffic to the PulseMesh server at all. The stored address stays for when that changes. */
    val isPulseMeshServerOff: Boolean get() = serverSettings.isPulseMeshServerOff

    /**
     * Active user-configured blind relay URL.
     * ZERO silent default operator: returns empty string unless the user explicitly configures
     * a relay in Settings or imports one via QR/link.
     */
    var usernameRelayUrl: String
        get() {
            if (isPulseMeshServerOff) return ""
            val stored = prefs.getString("username_relay_url", "")?.trim()?.trimEnd('/') ?: ""
            return if (stored.isEmpty() || isDefaultRelayUrl(stored)) stored else LEGACY_CLOUDFLARE_RELAY_URL
        }
        set(value) {
            // v2.3.0: there is one relay. Anything else a caller passes (an old backup, a pasted URL)
            // becomes the default relay; an empty value still means "relay off".
            val clean = value.trim().trimEnd('/')
            val effective = if (clean.isEmpty() || isDefaultRelayUrl(clean)) clean else LEGACY_CLOUDFLARE_RELAY_URL
            prefs.edit().putString("username_relay_url", effective).apply()
            if (effective.isNotEmpty() && relayServerList.none { it.url.equals(effective, ignoreCase = true) }) {
                addRelayServer(RelayEndpointConfig(url = effective))
            }
        }

    /** True once the user has been told that their custom relay was replaced by the default one. */
    var customRelayRemovedNoticePending: Boolean
        get() = prefs.getBoolean("custom_relay_removed_notice_v230", false)
        set(value) = prefs.edit().putBoolean("custom_relay_removed_notice_v230", value).apply()

    /** Host of the custom relay that was replaced, for the notice. Empty when none. */
    var removedCustomRelayHost: String
        get() = prefs.getString("removed_custom_relay_host_v230", "") ?: ""
        set(value) = prefs.edit().putString("removed_custom_relay_host_v230", value).apply()

    /**
     * v2.3.0 migration: self-hosted relays are no longer supported. An install that had saved a
     * different relay is moved to the default one once, and told. Nothing else is touched.
     * Returns true when a custom relay was replaced.
     */
    fun removeCustomRelaysIfPresent(): Boolean {
        if (prefs.getBoolean("custom_relay_removed_v230", false)) return false
        prefs.edit().putBoolean("custom_relay_removed_v230", true).apply()
        val storedActive = prefs.getString("username_relay_url", "")?.trim()?.trimEnd('/').orEmpty()
        val rawList = prefs.getString("relay_server_list_json", "")?.trim().orEmpty()
        val customInList = rawList.isNotEmpty() && runCatching {
            val arr = org.json.JSONArray(rawList)
            (0 until arr.length()).any { i ->
                val u = arr.optJSONObject(i)?.optString("url", "")?.trim()?.trimEnd('/').orEmpty()
                u.isNotEmpty() && !isDefaultRelayUrl(u)
            }
        }.getOrDefault(false)
        val customActive = storedActive.isNotEmpty() && !isDefaultRelayUrl(storedActive)
        if (!customActive && !customInList) return false
        val hadActiveRelay = storedActive.isNotEmpty()
        removedCustomRelayHost = if (customActive) extractRelayHost(storedActive) else ""
        prefs.edit().remove("relay_server_list_json").apply()
        if (hadActiveRelay) {
            // They were using some relay: keep them online through the default one.
            prefs.edit().putString("username_relay_url", LEGACY_CLOUDFLARE_RELAY_URL).apply()
            relayServerList = listOf(RelayEndpointConfig(url = LEGACY_CLOUDFLARE_RELAY_URL, label = "PulseMesh Relay (blind)"))
            prefs.edit().putString("username_relay_url", LEGACY_CLOUDFLARE_RELAY_URL).apply()
        }
        customRelayRemovedNoticePending = true
        return true
    }

    /** True until the user has seen the first-run notice that Hybrid Internet Mode is on by default. */
    var hybridDefaultNoticePending: Boolean
        get() = prefs.getBoolean("hybrid_default_notice_v226", false)
        set(value) = prefs.edit().putBoolean("hybrid_default_notice_v226", value).apply()

    /**
     * v2.2.6: fresh installs start in Hybrid Internet Mode with the PulseMesh community blind relay
     * already configured. It runs once, and never touches an install that already has a profile, a
     * username, a stored internet choice or any relay, so nobody's earlier choice is changed.
     * The user is told on first run and can switch to off-grid only with one tap.
     * Returns true when the defaults were applied.
     */
    fun applyHybridDefaultsForFreshInstall(): Boolean {
        if (prefs.getBoolean("hybrid_default_applied_v226", false)) return false
        prefs.edit().putBoolean("hybrid_default_applied_v226", true).apply()
        val fresh = !isFirstLaunchCompleted &&
            claimedUsername.isBlank() &&
            !prefs.contains("is_internet_enabled") &&
            usernameRelayUrl.isEmpty() &&
            relayServerList.isEmpty()
        if (!fresh) return false
        // 2.3.2: new installs share an approximate location (about 1 km grid) by default; existing
        // installs keep whatever they chose. Exact sharing stays opt-in.
        if (!prefs.contains("location_share_mode")) locationShareMode = LocationShareMode.COARSE
        addRelayServer(RelayEndpointConfig(url = LEGACY_CLOUDFLARE_RELAY_URL, label = "PulseMesh Community Relay (blind)"))
        usernameRelayUrl = LEGACY_CLOUDFLARE_RELAY_URL
        isInternetEnabled = true
        isPureOffGrid = false
        internetGatewayBridgeEnabled = true
        hybridDefaultNoticePending = true
        return true
    }

    var legacyRelayMigrationNoticePending: Boolean
        get() = prefs.getBoolean("legacy_relay_migration_notice_v222", false)
        set(value) = prefs.edit().putBoolean("legacy_relay_migration_notice_v222", value).apply()

    /**
     * One-time upgrade migration for 2.1.x users who relied on the implicit Cloudflare relay
     * (had a claimed @username or completed first launch with Hybrid Internet enabled, and never
     * saved an explicit username_relay_url). Fresh installs are never touched.
     */
    fun migrateLegacyCloudflareRelayIfNeeded(): Boolean {
        if (prefs.getBoolean("legacy_relay_migrated_v222", false)) return false
        val hasExplicitRelay = usernameRelayUrl.isNotEmpty() || relayServerList.isNotEmpty()
        val looksLikeUpgradedUser = claimedUsername.isNotBlank() ||
            (prefs.getBoolean("first_launch_done", false) && isInternetEnabled)
        prefs.edit().putBoolean("legacy_relay_migrated_v222", true).apply()
        if (!hasExplicitRelay && looksLikeUpgradedUser) {
            addRelayServer(
                RelayEndpointConfig(
                    url = LEGACY_CLOUDFLARE_RELAY_URL,
                    label = "Cloudflare Relay (migrated from 2.1.x)"
                )
            )
            usernameRelayUrl = LEGACY_CLOUDFLARE_RELAY_URL
            legacyRelayMigrationNoticePending = true
            return true
        }
        return false
    }

    fun acknowledgeLegacyRelayMigrationNotice() {
        legacyRelayMigrationNoticePending = false
    }

    var relayServerList: List<RelayEndpointConfig>
        get() {
            val raw = prefs.getString("relay_server_list_json", "")?.trim().orEmpty()
            if (raw.isEmpty()) {
                val active = usernameRelayUrl
                return if (active.isNotEmpty()) listOf(RelayEndpointConfig(url = active)) else emptyList()
            }
            return runCatching {
                val arr = org.json.JSONArray(raw)
                val out = ArrayList<RelayEndpointConfig>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val u = obj.optString("url", "").trim().trimEnd('/')
                    if (u.isNotEmpty() && isDefaultRelayUrl(u)) {
                        out.add(
                            RelayEndpointConfig(
                                url = u,
                                certPinSha256 = obj.optString("pin", "").trim().lowercase(),
                                label = obj.optString("label", "").trim()
                            )
                        )
                    }
                }
                out
            }.getOrDefault(emptyList())
        }
        set(value) {
            val arr = org.json.JSONArray()
            for (item in value) {
                val u = item.url.trim().trimEnd('/')
                if (u.isEmpty()) continue
                arr.put(
                    org.json.JSONObject().apply {
                        put("url", u)
                        put("pin", item.certPinSha256.trim().lowercase())
                        put("label", item.label.trim())
                    }
                )
            }
            prefs.edit().putString("relay_server_list_json", arr.toString()).apply()
        }

    fun addRelayServer(config: RelayEndpointConfig) {
        val cleanUrl = config.url.trim().trimEnd('/')
        if (cleanUrl.isEmpty() || !isDefaultRelayUrl(cleanUrl)) return
        val updated = relayServerList.filterNot { it.url.equals(cleanUrl, ignoreCase = true) } +
            config.copy(url = cleanUrl)
        relayServerList = updated
        if (usernameRelayUrl.isEmpty()) {
            prefs.edit().putString("username_relay_url", cleanUrl).apply()
        }
    }

    fun removeRelayServer(url: String) {
        val cleanUrl = url.trim().trimEnd('/')
        val updated = relayServerList.filterNot { it.url.equals(cleanUrl, ignoreCase = true) }
        relayServerList = updated
        if (usernameRelayUrl.equals(cleanUrl, ignoreCase = true)) {
            prefs.edit().putString("username_relay_url", updated.firstOrNull()?.url.orEmpty()).apply()
        }
    }

    fun getRelayCertPinSha256(url: String): String {
        val cleanUrl = url.trim().trimEnd('/')
        return relayServerList.firstOrNull { it.url.equals(cleanUrl, ignoreCase = true) }?.certPinSha256.orEmpty()
    }

    /** Optional custom HTTPS JSON update feed URL for sideloaded builds (empty = default GitHub Releases feed). */
    var customUpdateFeedUrl: String
        get() = prefs.getString("custom_update_feed_url", "")?.trim() ?: ""
        set(value) = prefs.edit().putString("custom_update_feed_url", value.trim()).apply()

    /** Accessibility: disables backdrop blur & glass translucency in favor of solid high-contrast surfaces. */
    var reduceTransparency: Boolean
        get() = prefs.getBoolean("ui_reduce_transparency", false)
        set(value) = prefs.edit().putBoolean("ui_reduce_transparency", value).apply()

    /**
     * Accessibility: explicit Reduce Motion override.
     * Stored as -1 (follow system ANIMATOR_DURATION_SCALE == 0), 0 (off), or 1 (on).
     */
    var reduceMotionOverride: Boolean?
        get() = when (prefs.getInt("ui_reduce_motion_mode", -1)) {
            1 -> true
            0 -> false
            else -> null
        }
        set(value) {
            val encoded = when (value) {
                true -> 1
                false -> 0
                null -> -1
            }
            prefs.edit().putInt("ui_reduce_motion_mode", encoded).apply()
        }

    fun isReduceMotionEffective(context: Context): Boolean {
        return reduceMotionOverride ?: com.kostadinosk.pulsemesh.ui.theme.GlassTokens.isSystemReduceMotionEnabled(context)
    }

    /** Information Architecture: false = Simple mode (default), true = Advanced mode (radios, Radio Lab, DTN, LoRa, acoustic, experimental). */
    var advancedUiMode: Boolean
        get() = prefs.getBoolean("ui_advanced_mode", false)
        set(value) = prefs.edit().putBoolean("ui_advanced_mode", value).apply()

    // PulseMesh Field Preferences: Language (en/el), ICE Medical, Dead-Man's Switch, Geofence, Expedition, Per-Chat Burn TTL
    var appLanguage: String
        get() = prefs.getString("app_language", "en")?.takeIf { it == "el" || it == "en" } ?: "en"
        set(value) = prefs.edit().putString("app_language", if (value == "el") "el" else "en").apply()

    var iceBloodType: String
        get() = prefs.getString("ice_blood_type", "") ?: ""
        set(value) = prefs.edit().putString("ice_blood_type", value.trim().take(16)).apply()

    var iceAllergies: String
        get() = prefs.getString("ice_allergies", "") ?: ""
        set(value) = prefs.edit().putString("ice_allergies", value.trim().take(120)).apply()

    var iceNotes: String
        get() = prefs.getString("ice_notes", "") ?: ""
        set(value) = prefs.edit().putString("ice_notes", value.trim().take(160)).apply()

    var iceEmergencyContact: String
        get() = prefs.getString("ice_emergency_contact", "") ?: ""
        set(value) = prefs.edit().putString("ice_emergency_contact", value.trim().take(80)).apply()

    var deadManSwitchMinutes: Int
        get() = prefs.getInt("dead_man_switch_min", 0)
        set(value) = prefs.edit().putInt("dead_man_switch_min", value.coerceIn(0, 720)).apply()

    var geofenceEnabled: Boolean
        get() = prefs.getBoolean("geofence_enabled", false)
        set(value) = prefs.edit().putBoolean("geofence_enabled", value).apply()

    var geofenceLat: Double
        get() = java.lang.Double.longBitsToDouble(prefs.getLong("geofence_lat_bits", 0L))
        set(value) = prefs.edit().putLong("geofence_lat_bits", java.lang.Double.doubleToRawLongBits(value)).apply()

    var geofenceLng: Double
        get() = java.lang.Double.longBitsToDouble(prefs.getLong("geofence_lng_bits", 0L))
        set(value) = prefs.edit().putLong("geofence_lng_bits", java.lang.Double.doubleToRawLongBits(value)).apply()

    var geofenceRadiusMeters: Int
        get() = prefs.getInt("geofence_radius_m", 500)
        set(value) = prefs.edit().putInt("geofence_radius_m", value.coerceIn(50, 25_000)).apply()

    var expeditionModeEnabled: Boolean
        get() = prefs.getBoolean("expedition_mode_enabled", false)
        set(value) = prefs.edit().putBoolean("expedition_mode_enabled", value).apply()

    var expeditionAutoBelow20: Boolean
        get() = prefs.getBoolean("expedition_auto_below_20", true)
        set(value) = prefs.edit().putBoolean("expedition_auto_below_20", value).apply()

    var quickStatusVoiceEnabled: Boolean
        get() = prefs.getBoolean("quick_status_voice_enabled", true)
        set(value) = prefs.edit().putBoolean("quick_status_voice_enabled", value).apply()

    fun getPerThreadBurnTtlMap(): Map<String, Int> {
        val raw = prefs.getString("per_thread_burn_ttl_json", null) ?: return emptyMap()
        val out = LinkedHashMap<String, Int>()
        runCatching {
            val obj = org.json.JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                out[k] = obj.optInt(k, 0)
            }
        }
        return out
    }

    fun setPerThreadBurnTtl(threadId: String, ttlSeconds: Int) {
        val map = getPerThreadBurnTtlMap().toMutableMap()
        if (ttlSeconds < 0) map.remove(threadId) else map[threadId] = ttlSeconds
        val obj = org.json.JSONObject()
        for ((k, v) in map) obj.put(k, v)
        prefs.edit().putString("per_thread_burn_ttl_json", obj.toString()).apply()
    }

    var accountAuthToken: String
        get() {
            val wrapped = prefs.getString("ks_auth_token_v15", null)
            if (!wrapped.isNullOrBlank()) {
                val plain = KeystoreMasterKeyManager.unwrapString(appContext, wrapped)
                if (!plain.isNullOrBlank()) return plain
            }
            val legacy = prefs.getString("account_auth_token", "") ?: ""
            if (legacy.isNotBlank()) {
                val rewrapped = KeystoreMasterKeyManager.wrapString(appContext, legacy)
                prefs.edit().putString("ks_auth_token_v15", rewrapped).remove("account_auth_token").apply()
                return legacy
            }
            return ""
        }
        set(value) {
            val clean = value.trim()
            val wrapped = if (clean.isNotEmpty()) KeystoreMasterKeyManager.wrapString(appContext, clean) else ""
            prefs.edit().putString("ks_auth_token_v15", wrapped).remove("account_auth_token").apply()
        }

    var appLockTimeout: AppLockTimeout
        get() = AppLockTimeout.fromName(prefs.getString("app_lock_timeout", AppLockTimeout.OFF.name))
        set(value) = prefs.edit().putString("app_lock_timeout", value.name).apply()

    var appLockPinHash: String
        get() = prefs.getString("app_lock_pin_hash", "") ?: ""
        set(value) = prefs.edit().putString("app_lock_pin_hash", value.trim()).apply()

    var appLockPinSaltHex: String
        get() = prefs.getString("app_lock_pin_salt_hex", "") ?: ""
        set(value) = prefs.edit().putString("app_lock_pin_salt_hex", value.trim()).apply()

    var isBiometricUnlockEnabled: Boolean
        get() = prefs.getBoolean("biometric_unlock_enabled", false)
        set(value) = prefs.edit().putBoolean("biometric_unlock_enabled", value).apply()

    var batteryPowerProfile: com.kostadinosk.pulsemesh.model.BatteryPowerProfile
        get() = com.kostadinosk.pulsemesh.model.BatteryPowerProfile.fromName(
            prefs.getString("battery_power_profile", com.kostadinosk.pulsemesh.model.BatteryPowerProfile.BALANCED.name)
        )
        set(value) = prefs.edit().putString("battery_power_profile", value.name).apply()

    var showTacticalHud: Boolean
        get() = prefs.getBoolean("show_tactical_hud", false)
        set(value) {
            prefs.edit()
                .putBoolean("show_tactical_hud", value)
                .putBoolean("is_simple_mode", !value)
                .apply()
        }

    var isHideLockedPreviewsEnabled: Boolean
        get() = prefs.getBoolean("hide_locked_previews_enabled", true)
        set(value) = prefs.edit().putBoolean("hide_locked_previews_enabled", value).apply()

    var lastUsernameInboxCursor: Long
        get() = prefs.getLong("last_username_inbox_cursor", 0L)
        set(value) = prefs.edit().putLong("last_username_inbox_cursor", value).apply()

    var lastUsernameClaimRefreshAt: Long
        get() = prefs.getLong("last_username_claim_refresh_at", 0L)
        set(value) = prefs.edit().putLong("last_username_claim_refresh_at", value).apply()

    var lastAccountBackupSyncAt: Long
        get() = prefs.getLong("last_account_backup_sync_at", 0L)
        set(value) = prefs.edit().putLong("last_account_backup_sync_at", value).apply()

    private var claimsCacheRaw: String? = null
    private var claimsCache: List<com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord> = emptyList()

    /** Parsed once per stored value: this was re-parsed for every person when the chat list was built. */
    @Synchronized
    fun getAllKnownUsernameClaims(): List<com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord> {
        val raw = prefs.getString("known_username_claims_json", null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        if (raw == claimsCacheRaw) return claimsCache
        val list = mutableListOf<com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord>()
        runCatching {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord.fromJson(obj)?.let { list.add(it) }
            }
        }
        claimsCacheRaw = raw
        claimsCache = list
        return list
    }

    fun getUsernameClaim(username: String): com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord? {
        val norm = TacticalE2eeManager.normalizeUsername(username)
        if (norm.isBlank()) return null
        return getAllKnownUsernameClaims().firstOrNull { it.username == norm }
    }

    fun findUsernameClaimByNodeId(nodeId: String): com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord? {
        val hex = PeerKeyPolicy.idHex(nodeId)
        val key = getPeerPublicKey(nodeId)
        return getAllKnownUsernameClaims().firstOrNull {
            val claimHex = PeerKeyPolicy.idHex(it.nodeId)
            val claimKey = it.publicKeyBase64.trim()
            // Many IDs end the same, so a short ID on either side counts only with the same key.
            if (claimHex == hex) key == null || claimKey.isEmpty() || claimKey == key
            else PeerKeyPolicy.sameId(claimHex, hex) && key != null && claimKey == key
        }
    }

    /**
     * Saves who a username belongs to. The claim's key goes through [offerPeerPublicKey], and a claim whose key
     * was refused is not saved. Returns whether it was saved.
     */
    fun saveUsernameClaim(record: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord): Boolean {
        val norm = TacticalE2eeManager.normalizeUsername(record.username)
        if (norm.length < 3) return false
        val claims = getAllKnownUsernameClaims()
        val kept = keepingVault(claims.firstOrNull { it.username == norm }, record.copy(username = norm)) ?: return false
        val key = record.publicKeyBase64.trim()
        val isOwn = norm == TacticalE2eeManager.normalizeUsername(claimedUsername) || key == ecPublicKey ||
            PeerKeyPolicy.idHex(record.nodeId) == PeerKeyPolicy.idHex(nodeId)
        if (!isOwn && hasBlockedName(record)) return false
        if (key.isNotEmpty() && !isOwn) {
            // An old claim sent again must not bring an old key back.
            val isLatest = claims.none { it.username == norm && it.claimedAt > record.claimedAt }
            val decision = offerPeerPublicKey(
                nodeId = record.nodeId,
                offeredKeyBase64 = key,
                proven = isLatest && TacticalE2eeManager.verifyUsernameClaimSignature(record)
            )
            if (decision == PeerKeyPolicy.Decision.REJECT || decision == PeerKeyPolicy.Decision.HOLD_PENDING) return false
        }
        if (!isOwn && key.isNotEmpty()) noteNameMoved(claims.firstOrNull { it.username == norm }, record)
        val updated = withoutOldest(claims.filterNot { it.username == norm } + kept)
        val arr = org.json.JSONArray()
        for (item in updated) {
            arr.put(item.toJson())
        }
        prefs.edit().putString("known_username_claims_json", arr.toString()).apply()
        if (norm == claimedUsername) noteLocalAccount()
        return true
    }

    /**
     * A saved vault is never dropped. A record without one (the public record of the relay, a claim passed on) keeps
     * the saved one if it is for the same key. For another key nothing is changed (null).
     */
    private fun keepingVault(
        saved: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord?,
        record: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
    ): com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord? {
        if (saved == null || (saved.pinVault.isBlank() && saved.recoveryVault.isBlank())) return record
        if (record.pinVault.isNotBlank() || record.recoveryVault.isNotBlank()) return record
        val key = record.publicKeyBase64.trim()
        if (key.isNotEmpty() && key != saved.publicKeyBase64.trim()) return null
        return record.copy(
            publicKeyBase64 = saved.publicKeyBase64,
            saltHex = saved.saltHex,
            pinVault = saved.pinVault,
            recoveryVault = saved.recoveryVault,
            pinHash = saved.pinHash,
            recoveryHash = saved.recoveryHash,
            authVerifierHash = saved.authVerifierHash,
            unlockVerifierHash = saved.unlockVerifierHash,
            recoveryVerifierHash = saved.recoveryVerifierHash,
            signatureBase64 = record.signatureBase64.ifBlank { saved.signatureBase64 }
        )
    }

    /**
     * Keeps [MAX_CLAIMS]. The claim of a verified contact is never dropped: without it, a later takeover of their
     * name would raise no notice. The last one, which is new, stays too.
     */
    private fun withoutOldest(
        claims: List<com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord>
    ): List<com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord> {
        var over = claims.size - MAX_CLAIMS
        if (over <= 0) return claims
        // The accounts of this phone's user, logged in now or before.
        val own = localAccounts().keys + TacticalE2eeManager.normalizeUsername(claimedUsername)
        return claims.filterIndexed { i, claim ->
            val isKept = over <= 0 || i == claims.lastIndex || claim.username in own ||
                (claim.publicKeyBase64.trim() == getPeerPublicKey(claim.nodeId) && isPeerExplicitlyVerified(claim.nodeId))
            if (!isKept) over--
            isKept
        }
    }

    /**
     * A @username now means another key under another ID. Both chats say so. If the old holder was verified, nothing
     * is sent to either until the user checks, unless the user verified the new one already.
     */
    private fun noteNameMoved(before: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord?, now: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord) {
        val oldKey = before?.publicKeyBase64?.trim().orEmpty()
        if (before == null || oldKey.isEmpty() || oldKey == now.publicKeyBase64.trim()) return
        if (PeerKeyPolicy.idHex(before.nodeId) == PeerKeyPolicy.idHex(now.nodeId)) return
        // The old key itself said where the contact went.
        if (wasReplacedBy(before.nodeId, now.nodeId)) return
        val isNewChecked = isPeerExplicitlyVerified(now.nodeId)
        val isOldVerified = isPeerExplicitlyVerified(before.nodeId)
        val wasPaused = nameState(before.nodeId) == MOVED_FROM_VERIFIED
        val state = if ((isOldVerified || wasPaused) && !isNewChecked) MOVED_FROM_VERIFIED else "moved"
        // A name that only passed through the old holder is still the one of those before.
        val passed = nameSources(before.nodeId)
        val old = PeerKeyPolicy.idHex(before.nodeId)
        val sources = if (isOldVerified || passed.isEmpty()) passed + old else passed
        // A name that comes back to a checked contact says nothing about this one: only a check ends its pause.
        saveNameState(before.nodeId, if (wasPaused) MOVED_FROM_VERIFIED else state, passed)
        if (!isNewChecked) addNameMove(now.nodeId, state, sources - PeerKeyPolicy.idHex(now.nodeId))
    }

    private fun hasBlockedName(claim: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord): Boolean =
        com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.isBlockedFakeCallsign(claim.username) ||
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.isBlockedFakeCallsign(claim.displayName)

    /**
     * Automatic migration & on-demand purge removing any legacy bot username claims
     * and bot-named mesh groups left over from earlier builds without touching real user chats or account data.
     * Keys stay: anyone can send a claim with a blocked name for the ID of a real contact.
     */
    fun purgeLegacyBotRecords(): Int {
        var removed = 0
        val allClaims = getAllKnownUsernameClaims()
        val cleanClaims = allClaims.filterNot { hasBlockedName(it) }
        if (cleanClaims.size < allClaims.size) {
            removed += (allClaims.size - cleanClaims.size)
            val arr = org.json.JSONArray()
            cleanClaims.forEach { arr.put(it.toJson()) }
            prefs.edit().putString("known_username_claims_json", arr.toString()).apply()
        }

        val allGroups = loadMeshGroups()
        val cleanGroups = allGroups.filterNot { grp ->
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.isBlockedFakeCallsign(grp.groupName)
        }
        if (cleanGroups.size < allGroups.size) {
            removed += (allGroups.size - cleanGroups.size)
            saveMeshGroups(cleanGroups)
        }
        return removed
    }

    // =========================================================================
    // PULSEMESH v1.1 TACTICAL UPGRADES PERSISTENCE
    // =========================================================================

    var isBackgroundRelayServiceEnabled: Boolean
        get() = prefs.getBoolean("background_relay_service_enabled", true)
        set(value) = prefs.edit().putBoolean("background_relay_service_enabled", value).apply()

    var isVolumeButtonPttEnabled: Boolean
        get() = prefs.getBoolean("volume_button_ptt_enabled", true)
        set(value) = prefs.edit().putBoolean("volume_button_ptt_enabled", value).apply()

    var isRadioVoxBridgeEnabled: Boolean
        get() = prefs.getBoolean("radio_vox_bridge_enabled", false)
        set(value) = prefs.edit().putBoolean("radio_vox_bridge_enabled", value).apply()

    var isDeadReckoningEnabled: Boolean
        get() = prefs.getBoolean("dead_reckoning_enabled", false)
        set(value) = prefs.edit().putBoolean("dead_reckoning_enabled", value).apply()

    /** The one external map the user added by web address, or null. Applied to TileSourceRegistry at startup. */
    fun loadCustomMapSource(): com.kostadinosk.pulsemesh.map.CustomHttpTileSource? {
        val url = prefs.getString("custom_map_url", "").orEmpty()
        if (url.isBlank()) return null
        val kind = runCatching { com.kostadinosk.pulsemesh.map.CustomMapKind.valueOf(prefs.getString("custom_map_kind", "XYZ").orEmpty()) }
            .getOrDefault(com.kostadinosk.pulsemesh.map.CustomMapKind.XYZ)
        return com.kostadinosk.pulsemesh.map.CustomHttpTileSource(
            name = prefs.getString("custom_map_name", "").orEmpty().ifBlank { "External map" },
            urlTemplate = url,
            attribution = prefs.getString("custom_map_attribution", "").orEmpty(),
            allowsBulkDownload = prefs.getBoolean("custom_map_bulk", false),
            termsAccepted = prefs.getBoolean("custom_map_terms", false),
            kind = kind
        )
    }

    fun saveCustomMapSource(src: com.kostadinosk.pulsemesh.map.CustomHttpTileSource?) {
        val e = prefs.edit()
        if (src == null) {
            e.remove("custom_map_url").remove("custom_map_kind").remove("custom_map_name")
                .remove("custom_map_attribution").remove("custom_map_bulk").remove("custom_map_terms")
        } else {
            e.putString("custom_map_url", src.urlTemplate.trim()).putString("custom_map_kind", src.kind.name)
                .putString("custom_map_name", src.name).putString("custom_map_attribution", src.attribution)
                .putBoolean("custom_map_bulk", src.allowsBulkDownload).putBoolean("custom_map_terms", src.termsAccepted)
        }
        e.apply()
    }

    /** Whether the recorded trail is drawn on the map. Recording and sharing are separate switches. */
    /** The three-step getting-started card on the chat list; set once the person closes it. */
    var firstRunGuideDismissed: Boolean
        get() = prefs.getBoolean("first_run_guide_dismissed", false)
        set(value) = prefs.edit().putBoolean("first_run_guide_dismissed", value).apply()

    var showMapTrail: Boolean
        get() = prefs.getBoolean("show_map_trail", true)
        set(value) = prefs.edit().putBoolean("show_map_trail", value).apply()

    var isBreadcrumbRecording: Boolean
        get() = prefs.getBoolean("breadcrumb_recording_enabled", true)
        set(value) = prefs.edit().putBoolean("breadcrumb_recording_enabled", value).apply()

    var messageBurnTtlSeconds: Int
        get() = prefs.getInt("message_burn_ttl_seconds", 0)
        set(value) = prefs.edit().putInt("message_burn_ttl_seconds", value.coerceAtLeast(0)).apply()

    /** The duress PIN was compared with the app lock PIN and differs. 2.4.9 saved PINs without comparing them. */
    var isDuressPinDistinct: Boolean
        get() = prefs.getBoolean("duress_pin_distinct", false)
        set(value) = prefs.edit().putBoolean("duress_pin_distinct", value).apply()

    var isDuressPinRemovedNoticePending: Boolean
        get() = prefs.getBoolean("duress_pin_removed_notice", false)
        set(value) = prefs.edit().putBoolean("duress_pin_removed_notice", value).apply()

    var duressPinHash: String
        get() = prefs.getString("duress_pin_hash", "") ?: ""
        set(value) = prefs.edit().putString("duress_pin_hash", value.trim()).apply()

    fun loadBreadcrumbs(): List<com.kostadinosk.pulsemesh.model.BreadcrumbPoint> {
        val raw = prefs.getString("breadcrumbs_json", null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        val list = mutableListOf<com.kostadinosk.pulsemesh.model.BreadcrumbPoint>()
        runCatching {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val lat = obj.optDouble("lat", Double.NaN)
                val lon = obj.optDouble("lon", Double.NaN)
                if (!lat.isNaN() && !lon.isNaN()) {
                    list.add(
                        com.kostadinosk.pulsemesh.model.BreadcrumbPoint(
                            lat = lat,
                            lon = lon,
                            altM = obj.optDouble("altM", 0.0),
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis())
                        )
                    )
                }
            }
        }
        return list.takeLast(500)
    }

    fun saveBreadcrumbs(points: List<com.kostadinosk.pulsemesh.model.BreadcrumbPoint>) {
        val capped = points.takeLast(500)
        val arr = org.json.JSONArray()
        for (pt in capped) {
            arr.put(
                org.json.JSONObject().apply {
                    put("lat", pt.lat)
                    put("lon", pt.lon)
                    put("altM", pt.altM)
                    put("timestamp", pt.timestamp)
                }
            )
        }
        prefs.edit().putString("breadcrumbs_json", arr.toString()).apply()
    }

    fun deleteAccountInformation(targetUsername: String = ""): Boolean {
        val normTarget = TacticalE2eeManager.normalizeUsername(targetUsername)
        val normActive = TacticalE2eeManager.normalizeUsername(claimedUsername)
        val isDeletingActive = normTarget.isBlank() || normTarget == normActive

        // Filter out any cached known claims matching the target username
        val filteredClaims = getAllKnownUsernameClaims().filterNot { claim ->
            val cNorm = TacticalE2eeManager.normalizeUsername(claim.username)
            (normTarget.isNotBlank() && cNorm == normTarget) ||
                (isDeletingActive && normActive.isNotBlank() && cNorm == normActive)
        }
        val arr = org.json.JSONArray()
        for (item in filteredClaims) arr.put(item.toJson())

        val editor = prefs.edit()
            .putString("known_username_claims_json", arr.toString())

        if (isDeletingActive) {
            val kp = TacticalE2eeManager.generateKeyPair()
            val newId = TacticalE2eeManager.derive64BitNodeId(kp.publicKeyBase64)
            val wrappedPriv = KeystoreMasterKeyManager.wrapString(appContext, kp.privateKeyBase64)
            editor
                .remove("claimed_username")
                .remove("account_salt_hex")
                .remove(PENDING_KEY)
                .remove(PENDING_CLAIM)
                .remove(PREVIOUS_KEYS)
                .remove(UNSAVED_RECOVERY)
                .remove("inbox_held_from")
                .remove("account_pin_hash")
                .remove("account_recovery_key")
                .remove("account_recovery_hash")
                .remove("pending_username_hold")
                .remove("is_username_on_hold")
                .remove("account_auth_token")
                .remove("ks_auth_token_v15")
                .remove("x25519_priv")
                .remove("x25519_pub")
                .remove("x25519_fp")
                .remove("ks_ec_spk_active_v3")
                .remove("ks_ec_spk_hist_v3")
                .remove("pending_dtn_packets_json")
                .remove("pending_message_changes")
                .remove("held_message_changes")
                .remove("reaction_times")
                .remove("breadcrumbs_json")
                .putString("node_id", newId)
                .putString("callsign", "User-" + newId.takeLast(4))
                .putString("ec_p256_pub", kp.publicKeyBase64)
                .putString("ks_ec_priv_v15", wrappedPriv)
                .putString("ec_p256_fp", kp.fingerprint)
        }
        if (isDeletingActive) removeGroupData(editor)
        editor.apply()
        forgetLocalAccount(normTarget.ifBlank { normActive })
        if (isDeletingActive) {
            runCatching { rotateSignedPreKey() }
        }
        return isDeletingActive
    }

    /** Waits until everything that was set is on disk. */
    fun flush(): Boolean = prefs.edit().commit()

    /** Everything goes except how the app looks and locks: a list of what to keep cannot miss a new secret. */
    fun wipeSensitiveVaultForDuress() {
        val kp = TacticalE2eeManager.generateKeyPair()
        val newId = TacticalE2eeManager.derive64BitNodeId(kp.publicKeyBase64)
        val wrappedPriv = KeystoreMasterKeyManager.wrapString(appContext, kp.privateKeyBase64)
        val edit = prefs.edit()
        prefs.all.keys.filterNot { isKeptOnDuress(it) }.forEach { edit.remove(it) }
        edit
            .putString("node_id", newId)
            .putString("callsign", "User-" + newId.takeLast(4))
            .putString("ec_p256_pub", kp.publicKeyBase64)
            .putString("ks_ec_priv_v15", wrappedPriv)
            .putString("ec_p256_fp", kp.fingerprint)
            // At once: a process that dies right after must not come back with the old data.
            .commit()
        runCatching { rotateSignedPreKey() }
    }

    private fun isKeptOnDuress(key: String): Boolean =
        key.startsWith("app_lock_") || key.startsWith("ui_") || key.startsWith("theme_") ||
            key.startsWith("compat_mode_") || key.startsWith("legacy_") || key.startsWith("hybrid_default_") ||
            key in KEPT_ON_DURESS

    init {
        // Ensure real EC P-256 (secp256r1) keypair is initialized & Keystore-wrapped
        if (!TacticalE2eeManager.isValidEcPublicKeyBase64(ecPublicKey) ||
            !TacticalE2eeManager.isValidEcPrivateKeyBase64(ecPrivateKey)
        ) {
            val keyPair = TacticalE2eeManager.generateKeyPair()
            ecPublicKey = keyPair.publicKeyBase64
            ecPrivateKey = keyPair.privateKeyBase64
            fingerprint = keyPair.fingerprint
        }

        // Ensure Keystore migration triggers even if keypair already existed in legacy plaintext prefs
        val currentPriv = ecPrivateKey
        if (currentPriv.isNotBlank() && prefs.contains("x25519_priv")) {
            ecPrivateKey = currentPriv
        }
        val currentPub = ecPublicKey
        if (currentPub.isNotBlank() && prefs.contains("x25519_pub")) {
            ecPublicKey = currentPub
        }
        val currentFp = fingerprint
        if (currentFp.isNotBlank() && prefs.contains("x25519_fp")) {
            fingerprint = currentFp
        }
        val currentTok = accountAuthToken
        if (currentTok.isNotBlank() && prefs.contains("account_auth_token")) {
            accountAuthToken = currentTok
        }

        // Ensure rotating P-256 signed prekey (PMDR3) is initialized
        runCatching { getActiveSignedPreKey() }

        // Initialize or upgrade local node ID to collision-resistant 64-bit key-derived ID if unset/default/16-bit
        val storedId = prefs.getString("node_id", null)?.trim().orEmpty()
        val hexPart = storedId.uppercase().removePrefix("0X")
        if (storedId.isBlank() || storedId == "0x4F2A" || (hexPart.length <= 4 && TacticalE2eeManager.isValidEcPublicKeyBase64(ecPublicKey))) {
            val derivedId = TacticalE2eeManager.derive64BitNodeId(ecPublicKey)
            prefs.edit().putString("node_id", derivedId).apply()
        } else {
            // Repair phones whose ID drifted away from their key (older Rotate Keys / Regenerate Node ID).
            reconcileNodeIdWithKey()
        }
        noteLocalAccount()
    }
}

private val KEPT_ON_DURESS = setOf(
    "app_language", "app_theme", "is_simple_mode", "first_launch_done", "first_run_guide_dismissed",
    "biometric_unlock_enabled", "duress_pin_hash", "duress_pin_distinct", "is_internet_enabled", "pure_off_grid", "username_relay_url",
    "relay_server_list_json", "location_privacy_v218_prompt_acked", "vault_passphrase_v3_upgraded",
    "app_wide_channel_key_applied_v1", "local_accounts_filled"
)
private const val PREVIOUS_KEYS = "ks_previous_keys_v1"
private const val MAX_PREVIOUS_KEYS = 3
private const val INBOX_HOLD_MS = 31L * 24 * 60 * 60 * 1000 // the relay drops messages after 30 days
private const val UNSAVED_RECOVERY = "ks_unsaved_recovery_v1"
private const val PENDING_KEY = "ks_pending_key_v1"
private const val PENDING_CLAIM = "ks_pending_claim_v1"
private const val LOCAL_ACCOUNTS = "local_accounts_v1"
private const val LOCAL_ACCOUNTS_FILLED = "local_accounts_filled"

