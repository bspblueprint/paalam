package com.bspblueprint.paalam.media

import android.app.Activity
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.bspblueprint.paalam.Phone
import com.bspblueprint.paalam.core.sampleFor
import java.io.File
import java.util.concurrent.Executors

/**
 * Shows the pictures of one list: swipe for the next or the one before, pinch or double tap to zoom, tap to hide the words.
 */
class PictureActivity : Activity() {
    private lateinit var picture: ZoomView
    private lateinit var title: TextView
    private lateinit var trouble: TextView
    private lateinit var buttons: LinearLayout
    private var paths: List<String> = emptyList()
    private var index = 0
    private val reader = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        paths = intent.getStringArrayListExtra(Pictures.PATHS).orEmpty()
        if (paths.isEmpty()) {
            finish()
            return
        }
        index = (savedInstanceState?.getInt(Pictures.INDEX) ?: intent.getIntExtra(Pictures.INDEX, 0)).coerceIn(0, paths.size - 1)

        picture = ZoomView(this, ::showOrHideWords, ::turn)
        title = words(16f).apply { maxLines = 2 }
        trouble = words(16f).apply {
            text = "Can't show this picture. Try Open with."
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        buttons = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(button("Share") { Phone.share(this@PictureActivity, listOf(current())) })
            addView(button("Open with") { Phone.open(this@PictureActivity, current()) })
        }
        val wide = FrameLayout.LayoutParams.MATCH_PARENT
        val tall = FrameLayout.LayoutParams.WRAP_CONTENT
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(picture, FrameLayout.LayoutParams(wide, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(trouble, FrameLayout.LayoutParams(wide, tall, Gravity.CENTER))
            addView(title, FrameLayout.LayoutParams(wide, tall, Gravity.TOP))
            addView(buttons, FrameLayout.LayoutParams(wide, tall, Gravity.BOTTOM))
        })
        hideBars()
        load()
    }

    private fun current() = File(paths[index])

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun words(size: Float) = TextView(this).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setShadowLayer(8f, 0f, 0f, Color.BLACK)
        setPadding(dp(16), dp(32), dp(16), dp(16))
    }

    private fun button(label: String, press: () -> Unit) = words(15f).apply {
        text = label
        setPadding(dp(24), dp(16), dp(24), dp(32))
        setOnClickListener { press() }
    }

    private fun turn(step: Int): Boolean {
        val next = index + step
        if (next !in paths.indices) return false
        index = next
        load()
        return true
    }

    /** Reads the picture away from the screen's thread, and drops it if the person has already moved on. */
    private fun load() {
        val at = index
        val file = current()
        title.text = if (paths.size > 1) "${file.name}  ·  ${at + 1} of ${paths.size}" else file.name
        trouble.visibility = View.GONE
        picture.show(null)
        reader.execute {
            if (at != index) return@execute
            val read = runCatching { read(file) }.getOrNull()
            runOnUiThread {
                if (isDestroyed || at != index) return@runOnUiThread
                picture.show(read)
                trouble.visibility = if (read == null) View.VISIBLE else View.GONE
            }
        }
    }

    /** Camera photos are turned the right way up, and very large ones are read smaller so they fit in memory. */
    private fun read(file: File): Drawable? {
        val limit = 4096
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.setTargetSampleSize(sampleFor(maxOf(info.size.width, info.size.height), limit))
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val options = BitmapFactory.Options().apply { inSampleSize = sampleFor(maxOf(bounds.outWidth, bounds.outHeight), limit) }
        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return null
        val degrees = runCatching {
            when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        val turned = if (degrees == 0f) bitmap else android.graphics.Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
        return BitmapDrawable(resources, turned)
    }

    private fun showOrHideWords() {
        val to = if (title.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        title.visibility = to
        buttons.visibility = to
    }

    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(Pictures.INDEX, index)
    }

    override fun onDestroy() {
        reader.shutdownNow()
        super.onDestroy()
    }
}
