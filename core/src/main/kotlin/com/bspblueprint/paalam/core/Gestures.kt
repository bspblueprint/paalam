package com.bspblueprint.paalam.core

import kotlin.math.max
import kotlin.math.min

/** The arithmetic behind the touch controls of the video player and the picture viewer. */

enum class TapZone { BACK, MIDDLE, FORWARD }

/** The left third of the screen skips back, the right third skips forward, and the middle shows the controls. */
fun tapZone(x: Float, width: Int): TapZone = when {
    x < width / 3f -> TapZone.BACK
    x > width * 2 / 3f -> TapZone.FORWARD
    else -> TapZone.MIDDLE
}

/** Taps on the same side that quickly follow each other add up: 10, 20, 30 seconds. */
class SkipCount(private val step: Int = 10, private val withinMs: Long = 1000) {
    private var last: TapZone? = null
    private var at = 0L
    private var seconds = 0

    /** How many seconds to show after a tap on [side] at time [now], in milliseconds. */
    fun tap(side: TapZone, now: Long): Int {
        seconds = if (side == last && now - at <= withinMs) seconds + step else step
        last = side
        at = now
        return seconds
    }

    fun clear() {
        last = null
    }
}

/** Where a level from 0 to 1 ends up when the finger has moved [up] pixels. Three quarters of the screen is the whole range. */
fun draggedLevel(start: Float, up: Float, height: Int): Float =
    if (height <= 0) start else (start + up / (height * 0.75f)).coerceIn(0f, 1f)

/**
 * Where a picture's left or top edge may sit along one side of the screen: centred while it is smaller than the screen,
 * and never leaving a gap once it is larger.
 */
fun keptInside(offset: Float, picture: Float, screen: Float): Float =
    if (picture <= screen) (screen - picture) / 2 else min(0f, max(screen - picture, offset))

/** The new left or top edge when a picture grows [by] times around the point [at]. */
fun zoomedAround(offset: Float, at: Float, by: Float): Float = at - (at - offset) * by

/** The smallest power of two that brings a picture's longer side down to [limit] pixels, so it fits in memory. */
fun sampleFor(longer: Int, limit: Int): Int {
    var sample = 1
    while (longer / sample > limit) sample *= 2
    return sample
}
