// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import javax.net.ssl.SSLContext
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The JDK builds its list of TLS curves once in a JVM. Built under Robolectric's Conscrypt it fails for good, and a
 * TLS listener started later threw in the background and failed an unrelated test. See [JdkTlsSetup].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JdkTlsInTestsTest {
    @Test
    fun `the JDK TLS classes work inside Robolectric`() {
        val tls = SSLContext.getInstance("TLS", "SunJSSE").apply { init(null, null, null) }
        tls.serverSocketFactory.createServerSocket().close()
    }
}
