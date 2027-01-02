package com.bspblueprint.paalam.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What a finger holds: one or two sides of the crop frame, or all of it. */
data class Grip(val left: Boolean = false, val top: Boolean = false, val right: Boolean = false, val bottom: Boolean = false) {
    val isWhole get() = !left && !top && !right && !bottom
}

/** The part of a picture to keep, in the picture's own pixels. It never leaves the picture. */
class CropBox(val width: Float, val height: Float) {
    var left = 0f
        private set
    var top = 0f
        private set
    var right = width
        private set
    var bottom = height
        private set

    /** Width divided by height when the shape is fixed, or null. */
    var ratio: Float? = null
        private set
    private val least = min(32f, min(width, height))

    val isAll get() = left == 0f && top == 0f && right == width && bottom == height

    /** Fixes the shape, and starts from the largest frame of that shape in the middle. Null lets every side move alone. */
    fun shape(wanted: Float?) {
        ratio = wanted
        val w = if (wanted == null) width else min(width, height * wanted)
        val h = if (wanted == null) height else min(height, width / wanted)
        left = (width - w) / 2
        top = (height - h) / 2
        right = left + w
        bottom = top + h
    }

    fun drag(grip: Grip, dx: Float, dy: Float) {
        val fixed = ratio
        when {
            grip.isWhole -> {
                val x = dx.coerceIn(-left, width - right)
                val y = dy.coerceIn(-top, height - bottom)
                left += x
                right += x
                top += y
                bottom += y
            }
            fixed == null -> {
                if (grip.left) left = (left + dx).coerceIn(0f, right - least)
                if (grip.right) right = (right + dx).coerceIn(left + least, width)
                if (grip.top) top = (top + dy).coerceIn(0f, bottom - least)
                if (grip.bottom) bottom = (bottom + dy).coerceIn(top + least, height)
            }
            else -> {
                // The opposite corner stays where it is; the finger's larger movement decides.
                val byX = if (grip.left) -dx else dx
                val byY = (if (grip.top) -dy else dy) * fixed
                val most = min(if (grip.left) right else width - left, (if (grip.top) bottom else height - top) * fixed)
                val w = (right - left + if (abs(byX) >= abs(byY)) byX else byY).coerceIn(min(least * max(1f, fixed), most), most)
                val h = w / fixed
                if (grip.left) left = max(0f, right - w) else right = min(width, left + w)
                if (grip.top) top = max(0f, bottom - h) else bottom = min(height, top + h)
            }
        }
    }

    /** The same frame once the picture has been turned a quarter to the right. */
    fun turned(): CropBox {
        val from = this
        return CropBox(height, width).apply {
            ratio = from.ratio?.let { 1 / it }
            left = from.height - from.bottom
            top = from.left
            right = from.height - from.top
            bottom = from.right
        }
    }
}

/** How large the new picture may be, and how hard its JPEG is squeezed. */
enum class PictureSize(val label: String, val longest: Int, val quality: Int) {
    FULL("Full size", Int.MAX_VALUE, 92),
    LARGE("Large", 2560, 85),
    MEDIUM("Medium", 1600, 80),
    SMALL("Small", 1024, 75);

    /** How much to scale a picture of [w] by [h]: never up, and never to more pixels than fit in memory. */
    fun scale(w: Float, h: Float): Float = min(1f, min(longest / max(w, h), sqrt(MOST_PIXELS / w / h)))

    private companion object {
        const val MOST_PIXELS = 50_000_000f
    }
}

fun pixels(length: Float): Int = length.roundToInt().coerceAtLeast(1)
