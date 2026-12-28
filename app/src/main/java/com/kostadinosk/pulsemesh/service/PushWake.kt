// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

/** Packets that are news to their recipient. The web app has the same list (web-pwa/src/net/webPush.js). */
private val PUSH_WAKE_TYPES = setOf(
    "CHAT", "E2EE_DM", "GROUP_CHAT", "SOS", "CALL_RING", "CALL_INVITE", "GROUP_CALL_INVITE"
)

/** Added to the inbox post. The relay sends no web push for a receipt or another packet that is not a message. */
internal fun inboxPostQuery(type: String): String = if (type in PUSH_WAKE_TYPES) "" else "?wake=0"
