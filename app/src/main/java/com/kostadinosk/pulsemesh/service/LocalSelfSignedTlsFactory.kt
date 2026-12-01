// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import android.content.Context
import android.util.Base64
import com.kostadinosk.pulsemesh.crypto.KeystoreMasterKeyManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetAddress
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocketFactory

/**
 * Pure-Kotlin/Java Zero-Dependency Short-Lived Self-Signed ECDSA P-256 (with RSA-2048 fallback)
 * X.509 v3 Leaf Certificate Generator & SSLServerSocketFactory builder for PulseMesh Hotspot HTTPS (`:8443`).
 *
 * Security hardening (v2.1.8 Task 1):
 * - No persistent unconstrained 10-year Root CA is generated or installed (`CA=FALSE` leaf only).
 * - Leaf certificate validity is strictly capped at <= 30 days (`CERT_VALIDITY_DAYS = 30L`).
 * - Leaf private key is wrapped at rest via Android Keystore (`KeystoreMasterKeyManager`) instead of raw PKCS#8.
 * - Legacy 10-year Root CA files (`root_ca_key.pk8`, `root_ca_cert.der`) and raw `host_ec_p256.pk8` are purged on upgrade.
 * - Exposes the leaf certificate SHA-256 fingerprint for out-of-band pinning in pairing QR codes.
 */
object LocalSelfSignedTlsFactory {

    private const val DIR_NAME = "pulsemesh_tls"
    private const val LEGACY_ROOT_CA_KEY_FILE = "root_ca_key.pk8"
    private const val LEGACY_ROOT_CA_CERT_FILE = "root_ca_cert.der"
    private const val LEGACY_RAW_KEY_FILE = "host_ec_p256.pk8"
    private const val WRAPPED_KEY_FILE = "host_leaf_key.ksgcm"
    private const val CERT_FILE = "host_cert.der"
    private const val ALG_FILE = "host_alg.txt"
    private const val SANS_FILE = "host_sans.txt"
    const val CERT_VALIDITY_DAYS = 30L
    const val MAX_LEAF_CERT_DAYS = 30L
    private const val MIN_REFRESH_REMAINING_DAYS = 3L

    private val DEFAULT_LOCAL_IPS = listOf(
        "127.0.0.1",
        "192.168.43.1",
        "192.168.49.1",
        "192.168.137.1"
    )

    data class TlsLeafMaterial(
        val leafPrivateKey: PrivateKey,
        val leafCert: X509Certificate
    )

    fun createSslServerSocketFactory(
        context: Context,
        extraIps: List<String> = emptyList()
    ): Pair<SSLServerSocketFactory?, String> {
        val mergedIps = normalizeSanIps(extraIps)
        val errors = mutableListOf<String>()

        // 1. Primary: short-lived <= 30-day self-signed ECDSA P-256 serverAuth leaf certificate
        try {
            val material = loadOrGenerateLeafMaterial(context, mergedIps, useRsa = false)
            val factory = buildSocketFactoryFromKeyStore(material.leafPrivateKey, arrayOf(material.leafCert))
            return Pair(factory, "")
        } catch (e: Exception) {
            errors += "EC: ${e.javaClass.simpleName}: ${e.message}"
        }

        // 2. Fallback to short-lived RSA-2048 leaf if an OEM KeyStore / BKS provider rejects EC keys
        try {
            val material = loadOrGenerateLeafMaterial(context, mergedIps, useRsa = true)
            val factory = buildSocketFactoryFromKeyStore(material.leafPrivateKey, arrayOf(material.leafCert))
            return Pair(factory, "")
        } catch (e: Exception) {
            errors += "RSA: ${e.javaClass.simpleName}: ${e.message}"
        }

        return Pair(null, errors.joinToString(" | "))
    }

    /**
     * Unconstrained Root CA generation has been removed in v2.1.8 Task 1.
     * Always returns null and purges any legacy Root CA files if present.
     */
    fun getRootCaCertificateDer(context: Context): ByteArray? {
        purgeLegacyRootCaFiles(File(context.filesDir, DIR_NAME))
        return null
    }

    fun getLeafCertificateDer(context: Context): ByteArray? {
        val certFile = File(File(context.filesDir, DIR_NAME), CERT_FILE)
        return runCatching {
            if (certFile.exists() && certFile.length() > 100) certFile.readBytes() else null
        }.getOrNull()
    }

