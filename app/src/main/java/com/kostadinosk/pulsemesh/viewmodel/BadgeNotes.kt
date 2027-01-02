// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/*
 * The badge of a stored message ("[packet ID | source->destination | Hop n | notes]"). Its start holds what the sender
 * chose. The notes that this app relies on stand at its end, behind the writer's note, and are read here only.
 */
package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import java.security.MessageDigest

/** First words of the badges that the app writes for its own kinds of entries. */
private val APP_KINDS = setOf("SOS", "SOS_CLEAR", "WEATHER", "STATUS", "WAYPOINT", "KEY MOVED", "VOICE CALL")

/**
 * The writer's note and what follows it, to the end of the badge. Only what this app writes may follow: a badge that
 * 2.4.9 stored ends in "| Hop n" or in its file note, so nothing that a sender put into it counts.
 */
private val NOTES = Regex(
    """ \| FROM ([^|\[\]]*)((?: \| PAY [0-9a-f]{64})*)((?: \| KEY [^|\[\]]*)?""" +
        """(?: \| (?:LEGACY_NO_FS|NOT ENCRYPTED|(?:E2EE )?(?:FILE|VOICENOTE)(?: [^|\[\]]*)?))*)]$"""
)
private val PAYLOAD_HASH = Regex("""[0-9a-f]{64}""")

/** A value that a sender chooses, as it may stand in a badge: it cannot add a note or end the badge. */
internal fun badgeText(value: String): String = value.filterNot { it == '|' || it == '[' || it == ']' || it.isISOControl() }

/** The same for the value at the start of a badge, which must not pass for one of the app's own kinds. */
internal fun badgeId(value: String): String = badgeText(value).let { if (it.trim() in APP_KINDS) "#$it" else it }

internal fun payloadHash(payload: String): String =
    MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

/** Noted in the badge of a received message: who wrote it. A file has a different ID, and its chat cannot tell. */
internal fun writerNote(identityId: String): String = " | FROM ${badgeText(PeerKeyPolicy.idHex(identityId))}"

/** Noted too: which packet it was, so that a copy of it is known without opening it. */
internal fun packetNote(payload: String): String = " | PAY ${payloadHash(payload)}"

/**
 * [hashes]: of the payloads that were opened for the entry, oldest first. [hashRange]: where they stand.
 * [isMarkedE2ee]: the entry is of a file or voice note that was stored only because it opened.
 */
internal class BadgeNotes(val writer: String, val hashes: List<String>, val hashRange: IntRange, val isMarkedE2ee: Boolean) {
    val wasOpened get() = hashes.isNotEmpty() || isMarkedE2ee
}

/** Null for an entry without notes: an own one, one that 2.4.9 stored, or one that the app wrote itself. */
internal fun badgeNotes(entry: MeshPacket): BadgeNotes? {
    val found = NOTES.find(entry.rawHexBadge) ?: return null
    val pay = found.groups[2]!!
    val hashes = PAYLOAD_HASH.findAll(pay.value).map { it.value }.toList()
    return BadgeNotes(found.groupValues[1], hashes, pay.range, " | E2EE " in found.groupValues[3])
}

/** True for a received message that was stored from a packet. */
internal fun isFromPacket(entry: MeshPacket): Boolean = badgeNotes(entry) != null || "| Hop " in entry.rawHexBadge
