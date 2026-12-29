// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.data.db.MediaBlobStore
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The duress PIN on the lock screen: only it wipes, and it wipes everything that says who used the phone. */
@RunWith(RobolectricTestRunner::class)
class DuressWipeTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val stored get() = app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE)

    @After
    fun stopPhones() = stopTestPhones()

    private fun MeshViewModel.secretCount() = persistentChatManager.getPacketsForThread("dm_0x1111").size

    private fun lockedPhone(lockPin: String = "1357", duress: String? = "9911"): MeshViewModel {
        val vm = testPhone(app)
        vm.persistentChatManager.wipeAllHistoryForDuress()
        assertTrue(vm.setAppLockPin(lockPin))
        if (duress != null) assertTrue(vm.setDuressPin(duress))
        vm.persistentChatManager.savePacket(
            "dm_0x1111",
            MeshPacket(id = "secret", sourceId = "0x1111", destId = vm.prefs.nodeId, sourceCallsign = "Kim",
                type = PacketType.TEXT, content = "secret", hops = 0, rawHexBadge = "[x]", isIncoming = true)
        )
        vm.appLockManager.lockNow()
        assertTrue(vm.appLockManager.isLocked.value)
        return vm
    }

    @Test
    fun `the duress PIN on the lock screen wipes and unlocks`() {
        val vm = lockedPhone()
        val id = vm.prefs.nodeId
        assertTrue(vm.unlockAppWithPin("9911"))
        assertFalse(vm.appLockManager.isLocked.value)
        assertEquals(0, vm.secretCount())
        assertTrue(id != vm.prefs.nodeId)
        // The same PINs still work at the next lock.
        vm.appLockManager.lockNow()
        assertTrue(vm.unlockAppWithPin("1357"))
    }

    @Test
    fun `nothing but the exact duress PIN wipes`() {
        val vm = lockedPhone()
        for (pin in listOf("", " ", "0000", "991", "99110", " 9911", "9911 ")) {
            assertFalse("'$pin'", vm.unlockAppWithPin(pin))
            assertEquals("'$pin'", 1, vm.secretCount())
        }
        assertTrue(vm.unlockAppWithPin("1357"))
        assertEquals(1, vm.secretCount())
    }

    @Test
    fun `without a duress PIN no entry wipes`() {
        val vm = lockedPhone(duress = null)
        assertFalse(vm.unlockAppWithPin("9911"))
        assertFalse(vm.unlockAppWithPin(""))
        assertEquals(1, vm.secretCount())
    }

    @Test
    fun `the duress PIN cannot be set to the app lock PIN, nor the other way round`() {
        val vm = lockedPhone()
        assertFalse(vm.setDuressPin("1357"))
        assertFalse(vm.setAppLockPin("9911"))
        assertTrue(vm.unlockAppWithPin("1357"))
        assertEquals(1, vm.secretCount())
    }

    @Test
    fun `with equal PINs saved earlier the normal unlock wins`() {
        val vm = lockedPhone()
        vm.prefs.duressPinHash = vm.hashDuressPin("1357")
        assertTrue(vm.unlockAppWithPin("1357"))
        assertEquals(1, vm.secretCount())
    }

    @Test
    fun `the wipe leaves no contacts, files, keys or account state`() {
        val vm = lockedPhone()
        val peer = listOf(
            "peer_pubkey_1111", "peer_bind_1111", "peer_proven_1111", "peer_name_moved_1111", "peer_name_from_1111",
            "peer_replaced_to_1111", "peer_claimed_1111", "encrypted_calls_abc", "ice_notes", "mesh_passphrase",
            "deleted_dm_peer_ids_x", "cached_region_name", "decoy_pin_hash"
        )
        stored.edit().apply { peer.forEach { putString(it, "x") } }.commit()
        val blob = MediaBlobStore(app).storeEncryptedBlob(byteArrayOf(1, 2, 3)).first
        val shared = File(app.filesDir, "pulsemesh_shared_files").apply { mkdirs() }.resolve("plan.pdf").apply { writeText("x") }
        val voice = File(app.cacheDir, "pulsemesh_voice_notes").apply { mkdirs() }.resolve("rec.m4a").apply { writeText("x") }
        vm.prefs.unsavedRecoveryKey = "PMRK-SECRET"
        vm._uiState.value = vm._uiState.value.copy(
            unsavedRecoveryKey = "PMRK-SECRET", accountRecoveryKey = "PMRK-SECRET", needsSignInAgain = true,
            needsKeyRotationFinish = true, selectedThreadId = "dm_0x1111", iceNotes = "x", claimedUsername = "ann"
        )

        assertTrue(vm.unlockAppWithPin("9911"))

        assertEquals(emptyList<String>(), peer.filter { stored.contains(it) })
        assertNull(MediaBlobStore(app).readDecryptedBlob(blob))
        assertFalse(shared.exists())
        assertFalse(voice.exists())
        val state = vm.uiState.value
        assertEquals("", state.unsavedRecoveryKey)
        assertEquals("", state.accountRecoveryKey)
        assertEquals("", vm.prefs.unsavedRecoveryKey)
        assertFalse(state.needsSignInAgain)
        assertFalse(state.needsKeyRotationFinish)
        assertNull(state.selectedThreadId)
        assertEquals("", state.iceNotes)
        assertEquals("", state.claimedUsername)
        assertTrue(state.activeThreadPackets.none { it.content == "secret" })
        assertTrue(state.conversations.none { it.threadId == "dm_0x1111" })
    }
}
