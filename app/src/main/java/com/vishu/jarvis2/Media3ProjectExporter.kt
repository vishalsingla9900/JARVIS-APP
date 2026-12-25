package com.vishu.jarvis2

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.common.util.UnstableApi
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware-accelerated full-project MP4 export.
 *
 * Video clips are concatenated in timeline order. Audio tracks are mixed as
 * parallel Composition sequences. The exporter rejects timeline gaps/overlaps
 * rather than silently producing a file with incorrect synchronization.
 */
@UnstableApi
class Media3ProjectExporter(
    private val context: Context,
    private val onProgress: (String) -> Unit,
    private val onComplete: (Uri) -> Unit,
    private val onFailure: (String) -> Unit
) {
    private var transformer: Transformer? = null
    private val finished = AtomicBoolean(false)
    private var outputFile: File? = null

    fun start(project: VideoProject, destination: Uri) {
        val videoTrackIds = project.tracks.filter { it.type == TimelineTrackType.VIDEO && !it.muted }
            .sortedBy { it.order }.map { it.id }
        val videoClips = project.clips.filter { it.trackId in videoTrackIds }
            .sortedBy { it.timelineStartMs }
        require(videoClips.isNotEmpty()) { "Add at least one video clip before exporting" }
        validateContinuous(videoClips.map { it.timelineStartMs to it.durationMs }, "Video")

        val videoItems = videoClips.map { clip ->
            val mediaItem = MediaItem.Builder()
                .setUri(Uri.parse(clip.sourceUri))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.trimStartMs)
                        .setEndPositionMs(clip.trimEndMs)
                        .build()
                )
                .build()
            EditedMediaItem.Builder(mediaItem).build()
        }
        val sequences = ArrayList<EditedMediaItemSequence>()
        sequences += EditedMediaItemSequence.withAudioAndVideoFrom(videoItems)

        project.tracks.filter { it.type == TimelineTrackType.AUDIO && !it.muted }
            .sortedBy { it.order }
            .forEach { track ->
                val clips = project.audioClips.filter { it.trackId == track.id }
                    .sortedBy { it.timelineStartMs }
                if (clips.isNotEmpty()) {
                    validateContinuous(clips.map { it.timelineStartMs to it.durationMs }, "Audio track ${track.name}")
                    val audioItems = clips.map { clip ->
                        val mediaItem = MediaItem.Builder()
                            .setUri(Uri.parse(clip.sourceUri))
                            .setClippingConfiguration(
                                MediaItem.ClippingConfiguration.Builder()
                                    .setStartPositionMs(clip.trimStartMs)
                                    .setEndPositionMs(clip.trimEndMs)
                                    .build()
                            )
                            .build()
                        EditedMediaItem.Builder(mediaItem).build()
                    }
                    sequences += EditedMediaItemSequence.withAudioFrom(audioItems).buildUpon().build()
                }
            }

        val composition = Composition.Builder(sequences).build()
        val temp = File(context.cacheDir, "jarvis-video-export-${System.currentTimeMillis()}.mp4")
        outputFile = temp
        onProgress("Preparing hardware-accelerated project render…")
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                if (!finished.compareAndSet(false, true)) return
                try {
                    onProgress("Saving rendered MP4…")
                    context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                        temp.inputStream().use { input -> input.copyTo(output) }
                    } ?: throw IllegalStateException("Cannot open selected MP4 destination")
                    temp.delete()
                    onComplete(destination)
                } catch (error: Exception) {
                    temp.delete()
                    onFailure(error.message ?: "Could not save rendered MP4")
                }
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                if (!finished.compareAndSet(false, true)) return
                temp.delete()
                onFailure(exportException.message ?: "Media3 render failed on this device")
            }
        }
        transformer = Transformer.Builder(context).addListener(listener).build()
        transformer?.start(composition, temp.absolutePath)
    }

    fun cancel() {
        try { transformer?.cancel() } catch (_: Exception) { }
        outputFile?.delete()
        transformer = null
    }

    private fun validateContinuous(items: List<Pair<Long, Long>>, label: String) {
        val ordered = items.sortedBy { it.first }
        var cursor = 0L
        ordered.forEach { (start, duration) ->
            if (start != cursor) {
                throw IllegalArgumentException(
                    "$label timeline has a gap or overlap near ${start}ms. Arrange clips edge-to-edge before export."
                )
            }
            if (duration <= 0L) throw IllegalArgumentException("$label contains an empty clip")
            cursor += duration
        }
    }
}
