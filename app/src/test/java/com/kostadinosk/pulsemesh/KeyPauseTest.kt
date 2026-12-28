// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.SafetyNumberUtil
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.model.CallTexts
import com.kostadinosk.pulsemesh.model.KeyNotice
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.NodeReplacementProof
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.acceptChangedPeerKey
import com.kostadinosk.pulsemesh.viewmodel.safetyNumberOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a paused contact (verified, and the key changed) is not given, and what may end the pause. */
@RunWith(RobolectricTestRunner::class)
class KeyPauseTest : CallTestBase() {

    private val idle = CallSignalingState.IDLE

    private fun claim(p: Phone, name: String, at: Long) = TacticalE2eeManager.signUsernameClaim(
        UsernameClaimRecord(
            username = name, displayName = name, nodeId = p.id, publicKeyBase64 = p.pk, saltHex = "", claimedAt = at
        ),
        p.keys.privateKeyBase64
    )

    private fun MeshViewModel.notice(p: Phone) = prefs.keyNotice(p.id)

    private fun MeshViewModel.verify(p: Phone) {
        assertTrue(acceptChangedPeerKey(p.short, safetyNumberOf(p.short).key.orEmpty()))
        idle()
    }

    /** The relay, which says who a name belongs to, now answers with [p]. */
    private fun MeshViewModel.nameMovesTo(p: Phone, name: String, at: Long = 2_000L) {
        receive(announce(p))
        assertTrue(prefs.saveUsernameClaim(claim(p, name, at)))
        refreshConversationsList()
        idle()
    }

    /** A verified contact whose @bob now means [other]: nothing may be sent to [other]. */
    private fun MeshViewModel.bobMovesTo(other: Phone, bob: Phone = phone()): Phone {
        receive(announce(bob))
        assertTrue(prefs.saveUsernameClaim(claim(bob, "bob", 1_000L)))
        verify(bob)
        nameMovesTo(other, "bob")
        assertEquals(KeyNotice.PAUSED, notice(other))
        return bob
    }

    private fun MeshViewModel.node(p: Phone) = uiState.value.nodes.first { !it.isSelf && it.id.takeLast(4) == p.short.takeLast(4) }

    // --- What ends a pause ---

    @Test
    fun `a proof from another ID does not clear the pause on the ID it names`() {
        val vm = newViewModel()
        val other = phone()
        vm.bobMovesTo(other)
        val thrown = phone()
        vm.receive(announce(thrown), announce(other), replaced(thrown, other))
        assertEquals(KeyNotice.PAUSED, vm.notice(other))
    }

    @Test
    fun `a proof from the ID the name moved from clears the pause`() {
        val vm = newViewModel()
        val other = phone()
        val bob = vm.bobMovesTo(other)
        vm.receive(replaced(bob, other))
        assertEquals(KeyNotice.NONE, vm.notice(other))
    }

    @Test
    fun `a second name that moves to the same ID does not end the pause`() {
        val vm = newViewModel()
        val other = phone()
        vm.bobMovesTo(other)
        val thrown = phone()
        vm.receive(announce(thrown))
        assertTrue(vm.prefs.saveUsernameClaim(claim(thrown, "carol", 1_000L)))
        vm.nameMovesTo(other, "carol")
        assertEquals(KeyNotice.PAUSED, vm.notice(other))
        vm.receive(replaced(thrown, other))
        assertEquals(KeyNotice.PAUSED, vm.notice(other))
    }

    @Test
    fun `a proof silences only the move it proves`() {
        val vm = newViewModel()
        val old = phone()
        val new = phone()
        vm.receive(announce(old))
        assertTrue(vm.prefs.saveUsernameClaim(claim(old, "bob", 1_000L)))
        vm.receive(announce(new), replaced(old, new))
        vm.nameMovesTo(new, "bob")
        assertEquals(KeyNotice.NONE, vm.notice(new))
        // The name goes back, and then to somebody the old key never named.
        vm.nameMovesTo(old, "bob", 3_000L)
        val third = phone()
        vm.nameMovesTo(third, "bob", 4_000L)
        assertEquals(KeyNotice.CHANGED, vm.notice(third))
    }

    @Test
    fun `restoring a backup does not end a pause`() {
        val vm = newViewModel()
        val other = phone()
        vm.bobMovesTo(other)
        vm.prefs.restorePeerPublicKeys(mapOf(other.id.drop(2) to other.pk))
        assertEquals(KeyNotice.PAUSED, vm.notice(other))
    }

