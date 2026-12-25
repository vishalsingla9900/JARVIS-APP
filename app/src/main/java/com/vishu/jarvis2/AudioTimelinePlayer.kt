package com.vishu.jarvis2

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Timeline-scheduled audio preview. Each overlapping clip has its own MediaPlayer,
 * allowing Android's audio mixer to combine tracks while honoring trim, placement,
 * track mute and per-clip gain. This is preview playback, not final export mixing.
 */
class AudioTimelinePlayer(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private data class Active(val clip: AudioClip, val player: MediaPlayer, var prepared: Boolean = false)
    private val active = LinkedHashMap<String, Active>()
    private var project: VideoProject? = null
    private var startedAt = 0L
    private var playing = false

    private val tick = object : Runnable {
        override fun run() {
            if (!playing) return
            val currentProject = project ?: return stop()
            val position = SystemClock.elapsedRealtime() - startedAt
            val enabled = currentProject.audioClips.filter { clip ->
                val track = currentProject.tracks.firstOrNull { it.id == clip.trackId }
                track?.muted != true && clip.durationMs > 0L
            }
            enabled.forEach { clip ->
                if (position >= clip.timelineStartMs && position < clip.timelineEndMs && !active.containsKey(clip.id)) {
                    startClip(clip, position)
                }
            }
            val finishedIds = active.values.filter { position >= it.clip.timelineEndMs }.map { it.clip.id }
            finishedIds.forEach(::release)
            val total = enabled.maxOfOrNull { it.timelineEndMs } ?: 0L
            if (position >= total && active.isEmpty()) {
                stop()
            } else {
                handler.postDelayed(this, 25L)
            }
        }
    }

    fun play(value: VideoProject) {
        stop()
        project = value
        startedAt = SystemClock.elapsedRealtime()
        playing = true
        handler.post(tick)
    }

    fun stop() {
        playing = false
        handler.removeCallbacks(tick)
        active.keys.toList().forEach(::release)
        project = null
    }

    private fun startClip(clip: AudioClip, timelinePositionMs: Long) {
        val player = MediaPlayer()
        val entry = Active(clip, player)
        active[clip.id] = entry
        try {
            player.setDataSource(context, Uri.parse(clip.sourceUri))
            player.setOnPreparedListener { ready ->
                if (!playing || active[clip.id] !== entry) {
                    release(clip.id)
                    return@setOnPreparedListener
                }
                entry.prepared = true
                val elapsed = (SystemClock.elapsedRealtime() - startedAt - clip.timelineStartMs).coerceAtLeast(0L)
                if (elapsed >= clip.durationMs) {
                    release(clip.id)
                    return@setOnPreparedListener
                }
                val sourcePosition = (clip.trimStartMs + elapsed).coerceAtMost(clip.trimEndMs - 1L)
                ready.setVolume(clip.gain.coerceIn(0f, 2f), clip.gain.coerceIn(0f, 2f))
                ready.seekTo(sourcePosition.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                ready.start()
            }
            player.setOnCompletionListener { release(clip.id) }
            player.setOnErrorListener { _, _, _ -> release(clip.id); true }
            player.prepareAsync()
        } catch (_: Exception) {
            release(clip.id)
        }
    }

    private fun release(id: String) {
        val entry = active.remove(id) ?: return
        try { entry.player.setOnPreparedListener(null) } catch (_: Exception) { }
        try { entry.player.setOnCompletionListener(null) } catch (_: Exception) { }
        try { entry.player.setOnErrorListener(null) } catch (_: Exception) { }
        try { entry.player.stop() } catch (_: Exception) { }
        try { entry.player.reset() } catch (_: Exception) { }
        try { entry.player.release() } catch (_: Exception) { }
    }
}
