package com.example.core.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

enum class PermissionStatus {
    GRANTED,
    DENIED,
    NOT_REQUIRED_ON_API,
    OPT_IN_ONLY
}

enum class AccessCenterGroup(val label: String) {
    MEDIA("MEDIA"),
    FILES("FILES"),
    NEARBY("NEARBY"),
    OTHER("OTHER"),
    PRIVACY("PRIVACY")
}

data class AccessCenterEntry(
    val id: String,
    val group: AccessCenterGroup,
    val title: String,
    val purpose: String,
    val androidPermission: String?,
    val status: PermissionStatus
)

object PermissionStateEvaluator {

    fun evaluate(
        sdkInt: Int,
        hasNearbyWifiDevices: Boolean,
        hasPostNotifications: Boolean,
        trustedDeviceCount: Int = 0,
        activeRoomCount: Int = 0,
        importedItemCount: Int = 0
    ): List<AccessCenterEntry> {
        val nearbyStatus = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            if (hasNearbyWifiDevices) PermissionStatus.GRANTED else PermissionStatus.DENIED
        } else {
            PermissionStatus.NOT_REQUIRED_ON_API
        }

        val notifStatus = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            if (hasPostNotifications) PermissionStatus.GRANTED else PermissionStatus.DENIED
        } else {
            PermissionStatus.NOT_REQUIRED_ON_API
        }

        return listOf(
            // MEDIA
            AccessCenterEntry(
                id = "photo_picker",
                group = AccessCenterGroup.MEDIA,
                title = "Photos & Videos (Photo Picker)",
                purpose = "Uses zero-permission Android Photo Picker (selected access). No READ_MEDIA_IMAGES / READ_MEDIA_VIDEO requested.",
                androidPermission = null,
                status = PermissionStatus.NOT_REQUIRED_ON_API
            ),
            // FILES
            AccessCenterEntry(
                id = "saf_documents",
                group = AccessCenterGroup.FILES,
                title = "Documents, Downloads & Audio (SAF)",
                purpose = "Uses Storage Access Framework for explicit user-selected files with persistable read grants ($importedItemCount saved).",
                androidPermission = null,
                status = PermissionStatus.NOT_REQUIRED_ON_API
            ),
            // NEARBY
            AccessCenterEntry(
                id = "nearby_wifi",
                group = AccessCenterGroup.NEARBY,
                title = "Nearby Wi-Fi Devices",
                purpose = "Required on Android 13+ for peer-to-peer Wi-Fi discovery (neverForLocation).",
                androidPermission = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.NEARBY_WIFI_DEVICES
                } else null,
                status = nearbyStatus
            ),
            AccessCenterEntry(
                id = "lan_mdns",
                group = AccessCenterGroup.NEARBY,
                title = "Local Network (mDNS / NSD)",
                purpose = "Discovers OG Share peers on _ogshare._tcp.local using install-time multicast permission.",
                androidPermission = null,
                status = PermissionStatus.GRANTED
            ),
            // OTHER
            AccessCenterEntry(
                id = "notifications",
                group = AccessCenterGroup.OTHER,
                title = "Transfer Notifications",
                purpose = "Optional alerts for incoming share approvals and completed transfers on Android 13+.",
                androidPermission = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.POST_NOTIFICATIONS
                } else null,
                status = notifStatus
            ),
            AccessCenterEntry(
                id = "clipboard_policy",
                group = AccessCenterGroup.OTHER,
                title = "Clipboard Access",
                purpose = "Explicit user copy/paste actions only — zero background clipboard monitoring.",
                androidPermission = null,
                status = PermissionStatus.OPT_IN_ONLY
            ),
            // PRIVACY
            AccessCenterEntry(
                id = "trusted_devices_audit",
                group = AccessCenterGroup.PRIVACY,
                title = "Trusted Devices & Revocation",
                purpose = "$trustedDeviceCount paired device record(s) stored locally. Revocable anytime under Devices & Trust.",
                androidPermission = null,
                status = PermissionStatus.OPT_IN_ONLY
            ),
            AccessCenterEntry(
                id = "active_rooms_audit",
                group = AccessCenterGroup.PRIVACY,
                title = "Active Sessions & Cloud Relay",
                purpose = "$activeRoomCount local sharing room(s). The online relay is used only if you allow it in Sharing, and it sees encrypted data only.",
                androidPermission = null,
                status = PermissionStatus.OPT_IN_ONLY
            )
        )
    }

    fun evaluateForContext(
        context: Context,
        trustedDeviceCount: Int = 0,
        activeRoomCount: Int = 0,
        importedItemCount: Int = 0
    ): List<AccessCenterEntry> {
        val nearbyGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.NEARBY_WIFI_DEVICES
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        return evaluate(
            sdkInt = Build.VERSION.SDK_INT,
            hasNearbyWifiDevices = nearbyGranted,
            hasPostNotifications = notifGranted,
            trustedDeviceCount = trustedDeviceCount,
            activeRoomCount = activeRoomCount,
            importedItemCount = importedItemCount
        )
    }
}
