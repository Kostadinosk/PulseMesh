// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.viewmodel.KeyRotationResult
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.reconcileRelayIdentity
import com.kostadinosk.pulsemesh.viewmodel.restoreAccountSnapshotFromJsonImpl
import com.kostadinosk.pulsemesh.viewmodel.rotateAccountKeys
import kotlinx.coroutines.async
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** A new key reaches the relay, and the phone and the relay agree again after anything that goes wrong. */
@RunWith(RobolectricTestRunner::class)
class AccountKeyRotationTest : PeerIdentityTestBase() {

    private val passphrase = "Correct-Horse!2468"
    private val users = ConcurrentHashMap<String, JSONObject>()
    private val log = Collections.synchronizedList(mutableListOf<String>())
    private val puts = Collections.synchronizedList(mutableListOf<JSONObject>())
    /** 200 stores a PUT; another code refuses it; 0 closes without an answer. [putStored] stores it all the same. */
    @Volatile private var putCode = 200
    @Volatile private var putStored = false
    @Volatile private var isDown = false
    private lateinit var relay: ServerSocket

    @Before
    fun startRelay() {
        relay = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!relay.isClosed) runCatching { relay.accept() }.getOrNull()?.use { s -> runCatching { answer(s) } }
        }
        DevicePreferences.testRelayUrl = "http://127.0.0.1:${relay.localPort}"
        newViewModel().persistentChatManager.wipeAllHistoryForDuress()
        setUp()
    }

    @After
    fun stopRelay() {
        DevicePreferences.testRelayUrl = null
        relay.close()
    }

    private fun answer(s: java.net.Socket) {
        val input = s.getInputStream().buffered()
        fun line() = buildString { while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) append(c.toChar()) } }
        val (method, path) = line().split(" ")
        var length = 0
        while (true) {
            val header = line().ifEmpty { break }
            if (header.startsWith("Content-Length:", ignoreCase = true)) length = header.substringAfter(":").trim().toInt()
        }
        val bytes = ByteArray(length).also { var n = 0; while (n < length) n += input.read(it, n, length - n) }
        if (isDown) return
        val body = bytes.toString(Charsets.UTF_8)
        log += "$method $path"
        val parts = path.substringBefore("?").removePrefix("/v1/users/").split("/")
        val name = parts[0]
        val record = users[name]
        var code = 200
        val reply: String? = when {
            path == "/v1/users/claim" -> "{\"ok\":true}".also { users[JSONObject(body).getString("username")] = JSONObject(body) }
            path.startsWith("/v1/inbox") -> "{\"messages\":[]}"
            !path.startsWith("/v1/users/") -> null
            parts.size == 1 && method == "GET" -> record?.let { JSONObject(it.toString()).apply {
                listOf("pinVault", "recoveryVault", "saltHex", "authVerifierHash", "unlockVerifierHash").forEach { f -> remove(f) }
            }.toString() }
            parts.size == 1 && method == "PUT" && record != null -> {
                val sent = JSONObject(body)
                puts += sent
                if (putCode == 200 || putStored) sent.keys().forEach { record.put(it, sent.get(it)) }
                code = putCode
                "{}"
            }
            parts.getOrNull(1) == "vault" -> record?.toString()
            parts.getOrNull(1) == "challenge" -> "{\"nonce\":\"n1\"}"
            parts.getOrNull(1) == "backup" -> "{}"
            else -> null
        }
        if (code == 0) return
        if (reply == null) code = 404
        val text = (reply ?: "{}").toByteArray()
        s.getOutputStream().run {
            write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${text.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(text)
            flush()
        }
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done() && System.currentTimeMillis() < end) {
            idle()
            Thread.sleep(10)
        }
        assertTrue(what, done())
    }

    private fun <T> MeshViewModel.await(block: suspend () -> T): T {
        val result = viewModelScope.async { block() }
        waitFor("finished") { result.isCompleted }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        return result.getCompleted()
    }

    private fun MeshViewModel.enter(name: String = "ann", isLogin: Boolean = false): MeshViewModel {
        toggleInternetEnabled(true)
        setUsernameRelayUrl(DevicePreferences.testRelayUrl!!)
        var result: Pair<Boolean, String>? = null
        claimOrRecoverUsername(name, pin = passphrase, isRecoveryMode = isLogin) { ok, msg -> result = ok to msg }
        waitFor("signed in") { result != null }
        assertEquals("$name: ${result?.second}", true, result?.first)
        return this
    }

    private fun signedUp(): MeshViewModel = newViewModel().enter().also {
        waitFor("first backup") { log.any { line -> line.startsWith("PUT /v1/users/ann/backup") } }
        log.clear()
        puts.clear()
    }

    private fun relayRecord() = users.getValue("ann")
    private fun idOf(key: String) = TacticalE2eeManager.derive64BitNodeId(key)

    private fun opened(secret: String, vault: String = relayRecord().getString("pinVault"), salt: String = relayRecord().getString("saltHex")) =
        TacticalE2eeManager.decryptAccountVault("ann", salt, secret, vault)

    private fun signatureVerifies() = TacticalE2eeManager.verifyUsernameClaimSignature(UsernameClaimRecord.fromJson(relayRecord())!!)

    @Test
    fun `a new account claims the ID of its key and keeps it`() {
        val vm = signedUp()
        val id = idOf(vm.prefs.ecPublicKey)
        assertEquals(id, relayRecord().getString("nodeId"))
        assertEquals("sends under it at once", id, vm.uiState.value.localNodeId)
        assertEquals(id, newViewModel().uiState.value.localNodeId)
    }

    @Test
    fun `login sends under the ID of the key although the record has one made from the name`() {
        val first = signedUp()
        // As 2.4.9 signed up.
        val named = TacticalE2eeManager.deriveNodeIdFromCallsign("ann")
        val record = TacticalE2eeManager.signUsernameClaim(
            UsernameClaimRecord.fromJson(relayRecord())!!.copy(nodeId = named), first.prefs.ecPrivateKey
        )
        relayRecord().put("nodeId", named).put("sig", record.signatureBase64)
        setUp()
        newViewModel().persistentChatManager.wipeAllHistoryForDuress()
        setUp()
        val vm = newViewModel().enter(isLogin = true)
        val id = idOf(vm.prefs.ecPublicKey)
        assertEquals(id, vm.uiState.value.localNodeId)
        assertEquals(id, vm.prefs.nodeId)
        waitFor("published") { relayRecord().getString("nodeId") == id }
        assertTrue(signatureVerifies())
    }

    @Test
    fun `rotation publishes the new key and then uploads the backup`() {
        val vm = signedUp()
        val old = vm.prefs.ecPublicKey
        assertEquals(KeyRotationResult.Done, vm.await { vm.rotateAccountKeys(passphrase) })
        val key = vm.prefs.ecPublicKey
        assertNotEquals(old, key)
        val sent = puts.first()
        assertEquals(key, sent.getString("publicKeyBase64"))
        assertEquals(idOf(key), sent.getString("nodeId"))
        assertEquals(idOf(key), vm.uiState.value.localNodeId)
        assertEquals(vm.prefs.ecPrivateKey, opened(passphrase)!!.privateKeyBase64)
        val recoveryKey = vm.uiState.value.accountRecoveryKey
        assertEquals(vm.prefs.ecPrivateKey, opened(TacticalE2eeManager.normalizeRecoveryKey(recoveryKey), relayRecord().getString("recoveryVault"))!!.privateKeyBase64)
        assertTrue(signatureVerifies())
        assertNull(vm.prefs.pendingKeyPair())
        assertEquals(vm.prefs.ecPrivateKey, TacticalE2eeManager.decryptAccountVault(
            "ann", vm.prefs.getUsernameClaim("ann")!!.saltHex, passphrase, vm.prefs.getUsernameClaim("ann")!!.pinVault
        )!!.privateKeyBase64)
        waitFor("backup") { log.indexOf("PUT /v1/users/ann/backup") > log.indexOf("PUT /v1/users/ann") }
    }

    @Test
    fun `nothing changes on a wrong passphrase, offline or a refusal`() {
        val vm = signedUp()
        val key = vm.prefs.ecPublicKey
        val id = vm.prefs.nodeId
        fun unchanged() {
            assertEquals(key, vm.prefs.ecPublicKey)
            assertEquals(id, vm.prefs.nodeId)
            assertNull(vm.prefs.pendingKeyPair())
        }
        assertEquals(KeyRotationResult.WrongPassphrase, vm.await { vm.rotateAccountKeys("Wrong-Horse!1357") })
        unchanged()
        isDown = true
        assertEquals(KeyRotationResult.Offline, vm.await { vm.rotateAccountKeys(passphrase) })
        unchanged()
        isDown = false
        putCode = 403
        assertEquals(KeyRotationResult.RelayRefused(403), vm.await { vm.rotateAccountKeys(passphrase) })
        unchanged()
    }

    @Test
    fun `an unknown result keeps the pending key and the next look decides`() {
        for (stored in listOf(true, false)) {
            setUp()
            users.clear()
            log.clear()
            val vm = signedUp()
            val old = vm.prefs.ecPublicKey
            putCode = 0
            putStored = stored
            assertEquals(KeyRotationResult.Offline, vm.await { vm.rotateAccountKeys(passphrase) })
            assertEquals(old, vm.prefs.ecPublicKey)
            val pending = vm.prefs.pendingKeyPair()!!.publicKeyBase64

            isDown = true
            vm.await { vm.reconcileRelayIdentity() }
            assertNotNull("kept while the relay is away", vm.prefs.pendingKeyPair())
            isDown = false
            putCode = 200

            // As after the app was killed.
            val next = newViewModel()
            next.await { next.reconcileRelayIdentity() }
            waitFor("decided") { next.prefs.pendingKeyPair() == null }
            assertEquals("stored=$stored", if (stored) pending else old, next.prefs.ecPublicKey)
            assertEquals(idOf(next.prefs.ecPublicKey), next.prefs.nodeId)
            assertEquals(relayRecord().getString("publicKeyBase64"), next.prefs.ecPublicKey)
        }
    }

    @Test
    fun `an old ID on the relay is corrected without the vaults`() {
        val vm = signedUp()
        relayRecord().put("nodeId", "0x1122334455667788")
        puts.clear()
        vm.await { vm.reconcileRelayIdentity() }
        val sent = puts.single()
        assertEquals(idOf(vm.prefs.ecPublicKey), sent.getString("nodeId"))
        assertTrue(!sent.has("pinVault") && !sent.has("recoveryVault"))
        assertTrue(signatureVerifies())
    }

    @Test
    fun `another key on the relay asks to finish and sends nothing`() {
        val vm = signedUp()
        vm.rotateEncryptionKeys() // as 2.4.9 did
        puts.clear()
        vm.await { vm.reconcileRelayIdentity() }
        assertTrue(vm.uiState.value.needsKeyRotationFinish)
        assertTrue(puts.isEmpty())
        assertEquals(KeyRotationResult.Done, vm.await { vm.rotateAccountKeys(passphrase) })
        assertEquals(vm.prefs.ecPublicKey, relayRecord().getString("publicKeyBase64"))
        assertTrue(!vm.uiState.value.needsKeyRotationFinish)
    }

    @Test
    fun `without a username keys rotate offline`() {
        val vm = newViewModel()
        val old = vm.prefs.ecPublicKey
        assertEquals(KeyRotationResult.Done, vm.await { vm.rotateAccountKeys("") })
        assertNotEquals(old, vm.prefs.ecPublicKey)
    }

    private fun MeshViewModel.changePassword(next: String): Pair<Boolean, String> {
        var result: Pair<Boolean, String>? = null
        changeAccountPassword(passphrase, next) { ok, msg -> result = ok to msg }
        waitFor("answered") { result != null }
        return result!!
    }

    @Test
    fun `a password that the relay refuses is not changed`() {
        val vm = signedUp()
        val vault = vm.prefs.getUsernameClaim("ann")!!.pinVault
        putCode = 500
        val (ok, msg) = vm.changePassword("Better-Horse!9753")
        assertEquals(false, ok)
        assertTrue(msg, "not changed" in msg)
        assertEquals(vault, vm.prefs.getUsernameClaim("ann")!!.pinVault)
    }

    @Test
    fun `a changed password opens the relay's vault and the Recovery Key stays`() {
        val vm = signedUp()
        val recoveryKey = vm.uiState.value.accountRecoveryKey
        val (ok, msg) = vm.changePassword("Better-Horse!9753")
        assertTrue(msg, ok)
        assertTrue("saltHex is sent", puts.single().getString("saltHex").isNotBlank())
        assertNotNull(opened("Better-Horse!9753"))
        assertNotNull(opened(TacticalE2eeManager.normalizeRecoveryKey(recoveryKey), relayRecord().getString("recoveryVault")))
    }

    @Test
    fun `a password change without a saved salt sends the new one`() {
        val vm = signedUp()
        vm.prefs.accountSaltHex = ""
        saved().edit().remove("known_username_claims_json").commit()
        var result: Boolean? = null
        vm.upgradeAccountVaultPassphrase("Better-Horse!9753") { ok, _ -> result = ok }
        waitFor("answered") { result != null }
        assertEquals(true, result)
        assertNotNull(opened("Better-Horse!9753"))
    }

    @Test
    fun `a claim without a vault does not drop the saved one`() {
        val vm = signedUp()
        val mine = vm.prefs.getUsernameClaim("ann")!!
        val public = UsernameClaimRecord.fromJson(mine.toPublicWireJson())!!
        assertTrue(vm.prefs.saveUsernameClaim(public))
        assertEquals(mine.pinVault, vm.prefs.getUsernameClaim("ann")!!.pinVault)
        assertEquals(mine.saltHex, vm.prefs.getUsernameClaim("ann")!!.saltHex)
        val other = browser()
        assertTrue(!vm.prefs.saveUsernameClaim(public.copy(publicKeyBase64 = other.pk, nodeId = other.id)))
        assertEquals(mine.pinVault, vm.prefs.getUsernameClaim("ann")!!.pinVault)
        // Passed on over the mesh, with a vault that someone made up.
        val junk = JSONObject(mine.toPublicWireJson().toString()).put("pinVault", "PV3:x").put("saltHex", "00")
        vm.receive(packet(other, "USERNAME_CLAIM", junk.toString(), dst = "BROADCAST"))
        assertEquals(mine.pinVault, vm.prefs.getUsernameClaim("ann")!!.pinVault)
    }

    @Test
    fun `claims of others do not push out an account of this phone`() {
        val vm = signedUp()
        vm.prefs.claimedUsername = "" // another account, or none, is in use now
        repeat(230) { i ->
            vm.prefs.saveUsernameClaim(
                UsernameClaimRecord(
                    username = "user$i", displayName = "U", nodeId = "0x%016X".format(i + 1L), publicKeyBase64 = "",
                    saltHex = "", claimedAt = 0L
                )
            )
        }
        assertNotNull(vm.prefs.getUsernameClaim("ann"))
    }

    @Test
    fun `a restore adds the own IDs of the backup to the account`() {
        val vm = signedUp()
        fun entry(id: String, source: String, incoming: Boolean) = JSONObject().put("id", id).put("sourceId", source)
            .put("destId", "0x1111").put("content", "x").put("isIncoming", incoming).put("type", "TEXT")
        val threads = JSONObject().put("dm_0x1111", JSONArray().put(entry("a", "0xAAAABBBBCCCCDDDD", false))
            .put(entry("b", "0x9999888877776666", true)))
        vm.restoreAccountSnapshotFromJsonImpl(JSONObject().put("v", 1).put("threads", threads).toString())
        val ids = vm.prefs.localAccounts().getValue("ann")
        assertTrue("$ids", "AAAABBBBCCCCDDDD" in ids && "9999888877776666" !in ids)
    }

    @Test
    fun `what came through the relay inbox is not posted back`() {
        val vm = signedUp()
        val cm = ApplicationProvider.getApplicationContext<android.app.Application>()
            .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        val kim = phone()
        listOf("kimfriend" to phone(), "otherfriend" to phone()).forEach { (name, friend) ->
            vm.prefs.saveUsernameClaim(
                UsernameClaimRecord(username = name, displayName = name, nodeId = friend.id, publicKeyBase64 = friend.pk, saltHex = "", claimedAt = 0L)
            )
        }
        fun chat(id: String, transport: String, to: String) = packet(kim, "CHAT", "hi", dst = "0x1234123412341234", id = id)
            .copy(sourceTransport = transport, dstUsername = to, ttl = 5)
        vm.receive(chat("in1", "HYBRID USERNAME", "kimfriend"), chat("air1", "BLE 1M", "otherfriend"))
        waitFor("the packet heard on the air is bridged") { log.any { it == "POST /v1/inbox/otherfriend" } }
        Thread.sleep(1_000)
        assertTrue("$log", log.none { it == "POST /v1/inbox/kimfriend" })
    }
}
