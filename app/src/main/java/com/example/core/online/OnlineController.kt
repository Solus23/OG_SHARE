package com.example.core.online

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import com.example.core.security.AndroidKeystoreIdentityManager
import com.example.core.security.IdentityKeyProvider
import com.example.core.transport.SignalingEndpointValidator
import com.example.data.OgRepository
import com.example.data.local.OgDatabase
import com.example.data.local.PreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Process-wide owner of the online client. Nothing here touches the network until the user turns online mode on
 * and a server address is set; the offline features never depend on it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnlineController private constructor(private val context: Context) {
    private data class Settings(
        val enabled: Boolean,
        val serverUrl: String,
        val relayUrl: String,
        val deviceName: String,
        val allowRelay: Boolean,
        val approvalRequired: Boolean,
        val identityEpoch: Int
    ) {
        /** Changes that must not wait for a running session to end. */
        val server get() = listOf(enabled, serverUrl, relayUrl, identityEpoch)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val preferences = PreferencesRepository(context)
    private val library = OgRepository(context, OgDatabase.getInstance(context).ogDao())
    private val identity: IdentityKeyProvider = AndroidKeystoreIdentityManager()
    private val network by lazy { OkHttpOnlineNetwork() }
    private val connector by lazy { WebRtcConnector(context) }
    private val identityEpoch = MutableStateFlow(0)

    private val active = MutableStateFlow<OnlineClient?>(null)
    val state: StateFlow<OnlineSnapshot> = active
        .flatMapLatest { it?.state ?: flowOf(OnlineSnapshot()) }
        .stateIn(scope, SharingStarted.Eagerly, OnlineSnapshot())

    private val _pendingInvite = MutableStateFlow<OnlineInvite?>(null)

    /** An invitation opened from a link. The user decides whether to join. */
    val pendingInvite: StateFlow<OnlineInvite?> = _pendingInvite.asStateFlow()

    init {
        scope.launch { applySettings() }
        scope.launch {
            state.map { it.transferring }.distinctUntilChanged().collect { if (it) OnlineTransferService.start(context) }
        }
    }

    private suspend fun applySettings() {
        var applied: Settings? = null
        combine(preferences.preferences, identityEpoch) { p, epoch ->
            Settings(p.onlineEnabled, p.onlineServerUrl, p.onlineRelayUrl, p.deviceName, p.allowRelayFallback, p.requireApproval, epoch)
        }.distinctUntilChanged().collectLatest { next ->
            if (applied == next) return@collectLatest
            // A new name or relay preference takes effect once the current session is over.
            if (applied?.server == next.server) active.value?.state?.first { it.session == null && !it.waitingForApproval }
            applied = null
            withContext(NonCancellable) { active.value?.close() }
            active.value = null
            applied = next
            val server = SignalingEndpointValidator.validateRemoteSignalingUrl(next.serverUrl).getOrNull()
            if (!next.enabled || server == null) return@collectLatest
            val client = OnlineClient(
                identity = identity,
                network = network,
                direct = connector,
                sinks = DownloadsSinkFactory(context),
                trustStore = preferences.onlineTrustStore,
                config = OnlineConfig(
                    signalingUrl = server,
                    relayUrl = SignalingEndpointValidator.validateRemoteSignalingUrl(next.relayUrl).getOrNull(),
                    deviceName = next.deviceName,
                    osVersion = "Android ${Build.VERSION.RELEASE}",
                    allowRelay = next.allowRelay,
                    approvalRequired = next.approvalRequired
                ),
                onTransferFinished = ::finished
            )
            active.value = client
            scope.launch { client.connect() }
        }
    }

    private fun finished(peerName: String, transfer: OnlineTransferSnapshot) {
        OnlineTransferService.notifyFinished(context, peerName, transfer)
        scope.launch { transfer.savedTo.filter { it.startsWith("content:") }.forEach { library.importContentUri(Uri.parse(it)) } }
    }

    /** Asks the server for its health, independently of the current connection. Returns a user-facing result. */
    suspend fun checkServer(rawUrl: String): String {
        val url = SignalingEndpointValidator.validateRemoteSignalingUrl(rawUrl).getOrElse { return "No online server connected. ${it.message}" }
        return try {
            val (status, _) = network.request("GET", "https://${url.rawAuthority}/healthz", null, null)
            if (status == 200) "${url.host} is reachable and healthy." else "${url.host} answered with status $status."
        } catch (_: java.io.IOException) {
            "${url.host} could not be reached. Check the address and your internet connection."
        }
    }

    fun client(): OnlineClient = active.value ?: throw OnlineException("OFFLINE", "Turn on online mode and set a server first")

    /** Opens picked files for reading, off the main thread. */
    suspend fun open(uris: List<Uri>): List<OnlineSource> = withContext(Dispatchers.IO) { uris.map { ContentSource.open(context, it) } }

    fun offerInvite(text: String?) {
        OnlineInvite.parse(text ?: return)?.let { _pendingInvite.value = it }
    }

    fun clearInvite() {
        _pendingInvite.value = null
    }

    /** The device identity was rotated, so the server must see a new sign-in. */
    fun identityChanged() {
        identityEpoch.value++
    }

    companion object {
        @SuppressLint("StaticFieldLeak") // Holds the application context only.
        @Volatile
        private var instance: OnlineController? = null

        fun get(context: Context): OnlineController =
            instance ?: synchronized(this) { instance ?: OnlineController(context.applicationContext).also { instance = it } }
    }
}
