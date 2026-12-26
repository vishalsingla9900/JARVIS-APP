package com.vishu.jarvis2

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaCodec
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.TextView
import android.widget.VideoView
import android.widget.FrameLayout
import android.graphics.Color
import android.graphics.Typeface
import android.widget.Toast
import android.content.pm.PackageManager
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * First native Video Creator workspace:
 * - local multi-clip project
 * - non-destructive trims/splits/reordering
 * - undo/redo and crash-safe project persistence
 * - selected-clip MP4 export through Android's local media APIs
 */
class VideoCreatorActivity : Activity() {
    companion object {
        private const val PICK_MEDIA = 7101
        private const val EXPORT_MEDIA = 7102
        private const val PICK_AUDIO = 7103
        private const val EXPORT_PROJECT = 7104
    }

    private val bg = Color.rgb(12, 15, 22)
    private val panel = Color.rgb(24, 30, 42)
    private val accent = Color.rgb(94, 231, 255)
    private var engine = VideoTimelineEngine()
    private lateinit var preview: VideoView
    private lateinit var clipList: LinearLayout
    private lateinit var trackList: LinearLayout
    private lateinit var status: TextView
    private lateinit var trimStart: EditText
    private lateinit var trimEnd: EditText
    private var selectedClipId: String? = null
    private var exportClip: VideoClip? = null
    private val waveformCache = ConcurrentHashMap<String, FloatArray>()
    private val waveformJobs = HashSet<String>()
    private lateinit var audioTimelinePlayer: AudioTimelinePlayer
    private var projectExporter: Media3ProjectExporter? = null
    private var selectedExportProfile = VideoDeviceCapabilities.ExportProfile("HD Landscape · 720p · 30 FPS", 1280, 720, 30, 5_000_000)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun label(text: String, size: Float = 14f, color: Int = Color.WHITE) =
        TextView(this).apply { this.text = text; textSize = size; setTextColor(color) }
    private fun button(text: String, action: () -> Unit) =
        TextView(this).apply {
            this.text = text
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(0xFFF2F8FF.toInt())
            gravity = Gravity.CENTER
            minHeight = dp(40)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            isClickable = true
            isFocusable = true
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x665B7D99, 0x333C5870)
            ).apply {
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0x66D9F2FF)
            }
            elevation = dp(2).toFloat()
            setOnClickListener { action() }
        }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun params(width: Int, height: Int, weight: Float = 0f) =
        LinearLayout.LayoutParams(width, height, weight)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        engine = VideoTimelineEngine(VideoProjectStore.loadLatest(this) ?: VideoProject())
        audioTimelinePlayer = AudioTimelinePlayer(this)
        selectedClipId = engine.project.clips.firstOrNull()?.id
        buildScreen()
        refresh()
        selected()?.let { select(it) }
    }

    private fun buildScreen() {
        val root = column().apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF09131F.toInt(), 0xFF102337.toInt(), 0xFF0A1725.toInt())
            )
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val header = row()
        header.addView(button("‹ Back") { finish() }, params(dp(86), dp(48)))
        header.addView(label("VIDEO CREATOR", 18f, accent).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
        }, params(0, dp(48), 1f))
        header.addView(button("Save") { saveNow(); toast("Project saved on this device") }, params(dp(82), dp(48)))
        root.addView(header)

        root.addView(label("Local editing studio · Original media stays untouched", 12f, 0xFFADB8C9.toInt()).apply {
            setPadding(dp(4), dp(2), dp(4), dp(10))
        })

        val toolbar = row()
        toolbar.addView(button("＋ Video") { pickVideos() }, params(0, dp(48), 1f))
        toolbar.addView(button("＋ Audio") { pickAudio() }, params(0, dp(48), 1f))
        toolbar.addView(button("Undo") { if (engine.undo()) { if (engine.project.clips.none { it.id == selectedClipId }) selectedClipId = engine.project.clips.firstOrNull()?.id; saveNow(); refresh(); selected()?.let { select(it) } } }, params(0, dp(48), 1f))
        toolbar.addView(button("Redo") { if (engine.redo()) { if (engine.project.clips.none { it.id == selectedClipId }) selectedClipId = engine.project.clips.firstOrNull()?.id; saveNow(); refresh(); selected()?.let { select(it) } } }, params(0, dp(48), 1f))
        root.addView(toolbar)

        preview = VideoView(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(-1, dp(205)).apply {
                topMargin = dp(10); bottomMargin = dp(10)
            }
        }
        root.addView(preview)
        root.addView(label("MULTI-TRACK TIMELINE", 12f, accent).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(8), dp(2), dp(6))
        })

        val trackActions = row()
        trackActions.addView(button("Video +") { addTrack(TimelineTrackType.VIDEO) }, params(0, dp(40), 1f))
        trackActions.addView(button("Audio +") { addTrack(TimelineTrackType.AUDIO) }, params(0, dp(40), 1f))
        trackActions.addView(button("Text +") { addTrack(TimelineTrackType.TEXT) }, params(0, dp(40), 1f))
        trackActions.addView(button("FX +") { addTrack(TimelineTrackType.EFFECT) }, params(0, dp(40), 1f))
        trackActions.addView(button("Text") { showTextOverlayDialog() }, params(0, dp(40), 1f))
        trackActions.addView(button("Color") { showColorGradeDialog() }, params(0, dp(40), 1f))
        root.addView(trackActions)

        val advancedActions = row()
        advancedActions.addView(button("Chroma Key") { showChromaKeyDialog() }, params(0, dp(40), 1f))
        advancedActions.addView(button("LUT Looks") { showLutDialog() }, params(0, dp(40), 1f))
        advancedActions.addView(button("Beat Detect") { detectBeats() }, params(0, dp(40), 1f))
        root.addView(advancedActions)

        val deviceActions = row()
        deviceActions.addView(button("Add timed FX") { showEffectClipDialog() }, params(0, dp(40), 1f))
        deviceActions.addView(button("Device & Export Readiness") { showDeviceCapabilities() }, params(0, dp(40), 1f))
        root.addView(deviceActions)

        trackList = column().apply { setPadding(0, dp(4), 0, dp(4)) }
        root.addView(trackList)

        val listScroll = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        clipList = column().apply { setPadding(0, 0, 0, dp(8)) }
        listScroll.addView(clipList)
        root.addView(listScroll)

        root.addView(label("TRIM SELECTED CLIP (seconds)", 12f, accent).apply { setPadding(0, dp(8), 0, dp(4)) })
        val trimRow = row()
        trimStart = EditText(this).apply {
            hint = "Start"; setTextColor(Color.WHITE); setHintTextColor(0xFF8994A6.toInt())
            setSingleLine(true); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setPadding(dp(10), 0, dp(10), 0); backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
        }
        trimEnd = EditText(this).apply {
            hint = "End"; setTextColor(Color.WHITE); setHintTextColor(0xFF8994A6.toInt())
            setSingleLine(true); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setPadding(dp(10), 0, dp(10), 0); backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
        }
        trimRow.addView(trimStart, params(0, dp(48), 1f))
        trimRow.addView(trimEnd, params(0, dp(48), 1f))
        trimRow.addView(button("Apply trim") { applyTrim() }, params(dp(116), dp(48)))
        root.addView(trimRow)

        val audioPreviewActions = row()
        audioPreviewActions.addView(button("▶ Play audio timeline") {
            audioTimelinePlayer.play(engine.project)
            status.text = "Playing synchronized audio timeline preview"
        }, params(0, dp(44), 1f))
        audioPreviewActions.addView(button("■ Stop audio") {
            audioTimelinePlayer.stop()
            status.text = "Audio preview stopped"
        }, params(0, dp(44), 1f))
        root.addView(audioPreviewActions)

        val actions = row()
        actions.addView(button("Split at playhead") { splitAtPlayhead() }, params(0, dp(48), 1f))
        actions.addView(button("Export full project") { beginProjectExport() }, params(0, dp(48), 1f))
        actions.addView(button("Cancel export") {
            val active = projectExporter
            if (active == null) toast("No project export is running") else active.cancel()
        }, params(0, dp(48), 1f))
        root.addView(actions)
        status = label("Ready · Projects autosave after every edit", 11f, 0xFF9BA7B8.toInt()).apply {
            setPadding(dp(4), dp(8), dp(4), dp(2))
        }
        root.addView(status)
        setContentView(root)
    }

    private fun pickAudio() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, PICK_AUDIO)
    }

    private fun pickVideos() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, PICK_MEDIA)
    }

    @Deprecated("Legacy activity result API retained to avoid adding a dependency to the existing app.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            PICK_MEDIA -> {
                val uris = LinkedHashSet<Uri>()
                data.data?.let { uris.add(it) }
                data.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
                }
                val clips = uris.mapNotNull { uri ->
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: Exception) { }
                    readClip(uri)
                }
                if (clips.isNotEmpty()) {
                    engine.add(clips)
                    selectedClipId = clips.last().id
                    saveNow()
                    refresh()
                    toast("${clips.size} video(s) added")
                } else toast("Could not read the selected video")
            }
            PICK_AUDIO -> {
                val uris = LinkedHashSet<Uri>()
                data.data?.let { uris.add(it) }
                data.clipData?.let { selection ->
                    for (i in 0 until selection.itemCount) selection.getItemAt(i).uri?.let { uris.add(it) }
                }
                val audio = uris.mapNotNull { uri ->
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: Exception) { }
                    readAudioClip(uri)
                }
                if (audio.isNotEmpty()) {
                    engine.addAudio(audio)
                    saveNow()
                    refresh()
                    toast("${audio.size} audio file(s) added to timeline")
                } else toast("Could not read the selected audio")
            }
            EXPORT_MEDIA -> {
                val clip = exportClip ?: return
                val destination = data.data ?: return
                exportClipTo(destination, clip)
            }
            EXPORT_PROJECT -> {
                val destination = data.data ?: return
                exportProjectTo(destination)
            }
        }
    }

    private fun readClip(uri: Uri): VideoClip? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (duration <= 0L) return null
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: "Video ${System.currentTimeMillis()}"
            VideoClip(sourceUri = uri.toString(), displayName = name, sourceDurationMs = duration)
        } catch (_: Exception) { null }
        finally { try { retriever.release() } catch (_: Exception) {} }
    }

    private fun readAudioClip(uri: Uri): AudioClip? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (duration <= 0L) return null
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: "Audio ${System.currentTimeMillis()}"
            AudioClip(sourceUri = uri.toString(), displayName = name, sourceDurationMs = duration)
        } catch (_: Exception) { null }
        finally { try { retriever.release() } catch (_: Exception) {} }
    }

    private fun selected(): VideoClip? = engine.project.clips.firstOrNull { it.id == selectedClipId }

    private fun addTrack(type: TimelineTrackType) {
        val track = engine.addTrack(type)
        saveNow()
        refresh()
        toast("${track.name} created")
    }

    private fun refresh() {
        trackList.removeAllViews()
        engine.project.tracks.sortedBy { it.order }.forEach { track ->
            val card = column().apply {
                background = rounded(panel)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) }
            }
            card.addView(label(
                "${track.name} · ${track.type.name} · ${engine.clipsOnTrack(track.id).size + engine.audioClipsOnTrack(track.id).size + engine.project.textOverlays.count { it.trackId == track.id } + engine.project.effectClips.count { it.trackId == track.id }} item(s)",
                11f, accent
            ))
            val controls = row()
            if (track.type == TimelineTrackType.VIDEO) {
                controls.addView(button("Move selected here") {
                    val id = selectedClipId
                    if (id != null && engine.moveToTrack(id, track.id)) {
                        saveNow(); refresh(); toast("Clip moved to ${track.name}")
                    } else toast("Select a clip and choose an unlocked video track")
                }, params(0, dp(36), 2f))
            }
            controls.addView(button(if (track.muted) "Unmute" else "Mute") {
                engine.setTrackMuted(track.id, !track.muted)
                saveNow(); refresh()
            }, params(0, dp(36), 1f))
            controls.addView(button(if (track.locked) "Unlock" else "Lock") {
                engine.setTrackLocked(track.id, !track.locked)
                saveNow(); refresh()
            }, params(0, dp(36), 1f))
            card.addView(controls)
            trackList.addView(card)
        }

        clipList.removeAllViews()
        val clips = engine.project.clips
        val audioClips = engine.project.audioClips
        if (clips.isEmpty() && audioClips.isEmpty()) {
            clipList.addView(label("No media yet. Add video or audio from this device.", 13f, 0xFFADB8C9.toInt()).apply {
                setPadding(dp(14), dp(22), dp(14), dp(22))
                background = rounded(panel)
            })
        }
        clips.forEachIndexed { index, clip ->
            val card = column().apply {
                background = rounded(if (clip.id == selectedClipId) 0xFF173244.toInt() else panel)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
            }
            val head = row()
            head.addView(label("${index + 1}. ${clip.displayName}", 13f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, params(0, dp(30), 1f))
            head.addView(button("Select") { select(clip) }, params(dp(78), dp(40)))
            head.addView(button("×") { engine.delete(clip.id); if (selectedClipId == clip.id) selectedClipId = engine.project.clips.firstOrNull()?.id; saveNow(); refresh() }, params(dp(44), dp(40)))
            card.addView(head)
            val trackName = engine.track(clip.trackId)?.name ?: "Video"
            card.addView(label("${trackName} · timeline ${seconds(clip.timelineStartMs)}s · source ${seconds(clip.trimStartMs)}s–${seconds(clip.trimEndMs)}s · ${seconds(clip.durationMs)}s", 10f, 0xFFADB8C9.toInt()))
            val controls = row()
            controls.addView(button("↑") { engine.move(clip.id, -1); saveNow(); refresh() }, params(0, dp(38), 1f))
            controls.addView(button("↓") { engine.move(clip.id, 1); saveNow(); refresh() }, params(0, dp(38), 1f))
            controls.addView(button("Preview") { select(clip) }, params(0, dp(38), 1f))
            card.addView(controls)
            clipList.addView(card)
        }
        audioClips.forEachIndexed { index, clip ->
            val card = column().apply {
                background = rounded(panel)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
            }
            val head = row()
            head.addView(label("♫ ${index + 1}. ${clip.displayName}", 13f).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            }, params(0, dp(30), 1f))
            head.addView(button("×") {
                if (engine.deleteAudio(clip.id)) { saveNow(); refresh() }
                else toast("Audio track is locked")
            }, params(dp(44), dp(40)))
            card.addView(head)
            val trackName = engine.track(clip.trackId)?.name ?: "Audio"
            card.addView(label("${trackName} · timeline ${seconds(clip.timelineStartMs)}s · source ${seconds(clip.trimStartMs)}s–${seconds(clip.trimEndMs)}s · ${seconds(clip.durationMs)}s", 10f, 0xFFADB8C9.toInt()))
            val waveformView = AudioWaveformView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply {
                    topMargin = dp(6); bottomMargin = dp(4)
                }
                setSamples(waveformCache[clip.id] ?: FloatArray(0))
            }
            card.addView(waveformView)
            if (!waveformCache.containsKey(clip.id) && waveformJobs.add(clip.id)) {
                thread(name = "jarvis-waveform-${clip.id.take(8)}") {
                    val samples = runCatching {
                        AudioWaveformGenerator.generate(this, Uri.parse(clip.sourceUri))
                    }.getOrNull()
                    runOnUiThread {
                        waveformJobs.remove(clip.id)
                        if (samples != null) {
                            waveformCache[clip.id] = samples
                            if (!isFinishing && waveformView.parent != null) waveformView.setSamples(samples)
                        } else if (!isFinishing && waveformView.parent != null) {
                            waveformView.setUnavailable()
                        }
                    }
                }
            }
            val controls = row()
            controls.addView(button("↑") {
                if (engine.moveAudio(clip.id, -1)) { saveNow(); refresh() }
            }, params(0, dp(38), 1f))
            controls.addView(button("↓") {
                if (engine.moveAudio(clip.id, 1)) { saveNow(); refresh() }
            }, params(0, dp(38), 1f))
            controls.addView(button("Trim 1s") {
                val start = (clip.trimStartMs + 1000L).coerceAtMost(clip.trimEndMs - 1L)
                if (engine.trimAudio(clip.id, start, clip.trimEndMs)) { saveNow(); refresh() }
            }, params(0, dp(38), 1f))
            card.addView(controls)
            val gainLabel = label("Volume · ${(clip.gain * 100).toInt()}%", 10f, 0xFFADB8C9.toInt())
            card.addView(gainLabel)
            val gainControl = SeekBar(this).apply {
                max = 200
                progress = (clip.gain * 100).toInt().coerceIn(0, 200)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) gainLabel.text = "Volume · $progress%"
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        val value = (seekBar?.progress ?: 100) / 100f
                        if (engine.setAudioGain(clip.id, value)) {
                            saveNow()
                            toast("Audio gain saved")
                        }
                    }
                })
            }
            card.addView(gainControl)
            clipList.addView(card)
        }
        engine.project.textOverlays.forEach { overlay ->
            val card = row().apply {
                background = rounded(panel)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) }
            }
            card.addView(label("TEXT · " + overlay.text + " · " + seconds(overlay.startMs) + "s–" + seconds(overlay.endMs) + "s", 11f, accent), params(0, dp(38), 1f))
            card.addView(button("Edit") { showEditTextOverlayDialog(overlay) }, params(dp(62), dp(38)))
            card.addView(button("×") { if (engine.deleteTextOverlay(overlay.id)) { saveNow(); refresh() } }, params(dp(44), dp(38)))
            trackList.addView(card)
        }
        engine.project.effectClips.forEach { effect ->
            val card = row().apply {
                background = rounded(panel)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) }
            }
            card.addView(label("FX · ${effect.effectType} · ${seconds(effect.startMs)}s–${seconds(effect.endMs)}s · ${if (effect.intensity >= 0f) "+" else ""}${(effect.intensity * 100).toInt()}%", 11f, accent), params(0, dp(38), 1f))
            card.addView(button("×") { if (engine.deleteEffectClip(effect.id)) { saveNow(); refresh() } else toast("Effects track is locked") }, params(dp(44), dp(38)))
            trackList.addView(card)
        }
        val current = selected()
        if (current != null) {
            trimStart.setText(seconds(current.trimStartMs))
            trimEnd.setText(seconds(current.trimEndMs))
        } else {
            trimStart.setText(""); trimEnd.setText("")
        }
        status.text = "${clips.size} video · ${audioClips.size} audio · ${engine.project.textOverlays.size} text · ${engine.project.effectClips.size} FX · ${seconds(maxOf(clips.maxOfOrNull { it.timelineEndMs } ?: 0L, audioClips.maxOfOrNull { it.timelineEndMs } ?: 0L, engine.project.textOverlays.maxOfOrNull { it.endMs } ?: 0L, engine.project.effectClips.maxOfOrNull { it.endMs } ?: 0L))}s project · Autosaved"
    }

    private fun showDeviceCapabilities() {
        status.text = "Checking local CPU, memory, thermal and codec capabilities…"
        thread(name = "jarvis-device-capability-scan") {
            val result = runCatching { VideoDeviceCapabilities.inspect(this) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                result.onSuccess { device ->
                    val encoders = device.encoders.take(8).joinToString("\n") { encoder ->
                        val kind = if (encoder.hardwareAccelerated) "hardware" else "software"
                        "• ${encoder.name} · ${encoder.mimeType} · $kind · ${encoder.maxWidth}×${encoder.maxHeight} @ ${encoder.maxFrameRate}fps"
                    }.ifBlank { "No video encoder was reported by Android." }
                    val profiles = device.profiles.joinToString("\n") { "• ${it.label}" }.ifBlank { "No listed H.264 profile is fully supported." }
                    val recommended = device.recommendedProfile?.label ?: "No safe automatic recommendation"
                    val message = buildString {
                        append("CPU cores: ${device.cpuCores}\n")
                        append("ABIs: ${device.supportedAbis.joinToString()}\n")
                        append("RAM: ${VideoDeviceCapabilities.formatBytes(device.availableRamBytes)} free / ${VideoDeviceCapabilities.formatBytes(device.totalRamBytes)} total\n")
                        append("Low-memory signal: ${if (device.lowMemory) "Yes" else "No"}\n")
                        append("App storage available: ${VideoDeviceCapabilities.formatBytes(device.availableStorageBytes)}\n")
                        append("Thermal state: ${device.thermalStatus}\n\n")
                        append("Supported H.264 export profiles:\n$profiles\n\n")
                        append("Suggested starting profile: $recommended\n\n")
                        append("Video encoders:\n$encoders\n\n")
                        append("Android selects the actual codec at export time. This report stays on this device and is not uploaded.")
                    }
                    status.text = "Device scan complete · ${device.encoders.size} video encoder(s) detected"
                    AlertDialog.Builder(this).setTitle("Device & Export Readiness").setMessage(message).setPositiveButton("Close", null).show()
                }.onFailure { error ->
                    status.text = "Device scan unavailable · ${error.message ?: "unknown error"}"
                    toast("Could not inspect device capabilities")
                }
            }
        }
    }

    private fun showTextOverlayDialog() {
        val clip = selected() ?: return toast("Select a video clip first")
        val textInput = EditText(this).apply { hint = "Enter title or caption"; setTextColor(Color.WHITE); setHintTextColor(0xFF8994A6.toInt()) }
        val startInput = EditText(this).apply { hint = "Start seconds"; setTextColor(Color.WHITE); setText(seconds(clip.timelineStartMs)) }
        val endInput = EditText(this).apply { hint = "End seconds"; setTextColor(Color.WHITE); setText(seconds(clip.timelineEndMs)) }
        val content = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(textInput, params(-1, dp(52)))
            addView(startInput, params(-1, dp(48)))
            addView(endInput, params(-1, dp(48)))
        }
        AlertDialog.Builder(this).setTitle("Add timed text overlay").setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add text") { _, _ ->
                val start = ((startInput.text.toString().toDoubleOrNull() ?: 0.0) * 1000).toLong()
                val end = ((endInput.text.toString().toDoubleOrNull() ?: 0.0) * 1000).toLong()
                if (engine.addTextOverlay(textInput.text.toString(), start, end)) {
                    saveNow(); refresh(); toast("Text overlay added to project render")
                } else toast("Enter text and a valid time range")
            }.show()
    }

    private fun showEditTextOverlayDialog(overlay: TextOverlayClip) {
        val textInput = EditText(this).apply { setText(overlay.text); setTextColor(Color.WHITE); setHintTextColor(0xFF8994A6.toInt()) }
        val startInput = EditText(this).apply { hint = "Start seconds"; setTextColor(Color.WHITE); setText(seconds(overlay.startMs)) }
        val endInput = EditText(this).apply { hint = "End seconds"; setTextColor(Color.WHITE); setText(seconds(overlay.endMs)) }
        val fontSize = SeekBar(this).apply { max = 84; progress = (overlay.fontSizeSp.toInt() - 12).coerceIn(0, 84) }
        val fontLabel = label("Font size · ${fontSize.progress + 12}sp", 12f, accent)
        fontSize.setOnSeekBarChangeListener(simpleSeek { fontLabel.text = "Font size · ${it + 12}sp" })
        val position = SeekBar(this).apply { max = 90; progress = ((overlay.verticalPosition - 0.05f) * 100f).toInt().coerceIn(0, 90) }
        val positionLabel = label("Vertical position · ${position.progress + 5}%", 12f, accent)
        position.setOnSeekBarChangeListener(simpleSeek { positionLabel.text = "Vertical position · ${it + 5}%" })
        val colorNames = arrayOf("White", "Cyan", "Yellow", "Red")
        val colorValues = intArrayOf(Color.WHITE, accent, Color.YELLOW, Color.RED)
        val colorPicker = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@VideoCreatorActivity, android.R.layout.simple_spinner_dropdown_item, colorNames)
            setSelection(colorValues.indexOf(overlay.colorArgb).coerceAtLeast(0))
        }
        val content = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(textInput, params(-1, dp(52)))
            addView(startInput, params(-1, dp(48)))
            addView(endInput, params(-1, dp(48)))
            addView(fontLabel); addView(fontSize, params(-1, dp(42)))
            addView(positionLabel); addView(position, params(-1, dp(42)))
            addView(label("Text color", 12f, accent)); addView(colorPicker, params(-1, dp(48)))
        }
        AlertDialog.Builder(this).setTitle("Edit text overlay").setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val start = ((startInput.text.toString().toDoubleOrNull() ?: 0.0) * 1000).toLong()
                val end = ((endInput.text.toString().toDoubleOrNull() ?: 0.0) * 1000).toLong()
                val saved = engine.updateTextOverlay(
                    overlay.id,
                    textInput.text.toString(),
                    start,
                    end,
                    (fontSize.progress + 12).toFloat(),
                    colorValues[colorPicker.selectedItemPosition.coerceIn(colorValues.indices)],
                    (position.progress + 5) / 100f
                )
                if (saved) { saveNow(); refresh(); toast("Text overlay updated for project export") }
                else toast("No change saved · check the text and time range")
            }.show()
    }

    private fun showEffectClipDialog() {
        val clip = selected() ?: return toast("Select a video clip first")
        val effectTypes = arrayOf("BRIGHTNESS", "CONTRAST", "SATURATION", "HUE", "LIGHTNESS")
        val typePicker = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@VideoCreatorActivity, android.R.layout.simple_spinner_dropdown_item, effectTypes)
        }
        val startInput = EditText(this).apply { hint = "Start seconds"; setTextColor(Color.WHITE); setText(seconds(clip.timelineStartMs)) }
        val endInput = EditText(this).apply { hint = "End seconds"; setTextColor(Color.WHITE); setText(seconds(clip.timelineEndMs)) }
        val intensity = SeekBar(this).apply { max = 200; progress = 125 }
        val intensityLabel = label("Strength · +25%", 12f, accent)
        intensity.setOnSeekBarChangeListener(simpleSeek { value ->
            val signed = value - 100
            intensityLabel.text = "Strength · ${if (signed >= 0) "+" else ""}$signed%"
        })
        val content = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(label("Effect type", 12f, accent))
            addView(typePicker, params(-1, dp(48)))
            addView(startInput, params(-1, dp(48)))
            addView(endInput, params(-1, dp(48)))
            addView(intensityLabel)
            addView(intensity, params(-1, dp(42)))
        }
        AlertDialog.Builder(this).setTitle("Add timed effect clip").setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add effect") { _, _ ->
                val start = ((startInput.text.toString().toDoubleOrNull() ?: 0.0) * 1000).toLong()
                val end = ((endInput.text.toString().toDoubleOrNull() ?: 0.0) * 1000).toLong()
                val strength = (intensity.progress - 100) / 100f
                if (engine.addEffectClip(typePicker.selectedItem.toString(), start, end, strength)) {
                    saveNow(); refresh(); toast("Timed effect added to the export timeline")
                } else toast("Enter a valid effect time range")
            }.show()
    }

    private fun showChromaKeyDialog() {
        val current = engine.project.effectSettings
        val enabled = android.widget.Switch(this).apply {
            text = "Enable chroma key"
            setTextColor(Color.WHITE)
            isChecked = current.chromaKeyEnabled
        }
        val colors = arrayOf("Green screen", "Blue screen", "Red screen")
        val values = intArrayOf(Color.GREEN, Color.BLUE, Color.RED)
        val picker = Spinner(this).apply {
            adapter = ArrayAdapter(this@VideoCreatorActivity, android.R.layout.simple_spinner_dropdown_item, colors)
            setSelection(values.indexOf(current.chromaKeyColorArgb).coerceAtLeast(0))
        }
        val strength = SeekBar(this).apply { max = 100; progress = (current.chromaKeyStrength * 100f).toInt() }
        val strengthLabel = label("Key strength · ${strength.progress}%", 12f, accent)
        strength.setOnSeekBarChangeListener(simpleSeek { strengthLabel.text = "Key strength · $it%" })
        val content = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(enabled)
            addView(label("Background color", 12f, accent))
            addView(picker, params(-1, dp(48)))
            addView(strengthLabel); addView(strength, params(-1, dp(42)))
            addView(label("Keyed pixels become transparent. Place replacement footage on a lower video track.", 11f, 0xFFB8C9D8.toInt()))
        }
        AlertDialog.Builder(this).setTitle("Chroma Key").setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply") { _, _ ->
                engine.setEffectSettings(current.copy(
                    chromaKeyEnabled = enabled.isChecked,
                    chromaKeyColorArgb = values[picker.selectedItemPosition.coerceIn(values.indices)],
                    chromaKeyStrength = strength.progress / 100f
                ))
                saveNow(); refresh(); toast("Chroma key saved for project export")
            }.show()
    }

    private fun showLutDialog() {
        val presets = arrayOf("None", "Cinematic", "Warm", "Cool", "Vintage")
        val keys = arrayOf("NONE", "CINEMATIC", "WARM", "COOL", "VINTAGE")
        val picker = Spinner(this).apply {
            adapter = ArrayAdapter(this@VideoCreatorActivity, android.R.layout.simple_spinner_dropdown_item, presets)
            setSelection(keys.indexOf(engine.project.effectSettings.lutPreset).coerceAtLeast(0))
        }
        val content = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(label("GPU 3D color lookup preset", 12f, accent))
            addView(picker, params(-1, dp(50)))
        }
        AlertDialog.Builder(this).setTitle("LUT Looks").setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply") { _, _ ->
                engine.setEffectSettings(engine.project.effectSettings.copy(lutPreset = keys[picker.selectedItemPosition.coerceIn(keys.indices)]))
                saveNow(); refresh(); toast("LUT look saved for project export")
            }.show()
    }

    private fun detectBeats() {
        val audio = engine.project.audioClips.firstOrNull() ?: return toast("Add an audio clip first")
        val samples = waveformCache[audio.id]
        if (samples != null) {
            val markers = VideoBeatDetector.detect(samples, audio.durationMs)
            status.text = if (markers.isEmpty()) "No clear beat peaks found" else
                "Beat markers · " + markers.take(14).joinToString(" · ") { seconds(it) + "s" }
            toast("${markers.size} beat markers detected")
            return
        }
        if (!waveformJobs.add(audio.id)) return toast("Audio analysis is already running")
        status.text = "Analyzing audio peaks…"
        thread(name = "jarvis-beat-detect") {
            val decoded = runCatching { AudioWaveformGenerator.generate(this, Uri.parse(audio.sourceUri)) }.getOrNull()
            val markers = decoded?.let { VideoBeatDetector.detect(it, audio.durationMs) }.orEmpty()
            runOnUiThread {
                waveformJobs.remove(audio.id)
                if (decoded != null) waveformCache[audio.id] = decoded
                status.text = if (markers.isEmpty()) "No clear beat peaks found" else
                    "Beat markers · " + markers.take(14).joinToString(" · ") { seconds(it) + "s" }
                toast("${markers.size} beat markers detected")
            }
        }
    }

    private fun showColorGradeDialog() {
        val current = engine.project.effectSettings
        val hue = SeekBar(this).apply { max = 360; progress = (current.hueDegrees + 180).toInt() }
        val saturation = SeekBar(this).apply { max = 200; progress = (current.saturation + 100).toInt() }
        val lightness = SeekBar(this).apply { max = 200; progress = (current.lightness + 100).toInt() }
        val brightness = SeekBar(this).apply { max = 200; progress = ((current.brightness + 1f) * 100).toInt() }
        val contrast = SeekBar(this).apply { max = 200; progress = ((current.contrast + 1f) * 100).toInt() }
        val hueLabel = label("Hue · " + current.hueDegrees.toInt() + "°", 12f, accent)
        val saturationLabel = label("Saturation · " + current.saturation.toInt(), 12f, accent)
        val lightnessLabel = label("Lightness · " + current.lightness.toInt(), 12f, accent)
        val brightnessLabel = label("Brightness · " + (current.brightness * 100).toInt(), 12f, accent)
        val contrastLabel = label("Contrast · " + (current.contrast * 100).toInt(), 12f, accent)
        hue.setOnSeekBarChangeListener(simpleSeek { value -> hueLabel.text = "Hue · " + (value - 180) + "°" })
        saturation.setOnSeekBarChangeListener(simpleSeek { value -> saturationLabel.text = "Saturation · " + (value - 100) })
        lightness.setOnSeekBarChangeListener(simpleSeek { value -> lightnessLabel.text = "Lightness · " + (value - 100) })
        brightness.setOnSeekBarChangeListener(simpleSeek { value -> brightnessLabel.text = "Brightness · " + (value - 100) })
        contrast.setOnSeekBarChangeListener(simpleSeek { value -> contrastLabel.text = "Contrast · " + (value - 100) })
        val content = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(hueLabel); addView(hue, params(-1, dp(42)))
            addView(saturationLabel); addView(saturation, params(-1, dp(42)))
            addView(lightnessLabel); addView(lightness, params(-1, dp(42)))
            addView(brightnessLabel); addView(brightness, params(-1, dp(42)))
            addView(contrastLabel); addView(contrast, params(-1, dp(42)))
        }
        AlertDialog.Builder(this).setTitle("Project color grading").setView(content)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Reset") { _, _ -> engine.setEffectSettings(VideoEffectSettings()); saveNow(); refresh() }
            .setPositiveButton("Apply") { _, _ ->
                engine.setEffectSettings(VideoEffectSettings((hue.progress - 180).toFloat(), (saturation.progress - 100).toFloat(), (lightness.progress - 100).toFloat(), ((brightness.progress - 100) / 100f), ((contrast.progress - 100) / 100f)))
                saveNow(); refresh(); toast("Color grade saved for full-project export")
            }.show()
    }

    private fun simpleSeek(onProgress: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { onProgress(progress) }
        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
        override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
    }

    private fun select(clip: VideoClip) {
        selectedClipId = clip.id
        try {
            preview.setVideoURI(Uri.parse(clip.sourceUri))
            preview.setOnPreparedListener { media ->
                media.isLooping = false
                preview.seekTo(clip.trimStartMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
            preview.setMediaController(MediaController(this).apply { setAnchorView(preview) })
            refresh()
        } catch (_: Exception) { toast("This video cannot be previewed") }
    }

    private fun applyTrim() {
        val clip = selected() ?: return toast("Select a clip first")
        val start = ((trimStart.text.toString().toDoubleOrNull() ?: 0.0) * 1000).toLong()
        val end = ((trimEnd.text.toString().toDoubleOrNull() ?: clip.sourceDurationMs / 1000.0) * 1000).toLong()
        if (engine.trim(clip.id, start, end)) {
            saveNow(); refresh(); toast("Trim applied · original video unchanged")
        } else toast("Enter a valid start and end time")
    }

    private fun splitAtPlayhead() {
        val clip = selected() ?: return toast("Select a clip first")
        val absolute = preview.currentPosition.toLong().coerceIn(clip.trimStartMs, clip.trimEndMs)
        if (engine.split(clip.id, absolute)) {
            selectedClipId = engine.project.clips.firstOrNull { it.trimStartMs == clip.trimStartMs && it.trimEndMs == absolute && it.sourceUri == clip.sourceUri }?.id
            saveNow(); refresh(); selected()?.let { select(it) }; toast("Clip split")
        } else toast("Play the clip and pause at a point inside the selected trim range")
    }

    private fun beginExport() {
        val clip = selected() ?: return toast("Select a clip first")
        exportClip = clip
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/mp4"
            putExtra(Intent.EXTRA_TITLE, clip.displayName.substringBeforeLast('.') + "-export.mp4")
        }
        startActivityForResult(intent, EXPORT_MEDIA)
    }

    private fun beginProjectExport() {
        if (engine.project.clips.isEmpty()) return toast("Add video clips first")
        val report = VideoDeviceCapabilities.inspect(this)
        val profiles = report.profiles.ifEmpty { listOf(selectedExportProfile) }
        val picker = Spinner(this).apply {
            adapter = ArrayAdapter(this@VideoCreatorActivity, android.R.layout.simple_spinner_dropdown_item, profiles.map { it.label })
            setSelection(profiles.indexOfFirst { it.width == selectedExportProfile.width && it.height == selectedExportProfile.height && it.frameRate == selectedExportProfile.frameRate }.coerceAtLeast(0))
        }
        val bitrate = SeekBar(this).apply {
            max = 38
            progress = ((selectedExportProfile.bitrateBps / 1_000_000f).toInt() - 2).coerceIn(0, 38)
        }
        val bitrateLabel = label("Video bitrate · ${bitrate.progress + 2} Mbps", 13f, accent)
        bitrate.setOnSeekBarChangeListener(simpleSeek { bitrateLabel.text = "Video bitrate · ${it + 2} Mbps" })
        val content = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(label("Resolution · aspect ratio · frame rate", 12f, accent))
            addView(picker, params(-1, dp(52)))
            addView(bitrateLabel)
            addView(bitrate, params(-1, dp(44)))
            addView(label("The list contains profiles reported by this device. Output uses fit/letterbox to avoid stretching.", 11f, 0xFFADB8C9.toInt()))
        }
        AlertDialog.Builder(this).setTitle("Export settings").setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Choose save location") { _, _ ->
                selectedExportProfile = profiles[picker.selectedItemPosition.coerceIn(profiles.indices)].copy(
                    bitrateBps = (bitrate.progress + 2) * 1_000_000
                )
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "video/mp4"
                    putExtra(Intent.EXTRA_TITLE, "JARVIS-Video-Project.mp4")
                }
                startActivityForResult(intent, EXPORT_PROJECT)
            }.show()
    }

    private fun exportProjectTo(destination: Uri) {
        status.text = "Preparing full project export…"
        val exporter = Media3ProjectExporter(
            context = this,
            onProgress = { message -> runOnUiThread { if (!isFinishing) status.text = message } },
            onComplete = {
                runOnUiThread {
                    if (!isFinishing) {
                        status.text = "Full project MP4 exported successfully"
                        toast("Final project video saved")
                    }
                }
            },
            onFailure = { message ->
                runOnUiThread {
                    if (!isFinishing) {
                        status.text = "Project export failed · $message"
                        toast("Export failed: $message")
                    }
                }
            }
        )
        projectExporter = exporter
        try {
            exporter.start(engine.project, destination, selectedExportProfile)
        } catch (error: Exception) {
            status.text = "Project export unavailable · ${error.message ?: "invalid timeline"}"
            toast("Export: ${error.message ?: "invalid timeline"}")
        }
    }

    private fun exportClipTo(destination: Uri, clip: VideoClip) {
        status.text = "Exporting selected clip…"
        thread(name = "jarvis-video-export") {
            try {
                val pfd = contentResolver.openFileDescriptor(destination, "w")
                    ?: throw IllegalStateException("Cannot open destination")
                pfd.use { descriptor ->
                    val sourcePfd = contentResolver.openFileDescriptor(Uri.parse(clip.sourceUri), "r")
                        ?: throw IllegalStateException("Cannot open source video")
                    sourcePfd.use { sourceDescriptor ->
                    val extractor = MediaExtractor()
                    val muxer = MediaMuxer(descriptor.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    try {
                        extractor.setDataSource(sourceDescriptor.fileDescriptor)
                        val trackMap = HashMap<Int, Int>()
                        var videoTracks = 0
                        var rotation = 0
                        for (i in 0 until extractor.trackCount) {
                            val format = extractor.getTrackFormat(i)
                            val mime = format.getString(android.media.MediaFormat.KEY_MIME) ?: continue
                            if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                                trackMap[i] = muxer.addTrack(format)
                                extractor.selectTrack(i)
                                if (mime.startsWith("video/")) videoTracks++
                            }
                        }
                        if (videoTracks == 0) throw IllegalStateException("No video track found")
                        try {
                            val retriever = MediaMetadataRetriever()
                            retriever.setDataSource(this, Uri.parse(clip.sourceUri))
                            rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                            retriever.release()
                        } catch (_: Exception) { }
                        if (rotation in listOf(90, 180, 270)) muxer.setOrientationHint(rotation)
                        muxer.start()
                        val startUs = clip.trimStartMs * 1000L
                        val endUs = clip.trimEndMs * 1000L
                        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        val buffer = ByteBuffer.allocate(8 * 1024 * 1024)
                        val info = MediaCodec.BufferInfo()
                        var wrotePreRollVideoSync = false
                        while (true) {
                            val sourceTrack = extractor.sampleTrackIndex
                            val timeUs = extractor.sampleTime
                            if (sourceTrack < 0 || timeUs < 0 || timeUs > endUs) break
                            val outputTrack = trackMap[sourceTrack]
                            if (outputTrack != null) {
                                val mime = extractor.getTrackFormat(sourceTrack).getString(android.media.MediaFormat.KEY_MIME) ?: ""
                                val beforeStart = timeUs < startUs
                                // Keep the preceding video sync sample as the first decodable frame;
                                // audio samples before the requested trim point are omitted.
                                val keepPreRollSync = beforeStart && mime.startsWith("video/") &&
                                    !wrotePreRollVideoSync && (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                                if (!beforeStart || keepPreRollSync) {
                                    buffer.clear()
                                    val size = extractor.readSampleData(buffer, 0)
                                    if (size < 0) break
                                    info.offset = 0
                                    info.size = size
                                    info.presentationTimeUs = if (beforeStart) 0L else timeUs - startUs
                                    info.flags = extractor.sampleFlags
                                    muxer.writeSampleData(outputTrack, buffer, info)
                                    if (keepPreRollSync) wrotePreRollVideoSync = true
                                }
                            }
                            if (!extractor.advance()) break
                        }
                        muxer.stop()
                    } finally {
                        try { extractor.release() } catch (_: Exception) {}
                        try { muxer.release() } catch (_: Exception) {}
                    }
                    }
                }
                runOnUiThread { status.text = "Export complete · selected clip saved as MP4"; toast("MP4 export complete") }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Export failed · ${e.message ?: "media error"}"
                    toast("Export failed: ${e.message ?: "media error"}")
                }
            }
        }
    }

    private fun saveNow() {
        try { VideoProjectStore.save(this, engine.project) }
        catch (e: Exception) { status.text = "Save failed: ${e.message ?: "storage error"}" }
    }

    private fun seconds(ms: Long): String = String.format(Locale.US, "%.2f", ms / 1000.0)
    private fun rounded(color: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor((color and 0x00FFFFFF) or 0x6630445A)
        cornerRadius = dp(18).toFloat()
        setStroke(dp(1), 0x55E4F5FF)
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onStop() {
        saveNow()
        audioTimelinePlayer.stop()
        try { preview.stopPlayback() } catch (_: Exception) {}
        super.onStop()
    }
}
