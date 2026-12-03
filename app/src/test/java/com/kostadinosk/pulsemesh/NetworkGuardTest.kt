// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.util.NetworkGuard
import java.io.File
import java.io.IOException
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Regression guard for the "phantom bots" incident: unit-test fixtures (fake peers, test messages)
 * were broadcast on a real LAN over UDP 45888 and a nearby phone showed them as live people.
 * No unit test may ever open a real socket or HTTP connection.
 */
class NetworkGuardTest {
    @Test fun gradleTurnsTheGuardOnForUnitTests() {
        assertTrue("build.gradle.kts must set ${NetworkGuard.PROPERTY}=true for unit tests", NetworkGuard.isBlocking)
    }

    @Test fun requireThrowsAndCounts() {
        val before = NetworkGuard.blockedAttempts
        try {
            NetworkGuard.require("udp-listener")
            fail("expected the guard to block")
        } catch (e: NetworkGuard.RealNetworkBlockedException) {
            assertTrue(e is IOException)
        }
        assertEquals(before + 1, NetworkGuard.blockedAttempts)
    }

    @Test fun httpIsBlockedBeforeAnyConnectionIsMade() {
        try {
            NetworkGuard.openHttp(URL("https://example.invalid/x"))
            fail("expected the guard to block")
        } catch (_: NetworkGuard.RealNetworkBlockedException) {
        }
    }

    @Test fun loopbackIsAllowedSoTestsCanTalkToTheirOwnMockServer() {
        NetworkGuard.requireNonLoopback("127.0.0.1")
        NetworkGuard.requireNonLoopback("localhost")
        try {
            NetworkGuard.requireNonLoopback("192.168.191.50")
            fail("a LAN address must stay blocked")
        } catch (_: NetworkGuard.RealNetworkBlockedException) {
        }
    }

    @Test fun serversBindLoopbackOnlyUnderTests() {
        assertEquals("127.0.0.1", NetworkGuard.serverBindHost())
    }

    /**
     * Every real socket or HTTP creation in app code must sit right after a guard call, so a new
     * call site cannot silently reopen the leak.
     */
    @Test fun everyRealNetworkCallSiteIsGuarded() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).firstOrNull { it.isDirectory }
            ?: fail("main sources not found").let { return }
        val patterns = listOf("DatagramSocket(", "MulticastSocket(", " ServerSocket()", " Socket()", "openConnection()", "socketFactory.createSocket()")
        val guards = listOf("NetworkGuard", "isRobolectric()")
        val unguarded = ArrayList<String>()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "NetworkGuard.kt" }.forEach { f ->
            val lines = f.readLines()
            lines.forEachIndexed { i, raw ->
                val line = raw.trim()
                if (line.startsWith("//") || line.startsWith("*") || line.startsWith("import ")) return@forEachIndexed
                if (patterns.none { raw.contains(it) }) return@forEachIndexed
                val window = lines.subList(maxOf(0, i - 8), i + 1).joinToString("\n")
                if (guards.none { window.contains(it) }) unguarded += "${f.name}:${i + 1}: ${line.take(100)}"
            }
        }
        assertTrue("Unguarded real-network call sites:\n" + unguarded.joinToString("\n"), unguarded.isEmpty())
        assertFalse(unguarded.isNotEmpty())
    }
}
