// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service.servers

import android.content.Context
import com.kostadinosk.pulsemesh.crypto.KeystoreMasterKeyManager
import com.kostadinosk.pulsemesh.util.NetworkGuard
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What the user chose about independent servers. */
class ServerSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("pulsemesh_servers", Context.MODE_PRIVATE)

    var isEnabled: Boolean
        get() = prefs.getBoolean(ENABLED, ENABLED_BY_DEFAULT)
        set(value) = prefs.edit().putBoolean(ENABLED, value).apply()

    /** The user wants nothing to do with the relay of PulseMesh. */
    var isPulseMeshServerOff: Boolean
        get() = prefs.getBoolean(PULSEMESH_OFF, false)
        set(value) {
            prefs.edit().putBoolean(PULSEMESH_OFF, value).commit()
            guard()
        }

    var servers: List<String>
        get() = prefs.getString(SERVERS, null)?.split('\n')?.filter { it.isNotBlank() } ?: DEFAULT_SERVERS
        set(value) = prefs.edit().putString(SERVERS, value.distinct().take(MAX_SERVERS).joinToString("\n")).apply()

    /** The last line of defence: also code that forgot to ask gets no connection to the relay. */
    fun guard() {
        NetworkGuard.refusedHost = if (isPulseMeshServerOff) PULSEMESH_HOST else ""
    }

    /** All but the wish to have nothing to do with the relay: a wipe must not start a connection the user ruled out. */
    fun wipe() {
        val isOff = isPulseMeshServerOff
        prefs.edit().clear().apply { if (isOff) putBoolean(PULSEMESH_OFF, true) }.commit()
        guard()
    }

    companion object {
        /** THE switch for new installs and for everyone who never touched it. The user of the app decides later. */
        const val ENABLED_BY_DEFAULT = false
        const val MAX_SERVERS = 8

        /** What this many servers have may make room when too much waits. The list should have at least as many. */
        const val WANTED_COPIES = 3

        /**
         * Public Nostr relays that strangers run. UNVERIFIED: nobody has tried them from this app. Three are in the
         * built-in list of BitChat (NostrRelayManager.swift, github.com/permissionlesstech/bitchat), which says they take
         * sealed private messages. relay.damus.io is in the examples of nostr-tools (README, github.com/nbd-wtf/nostr-tools).
         * Being listed says nothing about how private or how reliable they are.
         */
        val DEFAULT_SERVERS = listOf(
            "wss://relay.primal.net", "wss://nostr.bitcoiner.social", "wss://nostr.data.haus", "wss://relay.damus.io"
        )
        const val PULSEMESH_HOST = "pulsemesh-username-relay.pulsemesh.workers.dev"
        private const val ENABLED = "enabled"
        private const val PULSEMESH_OFF = "pulsemesh_server_off"
        private const val SERVERS = "servers"
    }
}

/** What waits, what came and where reading goes on. All of it says who the user talks to, so it is closed with the phone's key. */
internal class ServerStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("pulsemesh_servers_data", Context.MODE_PRIVATE)

    fun read(name: String): JSONObject {
        val text = prefs.getString(name, null)?.let { KeystoreMasterKeyManager.unwrapString(app, it) } ?: return JSONObject()
        return try {
            JSONObject(text)
        } catch (e: JSONException) {
            JSONObject()
        }
    }

    fun write(name: String, value: JSONObject) {
        prefs.edit().putString(name, KeystoreMasterKeyManager.wrapString(app, value.toString())).commit()
    }

    fun wipe() {
        prefs.edit().clear().commit()
    }
}

/** One packet on its way out. It stays until enough servers have it, and a message until its recipient has it. */
internal class OutgoingItem(
    val key: String, val packetId: String, val type: String, val contact: ServerContact, val letter: JSONObject, val sinceMs: Long
) {
    val accepted = LinkedHashSet<String>()
    var acceptedAtMs = 0L

    /** When a server that refused may be asked again. */
    val refusedUntilMs = HashMap<String, Long>()
    var event: NostrEvent? = null
    var eventAtMs = 0L

    fun toJson(): JSONObject = JSONObject().put("key", key).put("id", packetId).put("t", type).put("cid", contact.id)
        .put("ck", contact.key).put("l", letter).put("s", sinceMs).put("ok", JSONArray(accepted.toList())).put("okAt", acceptedAtMs)

    companion object {
        fun parse(json: JSONObject): OutgoingItem? {
            val item = OutgoingItem(
                json.optString("key"), json.optString("id"), json.optString("t"),
                ServerContact(json.optString("cid"), json.optString("ck")), json.optJSONObject("l") ?: return null, json.optLong("s")
            )
            val ok = json.optJSONArray("ok") ?: JSONArray()
            for (i in 0 until ok.length()) item.accepted += ok.optString(i)
            item.acceptedAtMs = json.optLong("okAt")
            return item.takeIf { it.key.isNotBlank() && it.contact.key.isNotBlank() }
        }
    }
}
