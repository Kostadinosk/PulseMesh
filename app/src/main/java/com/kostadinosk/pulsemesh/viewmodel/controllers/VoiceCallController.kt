// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel.controllers

import com.kostadinosk.pulsemesh.model.CallPrivacy
import com.kostadinosk.pulsemesh.model.ConferencePeerStatus
import com.kostadinosk.pulsemesh.model.UnifiedCallState
import com.kostadinosk.pulsemesh.service.DuplexCallState
import com.kostadinosk.pulsemesh.service.MeshFloodController
import kotlinx.coroutines.Job

/** Holds the running call and its keys, and builds the state that the call screens show. */
class VoiceCallController {
    companion object {
        private const val MAX_FINISHED = 32
        private const val MAX_LIMITED = 256
    }

    @Volatile
    var session: CallSession? = null
        private set

    private val finished = LinkedHashSet<String>()
    private val doneAtMs = object : LinkedHashMap<String, Long>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > MAX_LIMITED
    }

    /** Checks that the call can be heard, or that WebRTC connects. */
    var checkJob: Job? = null

    /** Gets the TURN credentials and then starts WebRTC. Candidates wait in the session until then. */
    var webRtcStart: Job? = null

    /** Signature checks for call signals from people whose key is not known: all of them share this. */
    val strangers = MeshFloodController(maxPacketsPerWindow = 60, windowMs = 10_000L)

    /** Starts [next] and forgets the keys of the call before it. */
    @Synchronized
    fun begin(next: CallSession) {
        clearSession()
        session = next
    }

    @Synchronized
    fun clearSession() {
        checkJob?.cancel()
        checkJob = null
        webRtcStart?.cancel()
        webRtcStart = null
        session?.let {
            it.wipe()
            finished.add(it.callId)
            if (finished.size > MAX_FINISHED) finished.remove(finished.first())
        }
        session = null
    }

    /** True for a call that is over: a ring for it is an old one sent again. */
    @Synchronized
    fun isFinished(callId: String): Boolean = callId in finished

    fun isPrivateCall(): Boolean = session?.isPrivate == true

    fun currentCallId(): String = session?.callId.orEmpty()

    /** True at most once per [everyMs] for the same [what]. */
    @Synchronized
    fun mayDo(what: String, everyMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        val last = doneAtMs[what]
        if (last != null && nowMs - last in 0 until everyMs) return false
        doneAtMs.remove(what)
        doneAtMs[what] = nowMs
        return true
    }

    fun buildUnifiedState(
        duplex: DuplexCallState,
        privacy: CallPrivacy = CallPrivacy.NONE,
        routeLabel: String = if (duplex.isSpeakerphoneOn) "Speaker" else "Earpiece",
        rttMs: Int = 0,
        lossPct: Float = 0f,
        jitterMs: Int = 0,
        codecOverride: String = "",
        waveform: List<Float> = emptyList(),
        conferencePeers: List<ConferencePeerStatus> = emptyList()
    ): UnifiedCallState = UnifiedCallState.fromDuplex(
        duplex = duplex,
        callId = currentCallId(),
        privacy = privacy,
        routeLabel = routeLabel,
        rttMs = rttMs,
        lossPct = lossPct,
        jitterMs = jitterMs,
        codecOverride = codecOverride,
        waveform = waveform,
        conferencePeers = conferencePeers
    )
}
