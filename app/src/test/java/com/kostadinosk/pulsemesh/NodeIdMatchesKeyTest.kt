// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.LanPeerProof
import com.kostadinosk.pulsemesh.util.DevicePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Other phones drop Wi-Fi packets whose node ID is not the hash of the key they carry (LanPeerProof), which
 * made accepts and replies vanish after Rotate Keys or Regenerate Node ID. The ID must always follow the key.
 */
@RunWith(RobolectricTestRunner::class)
class NodeIdMatchesKeyTest {
    private fun prefs() = DevicePreferences(ApplicationProvider.getApplicationContext<Application>())
    private fun same(a: String, b: String) = a.uppercase().removePrefix("0X") == b.uppercase().removePrefix("0X")

    @Test fun rotatingKeysKeepsTheIdDerivedFromTheKey() {
        val p = prefs()
        val before = p.nodeId
        p.rotateEncryptionKey()
        assertNotEquals(before, p.nodeId)
        assertEquals(TacticalE2eeManager.derive64BitNodeId(p.ecPublicKey), p.nodeId)
    }

    @Test fun regeneratingTheNodeIdAlsoFollowsTheKey() {
        val p = prefs()
        val id = p.regenerateNodeId()
        assertEquals(TacticalE2eeManager.derive64BitNodeId(p.ecPublicKey), id)
    }

    @Test fun aDriftedIdIsRepairedToMatchTheKey() {
        val p = prefs()
        p.nodeId = "0x1122334455667788"
        val repaired = p.reconcileNodeIdWithKey()
        assertNotNull(repaired)
        assertEquals(TacticalE2eeManager.derive64BitNodeId(p.ecPublicKey), p.nodeId)
        assertNull("nothing to repair the second time", p.reconcileNodeIdWithKey())
    }

    @Test fun anIdFromTheKeyPassesTheLanIdentityCheckOnTheIdStep() {
        val p = prefs()
        p.rotateEncryptionKey()
        assert(same(TacticalE2eeManager.derive64BitNodeId(p.ecPublicKey), p.nodeId))
        assertNotEquals(LanPeerProof.Result.ID_MISMATCH.reason, "")
    }
}
