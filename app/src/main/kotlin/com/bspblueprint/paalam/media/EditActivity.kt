package com.bspblueprint.paalam.media

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.bspblueprint.paalam.PaalamApp
import com.bspblueprint.paalam.core.CropBox
import com.bspblueprint.paalam.core.PictureSize
import com.bspblueprint.paalam.core.formatSize
import java.io.File
import java.util.concurrent.Executors

/**
 * Crops, turns and shrinks one picture. The new picture is really made after every change, so the size shown is
 * the size it will have. It is saved as a copy beside the original.
 */
class EditActivity : Activity() {
    private lateinit var file: File
    private lateinit var crop: CropView
    private lateinit var facts: TextView
    private lateinit var save: TextView
    private val shapes = ArrayList<TextView>()
    private val sizes = ArrayList<TextView>()
    private var picture: Bitmap? = null
    private var box: CropBox? = null
    private var quarters = 0
    private var size = PictureSize.FULL
    private var made: MadePicture? = null
    /** Counts the changes, so that work for an older one is dropped. */
    @Volatile private var turnNumber = 0
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        file = File(intent.getStringExtra(PATH) ?: return finish())

        crop = CropView(this, ::remake)
        facts = label("Opening…", 14f).apply { gravity = Gravity.CENTER }
        save = chip("Save copy") { save() }
        val head = row(chip("Cancel") { finish() }, label(file.name, 16f).apply { maxLines = 1 }, save).apply {
            (getChildAt(1).layoutParams as LinearLayout.LayoutParams).weight = 1f
        }
        shapes += SHAPES.map { (name, ratio) -> chip(name) { shape(name, ratio) } }
        sizes += PictureSize.values().map { s -> chip(s.label) { size = s; mark(); remake() } }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(head)
            addView(crop, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(facts, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(scrolling(row(*(shapes + chip("Turn") { turn() }).toTypedArray())))
            addView(scrolling(row(*sizes.toTypedArray())))
            @Suppress("DEPRECATION")
            setOnApplyWindowInsetsListener { v, i ->
                v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
                i
            }
        }
        setContentView(root)
        mark()
        ready(null)
        worker.execute {
            val read = runCatching { PictureMaker.preview(file) }.getOrNull()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (read == null) {
                    Toast.makeText(this, "Can't edit this picture", Toast.LENGTH_LONG).show()
                    finish()
                    return@runOnUiThread
                }
                picture = read.bitmap
                box = CropBox(read.width.toFloat(), read.height.toFloat())
                show()
            }
        }
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun label(words: String, size: Float) = TextView(this).apply {
        text = words
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setPadding(dp(12), dp(8), dp(12), dp(8))
    }

    private fun chip(words: String, press: () -> Unit) = label(words, 15f).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setPadding(dp(16), 0, dp(16), 0)
        setOnClickListener { press() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(4), dp(4), dp(4))
        views.forEach { addView(it, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)) }
    }

    private fun scrolling(inside: View) = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(inside)
    }

    private var shapeName = SHAPES[0].first

    private fun mark() {
        shapes.forEach { highlight(it, it.text == shapeName) }
        sizes.forEach { highlight(it, it.text == size.label) }
    }

    private fun highlight(chip: TextView, on: Boolean) {
        chip.isSelected = on
        chip.background = if (!on) null else GradientDrawable().apply { setColor(0xFF2E6B5E.toInt()); cornerRadius = dp(24).toFloat() }
    }

    private fun shape(name: String, ratio: Float?) {
        val b = box ?: return
        shapeName = name
        // A tall picture gets the tall form of the shape.
        b.shape(if (ratio != null && b.height > b.width) 1 / ratio else ratio)
        mark()
        show()
    }

    private fun turn() {
        val b = box ?: return
        val p = picture ?: return
        picture = PictureMaker.turn(p, 90)
        box = b.turned()
        quarters = (quarters + 1) % 4
        show()
    }

    private fun show() {
        crop.show(picture ?: return, box ?: return)
        remake()
    }

    private fun ready(new: MadePicture?) {
        made = new
        save.isEnabled = new != null
        save.alpha = if (new != null) 1f else 0.4f
    }

    private fun remake() {
        val now = box ?: return
        // A copy, as the finger may move the frame again while this one is being made.
        val kept = now.turned().turned().turned().turned()
        val turns = quarters
        val wanted = size
        val number = ++turnNumber
        ready(null)
        facts.text = "Working out the size…"
        worker.execute {
            if (number != turnNumber) return@execute
            val result = try {
                PictureMaker.make(file, kept, turns, wanted)
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
            runOnUiThread {
                if (isDestroyed || number != turnNumber) return@runOnUiThread
                ready(result)
                val turned = turns % 2 != 0
                val before = if (turned) "${kept.height.toInt()} × ${kept.width.toInt()}" else "${kept.width.toInt()} × ${kept.height.toInt()}"
                facts.text = if (result == null) "That didn't work. Try a smaller size."
                else "Now $before, ${formatSize(file.length())}\nNew ${result.width} × ${result.height}, ${formatSize(result.bytes.size.toLong())}"
            }
        }
    }

    private fun save() {
        val new = made ?: return
        ready(null)
        worker.execute {
            val saved = runCatching { PictureMaker.save(file, new) }
            runOnUiThread {
                saved.onSuccess {
                    (application as PaalamApp).model.added(it)
                    Toast.makeText(this, "Saved as ${it.name}", Toast.LENGTH_LONG).show()
                    finish()
                }.onFailure {
                    ready(new)
                    Toast.makeText(this, it.message ?: "Couldn't save", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onDestroy() {
        // Not shutdownNow: a save that has begun must finish.
        turnNumber++
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val PATH = "path"
        private val SHAPES = listOf("Free" to null, "Square" to 1f, "4:3" to 4 / 3f, "16:9" to 16 / 9f)

        fun open(context: Context, path: String): Boolean = runCatching {
            context.startActivity(Intent(context, EditActivity::class.java).putExtra(PATH, path).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }
}
