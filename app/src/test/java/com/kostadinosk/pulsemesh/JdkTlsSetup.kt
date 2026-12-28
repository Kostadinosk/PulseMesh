// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import java.security.Security
import javax.net.ssl.SSLContext
import org.robolectric.pluginapi.TestEnvironmentLifecyclePlugin

/**
 * Robolectric runs this before each test (META-INF/services). It builds the JDK's list of TLS curves once, with
 * Conscrypt set aside: with it first, the JDK asks it for binary curves, gets an error it does not expect, and the
 * class stays broken for the rest of the JVM. Which test came first then decided whether later ones failed.
 */
class JdkTlsSetup : TestEnvironmentLifecyclePlugin {
    override fun onSetupApplicationState() {
        if (done) return
        val at = Security.getProviders().indexOfFirst { it.name == "Conscrypt" }
        val conscrypt = Security.getProviders().getOrNull(at)
        if (conscrypt != null) Security.removeProvider(conscrypt.name)
        try {
            val tls = SSLContext.getInstance("TLS", "SunJSSE").apply { init(null, null, null) }
            tls.serverSocketFactory.createServerSocket().close()
            done = true
        } finally {
            if (conscrypt != null) Security.insertProviderAt(conscrypt, at + 1)
        }
    }

    private companion object {
        var done = false
    }
}
