package com.example.core.online

import com.example.core.security.IdentityKeyProvider
import com.example.core.security.OspCryptoUtils
import com.example.core.transport.OspTransportRoute
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** WebRTC behind an interface: the Android implementation is WebRtcConnector; tests run without one. */
interface DirectConnector {
    class IceServer(val urls: List<String>, val username: String?, val credential: String?)

    interface Listener {
        fun onCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int)
        fun onOpen()
        fun onMessage(channel: Int, bytes: ByteArray)

        /** The connection failed or dropped; no further callbacks follow. */
        fun onClosed()
    }

    interface Connection {
        suspend fun createOffer(): String
        suspend fun acceptOffer(sdp: String): String
        suspend fun acceptAnswer(sdp: String)
        fun addCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int)

        /** Suspends while the channel's send buffer is full. */
        suspend fun send(channel: Int, bytes: ByteArray)
        suspend fun usesTurn(): Boolean
        fun close()
    }

    /** Opens a peer connection with [channels] pre-negotiated ordered data channels, ids starting at 0. */
    fun open(iceServers: List<IceServer>, channels: Int, listener: Listener): Connection
}

enum class OnlineLinkState { CONNECTING, CONNECTED, WAITING, FAILED, CLOSED }

/** One ordered, encrypted stream over a data channel or a relay socket. */
internal class Lane(private val records: RecordChannel, private val transmit: suspend (ByteArray) -> Unit) {
    private val order = Mutex()

    suspend fun send(plain: ByteArray) = order.withLock { transmit(records.seal(plain)) }
    fun open(record: ByteArray): ByteArray = records.open(record)
}

/**
 * Encrypted link to one peer: handshake over signaling, then WebRTC, then the relay when a direct path is
 * impossible. Reconnects by itself while the session lasts. Confined to [scope]'s single thread.
 */
