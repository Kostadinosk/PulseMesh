// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Single switch that keeps unit tests off the real network.
 *
 * Gradle sets the `pulsemesh.blockRealNetwork` system property for every unit test JVM.
 * While it is set, every real UDP, multicast, TCP, HTTP and WebSocket creation in the app
 * throws [RealNetworkBlockedException] (an [IOException], so callers treat it like an
 * offline network). This stops test fixtures such as fake peers and test messages from
 * ever being broadcast onto a LAN where a real phone could receive them.
 *
 * Production builds never set the property, so the guard is a no-op there.
 */
object NetworkGuard {
    const val PROPERTY = "pulsemesh.blockRealNetwork"

    private val blockedCount = AtomicInteger(0)

    val isBlocking: Boolean
        get() = System.getProperty(PROPERTY) == "true"

    /** Number of real-network attempts that were stopped. Used by the guard regression test. */
    val blockedAttempts: Int
        get() = blockedCount.get()

    /** A host the user wants no connection to, see `ServerSettings.isPulseMeshServerOff`. Empty: none. */
    @Volatile
    var refusedHost: String = ""

    class RealNetworkBlockedException(what: String) :
        IOException("Real network blocked in unit tests: $what")

    /** Address servers should bind to: loopback only while tests run, otherwise all interfaces. */
    fun serverBindHost(): String = if (isBlocking) "127.0.0.1" else "0.0.0.0"

    /** Opens an HTTP connection, or throws while tests are running. */
    fun openHttp(url: java.net.URL): java.net.HttpURLConnection {
        requireNonLoopback(url.host)
        return url.openConnection() as java.net.HttpURLConnection
    }

    /** Like [require], but lets loopback hosts through so a test can talk to its own local server. */
    fun requireNonLoopback(host: String) {
        val h = host.trim().trim('[', ']').lowercase()
        if (h == refusedHost && h.isNotEmpty()) throw IOException("The PulseMesh server is switched off in the settings")
        if (h == "localhost" || h == "127.0.0.1" || h == "::1") return
        require("connect $host")
    }

    /** Call right before opening a real socket or connection. Throws while tests are running. */
    fun require(what: String) {
        if (isBlocking) {
            blockedCount.incrementAndGet()
            throw RealNetworkBlockedException(what)
        }
    }
}
