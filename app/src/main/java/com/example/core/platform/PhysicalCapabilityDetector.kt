package com.example.core.platform

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.tech.Ndef
import android.os.Build
import com.example.core.tapconnect.HardwareCapabilitySnapshot
import com.example.core.tapconnect.TapConnectIntroPayload
import com.example.core.tapconnect.TapConnectNdefCodec
import java.nio.charset.StandardCharsets

/**
 * Inspects real Android OS hardware capabilities for OG TapConnect, EdgeDrop, and OG Gravity.
 * Never fabricates NFC, Wi-Fi Direct, Wi-Fi Aware, or Bluetooth capabilities.
 */
object PhysicalCapabilityDetector {
    fun inspect(
        context: Context,
        localLanReady: Boolean,
        localNetworkPermissionGranted: Boolean,
        trustedPeerAvailable: Boolean = false
    ): HardwareCapabilitySnapshot {
        val pm = context.packageManager
        val nfcAdapter = runCatching { NfcAdapter.getDefaultAdapter(context) }.getOrNull()
        val wifiDirect = runCatching { pm.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT) }.getOrDefault(false)
        val wifiAware = runCatching { pm.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE) }.getOrDefault(false)
        val ble = runCatching { pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) }.getOrDefault(false)

        return HardwareCapabilitySnapshot(
            nfcAvailable = nfcAdapter != null,
            nfcEnabled = nfcAdapter?.isEnabled == true,
            wifiDirectSupported = wifiDirect,
            wifiAwareSupported = wifiAware,
            bleSupported = ble,
            localLanReady = localLanReady,
            localNetworkPermissionGranted = localNetworkPermissionGranted,
            osApiLevel = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            desktopCompanionDetected = false,
            trustedPeerAvailable = trustedPeerAvailable
        )
    }
}

/**
 * Safe foreground-only NFC reader mode helper for real NDEF TapConnect URI tags/peers.
 * Strictly inert when NFC hardware is absent or disabled.
 */
object OgTapConnectNfcReader {
    private const val READER_FLAGS =
        NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS

    fun enableIfAvailable(
        activity: Activity,
        enabled: Boolean,
        onIntroDetected: (TapConnectIntroPayload) -> Unit
    ): Boolean {
        val adapter = runCatching { NfcAdapter.getDefaultAdapter(activity) }.getOrNull() ?: return false
        if (!enabled || !adapter.isEnabled) {
            runCatching { adapter.disableReaderMode(activity) }
            return false
        }
        return runCatching {
            adapter.enableReaderMode(
                activity,
                { tag ->
                    val ndef = Ndef.get(tag) ?: return@enableReaderMode
                    val message: NdefMessage = try {
                        ndef.connect()
                        ndef.ndefMessage
                    } catch (_: Throwable) {
                        return@enableReaderMode
                    } finally {
                        runCatching { ndef.close() }
                    }
                    val uriText = message.records
                        .asSequence()
                        .mapNotNull { record ->
                            record.toUri()?.toString()
                                ?: record.payload?.let { bytes ->
                                    runCatching { String(bytes, StandardCharsets.UTF_8) }.getOrNull()
                                }
                        }
                        .firstOrNull { it.startsWith("${TapConnectNdefCodec.SCHEME}://${TapConnectNdefCodec.HOST}?") }
                        ?: return@enableReaderMode

                    TapConnectNdefCodec.decodeUri(uriText).onSuccess { intro ->
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            activity.runOnUiThread { onIntroDetected(intro) }
                        }
                    }
                },
                READER_FLAGS,
                null
            )
            true
        }.getOrDefault(false)
    }

    fun disable(activity: Activity) {
        val adapter = runCatching { NfcAdapter.getDefaultAdapter(activity) }.getOrNull() ?: return
        runCatching { adapter.disableReaderMode(activity) }
    }
}