internal class OnlineLink(
    private val scope: CoroutineScope,
    private val signal: OnlineSignal,
    private val network: OnlineNetwork,
    private val direct: DirectConnector?,
    private val relayBase: () -> String,
    private val identity: IdentityKeyProvider,
    private val sessionId: String,
    private val peerId: String,
    private val inviteSecret: String?,
    private val peerSupportsDirect: Boolean,
    private val allowRelay: Boolean,
    private val listener: Listener
) {
    interface Listener {
        fun onLinkState(state: OnlineLinkState)
        suspend fun onControl(message: Map<String, Any?>)
        fun onData(plain: ByteArray)
    }

    private class Attempt(val id: String, val handshake: OnlineHandshake) {
        val startedAt = System.nanoTime()
        val ready = CompletableDeferred<Unit>()
        var signalRecords: RecordChannel? = null
        var connection: DirectConnector.Connection? = null
        var directTimer: Job? = null

        /** Candidates found before our SDP was sent; null once it is on its way. */
        var heldCandidates: ArrayList<Map<String, Any?>>? = ArrayList()
        val relaySockets = ArrayList<OnlineNetwork.Socket>()
        var relayRequested = false
        var relayStarted = false
        var lanes: List<Lane> = emptyList()
        val inbound = ArrayList<Channel<ByteArray>>()
        val jobs = ArrayList<Job>()
        var greeted: String? = null
        var heard: String? = null
    }

    private val initiator = identity.getOrCreateIdentity().fingerprintSha256 < peerId
    private var attempt: Attempt? = null
    private var timer: Job? = null
    private var retryJob: Job? = null
    private var failures = 0
    private var peerOnline = true
    private val inbox = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val inboxJob = scope.launch {
        for (step in inbox) {
            try {
                step()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lost(error.message)
            }
        }
    }

    var state = OnlineLinkState.CONNECTING
        private set
    var route: OspTransportRoute? = null
        private set
    var error: String? = null
        private set
    var securityCode: String? = null
        private set
    var inviteVerified = false
        private set
    var lanes: List<Lane> = emptyList()
        private set

    private fun update(next: OnlineLinkState, reason: String? = null) {
        error = reason
        if (state == next && reason == null) return
        state = next
        listener.onLinkState(next)
    }

    private fun signalPeer(message: Map<String, Any?>) =
        signal.send("ICE_HINT", sessionId, mapOf("to" to peerId, "data" to OnlineJson.encode(message)))

    private fun start() {
        if (state == OnlineLinkState.CLOSED) return
        teardown()
        update(OnlineLinkState.CONNECTING)
        if (initiator) signalPeer(begin(OnlineCrypto.randomId(12)).handshake.start()) else signalPeer(mapOf("t" to "want"))
        expect(HANDSHAKE_TIMEOUT_MS, "The other device did not answer")
    }

    private fun begin(id: String): Attempt =
        Attempt(id, OnlineHandshake(identity, peerId, sessionId, id, initiator, inviteSecret)).also { attempt = it }

    private fun expect(timeoutMs: Long, message: String) {
        timer?.cancel()
        timer = scope.launch {
            delay(timeoutMs)
            lost(message)
        }
    }

    fun receiveSignal(data: String) {
        inbox.trySend { handleSignal(OnlineJson.decode(data)) }
    }

    /** The peer asked for the relay. Queued behind any handshake step that is still running. */
    fun receiveTicket(ticket: String) {
        inbox.trySend { openRelay(ticket) }
    }

    private suspend fun handleSignal(message: Map<String, Any?>) {
        if (state == OnlineLinkState.CLOSED) return
        val type = message.text("t")
        if (type == "want") {
            val busy = attempt?.let { state == OnlineLinkState.CONNECTING && System.nanoTime() - it.startedAt < 2_000_000_000L } ?: false
            if (initiator && !busy) start()
            return
        }
        if (type == "h1") {
            if (initiator) return
            teardown()
            update(OnlineLinkState.CONNECTING)
            begin(message.text("a"))
            expect(HANDSHAKE_TIMEOUT_MS, "The other device stopped answering")
        }
        val current = attempt ?: return
        if (message["a"] != current.id) return // Left over from an earlier attempt.
        if (type == "s") {
            val records = current.signalRecords ?: return
            val inner = OnlineJson.decode(String(records.open(OspCryptoUtils.decodeBase64(message.text("d")))))
            return orRelay(current) { handleNegotiation(current, inner) }
        }
        val reply = current.handshake.receive(message)
        if (current.handshake.authenticated) {
            current.signalRecords = current.handshake.channel("signal")
            securityCode = current.handshake.securityCode
            inviteVerified = inviteVerified || current.handshake.inviteVerified
        }
        reply?.let(::signalPeer)
        if (current.handshake.authenticated) orRelay(current) { choosePath(current) }
    }

    private fun negotiate(current: Attempt, message: Map<String, Any?>) {
        if (attempt !== current) return
        val record = current.signalRecords!!.seal(OnlineJson.encode(message).toByteArray())
        signalPeer(mapOf("t" to "s", "a" to current.id, "d" to OspCryptoUtils.encodeBase64(record)))
    }

    /** WebRTC can also fail with an exception. The relay does not need it. */
    private suspend fun orRelay(current: Attempt, step: suspend () -> Unit) {
        try {
            step()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (attempt !== current || current.relayStarted) return
            dropDirect(current)
            if (initiator) requestRelay(current) // Otherwise the other side asks for it once its own attempt times out.
        }
    }

    private suspend fun choosePath(current: Attempt) {
        if (direct == null || !peerSupportsDirect) {
            if (initiator) requestRelay(current) else expect(RELAY_TIMEOUT_MS, "No route to the other device")
            return
        }
        expect(DIRECT_TIMEOUT_MS + RELAY_TIMEOUT_MS, "No route to the other device")
        val servers = signal.welcome.objects("iceServers").map { server ->
            DirectConnector.IceServer(
                urls = (server["urls"] as? List<*>).orEmpty().filterIsInstance<String>(),
                username = server["username"] as? String,
                credential = server["credential"] as? String
            )
        }
        lateinit var connection: DirectConnector.Connection
        // Lane 0 carries control messages so they never wait behind bulk data.
        val directLanes = List(2) { index ->
            Lane(current.handshake.channel("direct|$index")) { record -> connection.send(index, record) }
        }
        val inbound = receivers(current, "direct", directLanes)
        fun post(action: suspend () -> Unit) {
            scope.launch { if (attempt === current && !current.relayStarted) action() }
        }
        connection = direct.open(servers, directLanes.size, object : DirectConnector.Listener {
            override fun onCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int) = post {
                val message = mapOf("k" to "ice", "candidate" to candidate, "sdpMid" to sdpMid, "sdpMLineIndex" to sdpMLineIndex)
                current.heldCandidates?.add(message) ?: negotiate(current, message)
            }

            override fun onOpen() = post { greet(current, "direct", directLanes) }
            override fun onMessage(channel: Int, bytes: ByteArray) {
                inbound.getOrNull(channel)?.trySend(bytes)
            }

            override fun onClosed() = post {
                if (state == OnlineLinkState.CONNECTED) lost("The direct connection dropped")
                else if (initiator) requestRelay(current)
            }
        })
        current.connection = connection
        if (initiator) {
            current.directTimer = scope.launch {
                delay(DIRECT_TIMEOUT_MS)
                if (attempt === current && state != OnlineLinkState.CONNECTED) scope.launch { requestRelay(current) }
            }
            describe(current, "offer", connection.createOffer())
        }
    }

    /** The peer can only use candidates once it knows our session description. */
    private fun describe(current: Attempt, type: String, sdp: String) {
        negotiate(current, mapOf("k" to "sdp", "type" to type, "sdp" to sdp))
        current.heldCandidates?.forEach { negotiate(current, it) }
        current.heldCandidates = null
    }

    private suspend fun handleNegotiation(current: Attempt, message: Map<String, Any?>) {
        val connection = current.connection ?: return
        when (message["k"]) {
            "sdp" -> if (message["type"] == "offer") {
                describe(current, "answer", connection.acceptOffer(message.text("sdp")))
            } else {
                connection.acceptAnswer(message.text("sdp"))
            }
            "ice" -> connection.addCandidate(message.text("candidate"), message["sdpMid"] as? String, message.int("sdpMLineIndex"))
        }
    }

    private fun dropDirect(current: Attempt) {
        current.directTimer?.cancel()
        current.connection?.close()
        current.connection = null
    }

    private suspend fun requestRelay(current: Attempt) {
        if (attempt !== current || current.relayStarted || current.relayRequested) return
        current.relayRequested = true
        try {
            if (!allowRelay) throw OnlineException("RELAY_NOT_ALLOWED", "A direct connection is not possible on this network and relay is turned off")
            dropDirect(current)
            val reply = signal.request("REQUEST_RELAY", sessionId, mapOf("to" to peerId))
            if (attempt === current) openRelay(reply.payload.text("ticket"))
        } catch (error: OnlineException) {
            if (attempt === current) lost(error.message)
        }
    }

    private fun openRelay(ticket: String) {
        val current = attempt ?: return
        if (!current.handshake.authenticated || current.relayStarted) return
        current.relayStarted = true
        dropDirect(current)
        update(OnlineLinkState.CONNECTING)
        expect(RELAY_TIMEOUT_MS, "The encrypted relay did not connect")
        val sockets = arrayOfNulls<OnlineNetwork.Socket>(RELAY_DATA_LANES + 1)
        val relayLanes = List(sockets.size) { index ->
            Lane(current.handshake.channel("relay|$index")) { record ->
                // Dropping a record would silently break the sequence, so a missing socket is an error.
                (sockets[index] ?: throw OnlineException("NETWORK", "The encrypted relay closed")).send(record)
            }
        }
        val inbound = receivers(current, "relay", relayLanes)
        var open = 0
        relayLanes.indices.forEach { index ->
            network.open("${relayBase()}/v1/relay", object : OnlineNetwork.Listener {
                private fun post(action: () -> Unit) {
                    scope.launch { if (attempt === current) action() }
                }

                override fun onOpen(socket: OnlineNetwork.Socket) {
                    scope.launch {
                        if (attempt !== current) return@launch socket.close()
                        sockets[index] = socket
                        current.relaySockets += socket
                        socket.send(OnlineJson.encode(mapOf("ticket" to ticket, "lane" to index)))
                    }
                }

                override fun onText(text: String) = post { if (++open == relayLanes.size) greet(current, "relay", relayLanes) }
                override fun onBinary(bytes: ByteArray) {
                    inbound[index].trySend(bytes)
                }

                override fun onClosed(code: Int) = post {
                    lost(if (code == 4429) "The relay data allowance is used up" else "The encrypted relay closed")
                }
            })
        }
    }

    /** One coroutine per lane keeps records in order while lanes stay independent. */
    private fun receivers(current: Attempt, path: String, lanes: List<Lane>): List<Channel<ByteArray>> =
        lanes.mapIndexed { index, lane ->
            // Unbounded, yet limited in practice: the sender stops after a fixed window of unacknowledged blocks.
            val queue = Channel<ByteArray>(Channel.UNLIMITED)
            current.inbound += queue
            current.jobs += scope.launch {
                try {
                    for (record in queue) receive(current, path, index, lane.open(record))
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (attempt === current) lost(error.message)
                }
            }
            queue
        }

    private suspend fun receive(current: Attempt, path: String, index: Int, plain: ByteArray) {
        if (plain.isEmpty()) throw OnlineException("BAD_REQUEST", "Empty record")
        val type = plain[0].toInt()
        fun message() = OnlineJson.decode(String(plain, 1, plain.size - 1))
        if (type == 0 && index == 0 && current.heard != path) {
            if (message()["t"] != "hello") throw OnlineException("BAD_REQUEST", "Expected hello")
            current.heard = path
            if (current.greeted == path) connected(current, path)
            return
        }
        current.ready.await() // The peer may already be sending while this side finishes connecting.
        if (attempt !== current) return
        when {
            type == 1 && index > 0 -> listener.onData(plain)
            type == 0 && index == 0 -> listener.onControl(message())
            else -> throw OnlineException("BAD_REQUEST", "Unknown record type")
        }
    }

    /** Both sides must exchange an encrypted hello before the link counts as connected. */
    private fun greet(current: Attempt, path: String, lanes: List<Lane>) {
        if (attempt !== current || current.greeted == path) return
        current.greeted = path
        current.lanes = lanes
        scope.launch {
            runCatching { lanes[0].send(controlRecord(mapOf("t" to "hello", "v" to 1))) }
            if (current.heard == path) connected(current, path)
        }
    }

    private suspend fun connected(current: Attempt, path: String) {
        if (attempt !== current || current.ready.isCompleted) return
        // A TURN server also counts as relayed: never present it as a direct connection.
        val relayed = path == "relay" || current.connection?.usesTurn() == true
        if (attempt !== current || current.greeted != path || current.ready.isCompleted) return
        timer?.cancel()
        current.directTimer?.cancel()
        failures = 0
        lanes = current.lanes
        route = if (relayed) OspTransportRoute.ENCRYPTED_RELAY else OspTransportRoute.DIRECT_WAN
        update(OnlineLinkState.CONNECTED)
        current.ready.complete(Unit)
    }

    private fun teardown() {
        timer?.cancel()
        retryJob?.cancel()
        val current = attempt
        attempt = null
        lanes = emptyList()
        route = null
        current ?: return
        dropDirect(current)
        current.relaySockets.forEach { it.close() }
        current.inbound.forEach { it.close() }
        current.jobs.forEach { it.cancel() }
    }

    /** Drops the current attempt and schedules another one while the peer is reachable. */
    fun lost(reason: String?) {
        if (state == OnlineLinkState.CLOSED) return
        val message = reason ?: "The connection dropped"
        val previous = timer
        timer = null
        teardown()
        failures++
        if (!peerOnline || signal.state != OnlineServerState.ONLINE) {
            update(OnlineLinkState.WAITING, message)
        } else {
            update(if (failures >= 3) OnlineLinkState.FAILED else OnlineLinkState.CONNECTING, message)
            val wait = minOf(15_000L, 500L shl minOf(failures, 5))
            retryJob = scope.launch {
                delay(wait)
                scope.launch { start() }
            }
        }
        previous?.cancel() // Last, because this may be running inside that timer.
    }

    /** The peer or our own signaling came back, or went away. A working direct link is left alone. */
    fun reachable(online: Boolean) {
        peerOnline = online
        if (state == OnlineLinkState.CLOSED || state == OnlineLinkState.CONNECTED) return
        if (online && signal.state == OnlineServerState.ONLINE) {
            failures = 0
            start()
        } else {
            teardown()
            update(OnlineLinkState.WAITING)
        }
    }

    suspend fun sendControl(message: Map<String, Any?>): Boolean {
        val lane = lanes.firstOrNull() ?: return false
        return runCatching { lane.send(controlRecord(message)) }.isSuccess
    }

    fun close() {
        teardown()
        update(OnlineLinkState.CLOSED)
        inboxJob.cancel()
    }

    private fun controlRecord(message: Map<String, Any?>) = byteArrayOf(0) + OnlineJson.encode(message).toByteArray()

    private companion object {
        const val HANDSHAKE_TIMEOUT_MS = 10_000L
        const val DIRECT_TIMEOUT_MS = 12_000L
        const val RELAY_TIMEOUT_MS = 15_000L
        const val RELAY_DATA_LANES = 4
    }
}
