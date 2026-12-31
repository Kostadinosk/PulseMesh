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
import com.kostadinosk.pulsemesh.viewmodel.setNewPassphraseHere
import com.kostadinosk.pulsemesh.viewmodel.resetForgottenPassphrase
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
    /** As the released relay: an update stores neither the node ID nor the salt. */
    @Volatile private var isOldRelay = false
    /** The vault endpoint answers 500. */
    @Volatile private var isVaultDown = false
    /** The public record answers 500; everything else works. */
    @Volatile private var isRecordDown = false
    @Volatile private var onPut: () -> Unit = {}
    private val inbox = Collections.synchronizedList(mutableListOf<Pair<Long, String>>())
    private val acked = Collections.synchronizedList(mutableListOf<Long>())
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
        var token = ""
        var proof = ""
        while (true) {
            val header = line().ifEmpty { break }
            if (header.startsWith("X-PulseMesh-Auth:", ignoreCase = true)) token = header.substringAfter(":").trim()
            if (header.startsWith("X-PulseMesh-Unlock-Proof:", ignoreCase = true)) proof = header.substringAfter(":").trim()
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
        // Only the account's token may change or read what is private.
        val hasToken = token.isNotEmpty() && record != null &&
            TacticalE2eeManager.hashAuthToken(token) == record.optString("authVerifierHash")
        fun refused() = "{}".also { code = 401 }
        val reply: String? = when {
            path == "/v1/users/claim" -> "{\"ok\":true}".also { users[JSONObject(body).getString("username")] = JSONObject(body) }
            path.startsWith("/v1/inbox/") -> {
                if (method == "POST" && path.endsWith("/ack")) {
                    val upTo = JSONObject(body).getLong("upToId")
                    acked += upTo
                    inbox.removeAll { it.first <= upTo }
                    "{}"
                } else if (method == "GET") {
                    val after = path.substringAfter("after=", "0").toLong()
                    JSONObject().put("messages", JSONArray(inbox.filter { it.first > after }.map {
                        JSONObject().put("id", it.first).put("envelope", it.second)
                    })).toString()
                } else "{}"
            }
            !path.startsWith("/v1/users/") -> null
            parts.size == 1 && method == "GET" && isRecordDown -> "{}".also { code = 500 }
            parts.size == 1 && method == "GET" -> record?.let { JSONObject(it.toString()).apply {
                listOf("pinVault", "recoveryVault", "saltHex", "authVerifierHash", "unlockVerifierHash", "recoveryVerifierHash")
                    .forEach { f -> remove(f) }
            }.toString() }
            parts.size == 1 && method == "PUT" && record != null -> {
                val sent = JSONObject(body)
                if (!hasToken) refused()
                else if (sent.optString("nodeId").isBlank() || sent.optString("sig").isBlank()) {
                    code = 400
                    "{\"error\":\"${if (isOldRelay) "Invalid claim signature" else "Missing nodeId"}\"}"
                } else {
                    puts += sent
                    onPut()
                    if (putCode == 200 || putStored) sent.keys().forEach {
                        if (!isOldRelay || (it != "nodeId" && it != "saltHex")) record.put(it, sent.get(it))
                    }
                    code = putCode
                    "{}"
                }
            }
            parts.getOrNull(1) == "vault" -> record?.let {
                val hashes = listOf(it.optString("unlockVerifierHash"), it.optString("recoveryVerifierHash")).filter(String::isNotBlank)
                val isProven = proof.isNotEmpty() && TacticalE2eeManager.hashVaultUnlockProof(proof) in hashes
                if (isVaultDown) "{}".also { code = 500 } else if (hasToken || isProven) it.toString() else refused()
            }
            parts.getOrNull(1) == "challenge" -> "{\"nonce\":\"n1\"}"
            parts.getOrNull(1) == "backup" -> if (hasToken || method == "GET") "{}" else refused()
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

    private fun MeshViewModel.enter(
        name: String = "ann", isLogin: Boolean = false, secret: String = passphrase, recoveryKey: String = ""
    ): MeshViewModel {
        toggleInternetEnabled(true)
        setUsernameRelayUrl(DevicePreferences.testRelayUrl!!)
        var result: Pair<Boolean, String>? = null
        claimOrRecoverUsername(name, pin = secret, recoveryKeyInput = recoveryKey, isRecoveryMode = isLogin) { ok, msg -> result = ok to msg }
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

    private fun MeshViewModel.changePassword(next: String) = password(passphrase, next)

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

    /** What one phone holds. Two phones are two of these, swapped in and out of the same preferences. */
    private fun snapshot(): Map<String, Any?> = HashMap(saved().all)

    private fun restore(phone: Map<String, Any?>): MeshViewModel {
        val edit = saved().edit().clear()
        phone.forEach { (key, value) ->
            @Suppress("UNCHECKED_CAST")
            when (value) {
                is String -> edit.putString(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                is Float -> edit.putFloat(key, value)
                is Set<*> -> edit.putStringSet(key, value as Set<String>)
            }
        }
        edit.commit()
        return newViewModel()
    }

    private fun relayKeyAndVaults() = listOf("publicKeyBase64", "pinVault", "recoveryVault").map { relayRecord().optString(it) }

    private fun MeshViewModel.password(current: String, next: String): Pair<Boolean, String> {
        var result: Pair<Boolean, String>? = null
        changeAccountPassword(current, next) { ok, msg -> result = ok to msg }
        waitFor("answered") { result != null }
        return result!!
    }

    @Test
    fun `a phone with the old key cannot overwrite what another phone rotated`() {
        val a = signedUp()
        val b = snapshot()
        assertEquals(KeyRotationResult.Done, a.await { a.rotateAccountKeys(passphrase) })
        val after = relayKeyAndVaults()
        val old = restore(b)
        old.await { old.reconcileRelayIdentity() }
        assertNotEquals(KeyRotationResult.Done, old.await { old.rotateAccountKeys(passphrase) })
        assertEquals(false, old.password(passphrase, "Better-Horse!9753").first)
        assertEquals(after, relayKeyAndVaults())
        // Signing in again takes the account's key.
        old.enter(isLogin = true)
        assertEquals(after[0], old.prefs.ecPublicKey)
    }

    private fun backupUploads() = log.count { it.startsWith("PUT /v1/users/ann/backup") }

    @Test
    fun `a phone with a replaced key uploads no backup, also after the dialog was closed and after a restart`() {
        val a = signedUp()
        val b = snapshot()
        assertEquals(KeyRotationResult.Done, a.await { a.rotateAccountKeys(passphrase) })
        val old = restore(b)
        old.dismissSignInAgain()
        log.clear()
        assertEquals(false, old.await { old.syncAccountBackupNowInternal() })
        old.dismissSignInAgain()
        assertEquals(false, old.await { old.syncAccountBackupNowInternal() })
        assertEquals(0, backupUploads())
        assertTrue("the stale state is kept", old.prefs.isAccountKeyStale)
        // A restart asks again, before the relay answered.
        isDown = true
        assertTrue(newViewModel().uiState.value.needsSignInAgain)
        // Signing in again takes the account's key, and backups go up again.
        isDown = false
        old.enter(isLogin = true)
        assertEquals(false, old.prefs.isAccountKeyStale)
        assertEquals(true, old.await { old.syncAccountBackupNowInternal() })
    }

    @Test
    fun `no backup is uploaded while the relay key cannot be checked`() {
        val vm = signedUp()
        isRecordDown = true
        assertEquals(false, vm.await { vm.syncAccountBackupNowInternal() })
        assertEquals(0, backupUploads())
        isRecordDown = false
        assertEquals(true, vm.await { vm.syncAccountBackupNowInternal() })
    }

    @Test
    fun `a replacement that the inbox reveals is kept and asks to sign in`() {
        val vm = signedUp()
        relayRecord().put("publicKeyBase64", phone().pk)
        inbox += 1L to sealed(phone().pk)
        vm.poll()
        waitFor("noted") { vm.uiState.value.needsSignInAgain }
        assertTrue(vm.prefs.isAccountKeyStale)
    }

    @Test
    fun `a phone with the old password cannot bring it back`() {
        val a = signedUp()
        val b = snapshot()
        assertTrue(a.password(passphrase, "Better-Horse!9753").first)
        val after = relayKeyAndVaults()
        val old = restore(b)
        assertNotEquals(KeyRotationResult.Done, old.await { old.rotateAccountKeys(passphrase) })
        assertEquals(false, old.password(passphrase, "Third-Horse!8642").first)
        assertEquals(after, relayKeyAndVaults())
    }

    @Test
    fun `messages that wait for the old key arrive and junk does not block the inbox`() {
        val vm = signedUp()
        val kim = phone()
        val oldId = vm.uiState.value.localNodeId
        val inner = dm(vm, kim, "sent before the rotation", id = "waiting1")
        val json = JSONObject().put("id", inner.packetId).put("srcId", inner.srcNodeId).put("srcName", "Kim").put("type", "E2EE_DM")
            .put("payload", inner.payload).put("dstId", oldId).put("pk", kim.pk).toString()
        val envelope = TacticalE2eeManager.encryptUsernameInboxEnvelope(json, vm.prefs.ecPublicKey, "ann")
        val unreadable = TacticalE2eeManager.encryptUsernameInboxEnvelope(json, phone().pk, "ann")
        assertEquals(KeyRotationResult.Done, vm.await { vm.rotateAccountKeys(passphrase) })
        inbox += 1L to envelope
        inbox += 2L to unreadable
        inbox += 3L to envelope
        vm.await { vm.meshNetworkService.pollCustomRelayInboxOnce(DevicePreferences.testRelayUrl!!, "ann") }
        waitFor("delivered") { "sent before the rotation" in vm.allIncomingDms() }
        waitFor("acknowledged") { inbox.isEmpty() }
        assertEquals("junk under the account's own key is dropped", 3L, acked.max())
    }

    private fun sealed(key: String, id: String = "x") =
        TacticalE2eeManager.encryptUsernameInboxEnvelope("{\"id\":\"$id\"}", key, "ann")

    private fun MeshViewModel.poll() = await { meshNetworkService.pollCustomRelayInboxOnce(DevicePreferences.testRelayUrl!!, "ann") }

    @Test
    fun `rows sealed to a key another phone made are held, but not without limit`() {
        val vm = signedUp()
        val other = phone().pk
        relayRecord().put("publicKeyBase64", other)
        inbox += 1L to sealed(vm.prefs.ecPublicKey)
        inbox += 2L to sealed(other)
        inbox += 3L to sealed(vm.prefs.ecPublicKey)
        vm.poll()
        assertEquals(listOf(2L, 3L), inbox.map { it.first })
        val junk = sealed(other)
        (4L..210L).forEach { inbox += it to junk }
        vm.poll()
        assertEquals(emptyList<Long>(), inbox.map { it.first })
    }

    @Test
    fun `with the internet off nothing is held or passed over`() {
        val vm = signedUp()
        inbox += 1L to sealed(vm.prefs.ecPublicKey)
        vm.toggleInternetEnabled(false)
        vm.poll()
        assertEquals(0L, vm.prefs.lastUsernameInboxCursor)
        assertEquals(0L, vm.prefs.inboxHeldFrom)
        assertEquals(listOf(1L), inbox.map { it.first })
    }

    @Test
    fun `after a server error the old password still works`() {
        val vm = signedUp()
        putCode = 500
        assertEquals(false, vm.password(passphrase, "Better-Horse!9753").first)
        putCode = 200
        assertNotNull(opened(passphrase))
        assertTrue(vm.password(passphrase, "Third-Horse!8642").first)
    }

    @Test
    fun `a password change without an answer is read back`() {
        val vm = signedUp()
        putCode = 0
        putStored = true
        val (ok, msg) = vm.password(passphrase, "Better-Horse!9753")
        assertTrue(msg, ok)
        val claim = vm.prefs.getUsernameClaim("ann")!!
        assertNotNull(opened("Better-Horse!9753", claim.pinVault, claim.saltHex))
    }

    @Test
    fun `a password change that cannot be read back is not called unchanged and is finished later`() {
        val vm = signedUp()
        val recordBefore = relayRecord().toString()
        putCode = 0
        putStored = true
        // The record can be read before the change, not after it.
        onPut = { isVaultDown = true }
        val (ok, msg) = vm.password(passphrase, "Better-Horse!9753")
        assertEquals(false, ok)
        assertTrue(msg, "not known" in msg)
        assertNotEquals(recordBefore, relayRecord().toString())
        isVaultDown = false
        vm.await { vm.reconcileRelayIdentity() }
        val claim = vm.prefs.getUsernameClaim("ann")!!
        assertNotNull(opened("Better-Horse!9753", claim.pinVault, claim.saltHex))
    }

    @Test
    fun `a password change finishes a rotation that waits for its answer`() {
        val vm = signedUp()
        putCode = 0
        putStored = true
        assertEquals(KeyRotationResult.Offline, vm.await { vm.rotateAccountKeys(passphrase) })
        val pending = vm.prefs.pendingKeyPair()!!.publicKeyBase64
        putCode = 200
        val (ok, msg) = vm.password(passphrase, "Better-Horse!9753")
        assertTrue(msg, ok)
        assertEquals(pending, vm.prefs.ecPublicKey)
        assertEquals(pending, relayRecord().getString("publicKeyBase64"))
        assertEquals(vm.prefs.ecPrivateKey, opened("Better-Horse!9753")!!.privateKeyBase64)
    }

    @Test
    fun `the released relay is not given a new key or ID`() {
        isOldRelay = true
        val vm = signedUp()
        relayRecord().put("nodeId", "0x1122334455667788")
        val record = relayKeyAndVaults()
        assertNotEquals(KeyRotationResult.Done, vm.await { vm.rotateAccountKeys(passphrase) })
        vm.await { vm.reconcileRelayIdentity() }
        assertEquals(record, relayKeyAndVaults())
        assertNull(vm.prefs.pendingKeyPair())
    }

    @Test
    fun `on the released relay the record still verifies after a password change and a login`() {
        signedUp()
        // As 2.4.9 signed up: the record has the ID made from the name.
        val named = TacticalE2eeManager.deriveNodeIdFromCallsign("ann")
        val claim = UsernameClaimRecord.fromJson(relayRecord())!!.copy(nodeId = named)
        relayRecord().put("nodeId", named).put("sig", TacticalE2eeManager.signUsernameClaim(claim, newViewModel().prefs.ecPrivateKey).signatureBase64)
        isOldRelay = true
        val vm = newViewModel()
        assertTrue(vm.password(passphrase, "Better-Horse!9753").first)
        assertTrue("after the password", signatureVerifies())
        setUp()
        newViewModel().persistentChatManager.wipeAllHistoryForDuress()
        setUp()
        val next = newViewModel()
        next.enter(isLogin = true, secret = "Better-Horse!9753")
        waitFor("published") { puts.size >= 2 }
        assertTrue("after the login", signatureVerifies())
    }

    @Test
    fun `the new Recovery Key is still there after a restart and opens the account on a new phone`() {
        val vm = signedUp()
        assertEquals(KeyRotationResult.Done, vm.await { vm.rotateAccountKeys(passphrase) })
        val recoveryKey = vm.uiState.value.accountRecoveryKey
        assertEquals(recoveryKey, newViewModel().uiState.value.accountRecoveryKey)
        val key = vm.prefs.ecPublicKey
        setUp()
        newViewModel().persistentChatManager.wipeAllHistoryForDuress()
        setUp()
        val next = newViewModel()
        next.enter(isLogin = true, secret = "", recoveryKey = recoveryKey)
        assertEquals(key, next.prefs.ecPublicKey)
    }

    private fun answerOf(ask: ((Boolean, String) -> Unit) -> Unit): Pair<Boolean, String> {
        var result: Pair<Boolean, String>? = null
        ask { ok, msg -> result = ok to msg }
        waitFor("answered") { result != null }
        return result!!
    }

    @Test
    fun `with the Recovery Key a new phone sets a new passphrase and the key stays`() {
        val vm = signedUp()
        val recoveryKey = vm.uiState.value.accountRecoveryKey
        val key = vm.prefs.ecPublicKey
        setUp()
        val next = newViewModel()
        next.toggleInternetEnabled(true)
        next.setUsernameRelayUrl(DevicePreferences.testRelayUrl!!)
        val before = relayKeyAndVaults()
        assertEquals(false, answerOf { next.resetForgottenPassphrase("ann", recoveryKey, "short", it) }.first)
        assertEquals("not logged in with a passphrase that cannot be set", "", next.prefs.claimedUsername)
        assertEquals(false, answerOf { next.resetForgottenPassphrase("ann", TacticalE2eeManager.generateRecoveryKey(), "Better-Horse!9753", it) }.first)
        assertEquals(before, relayKeyAndVaults())
        val (ok, msg) = answerOf { next.resetForgottenPassphrase("ann", recoveryKey, "Better-Horse!9753", it) }
        assertTrue(msg, ok)
        assertEquals(key, next.prefs.ecPublicKey)
        assertNotNull(opened("Better-Horse!9753"))
        assertEquals(null, opened(passphrase))
        assertNotNull(opened(TacticalE2eeManager.normalizeRecoveryKey(recoveryKey), relayRecord().getString("recoveryVault")))
    }

    @Test
    fun `a phone that is logged in sets a new passphrase without the old one and gets a new Recovery Key`() {
        val vm = signedUp()
        val old = vm.uiState.value.accountRecoveryKey
        val (ok, msg) = answerOf { vm.setNewPassphraseHere("Better-Horse!9753", it) }
        assertTrue(msg, ok)
        val fresh = vm.uiState.value.unsavedRecoveryKey
        assertTrue("a new key is shown", fresh.startsWith("PMRK-") && fresh != old)
        val vault = relayRecord().getString("recoveryVault")
        assertNotNull(opened("Better-Horse!9753"))
        assertNotNull(opened(TacticalE2eeManager.normalizeRecoveryKey(fresh), vault))
        assertEquals("the old key ended", null, opened(TacticalE2eeManager.normalizeRecoveryKey(old), vault))
        assertTrue("the relay can check the new key", puts.last().getString("recoveryVerifierHash").isNotBlank())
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
