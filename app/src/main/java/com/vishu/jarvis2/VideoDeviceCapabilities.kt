package com.vishu.jarvis2

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import java.io.File

/**
 * Local, on-device capability discovery for JARVIS Video Creator.
 *
 * This class does not contact a service or upload device information. Android's
 * codec stack remains the execution backend; JARVIS owns profile selection and
 * resource decisions around it.
 */
object VideoDeviceCapabilities {
    data class Encoder(
        val name: String,
        val mimeType: String,
        val hardwareAccelerated: Boolean,
        val maxWidth: Int,
        val maxHeight: Int,
        val maxFrameRate: Int
    )

    data class ExportProfile(
        val label: String,
        val width: Int,
        val height: Int,
        val frameRate: Int,
        val bitrateBps: Int,
        val mimeType: String = "video/avc"
    )

    data class Report(
        val cpuCores: Int,
        val supportedAbis: List<String>,
        val totalRamBytes: Long,
        val availableRamBytes: Long,
        val lowMemory: Boolean,
        val availableStorageBytes: Long,
        val thermalStatus: String,
        val encoders: List<Encoder>,
        val profiles: List<ExportProfile>,
        val recommendedProfile: ExportProfile?
    )

    private val candidates = listOf(
        ExportProfile("HD Landscape · 720p · 30 FPS", 1280, 720, 30, 5_000_000),
        ExportProfile("Full HD Landscape · 1080p · 30 FPS", 1920, 1080, 30, 8_000_000),
        ExportProfile("Full HD Landscape · 1080p · 60 FPS", 1920, 1080, 60, 12_000_000),
        ExportProfile("HD Portrait · 720p · 30 FPS", 720, 1280, 30, 5_000_000),
        ExportProfile("Full HD Portrait · 1080p · 30 FPS", 1080, 1920, 30, 8_000_000),
        ExportProfile("4K Landscape · 2160p · 30 FPS", 3840, 2160, 30, 35_000_000)
    )

    fun inspect(context: Context): Report {
        val appContext = context.applicationContext
        val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        val storage = runCatching { StatFs(appContext.filesDir.absolutePath).availableBytes }.getOrDefault(0L)
        val thermal = thermalLabel(appContext)
        val encoders = discoverEncoders()
        val avcEncoders = encoders.filter { it.mimeType.equals("video/avc", ignoreCase = true) }
        val profiles = candidates.filter { profile ->
            avcEncoders.any { encoder ->
                encoder.maxWidth >= minOf(profile.width, profile.height) &&
                    encoder.maxHeight >= maxOf(profile.width, profile.height) &&
                    encoder.maxFrameRate >= profile.frameRate &&
                    supports(profile, encoder.name)
            }
        }
        val recommended = when {
            memory.lowMemory || memory.availMem < 1_500L * 1024L * 1024L ->
                profiles.firstOrNull { it.width <= 1280 && it.frameRate <= 30 }
            thermal == "Hot" || thermal == "Severe" || thermal == "Critical" ->
                profiles.firstOrNull { it.width <= 1920 && it.frameRate <= 30 }
            else -> profiles.firstOrNull { it.width == 1920 && it.frameRate == 30 }
                ?: profiles.firstOrNull()
        }
        return Report(
            cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            totalRamBytes = memory.totalMem,
            availableRamBytes = memory.availMem,
            lowMemory = memory.lowMemory,
            availableStorageBytes = storage,
            thermalStatus = thermal,
            encoders = encoders,
            profiles = profiles,
            recommendedProfile = recommended
        )
    }

    private fun discoverEncoders(): List<Encoder> {
        val result = ArrayList<Encoder>()
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        codecList.codecInfos.filter { it.isEncoder }.forEach { codec ->
            codec.supportedTypes.filter { it.startsWith("video/") }.forEach { mime ->
                runCatching {
                    val video = codec.getCapabilitiesForType(mime).videoCapabilities ?: return@runCatching
                    val hardware = if (Build.VERSION.SDK_INT >= 29) codec.isHardwareAccelerated else !codec.name.contains("google", true) && !codec.name.contains("omx.google", true)
                    result += Encoder(
                        name = codec.name,
                        mimeType = mime,
                        hardwareAccelerated = hardware,
                        maxWidth = video.supportedWidths.upper,
                        maxHeight = video.supportedHeights.upper,
                        maxFrameRate = video.supportedFrameRates.upper.toInt()
                    )
                }
            }
        }
        return result.distinctBy { it.name to it.mimeType }.sortedWith(
            compareByDescending<Encoder> { it.hardwareAccelerated }.thenBy { it.name }
        )
    }

    private fun supports(profile: ExportProfile, codecName: String): Boolean {
        val codec = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { it.name == codecName }
            ?: return false
        return runCatching {
            val caps = codec.getCapabilitiesForType(profile.mimeType).videoCapabilities
            caps != null && (
                caps.areSizeAndRateSupported(profile.width, profile.height, profile.frameRate.toDouble()) ||
                    caps.areSizeAndRateSupported(profile.height, profile.width, profile.frameRate.toDouble())
                )
        }.getOrDefault(false)
    }

    private fun thermalLabel(context: Context): String {
        if (Build.VERSION.SDK_INT < 29) return "Unavailable on this Android version"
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

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024.0 && unit < units.lastIndex) {
            value /= 1024.0
            unit++
        }
        return String.format(java.util.Locale.US, "%.1f %s", value, units[unit])
    }
}