    fun getCurrentCertificateDer(context: Context): ByteArray? {
        return getLeafCertificateDer(context)
    }

    fun getLeafCertificatePem(context: Context): String? {
        val der = getLeafCertificateDer(context) ?: return null
        val b64 = Base64.encodeToString(der, Base64.NO_WRAP).chunked(64).joinToString("\n")
        return "-----BEGIN CERTIFICATE-----\n$b64\n-----END CERTIFICATE-----\n"
    }

    fun getRootCaCertificatePem(context: Context): String? {
        purgeLegacyRootCaFiles(File(context.filesDir, DIR_NAME))
        return null
    }

    /**
     * Returns the uppercase colon-separated SHA-256 fingerprint of the current short-lived leaf
     * certificate (e.g. `AA:BB:CC:...`) for out-of-band pinning in pairing QR codes.
     */
    fun getLeafCertificateSha256Fingerprint(context: Context): String {
        val der = getLeafCertificateDer(context) ?: return ""
        return computeSha256Fingerprint(der)
    }

    fun computeSha256Fingerprint(certDer: ByteArray): String {
        if (certDer.isEmpty()) return ""
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256").digest(certDer)
            digest.joinToString(":") { "%02X".format(it) }
        }.getOrDefault("")
    }

    /**
     * Unconstrained iOS Root CA `.mobileconfig` installation has been removed in v2.1.8 Task 1.
     * Clients verify the short-lived leaf certificate via its SHA-256 fingerprint in the pairing QR.
     */
    @Suppress("UNUSED_PARAMETER")
    fun buildIosMobileConfigXml(context: Context, hostIp: String = "192.168.43.1"): ByteArray? {
        purgeLegacyRootCaFiles(File(context.filesDir, DIR_NAME))
        return null
    }

    private fun purgeLegacyRootCaFiles(dir: File) {
        if (!dir.exists()) return
        runCatching { File(dir, LEGACY_ROOT_CA_KEY_FILE).takeIf { it.exists() }?.delete() }
        runCatching { File(dir, LEGACY_ROOT_CA_CERT_FILE).takeIf { it.exists() }?.delete() }
        runCatching { File(dir, LEGACY_RAW_KEY_FILE).takeIf { it.exists() }?.delete() }
    }

    private fun buildSocketFactoryFromKeyStore(
        privateKey: PrivateKey,
        certChain: Array<X509Certificate>
    ): SSLServerSocketFactory {
        val password = ByteArray(16).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
            .toCharArray()
        val storeTypes = listOf("PKCS12", KeyStore.getDefaultType(), "BKS").distinct()
        var lastErr: Exception? = null
        for (ksType in storeTypes) {
            try {
                val ks = KeyStore.getInstance(ksType).apply {
                    load(null, null)
                    setKeyEntry("pulsemesh-host", privateKey, password, certChain)
                }
                val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                    init(ks, password)
                }
                val sslCtx = SSLContext.getInstance("TLS").apply {
                    init(kmf.keyManagers, null, SecureRandom())
                }
                return sslCtx.serverSocketFactory
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: IllegalStateException("No compatible KeyStore provider found for TLS")
    }

    private fun normalizeSanIps(extraIps: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        out.addAll(DEFAULT_LOCAL_IPS)
        for (raw in extraIps) {
            val clean = raw.trim()
            if (clean.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))) {
                val parsed = runCatching { InetAddress.getByName(clean) }.getOrNull()
                if (parsed is Inet4Address) {
                    out.add(clean)
                }
            }
        }
        return out.sorted()
    }

    private fun loadOrGenerateLeafMaterial(
        context: Context,
        sanIps: List<String>,
        useRsa: Boolean
    ): TlsLeafMaterial {
        val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
        purgeLegacyRootCaFiles(dir)

        val wrappedKeyFile = File(dir, WRAPPED_KEY_FILE)
        val certFile = File(dir, CERT_FILE)
        val algFile = File(dir, ALG_FILE)
        val sansFile = File(dir, SANS_FILE)
        val wantAlg = if (useRsa) "RSA" else "EC"
        val wantSans = sanIps.joinToString(",")
        val cf = CertificateFactory.getInstance("X.509")

        if (wrappedKeyFile.exists() && certFile.exists() && certFile.length() > 100) {
            runCatching {
                val savedAlg = if (algFile.exists()) algFile.readText().trim() else wantAlg
                val savedSans = if (sansFile.exists()) sansFile.readText().trim() else ""
                val wrappedStr = wrappedKeyFile.readText(Charsets.UTF_8).trim()
                val rawPrivBytes = KeystoreMasterKeyManager.unwrapSecret(context, wrappedStr)
                if (rawPrivBytes != null && savedAlg == wantAlg && savedSans == wantSans) {
                    val kf = KeyFactory.getInstance(savedAlg)
                    val priv = kf.generatePrivate(PKCS8EncodedKeySpec(rawPrivBytes))
                    val cert = cf.generateCertificate(ByteArrayInputStream(certFile.readBytes())) as X509Certificate
                    cert.checkValidity()
                    cert.verify(cert.publicKey)
                    val now = System.currentTimeMillis()
                    val remainingMs = cert.notAfter.time - now
                    val totalValidityMs = cert.notAfter.time - cert.notBefore.time
                    val maxAllowedTotalMs = (MAX_LEAF_CERT_DAYS + 1L) * 86_400_000L
                    val minRefreshMs = MIN_REFRESH_REMAINING_DAYS * 86_400_000L
                    if (cert.basicConstraints == -1 &&
                        totalValidityMs <= maxAllowedTotalMs &&
                        remainingMs >= minRefreshMs
                    ) {
                        return TlsLeafMaterial(priv, cert)
                    }
                }
            }
        }

        val leafKp = generateKeyPair(useRsa)
        val leafDer = buildSelfSignedLeafX509Der(
            leafKeyPair = leafKp,
            sanIps = sanIps,
            useRsa = useRsa
        )
        val leafCert = cf.generateCertificate(ByteArrayInputStream(leafDer)) as X509Certificate

        runCatching {
            val wrapped = KeystoreMasterKeyManager.wrapSecret(context, leafKp.private.encoded)
            wrappedKeyFile.writeText(wrapped, Charsets.UTF_8)
            certFile.writeBytes(leafDer)
            algFile.writeText(wantAlg)
            sansFile.writeText(wantSans)
        }
        return TlsLeafMaterial(leafKp.private, leafCert)
    }

    private fun generateKeyPair(useRsa: Boolean): KeyPair {
        return if (useRsa) {
            KeyPairGenerator.getInstance("RSA").apply {
                initialize(2048, SecureRandom())
            }.generateKeyPair()
        } else {
            KeyPairGenerator.getInstance("EC").apply {
                initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
            }.generateKeyPair()
        }
    }

    internal fun buildSelfSignedEcX509Der(
        keyPair: KeyPair,
        extraIps: List<String> = emptyList()
    ): ByteArray = buildSelfSignedLeafX509Der(keyPair, normalizeSanIps(extraIps), useRsa = false)

    private fun buildLeafDn(): ByteArray = derSeq(
        derSet(derSeq(derOid(intArrayOf(2, 5, 4, 3)), derUtf8("PulseMesh Local Portal"))),
        derSet(derSeq(derOid(intArrayOf(2, 5, 4, 10)), derUtf8("PulseMesh")))
    )

    private fun buildSelfSignedLeafX509Der(
        leafKeyPair: KeyPair,
        sanIps: List<String>,
        useRsa: Boolean
    ): ByteArray {
        val now = System.currentTimeMillis()
        // Strictly <= 30 days total lifetime (1 hour clock-skew backdate, 29d 23h forward)
        val notBefore = Date(now - 60L * 60L * 1000L)
        val notAfter = Date(now + (CERT_VALIDITY_DAYS * 24L - 1L) * 60L * 60L * 1000L)
        val serial = BigInteger(63, SecureRandom()).abs().max(BigInteger.ONE)

        val sigAlgId = if (useRsa) {
            derSeq(derOid(intArrayOf(1, 2, 840, 113549, 1, 1, 11)), derNull())
        } else {
            derSeq(derOid(intArrayOf(1, 2, 840, 10045, 4, 3, 2)))
        }

        val dn = buildLeafDn()
        val validity = derSeq(derUtcTime(notBefore), derUtcTime(notAfter))
        val spki = leafKeyPair.public.encoded

        // 1. BasicConstraints: CA=FALSE (critical)
        val basicConstraints = derSeq(
            derOid(intArrayOf(2, 5, 29, 19)),
            derBooleanTrue(),
            derOctetString(derSeq())
        )
        // 2. KeyUsage: digitalSignature (bit 0) + keyEncipherment (bit 2) = 0xA0, unusedBits=5 (critical)
        val keyUsage = derSeq(
            derOid(intArrayOf(2, 5, 29, 15)),
            derBooleanTrue(),
            derOctetString(byteArrayOf(0x03, 0x02, 0x05, 0xA0.toByte()))
        )
        // 3. ExtendedKeyUsage: id-kp-serverAuth (1.3.6.1.5.5.7.3.1)
        val extKeyUsage = derSeq(
            derOid(intArrayOf(2, 5, 29, 37)),
            derOctetString(derSeq(derOid(intArrayOf(1, 3, 6, 1, 5, 5, 7, 3, 1))))
        )
        // 4. SubjectAlternativeName: local DNS + live private IPv4 addresses
        val sanItems = mutableListOf<ByteArray>()
        sanItems += derContextPrimitive(2, "pulsemesh.local".toByteArray(Charsets.US_ASCII))
        sanItems += derContextPrimitive(2, "localhost".toByteArray(Charsets.US_ASCII))
        for (ip in sanIps) {
            val addr = runCatching { InetAddress.getByName(ip) }.getOrNull()
            if (addr is Inet4Address) {
                sanItems += derContextPrimitive(7, addr.address)
            }
        }
        val sanExt = derSeq(
            derOid(intArrayOf(2, 5, 29, 17)),
            derOctetString(derSeq(*sanItems.toTypedArray()))
        )
        val extensions = derContextConstructed(3, derSeq(basicConstraints, keyUsage, extKeyUsage, sanExt))

        val tbs = derSeq(
            derContextConstructed(0, derInt(BigInteger.valueOf(2))),
            derInt(serial),
            sigAlgId,
            dn,
            validity,
            dn,
            spki,
            extensions
        )

        val signer = Signature.getInstance(if (useRsa) "SHA256withRSA" else "SHA256withECDSA").apply {
            initSign(leafKeyPair.private)
            update(tbs)
        }
        val sigBytes = signer.sign()
        return derSeq(tbs, sigAlgId, derBitString(sigBytes))
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> {
                out.write(0x81)
                out.write(len)
            }
            len < 65536 -> {
                out.write(0x82)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len shr 16) and 0xFF)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun derSeq(vararg items: ByteArray): ByteArray {
        val buf = ByteArrayOutputStream()
        for (i in items) buf.write(i)
        return derTag(0x30, buf.toByteArray())
    }

    private fun derSet(vararg items: ByteArray): ByteArray {
        val buf = ByteArrayOutputStream()
        for (i in items) buf.write(i)
        return derTag(0x31, buf.toByteArray())
    }

    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

    private fun derBooleanTrue(): ByteArray = byteArrayOf(0x01, 0x01, 0xFF.toByte())

    private fun derInt(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())

    private fun derOctetString(bytes: ByteArray): ByteArray = derTag(0x04, bytes)

    private fun derBitString(bytes: ByteArray): ByteArray {
        val prefixed = ByteArray(bytes.size + 1)
        prefixed[0] = 0
        System.arraycopy(bytes, 0, prefixed, 1, bytes.size)
        return derTag(0x03, prefixed)
    }

    private fun derUtf8(text: String): ByteArray = derTag(0x0C, text.toByteArray(Charsets.UTF_8))

    private fun derContextPrimitive(tagNum: Int, bytes: ByteArray): ByteArray = derTag(0x80 or tagNum, bytes)

    private fun derContextConstructed(tagNum: Int, bytes: ByteArray): ByteArray = derTag(0xA0 or tagNum, bytes)

    private fun derUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTag(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun derOid(arcs: IntArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            val stack = IntArray(8)
            var count = 0
            stack[count++] = v and 0x7F
            v = v ushr 7
            while (v > 0) {
                stack[count++] = (v and 0x7F) or 0x80
                v = v ushr 7
            }
            for (k in count - 1 downTo 0) out.write(stack[k])
        }
        return derTag(0x06, out.toByteArray())
    }
}
