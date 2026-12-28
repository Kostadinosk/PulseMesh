// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.SafetyNumberUtil
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.model.KeyNotice
import com.kostadinosk.pulsemesh.ui.components.keyNoticeText
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.QrPairingRouter
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.MessageChange
import com.kostadinosk.pulsemesh.viewmodel.acceptChangedPeerKey
import com.kostadinosk.pulsemesh.viewmodel.answerOldChatQuestion
import com.kostadinosk.pulsemesh.viewmodel.safetyNumberOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/** What the user sees when a contact's key changes, and the safety number that settles it. */
@RunWith(RobolectricTestRunner::class)
class KeyChangeNoticeTest : PeerIdentityTestBase() {

    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    /** This app as the phone [p]. */
    private fun vmOf(p: Phone): MeshViewModel {
        setUp()
        DevicePreferences(app).run { ecPublicKey = p.pk; ecPrivateKey = p.keys.privateKeyBase64; nodeId = p.id }
        return newViewModel().also { idle() }.also { assertEquals(p.id, it.uiState.value.localNodeId) }
    }

    private fun thread(p: Phone) = "dm_${p.short}"

    private fun MeshViewModel.noticeOf(p: Phone) =
        uiState.value.run { refreshConversationsList(); idle(); uiState.value }
            .conversations.single { it.threadId == thread(p) }.keyNotice

    private fun MeshViewModel.dms() = getPendingDtnPacketsSnapshot().filter { it.type == "E2EE_DM" }

    private fun MeshViewModel.accept(uiId: String) = acceptChangedPeerKey(uiId, safetyNumberOf(uiId).key.orEmpty()).also { idle() }

    private fun MeshViewModel.entry(thread: String, text: String) =
        persistentChatManager.getPacketsForThread(thread).single { it.content == text }

    // --- The safety number ---

    @Test
    fun `two phones show the same 60 digits and another key gives other digits`() {
        val a = phone()
        val b = phone()
        val onA = vmOf(a).run { receive(announce(b)); safetyNumberOf(b.short).digits }
        val onB = vmOf(b).run { receive(announce(a)); safetyNumberOf(a.short).digits }
        assertEquals(SafetyNumberUtil.compute60DigitSafetyNumber(a.id, a.pk, b.id, b.pk), onA)
        assertEquals(onA, onB)
        val web = browser()
        val vm = vmOf(a)
        vm.receive(announce(web))
        val first = vm.safetyNumberOf(web.short).digits
        val swapped = browser(web.id)
        vm.receive(dm(vm, swapped, "new key"))
        assertNotEquals(first, vm.safetyNumberOf(web.short).digits)
    }

    /** The same vector is in web-pwa/scripts/test-web-pwa.mjs. */
    @Test
    fun `Android and web compute the same digits`() {
        assertEquals(
            "00130 06911 81731 94727 06056 79756 01811 80585 80068 40569 89941 95709",
            SafetyNumberUtil.compute60DigitSafetyNumber(
                "0x1122334455667788", "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEfixedKeyOfAlice==",
                "0x99AABBCCDDEEFF00", "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEfixedKeyOfBob=="
            )
        )
    }

    @Test
    fun `the QR code from one screen verifies on the other phone`() {
        val a = phone()
        val b = phone()
        val view = vmOf(a).run { receive(announce(b)); safetyNumberOf(b.short) }
        val qr = SafetyNumberUtil.buildVerificationQrPayload(a.id, view.peerId, view.digits.orEmpty())
        val vm = vmOf(b)
        vm.receive(announce(a))
        assertFalse(vm.safetyNumberOf(a.short).isVerified)
        assertTrue(vm.handleQrPairingAction(QrPairingRouter.parsePayload(qr)!!).first)
        assertTrue(vm.prefs.isContactVerified(a.short))
    }

    @Test
    fun `a contact nobody checked is not shown as verified`() {
        val b = phone()
        val vm = vmOf(phone())
        vm.receive(announce(b), dm(vm, b, "hello"))
        assertFalse(vm.safetyNumberOf(b.short).isVerified)
        assertFalse(vm.prefs.isContactVerified(b.short))
    }

    @Test
    fun `the key that was shown is the key that gets accepted`() {
        val web = browser()
        val second = browser(web.id)
        val third = browser(web.id)
        val vm = vmOf(phone())
        vm.receive(announce(web))
        assertTrue(vm.accept(web.short))
        vm.receive(announce(second))
        val shown = vm.safetyNumberOf(web.short)
        assertEquals(second.pk, shown.key)
        assertFalse(shown.isVerified)
        vm.receive(announce(third))
        assertFalse(vm.acceptChangedPeerKey(web.short, shown.key!!))
        idle()
        assertEquals(web.pk, vm.prefs.getPeerPublicKey(web.id))
        assertEquals(KeyNotice.PAUSED, vm.noticeOf(web))
        assertTrue(vm.accept(web.short))
        assertEquals(third.pk, vm.prefs.getPeerPublicKey(web.id))
        assertTrue(vm.prefs.isContactVerified(web.short))
    }

