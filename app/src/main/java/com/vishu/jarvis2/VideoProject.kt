package com.vishu.jarvis2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class TimelineTrackType { VIDEO, AUDIO, TEXT, EFFECT }

data class TimelineTrack(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: TimelineTrackType,
    val muted: Boolean = false,
    val locked: Boolean = false,
    val order: Int = 0
)

/**
 * Non-destructive source-media reference placed on a timeline track.
 * Source time and timeline time are separate millisecond timebases.
 */
data class VideoClip(
    val id: String = UUID.randomUUID().toString(),
    val sourceUri: String,
    val displayName: String,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    val trackId: String = "video-1",
    val timelineStartMs: Long = 0L
) {
    val durationMs: Long get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)
    val timelineEndMs: Long get() = timelineStartMs + durationMs
}

data class AudioClip(
    val id: String = UUID.randomUUID().toString(),
    val sourceUri: String,
    val displayName: String,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    val trackId: String = "audio-1",
    val timelineStartMs: Long = 0L,
    val gain: Float = 1f
) {
    val durationMs: Long get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)
    val timelineEndMs: Long get() = timelineStartMs + durationMs
}

data class TextOverlayClip(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val trackId: String,
    val fontSizeSp: Float = 30f,
    val colorArgb: Int = android.graphics.Color.WHITE,
    val verticalPosition: Float = 0.82f
)

data class VideoEffectClip(
    val id: String = UUID.randomUUID().toString(),
    val effectType: String,
    val startMs: Long,
    val endMs: Long,
    val trackId: String,
    val intensity: Float = 0.25f
)

data class VideoEffectSettings(
    val hueDegrees: Float = 0f,
    val saturation: Float = 0f,
    val lightness: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val chromaKeyEnabled: Boolean = false,
    val chromaKeyColorArgb: Int = android.graphics.Color.GREEN,
    val chromaKeyStrength: Float = 0.85f,
    val lutPreset: String = "NONE"
)

data class VideoProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "My Video Project",
    val clips: List<VideoClip> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
    val tracks: List<TimelineTrack> = listOf(
        TimelineTrack(id = "video-1", name = "Video 1", type = TimelineTrackType.VIDEO)
    ),
    val audioClips: List<AudioClip> = emptyList(),
    val textOverlays: List<TextOverlayClip> = emptyList(),
    val effectSettings: VideoEffectSettings = VideoEffectSettings(),
    val effectClips: List<VideoEffectClip> = emptyList()
)

/** Editing operations mutate project metadata only; original media is never rewritten. */
class VideoTimelineEngine(initial: VideoProject = VideoProject()) {
    private data class Snapshot(
        val clips: List<VideoClip>,
        val audioClips: List<AudioClip>,
        val tracks: List<TimelineTrack>,
        val textOverlays: List<TextOverlayClip>,
        val effectSettings: VideoEffectSettings,
        val effectClips: List<VideoEffectClip>
    )

    private var projectState: VideoProject = normalize(initial)
    private val undoStack = ArrayDeque<Snapshot>()
    private val redoStack = ArrayDeque<Snapshot>()

