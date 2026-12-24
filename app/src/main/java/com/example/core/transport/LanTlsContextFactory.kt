package com.example.core.transport

import com.example.core.security.OspTlsConfig
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Generates ephemeral in-memory TLS 1.3 SSLContext instances using pure JDK/Android APIs
 * (no hardcoded private keys, no third-party crypto dependencies).
 *
 * Uses a direct X509ExtendedKeyManager so both Android Conscrypt and JVM SunJSSE
 * always present the ephemeral EC P-256 certificate without PKCS12 empty-password quirks.
 */
object LanTlsContextFactory {

    private val ecdsaSha256Oid = byteArrayOf(
        0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x04, 0x03, 0x02
    ) // 1.2.840.10045.4.3.2
    private val commonNameOid = byteArrayOf(0x55, 0x04, 0x03) // 2.5.4.3

    fun createServerSslContext(commonName: String = "OG Share LAN"): SSLContext {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        val keyPair = kpg.generateKeyPair()
        val cert = buildSelfSignedX509(keyPair, commonName)

        val keyManager: KeyManager = object : X509ExtendedKeyManager() {
            private val alias = "ogshare-lan"
            private val chain = arrayOf(cert)

            private fun isEcKeyType(keyType: String?): Boolean =
                keyType == null || keyType.equals("EC", ignoreCase = true) ||
                    keyType.equals("EC_EC", ignoreCase = true) ||
                    keyType.equals("EC_RSA", ignoreCase = true) ||
                    keyType.equals("ECDSA", ignoreCase = true)

            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
                if (isEcKeyType(keyType)) arrayOf(alias) else null

            override fun chooseClientAlias(
                keyType: Array<out String>?,
                issuers: Array<out Principal>?,
                socket: Socket?
            ): String? = if (keyType == null || keyType.any(::isEcKeyType)) alias else null

            override fun chooseEngineClientAlias(
                keyType: Array<out String>?,
                issuers: Array<out Principal>?,
                engine: SSLEngine?
            ): String? = if (keyType == null || keyType.any(::isEcKeyType)) alias else null

            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
                if (isEcKeyType(keyType)) arrayOf(alias) else null

            override fun chooseServerAlias(
                keyType: String?,
                issuers: Array<out Principal>?,
                socket: Socket?
            ): String? = if (isEcKeyType(keyType)) alias else null

            override fun chooseEngineServerAlias(
                keyType: String?,
                issuers: Array<out Principal>?,
                engine: SSLEngine?
            ): String? = if (isEcKeyType(keyType)) alias else null

            override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
                if (alias == this.alias) chain else null

            override fun getPrivateKey(alias: String?): PrivateKey? =
                if (alias == this.alias) keyPair.private else null
        }

        val context = SSLContext.getInstance(OspTlsConfig.REQUIRED_PROTOCOL)
        context.init(arrayOf(keyManager), null, SecureRandom())
        return context
    }

    /**
     * Creates a TLS 1.3 client SSLContext for direct peer-to-peer LAN sockets where the peer
     * holds an ephemeral self-signed certificate. Callers MUST complete OspHandshakeSession
     * mutual ECDSA P-256 authentication before sending any transfer offer or file data.
     */
    fun createPeerToPeerClientSslContext(): SSLContext {
        val context = SSLContext.getInstance(OspTlsConfig.REQUIRED_PROTOCOL)
        val peerTrust = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        context.init(null, peerTrust, SecureRandom())
        return context
    }

    internal fun buildSelfSignedX509(
        keyPair: java.security.KeyPair,
        commonName: String
    ): X509Certificate {
        val safeCn = commonName.replace(Regex("[^a-zA-Z0-9 ._-]"), "").ifBlank { "OG Share" }.take(48)
        val randomBytes = ByteArray(8).also { SecureRandom().nextBytes(it) }
        randomBytes[0] = (randomBytes[0].toInt() and 0x7F).toByte()
        val serial = BigInteger(1, randomBytes).max(BigInteger.ONE)

        val now = System.currentTimeMillis()
        val notBefore = formatUtcTime(Date(now - 60_000L))
        val notAfter = formatUtcTime(Date(now + 365L * 24 * 60 * 60 * 1000L))

        val sigAlgId = derSequence(derOid(ecdsaSha256Oid))
        val rdnName = derSequence(
            derSet(
                derSequence(
                    derOid(commonNameOid),
                    derUtf8String(safeCn)
                )
            )
        )
        val validity = derSequence(derUtcTime(notBefore), derUtcTime(notAfter))
        val versionField = derTagged(0xA0, derInteger(BigInteger.valueOf(2)))

        val tbs = derSequence(
            versionField,
            derInteger(serial),
            sigAlgId,
            rdnName,
            validity,
            rdnName,
            keyPair.public.encoded
        )

        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private)
        signer.update(tbs)
        val sigBytes = signer.sign()

        val certBytes = derSequence(
            tbs,
            sigAlgId,
            derBitString(sigBytes)
        )
        val cf = CertificateFactory.getInstance("X.509")
        return cf.generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
    }

    private fun formatUtcTime(date: Date): String {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(date)
    }

    private fun derLength(len: Int): ByteArray {
        if (len < 0x80) return byteArrayOf(len.toByte())
        val out = mutableListOf<Byte>()
        var remaining = len
        while (remaining > 0) {
            out.add(0, (remaining and 0xFF).toByte())
            remaining = remaining ushr 8
        }
        return byteArrayOf((0x80 or out.size).toByte()) + out.toByteArray()
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(2 + content.size)
        out.write(tag)
        out.write(derLength(content.size))
        out.write(content)
        return out.toByteArray()
    }

    private fun derConcat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (p in parts) out.write(p)
        return out.toByteArray()
    }

    private fun derSequence(vararg parts: ByteArray): ByteArray = derTlv(0x30, derConcat(*parts))
    private fun derSet(vararg parts: ByteArray): ByteArray = derTlv(0x31, derConcat(*parts))
    private fun derTagged(tag: Int, content: ByteArray): ByteArray = derTlv(tag, content)
    private fun derInteger(value: BigInteger): ByteArray = derTlv(0x02, value.toByteArray())
    private fun derOid(oidBytes: ByteArray): ByteArray = derTlv(0x06, oidBytes)
    private fun derUtf8String(value: String): ByteArray = derTlv(0x0C, value.toByteArray(StandardCharsets.UTF_8))
    private fun derUtcTime(value: String): ByteArray = derTlv(0x17, value.toByteArray(StandardCharsets.US_ASCII))
    private fun derBitString(bytes: ByteArray): ByteArray = derTlv(0x03, byteArrayOf(0x00) + bytes)
}
