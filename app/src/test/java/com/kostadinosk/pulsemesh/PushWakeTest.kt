// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.service.inboxPostQuery
import org.junit.Assert.assertEquals
import org.junit.Test

class PushWakeTest {
    @Test
    fun onlyWhatSomeoneWroteAnSosOrARingWakesAClosedBrowser() {
        for (type in listOf("CHAT", "E2EE_DM", "GROUP_CHAT", "SOS", "CALL_RING", "CALL_INVITE", "GROUP_CALL_INVITE")) {
            assertEquals(type, "", inboxPostQuery(type))
        }
        for (type in listOf("CHAT_ACK", "CHAT_READ", "MSG_CHANGE", "KEY_REQ", "KEY_ANNOUNCE", "CALL_END", "HEARTBEAT")) {
            assertEquals(type, "?wake=0", inboxPostQuery(type))
        }
    }
}
