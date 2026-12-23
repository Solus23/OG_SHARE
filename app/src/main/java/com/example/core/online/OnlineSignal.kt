package com.example.core.online

import com.example.core.protocol.OspProtocol
import com.example.core.security.IdentityKeyProvider
import com.example.core.security.OspCryptoUtils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.net.URI
import kotlin.random.Random

/** An error whose message can be shown to the user. */
class OnlineException(val code: String, message: String) : Exception(message)

internal object OnlineJson {
    private val adapter = OspProtocol.moshi.adapter(Any::class.java)

    fun encode(value: Map<String, Any?>): String = adapter.toJson(value)

    @Suppress("UNCHECKED_CAST")
    fun decode(text: String): Map<String, Any?> =
        adapter.fromJson(text) as? Map<String, Any?> ?: throw OnlineException("BAD_REQUEST", "Malformed message")
}

internal fun Map<String, Any?>.text(key: String): String =
    this[key] as? String ?: throw OnlineException("BAD_REQUEST", "Missing field $key")

internal fun Map<String, Any?>.long(key: String): Long {
    val value = (this[key] as? Number)?.toDouble() ?: throw OnlineException("BAD_REQUEST", "Missing field $key")
    if (value != Math.floor(value) || Math.abs(value) > 9.007199254740991E15) throw OnlineException("BAD_REQUEST", "Invalid field $key")
    return value.toLong()
}

internal fun Map<String, Any?>.int(key: String): Int = Math.toIntExact(long(key))

@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.obj(key: String): Map<String, Any?> = this[key] as? Map<String, Any?> ?: emptyMap()

@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.objects(key: String): List<Map<String, Any?>> =
    (this[key] as? List<*>)?.filterIsInstance<Map<*, *>>() as? List<Map<String, Any?>> ?: emptyList()

/** Network access behind an interface so the protocol can be exercised without Android. */
interface OnlineNetwork {
    interface Socket {
        fun send(text: String)
        fun send(bytes: ByteArray)
        fun close()
    }

    interface Listener {
        fun onOpen(socket: Socket)
        fun onText(text: String)
        fun onBinary(bytes: ByteArray)
        fun onClosed(code: Int)
    }

    /** Returns the status code and body. */
    suspend fun request(method: String, url: String, token: String?, body: String?): Pair<Int, String>

    /** Callbacks may arrive on any thread; onClosed is always the last one. */
    fun open(url: String, listener: Listener)
}

enum class OnlineServerState { OFF, CONNECTING, ONLINE, REPLACED }

/**
 * Backend access: device sign-in, REST calls and the self-healing signaling socket.
 * Every member must be used from [scope], which is confined to one thread.
 */