    @Test
    fun `restoring a backup does not end a warning`() {
        val vm = newViewModel()
        val bob = phone()
        val other = phone()
        vm.receive(announce(bob))
        assertTrue(vm.prefs.saveUsernameClaim(claim(bob, "bob", 1_000L)))
        vm.nameMovesTo(other, "bob")
        vm.prefs.restorePeerPublicKeys(mapOf(other.id.drop(2) to other.pk))
        assertEquals(KeyNotice.CHANGED, vm.notice(other))
    }

    @Test
    fun `many other names do not push out the claim of a verified contact`() {
        val vm = newViewModel()
        val bob = phone()
        val other = phone()
        vm.receive(announce(bob))
        assertTrue(vm.prefs.saveUsernameClaim(claim(bob, "bob", 1_000L)))
        vm.verify(bob)
        // Claims without a key cost nothing to make.
        repeat(205) {
            vm.prefs.saveUsernameClaim(
                UsernameClaimRecord("filler$it", "filler$it", "0x" + "%016X".format(it + 1L), "", "", claimedAt = 1_500L)
            )
        }
        assertNotNull(vm.prefs.getUsernameClaim("bob"))
        vm.nameMovesTo(other, "bob")
        assertEquals(KeyNotice.PAUSED, vm.notice(other))
    }

    @Test
    fun `an older claim that brings the name back does not end the pause`() {
        val vm = newViewModel()
        val other = phone()
        val bob = vm.bobMovesTo(other)
        vm.sendMessageInThread("dm_${other.short}", "for bob")
        idle()
        // From an old backup, or from a relay that hands out what it likes.
        assertTrue(vm.prefs.saveUsernameClaim(claim(bob, "bob", 1_000L)))
        vm.receive(announce(other))
        assertEquals(KeyNotice.PAUSED, vm.notice(other))
        assertTrue(vm.getPendingDtnPacketsSnapshot().none { it.type == "E2EE_DM" && opens(vm, other, it) == "for bob" })
    }

    @Test
    fun `the new holder of a name stays paused after it moves on with its own proof`() {
        val vm = newViewModel()
        val other = phone()
        vm.bobMovesTo(other)
        val next = phone()
        vm.receive(announce(next), replaced(other, next))
        assertEquals(KeyNotice.PAUSED, vm.notice(next))
        // The name still points here.
        assertEquals(KeyNotice.PAUSED, vm.notice(other))
        assertNull(vm.encryptDmWithRatchetOrEcdh(other.id, other.pk, "secret"))
    }

    @Test
    fun `restoring a backup does not end the pause of a contact without a saved key`() {
        val vm = newViewModel()
        val other = phone()
        val norm = other.id.drop(2)
        saved().edit().putBoolean("peer_key_changed_$norm", true).putString("peer_pending_pubkey_$norm", phone().pk).commit()
        assertEquals(KeyNotice.PAUSED, vm.notice(other))
        vm.prefs.restorePeerPublicKeys(mapOf(norm to other.pk))
        assertEquals(other.pk, vm.prefs.getPeerPublicKey(other.id))
        assertEquals(KeyNotice.PAUSED, vm.notice(other))
    }

    // --- Calls ---

    @Test
    fun `a paused contact is not called`() {
        val vm = newViewModel()
        val other = phone()
        vm.bobMovesTo(other)
        sent.clear()
        vm.startDuplexCall(vm.node(other))
        settle(200)
        assertEquals(idle, vm.phase)
        assertEquals(emptyList<String>(), payloads("CALL_RING"))
        assertEquals(CallTexts.keyChanged("en", "Alpha"), vm.notice)
    }

    @Test
    fun `a ringing call of a contact who became paused is not taken`() {
        val vm = newViewModel()
        val r = vm.contact()
        val bob = phone()
        vm.receive(announce(bob))
        assertTrue(vm.prefs.saveUsernameClaim(claim(bob, "bob", 1_000L)))
        vm.verify(bob)
        vm.receive(r.ring())
        assertEquals(CallSignalingState.RINGING_INCOMING, vm.phase)
        vm.nameMovesTo(r.phone, "bob")
        sent.clear()
        vm.acceptDuplexCall()
        settle(200)
        assertEquals(idle, vm.phase)
        assertEquals(emptyList<String>(), payloads("CALL_ACCEPT"))
        assertEquals(CallTexts.keyChanged("en", "Alpha"), vm.notice)
        assertClosed(vm, "the microphone is closed")
    }

