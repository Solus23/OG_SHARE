package com.example.core.protocol

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.net.URI
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.UUID

/**
 * OG Share Protocol (OSP) v1.0.0 — transport-independent, versioned schema definitions.
 * Discovery payloads strictly exclude permanent keys or long-lived secrets.
 */
object OspProtocol {
    const val PROTOCOL_NAME = "OSP"
    const val PROTOCOL_VERSION = "1.0.0"
    const val MDNS_SERVICE_TYPE = "_ogshare._tcp."
    const val URI_SCHEME = "ogshare"
    private const val MAX_FILE_NAME_LENGTH = 180 // The desktop apps cut longer names.
    private const val MAX_FILE_NAME_BYTES = 200
    private const val MAX_EXTENSION_LENGTH = 16

    val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    private val secureRandom = SecureRandom()

    fun generateShortToken(bytes: Int = 6): String {
        val buf = ByteArray(bytes)
        secureRandom.nextBytes(buf)
        return buf.joinToString("") { "%02X".format(it) }
    }

    fun generateRoomCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString {
            repeat(6) {
                if (it == 3) append('-')
                append(alphabet[secureRandom.nextInt(alphabet.length)])
            }
        }
    }

    /**
     * Safe filename sanitizer blocking path traversal, null bytes, and reserved filesystem symbols.
     */
    fun sanitizeFileName(raw: String): String {
        val base = raw
            .replace('\\', '/')
            .substringAfterLast('/')
            .replace(Regex("[\\u0000-\\u001F<>:\"/|?*]"), "_")
            .trim()
            .trimStart('.')
        return if (base.isEmpty()) "shared_file.bin" else shortenFileName(base)
    }

    /**
     * Android limits a name to 255 bytes, not characters, so a long name in Hindi or Japanese reaches it early.
     * Shortens the part before the extension, which decides how the file opens. Leaves room for additions such as " (1)".
     * A code made from the full name keeps "… part 1" and "… part 2" apart: local sharing replaces files of the same name.
     */
    private fun shortenFileName(name: String): String {
        if (name.length <= MAX_FILE_NAME_LENGTH && name.toByteArray().size <= MAX_FILE_NAME_BYTES) return name
        val dot = name.lastIndexOf('.')
        val extension = if (dot > 0 && name.length - dot <= MAX_EXTENSION_LENGTH) name.substring(dot) else ""
        val stem = name.dropLast(extension.length)
        val ending = "~" + name.hashCode().toUInt().toString(16).padStart(8, '0') + extension
        val limit = MAX_FILE_NAME_BYTES - ending.toByteArray().size
        var bytes = 0
        var end = 0
        while (end < stem.length) { // By code point, so an emoji is never cut in half.
            val next = stem.offsetByCodePoints(end, 1)
            bytes += stem.substring(end, next).toByteArray().size
            if (bytes > limit || next + ending.length > MAX_FILE_NAME_LENGTH) break
            end = next
        }
        return stem.substring(0, end).trimEnd() + ending
    }

    fun buildPairingUri(
        deviceId: String,
        deviceName: String,
        token: String,
        host: String?,
        port: Int = 47821,
        expiresAtEpochSec: Long
    ): String {
        val shortName = URLEncoder.encode(deviceName.take(18), "UTF-8")
        val shortId = deviceId.take(8)
        val hostPart = if (!host.isNullOrBlank()) "&h=$host:$port" else ""
        return "$URI_SCHEME://p?v=1&id=$shortId&n=$shortName&t=$token&e=$expiresAtEpochSec$hostPart"
    }

    fun parsePairingUri(raw: String): Result<ParsedPairingUri> = runCatching {
        val uri = URI(raw.trim())
        require(uri.scheme == URI_SCHEME) { "Unsupported URI scheme: ${uri.scheme}" }
        val params = uri.rawQuery.orEmpty()
            .split("&")
            .filter { it.contains("=") }
            .associate {
                val (k, v) = it.split("=", limit = 2)
                k to java.net.URLDecoder.decode(v, "UTF-8")
            }
        val token = params["t"] ?: error("Missing pairing token")
        require(token.length >= 6) { "Pairing token too short" }
        val id = params["id"] ?: error("Missing device id")
        val name = params["n"]?.ifBlank { "OG Device" } ?: "OG Device"
        val expiresAt = params["e"]?.toLongOrNull() ?: 0L
        val hostPort = params["h"]
        ParsedPairingUri(
            version = params["v"] ?: "1",
            deviceIdPrefix = id,
            deviceName = name,
            ephemeralToken = token,
            expiresAtEpochSec = expiresAt,
            endpoint = hostPort
        )
    }

    fun manifestToJson(manifest: OspTransferManifest): String {
        return moshi.adapter(OspTransferManifest::class.java).indent("  ").toJson(manifest)
    }

    fun advertisementToJson(ad: OspDeviceAdvertisement): String {
        return moshi.adapter(OspDeviceAdvertisement::class.java).indent("  ").toJson(ad)
    }

    fun manifestFromJson(json: String): OspTransferManifest? {
        return moshi.adapter(OspTransferManifest::class.java).fromJson(json)
    }
}

data class ParsedPairingUri(
    val version: String,
    val deviceIdPrefix: String,
    val deviceName: String,
    val ephemeralToken: String,
    val expiresAtEpochSec: Long,
    val endpoint: String?
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean {
        return expiresAtEpochSec > 0L && nowEpochSec > expiresAtEpochSec
    }
}

@JsonClass(generateAdapter = true)
data class OspDeviceAdvertisement(
    val protocol: String = OspProtocol.PROTOCOL_NAME,
    val version: String = OspProtocol.PROTOCOL_VERSION,
    val deviceId: String,
    val displayName: String,
    val platform: String = "android",
    val osVersion: String,
    val capabilities: List<String> = listOf(
        "OSP_V1",
        "HYPERSPLIT_PLAN",
        "HYPERVERIFY_SHA256",
        "QR_PAIR_V1"
    ),
    val port: Int = 47821,
    val discoveredAtMs: Long = System.currentTimeMillis()
)

@JsonClass(generateAdapter = true)
data class OspChunkDescriptor(
    val index: Int,
    val byteOffset: Long,
    val byteLength: Long,
    val completed: Boolean = false
)

@JsonClass(generateAdapter = true)
data class OspTransferManifest(
    val protocol: String = OspProtocol.PROTOCOL_NAME,
    val version: String = OspProtocol.PROTOCOL_VERSION,
    val transferId: String = UUID.randomUUID().toString(),
    val fileName: String,
    val mimeType: String,
    val totalSizeBytes: Long,
    val chunkSizeBytes: Long,
    val chunkCount: Int,
    val sha256Hex: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val chunks: List<OspChunkDescriptor>
)

@JsonClass(generateAdapter = true)
data class OspResumeState(
    val transferId: String,
    val completedChunkIndices: Set<Int>,
    val totalChunks: Int,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val missingChunkIndices: List<Int>
        get() = (0 until totalChunks).filter { it !in completedChunkIndices }

    val progressFraction: Float
        get() = if (totalChunks <= 0) 0f else completedChunkIndices.size.toFloat() / totalChunks
}

@JsonClass(generateAdapter = true)
data class OspGroupSession(
    val sessionId: String = UUID.randomUUID().toString(),
    val roomCode: String,
    val hostDeviceId: String,
    val hostDisplayName: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val maxParticipants: Int = 8,
    val approvalRequired: Boolean = true
)
