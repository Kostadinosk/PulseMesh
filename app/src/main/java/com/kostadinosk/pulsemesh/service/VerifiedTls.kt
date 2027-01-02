// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import java.net.Socket
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * TLS over an already connected socket. A raw [SSLSocket] only checks that the certificate chain
 * is trusted, not that it belongs to the server we asked for, so both host checks are done here.
 */
object VerifiedTls {

    /**
     * Returns a socket whose handshake is done and whose certificate matches [host] (bare name,
     * no port). On any failure the socket is closed and the error is rethrown, so nothing secret
     * can be written to it.
     */
    fun wrap(
        raw: Socket,
        host: String,
        port: Int,
        factory: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory,
        hostnameVerifier: HostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
    ): SSLSocket {
        var tls: SSLSocket? = null
        try {
            val socket = factory.createSocket(raw, host, port, true) as SSLSocket
            tls = socket
            socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            socket.startHandshake()
            if (!hostnameVerifier.verify(host, socket.session)) {
                throw SSLPeerUnverifiedException("Certificate does not match $host")
            }
            return socket
        } catch (e: Throwable) {
            runCatching { tls?.close() }
            runCatching { raw.close() }
            throw e
        }
    }
}
