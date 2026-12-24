package com.example.core.online

import com.example.core.security.IdentityKeyProvider
import com.example.core.transport.OspTransportRoute
import com.example.core.transport.OspTransportType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI

enum class OnlineRole { HOST, CO_HOST, SENDER, VIEWER }

/** Contents of an invitation link. The secret stays between the two devices; the server never sees it. */
data class OnlineInvite(val sessionId: String, val token: String, val secret: String) {
    fun toUri(webUrl: String?): String {
        val base = if (webUrl.isNullOrBlank()) APP_URI else "${webUrl.trimEnd('/')}/connect"
        return "$base#s=$sessionId&t=$token&k=$secret"
    }

    companion object {
        const val APP_URI = "ogshare://online"
        private val shape = Regex("[\\w-]{6,64}")

        fun parse(text: String): OnlineInvite? {
            val fields = text.trim().substringAfter('#', "").split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            val invite = OnlineInvite(fields["s"].orEmpty(), fields["t"].orEmpty(), fields["k"].orEmpty())
            return invite.takeIf { shape.matches(it.sessionId) && shape.matches(it.token) && shape.matches(it.secret) && it.secret.length >= 22 }
        }
    }
}

data class OnlinePeerSnapshot(
    val id: String,
    val name: String,
    val platform: String,
    val role: OnlineRole,
    val link: OnlineLinkState,
    val linkError: String?,
    val route: OspTransportRoute?,
    val securityCode: String?,
    val verified: Boolean,
    val saved: Boolean,
    val sharedFileCount: Int,
    val transfers: List<OnlineTransferSnapshot>
)

data class OnlineJoinRequest(val deviceId: String, val name: String, val platform: String)

data class OnlineSessionSnapshot(
    val id: String,
    val isRoom: Boolean,
    val role: OnlineRole,
    val numericCode: String?,
    val roomCode: String?,
    val invite: OnlineInvite?,
    val inviteExpiresAtMs: Long,
    val pending: List<OnlineJoinRequest>,
    val peers: List<OnlinePeerSnapshot>
) {
    val canManage: Boolean get() = role == OnlineRole.HOST || role == OnlineRole.CO_HOST
    val inviteOpen: Boolean
        get() = canManage && numericCode != null && inviteExpiresAtMs > System.currentTimeMillis() && (isRoom || peers.isEmpty())
}

data class OnlineContact(val id: String, val name: String, val platform: String, val online: Boolean)
data class OnlineIncomingInvite(val sessionId: String, val hostDeviceId: String, val hostName: String)

data class OnlineSnapshot(
    val server: OnlineServerState = OnlineServerState.OFF,
    val serverProblem: String? = null,
    /** Website that opens invitation links, when the server announces one. */
    val webUrl: String? = null,
    val relayQuotaMb: Int? = null,
    val session: OnlineSessionSnapshot? = null,
    val waitingForApproval: Boolean = false,
    val contacts: List<OnlineContact> = emptyList(),
    val incomingInvite: OnlineIncomingInvite? = null,
    val notice: String? = null
) {
    val transferring: Boolean
        get() = session?.peers.orEmpty().any { peer ->
            peer.transfers.any { it.status == OnlineTransferStatus.ACTIVE || it.status == OnlineTransferStatus.INTERRUPTED || it.status == OnlineTransferStatus.PAUSED }
        }
}

/** Remembers verified device identities across sessions. */
interface OnlineTrustStore {
    suspend fun load(): Set<String>
    suspend fun save(deviceIds: Set<String>)
}

data class OnlineConfig(
    val signalingUrl: URI,
    val relayUrl: URI? = null,
    val deviceName: String,
    val osVersion: String,
    val platform: String = "android",
    val allowRelay: Boolean = true,
    val approvalRequired: Boolean = true
)

