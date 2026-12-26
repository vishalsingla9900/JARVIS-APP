package com.vishu.jarvis2

import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.SingleColorLut
import kotlin.math.abs

/** GPU-side alpha matte and 3D color lookup effects for Media3 Transformer. */
@UnstableApi
object VideoCreatorAdvancedEffects {
    fun chromaKey(colorArgb: Int, strength: Float): RgbMatrix {
        val red = Color.red(colorArgb)
        val green = Color.green(colorArgb)
        val blue = Color.blue(colorArgb)
        val keyChannel = when {
            green >= red && green >= blue -> 1
            blue >= red && blue >= green -> 2
            else -> 0
        }
        val amount = strength.coerceIn(0f, 1f)
        val coeff = FloatArray(3) { if (it == keyChannel) -amount else amount * 0.5f }
        return object : RgbMatrix {
            override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray =
                floatArrayOf(
                    1f, 0f, 0f, coeff[0],
                    0f, 1f, 0f, coeff[1],
                    0f, 0f, 1f, coeff[2],
                    0f, 0f, 0f, 1f
                )
        }
    }

    fun lut(preset: String): SingleColorLut? {
        val mode = preset.uppercase()
        if (mode == "NONE") return null
        val size = 17
        val cube = Array(size) { Array(size) { IntArray(size) } }
        for (r in 0 until size) for (g in 0 until size) for (b in 0 until size) {
            var red = r / (size - 1f)
            var green = g / (size - 1f)
            var blue = b / (size - 1f)
            val luma = red * 0.2126f + green * 0.7152f + blue * 0.0722f
            when (mode) {
                "CINEMATIC" -> {
                    red = red * 0.94f + 0.025f + (1f - luma) * 0.025f
                    green = green * 0.98f + 0.008f
                    blue = blue * 1.04f + 0.018f
                }
                "WARM" -> { red += 0.075f; green += 0.025f; blue -= 0.055f }
                "COOL" -> { red -= 0.045f; green += 0.012f; blue += 0.075f }
                "VINTAGE" -> { red = red * 0.82f + 0.12f; green = green * 0.78f + 0.10f; blue = blue * 0.72f + 0.12f }
            }
            if (mode == "CINEMATIC") {
                red = (red - 0.5f) * 1.08f + 0.5f
                green = (green - 0.5f) * 1.04f + 0.5f
                blue = (blue - 0.5f) * 1.04f + 0.5f
            }
            cube[r][g][b] = Color.rgb(
                (red.coerceIn(0f, 1f) * 255f).toInt(),
                (green.coerceIn(0f, 1f) * 255f).toInt(),
                (blue.coerceIn(0f, 1f) * 255f).toInt()
            )
        }
        return SingleColorLut.createFromCube(cube)
    }
}

object VideoBeatDetector {
    fun detect(samples: FloatArray, durationMs: Long): List<Long> {
        if (samples.size < 8 || durationMs <= 0L) return emptyList()
        val levels = samples.map { abs(it) }
        val threshold = (levels.average().toFloat() * 1.65f).coerceAtLeast(0.12f)
        val minGap = (samples.size * 0.28f * 1000f / durationMs).toInt().coerceAtLeast(1)
        val peaks = ArrayList<Int>()
        var last = -minGap
        for (i in 1 until samples.lastIndex) {
            if (levels[i] >= threshold && levels[i] >= levels[i - 1] && levels[i] >= levels[i + 1] && i - last >= minGap) {
                peaks += i
                last = i
            }
        }
        return peaks.map { (it.toDouble() / (samples.size - 1) * durationMs).toLong() }
    }
}