internal class OnlineSignal(
    private val scope: CoroutineScope,
    private val network: OnlineNetwork,
    private val identity: IdentityKeyProvider,
    signalingUrl: URI,
    private val device: Map<String, Any?>,
    private val onState: (OnlineServerState) -> Unit,
    private val onMessage: (type: String, sessionId: String, payload: Map<String, Any?>) -> Unit
) {
    private val secure = signalingUrl.scheme.equals("wss", ignoreCase = true)
    val authority: String = signalingUrl.rawAuthority
    private val httpBase = "${if (secure) "https" else "http"}://$authority"
    val socketBase = "${if (secure) "wss" else "ws"}://$authority"

    private var token: String? = null
    private var socket: OnlineNetwork.Socket? = null
    private var generation = 0
    private var retries = 0
    private var retryJob: Job? = null
    private var pingJob: Job? = null
    private var nextId = 0
    private val pending = HashMap<String, CompletableDeferred<Reply>>()

    class Reply(val type: String, val sessionId: String, val payload: Map<String, Any?>)

    var state = OnlineServerState.OFF
        private set
    /** Why the server is unreachable, while [state] is CONNECTING. */
    var problem: String? = null
        private set
    var welcome: Map<String, Any?> = emptyMap()
        private set

    private fun update(next: OnlineServerState) {
        if (state == next) return
        state = next
        onState(next)
    }

    suspend fun call(method: String, path: String, body: Map<String, Any?>? = null): Map<String, Any?> {
        val (status, text) = network.request(method, httpBase + path, token, body?.let(OnlineJson::encode))
        val data = if (text.isBlank()) emptyMap() else runCatching { OnlineJson.decode(text) }.getOrDefault(emptyMap())
        if (status !in 200..299) {
            val error = data.obj("error")
            throw OnlineException(error["code"] as? String ?: "INTERNAL", error["message"] as? String ?: "Server answered $status")
        }
        return data
    }

    private suspend fun signIn() {
        token = null
        val me = identity.getOrCreateIdentity()
        val challenge = call("POST", "/v1/auth/challenge").text("challenge")
        val signature = identity.sign("OSP-ONLINE-AUTH-V1|$authority|$challenge|${me.fingerprintSha256}".toByteArray())
        token = call(
            "POST", "/v1/auth/register",
            device + mapOf(
                "publicKeyBase64" to me.publicKeyBase64,
                "challenge" to challenge,
                "signatureBase64" to OspCryptoUtils.encodeBase64(signature)
            )
        ).text("accessToken")
    }

    fun connect() {
        if (state == OnlineServerState.ONLINE || state == OnlineServerState.CONNECTING) return
        update(OnlineServerState.CONNECTING)
        open()
    }

    private fun open() {
        val mine = ++generation
        scope.launch {
            try {
                if (token == null) signIn()
            } catch (error: Exception) {
                if (mine == generation) {
                    problem = if (error is OnlineException) error.message else "The server could not be reached"
                    retry()
                }
                return@launch
            }
            if (mine != generation) return@launch
            network.open("$socketBase/v1/signal", object : OnlineNetwork.Listener {
                private fun post(action: () -> Unit) {
                    scope.launch { if (mine == generation) action() }
                }

                override fun onOpen(socket: OnlineNetwork.Socket) = post {
                    this@OnlineSignal.socket = socket
                    socket.send(encode("HELLO", "-", mapOf("accessToken" to token)))
                }

                override fun onText(text: String) = post { receive(text) }
                override fun onBinary(bytes: ByteArray) = Unit
                override fun onClosed(code: Int) = post { dropped(code) }
            })
        }
    }

    private fun receive(text: String) {
        val message = runCatching { OnlineJson.decode(text) }.getOrNull() ?: return
        val type = message["type"] as? String ?: return
        val payload = message.obj("payload")
        if (type == "WELCOME") {
            welcome = payload
            problem = null
            retries = 0
            pingJob = scope.launch {
                while (true) {
                    delay(20_000)
                    try {
                        request("PING")
                    } catch (_: OnlineException) {
                        socket?.close()
                    }
                }
            }
            return update(OnlineServerState.ONLINE)
        }
        val sessionId = message["sessionId"] as? String ?: "-"
        val waiting = (message["requestId"] as? String)?.let(pending::remove)
        when {
            waiting == null -> onMessage(type, sessionId, payload)
            type == "ERROR" -> waiting.completeExceptionally(
                OnlineException(payload["code"] as? String ?: "INTERNAL", payload["message"] as? String ?: "Something went wrong")
            )
            else -> waiting.complete(Reply(type, sessionId, payload))
        }
    }

    private fun dropped(code: Int) {
        socket = null
        pingJob?.cancel()
        val interrupted = pending.values.toList()
        pending.clear()
        interrupted.forEach { it.completeExceptionally(OnlineException("OFFLINE", "The server connection was interrupted")) }
        if (code == 4401) token = null
        problem = "The server connection was lost"
        // Another instance took over this identity; fighting over it would loop forever.
        if (code == 4409) return update(OnlineServerState.REPLACED)
        retry()
    }

    private fun retry() {
        if (state == OnlineServerState.CONNECTING) onState(state) else update(OnlineServerState.CONNECTING)
        val wait = minOf(30_000L, 500L shl minOf(retries++, 6))
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(wait / 2 + Random.nextLong(wait / 2))
            open()
        }
    }

    private fun encode(type: String, sessionId: String, payload: Map<String, Any?>, extra: Map<String, Any?> = emptyMap()) =
        OnlineJson.encode(
            mapOf(
                "protocol" to OspProtocol.PROTOCOL_NAME,
                "version" to OspProtocol.PROTOCOL_VERSION,
                "type" to type,
                "sessionId" to sessionId,
                "timestampMs" to System.currentTimeMillis(),
                "payload" to payload
            ) + extra
        )

    fun send(type: String, sessionId: String, payload: Map<String, Any?>) {
        if (state == OnlineServerState.ONLINE) socket?.send(encode(type, sessionId, payload))
    }

    suspend fun request(
        type: String,
        sessionId: String = "-",
        payload: Map<String, Any?> = emptyMap(),
        oneTimeToken: String? = null
    ): Reply {
        val active = socket
        if (state != OnlineServerState.ONLINE || active == null) throw OnlineException("OFFLINE", "Not connected to the OG Share server")
        val id = (++nextId).toString()
        val reply = CompletableDeferred<Reply>()
        pending[id] = reply
        active.send(encode(type, sessionId, payload, mapOf("requestId" to id, "oneTimeToken" to oneTimeToken)))
        return try {
            withTimeout(10_000) { reply.await() }
        } catch (_: TimeoutCancellationException) {
            throw OnlineException("OFFLINE", "The server did not answer in time")
        } finally {
            pending.remove(id)
        }
    }

    fun close() {
        generation++
        retryJob?.cancel()
        pingJob?.cancel()
        socket?.close()
        socket = null
        pending.values.toList().forEach { it.completeExceptionally(OnlineException("OFFLINE", "Online mode was turned off")) }
        pending.clear()
        update(OnlineServerState.OFF)
    }
}
