package com.bspblueprint.paalam.media

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView
import com.bspblueprint.paalam.core.keptInside
import com.bspblueprint.paalam.core.zoomedAround
import kotlin.math.abs
import kotlin.math.min

/** A picture that fits the screen, zooms with two fingers or a double tap, and is swiped aside for the next one. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
internal class ZoomView(
    context: Context,
    private val tapped: () -> Unit,
    /** +1 for the next picture, -1 for the one before. False when there is none. */
    private val turn: (step: Int) -> Boolean,
) : ImageView(context) {
    private val matrixNow = Matrix()
    private var zoom = 1f
    private var left = 0f
    private var top = 0f
    private var pull = 0f
    private var flung = 0
    private var pinched = false

    init {
        scaleType = ScaleType.MATRIX
    }

    fun show(picture: Drawable?) {
        zoom = 1f
        pull = 0f
        setImageDrawable(picture)
        (picture as? Animatable)?.start()
        place()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        zoom = 1f
        place()
    }

    private fun place() {
        val d = drawable ?: return
        if (width == 0 || height == 0 || d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) return
        val scale = min(width.toFloat() / d.intrinsicWidth, height.toFloat() / d.intrinsicHeight) * zoom
        left = keptInside(left, d.intrinsicWidth * scale, width.toFloat())
        top = keptInside(top, d.intrinsicHeight * scale, height.toFloat())
        matrixNow.setScale(scale, scale)
        matrixNow.postTranslate(left + pull, top)
        imageMatrix = matrixNow
        invalidate()
    }

    private fun zoomTo(wanted: Float, x: Float, y: Float) {
        val next = wanted.coerceIn(1f, 8f)
        left = zoomedAround(left, x, next / zoom)
        top = zoomedAround(top, y, next / zoom)
        zoom = next
        pull = 0f
        place()
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomTo(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val touches = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            tapped()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            zoomTo(if (zoom > 1.05f) 1f else 2.5f, e.x, e.y)
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (pinch.isInProgress || e2.pointerCount > 1) return true
            if (zoom > 1.05f) {
                left -= distanceX
                top -= distanceY
            } else if (!pinched) {
                pull -= distanceX
            }
            place()
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (abs(velocityX) > abs(velocityY) && abs(velocityX) > 500 * resources.displayMetrics.density) flung = if (velocityX < 0) 1 else -1
            return true
        }
    }).apply { setIsLongpressEnabled(false) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            flung = 0
            pinched = false
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            pinched = true
            pull = 0f
        }
        pinch.onTouchEvent(event)
        touches.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (zoom <= 1.05f && !pinched) {
                val step = if (flung != 0) flung else if (abs(pull) > width / 4f) (if (pull < 0) 1 else -1) else 0
                pull = 0f
                if (step == 0 || !turn(step)) place()
            }
        }
        return true
    }
}
