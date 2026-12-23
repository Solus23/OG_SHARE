package com.example.core.platform

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.view.Display
import com.example.core.edition.EditionId

enum class ThermalStateLabel {
    NORMAL,
    MODERATE,
    SEVERE,
    UNKNOWN
}

data class DeviceRenderingCapabilities(
    val sdkInt: Int,
    val totalRamMb: Long,
    val isLowRamDevice: Boolean,
    val isPowerSaveMode: Boolean,
    val thermalState: ThermalStateLabel,
    val refreshRateHz: Float,
    val supportsAgslShaders: Boolean,
    val recommendedEdition: EditionId,
    val recommendationReason: String,
    val shouldReduceEffectsNow: Boolean
)

/**
 * Pure evaluator for Android edition recommendation and runtime effect safety downgrade.
 * Never relies on hardcoded device model names alone.
 */
object RenderingCapabilityEvaluator {

    fun evaluate(
        sdkInt: Int,
        totalRamMb: Long,
        isLowRamDevice: Boolean,
        isPowerSaveMode: Boolean,
        thermalState: ThermalStateLabel,
        refreshRateHz: Float
    ): DeviceRenderingCapabilities {
        val supportsAgsl = sdkInt >= Build.VERSION_CODES.TIRAMISU
        val reduceNow = isPowerSaveMode || thermalState == ThermalStateLabel.SEVERE || isLowRamDevice

        val (edition, reason) = when {
            isLowRamDevice || (totalRamMb in 1L..3400L) || sdkInt < Build.VERSION_CODES.O -> {
                EditionId.ANDROID_COMPATIBILITY to
                    "Low-RAM or legacy API detected (API $sdkInt, ${totalRamMb} MB RAM) — Compatibility minimizes GPU overhead."
            }
            sdkInt >= Build.VERSION_CODES.S && totalRamMb >= 6500L && refreshRateHz >= 90f && !isPowerSaveMode && thermalState != ThermalStateLabel.SEVERE -> {
                EditionId.ANDROID_PREMIUM to
                    "Capable Android 12+ profile (${totalRamMb} MB RAM, ${refreshRateHz.toInt()} Hz, AGSL=${if (supportsAgsl) "yes" else "fallback"}) — suitable for Premium liquid glass."
            }
            else -> {
                EditionId.ANDROID_PERFORMANCE to
                    "Balanced hardware profile (API $sdkInt, ${totalRamMb} MB RAM, ${refreshRateHz.toInt()} Hz) — Performance delivers neomorphic UI with restrained glass."
            }
        }

        return DeviceRenderingCapabilities(
            sdkInt = sdkInt,
            totalRamMb = totalRamMb,
            isLowRamDevice = isLowRamDevice,
            isPowerSaveMode = isPowerSaveMode,
            thermalState = thermalState,
            refreshRateHz = refreshRateHz,
            supportsAgslShaders = supportsAgsl,
            recommendedEdition = edition,
            recommendationReason = reason,
            shouldReduceEffectsNow = reduceNow
        )
    }

    fun inspectDevice(context: Context): DeviceRenderingCapabilities {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        val totalRamMb = if (am != null) {
            am.getMemoryInfo(memInfo)
            memInfo.totalMem / (1024L * 1024L)
        } else {
            0L
        }
        val isLowRam = am?.isLowRamDevice ?: false

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val powerSave = pm?.isPowerSaveMode ?: false
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
            when (pm.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE,
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalStateLabel.NORMAL
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalStateLabel.MODERATE
                PowerManager.THERMAL_STATUS_SEVERE,
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalStateLabel.SEVERE
                else -> ThermalStateLabel.UNKNOWN
            }
        } else {
            ThermalStateLabel.UNKNOWN
        }

        val dm = context.getSystemService(DisplayManager::class.java)
        val refreshRate = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f

        return evaluate(
            sdkInt = Build.VERSION.SDK_INT,
            totalRamMb = totalRamMb,
            isLowRamDevice = isLowRam,
            isPowerSaveMode = powerSave,
            thermalState = thermal,
            refreshRateHz = refreshRate
        )
    }
}
