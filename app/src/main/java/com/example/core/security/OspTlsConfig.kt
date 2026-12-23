package com.example.core.security

import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket

/**
 * Strict TLS 1.3 transport policy enforced for all OSP v1.0 network transports.
 * Plaintext fallback and legacy TLS versions (1.0/1.1/1.2) are explicitly disallowed.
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

    fun createStrictSslParameters(
        supportedProtocols: Array<String>,
        supportedCiphers: Array<String>,
        restrictCiphers: Boolean = true
    ): SSLParameters {
        val params = SSLParameters()
        val tls13Only = supportedProtocols.filter { it == REQUIRED_PROTOCOL }
        require(tls13Only.isNotEmpty()) {
            "Platform SSL stack does not advertise TLSv1.3; plaintext fallback is forbidden."
        }
        params.protocols = tls13Only.toTypedArray()

        if (restrictCiphers) {
            val selectedCiphers = ALLOWED_CIPHER_SUITES.filter { it in supportedCiphers }
            if (selectedCiphers.isNotEmpty()) {
                params.cipherSuites = selectedCiphers.toTypedArray()
            }
        }
        return params
    }

    /**
     * Conscrypt/BoringSSL server sockets require default cipher suites during initial key-type
     * lookup (TLS 1.3-only cipher lists return null key types and trigger NO_CERTIFICATE_SET).
     * Pinning protocols to TLSv1.3 exclusively guarantees BoringSSL negotiates only TLS 1.3
     * AEAD suites, which is additionally verified via [verifyNegotiatedSession].
     */
    fun isConscryptSocket(socketOrServer: Any): Boolean =
        socketOrServer.javaClass.name.contains("conscrypt", ignoreCase = true)

    fun applyStrictPolicy(socket: SSLSocket) {
        val params = createStrictSslParameters(
            supportedProtocols = socket.supportedProtocols,
            supportedCiphers = socket.supportedCipherSuites,
            restrictCiphers = !isConscryptSocket(socket)
        )
        socket.sslParameters = params
        socket.enabledProtocols = arrayOf(REQUIRED_PROTOCOL)
    }

    fun verifyNegotiatedSession(socket: SSLSocket) {
        val session = socket.session
        check(isProtocolAllowed(session.protocol)) {
            "Refusing non-TLS 1.3 session: ${session.protocol}"
        }
        check(session.cipherSuite in ALLOWED_CIPHER_SUITES) {
            "Refusing disallowed TLS 1.3 cipher suite: ${session.cipherSuite}"
        }
    }

    fun probePlatformTls13Support(): Boolean = runCatching {
        val context = SSLContext.getInstance(REQUIRED_PROTOCOL)
        context.init(null, null, null)
        REQUIRED_PROTOCOL in context.supportedSSLParameters.protocols
    }.getOrDefault(false)
}
