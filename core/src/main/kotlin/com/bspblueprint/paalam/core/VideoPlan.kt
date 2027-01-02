package com.bspblueprint.paalam.core

import java.io.File
import kotlin.math.pow

/** What is known about a video before it is made smaller. A number that couldn't be read is 0. */
data class VideoInfo(
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val bytes: Long,
    val frameRate: Float = 0f,
    val audioBitrate: Int = 0,
    /** Already in the newer, tighter format (H.265). */
    val isHevc: Boolean = false,
)

data class ShrinkPlan(
    val videoBitrate: Int,
    val hevc: Boolean,
    val estimatedBytes: Long,
    /** False when the file would hardly get smaller without looking worse. */
    val worthIt: Boolean,
)

/** How much of the picture's detail to keep. [bits] is how many bits are spent, next to BALANCED. */
enum class ShrinkLevel(val label: String, val bits: Double) {
    BEST("Best quality: hard to tell from the original", 1.6),
    BALANCED("Balanced: looks the same on a phone", 1.0),
    SMALLEST("Smallest: fine detail may soften", 0.6),
}

/**
 * How hard to squeeze a video so that it still looks the same. The picture keeps its size and frame rate;
 * only the bits spent on each second go down. H.265 needs about a third fewer bits than H.264 for the same look.
 */
object VideoPlan {
    fun plan(v: VideoInfo, hevcEncoder: Boolean, level: ShrinkLevel = ShrinkLevel.BALANCED): ShrinkPlan? {
        if (v.width <= 0 || v.height <= 0 || v.durationMs <= 0 || v.bytes <= 0) return null
        val pixels = v.width.toLong() * v.height
        // Bits per pixel per frame for H.265. Small pictures need more of them than large ones.
        var perPixel = when {
            pixels <= 1280L * 720 -> 0.11
            pixels <= 1920L * 1088 -> 0.09
            else -> 0.065
        }
        if (!hevcEncoder) perPixel *= 1.5
        val fps = if (v.frameRate in 1f..1000f) v.frameRate.toDouble() else 30.0
        // Twice the frames need less than twice the bits, because neighbouring frames are nearly alike.
        val bitrate = (pixels * 30.0 * (fps / 30.0).pow(0.6) * perPixel * level.bits).toLong().coerceIn(500_000L, 80_000_000L).toInt()
        val audio = if (v.audioBitrate > 0) v.audioBitrate else 128_000
        val estimate = (bitrate.toLong() + audio) * v.durationMs / 8000
        // Turning H.265 back into H.264 loses quality for little gain.
        val worthIt = estimate < v.bytes * 3 / 4 && !(v.isHevc && !hevcEncoder)
        return ShrinkPlan(bitrate, hevcEncoder, estimate, worthIt)
    }

    /** The new file sits beside the original and never takes its name. */
    fun smallerName(original: File): File =
        FileOps.freeName(original.parentFile ?: File("."), original.nameWithoutExtension + " (smaller).mp4")
}
