package com.vishu.jarvis2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Non-destructive project model. Source media is never modified by timeline operations.
 * All time values are milliseconds on the source-media timebase.
 */
data class VideoClip(
    val id: String = UUID.randomUUID().toString(),
    val sourceUri: String,
    val displayName: String,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs
) {
    val durationMs: Long get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)
}

data class VideoProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "My Video Project",
    val clips: List<VideoClip> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
)

/** Editing operations mutate only project metadata, never the original video files. */
class VideoTimelineEngine(initial: VideoProject = VideoProject()) {
    private var projectState: VideoProject = initial
    private val undoStack = ArrayDeque<List<VideoClip>>()
    private val redoStack = ArrayDeque<List<VideoClip>>()

    val project: VideoProject get() = projectState
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    private fun checkpoint() {
        undoStack.addLast(projectState.clips.toList())
        while (undoStack.size > 100) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun changed(clips: List<VideoClip>) {
        projectState = projectState.copy(clips = clips, updatedAt = System.currentTimeMillis())
    }

    fun add(clips: List<VideoClip>) {
        if (clips.isEmpty()) return
        checkpoint()
        changed(projectState.clips + clips)
    }

    fun delete(clipId: String) {
        if (projectState.clips.none { it.id == clipId }) return
        checkpoint()
        changed(projectState.clips.filterNot { it.id == clipId })
    }

    fun move(clipId: String, offset: Int) {
        val from = projectState.clips.indexOfFirst { it.id == clipId }
        val to = from + offset
        if (from < 0 || to !in projectState.clips.indices) return
        checkpoint()
        val items = projectState.clips.toMutableList()
        val item = items.removeAt(from)
        items.add(to, item)
        changed(items)
    }

    fun trim(clipId: String, startMs: Long, endMs: Long): Boolean {
        val index = projectState.clips.indexOfFirst { it.id == clipId }
        if (index < 0) return false
        val old = projectState.clips[index]
        val start = startMs.coerceIn(0L, old.sourceDurationMs)
        val end = endMs.coerceIn(0L, old.sourceDurationMs)
        if (end <= start || start == old.trimStartMs && end == old.trimEndMs) return false
        checkpoint()
        val items = projectState.clips.toMutableList()
        items[index] = old.copy(trimStartMs = start, trimEndMs = end)
        changed(items)
        return true
    }

    fun split(clipId: String, sourcePositionMs: Long): Boolean {
        val index = projectState.clips.indexOfFirst { it.id == clipId }
        if (index < 0) return false
        val clip = projectState.clips[index]
        if (sourcePositionMs <= clip.trimStartMs || sourcePositionMs >= clip.trimEndMs) return false
        checkpoint()
        val left = clip.copy(id = UUID.randomUUID().toString(), trimEndMs = sourcePositionMs)
        val right = clip.copy(id = UUID.randomUUID().toString(), trimStartMs = sourcePositionMs)
        val items = projectState.clips.toMutableList()
        items.removeAt(index)
        items.add(index, right)
        items.add(index, left)
        changed(items)
        return true
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        redoStack.addLast(projectState.clips.toList())
        changed(undoStack.removeLast())
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        undoStack.addLast(projectState.clips.toList())
        changed(redoStack.removeLast())
        return true
    }

    companion object {
        fun from(project: VideoProject) = VideoTimelineEngine(project)
    }
}

/** Versioned local project storage with atomic replacement and a last-known-good backup. */
object VideoProjectStore {
    private const val FORMAT_VERSION = 1
    private fun directory(context: Context): File =
        File(context.filesDir, "video_creator/projects").apply { mkdirs() }

    fun save(context: Context, project: VideoProject) {
        val dir = directory(context)
        val target = File(dir, "${project.id}.json")
        val temp = File(dir, "${project.id}.json.tmp")
        val backup = File(dir, "${project.id}.json.bak")
        val payload = encode(project.copy(updatedAt = System.currentTimeMillis())).toString(2)
        temp.writeText(payload, Charsets.UTF_8)
        if (target.exists()) {
            target.copyTo(backup, overwrite = true)
        }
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

    private fun read(file: File): VideoProject? {
        return try {
            if (!file.exists()) null else decode(JSONObject(file.readText(Charsets.UTF_8)))
        } catch (_: Exception) { null }
    }

    private fun encode(project: VideoProject) = JSONObject().apply {
        put("formatVersion", FORMAT_VERSION)
        put("id", project.id)
        put("name", project.name)
        put("updatedAt", project.updatedAt)
        put("clips", JSONArray().apply {
            project.clips.forEach { clip ->
                put(JSONObject()
                    .put("id", clip.id)
                    .put("sourceUri", clip.sourceUri)
                    .put("displayName", clip.displayName)
                    .put("sourceDurationMs", clip.sourceDurationMs)
                    .put("trimStartMs", clip.trimStartMs)
                    .put("trimEndMs", clip.trimEndMs))
            }
        })
    }

    private fun decode(json: JSONObject): VideoProject {
        require(json.optInt("formatVersion") == FORMAT_VERSION) { "Unsupported project version" }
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
                    trimEndMs = end
                ))
            }
        }
        return VideoProject(
            id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = json.optString("name", "My Video Project"),
            clips = clips,
            updatedAt = json.optLong("updatedAt", System.currentTimeMillis())
        )
    }
}
