package com.example.core.platform

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.core.discovery.DiscoverySource
import com.example.core.discovery.NearbyPeerRecord
import com.example.core.discovery.NearbyPeerRegistry
import com.example.core.protocol.OspProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

enum class DiscoveryPhase {
    IDLE,
    SCANNING,
    ERROR
}

data class DiscoverySnapshot(
    val phase: DiscoveryPhase = DiscoveryPhase.IDLE,
    val statusMessage: String = "Idle · Ready to scan _ogshare._tcp.local",
    val activeAlias: String = "",
    val peers: List<NearbyPeerRecord> = emptyList(),
    val blockedPeers: List<NearbyPeerRecord> = emptyList(),
    val localIpv4: String? = null,
    val isRegistered: Boolean = false
)

/**
 * Real Android NsdManager (mDNS/DNS-SD) discovery and service advertisement adapter.
 * Uses NearbyPeerRegistry for deduplication, timeout pruning, alias rotation, and blocking.
 * Never fabricates nearby devices.
 */
class AndroidDiscoveryAdapter(private val context: Context) {

    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val registry = NearbyPeerRegistry()
    private var multicastLock: WifiManager.MulticastLock? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var localServiceName: String? = null

    private val _state = MutableStateFlow(
        DiscoverySnapshot(localIpv4 = detectLocalIpv4())
    )
    val state: StateFlow<DiscoverySnapshot> = _state.asStateFlow()

    private fun emitRegistryState() {
        registry.refreshTimeouts()
        _state.value = _state.value.copy(
            peers = registry.visiblePeers(),
            blockedPeers = registry.blockedPeers()
        )
    }

    fun refreshLocalNetwork() {
        _state.value = _state.value.copy(localIpv4 = detectLocalIpv4())
        emitRegistryState()
    }

    fun addManualPeer(host: String, port: Int, label: String = "Manual Peer"): Result<NearbyPeerRecord> =
        NearbyPeerRegistry.validateManualEndpoint(host, port.toString()).map { ep ->
            val rec = NearbyPeerRecord(
                deviceId = "manual-${ep.host}:${ep.port}",
                temporaryAlias = label.ifBlank { ep.host },
                displayName = label.ifBlank { "${ep.host}:${ep.port}" },
                platform = "manual",
                osVersion = "Direct IP",
                endpointHost = ep.host,
                port = ep.port,
                capabilities = listOf("OSP_V1", "MANUAL_ENDPOINT"),
                source = DiscoverySource.MANUAL,
                lastSeenMs = System.currentTimeMillis()
            )
            val saved = registry.upsertPeer(rec)
            emitRegistryState()
            saved
        }

    fun blockPeer(deviceId: String) {
        registry.blockPeer(deviceId)
        emitRegistryState()
    }

    fun unblockPeer(deviceId: String) {
        registry.unblockPeer(deviceId)
        emitRegistryState()
    }

    fun startDiscovery(
        deviceId: String,
        displayName: String,
        advertiseSelf: Boolean = true,
        port: Int = 47821
    ) {
        if (_state.value.phase == DiscoveryPhase.SCANNING) return
        val manager = nsdManager
        if (manager == null) {
            _state.value = _state.value.copy(
                phase = DiscoveryPhase.ERROR,
                statusMessage = "NsdManager service unavailable on this device"
            )
            return
        }

        val ip = detectLocalIpv4()
        val rotatedAlias = NearbyPeerRegistry.rotateDiscoveryAlias("OGShare")
        try {
            val lock = wifiManager?.createMulticastLock("ogshare_mdns_lock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock

            if (advertiseSelf) {
                val regListener = object : NsdManager.RegistrationListener {
                    override fun onServiceRegistered(info: NsdServiceInfo) {
                        localServiceName = info.serviceName
                        _state.value = _state.value.copy(
                            isRegistered = true,
                            activeAlias = info.serviceName
                        )
                    }

                    override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                        _state.value = _state.value.copy(isRegistered = false)
                    }

                    override fun onServiceUnregistered(info: NsdServiceInfo) {
                        _state.value = _state.value.copy(isRegistered = false)
                    }

                    override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
                }
                registrationListener = regListener

                val serviceInfo = NsdServiceInfo().apply {
                    serviceName = rotatedAlias
                    serviceType = OspProtocol.MDNS_SERVICE_TYPE
                    setPort(port)
                    val safeAttrs = NearbyPeerRegistry.sanitizeDiscoveryAttributes(
                        mapOf(
                            "v" to OspProtocol.PROTOCOL_VERSION,
                            "id" to deviceId.take(12),
                            "n" to displayName.take(24),
                            "p" to "android"
                        )
                    )
                    safeAttrs.forEach { (k, v) -> setAttribute(k, v) }
                }

                runCatching {
                    manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener)
                }
            }

            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    _state.value = _state.value.copy(
                        phase = DiscoveryPhase.SCANNING,
                        localIpv4 = ip,
                        activeAlias = if (advertiseSelf) rotatedAlias else "Listen-only",
                        statusMessage = if (advertiseSelf) {
                            "Broadcasting & listening on ${OspProtocol.MDNS_SERVICE_TYPE}local"
                        } else {
                            "Listen-only scan on ${OspProtocol.MDNS_SERVICE_TYPE}local"
                        }
                    )
                }

