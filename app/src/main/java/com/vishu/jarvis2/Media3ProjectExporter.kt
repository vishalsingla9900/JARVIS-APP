package com.vishu.jarvis2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.RelativeSizeSpan
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Size
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.GaussianBlurWithFrameOverlaid
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.VideoCompositorSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.common.util.UnstableApi
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Renders the complete project using Media3 Transformer.
 * Each video track is a time-aligned sequence, so independent tracks are
 * composited by Composition instead of being concatenated into one stream.
 * Audio tracks are independent sequences and are mixed by Composition.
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
    private var blackFrameFile: File? = null
    private var profileOutputWidth: Int = 1280
    private var profileOutputHeight: Int = 720
    private var profileFrameRate: Int = 30

    fun start(project: VideoProject, destination: Uri, profile: VideoDeviceCapabilities.ExportProfile) {
        require(project.clips.isNotEmpty()) { "Add at least one video clip before exporting" }
        val activeVideoTracks = project.tracks
            .filter { it.type == TimelineTrackType.VIDEO && !it.muted }
            .sortedBy { it.order }
        val compositorTrackOrder = activeVideoTracks
            .filter { track -> project.clips.any { it.trackId == track.id } }
            .sortedByDescending { it.order }
        require(compositorTrackOrder.isNotEmpty()) { "No unmuted video clips are available to render" }
        val baseTrack = compositorTrackOrder.last()
        val baseClip = project.clips.filter { it.trackId == baseTrack.id }.minBy { it.timelineStartMs }
        val sourceVideoSize = readVideoSize(baseClip)
        profileOutputWidth = profile.width
        profileOutputHeight = profile.height
        profileFrameRate = profile.frameRate
        val outputSize = profile.width to profile.height
        val renderDurationMs = maxOf(
            project.clips.maxOfOrNull { it.timelineEndMs } ?: 0L,
            project.audioClips.filter { clip -> project.tracks.firstOrNull { it.id == clip.trackId }?.muted != true }
                .maxOfOrNull { it.timelineEndMs } ?: 0L,
            project.textOverlays.filter { overlay -> project.tracks.firstOrNull { it.id == overlay.trackId }?.muted != true }
                .maxOfOrNull { it.endMs } ?: 0L,
            project.effectClips.filter { clip -> project.tracks.firstOrNull { it.id == clip.trackId }?.muted != true }
                .maxOfOrNull { it.endMs } ?: 0L
        )
        val activeAudioTrackCount = project.tracks.count { it.type == TimelineTrackType.AUDIO && !it.muted }
        val renderPlan = VideoRenderResourceManager.prepare(
            context = context,
            width = outputSize.first,
            height = outputSize.second,
            durationMs = renderDurationMs,
            videoTrackCount = compositorTrackOrder.size,
            audioTrackCount = activeAudioTrackCount
        )
        val resourceNotice = buildString {
            append("Resource preflight · ")
            append("CPU parallelism recommendation: ${renderPlan.cpuWorkerBudget} · ")
            append("RAM free: ${VideoDeviceCapabilities.formatBytes(renderPlan.availableRamBytes)} · ")
            append("temp space: ${VideoDeviceCapabilities.formatBytes(renderPlan.availableTemporaryBytes)} · ")
            append("thermal: ${renderPlan.thermalStatus}")
            if (renderPlan.warnings.isNotEmpty()) append(" · " + renderPlan.warnings.joinToString(" "))
        }
        val videoSequences = compositorTrackOrder.mapNotNull { track ->
            val clips = project.clips.filter { it.trackId == track.id }.sortedBy { it.timelineStartMs }
            if (clips.isEmpty()) return@mapNotNull null
            validateNoOverlap(clips.map { it.timelineStartMs to it.durationMs }, "Video track ${track.name}")
            val items = ArrayList<EditedMediaItem>()
            var cursorMs = 0L
            clips.forEach { clip ->
                if (clip.timelineStartMs > cursorMs) {
                    items += buildBlackGapItem(clip.timelineStartMs - cursorMs, outputSize.first, outputSize.second, profile.frameRate)
                }
                items += buildVideoItems(project, clip)
                cursorMs = clip.timelineEndMs
            }
            EditedMediaItemSequence.Builder(items).build()
        }
        require(videoSequences.isNotEmpty()) { "No unmuted video clips are available to render" }

        val audioSequences = project.tracks
            .filter { it.type == TimelineTrackType.AUDIO && !it.muted }
            .sortedBy { it.order }
            .mapNotNull { track ->
                val clips = project.audioClips.filter { it.trackId == track.id }
                    .sortedBy { it.timelineStartMs }
                if (clips.isEmpty()) return@mapNotNull null
                validateNoOverlap(clips.map { it.timelineStartMs to it.durationMs }, "Audio track ${track.name}")
                val builder = EditedMediaItemSequence.Builder()
                var cursorMs = 0L
                clips.forEach { clip ->
                    if (clip.timelineStartMs > cursorMs) builder.addGap((clip.timelineStartMs - cursorMs) * 1_000L)
                    builder.addItem(buildAudioItem(clip))
                    cursorMs = clip.timelineEndMs
                }
                builder.build()
            }

        // Keep the source sound from imported video files as its own mixable audio layer.
        val embeddedAudioSequences = activeVideoTracks.mapNotNull { track ->
            val clips = project.clips.filter { it.trackId == track.id }.sortedBy { it.timelineStartMs }
            val audible = clips.filter { hasAudioTrack(it.sourceUri) }
            if (audible.isEmpty()) return@mapNotNull null
            val builder = EditedMediaItemSequence.Builder()
            var cursorMs = 0L
            audible.forEach { clip ->
                if (clip.timelineStartMs > cursorMs) builder.addGap((clip.timelineStartMs - cursorMs) * 1_000L)
                builder.addItem(buildEmbeddedAudioItem(clip))
                cursorMs = clip.timelineEndMs
            }
            builder.build()
        }

        val sequences = ArrayList<EditedMediaItemSequence>(videoSequences.size + audioSequences.size + embeddedAudioSequences.size)
        sequences.addAll(videoSequences)
        sequences.addAll(embeddedAudioSequences)
        sequences.addAll(audioSequences)
        val compositionBuilder = Composition.Builder(sequences)
        if (videoSequences.size > 1) {
            val videoInputCount = videoSequences.size
            val compositorTrackIntervals = compositorTrackOrder.map { track ->
                project.clips.filter { it.trackId == track.id }.map { it.timelineStartMs to it.timelineEndMs }
            }
            compositionBuilder.setVideoCompositorSettings(object : VideoCompositorSettings {
                override fun getOutputSize(inputSizes: List<Size>): Size = Size(outputSize.first, outputSize.second)

                override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
                    if (inputId == videoInputCount - 1) return OverlaySettings.Builder().build()
                    val timelineMs = presentationTimeUs / 1_000L
                    val isActive = compositorTrackIntervals[inputId].any { timelineMs >= it.first && timelineMs < it.second }
                    if (!isActive) return OverlaySettings.Builder().setAlphaScale(0f).build()
                    val anchors = arrayOf(
                        0.66f to 0.66f,
                        0.66f to -0.66f,
                        -0.66f to 0.66f,
                        -0.66f to -0.66f
                    )
                    val anchor = anchors[inputId % anchors.size]
                    val scale = if (videoInputCount <= 3) 0.38f else 0.27f
                    return OverlaySettings.Builder()
                        .setScale(scale, scale)
                        .setOverlayFrameAnchor(0f, 0f)
                        .setBackgroundFrameAnchor(anchor.first, anchor.second)
                        .build()
                }
            })
        }
        if (audioSequences.isNotEmpty() || embeddedAudioSequences.isNotEmpty()) {
            compositionBuilder.experimentalSetForceAudioTrack(true)
        }
        val composition = compositionBuilder.build()
        val temp = File(context.cacheDir, "jarvis-video-export-${System.currentTimeMillis()}.mp4")
        outputFile = temp
        finished.set(false)
        onProgress("$resourceNotice\nRendering ${videoSequences.size} video track(s), ${audioSequences.size + embeddedAudioSequences.size} audio layer(s), text and color effects…")
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                if (!finished.compareAndSet(false, true)) return
                try {
                    onProgress("Saving rendered MP4…")
                    context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                        temp.inputStream().use { input -> input.copyTo(output) }
                    } ?: throw IllegalStateException("Cannot open selected MP4 destination")
                    temp.delete()
                    blackFrameFile?.delete()
                    blackFrameFile = null
                    onComplete(destination)
                } catch (error: Exception) {
                    temp.delete()
                    blackFrameFile?.delete()
                    blackFrameFile = null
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
                blackFrameFile?.delete()
                blackFrameFile = null
                onFailure(exportException.message ?: "Media3 render failed on this device")
            }
        }
        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder().setBitrate(profile.bitrateBps).build()
            )
            .build()
        transformer = Transformer.Builder(context)
            .setEncoderFactory(encoderFactory)
            .addListener(listener)
            .build()
        transformer?.start(composition, temp.absolutePath)
    }

    private fun readVideoSize(clip: VideoClip): Pair<Int, Int> {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(clip.sourceUri))
            var width = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1920
            var height = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1080
            val rotation = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) { val swap = width; width = height; height = swap }
            width = width.coerceIn(16, 3840)
            height = height.coerceIn(16, 3840)
            width to height
        } catch (_: Exception) {
            1920 to 1080
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
    }

    private fun buildBlackGapItem(durationMs: Long, width: Int, height: Int, frameRate: Int): EditedMediaItem {
        require(durationMs > 0L) { "Video gap duration must be positive" }
        val file = blackFrameFile ?: File(context.cacheDir, "jarvis-black-frame.png").also { target ->
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.BLACK)
                FileOutputStream(target).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
            blackFrameFile = target
        }
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.fromFile(file))
            .setImageDurationMs(durationMs)
            .build()
        return EditedMediaItem.Builder(mediaItem).setFrameRate(frameRate).build()
    }

    private fun buildVideoItems(project: VideoProject, clip: VideoClip): List<EditedMediaItem> {
        val activeEffects = project.effectClips.filter { effect ->
            effect.startMs < clip.timelineEndMs && effect.endMs > clip.timelineStartMs &&
                project.tracks.firstOrNull { it.id == effect.trackId }?.muted != true
        }
        val boundaries = (listOf(clip.timelineStartMs, clip.timelineEndMs) + activeEffects.flatMap { effect ->
            listOf(effect.startMs.coerceIn(clip.timelineStartMs, clip.timelineEndMs), effect.endMs.coerceIn(clip.timelineStartMs, clip.timelineEndMs))
        }).distinct().sorted()
        return boundaries.zipWithNext().mapNotNull { (segmentStartMs, segmentEndMs) ->
            if (segmentEndMs <= segmentStartMs) return@mapNotNull null
            val segmentEffects = activeEffects.filter { it.startMs <= segmentStartMs && it.endMs >= segmentEndMs }
            buildVideoItem(project, clip, segmentStartMs, segmentEndMs, segmentEffects)
        }
    }

    private fun buildVideoItem(
        project: VideoProject,
        clip: VideoClip,
        segmentStartMs: Long,
        segmentEndMs: Long,
        segmentEffects: List<VideoEffectClip>
    ): EditedMediaItem {
        val sourceStartMs = clip.trimStartMs + (segmentStartMs - clip.timelineStartMs).coerceAtLeast(0L)
        val segmentDurationMs = (segmentEndMs - segmentStartMs).coerceAtLeast(1L)
        val sourceEndMs = (sourceStartMs + segmentDurationMs).coerceAtMost(clip.trimEndMs)
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(clip.sourceUri))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(sourceStartMs)
                    .setEndPositionMs(sourceEndMs)
                    .build()
            ).build()
        val videoEffects = ArrayList<androidx.media3.common.Effect>()
        videoEffects += Presentation.createForWidthAndHeight(
            profileOutputWidth,
            profileOutputHeight,
            Presentation.LAYOUT_SCALE_TO_FIT
        )
        videoEffects += FrameDropEffect.createDefaultFrameDropEffect(profileFrameRate.toFloat())
        val grade = project.effectSettings
        if (grade.hueDegrees != 0f || grade.saturation != 0f || grade.lightness != 0f) {
            videoEffects += HslAdjustment.Builder()
                .adjustHue(grade.hueDegrees)
                .adjustSaturation(grade.saturation)
                .adjustLightness(grade.lightness)
                .build()
        }
        if (grade.brightness != 0f) videoEffects += Brightness(grade.brightness)
        if (grade.contrast != 0f) videoEffects += Contrast(grade.contrast)
        if (grade.chromaKeyEnabled) videoEffects += VideoCreatorAdvancedEffects.chromaKey(grade.chromaKeyColorArgb, grade.chromaKeyStrength)
        VideoCreatorAdvancedEffects.lut(grade.lutPreset)?.let { videoEffects += it }
        segmentEffects.forEach { effect ->
            val strength = effect.intensity.coerceIn(-1f, 1f)
            when (effect.effectType) {
                "BRIGHTNESS" -> if (strength != 0f) videoEffects += Brightness(strength)
                "CONTRAST" -> if (strength != 0f) videoEffects += Contrast(strength)
                "SATURATION" -> if (strength != 0f) videoEffects += HslAdjustment.Builder().adjustSaturation(strength * 100f).build()
                "HUE" -> if (strength != 0f) videoEffects += HslAdjustment.Builder().adjustHue(strength * 180f).build()
                "LIGHTNESS" -> if (strength != 0f) videoEffects += HslAdjustment.Builder().adjustLightness(strength * 100f).build()
            }
        }
        val activeText = project.textOverlays.filter { overlay ->
            overlay.startMs < segmentEndMs && overlay.endMs > segmentStartMs &&
                project.tracks.firstOrNull { it.id == overlay.trackId }?.muted != true
        }
        if (activeText.isNotEmpty()) {
            val overlays = activeText.map { overlay ->
                val localStartUs = (overlay.startMs - segmentStartMs).coerceAtLeast(0L) * 1_000L
                val localEndUs = (overlay.endMs - segmentStartMs).coerceAtMost(segmentDurationMs) * 1_000L
                object : TextOverlay() {
                    override fun getText(presentationTimeUs: Long): SpannableString {
                        return SpannableString(overlay.text).apply {
                            setSpan(ForegroundColorSpan(overlay.colorArgb), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            setSpan(RelativeSizeSpan((overlay.fontSizeSp / 100f).coerceIn(0.12f, 0.96f)), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                        val visible = presentationTimeUs >= localStartUs && presentationTimeUs < localEndUs
                        return OverlaySettings.Builder()
                            .setAlphaScale(if (visible) 1f else 0f)
                            .setBackgroundFrameAnchor(0f, 1f - overlay.verticalPosition * 2f)
                            .setOverlayFrameAnchor(0f, 0f)
                            .build()
                    }
                }
            }
            videoEffects += OverlayEffect(overlays)
        }
        return EditedMediaItem.Builder(mediaItem)
            .setRemoveAudio(true)
            .setEffects(Effects(emptyList(), videoEffects))
            .build()
    }

    private fun hasAudioTrack(sourceUri: String): Boolean {
        val mediaExtractor = android.media.MediaExtractor()
        return try {
            mediaExtractor.setDataSource(context, Uri.parse(sourceUri), null)
            (0 until mediaExtractor.trackCount).any { index ->
                mediaExtractor.getTrackFormat(index).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            }
        } catch (_: Exception) {
            false
        } finally {
            try { mediaExtractor.release() } catch (_: Exception) { }
        }
    }

    private fun buildEmbeddedAudioItem(clip: VideoClip): EditedMediaItem {
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(clip.sourceUri))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.trimStartMs)
                    .setEndPositionMs(clip.trimEndMs)
                    .build()
            ).build()
        return EditedMediaItem.Builder(mediaItem).setRemoveVideo(true).build()
    }

    private fun buildAudioItem(clip: AudioClip): EditedMediaItem {
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(clip.sourceUri))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.trimStartMs)
                    .setEndPositionMs(clip.trimEndMs)
                    .build()
            ).build()
        val gain = clip.gain.coerceIn(0f, 2f)
        val processor = ChannelMixingAudioProcessor()
        for (channelCount in 1..8) {
            val coefficients = FloatArray(channelCount * channelCount)
            for (channel in 0 until channelCount) coefficients[channel * channelCount + channel] = gain
            processor.putChannelMixingMatrix(ChannelMixingMatrix(channelCount, channelCount, coefficients))
        }
        return EditedMediaItem.Builder(mediaItem)
            .setRemoveVideo(true)
            .setEffects(Effects(listOf(processor), emptyList()))
            .build()
    }

    fun cancel() {
        val activeTransformer = transformer ?: return
        if (!finished.compareAndSet(false, true)) return
        try { activeTransformer.cancel() } catch (_: Exception) { }
        outputFile?.delete()
        outputFile = null
        blackFrameFile?.delete()
        blackFrameFile = null
        transformer = null
        onFailure("Export cancelled")
    }

    private fun validateNoOverlap(items: List<Pair<Long, Long>>, label: String) {
        var cursor = 0L
        items.sortedBy { it.first }.forEach { (start, duration) ->
            require(duration > 0L) { "$label contains an empty clip" }
            require(start >= cursor) { "$label has overlapping clips. Move overlaps to separate video tracks." }
            cursor = start + duration
        }
    }
}
