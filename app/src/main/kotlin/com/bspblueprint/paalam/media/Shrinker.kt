package com.bspblueprint.paalam.media

import android.content.Context
import android.content.Intent
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.bspblueprint.paalam.AppModel
import com.bspblueprint.paalam.core.ShrinkLevel
import com.bspblueprint.paalam.core.ShrinkPlan
import com.bspblueprint.paalam.core.VideoInfo
import com.bspblueprint.paalam.core.VideoPlan
import com.bspblueprint.paalam.core.formatSize
import com.bspblueprint.paalam.ui.JobState
import com.bspblueprint.paalam.ui.ShrinkAsk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/**
 * Makes videos smaller, one after another. The original is only ever read. The new file is built under a hidden
 * name and gets its real name only after it has been checked.
 */
class Shrinker(private val model: AppModel) {
    private class Item(val source: File, val info: VideoInfo, val plan: ShrinkPlan)

    private class Read(val file: File, val info: VideoInfo, val hevc: Boolean)

    var ask by mutableStateOf<ShrinkAsk?>(null)
        private set
    var job by mutableStateOf<JobState?>(null)
        private set

    private var proposed: List<Item> = emptyList()
    private var reading: Job? = null
    private var asked: List<File> = emptyList()
    private var read: List<Read> = emptyList()
    private val queue = ArrayDeque<Item>()
    private var current: Item? = null
    private var transformer: Transformer? = null
    private var temp: File? = null
    private var made = 0
    private var saved = 0L
    private val problems = ArrayList<String>()
    private val main = Handler(Looper.getMainLooper())

    /** Reads the videos and shows what making them smaller would give. */
    fun propose(files: List<File>) {
        if (job != null) {
            model.message = "Please wait for the current video to finish"
            return
        }
        reading?.cancel()
        ask = ShrinkAsk("Make smaller", emptyList(), "Reading the video…", canStart = false, reading = true)
        reading = model.scope.launch {
            asked = files
            read = withContext(Dispatchers.IO) {
                files.mapNotNull { file ->
                    runCatching { read(file) }.getOrNull()?.let { Read(file, it, hevcEncoder(it.width, it.height)) }
                }
            }
            // The best quality that still saves something worthwhile.
            show(ShrinkLevel.values().firstOrNull { worthwhile(it).isNotEmpty() } ?: ShrinkLevel.BEST)
        }
    }

    private fun items(level: ShrinkLevel) = read.mapNotNull { r -> VideoPlan.plan(r.info, r.hevc, level)?.let { Item(r.file, r.info, it) } }

    private fun worthwhile(level: ShrinkLevel) = items(level).filter { it.plan.worthIt }

    /** The person picked another quality in the question. */
    fun choose(level: Int) {
        if (ask != null) show(ShrinkLevel.values()[level])
    }

    private fun show(level: ShrinkLevel) {
        val files = asked
        val items = items(level)
        val worth = items.filter { it.plan.worthIt }
        proposed = worth
        val title = if (files.size == 1) files[0].name else "${files.size} videos"
        if (items.isNotEmpty() && worth.isEmpty() && ShrinkLevel.values().any { worthwhile(it).isNotEmpty() }) {
            ask = ShrinkAsk(title, emptyList(), "At this quality it would hardly get smaller.", canStart = false, choices = ShrinkLevel.values().map { it.label }, chosen = level.ordinal)
            return
        }
        if (worth.isEmpty()) {
            val why = if (items.isEmpty()) "Paalam couldn't read this video." else "Already small for its picture size. Making it smaller would make it look worse."
            ask = ShrinkAsk(title, emptyList(), why, canStart = false)
            return
        }
        val now = worth.sumOf { it.info.bytes }
        val after = worth.sumOf { it.plan.estimatedBytes }
        val room = worth[0].source.parentFile?.usableSpace ?: 0
        if (room in 1 until after + after / 5 + 50_000_000) {
            ask = ShrinkAsk(title, emptyList(), "Not enough free space. About ${formatSize(after)} is needed.", canStart = false)
            return
        }
        val lines = mutableListOf("Now" to formatSize(now), "Smaller, about" to formatSize(after))
        if (files.size > worth.size) lines += "Left as they are" to "${files.size - worth.size}"
        ask = ShrinkAsk(
            title, lines,
            "Same picture size and sound. Your original stays. A long video can take several minutes.",
            canStart = true, choices = ShrinkLevel.values().map { it.label }, chosen = level.ordinal,
        )
    }

    fun dismiss() {
        reading?.cancel()
        ask = null
        proposed = emptyList()
    }

    fun start() {
        val items = proposed
        dismiss()
        if (items.isEmpty() || job != null) return
        queue.addAll(items)
        made = 0
        saved = 0
        problems.clear()
        model.message = null
        next()
        if (current != null) service()
    }

