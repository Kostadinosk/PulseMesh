// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.viewmodel.buildIncomingContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A call sends many signals at once: other traffic must not make the ICE candidates or the hang-up drop. */
@RunWith(RobolectricTestRunner::class)
class CallSignalFloodTest : PeerIdentityTestBase() {

    @Test
    fun `call signals have their own allowance`() {
        val vm = newViewModel()
        val p = phone()
        vm.receive(announce(p))
        repeat(30) { vm.receive(packet(p, "CHAT", "hello $it")) }
        assertNull("chat stays limited", vm.buildIncomingContext(packet(p, "CHAT", "more")))

        val types = listOf("CALL_RING", "WEBRTC_OFFER") + List(30) { "WEBRTC_ICE" } + "CALL_END"
        val passed = types.count { vm.buildIncomingContext(packet(p, it, "x").signedBy(p)) != null }
        assertEquals(types.size, passed)
    }

    @Test
    fun `call signals are limited too`() {
        val vm = newViewModel()
        val p = phone()
        vm.receive(announce(p))
        repeat(200) { vm.buildIncomingContext(packet(p, "CALL_RINGING", "x").signedBy(p)) }
        assertNull(vm.buildIncomingContext(packet(p, "CALL_END", "x").signedBy(p)))
        assertNotNull("chat is not used up by it", vm.buildIncomingContext(packet(p, "CHAT", "hi")))
    }
}