    val project: VideoProject get() = projectState
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    private fun normalize(project: VideoProject): VideoProject {
        val suppliedTracks = if (project.tracks.isEmpty()) {
            listOf(TimelineTrack(id = "video-1", name = "Video 1", type = TimelineTrackType.VIDEO))
        } else project.tracks
        val tracks = suppliedTracks.mapIndexed { index, track -> track.copy(order = index) }.let { ordered ->
            if (ordered.any { it.type == TimelineTrackType.VIDEO }) ordered
            else ordered + TimelineTrack(id = "video-1", name = "Video 1", type = TimelineTrackType.VIDEO, order = ordered.size)
        }
        val withAudioTrack = if (project.audioClips.isNotEmpty() && tracks.none { it.type == TimelineTrackType.AUDIO }) {
            tracks + TimelineTrack(id = "audio-1", name = "Audio 1", type = TimelineTrackType.AUDIO, order = tracks.size)
        } else tracks
        val normalizedTracks = if (project.effectClips.isNotEmpty() && withAudioTrack.none { it.type == TimelineTrackType.EFFECT }) {
            withAudioTrack + TimelineTrack(id = "effects-1", name = "Effects 1", type = TimelineTrackType.EFFECT, order = withAudioTrack.size)
        } else withAudioTrack
        val defaultVideoTrack = normalizedTracks.first { it.type == TimelineTrackType.VIDEO }.id
        val defaultAudioTrack = normalizedTracks.firstOrNull { it.type == TimelineTrackType.AUDIO }?.id
        val validIds = normalizedTracks.mapTo(HashSet()) { it.id }
        val clips = project.clips.map { clip ->
            val target = normalizedTracks.firstOrNull { it.id == clip.trackId && it.type == TimelineTrackType.VIDEO }?.id ?: defaultVideoTrack
            clip.copy(trackId = target)
        }
        val audioClips = project.audioClips.map { clip ->
            val target = normalizedTracks.firstOrNull { it.id == clip.trackId && it.type == TimelineTrackType.AUDIO }?.id ?: defaultAudioTrack!!
            clip.copy(trackId = target)
        }
        val textTrack = normalizedTracks.firstOrNull { it.type == TimelineTrackType.TEXT }?.id
        val overlays = project.textOverlays.map { overlay ->
            overlay.copy(trackId = normalizedTracks.firstOrNull { it.id == overlay.trackId && it.type == TimelineTrackType.TEXT }?.id ?: textTrack ?: overlay.trackId)
        }
        val effectTrack = normalizedTracks.firstOrNull { it.type == TimelineTrackType.EFFECT }?.id
        val effects = project.effectClips.map { effect ->
            effect.copy(trackId = normalizedTracks.firstOrNull { it.id == effect.trackId && it.type == TimelineTrackType.EFFECT }?.id ?: effectTrack ?: effect.trackId)
        }
        return project.copy(clips = clips, audioClips = audioClips, tracks = normalizedTracks.mapIndexed { i, t -> t.copy(order = i) }, textOverlays = overlays, effectClips = effects)
    }

    private fun snapshot() = Snapshot(projectState.clips.toList(), projectState.audioClips.toList(), projectState.tracks.toList(), projectState.textOverlays.toList(), projectState.effectSettings, projectState.effectClips.toList())

