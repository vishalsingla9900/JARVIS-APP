package com.vishu.jarvis2

import android.content.Context
import android.media.AudioAttributes
import android.util.Log
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Shared cloud voice for every JARVIS installation.
 * The ElevenLabs key stays on the Cloudflare Worker; Android receives audio only.
 * Cloud playback failures are reported to the caller; no silent Android TTS fallback.
 */
object ElevenLabsSpeaker {
    private const val ENDPOINT = "https://jarvis-ai-brain.vishal1604422.workers.dev/tts"
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var generation = 0L
    private var player: MediaPlayer? = null
    private var audioFile: File? = null

    fun speak(
        context: Context,
        text: String,
        speed: Float,
        volume: Float,
        onStarted: () -> Unit,
        onUnavailable: (String) -> Unit,
        onCompleted: () -> Unit,
        pitch: Float = 1f,
        mood: String = "friendly"
    ) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            // Defend the network boundary too: no caller can POST an empty ElevenLabs payload.
            main.post { onCompleted() }
            return
        }
        val token = synchronized(lock) { ++generation }
        Thread {
            var downloaded: File? = null
            try {
                val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 45000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "audio/mpeg")
                }
                val responseBytes = try {
                    connection.outputStream.use {
                        it.write(
                            JSONObject()
                                .put("text", cleanText.take(2500))
                                .put("speed", speed.coerceIn(0.7f, 1.2f).toDouble())
                                .put("mood", mood.take(20))
                                .toString()
                                .toByteArray(Charsets.UTF_8)
                        )
                    }
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                        val code = connection.responseCode
                        val details = connection.errorStream?.bufferedReader()?.use { it.readText() }?.take(300).orEmpty()
                        throw IOException("Voice service returned HTTP $code${if (details.isNotBlank()) ": $details" else ""}")
                    }
                    connection.inputStream.use { it.readBytes() }
                } finally {
                    connection.disconnect()
                }
                if (responseBytes.size < 128) throw IOException("Voice audio response was empty")
                val readyFile = File(context.cacheDir, "jarvis-voice-$token.mp3").apply {
                    writeBytes(responseBytes)
                }
                downloaded = readyFile
                main.post {
                    if (token != currentGeneration()) {
                        readyFile.delete()
                    } else {
                        releasePlayer()
                        try {
                            val media = MediaPlayer()
                            synchronized(lock) {
                                player = media
                                audioFile = readyFile
                            }
                            var started = false
                            media.setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build()
                            )
                            media.setDataSource(readyFile.absolutePath)
                            media.setVolume(volume.coerceIn(0f, 1f), volume.coerceIn(0f, 1f))
                            // Apply a subtle pitch shift locally; ElevenLabs exposes speed/style but no pitch control.
                            if (Build.VERSION.SDK_INT >= 23) {
                                try { media.playbackParams = media.playbackParams.setPitch(pitch.coerceIn(0.90f, 1.10f)) }
                                catch (_: Exception) { /* Keep the provider audio unchanged on unsupported devices. */ }
                            }
                            media.setOnPreparedListener {
                                if (token == currentGeneration()) {
                                    try {
                                        it.start()
                                        started = true
                                        onStarted()
                                    } catch (_: Exception) {
                                        releasePlayer()
                                        onUnavailable("Cloud audio could not be started")
                                    }
                                } else {
                                    releasePlayer()
                                }
                            }
                            media.setOnCompletionListener {
                                releasePlayer()
                                if (token == currentGeneration()) onCompleted()
                            }
                            media.setOnErrorListener { _, _, _ ->
                                releasePlayer()
                                if (token == currentGeneration()) {
                                    if (started) onCompleted() else onUnavailable("Cloud audio playback failed")
                                }
                                true
                            }
                            media.prepareAsync()
                        } catch (_: Exception) {
                            releasePlayer()
                            if (token == currentGeneration()) onUnavailable("Cloud audio could not be prepared")
                        }
                    }
                }
            } catch (e: Exception) {
                downloaded?.delete()
                Log.w("ElevenLabsSpeaker", "Cloud TTS failed: ${e.message}")
                main.post {
                    if (token == currentGeneration()) onUnavailable(e.message ?: "Cloud TTS request failed")
                }
            }
        }.start()
    }

    fun stop() {
        synchronized(lock) { generation++ }
        main.post { releasePlayer() }
    }

    private fun currentGeneration(): Long = synchronized(lock) { generation }

    private fun releasePlayer() {
        val oldPlayer: MediaPlayer?
        val oldFile: File?
        synchronized(lock) {
            oldPlayer = player
            oldFile = audioFile
            player = null
            audioFile = null
        }
        try { oldPlayer?.setOnPreparedListener(null); oldPlayer?.setOnCompletionListener(null); oldPlayer?.setOnErrorListener(null); oldPlayer?.release() } catch (_: Exception) {}
        try { oldFile?.delete() } catch (_: Exception) {}
    }
}