    private fun next() {
        val item = queue.removeFirstOrNull() ?: return finish()
        current = item
        val source = item.source
        val work = File(source.parentFile, "." + source.nameWithoutExtension + ".paalam-smaller.mp4")
        work.delete()
        temp = work
        job = JobState(title(), source.name, percent = 0)
        try {
            val encoders = DefaultEncoderFactory.Builder(model.app)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(item.plan.videoBitrate).build())
                .build()
            val converter = Transformer.Builder(model.app)
                .setVideoMimeType(if (item.plan.hevc) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
                .setEncoderFactory(encoders)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) = verify(item, work)

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) =
                        failed(item, "the phone couldn't convert it")
                })
                .build()
            transformer = converter
            converter.start(MediaItem.fromUri(Uri.fromFile(source)), work.path)
            main.postDelayed(tick, 500)
        } catch (e: Exception) {
            failed(item, "the phone couldn't convert it")
        }
    }

    private fun title() = if (queue.isEmpty()) "Making smaller" else "Making smaller, ${queue.size} more waiting"

    private val tick = object : Runnable {
        override fun run() {
            val converter = transformer ?: return
            val item = current ?: return
            val holder = ProgressHolder()
            if (converter.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                job = JobState(title(), item.source.name, percent = holder.progress)
                ShrinkService.show(model.app, job)
            }
            main.postDelayed(this, 500)
        }
    }

    /** Keeps the new file only when it plays the whole way, has the same picture size and really is smaller. */
    private fun verify(item: Item, work: File) {
        main.removeCallbacks(tick)
        transformer = null
        model.scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { read(work) }.getOrNull() }
            if (current !== item) return@launch // stopped meanwhile
            val old = item.info
            when {
                result == null || abs(result.durationMs - old.durationMs) > 1000 + old.durationMs / 100 ->
                    return@launch failed(item, "the new file came out incomplete")
                minOf(result.width, result.height) < minOf(old.width, old.height) ->
                    return@launch failed(item, "the phone could only make it at a lower picture size")
                result.bytes > old.bytes * 9 / 10 -> return@launch failed(item, "it wouldn't get smaller")
            }
            val to = VideoPlan.smallerName(item.source)
            if (!work.renameTo(to)) return@launch failed(item, "the new file couldn't be saved")
            to.setLastModified(item.source.lastModified())
            made++
            saved += old.bytes - to.length()
            temp = null
            model.added(to)
            next()
        }
    }

    private fun failed(item: Item, why: String) {
        main.removeCallbacks(tick)
        transformer = null
        temp?.delete()
        temp = null
        problems += "${item.source.name}: $why."
        next()
    }

    private fun finish() {
        current = null
        job = null
        val good = when (made) {
            0 -> null
            1 -> "Smaller copy saved, ${formatSize(saved)} less. The original is still there."
            else -> "$made smaller copies saved, ${formatSize(saved)} less. The originals are still there."
        }
        model.message = (listOfNotNull(good) + problems).joinToString(" ").ifEmpty { null }
        ShrinkService.stop(model.app)
    }

    /** The Stop button: drops the half-made file and everything still waiting. */
    fun stop() {
        main.removeCallbacks(tick)
        transformer?.cancel()
        transformer = null
        temp?.delete()
        temp = null
        queue.clear()
        current = null
        job = null
        model.message = "Stopped"
        ShrinkService.stop(model.app)
    }

    private fun service() {
        val intent = Intent(model.app, ShrinkService::class.java)
        // If Android refuses, the work still runs while Paalam is on screen.
        runCatching { model.app.startForegroundService(intent) }
    }

    private fun read(file: File): VideoInfo {
        var width = 0
        var height = 0
        var frameRate = 0f
        var audio = 0
        var hevc = false
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") && width == 0) {
                    width = f.getInteger(MediaFormat.KEY_WIDTH)
                    height = f.getInteger(MediaFormat.KEY_HEIGHT)
                    hevc = mime == MimeTypes.VIDEO_H265
                    if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        frameRate = runCatching { f.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }.getOrElse { f.getFloat(MediaFormat.KEY_FRAME_RATE) }
                    }
                } else if (mime.startsWith("audio/") && f.containsKey(MediaFormat.KEY_BIT_RATE)) {
                    audio = f.getInteger(MediaFormat.KEY_BIT_RATE)
                }
            }
        } finally {
            extractor.release()
        }
        val meta = MediaMetadataRetriever()
        val duration = try {
            meta.setDataSource(file.path)
            meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        } finally {
            meta.release()
        }
        return VideoInfo(width, height, duration, file.length(), frameRate, audio, hevc)
    }

    /** True when the phone's video chip can write H.265 at this size. A software encoder would take hours. */
    private fun hevcEncoder(width: Int, height: Int): Boolean = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
        codec.isEncoder && hardware(codec) && codec.supportedTypes.any { it.equals(MimeTypes.VIDEO_H265, ignoreCase = true) } &&
            runCatching {
                codec.getCapabilitiesForType(MimeTypes.VIDEO_H265).videoCapabilities.isSizeSupported(maxOf(width, height), minOf(width, height))
            }.getOrDefault(false)
    }

    private fun hardware(codec: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) codec.isHardwareAccelerated
        else !codec.name.startsWith("OMX.google.") && !codec.name.startsWith("c2.android.")
}