    @Test
    fun `without a key there are no digits`() {
        val vm = vmOf(phone())
        vm.oldMessage("dm_0xABCD", "history", incoming = true)
        val view = vm.safetyNumberOf("0xABCD")
        assertNull(view.key)
        assertNull(view.digits)
        assertFalse(vm.acceptChangedPeerKey("0xABCD", ""))
        assertFalse(vm.prefs.isContactVerified("0xABCD"))
    }

    @Test
    fun `nothing is typed or scanned into a chat with an unknown contact`() {
        val vm = vmOf(phone())
        val id = vm.prefs.peerIds.unknownContactId("0xABCD")
        vm.oldMessage("dm_$id", "history", incoming = true)
        vm.sendMessageInThread("dm_$id", "waits for ever")
        idle()
        assertEquals(listOf("history"), vm.contents("dm_$id"))
        assertTrue(vm.uiState.value.dmSecurityErrorBanner.isNotBlank())
        val other = phone()
        val (ok, _) = vm.importInstantJoinQrPayload("pulsemesh://join?id=$id&cs=X&pk=" + java.net.URLEncoder.encode(other.pk, "UTF-8"))
        assertFalse(ok)
        assertNull(vm.prefs.getPeerPublicKey(id))
    }

    // --- The table ---

    @Test
    fun `a verified contact with a new key is paused until the user checks`() {
        val old = browser()
        val new = browser(old.id)
        val vm = vmOf(phone())
        vm.receive(announce(old))
        assertTrue(vm.accept(old.short))
        vm.receive(announce(new))
        assertEquals(KeyNotice.PAUSED, vm.noticeOf(old))
        assertFalse(vm.prefs.isContactVerified(old.short))
        vm.sendMessageInThread(thread(old), "secret")
        idle()
        vm.receive(announce(old), dm(vm, old, "still here"))
        assertTrue(vm.dms().none { opens(vm, old, it) == "secret" || opens(vm, new, it) == "secret" })
        assertTrue(vm.getPendingDtnPacketsSnapshot().none { "secret" in it.payload })
        assertEquals("QUEUED", vm.entry(thread(old), "secret").deliveryStatus)
        assertTrue(vm.accept(old.short))
        assertEquals(KeyNotice.NONE, vm.noticeOf(old))
        assertTrue(vm.dms().any { opens(vm, new, it) == "secret" })
    }

    @Test
    fun `a username that moves away from a verified contact is paused`() {
        val bob = phone()
        val other = phone()
        val vm = vmOf(phone())
        vm.receive(announce(bob), claimPacket(bob, "bob", 1_000L))
        assertTrue(vm.accept(bob.short))
        vm.nameMovesTo(other, "bob")
        assertEquals(KeyNotice.PAUSED, vm.noticeOf(other))
        assertEquals(KeyNotice.PAUSED, vm.noticeOf(bob))
        assertFalse(vm.prefs.isContactVerified(bob.short))
        vm.sendMessageInThread(thread(other), "secret")
        idle()
        assertTrue(vm.dms().none { opens(vm, other, it) == "secret" })
        assertEquals("QUEUED", vm.entry(thread(other), "secret").deliveryStatus)
        assertTrue(vm.accept(other.short))
        assertTrue(vm.dms().any { opens(vm, other, it) == "secret" })
    }

    @Test
    fun `an unverified username that moves only warns`() {
        val bob = phone()
        val other = phone()
        val vm = vmOf(phone())
        vm.receive(announce(bob), claimPacket(bob, "bob", 1_000L))
        vm.nameMovesTo(other, "bob")
        assertEquals(KeyNotice.CHANGED, vm.noticeOf(other))
        assertTrue(vm.write(thread(other), "hi").any { opens(vm, other, it) == "hi" })
    }

    @Test
    fun `an unverified contact with a new key only warns and nothing old is sent again`() {
        val old = browser()
        val new = browser(old.id)
        val vm = vmOf(phone())
        vm.receive(announce(old), dm(vm, old, "one"))
        assertTrue(vm.write(thread(old), "for the old key").isNotEmpty())
        vm.receive(dm(vm, new, "two"))
        assertEquals(KeyNotice.CHANGED, vm.noticeOf(old))
        vm.receive(announce(new), packet(new, "KEY_RESYNC", dst = vm.uiState.value.localNodeId))
        assertTrue(vm.dms().none { opens(vm, new, it) == "for the old key" })
        assertTrue(vm.write(thread(old), "after").any { opens(vm, new, it) == "after" })
    }

    @Test
    fun `a key that moves with a proof is a quiet note`() {
        val old = phone()
        val new = phone()
        val vm = vmOf(phone())
        vm.prefs.appLanguage = "el"
        vm.receive(announce(old), dm(vm, old, "one"))
        vm.receive(announce(new), replaced(old, new))
        val notes = vm.persistentChatManager.getPacketsForThread(thread(new)).filter { it.transport == "SYSTEM" }
        assertEquals(1, notes.size)
        assertTrue("Greek", notes.single().content.any { it in 'α'..'ω' })
        assertEquals(KeyNotice.NONE, vm.noticeOf(new))
    }

