// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.service.VerifiedTls
import com.kostadinosk.pulsemesh.service.realtimePath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/**
 * Plain JVM test (no Robolectric): a loopback TLS server holds a certificate for
 * `attacker.example` that the client trusts, so only the host name check can reject it.
 */
class RealtimeTlsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: SSLServerSocket
    private lateinit var trusting: SSLSocketFactory
    private val sockets = mutableListOf<Socket>()

    private val acceptAll = HostnameVerifier { _, _ -> true }
    private val rejectAll = HostnameVerifier { _, _ -> false }

    @Before
    fun startServer() {
        // The JDK's own keytool makes the certificate, so no extra library is needed.
        val store = File(tmp.root, "attacker.p12")
        val password = "test-only".toCharArray()
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val process = ProcessBuilder(
            keytool, "-genkeypair", "-alias", "attacker", "-keyalg", "EC", "-groupname", "secp256r1",
            "-validity", "2", "-dname", "CN=attacker.example", "-ext", "SAN=dns:attacker.example",
            "-storetype", "PKCS12", "-keystore", store.path, "-storepass", String(password)
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "keytool failed: $output" }

        val keys = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, password) } }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(keys, password) }
        val serverContext = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        server = serverContext.serverSocketFactory
            .createServerSocket(0, 10, InetAddress.getLoopbackAddress()) as SSLServerSocket

        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("attacker", keys.getCertificate("attacker"))
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(trustStore) }
        trusting = SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }.socketFactory

        thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = runCatching { server.accept() as SSLSocket }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        client.use {
                            it.soTimeout = 5_000
                            it.startHandshake()
                            it.inputStream.read()
                        }
                    }
                }
            }
        }
    }

    @After
    fun stopServer() {
        sockets.forEach { runCatching { it.close() } }
        runCatching { server.close() }
    }

    private fun connect(): Socket = Socket().also {
        sockets.add(it)
        it.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort), 5_000)
        it.soTimeout = 5_000
    }

    @Test
    fun `wrong host fails even when the verifier accepts everything`() {
        val raw = connect()
        assertThrows(SSLException::class.java) {
            VerifiedTls.wrap(raw, "relay.example", server.localPort, trusting, acceptAll)
        }
        assertTrue(raw.isClosed)
    }

    @Test
    fun `right host fails when the verifier rejects it and the socket is closed`() {
        val raw = connect()
        assertThrows(SSLPeerUnverifiedException::class.java) {
            VerifiedTls.wrap(raw, "attacker.example", server.localPort, trusting, rejectAll)
        }
        assertTrue(raw.isClosed)
    }

    @Test
    fun `right host succeeds and the verifier is asked about that host`() {
        var asked: String? = null
        val socket = VerifiedTls.wrap(connect(), "attacker.example", server.localPort, trusting) { host, _ ->
            asked = host
            true
        }
        sockets.add(socket)
        assertTrue(socket.session.isValid)
        assertEquals("attacker.example", asked)
    }

    @Test
    fun `realtime path carries no token`() {
        assertEquals(
            "/v1/realtime/ws?username=alice&room=ch_x",
            realtimePath("", "alice", "ch_x")
        )
    }

    @Test
    fun `realtime path percent-encodes its values and keeps the base path`() {
        assertEquals(
            "/relay/v1/realtime/ws?username=a%26b&room=inbox%3Aalice",
            realtimePath("/relay", "a&b", "inbox:alice")
        )
    }
}
