package com.bspblueprint.paalam.media

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.MotionEvent
import android.view.View
import com.bspblueprint.paalam.core.CropBox
import com.bspblueprint.paalam.core.Grip
import kotlin.math.abs
import kotlin.math.min

/** A picture with a frame over it. Corners and sides can be dragged, and the frame can be moved from inside. */
@SuppressLint("ViewConstructor")
internal class CropView(context: Context, private val changed: () -> Unit) : View(context) {
    private var bitmap: Bitmap? = null
    private var box: CropBox? = null
    private val picture = RectF()
    private var grip: Grip? = null
    private var lastX = 0f
    private var lastY = 0f
    private val dp = resources.displayMetrics.density
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint().apply { color = 0xA0000000.toInt() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
    private val thin = Paint().apply { color = 0x80FFFFFF.toInt(); strokeWidth = dp }
    private val thick = Paint().apply { color = Color.WHITE; strokeWidth = 4 * dp; strokeCap = Paint.Cap.SQUARE }

    init {
        contentDescription = "Crop frame"
        // Room for a finger at the corners, clear of Android's own back swipe.
        val pad = (28 * dp).toInt()
        setPadding(pad, pad, pad, pad)
    }

    fun show(bitmap: Bitmap, box: CropBox) {
        this.bitmap = bitmap
        this.box = box
        place()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = place()

    private fun place() {
        val b = box ?: return
        val w = (width - paddingLeft - paddingRight).toFloat()
        val h = (height - paddingTop - paddingBottom).toFloat()
        if (w <= 0 || h <= 0) return
        val scale = min(w / b.width, h / b.height)
        val left = paddingLeft + (w - b.width * scale) / 2
        val top = paddingTop + (h - b.height * scale) / 2
        picture.set(left, top, left + b.width * scale, top + b.height * scale)
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
        invalidate()
    }

    private fun scale() = picture.width() / (box?.width ?: 1f)

    private fun frame(b: CropBox): RectF {
        val s = scale()
        return RectF(picture.left + b.left * s, picture.top + b.top * s, picture.left + b.right * s, picture.top + b.bottom * s)
    }

    override fun onDraw(canvas: Canvas) {
        val shown = bitmap ?: return
        val b = box ?: return
        canvas.drawBitmap(shown, null, picture, smooth)
        val f = frame(b)
        canvas.drawRect(picture.left, picture.top, picture.right, f.top, shade)
        canvas.drawRect(picture.left, f.bottom, picture.right, picture.bottom, shade)
        canvas.drawRect(picture.left, f.top, f.left, f.bottom, shade)
        canvas.drawRect(f.right, f.top, picture.right, f.bottom, shade)
        for (i in 1..2) {
            canvas.drawLine(f.left + f.width() * i / 3, f.top, f.left + f.width() * i / 3, f.bottom, thin)
            canvas.drawLine(f.left, f.top + f.height() * i / 3, f.right, f.top + f.height() * i / 3, thin)
        }
        canvas.drawRect(f, line)
        val arm = min(18 * dp, min(f.width(), f.height()) / 2)
        for (x in listOf(f.left, f.right)) for (y in listOf(f.top, f.bottom)) {
            canvas.drawLine(x, y, if (x == f.left) x + arm else x - arm, y, thick)
            canvas.drawLine(x, y, x, if (y == f.top) y + arm else y - arm, thick)
        }
    }

    /** What is under the finger: the nearest corner, else a side, else the inside of the frame. */
    private fun gripAt(x: Float, y: Float): Grip? {
        val b = box ?: return null
        val f = frame(b)
        val reach = 32 * dp
        if (x < f.left - reach || x > f.right + reach || y < f.top - reach || y > f.bottom + reach) return null
        // In a small frame both sides are in reach, so the nearer one counts, and its middle still moves it.
        val nearX = min(reach, f.width() / 3)
        val nearY = min(reach, f.height() / 3)
        val left = x < f.left + nearX
        val right = x > f.right - nearX
        val top = y < f.top + nearY
        val bottom = y > f.bottom - nearY
        // With a fixed shape only corners make sense: a side counts as its nearer corner.
        if (b.ratio != null && (left || right) != (top || bottom)) {
            val toLeft = abs(x - f.left) < abs(x - f.right)
            val toTop = abs(y - f.top) < abs(y - f.bottom)
            return Grip(toLeft, toTop, !toLeft, !toTop)
        }
        return Grip(left, top, right, bottom)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> grip = gripAt(event.x, event.y)
            MotionEvent.ACTION_MOVE -> {
                val g = grip ?: return true
                box?.drag(g, (event.x - lastX) / scale(), (event.y - lastY) / scale())
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (grip != null) changed()
                grip = null
            }
        }
        lastX = event.x
        lastY = event.y
        return true
    }
}