    private fun checkpoint() {
        undoStack.addLast(snapshot())
        while (undoStack.size > 100) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun changed(
        clips: List<VideoClip> = projectState.clips,
        tracks: List<TimelineTrack> = projectState.tracks,
        audioClips: List<AudioClip> = projectState.audioClips,
        textOverlays: List<TextOverlayClip> = projectState.textOverlays,
        effectSettings: VideoEffectSettings = projectState.effectSettings,
        effectClips: List<VideoEffectClip> = projectState.effectClips
    ) {
        projectState = projectState.copy(
            clips = clips,
            audioClips = audioClips,
            tracks = tracks.mapIndexed { index, track -> track.copy(order = index) },
            textOverlays = textOverlays,
            effectSettings = effectSettings,
            effectClips = effectClips,
            updatedAt = System.currentTimeMillis()
        )
    }

    fun track(trackId: String): TimelineTrack? = projectState.tracks.firstOrNull { it.id == trackId }

    fun clipsOnTrack(trackId: String): List<VideoClip> =
        projectState.clips.filter { it.trackId == trackId }.sortedBy { it.timelineStartMs }

    fun audioClipsOnTrack(trackId: String): List<AudioClip> =
        projectState.audioClips.filter { it.trackId == trackId }.sortedBy { it.timelineStartMs }

    fun addAudio(clips: List<AudioClip>, trackId: String? = null) {
        if (clips.isEmpty()) return
        var target = trackId?.let(::track)
            ?: projectState.tracks.firstOrNull { it.type == TimelineTrackType.AUDIO && !it.locked }
        if (target == null) target = addTrack(TimelineTrackType.AUDIO)
        if (target.type != TimelineTrackType.AUDIO || target.locked) return
        checkpoint()
        var nextStart = audioClipsOnTrack(target.id).maxOfOrNull { it.timelineEndMs } ?: 0L
        val positioned = clips.map { clip ->
            clip.copy(trackId = target.id, timelineStartMs = nextStart).also { nextStart += it.durationMs }
        }
        changed(audioClips = projectState.audioClips + positioned)
    }

    fun deleteAudio(clipId: String): Boolean {
        val clip = projectState.audioClips.firstOrNull { it.id == clipId } ?: return false
        if (track(clip.trackId)?.locked == true) return false
        checkpoint()
        changed(audioClips = projectState.audioClips.filterNot { it.id == clipId })
        return true
    }

    fun moveAudio(clipId: String, offset: Int): Boolean {
        val clip = projectState.audioClips.firstOrNull { it.id == clipId } ?: return false
        if (track(clip.trackId)?.locked == true) return false
        val items = audioClipsOnTrack(clip.trackId)
        val from = items.indexOfFirst { it.id == clipId }
        val to = from + offset
        if (from < 0 || to !in items.indices) return false
        checkpoint()
        val reordered = items.toMutableList()
        val moved = reordered.removeAt(from)
        reordered.add(to, moved)
        var cursor = 0L
        val positions = reordered.associate { item ->
            item.id to item.copy(timelineStartMs = cursor).also { cursor += it.durationMs }
        }
        changed(audioClips = projectState.audioClips.map { positions[it.id] ?: it })
        return true
    }

    fun setAudioGain(clipId: String, gain: Float): Boolean {
        val index = projectState.audioClips.indexOfFirst { it.id == clipId }
        if (index < 0) return false
        val old = projectState.audioClips[index]
        if (track(old.trackId)?.locked == true) return false
        val safeGain = gain.coerceIn(0f, 2f)
        if (kotlin.math.abs(old.gain - safeGain) < 0.001f) return false
        checkpoint()
        val items = projectState.audioClips.toMutableList()
        items[index] = old.copy(gain = safeGain)
        changed(audioClips = items)
        return true
    }

    fun trimAudio(clipId: String, startMs: Long, endMs: Long): Boolean {
        val index = projectState.audioClips.indexOfFirst { it.id == clipId }
        if (index < 0) return false
        val old = projectState.audioClips[index]
        if (track(old.trackId)?.locked == true) return false
        val start = startMs.coerceIn(0L, old.sourceDurationMs)
        val end = endMs.coerceIn(0L, old.sourceDurationMs)
        if (end <= start || (start == old.trimStartMs && end == old.trimEndMs)) return false
        checkpoint()
        val items = projectState.audioClips.toMutableList()
        items[index] = old.copy(trimStartMs = start, trimEndMs = end,
            timelineStartMs = (old.timelineStartMs + start - old.trimStartMs).coerceAtLeast(0L))
        changed(audioClips = items)
        return true
    }

    fun addTextOverlay(text: String, startMs: Long, endMs: Long): Boolean {
        val safeText = text.trim().take(240)
        if (safeText.isBlank() || endMs <= startMs) return false
        var target = projectState.tracks.firstOrNull { it.type == TimelineTrackType.TEXT && !it.locked }
        if (target == null) target = addTrack(TimelineTrackType.TEXT)
        checkpoint()
        changed(textOverlays = projectState.textOverlays + TextOverlayClip(text = safeText, startMs = startMs.coerceAtLeast(0L), endMs = endMs, trackId = target.id))
        return true
    }

    fun deleteTextOverlay(id: String): Boolean {
        val overlay = projectState.textOverlays.firstOrNull { it.id == id } ?: return false
        if (track(overlay.trackId)?.locked == true) return false
        checkpoint()
        changed(textOverlays = projectState.textOverlays.filterNot { it.id == id })
        return true
    }

    fun addEffectClip(effectType: String, startMs: Long, endMs: Long, intensity: Float): Boolean {
        val safeType = effectType.trim().uppercase()
        val supportedTypes = setOf("BRIGHTNESS", "CONTRAST", "SATURATION", "HUE", "LIGHTNESS")
        if (safeType !in supportedTypes || startMs < 0L || endMs <= startMs) return false
        var target = projectState.tracks.firstOrNull { it.type == TimelineTrackType.EFFECT && !it.locked }
        if (target == null) target = addTrack(TimelineTrackType.EFFECT)
        checkpoint()
        val clip = VideoEffectClip(effectType = safeType, startMs = startMs, endMs = endMs, trackId = target.id, intensity = intensity.coerceIn(-1f, 1f))
        changed(effectClips = projectState.effectClips + clip)
        return true
    }

    fun deleteEffectClip(id: String): Boolean {
        val clip = projectState.effectClips.firstOrNull { it.id == id } ?: return false
        if (track(clip.trackId)?.locked == true) return false
        checkpoint()
        changed(effectClips = projectState.effectClips.filterNot { it.id == id })
        return true
    }

    fun updateTextOverlay(
        id: String,
        text: String,
        startMs: Long,
        endMs: Long,
        fontSizeSp: Float,
        colorArgb: Int,
        verticalPosition: Float
    ): Boolean {
        val index = projectState.textOverlays.indexOfFirst { it.id == id }
        if (index < 0 || track(projectState.textOverlays[index].trackId)?.locked == true) return false
        val safeText = text.trim().take(240)
        if (safeText.isBlank() || startMs < 0L || endMs <= startMs) return false
        val old = projectState.textOverlays[index]
        val updated = old.copy(
            text = safeText,
            startMs = startMs,
            endMs = endMs,
            fontSizeSp = fontSizeSp.coerceIn(12f, 96f),
            colorArgb = colorArgb,
            verticalPosition = verticalPosition.coerceIn(0.05f, 0.95f)
        )
        if (updated == old) return false
        checkpoint()
        val overlays = projectState.textOverlays.toMutableList()
        overlays[index] = updated
        changed(textOverlays = overlays)
        return true
    }

    fun setEffectSettings(settings: VideoEffectSettings) {
        val safe = settings.copy(
            hueDegrees = settings.hueDegrees.coerceIn(-180f, 180f),
            saturation = settings.saturation.coerceIn(-100f, 100f),
            lightness = settings.lightness.coerceIn(-100f, 100f),
            brightness = settings.brightness.coerceIn(-1f, 1f),
            contrast = settings.contrast.coerceIn(-1f, 1f),
            chromaKeyStrength = settings.chromaKeyStrength.coerceIn(0f, 1f),
            lutPreset = settings.lutPreset.uppercase().takeIf { it in setOf("NONE", "CINEMATIC", "WARM", "COOL", "VINTAGE") } ?: "NONE"
        )
        if (safe == projectState.effectSettings) return
        checkpoint()
        changed(effectSettings = safe)
    }

    fun addTrack(type: TimelineTrackType, name: String? = null): TimelineTrack {
        val count = projectState.tracks.count { it.type == type } + 1
        val defaultName = when (type) {
            TimelineTrackType.VIDEO -> "Video"
            TimelineTrackType.AUDIO -> "Audio"
            TimelineTrackType.TEXT -> "Text"
            TimelineTrackType.EFFECT -> "Effects"
        }
        val created = TimelineTrack(
            name = name?.takeIf { it.isNotBlank() } ?: "$defaultName $count",
            type = type,
            order = projectState.tracks.size
        )
        checkpoint()
        changed(tracks = projectState.tracks + created)
        return created
    }

    fun setTrackMuted(trackId: String, muted: Boolean): Boolean {
        val index = projectState.tracks.indexOfFirst { it.id == trackId }
        if (index < 0 || projectState.tracks[index].muted == muted) return false
        checkpoint()
        val tracks = projectState.tracks.toMutableList()
        tracks[index] = tracks[index].copy(muted = muted)
        changed(tracks = tracks)
        return true
    }

    fun setTrackLocked(trackId: String, locked: Boolean): Boolean {
        val index = projectState.tracks.indexOfFirst { it.id == trackId }
        if (index < 0 || projectState.tracks[index].locked == locked) return false
        checkpoint()
        val tracks = projectState.tracks.toMutableList()
        tracks[index] = tracks[index].copy(locked = locked)
        changed(tracks = tracks)
        return true
    }

    fun moveTrack(trackId: String, offset: Int): Boolean {
        val from = projectState.tracks.indexOfFirst { it.id == trackId }
        val to = from + offset
        if (from < 0 || to !in projectState.tracks.indices) return false
        checkpoint()
        val tracks = projectState.tracks.toMutableList()
        val item = tracks.removeAt(from)
        tracks.add(to, item)
        changed(tracks = tracks)
        return true
    }

    fun moveToTrack(clipId: String, targetTrackId: String): Boolean {
        val index = projectState.clips.indexOfFirst { it.id == clipId }
        val target = track(targetTrackId) ?: return false
        if (index < 0 || target.type != TimelineTrackType.VIDEO || target.locked) return false
        val old = projectState.clips[index]
        if (old.trackId == targetTrackId) return false
        val nextStart = clipsOnTrack(targetTrackId).maxOfOrNull { it.timelineEndMs } ?: 0L
        checkpoint()
        val clips = projectState.clips.toMutableList()
        clips[index] = old.copy(trackId = targetTrackId, timelineStartMs = nextStart)
        changed(clips = clips)
        return true
    }

    fun add(clips: List<VideoClip>, trackId: String? = null) {
        if (clips.isEmpty()) return
        val target = trackId?.let(::track)
            ?: projectState.tracks.firstOrNull { it.type == TimelineTrackType.VIDEO && !it.locked }
            ?: return
        if (target.type != TimelineTrackType.VIDEO || target.locked) return
        checkpoint()
        var nextStart = clipsOnTrack(target.id).maxOfOrNull { it.timelineEndMs } ?: 0L
        val positioned = clips.map { clip ->
            clip.copy(trackId = target.id, timelineStartMs = nextStart).also {
                nextStart += it.durationMs
            }
        }
        changed(clips = projectState.clips + positioned)
    }

    fun delete(clipId: String) {
        val clip = projectState.clips.firstOrNull { it.id == clipId } ?: return
        if (track(clip.trackId)?.locked == true) return
        checkpoint()
        changed(clips = projectState.clips.filterNot { it.id == clipId })
    }

    fun move(clipId: String, offset: Int) {
        val from = projectState.clips.indexOfFirst { it.id == clipId }
        if (from < 0) return
        val clip = projectState.clips[from]
        if (track(clip.trackId)?.locked == true) return
        val sameTrackItems = clipsOnTrack(clip.trackId)
        val trackFrom = sameTrackItems.indexOfFirst { it.id == clipId }
        val trackTo = trackFrom + offset
        if (trackFrom < 0 || trackTo !in sameTrackItems.indices) return
        checkpoint()
        val reordered = sameTrackItems.toMutableList()
        val item = reordered.removeAt(trackFrom)
        reordered.add(trackTo, item)
        var cursor = 0L
        val positions = reordered.associate { current ->
            current.id to current.copy(timelineStartMs = cursor).also { cursor += it.durationMs }
        }
        changed(clips = projectState.clips.map { positions[it.id] ?: it })
    }

    fun trim(clipId: String, startMs: Long, endMs: Long): Boolean {
        val index = projectState.clips.indexOfFirst { it.id == clipId }
        if (index < 0) return false
        val old = projectState.clips[index]
        if (track(old.trackId)?.locked == true) return false
        val start = startMs.coerceIn(0L, old.sourceDurationMs)
        val end = endMs.coerceIn(0L, old.sourceDurationMs)
        if (end <= start || start == old.trimStartMs && end == old.trimEndMs) return false
        checkpoint()
        val items = projectState.clips.toMutableList()
        items[index] = old.copy(
            trimStartMs = start,
            trimEndMs = end,
            timelineStartMs = (old.timelineStartMs + start - old.trimStartMs).coerceAtLeast(0L)
        )
        changed(clips = items)
        return true
    }

    fun split(clipId: String, sourcePositionMs: Long): Boolean {
        val index = projectState.clips.indexOfFirst { it.id == clipId }
        if (index < 0) return false
        val clip = projectState.clips[index]
        if (track(clip.trackId)?.locked == true) return false
        if (sourcePositionMs <= clip.trimStartMs || sourcePositionMs >= clip.trimEndMs) return false
        checkpoint()
        val leftDuration = sourcePositionMs - clip.trimStartMs
        val left = clip.copy(id = UUID.randomUUID().toString(), trimEndMs = sourcePositionMs)
        val right = clip.copy(
            id = UUID.randomUUID().toString(),
            trimStartMs = sourcePositionMs,
            timelineStartMs = clip.timelineStartMs + leftDuration
        )
        val items = projectState.clips.toMutableList()
        items.removeAt(index)
        items.add(index, right)
        items.add(index, left)
        changed(clips = items)
        return true
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        redoStack.addLast(snapshot())
        val previous = undoStack.removeLast()
        changed(clips = previous.clips, tracks = previous.tracks, audioClips = previous.audioClips, textOverlays = previous.textOverlays, effectSettings = previous.effectSettings, effectClips = previous.effectClips)
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        undoStack.addLast(snapshot())
        val next = redoStack.removeLast()
        changed(clips = next.clips, tracks = next.tracks, audioClips = next.audioClips, textOverlays = next.textOverlays, effectSettings = next.effectSettings, effectClips = next.effectClips)
        return true
    }

    companion object {
        fun from(project: VideoProject) = VideoTimelineEngine(project)
    }
}

/** Versioned local project storage with atomic replacement and a last-known-good backup. */
object VideoProjectStore {
    private const val FORMAT_VERSION = 5

