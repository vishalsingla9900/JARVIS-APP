package com.vishu.jarvis2

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.view.View
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

/** Decodes selected audio to PCM and reduces it to normalized peak bins. Run off the UI thread. */
object AudioWaveformGenerator {
    fun generate(context: Context, uri: Uri, binCount: Int = 240): FloatArray {
        require(binCount in 32..2048) { "Invalid waveform resolution" }
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrack = -1
            var sourceFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(index)
                if ((candidate.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) {
                    audioTrack = index
                    sourceFormat = candidate
                    break
                }
            }
            val format = sourceFormat ?: throw IllegalArgumentException("No audio stream found")
            val mime = format.getString(MediaFormat.KEY_MIME) ?: error("Missing audio MIME type")
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L) else 1L
            val peaks = FloatArray(binCount)
            extractor.selectTrack(audioTrack)
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(format, null, null, 0)
            decoder.start()

            var inputEnded = false
            var outputEnded = false
            var idleLoops = 0
            val info = MediaCodec.BufferInfo()
            while (!outputEnded && idleLoops < 5000) {
                var madeProgress = false
                if (!inputEnded) {
                    val inputIndex = decoder.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val input = decoder.getInputBuffer(inputIndex) ?: error("Decoder input buffer unavailable")
                        input.clear()
                        val size = extractor.readSampleData(input, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            decoder.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0)
                            extractor.advance()
                        }
                        madeProgress = true
                    }
                }

                val outputIndex = decoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outputIndex >= 0 -> {
                        val output = decoder.getOutputBuffer(outputIndex)
                        if (output != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val pcmFormat = decoder.outputFormat
                            val encoding = if (pcmFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) pcmFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) else android.media.AudioFormat.ENCODING_PCM_16BIT
                            val pcm = output.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                            pcm.position(info.offset)
                            pcm.limit(info.offset + info.size)
                            when (encoding) {
                                android.media.AudioFormat.ENCODING_PCM_FLOAT -> {
                                    val values = pcm.slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                                    val frames = values.remaining() / channels
                                    for (frame in 0 until frames) {
                                        var peak = 0f
                                        for (channel in 0 until channels) peak = max(peak, abs(values.get()))
                                        val timestamp = info.presentationTimeUs + frame.toLong() * 1_000_000L / sampleRate
                                        val bin = ((timestamp.coerceAtLeast(0L).toDouble() / durationUs) * binCount).toInt().coerceIn(0, binCount - 1)
                                        peaks[bin] = max(peaks[bin], peak.coerceIn(0f, 1f))
                                    }
                                }
                                else -> {
                                    val values = pcm.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val frames = values.remaining() / channels
                                    for (frame in 0 until frames) {
                                        var peak = 0f
                                        for (channel in 0 until channels) peak = max(peak, abs(values.get().toInt() / 32768f))
                                        val timestamp = info.presentationTimeUs + frame.toLong() * 1_000_000L / sampleRate
                                        val bin = ((timestamp.coerceAtLeast(0L).toDouble() / durationUs) * binCount).toInt().coerceIn(0, binCount - 1)
                                        peaks[bin] = max(peaks[bin], peak.coerceIn(0f, 1f))
                                    }
                                }
                            }
                        }
                        outputEnded = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        decoder.releaseOutputBuffer(outputIndex, false)
                        madeProgress = true
                    }
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED || outputIndex == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> madeProgress = true
                }
                idleLoops = if (madeProgress) 0 else idleLoops + 1
            }
            if (!outputEnded) throw IllegalStateException("Audio decoder timed out")
            return peaks
        } finally {
            try { decoder?.stop() } catch (_: Exception) { }
            try { decoder?.release() } catch (_: Exception) { }
            try { extractor.release() } catch (_: Exception) { }
        }
    }
}

/** Lightweight view for decoded waveform bins; media decoding is never done during drawing. */
class AudioWaveformView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(94, 231, 255)
        strokeWidth = resources.displayMetrics.density * 1.35f
        strokeCap = Paint.Cap.ROUND
    }
    private var samples = FloatArray(0)
    private var unavailable = false

    fun setSamples(values: FloatArray) {
        samples = values.copyOf()
        unavailable = false
        invalidate()
    }

    fun setUnavailable() {
        unavailable = true
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        val center = height / 2f
        paint.color = if (unavailable) android.graphics.Color.GRAY else android.graphics.Color.rgb(94, 231, 255)
        canvas.drawLine(0f, center, width.toFloat(), center, paint)
        if (samples.isEmpty()) {
            paint.textSize = 10f * density
            canvas.drawText(if (unavailable) "Waveform unavailable" else "Generating waveform…", 8f * density, center - 5f * density, paint)
            return
        }
        val step = width.toFloat() / samples.size.coerceAtLeast(1)
        val halfHeight = (height / 2f - 3f * density).coerceAtLeast(1f)
        for (index in samples.indices) {
            val amplitude = (samples[index].coerceIn(0f, 1f) * halfHeight).coerceAtLeast(1f)
            val x = (index + 0.5f) * step
            canvas.drawLine(x, center - amplitude, x, center + amplitude, paint)
        }
    }
}
