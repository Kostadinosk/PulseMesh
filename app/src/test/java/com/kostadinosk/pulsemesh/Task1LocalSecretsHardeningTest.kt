// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.AutoHotspotNegotiator
import com.kostadinosk.pulsemesh.service.LocalSelfSignedTlsFactory
import com.kostadinosk.pulsemesh.service.PulseMeshWebServer
import com.kostadinosk.pulsemesh.service.WebClientRegistration
import com.kostadinosk.pulsemesh.service.WebSubmittedPacket
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.QrPairingAction
import com.kostadinosk.pulsemesh.util.QrPairingRouter
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Verification suite for Task 1 (Stop leaking local secrets):
 * 1) Golden HKDF Wi-Fi Aware & Wi-Fi Direct credential parity with web-pwa (never beacon-derived or hardcoded)
 * 2) Zero cleartext BLE HOTSPOT_AUTO_JOIN broadcasts and zero Wi-Fi P2P DNS-SD TXT credential leaks
 * 3) Authenticated local web portal (`/api/state`, `/api/send`, `/api/register`, `/api/events`, and `/ws`), strict same-origin CORS, server-bound clientNodeId
 * 4) Short-lived <= 30-day Keystore-wrapped leaf TLS cert (no 10-year Root CA, no plain-HTTP .mobileconfig)
 */
@RunWith(RobolectricTestRunner::class)
class Task1LocalSecretsHardeningTest {

    @After
    fun stopPhones() = stopTestPhones()

    @Test
    fun `verify golden HKDF Wi-Fi Aware and Direct derivation matches web-pwa and rejects invalid secrets`() {
        val fixedSecret = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
        assertTrue(TacticalE2eeManager.isValidPairLinkSecret(fixedSecret))
        assertFalse(TacticalE2eeManager.isValidPairLinkSecret("short"))
        assertFalse(TacticalE2eeManager.isValidPairLinkSecret("pulsemesh-nan-v14"))

        // Golden deterministic interop vectors shared byte-for-byte with web-pwa/scripts/test-web-pwa.mjs
        val awarePsk = TacticalE2eeManager.deriveWifiAwarePassphrase(fixedSecret, "SESSION_01")
        assertEquals("nMcUDRl3YfWqf_LRK2-3UlUudV79gG5h", awarePsk)

        val (ssid, pass) = TacticalE2eeManager.deriveWifiDirectGroupCredentials(fixedSecret, "SESSION_01")
        assertEquals("DIRECT-PM-8A7DA1F9", ssid)
        assertEquals("xakWvcWOR5MMHxjU7rpSHti6", pass)

        // Different session salts must yield distinct SSIDs and passphrases
        val (ssid2, pass2) = TacticalE2eeManager.deriveWifiDirectGroupCredentials(fixedSecret, "SESSION_02")
        assertNotEquals(ssid, ssid2)
        assertNotEquals(pass, pass2)

        // Must throw on blank/invalid pair secrets (fail closed, never fall back to static secret)
        var threw = false
        try {
            TacticalE2eeManager.deriveWifiAwarePassphrase("", "SESSION_01")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Blank pair secret must throw IllegalArgumentException", threw)
    }

    @Test
    fun `verify AutoHotspotNegotiator never broadcasts cleartext hotspot credentials or uses hardcoded secrets`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val blePacketsSent = CopyOnWriteArrayList<String>()
        val encryptedShareCalls = CopyOnWriteArrayList<Triple<String, String, String>>()
        val pairSecret = TacticalE2eeManager.generatePairLinkSecretBase64()

        val negotiator = AutoHotspotNegotiator(
            context = app,
            scope = scope,
            localNodeId = { "0x4F2A" },
            onSendBleGattPacket = { blePacketsSent.add(it) },
            onPacketReceived = {},
            localCallsign = { "AlphaOne" }
        ).apply {
            getLocalPairLinkSecret = { pairSecret }
            getPeerLinkSecret = { peerId -> if (peerId == "0x9B1C") pairSecret else null }
            onEncryptedHotspotCredentialsReady = { s, p, ip -> encryptedShareCalls.add(Triple(s, p, ip)) }
        }

        try {
            // 1. Wi-Fi Direct credentials must NOT derive from nodeShort ("4F2A") or contain "pulsemesh4F2A"
            val (ssid, pass) = negotiator.generateSessionWifiDirectCredentials(pairSecret, "SALT_99")
            assertTrue(ssid.startsWith("DIRECT-PM-"))
            assertFalse("SSID must not embed localNodeId", ssid.contains("4F2A", ignoreCase = true))
            assertFalse("Passphrase must not be guessable pulsemesh\$nodeShort", pass.contains("pulsemesh", ignoreCase = true))
            assertFalse("Passphrase must not embed localNodeId", pass.contains("4F2A", ignoreCase = true))
            assertTrue("Passphrase must be high-entropy >= 20 chars", pass.length >= 20)

            // 2. Wi-Fi Aware PSK must fail closed (null) for unpaired peers and derive via HKDF for paired peers
            assertNull("Unpaired peer must NOT receive a hardcoded Aware PSK", negotiator.resolveWifiAwarePskForPeer("0xDEAD"))
            val pairedPsk = negotiator.resolveWifiAwarePskForPeer("0x9B1C")
            assertNotNull("Paired peer must receive HKDF-derived Aware PSK", pairedPsk)
            assertNotEquals("pulsemesh-nan-v14", pairedPsk)

            // 3. Wi-Fi P2P DNS-SD TXT record must NEVER contain pass or ssid
            val txt = negotiator.buildWifiP2pDnsSdTxtRecord("0x4F2A", "AlphaOne", "192.168.49.1")
            assertFalse("DNS-SD TXT must not leak passphrase", txt.containsKey("pass"))
            assertFalse("DNS-SD TXT must not leak passphrase", txt.containsKey("passphrase"))
            assertFalse("DNS-SD TXT must not leak SSID", txt.containsKey("ssid"))

            // 4. Starting P2P GO or Local Hotspot must NEVER broadcast cleartext HOTSPOT_AUTO_JOIN over BLE
            negotiator.onP2pGroupReady(ssid, pass, "192.168.49.1")
            negotiator.onExternalLocalHotspotStarted(ssid, pass, "192.168.43.1")
            assertTrue(
                "Zero cleartext BLE hotspot credential broadcasts allowed, saw: $blePacketsSent",
                blePacketsSent.none { it.contains("HOTSPOT_AUTO_JOIN") || it.contains(pass) }
            )
            assertTrue("Encrypted peer credential callback must fire", encryptedShareCalls.size >= 2)
        } finally {
            negotiator.release()
            scope.cancel()
        }
    }