    @Test
    fun `a call that is answered after the contact became paused ends`() {
        val vm = newViewModel()
        val r = vm.contact()
        val bob = phone()
        vm.receive(announce(bob))
        assertTrue(vm.prefs.saveUsernameClaim(claim(bob, "bob", 1_000L)))
        vm.verify(bob)
        vm.startDuplexCall(r.node)
        val answer = r.answer()
        vm.nameMovesTo(r.phone, "bob")
        vm.receive(answer)
        settle(200)
        assertEquals(idle, vm.phase)
        assertEquals(CallTexts.keyChanged("en", "Alpha"), vm.notice)
        assertClosed(vm, "the microphone is closed")
    }

    @Test
    fun `a group call leaves out a paused contact and says so`() {
        val vm = newViewModel()
        val a = phone()
        val b = phone()
        val other = phone()
        vm.receive(announce(a), announce(b))
        vm.bobMovesTo(other)
        sent.clear()
        vm.startSelectiveGroupCall(listOf(vm.node(a), vm.node(other), vm.node(b)))
        settle()
        val invited = sent.mapNotNull(::json).filter { it.optString("type") == "GROUP_CALL_INVITE" }.map { it.optString("dstId") }.toSet()
        assertEquals(setOf(vm.node(a).id, vm.node(b).id), invited)
        assertTrue(vm.notice, "security key" in vm.notice)
        // A call that rings on would time out during a later test.
        vm.endDuplexCall()
        settle(200)
    }

    @Test
    fun `a group call of only paused contacts is not made`() {
        val vm = newViewModel()
        val other = phone()
        val bob = vm.bobMovesTo(other)
        sent.clear()
        vm.startSelectiveGroupCall(listOf(vm.node(bob), vm.node(other)))
        settle(200)
        assertEquals(idle, vm.phase)
        assertTrue(sent.mapNotNull(::json).none { it.optString("type") == "GROUP_CALL_INVITE" || it.optString("type") == "CALL_RING" })
    }

    // --- Other things that are encrypted to a contact ---

    @Test
    fun `the hotspot password is not sent to a paused contact`() {
        val vm = newViewModel()
        val other = phone()
        vm.receive(announce(other))
        assertEquals(1, vm.shareHotspotCredentialsWithPairedPeers("net", "password123", "192.168.49.1", vm.node(other).id))
        vm.bobMovesTo(other)
        assertEquals(0, vm.shareHotspotCredentialsWithPairedPeers("net", "password123", "192.168.49.1", vm.node(other).id))
        assertTrue(vm.notice, "Wi-Fi" in vm.notice && "security key" in vm.notice)
    }

    @Test
    fun `nothing at all is encrypted to a paused contact`() {
        val vm = newViewModel()
        val other = phone()
        vm.bobMovesTo(other)
        assertNull(vm.encryptDmWithRatchetOrEcdh(other.id, other.pk, "secret"))
    }

    // --- The safety number ---

    @Test
    fun `an older web contact with a short ID has digits and a way out of the pause`() {
        val old = browser("0xBEEF")
        val new = browser("0xBEEF")
        val vm = newViewModel()
        vm.receive(announce(old))
        vm.verify(old)
        vm.receive(announce(new))
        assertEquals(KeyNotice.PAUSED, vm.notice(old))
        val view = vm.safetyNumberOf("0xBEEF")
        assertEquals(new.pk, view.key)
        assertEquals(
            SafetyNumberUtil.compute60DigitSafetyNumber(vm.uiState.value.localNodeId, vm.prefs.ecPublicKey, "0xBEEF", new.pk),
            view.digits
        )
        assertTrue(vm.acceptChangedPeerKey("0xBEEF", new.pk))
        idle()
        assertEquals(KeyNotice.NONE, vm.notice(old))
    }

    @Test
    fun `the screen knows that the digits are for a new key`() {
        val vm = newViewModel()
        val old = browser()
        val new = browser(old.id)
        vm.receive(announce(old))
        assertFalse(vm.safetyNumberOf(old.short).isNewKey)
        vm.verify(old)
        assertFalse(vm.safetyNumberOf(old.short).isNewKey)
        vm.receive(announce(new))
        assertTrue(vm.safetyNumberOf(old.short).isNewKey)
    }
}
