// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.service.TacticalCallService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** What the call state says about a voice message must follow the microphone. */
@RunWith(RobolectricTestRunner::class)
class VoiceMessageCaptureStateTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(Dispatchers.Default + Job())
    private val service = TacticalCallService(context = app, scope = scope)

    @Volatile private var inForeground = true

    @After
    fun tearDown() {
        service.endCall()
        scope.cancel()
    }

    private fun await(what: String, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 8_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "$what: ${service.callState.value}" }
            Thread.sleep(20)
        }
    }

    private fun record() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        service.isCapturePermitted = { inForeground }
        service.enterVoicemailRecordingMode(peerId = "0x9B1C", peerCallsign = "Maria")
    }

    @Test
    fun `leaving the app stops the recording and the state says so`() {
        record()
        assertFalse(service.callState.value.voicemailMicOn)
        await("microphone never opened") { service.callState.value.voicemailMicOn }

        inForeground = false
        service.onAppBackgrounded()
        await("still shown as recording") { !service.callState.value.voicemailMicOn }
        assertTrue(service.callState.value.voicemailCaptureEnded)
        assertTrue(service.callState.value.isRecordingVoicemail)

        inForeground = true
        val length = service.callState.value.durationSeconds
        Thread.sleep(1_300)
        assertFalse(service.callState.value.voicemailMicOn)
        assertEquals("the timer is the length of the recording", length, service.callState.value.durationSeconds)
    }

    @Test
    fun `leaving before the microphone opens records nothing and says so`() {
        record()
        inForeground = false
        service.onAppBackgrounded()
        await("not marked as ended") { service.callState.value.voicemailCaptureEnded }
        assertFalse(service.callState.value.voicemailMicOn)
        assertEquals(0, service.callState.value.voiceFramesSent)
    }
}
