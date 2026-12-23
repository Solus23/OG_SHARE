package com.example.core.security

import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket

/**
 * Strict TLS 1.3 transport policy enforced for all OSP v1.0 network transports.
 * Plaintext fallback and legacy TLS versions (1.0/1.1/1.2) are explicitly disallowed.
 * Live TCP+TLS 1.3 / QUIC / WebRTC sockets are wired in M6.
 */
object OspTlsConfig {
    const val REQUIRED_PROTOCOL = "TLSv1.3"
    val DISALLOWED_PROTOCOLS = setOf("SSLv3", "TLSv1", "TLSv1.1", "TLSv1.2")

    val ALLOWED_CIPHER_SUITES = listOf(
        "TLS_AES_256_GCM_SHA384",
        "TLS_CHACHA20_POLY1305_SHA256",
        "TLS_AES_128_GCM_SHA256"
    )

    fun isProtocolAllowed(protocol: String): Boolean =
        protocol == REQUIRED_PROTOCOL

    fun createStrictSslParameters(supportedProtocols: Array<String>, supportedCiphers: Array<String>): SSLParameters {
        val params = SSLParameters()
        val tls13Only = supportedProtocols.filter { it == REQUIRED_PROTOCOL }
        require(tls13Only.isNotEmpty()) {
            "Platform SSL stack does not advertise TLSv1.3; plaintext fallback is forbidden."
        }
        params.protocols = tls13Only.toTypedArray()

        val selectedCiphers = ALLOWED_CIPHER_SUITES.filter { it in supportedCiphers }
        if (selectedCiphers.isNotEmpty()) {
            params.cipherSuites = selectedCiphers.toTypedArray()
        }
        return params
    }

    fun applyStrictPolicy(socket: SSLSocket) {
        val params = createStrictSslParameters(
            supportedProtocols = socket.supportedProtocols,
            supportedCiphers = socket.supportedCipherSuites
        )
        socket.sslParameters = params
        socket.enabledProtocols = arrayOf(REQUIRED_PROTOCOL)
    }

    fun probePlatformTls13Support(): Boolean = runCatching {
        val context = SSLContext.getInstance(REQUIRED_PROTOCOL)
        context.init(null, null, null)
        REQUIRED_PROTOCOL in context.supportedSSLParameters.protocols
    }.getOrDefault(false)
}