                override fun onServiceFound(service: NsdServiceInfo) {
                    if (service.serviceName == localServiceName) return
                    if (!service.serviceType.contains("_ogshare")) return
                    resolvePeer(manager, service)
                }

                override fun onServiceLost(service: NsdServiceInfo) {
                    val lostId = service.serviceName.removePrefix("OGShare-")
                    registry.markOfflineById(lostId)
                    registry.markOfflineById(service.serviceName)
                    emitRegistryState()
                }

                override fun onDiscoveryStopped(serviceType: String) {
                    _state.value = _state.value.copy(
                        phase = DiscoveryPhase.IDLE,
                        statusMessage = "Discovery paused"
                    )
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    _state.value = _state.value.copy(
                        phase = DiscoveryPhase.ERROR,
                        statusMessage = "mDNS start failed (error $errorCode)"
                    )
                    cleanupLocks()
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    _state.value = _state.value.copy(phase = DiscoveryPhase.IDLE)
                    cleanupLocks()
                }
            }
            discoveryListener = listener
            manager.discoverServices(
                OspProtocol.MDNS_SERVICE_TYPE,
                NsdManager.PROTOCOL_DNS_SD,
                listener
            )
        } catch (t: Throwable) {
            _state.value = _state.value.copy(
                phase = DiscoveryPhase.ERROR,
                statusMessage = "LAN discovery error: ${t.message ?: "unknown"}"
            )
            cleanupLocks()
        }
    }

    @Suppress("DEPRECATION")
    private fun resolvePeer(manager: NsdManager, service: NsdServiceInfo) {
        runCatching {
            manager.resolveService(
                service,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        val attrs = NearbyPeerRegistry.sanitizeDiscoveryAttributes(
                            serviceInfo.attributes.mapValues { (_, v) ->
                                v?.toString(Charsets.UTF_8).orEmpty()
                            }
                        )
                        val peerId = attrs["id"]?.ifBlank { serviceInfo.serviceName }
                            ?: serviceInfo.serviceName
                        val peerName = attrs["n"]?.ifBlank { serviceInfo.serviceName }
                            ?: serviceInfo.serviceName
                        val peerPlatform = attrs["p"]?.ifBlank { "unknown" } ?: "unknown"
                        val hostAddr = serviceInfo.host?.hostAddress

                        registry.upsertPeer(
                            NearbyPeerRecord(
                                deviceId = peerId,
                                temporaryAlias = serviceInfo.serviceName,
                                displayName = peerName,
                                platform = peerPlatform,
                                osVersion = "LAN Peer",
                                endpointHost = hostAddr,
                                port = serviceInfo.port,
                                capabilities = listOf("OSP_V${attrs["v"] ?: "1"}"),
                                source = DiscoverySource.MDNS_NSD,
                                lastSeenMs = System.currentTimeMillis()
                            )
                        )
                        emitRegistryState()
                    }
                }
            )
        }
    }

    fun stopDiscovery() {
        val manager = nsdManager
        discoveryListener?.let { listener ->
            runCatching { manager?.stopServiceDiscovery(listener) }
        }
        discoveryListener = null

        registrationListener?.let { listener ->
            runCatching { manager?.unregisterService(listener) }
        }
        registrationListener = null

        cleanupLocks()
        _state.value = _state.value.copy(
            phase = DiscoveryPhase.IDLE,
            isRegistered = false,
            activeAlias = "",
            statusMessage = "Idle · Ready to scan _ogshare._tcp.local"
        )
    }

    private fun cleanupLocks() {
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
    }

    companion object {
        fun defaultDeviceDisplayName(): String {
            val manufacturer = Build.MANUFACTURER.orEmpty()
                .replaceFirstChar { it.uppercase() }
            val model = Build.MODEL.orEmpty()
            return if (model.startsWith(manufacturer, ignoreCase = true)) {
                model
            } else {
                "$manufacturer $model".trim()
            }.ifBlank { "Android Device" }
        }

        fun detectLocalIpv4(): String? {
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                for (ni in interfaces) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (addr in ni.inetAddresses) {
                        if (!addr.isLoopbackAddress && addr is Inet4Address) {
                            return addr.hostAddress
                        }
                    }
                }
                null
            }.getOrNull()
        }
    }
}
