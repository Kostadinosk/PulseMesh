// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.viewmodel.ConfirmedCopies
import com.kostadinosk.pulsemesh.viewmodel.OpenedPayload
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ConfirmedCopiesTest {

    @Test
    fun theOldestGoAndThoseWithoutProofPushOutNoOthers() {
        val copies = ConfirmedCopies(max = 2)
        copies.note("private", OpenedPayload.now("dm_x", "payload"))
        repeat(3) { copies.note("public$it", null) }

        assertNotNull(copies["private"])
        assertNull(copies["public0"])
        assertNotNull(copies["public1"])
        assertNotNull(copies["public2"])
    }

    @Test
    fun noProofCanBeMadeForAPublicChannel() {
        assertNull(OpenedPayload.now("channel_primary", "payload"))
        assertNull(OpenedPayload.now("channel_encrypted", "payload"))
    }
}