    private fun directory(context: Context): File =
        File(context.filesDir, "video_creator/projects").apply { mkdirs() }

    fun save(context: Context, project: VideoProject) {
        val dir = directory(context)
        val target = File(dir, "${project.id}.json")
        val temp = File(dir, "${project.id}.json.tmp")
        val backup = File(dir, "${project.id}.json.bak")
        val payload = encode(project.copy(updatedAt = System.currentTimeMillis())).toString(2)
        temp.writeText(payload, Charsets.UTF_8)
        if (target.exists()) target.copyTo(backup, overwrite = true)
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    fun loadLatest(context: Context): VideoProject? {
        val files = directory(context).listFiles { file ->
            file.isFile && file.name.endsWith(".json") && !file.name.endsWith(".json.bak")
        }?.sortedByDescending { it.lastModified() }.orEmpty()
        for (file in files) {
            read(file)?.let { return it }
            read(File(file.parentFile, file.name + ".bak"))?.let { return it }
        }
        return null
    }

    fun load(context: Context, id: String): VideoProject? {
        val file = File(directory(context), "$id.json")
        return read(file) ?: read(File(directory(context), "$id.json.bak"))
    }

    private fun read(file: File): VideoProject? = try {
        if (!file.exists()) null else decode(JSONObject(file.readText(Charsets.UTF_8)))
    } catch (_: Exception) { null }

    private fun encode(project: VideoProject) = JSONObject().apply {
        put("formatVersion", FORMAT_VERSION)
        put("id", project.id)
        put("name", project.name)
        put("updatedAt", project.updatedAt)
        put("tracks", JSONArray().apply {
            project.tracks.forEach { track ->
                put(JSONObject()
                    .put("id", track.id)
                    .put("name", track.name)
                    .put("type", track.type.name)
                    .put("muted", track.muted)
                    .put("locked", track.locked)
                    .put("order", track.order))
            }
        })
        put("clips", JSONArray().apply {
            project.clips.forEach { clip ->
                put(JSONObject()
                    .put("id", clip.id)
                    .put("sourceUri", clip.sourceUri)
                    .put("displayName", clip.displayName)
                    .put("sourceDurationMs", clip.sourceDurationMs)
                    .put("trimStartMs", clip.trimStartMs)
                    .put("trimEndMs", clip.trimEndMs)
                    .put("trackId", clip.trackId)
                    .put("timelineStartMs", clip.timelineStartMs))
            }
        })
        put("textOverlays", JSONArray().apply {
            project.textOverlays.forEach { overlay -> put(JSONObject()
                .put("id", overlay.id).put("text", overlay.text).put("startMs", overlay.startMs)
                .put("endMs", overlay.endMs).put("trackId", overlay.trackId)
                .put("fontSizeSp", overlay.fontSizeSp.toDouble()).put("colorArgb", overlay.colorArgb)
                .put("verticalPosition", overlay.verticalPosition.toDouble())) }
        })
        put("effectSettings", JSONObject().put("hueDegrees", project.effectSettings.hueDegrees.toDouble())
             .put("saturation", project.effectSettings.saturation.toDouble()).put("lightness", project.effectSettings.lightness.toDouble())
            .put("brightness", project.effectSettings.brightness.toDouble()).put("contrast", project.effectSettings.contrast.toDouble())
            .put("chromaKeyEnabled", project.effectSettings.chromaKeyEnabled)
            .put("chromaKeyColorArgb", project.effectSettings.chromaKeyColorArgb)
            .put("chromaKeyStrength", project.effectSettings.chromaKeyStrength.toDouble())
            .put("lutPreset", project.effectSettings.lutPreset))
        put("audioClips", JSONArray().apply {
            project.audioClips.forEach { clip ->
                put(JSONObject()
                    .put("id", clip.id)
                    .put("sourceUri", clip.sourceUri)
                    .put("displayName", clip.displayName)
                    .put("sourceDurationMs", clip.sourceDurationMs)
                    .put("trimStartMs", clip.trimStartMs)
                    .put("trimEndMs", clip.trimEndMs)
                    .put("trackId", clip.trackId)
                    .put("timelineStartMs", clip.timelineStartMs)
                    .put("gain", clip.gain.toDouble()))
            }
        })
        put("effectClips", JSONArray().apply {
            project.effectClips.forEach { clip ->
                put(JSONObject()
                    .put("id", clip.id)
                    .put("effectType", clip.effectType)
                    .put("startMs", clip.startMs)
                    .put("endMs", clip.endMs)
                    .put("trackId", clip.trackId)
                    .put("intensity", clip.intensity.toDouble()))
            }
        })
    }

    private fun decode(json: JSONObject): VideoProject {
        val version = json.optInt("formatVersion", 1)
        require(version in 1..FORMAT_VERSION) { "Unsupported project version" }

        val tracks = ArrayList<TimelineTrack>()
        val trackArray = json.optJSONArray("tracks")
        if (trackArray != null) {
            for (i in 0 until trackArray.length()) {
                val item = trackArray.optJSONObject(i) ?: continue
                val type = runCatching {
                    TimelineTrackType.valueOf(item.optString("type", "VIDEO"))
                }.getOrDefault(TimelineTrackType.VIDEO)
                tracks.add(TimelineTrack(
                    id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    name = item.optString("name").ifBlank { "${type.name.lowercase().replaceFirstChar { it.uppercase() }} ${i + 1}" },
                    type = type,
                    muted = item.optBoolean("muted", false),
                    locked = item.optBoolean("locked", false),
                    order = item.optInt("order", i)
                ))
            }
        }
        if (tracks.isEmpty()) {
            tracks.add(TimelineTrack(id = "video-1", name = "Video 1", type = TimelineTrackType.VIDEO))
        }

        val clips = ArrayList<VideoClip>()
        val array = json.optJSONArray("clips") ?: JSONArray()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val duration = item.optLong("sourceDurationMs").coerceAtLeast(0L)
            val start = item.optLong("trimStartMs").coerceIn(0L, duration)
            val end = item.optLong("trimEndMs", duration).coerceIn(start, duration)
            if (item.optString("sourceUri").isNotBlank() && end > start) {
                clips.add(VideoClip(
                    id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    sourceUri = item.optString("sourceUri"),
                    displayName = item.optString("displayName", "Video"),
                    sourceDurationMs = duration,
                    trimStartMs = start,
                    trimEndMs = end,
                    trackId = item.optString("trackId").ifBlank { "video-1" },
                    timelineStartMs = item.optLong("timelineStartMs", 0L).coerceAtLeast(0L)
                ))
            }
        }
        val audioClips = ArrayList<AudioClip>()
        val audioArray = json.optJSONArray("audioClips") ?: JSONArray()
        for (i in 0 until audioArray.length()) {
            val item = audioArray.optJSONObject(i) ?: continue
            val duration = item.optLong("sourceDurationMs").coerceAtLeast(0L)
            val start = item.optLong("trimStartMs").coerceIn(0L, duration)
            val end = item.optLong("trimEndMs", duration).coerceIn(start, duration)
            if (item.optString("sourceUri").isNotBlank() && end > start) {
                audioClips.add(AudioClip(
                    id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    sourceUri = item.optString("sourceUri"),
                    displayName = item.optString("displayName", "Audio"),
                    sourceDurationMs = duration,
                    trimStartMs = start,
                    trimEndMs = end,
                    trackId = item.optString("trackId").ifBlank { "audio-1" },
                    timelineStartMs = item.optLong("timelineStartMs", 0L).coerceAtLeast(0L),
                    gain = item.optDouble("gain", 1.0).toFloat().coerceIn(0f, 2f)
                ))
            }
        }
        val textOverlays = ArrayList<TextOverlayClip>()
        val textArray = json.optJSONArray("textOverlays") ?: JSONArray()
        for (i in 0 until textArray.length()) {
            val item = textArray.optJSONObject(i) ?: continue
            val start = item.optLong("startMs", 0L).coerceAtLeast(0L)
            val end = item.optLong("endMs", 0L)
            val text = item.optString("text").take(240)
            if (text.isNotBlank() && end > start) textOverlays.add(TextOverlayClip(
                id = item.optString("id").ifBlank { UUID.randomUUID().toString() }, text = text,
                startMs = start, endMs = end, trackId = item.optString("trackId").ifBlank { "text-1" },
                fontSizeSp = item.optDouble("fontSizeSp", 30.0).toFloat().coerceIn(12f, 96f),
                colorArgb = item.optInt("colorArgb", android.graphics.Color.WHITE),
                verticalPosition = item.optDouble("verticalPosition", 0.82).toFloat().coerceIn(0.05f, 0.95f)
            ))
        }
        val effectClips = ArrayList<VideoEffectClip>()
        val effectArray = json.optJSONArray("effectClips") ?: JSONArray()
        val supportedEffectTypes = setOf("BRIGHTNESS", "CONTRAST", "SATURATION", "HUE", "LIGHTNESS")
        for (i in 0 until effectArray.length()) {
            val item = effectArray.optJSONObject(i) ?: continue
            val effectType = item.optString("effectType").uppercase()
            val start = item.optLong("startMs", 0L).coerceAtLeast(0L)
            val end = item.optLong("endMs", 0L)
            if (effectType in supportedEffectTypes && end > start) {
                effectClips.add(VideoEffectClip(
                    id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    effectType = effectType,
                    startMs = start,
                    endMs = end,
                    trackId = item.optString("trackId").ifBlank { "effects-1" },
                    intensity = item.optDouble("intensity", 0.25).toFloat().coerceIn(-1f, 1f)
                ))
            }
        }
        val effectJson = json.optJSONObject("effectSettings") ?: JSONObject()
        val effectSettings = VideoEffectSettings(
            hueDegrees = effectJson.optDouble("hueDegrees", 0.0).toFloat().coerceIn(-180f, 180f),
            saturation = effectJson.optDouble("saturation", 0.0).toFloat().coerceIn(-100f, 100f),
            lightness = effectJson.optDouble("lightness", 0.0).toFloat().coerceIn(-100f, 100f),
            brightness = effectJson.optDouble("brightness", 0.0).toFloat().coerceIn(-1f, 1f),
            contrast = effectJson.optDouble("contrast", 0.0).toFloat().coerceIn(-1f, 1f),
            chromaKeyEnabled = effectJson.optBoolean("chromaKeyEnabled", false),
            chromaKeyColorArgb = effectJson.optInt("chromaKeyColorArgb", android.graphics.Color.GREEN),
            chromaKeyStrength = effectJson.optDouble("chromaKeyStrength", 0.85).toFloat().coerceIn(0f, 1f),
            lutPreset = effectJson.optString("lutPreset", "NONE").uppercase().takeIf { it in setOf("NONE", "CINEMATIC", "WARM", "COOL", "VINTAGE") } ?: "NONE"
        )
        return VideoProject(
            id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = json.optString("name", "My Video Project"),
            clips = clips,
            updatedAt = json.optLong("updatedAt", System.currentTimeMillis()),
            tracks = tracks.sortedBy { it.order },
            audioClips = audioClips,
            textOverlays = textOverlays,
            effectSettings = effectSettings,
            effectClips = effectClips
        )
    }
}
