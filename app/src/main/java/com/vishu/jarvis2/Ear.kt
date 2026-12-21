package com.vishu.jarvis2

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioDeviceInfo
import android.os.Build
import android.media.AudioRecord
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import java.io.ByteArrayOutputStream

/** Playback detection used to keep media/reel audio from becoming microphone commands. */
object MediaPlaybackGuard {
    @Volatile private var cachedManager: AudioManager? = null

    fun isActive(context: Context): Boolean = try {
        val manager = cachedManager ?: synchronized(this) {
            cachedManager ?: (context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                .also { cachedManager = it }
        }
        manager.isMusicActive
    } catch (_: Exception) { false }
}

/** Continuous microphone capture with adaptive voice activity detection. Audio stays in memory. */
object Ear {
    @Volatile private var run = false
    @Volatile private var gen = 0
    private var th: Thread? = null
    private const val RATE = 16000
    private const val FRAME = 320 // 20 ms at 16 kHz

    fun wav(pcm: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        val n = pcm.size
        fun i32(v: Int) { o.write(v and 255); o.write((v shr 8) and 255); o.write((v shr 16) and 255); o.write((v shr 24) and 255) }
        fun i16(v: Int) { o.write(v and 255); o.write((v shr 8) and 255) }
        o.write("RIFF".toByteArray()); i32(36 + n); o.write("WAVEfmt ".toByteArray()); i32(16); i16(1); i16(1); i32(RATE); i32(RATE * 2); i16(2); i16(16)
        o.write("data".toByteArray()); i32(n); o.write(pcm)
        return o.toByteArray()
    }

    private fun put(o: ByteArrayOutputStream, f: ShortArray) {
        for (s in f) { o.write(s.toInt() and 255); o.write((s.toInt() shr 8) and 255) }
    }

    fun start(context: Context, source: Int, gate: () -> Boolean, onUtt: (ByteArray) -> Unit, onFail: (String) -> Unit) {
        if (run) return
        run = true
        gen++
        val my = gen
        th = Thread({
            var rec: AudioRecord? = null
            var noiseSuppressor: NoiseSuppressor? = null
            var echoCanceler: AcousticEchoCanceler? = null
            var gainControl: AutomaticGainControl? = null
            try {
                val minB = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (minB <= 0) throw IllegalStateException("This device does not support 16 kHz microphone capture.")
                rec = AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minB, FRAME * 64))
                if (rec.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("Microphone could not start. Check permission and close other apps using the mic.")

                // Route input to a connected headset mic when Android exposes one.
                // Bluetooth LE audio is queried only on Android 12+; built-in mic remains fallback.
                try {
                    val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
                    val preferred = inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                        ?: if (Build.VERSION.SDK_INT >= 31) inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET } else null
                        ?: inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
                    if (preferred != null) rec.setPreferredDevice(preferred)
                } catch (_: Exception) { }

                // Use hardware voice cleanup when supported; each effect is optional.
                try { if (NoiseSuppressor.isAvailable()) noiseSuppressor = NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } } catch (_: Exception) {}
                try { if (AutomaticGainControl.isAvailable()) gainControl = AutomaticGainControl.create(rec.audioSessionId)?.apply { enabled = true } } catch (_: Exception) {}
                try {
                    // Echo cancellation is required even when the user has not enabled talk-over.
                    // This helps reject audio from videos/music playing through the phone speaker.
                    if (AcousticEchoCanceler.isAvailable())
                        echoCanceler = AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true }
                } catch (_: Exception) {}

                rec.startRecording()
                val buf = ShortArray(FRAME)
                val pre = ArrayDeque<ShortArray>()
                val utt = ByteArrayOutputStream()
                var floor = 180.0
                var speech = false
                var loud = 0
                var quiet = 0
                var voiced = 0

                while (run && my == gen) {
                    val n = rec.read(buf, 0, FRAME)
                    if (n == AudioRecord.ERROR_DEAD_OBJECT) throw IllegalStateException("Microphone session was interrupted. Restart listening.")
                    if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_BAD_VALUE)
                        throw IllegalStateException("Microphone read failed. Restart listening.")
                    if (n < 0) {
                        try { rec.stop() } catch (_: Exception) {}
                        Thread.sleep(250)
                        if (run && my == gen) rec.startRecording()
                        continue
                    }
                    if (n == 0) continue
                    if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        try { rec.startRecording() } catch (_: Exception) {}
                    }

                    var sum = 0.0
                    for (i in 0 until n) sum += buf[i].toDouble() * buf[i].toDouble()
                    val rms = Math.sqrt(sum / n)
                    val threshold = maxOf(190.0, floor * 1.85 + 95.0)
                    val voiceThreshold = maxOf(140.0, floor * 1.4 + 75.0)

                    if (!gate()) {
                        speech = false; utt.reset(); loud = 0; quiet = 0; voiced = 0; pre.clear()
                        continue
                    }

                    if (!speech) {
                        // Track room noise only before speech starts, avoiding speech pumping the noise floor.
                        if (rms < threshold) floor = (floor * 0.97 + rms * 0.03).coerceIn(45.0, 2200.0)
                        pre.addLast(buf.copyOf(n))
                        if (pre.size > 12) pre.removeFirst() // 240 ms of pre-roll
                        if (rms > threshold) loud++ else loud = 0
                        if (loud >= 2) {
                            speech = true; quiet = 0; voiced = 0; utt.reset()
                            for (f in pre) put(utt, f)
                            pre.clear()
                        }
                    } else {
                        put(utt, buf.copyOf(n))
                        if (rms > voiceThreshold) { quiet = 0; voiced++ } else quiet++
                        // End after 480 ms of quiet; cap a single utterance at 15 seconds.
                        if (quiet >= 24 || utt.size() > RATE * 2 * 15) {
                            speech = false
                            loud = 0
                            if (voiced >= 7) {
                                try { onUtt(utt.toByteArray()) } catch (e: Exception) { onFail("Could not process microphone audio: " + (e.message ?: "unknown error")) }
                            }
                            utt.reset(); pre.clear(); quiet = 0; voiced = 0
                        }
                    }
                }
            } catch (e: Exception) {
                if (run && my == gen) onFail("Microphone error: " + (e.message ?: "unknown error"))
                run = false
            } finally {
                try { rec?.stop() } catch (_: Exception) {}
                try { rec?.release() } catch (_: Exception) {}
                try { noiseSuppressor?.release() } catch (_: Exception) {}
                try { echoCanceler?.release() } catch (_: Exception) {}
                try { gainControl?.release() } catch (_: Exception) {}
            }
        }, "Jarvis-Ear")
        th?.start()
    }

    fun stop() { run = false }
    fun running() = run
}
