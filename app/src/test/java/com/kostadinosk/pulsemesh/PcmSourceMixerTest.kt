// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.voice.PcmSourceMixer
import org.junit.Assert.*
import org.junit.Test

class PcmSourceMixerTest {
    private fun tone(v: Short, n: Int = 800) = ShortArray(n) { v }

    @Test fun singleSpeakerIsNotQueued() {
        val m = PcmSourceMixer()
        assertFalse(m.offer("a", tone(1000), 0))
        assertFalse(m.offer("a", tone(1000), 100))
        assertFalse(m.isMixing(100))
        assertNull(m.drain(800, 100))
    }

    @Test fun twoSpeakersAreSummedAndScaled() {
        val m = PcmSourceMixer()
        assertFalse(m.offer("a", tone(1000), 0))
        assertTrue(m.offer("b", tone(1000), 50))
        assertTrue(m.offer("a", tone(1000), 100))
        assertTrue(m.isMixing(100))
        val out = m.drain(800, 100)!!
        assertEquals(800, out.size)
        // (1000 + 1000) / sqrt(2) = 1414
        assertEquals(1414.0, out[0].toDouble(), 2.0)
    }

    @Test fun loudMixNeverWraps() {
        val m = PcmSourceMixer()
        m.offer("a", tone(32000), 0); m.offer("b", tone(32000), 10); m.offer("c", tone(32000), 20)
        m.offer("a", tone(32000), 30)
        val out = m.drain(800, 40)!!
        assertTrue(out.all { it.toInt() in 0..32767 })
    }

    @Test fun backToSingleSpeakerAfterOthersStop() {
        val m = PcmSourceMixer()
        m.offer("a", tone(500), 0); m.offer("b", tone(500), 10); m.offer("a", tone(500), 20)
        while (m.drain(800, 30) != null) { /* empty it */ }
        assertFalse(m.offer("a", tone(500), 2000))
    }
}
