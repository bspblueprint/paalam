package com.bspblueprint.paalam

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import com.bspblueprint.paalam.core.Entry
import com.bspblueprint.paalam.core.Kind
import com.bspblueprint.paalam.core.kindOf
import com.bspblueprint.paalam.core.mimeOf
import com.bspblueprint.paalam.ui.Volume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** The parts that only Android can do: storages, lists by kind, small pictures, opening and sharing files. */
object Phone {
    @Suppress("DEPRECATION")
    val internal: File get() = Environment.getExternalStorageDirectory()

    @Suppress("DEPRECATION")
    fun publicFolder(name: String): File = Environment.getExternalStoragePublicDirectory(name)

    val downloads: File get() = File(publicFolder(Environment.DIRECTORY_DOWNLOADS), "Paalam")

    fun hasAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun volumes(context: Context): List<Volume> {
        val roots = context.getExternalFilesDirs(null).filterNotNull().mapNotNull { dir ->
            dir.absolutePath.substringBefore("/Android/data/", "").takeIf { it.isNotEmpty() }?.let { File(it) }
        }
        return roots.mapIndexedNotNull { i, root ->
            val stat = runCatching { StatFs(root.path) }.getOrNull() ?: return@mapIndexedNotNull null
            Volume(if (i == 0) "Internal storage" else "SD card or USB", root.path, stat.totalBytes, stat.availableBytes)
        }
    }

    /** Every file of the kinds on the home screen, or of one kind, from the list Android already keeps. */
    fun allFiles(context: Context, only: Kind? = null): List<Entry> {
        val type = when (only) {
            Kind.IMAGE -> MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
            Kind.VIDEO -> MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
            Kind.AUDIO -> MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO
            else -> null
        }
        val which = type?.let { "${MediaStore.Files.FileColumns.MEDIA_TYPE}=$it" }
        @Suppress("DEPRECATION")
        val columns = arrayOf(MediaStore.Files.FileColumns.DATA, MediaStore.Files.FileColumns.SIZE, MediaStore.Files.FileColumns.DATE_MODIFIED)
        val found = ArrayList<Entry>()
        val resolver: ContentResolver = context.contentResolver
        resolver.query(MediaStore.Files.getContentUri("external"), columns, which, null, null)?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(0) ?: continue
                val name = path.substringAfterLast('/')
                val kind = kindOf(name)
                if (kind == Kind.OTHER || kind == Kind.FOLDER || (only != null && kind != only) || path.contains("/.")) continue
                found += Entry(path, name, false, c.getLong(1), c.getLong(2) * 1000)
            }
        }
        return found
    }

    /** Tells Android about new or removed files, so galleries and the lists by kind stay right. */
    fun rescan(context: Context, paths: List<String>) {
        if (paths.isNotEmpty()) android.media.MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
    }

    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val slots = Semaphore(Runtime.getRuntime().availableProcessors().coerceIn(3, 6))

    /**
     * Small pictures are kept on the phone too, so they are made from the full photo only once.
     * Android may clear this folder when space runs low; they are then made again.
     */
    private fun kept(context: Context, key: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("", limit = 16, truncated = "") { "%02x".format(it) }
        return File(File(context.cacheDir, "small").apply { mkdirs() }, name)
    }

    private fun keep(file: File, small: Bitmap) {
        // Written under another name first, so a half-written picture is never read.
        val part = File.createTempFile("new", null, file.parentFile)
        val format = if (small.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val ok = runCatching { part.outputStream().use { small.compress(format, 85, it) } }.getOrDefault(false)
        if (!ok || !part.renameTo(file)) part.delete()
    }

    /** Drops the small pictures that were not looked at for longest, once there are too many. */
    fun tidy(context: Context) {
        val all = File(context.cacheDir, "small").listFiles()?.map { Triple(it, it.lastModified(), it.length()) } ?: return
        var left = all.sumOf { it.third }
        if (left <= KEEP_SMALL) return
        for ((file, _, size) in all.sortedBy { it.second }) {
            if (left <= KEEP_SMALL * 3 / 4) break
            if (file.delete()) left -= size
        }
    }

    private const val KEEP_SMALL = 120L * 1024 * 1024

    suspend fun thumbnail(context: Context, e: Entry): ImageBitmap? {
        val key = "${e.path}:${e.modified}"
        cache.get(key)?.let { return it.asImageBitmap() }
        return slots.withPermit {
            withContext(Dispatchers.IO) {
                val file = kept(context, key)
                val small = BitmapFactory.decodeFile(file.path)?.also { file.setLastModified(System.currentTimeMillis()) }
                    ?: runCatching { make(File(e.path), e.kind) }.getOrNull()?.also { runCatching { keep(file, it) } }
                small?.also { cache.put(key, it) }?.asImageBitmap()
            }
        }
    }

    /** The small picture as a file's contents, for the web pages. Made now if need be. */
    fun small(context: Context, file: File): ByteArray? {
        val e = Entry.of(file, countChildren = false)
        val kept = kept(context, "${e.path}:${e.modified}")
        if (!kept.isFile) runBlocking { thumbnail(context, e) }
        return kept.takeIf { it.isFile }?.readBytes()
    }

    private fun make(file: File, kind: Kind): Bitmap? {
        if (Build.VERSION.SDK_INT >= 29) {
            val size = Size(256, 256)
            return if (kind == Kind.VIDEO) ThumbnailUtils.createVideoThumbnail(file, size, null) else ThumbnailUtils.createImageThumbnail(file, size, null)
        }
        @Suppress("DEPRECATION")
        if (kind == Kind.VIDEO) return ThumbnailUtils.createVideoThumbnail(file.path, MediaStore.Images.Thumbnails.MINI_KIND)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 256 && bounds.outHeight / (sample * 2) >= 256) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun uri(context: Context, file: File) = FileProvider.getUriForFile(context, context.packageName + ".files", file)

    /** Opens the file in whichever app the phone has for it. False when there is none. */
    fun open(context: Context, file: File): Boolean = runCatching {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri(context, file), mimeOf(file.name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(view, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    fun share(context: Context, files: List<File>): Boolean = runCatching {
        val uris = ArrayList(files.map { uri(context, it) })
        val types = files.map { mimeOf(it.name) }.distinct()
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE)
            .setType(types.singleOrNull() ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (uris.size == 1) send.putExtra(Intent.EXTRA_STREAM, uris[0]) else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        send.clipData = android.content.ClipData.newRawUri("", uris[0]).also { clip -> uris.drop(1).forEach { clip.addItem(android.content.ClipData.Item(it)) } }
        context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}
