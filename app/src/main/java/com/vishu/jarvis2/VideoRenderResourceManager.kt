package com.vishu.jarvis2

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import kotlin.math.ceil
import kotlin.math.max

/**
 * Local render preflight and conservative workload planning.
 *
 * Media3/Android owns codec threads and hardware dispatch. JARVIS owns the
 * resource policy: memory/thermal checks, temporary-storage budgeting and
 * actionable warnings before a long render starts.
 */
object VideoRenderResourceManager {
    data class RenderPlan(
        val cpuWorkerBudget: Int,
        val sourceWidth: Int,
        val sourceHeight: Int,
        val durationMs: Long,
        val estimatedTemporaryBytes: Long,
        val availableTemporaryBytes: Long,
        val availableRamBytes: Long,
        val thermalStatus: String,
        val recommendedProfile: String?,
        val warnings: List<String>
    )

    fun prepare(
        context: Context,
        width: Int,
        height: Int,
        durationMs: Long,
        videoTrackCount: Int,
        audioTrackCount: Int
    ): RenderPlan {
        require(width > 0 && height > 0) { "Invalid render dimensions" }
        require(durationMs > 0L) { "The timeline has no renderable duration" }

        val app = context.applicationContext
        val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        val availableBytes = runCatching { StatFs(app.cacheDir.absolutePath).availableBytes }.getOrDefault(0L)
        val thermal = readThermalStatus(app)
        val capabilities = VideoDeviceCapabilities.inspect(app)

        // Conservative average bitrate budget for a temporary H.264 render.
        // Add 35% headroom for muxing/variable bitrate and filesystem overhead.
        val pixels = width.toLong() * height.toLong()
        val bitsPerSecond = when {
            pixels >= 7_000_000L -> 45_000_000L
            pixels >= 2_000_000L -> 14_000_000L
            else -> 6_000_000L
        }
        val estimated = ceil(durationMs / 1_000.0 * bitsPerSecond / 8.0 * 1.35).toLong()
        val minimumFree = max(256L * 1024L * 1024L, estimated)
        val warnings = ArrayList<String>()

        if (availableBytes < minimumFree) {
            throw IllegalStateException(
                "Not enough free app storage for a safe render. Need about ${VideoDeviceCapabilities.formatBytes(minimumFree)}, have ${VideoDeviceCapabilities.formatBytes(availableBytes)}."
            )
        }
        if (memory.lowMemory || memory.availMem < 1_200L * 1024L * 1024L) {
            warnings += "Available RAM is low. Close other apps before rendering."
        }
        if (thermal == "Severe" || thermal == "Critical" || thermal == "Emergency" || thermal == "Shutdown") {
            warnings += "The device is hot. Rendering may slow down; let the device cool first."
        }
        if (videoTrackCount > 2) warnings += "Many video tracks are active; compositing may increase memory and GPU load."
        if (audioTrackCount > 3) warnings += "Many audio tracks are active; audio mixing may increase CPU load."

        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val workerBudget = when {
            memory.lowMemory || memory.availMem < 1_200L * 1024L * 1024L -> 1
            thermal == "Severe" || thermal == "Critical" || thermal == "Emergency" -> 1
            else -> (cores - 1).coerceIn(1, 4)
        }
        return RenderPlan(
            cpuWorkerBudget = workerBudget,
            sourceWidth = width,
            sourceHeight = height,
            durationMs = durationMs,
            estimatedTemporaryBytes = estimated,
            availableTemporaryBytes = availableBytes,
            availableRamBytes = memory.availMem,
            thermalStatus = thermal,
            recommendedProfile = capabilities.recommendedProfile?.label,
            warnings = warnings
        )
    }

    private fun readThermalStatus(context: Context): String {
        if (Build.VERSION.SDK_INT < 29) return "Unavailable"
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return "Unknown"
        return when (power.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "Normal"
            PowerManager.THERMAL_STATUS_LIGHT -> "Light"
            PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
            PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
            PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
            else -> "Unknown"
        }
    }
}
