package com.bspblueprint.paalam.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.os.Build
import com.bspblueprint.paalam.core.CropBox
import com.bspblueprint.paalam.core.FileOps
import com.bspblueprint.paalam.core.PictureSize
import com.bspblueprint.paalam.core.extensionOf
import com.bspblueprint.paalam.core.pixels
import com.bspblueprint.paalam.core.sampleFor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** A new picture, ready to be saved. */
class MadePicture(val bytes: ByteArray, val width: Int, val height: Int, val extension: String)

/** A picture as the editor shows it, and how large the file's own picture is. Both are the right way up. */
class Preview(val bitmap: Bitmap, val width: Int, val height: Int)

/** Crops, turns and shrinks pictures. The original file is only ever read. */
object PictureMaker {
    /** A moving picture would come out as one still frame. */
    fun canEdit(name: String) = extensionOf(name) != "gif"

    fun preview(file: File, limit: Int = 2048): Preview {
        if (Build.VERSION.SDK_INT >= 28) {
            var w = 0
            var h = 0
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                w = info.size.width
                h = info.size.height
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(sampleFor(maxOf(w, h), limit))
            }
            return Preview(bitmap, w, h)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val sample = sampleFor(maxOf(bounds.outWidth, bounds.outHeight), limit)
        val read = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: throw IOException("Can't read this picture")
        val degrees = degrees(file)
        val sideways = degrees % 180 != 0
        return Preview(turn(read, degrees), if (sideways) bounds.outHeight else bounds.outWidth, if (sideways) bounds.outWidth else bounds.outHeight)
    }

    private fun degrees(file: File): Int = when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
    }

    fun turn(bitmap: Bitmap, degrees: Int): Bitmap =
        if (degrees % 360 == 0) bitmap
        else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)

    /** [box] is the frame on the picture after [quarters] turns to the right. */
    fun make(file: File, box: CropBox, quarters: Int, size: PictureSize): MadePicture {
        var flat = box
        repeat((4 - quarters % 4) % 4) { flat = flat.turned() }
        val scale = size.scale(flat.right - flat.left, flat.bottom - flat.top)
        val cut = cut(file, flat, scale)
        val bitmap = turn(cut, quarters % 4 * 90)
        val clear = extensionOf(file.name) in setOf("png", "webp") && seeThrough(bitmap)
        val out = ByteArrayOutputStream()
        if (!bitmap.compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, size.quality, out)) throw IOException("Couldn't make the picture")
        return MadePicture(out.toByteArray(), bitmap.width, bitmap.height, if (clear) "png" else "jpg")
    }

    private fun cut(file: File, box: CropBox, scale: Float): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ ->
                val w = pixels(box.width * scale)
                val h = pixels(box.height * scale)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(w, h)
                decoder.crop = part(box, scale, w, h)
            }
        }
        val read = preview(file, 4096).bitmap
        val shown = read.width / box.width
        val r = part(box, shown, read.width, read.height)
        val smaller = Matrix().apply { if (scale < shown) setScale(scale / shown, scale / shown) }
        return Bitmap.createBitmap(read, r.left, r.top, r.width(), r.height(), smaller, true)
    }

    private fun part(box: CropBox, scale: Float, w: Int, h: Int): Rect {
        val left = (box.left * scale).toInt().coerceIn(0, w - 1)
        val top = (box.top * scale).toInt().coerceIn(0, h - 1)
        return Rect(left, top, (left + pixels((box.right - box.left) * scale)).coerceAtMost(w), (top + pixels((box.bottom - box.top) * scale)).coerceAtMost(h))
    }

    /** Most PNGs could hold see-through parts but don't, and are far smaller as JPEG. */
    private fun seeThrough(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha()) return false
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            if (row.any { it ushr 24 < 255 }) return true
        }
        return false
    }

    /** Saves beside the original, under a new name, with the date the photo was taken. */
    fun save(original: File, made: MadePicture): File {
        val dir = original.parentFile ?: throw IOException("Can't save here")
        val work = File(dir, "." + original.nameWithoutExtension + ".paalam-edit")
        var ok = false
        try {
            work.writeBytes(made.bytes)
            if (made.extension == "jpg") runCatching { keepDate(original, work) }
            val to = FileOps.freeName(dir, original.nameWithoutExtension + " (edited)." + made.extension)
            if (!work.renameTo(to)) throw IOException("Couldn't save the picture")
            to.setLastModified(original.lastModified())
            ok = true
            return to
        } finally {
            if (!ok) work.delete()
        }
    }

    /** The date and the camera go along. The place doesn't, as an edited picture is often made to be shared. */
    private fun keepDate(original: File, to: File) {
        val from = ExifInterface(original.path)
        val into = ExifInterface(to.path)
        for (tag in listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL)) {
            from.getAttribute(tag)?.let { into.setAttribute(tag, it) }
        }
        into.saveAttributes()
    }
}
