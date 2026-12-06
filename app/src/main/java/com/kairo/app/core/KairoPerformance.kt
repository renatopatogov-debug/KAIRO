package com.kairo.app.core

import android.app.ActivityManager
import android.content.Context

/**
 * Pure JVM policy for low-RAM heuristics, Coil memory/disk sizing, and adaptive audio ticker cadence.
 */
object LowRamPolicy {
    private const val LOW_RAM_BYTES_THRESHOLD = 3_600_000_000L // ~3.35 GB RAM (entry-level 2-3 GB phones)
    private const val LOW_POWER_IMAGE_DISK_CAP_MB = 96L

    fun isLowMemoryProfile(isLowRamDevice: Boolean, totalRamBytes: Long): Boolean {
        if (isLowRamDevice) return true
        return totalRamBytes in 1L..LOW_RAM_BYTES_THRESHOLD
    }

    fun imageMemoryCachePercent(lowPower: Boolean): Double = if (lowPower) 0.12 else 0.22

    fun imageDiskCacheBytes(presetMaxMb: Int, lowPower: Boolean): Long {
        val requested = presetMaxMb.coerceAtLeast(16).toLong() * 1024L * 1024L
        if (!lowPower) return requested
        val cap = LOW_POWER_IMAGE_DISK_CAP_MB * 1024L * 1024L
        return requested.coerceAtMost(cap)
    }

    fun tickerIntervalMs(
        isPlaying: Boolean,
        expandedPlayerVisible: Boolean,
        hasSleepTimer: Boolean,
        lowPower: Boolean,
    ): Long? {
        return when {
            isPlaying && expandedPlayerVisible -> if (lowPower) 750L else 500L
            isPlaying -> if (lowPower) 1_500L else 1_000L
            hasSleepTimer -> 1_000L
            else -> null
        }
    }
}

object KairoDevicePerformance {
    @Volatile
    private var cachedLowEnd: Boolean? = null

    fun isLowEndDevice(context: Context): Boolean {
        cachedLowEnd?.let { return it }
        val detected = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return@runCatching false
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            LowRamPolicy.isLowMemoryProfile(
                isLowRamDevice = am.isLowRamDevice,
                totalRamBytes = memInfo.totalMem,
            )
        }.getOrDefault(false)
        cachedLowEnd = detected
        return detected
    }
}
