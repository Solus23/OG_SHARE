package com.example.core.online

import com.example.core.security.IdentityKeyProvider
import com.example.core.security.OspCryptoUtils
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.ECFieldFp
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * OG Secure for online links: ECDSA/ECDH P-256, SHA-256, HKDF and AES-256-GCM from the platform's crypto
 * providers. The byte-level contract is docs/ONLINE_PROTOCOL.md; the browser counterpart is web/online/crypto.js.
 */
object OnlineCrypto {
    private val random = SecureRandom()
    private const val URL_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

    /** URL-safe identifier with six bits of entropy per character. */
    fun randomId(length: Int): String = buildString {
        repeat(length) { append(URL_ALPHABET[random.nextInt(64)]) }
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun sha256(text: String): ByteArray = OspCryptoUtils.sha256Bytes(text.toByteArray())

    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, algorithm))
            doFinal(data)
        }

    /** RFC 5869 HKDF-SHA256 limited to one output block, which is exactly an AES-256 key. */
    fun hkdf(secret: ByteArray, salt: ByteArray, info: String): ByteArray =
        hmac(hmac(salt, secret), info.toByteArray() + 1)

    private val curve: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
    }

    fun newAgreementKey(): KeyPair =
        KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }

    /** Uncompressed point: 0x04, X, Y. */
    fun encodePoint(key: ECPublicKey): ByteArray =
        byteArrayOf(4) + fixed32(key.w.affineX) + fixed32(key.w.affineY)

    private fun fixed32(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return if (raw.size >= 32) raw.copyOfRange(raw.size - 32, raw.size) else ByteArray(32 - raw.size) + raw
    }

    /** Rejects points that are not on the curve, which would otherwise leak key material. */
    fun decodePoint(raw: ByteArray): ECPublicKey {
        if (raw.size != 65 || raw[0] != 4.toByte()) throw GeneralSecurityException("Malformed agreement key")
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        val p = (curve.curve.field as ECFieldFp).p
        val right = x.pow(3).add(curve.curve.a.multiply(x)).add(curve.curve.b).mod(p)
        if (x >= p || y >= p || y.multiply(y).mod(p) != right) throw GeneralSecurityException("Agreement key is not on the curve")
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve)) as ECPublicKey
    }

    fun agree(mine: KeyPair, theirs: ECPublicKey): ByteArray =
        KeyAgreement.getInstance("ECDH").run {
            init(mine.private)
            doPhase(theirs, true)
            generateSecret()
        }
}

/**
 * Four-message authenticated key exchange carried over signaling. h1 commits to the initiator's hello, h2 is the
 * responder's hello, h3 reveals and signs, h4 signs. The commitment stops a malicious server from searching for a
 * colliding security code.
 */