/**
 * OG Share online client: one session at a time, with every peer link and transfer in it. All state lives on one
 * confined thread; the UI observes [state] and calls the suspend functions from any thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnlineClient(
    private val identity: IdentityKeyProvider,
    private val network: OnlineNetwork,
    private val direct: DirectConnector?,
    private val sinks: OnlineSinkFactory,
    private val trustStore: OnlineTrustStore,
    private val config: OnlineConfig,
    private val onTransferFinished: (peerName: String, OnlineTransferSnapshot) -> Unit = { _, _ -> },
    private val confinement: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
) {
    private class Peer(val id: String, val name: String, val platform: String, var role: OnlineRole) {
        lateinit var link: OnlineLink
        lateinit var transfers: OnlineTransfers
        var confirmed = false
        val verified get() = confirmed || link.inviteVerified
    }

    private class Session(val id: String, val secret: String?) {
        var isRoom = false
        var role = OnlineRole.SENDER
        var numericCode: String? = null
        var roomCode: String? = null
        var token: String? = null
        var inviteExpiresAtMs = 0L
        var pending = emptyList<OnlineJoinRequest>()
        val peers = LinkedHashMap<String, Peer>()
    }

    private class Waiting(val sessionId: String, val invite: suspend () -> OnlineSignal.Reply, val result: CompletableDeferred<Map<String, Any?>>)

    private val scope = CoroutineScope(SupervisorJob() + confinement)
    private val _state = MutableStateFlow(OnlineSnapshot())
    val state: StateFlow<OnlineSnapshot> = _state.asStateFlow()

    private var session: Session? = null
    private var waiting: Waiting? = null
    private var opening = 0
    private val abandoning = HashSet<String>()
    private var trusted = emptySet<String>()
    private var contacts = emptyList<OnlineContact>()
    private var incoming: OnlineIncomingInvite? = null
    private var notice: String? = null
    private var ticker: Job? = null

    private val transports = listOfNotNull(
        OspTransportType.WEBRTC_DC.wireId.takeIf { direct != null },
        OspTransportType.ENCRYPTED_RELAY.wireId
    )

    private val signal = OnlineSignal(
        scope, network, identity, config.signalingUrl,
        device = mapOf(
            "displayName" to config.deviceName.take(64),
            "platform" to config.platform,
            "osVersion" to config.osVersion.take(64),
            "capabilities" to listOf("ONLINE_V1") + transports
        ),
        onState = ::serverChanged,
        onMessage = ::received
    )

    private fun publish() {
        val current = session
        _state.value = OnlineSnapshot(
            server = signal.state, serverProblem = signal.problem,
            webUrl = signal.welcome["webUrl"] as? String, relayQuotaMb = (signal.welcome["relaySessionQuotaMb"] as? Number)?.toInt(),
            session = current?.let { s ->
                OnlineSessionSnapshot(
                    id = s.id, isRoom = s.isRoom, role = s.role, numericCode = s.numericCode, roomCode = s.roomCode,
                    invite = s.token?.let { token -> s.secret?.let { OnlineInvite(s.id, token, it) } },
                    inviteExpiresAtMs = s.inviteExpiresAtMs, pending = s.pending,
                    peers = s.peers.values.map { p ->
                        OnlinePeerSnapshot(
                            id = p.id, name = p.name, platform = p.platform, role = p.role, link = p.link.state,
                            linkError = p.link.error, route = p.link.route, securityCode = p.link.securityCode,
                            verified = p.verified, saved = p.id in trusted,
                            sharedFileCount = p.transfers.sharedFileCount, transfers = p.transfers.snapshots()
                        )
                    }
                )
            },
            waitingForApproval = waiting != null, contacts = contacts, incomingInvite = incoming, notice = notice
        )
        if (current?.peers?.values.orEmpty().any { it.transfers.hasActive }) startTicker()
    }

    /** Refreshes speed and progress twice a second while something is moving. */
    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (session?.peers?.values.orEmpty().any { it.transfers.hasActive }) {
                delay(500)
                publish()
            }
        }
    }

    private suspend fun <T> confined(action: suspend () -> T): T =
        withContext(confinement) {
            try {
                action()
            } finally {
                publish()
            }
        }

    // Connection

    suspend fun connect() = confined {
        trusted = trustStore.load()
        signal.connect()
    }

    private fun serverChanged(state: OnlineServerState) {
        if (state == OnlineServerState.REPLACED) notice = "This device is online in another place. Turn online mode off and on to use it here."
        publish()
        if (state != OnlineServerState.ONLINE) return
        scope.launch {
            refreshContacts()
            session?.let { current ->
                try {
                    apply(current, signal.request("RESUME_SESSION", current.id).payload)
                } catch (error: OnlineException) {
                    if (error.code == "SESSION_NOT_FOUND") end("The session expired.")
                }
            }
            waiting?.let { wait ->
                try {
                    val reply = wait.invite()
                    if (reply.type == "SESSION_READY") wait.result.complete(reply.payload)
                } catch (error: OnlineException) {
                    if (error.code != "OFFLINE") wait.result.completeExceptionally(error)
                }
            }
            publish()
        }
    }

    /** Runs a step that opens a session. Messages for that session may arrive before it is open. */
    private suspend fun opening(step: suspend () -> Unit) {
        opening++
        try {
            step()
        } finally {
            opening--
        }
    }

    /**
     * The server still counts this device as a member of a session it no longer has, for example because the
     * user stopped waiting or the app was restarted. Leaving tells the other device instead of keeping it waiting.
     */
    private fun abandon(id: String) {
        if (opening > 0 || !abandoning.add(id)) return
        scope.launch {
            try {
                val payload = signal.request("RESUME_SESSION", id).payload
                // Leaving as the host would end a room that others are still using.
                if (payload["kind"] == "pair" || payload["role"] != "HOST") signal.request("LEAVE_SESSION", id)
            } catch (_: OnlineException) {
                // Already over.
            } finally {
                abandoning -= id
            }
        }
    }

    private fun participant() = mapOf("transports" to transports, "allowRelay" to config.allowRelay)

    // Sessions

    suspend fun createSession(room: Boolean) = confined { opening { create(room) } }

    private suspend fun create(room: Boolean) {
        leaveCurrent()
        val secret = OnlineCrypto.randomId(22) // Known only to people who see the link or QR code, never to the server.
        val reply = signal.request(
            "CREATE_SESSION", "-",
            participant() + mapOf(
                "kind" to if (room) "room" else "pair",
                "ttlSeconds" to if (room) 3600 else 600,
                "approvalRequired" to config.approvalRequired
            )
        )
        open(reply.sessionId, secret, reply.payload)
    }

    suspend fun joinWithCode(code: String) = join("-", null, null, code.trim())
    suspend fun joinWithInvite(invite: OnlineInvite) = join(invite.sessionId, invite.token, invite.secret, null)

    suspend fun acceptIncomingInvite() {
        val invite = state.value.incomingInvite ?: return
        confined { incoming = null }
        join(invite.sessionId, null, null, null)
    }

    suspend fun dismissIncomingInvite() = confined { incoming = null }

    private suspend fun join(sessionId: String, token: String?, secret: String?, code: String?) = confined { opening { enter(sessionId, token, secret, code) } }

    private suspend fun enter(sessionId: String, token: String?, secret: String?, code: String?) {
        leaveCurrent()
        val attempt = suspend {
            signal.request("JOIN_SESSION", sessionId, participant() + listOfNotNull(code?.let { "code" to it }), token)
        }
        val reply = attempt()
        if (reply.type == "SESSION_READY") {
            open(reply.sessionId, secret, reply.payload)
        } else {
            val wait = Waiting(reply.sessionId, attempt, CompletableDeferred())
            waiting = wait
            publish()
            try {
                open(reply.sessionId, secret, wait.result.await())
            } finally {
                if (waiting === wait) waiting = null
            }
        }
    }

    suspend fun cancelWaiting() = confined {
        waiting?.result?.completeExceptionally(OnlineException("CANCELLED", "Cancelled"))
    }

    private suspend fun open(id: String, secret: String?, payload: Map<String, Any?>) {
        notice = null
        val created = Session(id, secret)
        session = created
        apply(created, payload)
    }

    private fun apply(target: Session, payload: Map<String, Any?>) {
        target.isRoom = payload["kind"] == "room"
        target.role = OnlineRole.valueOf(payload.text("role"))
        target.inviteExpiresAtMs = (payload["inviteExpiresAtMs"] as? Number)?.toLong() ?: 0
        (payload["numericCode"] as? String)?.let { target.numericCode = it }
        (payload["roomCode"] as? String)?.let { target.roomCode = it }
        (payload["token"] as? String)?.let { target.token = it }
        target.pending = payload.objects("pending").map(::joinRequest)
        val present = payload.objects("peers")
        val ids = present.map { it.text("deviceId") }.toSet()
        target.peers.keys.filter { it !in ids }.forEach { dropPeer(target, it) }
        present.forEach { addPeer(target, it) }
    }

    private fun joinRequest(peer: Map<String, Any?>) =
        OnlineJoinRequest(peer.text("deviceId"), peer.text("displayName"), peer.text("platform"))

    private fun addPeer(target: Session, info: Map<String, Any?>) {
        val id = info.text("deviceId")
        val online = info["online"] == true
        val role = OnlineRole.valueOf(info.text("role"))
        target.peers[id]?.let {
            it.role = role
            return it.link.reachable(online)
        }
        val peer = Peer(id, info.text("displayName"), info.text("platform"), role)
        peer.confirmed = id in trusted
        peer.transfers = OnlineTransfers(
            scope, link = { peer.link }, sinks = sinks,
            maySend = { target.role != OnlineRole.VIEWER },
            peerMaySend = { peer.role != OnlineRole.VIEWER },
            trusted = { peer.verified },
            onFinished = { onTransferFinished(peer.name, it) },
            onChange = ::publish
        )
        peer.link = OnlineLink(
            scope, signal, network, direct,
            relayBase = { config.relayUrl?.let { "wss://${it.rawAuthority}" } ?: signal.socketBase },
            identity = identity, sessionId = target.id, peerId = id, inviteSecret = target.secret,
            peerSupportsDirect = OspTransportType.WEBRTC_DC.wireId in (info["transports"] as? List<*>).orEmpty(),
            allowRelay = config.allowRelay,
            listener = object : OnlineLink.Listener {
                override fun onLinkState(state: OnlineLinkState) {
                    // Not deferred: the peer's next offer may already be queued behind this change.
                    peer.transfers.linkChanged(state)
                    scope.launch { publish() }
                }

                override suspend fun onControl(message: Map<String, Any?>) = peer.transfers.control(message)
                override fun onData(plain: ByteArray) = peer.transfers.data(plain)
            }
        )
        target.peers[id] = peer
        peer.link.reachable(online)
    }

    private fun dropPeer(target: Session, id: String) {
        target.peers.remove(id)?.link?.close()
    }

    private fun end(reason: String?) {
        val current = session ?: return
        session = null
        current.peers.keys.toList().forEach { dropPeer(current, it) }
        notice = reason
        publish()
        scope.launch { refreshContacts() }
    }

    private suspend fun leaveCurrent() {
        val current = session ?: return
        try {
            signal.request("LEAVE_SESSION", current.id)
        } catch (_: OnlineException) {
            // Offline or already closed: the server expires the session by itself.
        }
        if (session === current) end(null)
    }

    suspend fun leave() = confined { leaveCurrent() }

    private fun received(type: String, sessionId: String, payload: Map<String, Any?>) {
        try {
            handle(type, sessionId, payload)
        } catch (error: OnlineException) {
            notice = error.message // A malformed server message must not take the client down.
        }
        publish()
    }

    private fun handle(type: String, sessionId: String, payload: Map<String, Any?>) {
        waiting?.takeIf { it.sessionId == sessionId }?.let { wait ->
            when (type) {
                "SESSION_READY" -> wait.result.complete(payload)
                "SESSION_CLOSED" -> wait.result.completeExceptionally(OnlineException("DECLINED", "The host declined this device"))
                "SESSION_EXPIRED" -> wait.result.completeExceptionally(OnlineException("EXPIRED", "The invitation has expired"))
            }
            return
        }
        when (type) {
            "SESSION_INVITE" -> {
                if (session == null) incoming = OnlineIncomingInvite(sessionId, payload.text("hostDeviceId"), payload["hostName"] as? String ?: "A saved device")
                return
            }
            "PRESENCE" -> {
                scope.launch { refreshContacts() }
                return
            }
        }
        val current = session?.takeIf { it.id == sessionId } ?: run {
            if (type == "SESSION_READY" || type == "ICE_HINT") abandon(sessionId)
            return
        }
        when (type) {
            "PEER_JOINED" -> {
                val info = payload.obj("peer")
                addPeer(current, info)
                current.pending = current.pending.filter { it.deviceId != info["deviceId"] }
            }
            "PEER_LEFT" -> dropPeer(current, payload.text("deviceId"))
            "PEER_STATE" -> current.peers[payload.text("deviceId")]?.link?.reachable(payload["online"] == true)
            "JOIN_REQUEST" -> {
                val request = joinRequest(payload.obj("peer"))
                current.pending = current.pending.filter { it.deviceId != request.deviceId } + request
            }
            "ROLE_CHANGED" -> {
                val role = OnlineRole.valueOf(payload.text("role"))
                val target = payload.text("deviceId")
                if (target == identity.getOrCreateIdentity().fingerprintSha256) current.role = role else current.peers[target]?.role = role
            }
            "ICE_HINT" -> current.peers[payload.text("from")]?.link?.receiveSignal(payload.text("data"))
            "RELAY_TICKET" -> current.peers[payload.text("peerDeviceId")]?.link?.receiveTicket(payload.text("ticket"))
            "SESSION_EXPIRED" -> end("The session expired.")
            "SESSION_CLOSED" -> end(
                when (payload["reason"]) {
                    "HOST_LEFT" -> "The host ended the session."
                    "PEER_LEFT" -> "The other device left."
                    "REMOVED" -> "The host removed this device."
                    else -> null
                }
            )
        }
    }

    // Host actions

    private fun current() = session ?: throw OnlineException("SESSION_NOT_FOUND", "There is no open session")
    private fun peer(id: String) = current().peers[id] ?: throw OnlineException("NOT_FOUND", "That device is no longer connected")

    suspend fun decide(deviceId: String, approved: Boolean, viewOnly: Boolean = false) = confined {
        val target = current()
        try {
            signal.request(
                "APPROVAL_CONFIRM", target.id,
                mapOf("deviceId" to deviceId, "approved" to approved, "role" to if (viewOnly) "VIEWER" else "SENDER")
            )
        } finally {
            target.pending = target.pending.filter { it.deviceId != deviceId }
        }
        Unit
    }

    suspend fun setRole(deviceId: String, role: OnlineRole) = confined {
        signal.request("SET_ROLE", current().id, mapOf("deviceId" to deviceId, "role" to role.name))
        Unit
    }

    suspend fun removePeer(deviceId: String) = confined {
        signal.request("REMOVE_PEER", current().id, mapOf("deviceId" to deviceId))
        Unit
    }

    // Peers and transfers

    /** The user compared the security code on both screens. */
    suspend fun confirmSecurityCode(peerId: String) = confined { peer(peerId).confirmed = true }

    suspend fun send(peerId: String, files: List<OnlineSource>): String = confined { peer(peerId).transfers.send(files) }
    suspend fun accept(peerId: String, transferId: String) = confined { peer(peerId).transfers.accept(transferId) }
    suspend fun reject(peerId: String, transferId: String) = confined { peer(peerId).transfers.reject(transferId) }
    suspend fun pause(peerId: String, transferId: String) = confined { peer(peerId).transfers.pause(transferId) }
    suspend fun resume(peerId: String, transferId: String) = confined { peer(peerId).transfers.resume(transferId) }
    suspend fun cancel(peerId: String, transferId: String) = confined { peer(peerId).transfers.cancel(transferId) }

    suspend fun shareFiles(peerId: String, files: List<OnlineSource>, ttlSeconds: Long) = confined { peer(peerId).transfers.share(files, ttlSeconds) }
    suspend fun stopSharingFiles(peerId: String) = confined { peer(peerId).transfers.unshare() }
    suspend fun browse(peerId: String): OnlineCatalog = confined { peer(peerId).transfers.browse() }
    suspend fun fetch(peerId: String, fileIds: List<String>): String = confined { peer(peerId).transfers.fetch(fileIds) }

    // Contacts: remembered as verified identities, so later sessions need no code comparison.

    private suspend fun refreshContacts() {
        contacts = try {
            signal.call("GET", "/v1/contacts").objects("contacts").map {
                OnlineContact(it.text("id"), it.text("displayName"), it.text("platform"), it["online"] == true)
            }
        } catch (_: OnlineException) {
            contacts
        } catch (_: java.io.IOException) {
            contacts
        }
        publish()
    }

    suspend fun saveContact(peerId: String) = confined {
        if (!peer(peerId).verified) throw OnlineException("UNVERIFIED", "Verify the security code before saving this device")
        signal.call("PUT", "/v1/contacts/$peerId")
        trusted = trusted + peerId
        trustStore.save(trusted)
        refreshContacts()
    }

    suspend fun removeContact(deviceId: String) = confined {
        signal.call("DELETE", "/v1/contacts/$deviceId")
        trusted = trusted - deviceId
        trustStore.save(trusted)
        refreshContacts()
    }

    suspend fun inviteContact(deviceId: String) {
        createSession(room = false)
        confined {
            signal.request("INVITE_DEVICE", current().id, mapOf("deviceId" to deviceId))
            Unit
        }
    }

    suspend fun close() {
        confined {
            leaveCurrent()
            signal.close()
        }
    }
}
