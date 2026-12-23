package com.example.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.security.KeyFactory
import java.nio.charset.StandardCharsets

data class DeviceIdentityInfo(
    val keyAlias: String,
    val algorithm: String,
    val providerLabel: String,
    val publicKeyBase64: String,
    val fingerprintSha256: String,
    val shortFingerprint: String,
    val hardwareBackedNote: String,
    val createdAtMs: Long
)

interface IdentityKeyProvider {
    fun getOrCreateIdentity(): DeviceIdentityInfo
    fun rotateIdentity(): DeviceIdentityInfo
    fun sign(data: ByteArray): ByteArray
    fun verify(publicKeyBase64: String, data: ByteArray, signatureBytes: ByteArray): Boolean
}

object OspCryptoUtils {
    private const val EC_ALGORITHM = "EC"
    private const val SIGNATURE_ALGORITHM = "SHA256withECDSA"

    fun sha256Bytes(input: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(input)

    fun sha256Hex(input: ByteArray): String =
        sha256Bytes(input).joinToString("") { "%02x".format(it) }

    fun formatShortFingerprint(fullHex: String): String {
        val clean = fullHex.uppercase().take(16)
        return clean.chunked(4).joinToString(" ")
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean =
        MessageDigest.isEqual(a, b)

    /**
     * Derives a 6-digit Short Authentication String (SAS) from both peers' public keys,
     * both fresh challenge nonces, and the session ID. Order-independent across peers.
     */
    fun deriveShortVerificationCode(
        sessionId: String,
        fingerprintA: String,
        fingerprintB: String,
        nonceA: String,
        nonceB: String
    ): String {
        val sortedFingerprints = listOf(fingerprintA.lowercase(), fingerprintB.lowercase()).sorted()
        val sortedNonces = listOf(nonceA, nonceB).sorted()
        val transcript = buildString {
            append("OSP-V1-SAS|")
            append(sessionId)
            append('|')
            append(sortedFingerprints[0])
            append('|')
            append(sortedFingerprints[1])
            append('|')
            append(sortedNonces[0])
            append('|')
            append(sortedNonces[1])
        }
        val digest = sha256Bytes(transcript.toByteArray(StandardCharsets.UTF_8))
        val value = ((digest[0].toInt() and 0x7F) shl 24) or
            ((digest[1].toInt() and 0xFF) shl 16) or
            ((digest[2].toInt() and 0xFF) shl 8) or
            (digest[3].toInt() and 0xFF)
        val code = value % 1_000_000
        return "%06d".format(code)
    }

    fun encodeBase64(bytes: ByteArray): String =
        try {
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (_: Throwable) {
            java.util.Base64.getEncoder().encodeToString(bytes)
        }

    fun decodeBase64(encoded: String): ByteArray =
        try {
            Base64.decode(encoded, Base64.NO_WRAP)
        } catch (_: Throwable) {
            java.util.Base64.getDecoder().decode(encoded)
        }

    fun decodeEcPublicKey(publicKeyBase64: String): PublicKey {
        val bytes = decodeBase64(publicKeyBase64)
        return KeyFactory.getInstance(EC_ALGORITHM).generatePublic(X509EncodedKeySpec(bytes))
    }

    fun verifyEcdsaSignature(
        publicKeyBase64: String,
        data: ByteArray,
        signatureBytes: ByteArray
    ): Boolean = runCatching {
        val pubKey = decodeEcPublicKey(publicKeyBase64)
        val sig = Signature.getInstance(SIGNATURE_ALGORITHM)
        sig.initVerify(pubKey)
        sig.update(data)
        sig.verify(signatureBytes)
    }.getOrDefault(false)
}

/**
 * Hardware-backed Android Keystore EC P-256 identity key manager.
 * Private keys never leave AndroidKeyStore and are never written to DataStore, Room, or logs.
 */
class AndroidKeystoreIdentityManager(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : IdentityKeyProvider {

    private val keyStoreType = "AndroidKeyStore"
    @Volatile
    private var createdAtMs: Long = System.currentTimeMillis()
    @Volatile
    private var fallbackProvider: SoftwareEcdsaIdentityProvider? = null

    override fun getOrCreateIdentity(): DeviceIdentityInfo {
        return runCatching {
            val ks = KeyStore.getInstance(keyStoreType).apply { load(null) }
            if (!ks.containsAlias(keyAlias)) {
                generateKeystorePair()
            }
            val cert = ks.getCertificate(keyAlias)
                ?: error("Missing AndroidKeyStore certificate for $keyAlias")
            val pubBytes = cert.publicKey.encoded
            val fullFp = OspCryptoUtils.sha256Hex(pubBytes)
            DeviceIdentityInfo(
                keyAlias = keyAlias,
                algorithm = "EC P-256 (SHA256withECDSA)",
                providerLabel = "AndroidKeyStore",
                publicKeyBase64 = OspCryptoUtils.encodeBase64(pubBytes),
                fingerprintSha256 = fullFp,
                shortFingerprint = OspCryptoUtils.formatShortFingerprint(fullFp),
                hardwareBackedNote = "Private key sealed inside AndroidKeyStore",
                createdAtMs = createdAtMs
            )
        }.getOrElse {
            // Pure-JVM fallback strictly for Robolectric/unit environments without AndroidKeyStore
            val fallback = fallbackProvider ?: SoftwareEcdsaIdentityProvider(keyAlias).also {
                fallbackProvider = it
            }
            fallback.getOrCreateIdentity()
        }
    }

    override fun rotateIdentity(): DeviceIdentityInfo {
        return runCatching {
            val ks = KeyStore.getInstance(keyStoreType).apply { load(null) }
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias)
            }
            generateKeystorePair()
            createdAtMs = System.currentTimeMillis()
            getOrCreateIdentity()
        }.getOrElse {
            val fallback = fallbackProvider ?: SoftwareEcdsaIdentityProvider(keyAlias).also {
                fallbackProvider = it
            }
            fallback.rotateIdentity()
        }
    }

    override fun sign(data: ByteArray): ByteArray {
        val activeFallback = fallbackProvider
        if (activeFallback != null) {
            return activeFallback.sign(data)
        }
        val ks = KeyStore.getInstance(keyStoreType).apply { load(null) }
        val entry = ks.getEntry(keyAlias, null) as? KeyStore.PrivateKeyEntry
            ?: error("Keystore private key entry missing")
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(entry.privateKey)
        signer.update(data)
        return signer.sign()
    }

    override fun verify(
        publicKeyBase64: String,
        data: ByteArray,
        signatureBytes: ByteArray
    ): Boolean = OspCryptoUtils.verifyEcdsaSignature(publicKeyBase64, data, signatureBytes)

    private fun generateKeystorePair() {
        val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, keyStoreType)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build()
        kpg.initialize(spec)
        kpg.generateKeyPair()
        createdAtMs = System.currentTimeMillis()
    }

    companion object {
        const val DEFAULT_KEY_ALIAS = "ogshare_device_identity_v1"
    }
}

/**
 * In-memory EC P-256 provider strictly for JVM unit tests and handshake verification tests.
 */
class SoftwareEcdsaIdentityProvider(
    private val keyAlias: String = "ogshare_jvm_test_key"
) : IdentityKeyProvider {

    @Volatile
    private var keyPair = generatePair()
    @Volatile
    private var createdAtMs = System.currentTimeMillis()

    private fun generatePair() = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    override fun getOrCreateIdentity(): DeviceIdentityInfo {
        val pubBytes = keyPair.public.encoded
        val fullFp = OspCryptoUtils.sha256Hex(pubBytes)
        return DeviceIdentityInfo(
            keyAlias = keyAlias,
            algorithm = "EC P-256 (SHA256withECDSA)",
            providerLabel = "JVM Ephemeral (Test)",
            publicKeyBase64 = OspCryptoUtils.encodeBase64(pubBytes),
            fingerprintSha256 = fullFp,
            shortFingerprint = OspCryptoUtils.formatShortFingerprint(fullFp),
            hardwareBackedNote = "In-memory test key (not persisted; Android runtime uses AndroidKeyStore)",
            createdAtMs = createdAtMs
        )
    }

    override fun rotateIdentity(): DeviceIdentityInfo {
        keyPair = generatePair()
        createdAtMs = System.currentTimeMillis()
        return getOrCreateIdentity()
    }

    override fun sign(data: ByteArray): ByteArray {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private)
        signer.update(data)
        return signer.sign()
    }

    override fun verify(
        publicKeyBase64: String,
        data: ByteArray,
        signatureBytes: ByteArray
    ): Boolean = OspCryptoUtils.verifyEcdsaSignature(publicKeyBase64, data, signatureBytes)

    fun privateKeyForTestOnly(): PrivateKey = keyPair.private
}