class OnlineHandshake(
    private val identity: IdentityKeyProvider,
    private val peerId: String,
    private val sessionId: String,
    val attempt: String,
    private val initiator: Boolean,
    private val inviteSecret: String?
) {
    private class Hello(val key: String, val eph: String, val nonce: String)

    private val me = identity.getOrCreateIdentity()
    private val agreement = OnlineCrypto.newAgreementKey()
    private val mine = Hello(
        key = me.publicKeyBase64,
        eph = OspCryptoUtils.encodeBase64(OnlineCrypto.encodePoint(agreement.public as ECPublicKey)),
        nonce = OnlineCrypto.hex(OnlineCrypto.randomBytes(16))
    )
    private var peer: Hello? = null
    private var commitment: String? = null
    private var transcript = ByteArray(0)
    private var secret = ByteArray(0)

    var securityCode: String? = null
        private set
    var authenticated = false
        private set

    /** True when the peer proved it holds the invitation link, which never reaches the server. */
    var inviteVerified = false
        private set

    private fun commit(hello: Hello) =
        OnlineCrypto.hex(OnlineCrypto.sha256("OSP-ONLINE-COMMIT-V1|$sessionId|${hello.key}|${hello.eph}|${hello.nonce}"))

    fun start(): Map<String, Any?> = mapOf("t" to "h1", "a" to attempt, "c" to commit(mine))

    /** Processes one message and returns the reply, or null when the exchange is finished. */
    fun receive(message: Map<String, Any?>): Map<String, Any?>? {
        val type = message["t"]
        return when {
            !initiator && type == "h1" && commitment == null -> {
                commitment = message.text("c")
                hello("h2")
            }
            initiator && type == "h2" && peer == null -> {
                derive(read(message))
                hello("h3") + prove("initiator")
            }
            !initiator && type == "h3" && commitment != null && peer == null -> {
                val hello = read(message)
                if (commit(hello) != commitment) throw GeneralSecurityException("Handshake commitment mismatch")
                derive(hello)
                check(message, "initiator")
                mapOf("t" to "h4", "a" to attempt) + prove("responder")
            }
            initiator && type == "h4" && peer != null && !authenticated -> {
                check(message, "responder")
                null
            }
            else -> throw GeneralSecurityException("Unexpected handshake message")
        }
    }

    private fun hello(type: String): Map<String, Any?> =
        mapOf("t" to type, "a" to attempt, "key" to mine.key, "eph" to mine.eph, "nonce" to mine.nonce)

    private fun read(message: Map<String, Any?>) =
        Hello(message.text("key"), message.text("eph"), message.text("nonce"))

    private fun derive(theirs: Hello) {
        if (OspCryptoUtils.sha256Hex(OspCryptoUtils.decodeBase64(theirs.key)) != peerId) {
            throw GeneralSecurityException("Peer identity does not match its device ID")
        }
        if (!theirs.nonce.matches(Regex("[0-9a-f]{32}"))) throw GeneralSecurityException("Malformed handshake nonce")
        peer = theirs
        val myId = me.fingerprintSha256
        val (first, second) = if (initiator) mine to theirs else theirs to mine
        val (firstId, secondId) = if (initiator) myId to peerId else peerId to myId
        transcript = OnlineCrypto.sha256(
            "OSP-ONLINE-KEX-V1|$sessionId|$attempt|$firstId|$secondId|${first.eph}|${second.eph}|${first.nonce}|${second.nonce}"
        )
        secret = OnlineCrypto.agree(agreement, OnlineCrypto.decodePoint(OspCryptoUtils.decodeBase64(theirs.eph)))
        securityCode = OspCryptoUtils.deriveShortVerificationCode(sessionId, firstId, secondId, first.nonce, second.nonce)
    }

    private fun proofText(role: String) =
        "OSP-ONLINE-SIG-V1|$role|${OnlineCrypto.hex(transcript)}".toByteArray()

    private fun prove(role: String): Map<String, Any?> = mapOf(
        "sig" to OspCryptoUtils.encodeBase64(identity.sign(proofText(role))),
        "mac" to inviteSecret?.let { OspCryptoUtils.encodeBase64(OnlineCrypto.hmac(it.toByteArray(), proofText(role))) }
    )

    private fun check(message: Map<String, Any?>, role: String) {
        val signature = OspCryptoUtils.decodeBase64(message.text("sig"))
        if (!identity.verify(peer!!.key, proofText(role), signature)) throw GeneralSecurityException("Peer signature is invalid")
        authenticated = true
        val mac = message["mac"] as? String
        inviteVerified = inviteSecret != null && mac != null && OspCryptoUtils.constantTimeEquals(
            OspCryptoUtils.decodeBase64(mac),
            OnlineCrypto.hmac(inviteSecret.toByteArray(), proofText(role))
        )
    }

    /** Creates the record channel for one ordered path. A label must be used at most once per handshake. */
    fun channel(label: String): RecordChannel {
        fun key(direction: String) = OnlineCrypto.hkdf(secret, transcript, "OSP-ONLINE-KEY-V1|$label|$direction")
        return if (initiator) RecordChannel(key("i2r"), key("r2i")) else RecordChannel(key("r2i"), key("i2r"))
    }
}

/** AES-256-GCM records: 8-byte big-endian sequence, then ciphertext and tag. Gaps and replays are fatal. */
class RecordChannel(sendKey: ByteArray, receiveKey: ByteArray) {
    private val sendKey = SecretKeySpec(sendKey, "AES")
    private val receiveKey = SecretKeySpec(receiveKey, "AES")
    private var sendSeq = 0L
    private var receiveSeq = 0L

    private fun cipher(mode: Int, key: SecretKeySpec, seq: Long): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(0).putLong(seq).array()))
        }

    @Synchronized
    fun seal(plain: ByteArray): ByteArray {
        val seq = sendSeq++
        val record = ByteArray(8 + plain.size + 16)
        ByteBuffer.wrap(record).putLong(seq)
        cipher(Cipher.ENCRYPT_MODE, sendKey, seq).doFinal(plain, 0, plain.size, record, 8)
        return record
    }

    @Synchronized
    fun open(record: ByteArray): ByteArray {
        if (record.size < 24) throw GeneralSecurityException("Truncated record")
        if (ByteBuffer.wrap(record).long != receiveSeq) throw GeneralSecurityException("Record replayed or missing")
        return cipher(Cipher.DECRYPT_MODE, receiveKey, receiveSeq++).doFinal(record, 8, record.size - 8)
    }
}