    @Test
    fun `verify QR pairing carries per-pair secret and cleartext HOTSPOT_AUTO_JOIN is rejected by default`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = DevicePreferences(app)
        val vm = testPhone(app)
        val secret = TacticalE2eeManager.generatePairLinkSecretBase64()

        val peerUri = "pulsemesh://peer?id=0x7788&callsign=Bravo&ws=$secret&tlsfp=11:22:33"
        val parsed = QrPairingRouter.parsePayload(peerUri)
        assertTrue(parsed is QrPairingAction.AddContact)
        val contact = parsed as QrPairingAction.AddContact
        assertEquals(secret, contact.pairLinkSecret)
        assertEquals("11:22:33", contact.tlsCertFingerprint)

        // Importing QR stores the Keystore-wrapped peer link secret
        val (ok, _) = vm.qrPairingController.handleQrPairingAction(vm.uiState.value, contact)
        assertTrue(ok)
        assertEquals(secret, prefs.getPeerLinkSecret("0x7788"))

        // Cleartext HOTSPOT_AUTO_JOIN must NOT populate hotspotPass when legacy flag is OFF (default)
        assertFalse(prefs.legacyAcceptCleartextHotspotJoin)
        val cleartextPayload = JSONObject()
            .put("ssid", "DIRECT-PM-LEAKED")
            .put("passphrase", "CleartextPass999")
            .put("hostIp", "192.168.49.1")
            .toString()
        vm.handleIncomingPacket(
            WireMeshPacket(
                packetId = "cleartext_hs_1",
                srcNodeId = "0x7788",
                srcCallsign = "Bravo",
                dstNodeId = "ALL",
                type = "HOTSPOT_AUTO_JOIN",
                payload = cleartextPayload
            )
        )
        val peerNode = vm.uiState.value.nodes.firstOrNull { !it.isSelf && it.id == "0x7788" }
        assertNotNull(peerNode)
        assertEquals("", peerNode!!.hotspotPass)
        assertEquals("", peerNode.hotspotSsid)
        assertNull(vm.autoHotspotNegotiator.status.value.pendingHotspotPrompt)
    }

    @Test
    fun `verify PulseMeshWebServer enforces session tokens, binds clientNodeId, restricts CORS, and blocks HTTP mobileconfig`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val registered = CopyOnWriteArrayList<WebClientRegistration>()
        val submitted = CopyOnWriteArrayList<WebSubmittedPacket>()

        val server = PulseMeshWebServer(
            context = app,
            scope = scope,
            buildInfoJson = { url, cnt -> JSONObject().put("pulsemeshHost", true).put("portalUrl", url).put("webClients", cnt) },
            buildStateJson = { cid -> JSONObject().put("ok", true).put("cid", cid) },
            onClientRegistered = { registered.add(it) },
            onWebPacketSubmitted = { submitted.add(it) }
        )

        server.start("127.0.0.1")
        val deadline = System.currentTimeMillis() + 4000L
        while ((!server.isRunning() || !server.status.value.selfTestPassed) && System.currentTimeMillis() < deadline) {
            Thread.sleep(50L)
        }
        try {
            val port = server.status.value.port
            val sessionToken = server.getCurrentSessionToken()
            assertTrue("Session token must be high-entropy", sessionToken.length >= 40)

            // 1. Unauthenticated /api/state, /api/register, /api/send, /api/events must return 401
            assertEquals(401, (URL("http://127.0.0.1:$port/api/state").openConnection() as HttpURLConnection).responseCode)
            assertEquals(401, (URL("http://127.0.0.1:$port/api/events").openConnection() as HttpURLConnection).responseCode)
            val unauthReg = (URL("http://127.0.0.1:$port/api/register").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                outputStream.use { it.write("""{"nodeId":"0xBAD1"}""".toByteArray()) }
            }
            assertEquals(401, unauthReg.responseCode)

            val unauthSend = (URL("http://127.0.0.1:$port/api/send").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                outputStream.use { it.write("""{"clientNodeId":"0xBAD1","type":"CHAT","text":"hi"}""".toByteArray()) }
            }
            assertEquals(401, unauthSend.responseCode)

            // 2. Plain HTTP /ca.mobileconfig and /api/ca.mobileconfig must be blocked (403 Forbidden)
            val httpMobileCfg = URL("http://127.0.0.1:$port/api/ca.mobileconfig").openConnection() as HttpURLConnection
            assertEquals(403, httpMobileCfg.responseCode)
            assertNull("Must NOT emit Access-Control-Allow-Origin: *", httpMobileCfg.getHeaderField("Access-Control-Allow-Origin"))
            assertNull("Must NOT emit Access-Control-Allow-Private-Network", httpMobileCfg.getHeaderField("Access-Control-Allow-Private-Network"))

            // 3. Cross-origin request from attacker origin must NOT receive Access-Control-Allow-Origin
            // (Use raw Socket because Java HttpURLConnection silently strips restricted Origin headers)
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 2000
                val req = "GET /api/info HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nOrigin: https://evil.example\r\nConnection: close\r\n\r\n"
                sock.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                sock.getOutputStream().flush()
                val respHeaders = sock.getInputStream().bufferedReader().readText().substringBefore("\r\n\r\n")
                assertTrue(respHeaders.contains("200 OK"))
                assertFalse("Must NOT emit Access-Control-Allow-Origin for evil origin", respHeaders.contains("Access-Control-Allow-Origin"))
                assertFalse("Must NOT emit Access-Control-Allow-Private-Network", respHeaders.contains("Access-Control-Allow-Private-Network"))
            }

            // Same-origin portal Origin is allowed and reflected with Vary: Origin
            val ownOrigin = "http://127.0.0.1:$port"
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 2000
                val req = "GET /api/info HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nOrigin: $ownOrigin\r\nConnection: close\r\n\r\n"
                sock.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                sock.getOutputStream().flush()
                val respHeaders = sock.getInputStream().bufferedReader().readText().substringBefore("\r\n\r\n")
                assertTrue(respHeaders.contains("200 OK"))
                assertTrue("Same-origin must reflect Access-Control-Allow-Origin: $ownOrigin", respHeaders.contains("Access-Control-Allow-Origin: $ownOrigin"))
                assertTrue("Must emit Vary: Origin", respHeaders.contains("Vary: Origin"))
            }

            // 4. POST /api/send with unregistered bootstrap sessionToken must fail closed (403)
            val unboundSend = (URL("http://127.0.0.1:$port/api/send").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Authorization", "Bearer $sessionToken")
                outputStream.use { it.write("""{"clientNodeId":"0xSPOOF","type":"CHAT","text":"spoof"}""".toByteArray()) }
            }
            assertEquals(403, unboundSend.responseCode)

            // 5. Authenticated POST /api/register issues a clientToken bound to 0xREAL1
            val regConn = (URL("http://127.0.0.1:$port/api/register").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $sessionToken")
                outputStream.use { it.write("""{"nodeId":"0xREAL1","callsign":"RealUser"}""".toByteArray()) }
            }
            assertEquals(200, regConn.responseCode)
            val regResp = JSONObject(regConn.inputStream.bufferedReader().readText())
            val clientToken = regResp.getString("clientToken")
            assertEquals("0xREAL1", regResp.getString("boundNodeId"))

            // 6. POST /api/send attempting to spoof clientNodeId="0xSPOOF" MUST be overridden by server-bound "0xREAL1"
            val spoofSend = (URL("http://127.0.0.1:$port/api/send").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $clientToken")
                outputStream.use {
                    it.write("""{"clientNodeId":"0xSPOOF","callsign":"RealUser","type":"CHAT","text":"Authentic"}""".toByteArray())
                }
            }
            assertEquals(200, spoofSend.responseCode)
            assertEquals(1, submitted.size)
            assertEquals("Server must ignore spoofed clientNodeId", "0xREAL1", submitted[0].clientNodeId)

            // 7. WebSocket /ws must reject foreign Origin with 403 and reject ?token= in URL query string with 400
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 2000
                val req = "GET /ws HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nOrigin: https://attacker.example\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n"
                sock.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                sock.getOutputStream().flush()
                val firstLine = sock.getInputStream().bufferedReader().readLine().orEmpty()
                assertTrue("Foreign WS origin must be rejected with 403, got: $firstLine", firstLine.contains("403"))
            }

            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 2000
                val req = "GET /ws?token=$clientToken HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n"
                sock.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                sock.getOutputStream().flush()
                val firstLine = sock.getInputStream().bufferedReader().readLine().orEmpty()
                assertTrue("WS query token must be rejected with 400, got: $firstLine", firstLine.contains("400"))
            }

            // 8. Authenticated WebSocket via first-message auth binds clientNodeId and ignores spoofed clientNodeId
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val inp = BufferedInputStream(sock.getInputStream())
                val req = "GET /ws HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nOrigin: $ownOrigin\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n"
                out.write(req.toByteArray(Charsets.US_ASCII))
                out.flush()
                val hdrSb = StringBuilder()
                while (!hdrSb.endsWith("\r\n\r\n")) {
                    val b = inp.read()
                    if (b == -1) break
                    hdrSb.append(b.toChar())
                }
                assertTrue(hdrSb.toString().contains("101 Switching Protocols"))
                assertFalse("WS upgrade must never emit wildcard CORS", hdrSb.toString().contains("Access-Control-Allow-Origin: *"))

                // Read auth_required frame
                val initFrame = readSingleTextWsFrame(inp)
                assertTrue(initFrame.contains("auth_required"))

                // Send first-message auth with clientToken bound to 0xREAL1
                sendMaskedTextWsFrame(out, """{"action":"auth","token":"$clientToken"}""")
                val authOkFrame = readSingleTextWsFrame(inp)
                assertTrue("Must confirm auth_ok: $authOkFrame", authOkFrame.contains("auth_ok"))

                // Send a packet trying to spoof clientNodeId = 0xEVIL
                sendMaskedTextWsFrame(out, """{"action":"send","data":{"packetId":"ws_spoof_test","clientNodeId":"0xEVIL","type":"CHAT","text":"From WS"}}""")
                var ackFrame = ""
                repeat(3) {
                    if (!ackFrame.contains("ws_spoof_test")) {
                        ackFrame = readSingleTextWsFrame(inp)
                    }
                }
                assertTrue("Expected WS ack with ws_spoof_test, got: $ackFrame", ackFrame.contains("ws_spoof_test"))
                assertEquals("WS must ignore spoofed clientNodeId", "0xREAL1", submitted.last().clientNodeId)
            }
        } finally {
            server.stop()
            scope.cancel()
        }
    }

    @Test
    fun `verify LocalSelfSignedTlsFactory produces at most 30-day Keystore-wrapped leaf cert and purges legacy 10-year Root CA`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val tlsDir = File(app.filesDir, "pulsemesh_tls").apply { mkdirs() }
        val legacyRootKey = File(tlsDir, "root_ca_key.pk8").apply { writeBytes(ByteArray(64) { 0x42 }) }
        val legacyRootCert = File(tlsDir, "root_ca_cert.der").apply { writeBytes(ByteArray(128) { 0x24 }) }

        val (factory, err) = LocalSelfSignedTlsFactory.createSslServerSocketFactory(app, listOf("192.168.43.1"))
        assertNotNull("Leaf TLS SSLServerSocketFactory must succeed: $err", factory)

        // Legacy 10-year Root CA files must be deleted
        assertFalse("Legacy root_ca_key.pk8 must be purged", legacyRootKey.exists())
        assertFalse("Legacy root_ca_cert.der must be purged", legacyRootCert.exists())
        assertFalse("Raw unencrypted host_ec_p256.pk8 must not exist", File(tlsDir, "host_ec_p256.pk8").exists())
        assertTrue("Keystore-wrapped host_leaf_key.ksgcm must exist", File(tlsDir, "host_leaf_key.ksgcm").exists())
        assertTrue(
            "Wrapped key file must use Keystore KSGCM1 prefix",
            File(tlsDir, "host_leaf_key.ksgcm").readText().startsWith("KSGCM1:")
        )

        // Root CA and iOS .mobileconfig must be removed (null)
        assertNull(LocalSelfSignedTlsFactory.getRootCaCertificateDer(app))
        assertNull(LocalSelfSignedTlsFactory.buildIosMobileConfigXml(app, "192.168.43.1"))

        val leafDer = LocalSelfSignedTlsFactory.getLeafCertificateDer(app)
        assertNotNull(leafDer)
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(leafDer!!.inputStream()) as X509Certificate
        assertEquals("Leaf certificate must be CA=FALSE (-1)", -1, cert.basicConstraints)
        val validityDays = (cert.notAfter.time - cert.notBefore.time) / 86_400_000L
        assertTrue("Leaf cert validity must be <= 30 days, was $validityDays", validityDays in 1L..30L)
        val fp = LocalSelfSignedTlsFactory.getLeafCertificateSha256Fingerprint(app)
        assertEquals("SHA-256 fingerprint must be 32 colon-separated hex bytes (95 chars)", 95, fp.length)
    }

    private fun readSingleTextWsFrame(inp: BufferedInputStream): String {
        val b0 = inp.read()
        val b1 = inp.read()
        assertEquals(0x81, b0)
        var len = b1 and 0x7F
        if (len == 126) {
            len = (inp.read() shl 8) or inp.read()
        }
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = inp.read(buf, off, len - off)
            if (n <= 0) break
            off += n
        }
        return String(buf, 0, off, Charsets.UTF_8)
    }

    private fun sendMaskedTextWsFrame(out: java.io.OutputStream, text: String) {
        val payload = text.toByteArray(Charsets.UTF_8)
        val mask = byteArrayOf(0x12, 0x34, 0x56, 0x78)
        val frame = ByteArrayOutputStream()
        frame.write(0x81)
        if (payload.size <= 125) {
            frame.write(0x80 or payload.size)
        } else {
            frame.write(0x80 or 126)
            frame.write((payload.size ushr 8) and 0xFF)
            frame.write(payload.size and 0xFF)
        }
        frame.write(mask)
        for (i in payload.indices) {
            frame.write((payload[i].toInt() xor mask[i and 3].toInt()) and 0xFF)
        }
        out.write(frame.toByteArray())
        out.flush()
    }
}
