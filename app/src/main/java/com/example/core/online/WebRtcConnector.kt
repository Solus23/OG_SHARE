package com.example.core.online

import android.content.Context
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Direct connections through WebRTC data channels. No audio or video is ever captured. */
class WebRtcConnector(context: Context) : DirectConnector {
    private val appContext = context.applicationContext

    private val factory: PeerConnectionFactory by lazy {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(appContext).createInitializationOptions())
        PeerConnectionFactory.builder().createPeerConnectionFactory()
    }

    override fun open(
        iceServers: List<DirectConnector.IceServer>,
        channels: Int,
        listener: DirectConnector.Listener
    ): DirectConnector.Connection {
        val servers = iceServers.map { server ->
            PeerConnection.IceServer.builder(server.urls)
                .setUsername(server.username.orEmpty())
                .setPassword(server.credential.orEmpty())
                .createIceServer()
        }
        val observer = PeerObserver(listener)
        val peer = factory.createPeerConnection(PeerConnection.RTCConfiguration(servers), observer)
            ?: throw OnlineException("DIRECT_FAILED", "WebRTC could not start")
        return Connection(peer, channels, listener)
    }

    private class PeerObserver(private val listener: DirectConnector.Listener) : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) = listener.onCandidate(candidate.sdp, candidate.sdpMid, candidate.sdpMLineIndex)

        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            if (state == PeerConnection.PeerConnectionState.FAILED || state == PeerConnection.PeerConnectionState.CLOSED) listener.onClosed()
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(channel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) = Unit
    }

    private class Connection(
        private val peer: PeerConnection,
        channelCount: Int,
        private val listener: DirectConnector.Listener
    ) : DirectConnector.Connection {
        private val drained = List(channelCount) { Channel<Unit>(Channel.CONFLATED) }
        private val opened = HashSet<Int>()

        @Volatile
        private var closed = false

        private val channels = List(channelCount) { index ->
            val init = DataChannel.Init().apply {
                ordered = true
                negotiated = true
                id = index
            }
            peer.createDataChannel("og-$index", init)
        }

        init {
            channels.forEachIndexed { index, channel ->
                channel.registerObserver(object : DataChannel.Observer {
                    override fun onBufferedAmountChange(previousAmount: Long) {
                        drained[index].trySend(Unit)
                    }

                    override fun onStateChange() {
                        if (closed) return
                        when (channel.state()) {
                            DataChannel.State.OPEN -> if (synchronized(opened) { opened.add(index) && opened.size == channelCount }) listener.onOpen()
                            DataChannel.State.CLOSED -> listener.onClosed()
                            else -> Unit
                        }
                    }

                    override fun onMessage(buffer: DataChannel.Buffer) {
                        listener.onMessage(index, ByteArray(buffer.data.remaining()).also(buffer.data::get))
                    }
                })
            }
        }

        private suspend fun describe(action: (SdpObserver) -> Unit): SessionDescription? = suspendCancellableCoroutine { continuation ->
            action(object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription) = continuation.resume(description)
                override fun onSetSuccess() = continuation.resume(null)
                override fun onCreateFailure(error: String?) = fail(error)
                override fun onSetFailure(error: String?) = fail(error)
                private fun fail(error: String?) =
                    continuation.resumeWithException(OnlineException("DIRECT_FAILED", "WebRTC negotiation failed: $error"))
            })
        }

        override suspend fun createOffer(): String {
            val offer = describe { peer.createOffer(it, MediaConstraints()) }!!
            describe { peer.setLocalDescription(it, offer) }
            return offer.description
        }

        override suspend fun acceptOffer(sdp: String): String {
            describe { peer.setRemoteDescription(it, SessionDescription(SessionDescription.Type.OFFER, sdp)) }
            val answer = describe { peer.createAnswer(it, MediaConstraints()) }!!
            describe { peer.setLocalDescription(it, answer) }
            return answer.description
        }

        override suspend fun acceptAnswer(sdp: String) {
            describe { peer.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, sdp)) }
        }

        override fun addCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int) {
            if (!closed) peer.addIceCandidate(IceCandidate(sdpMid.orEmpty(), sdpMLineIndex, candidate))
        }

        override suspend fun send(channel: Int, bytes: ByteArray) {
            if (closed) throw OnlineException("OFFLINE", "The direct connection closed")
            if (!channels[channel].send(DataChannel.Buffer(ByteBuffer.wrap(bytes), true))) {
                throw OnlineException("OFFLINE", "The direct connection stopped accepting data")
            }
            while (!closed && channels[channel].bufferedAmount() > HIGH_WATER) drained[channel].receive()
        }

        override suspend fun usesTurn(): Boolean {
            if (closed) return false
            return suspendCancellableCoroutine { continuation ->
                peer.getStats { report ->
                    val stats = report.statsMap
                    continuation.resume(
                        stats.values.any { pair ->
                            pair.type == "candidate-pair" && pair.members["nominated"] == true && pair.members["state"] == "succeeded" &&
                                listOf("localCandidateId", "remoteCandidateId").any { stats[pair.members[it]]?.members?.get("candidateType") == "relay" }
                        }
                    )
                }
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            drained.forEach { it.trySend(Unit) }
            channels.forEach {
                it.unregisterObserver()
                it.dispose()
            }
            peer.dispose()
        }
    }

    private companion object {
        const val HIGH_WATER = 4L * 1024 * 1024
    }
}