    @Test
    fun `the notices exist in English and Greek`() {
        for (notice in listOf(KeyNotice.CHANGED, KeyNotice.PAUSED)) {
            val en = keyNoticeText(notice, "en")
            val el = keyNoticeText(notice, "el")
            assertTrue(en.startsWith("Security key changed"))
            assertTrue(el.any { it in 'α'..'ω' })
        }
    }

    // --- Restore, old chats, deferred items ---

    @Test
    fun `restoring keys warns about an unverified one and keeps a verified one`() {
        val kept = browser("0x00C0FFEE1234AAAA")
        val moved = browser("0x00C0FFEE1234BBBB")
        val vm = vmOf(phone())
        vm.receive(announce(kept), announce(moved))
        assertTrue(vm.accept(kept.short))
        vm.prefs.restorePeerPublicKeys(mapOf(kept.id.drop(2) to phone().pk, moved.id.drop(2) to phone().pk))
        assertEquals(kept.pk, vm.prefs.getPeerPublicKey(kept.id))
        assertEquals(KeyNotice.CHANGED, vm.noticeOf(moved))
    }

    @Test
    fun `an old chat without a key is joined only after the user says so`() {
        for (yes in listOf(false, true)) {
            val peer = phone()
            val vm = vmOf(phone())
            vm.oldMessage(thread(peer), "history", incoming = true)
            vm.receive(packet(peer, "HEARTBEAT", srcId = peer.short, pk = ""))
            val (ok, _) = vm.importInstantJoinQrPayload(
                "pulsemesh://join?id=${peer.id}&cs=Alpha&pk=" + java.net.URLEncoder.encode(peer.pk, "UTF-8") + "&ws=s3cret"
            )
            idle()
            assertTrue(ok)
            val question = vm.uiState.value.oldChatQuestion
            assertNotNull(question)
            assertFalse("history" in vm.contents("dm_${peer.id}"))
            vm.answerOldChatQuestion(yes)
            idle()
            assertNull(vm.uiState.value.oldChatQuestion)
            assertEquals(yes, vm.prefs.peerIds.resolve(peer.short) == peer.id)
            assertTrue("history" in vm.contents(thread(peer)))
            assertEquals(yes, vm.write(thread(peer), "hi").any { opens(vm, peer, it) == "hi" })
        }
    }

    @Test
    fun `a notification does not keep the text of an edited or unsent message`() {
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val peer = phone()
        val vm = vmOf(phone())
        vm.receive(announce(peer))
        val first = dm(vm, peer, "typo")
        vm.receive(first)
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        fun texts() = manager.activeNotifications.map { it.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString() }
        assertTrue("typo" in texts())
        vm.receive(dm(vm, peer, MessageChange("edit", first.packetId, System.currentTimeMillis() + 1, "fixed").encode()))
        assertFalse("typo" in texts())
    }

    @Test
    fun `a first message sent again does not restart the session`() {
        val me = TacticalE2eeManager.generateKeyPair()
        val peer = phone()
        val spk = TacticalE2eeManager.generateSignedPreKey(me.privateKeyBase64, "spk_replay")!!
        val engine = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
        engine.initSessionV3AsInitiator("sender", peer.keys.privateKeyBase64, peer.pk, me.publicKeyBase64, spk.spkId, spk.publicKeyBase64, spk.signatureBase64)
        val first = engine.encrypt("sender", "one".toByteArray())!!
        val second = engine.encrypt("sender", "two".toByteArray())!!
        fun read(payload: String) = engine.decryptV3("me", payload, me.privateKeyBase64, listOf(peer.pk), { spk.privateKeyBase64 to spk.publicKeyBase64 })
            ?.let { String(it) }
        assertEquals("one", read(first))
        assertEquals("two", read(second))
        // The app is closed and opened again.
        val saved = engine.exportSessionStateJson("me")!!
        engine.removeSession("me")
        assertTrue(engine.importSessionStateJson("me", saved))
        assertNull(read(first))
        assertNull(read(second))
        assertEquals(saved, engine.exportSessionStateJson("me"))
    }

    private fun claim(p: Phone, name: String, at: Long) = TacticalE2eeManager.signUsernameClaim(
        UsernameClaimRecord(
            username = name, displayName = name, nodeId = p.id, publicKeyBase64 = p.pk, saltHex = "", claimedAt = at
        ),
        p.keys.privateKeyBase64
    )

    private fun claimPacket(p: Phone, name: String, at: Long) =
        packet(p, "USERNAME_CLAIM", claim(p, name, at).toPublicWireJson().toString())

    /** The relay, which says who a name belongs to, now answers with [p]. */
    private fun MeshViewModel.nameMovesTo(p: Phone, name: String) {
        receive(announce(p))
        assertTrue(prefs.saveUsernameClaim(claim(p, name, 2_000L)))
        refreshConversationsList()
        idle()
    }
}
