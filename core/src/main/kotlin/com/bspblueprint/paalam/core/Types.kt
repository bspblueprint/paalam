package com.bspblueprint.paalam.core

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

/** What a file is, decided by its name. */
enum class Kind { FOLDER, IMAGE, VIDEO, AUDIO, DOCUMENT, ARCHIVE, APK, OTHER }

private val MIME = mapOf(
    "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp",
    "bmp" to "image/bmp", "heic" to "image/heic", "heif" to "image/heif",
    "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska", "webm" to "video/webm", "avi" to "video/x-msvideo",
    "mov" to "video/quicktime", "3gp" to "video/3gpp", "ts" to "video/mp2t", "mpg" to "video/mpeg", "mpeg" to "video/mpeg",
    "flv" to "video/x-flv", "wmv" to "video/x-ms-wmv",
    "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "wav" to "audio/wav", "ogg" to "audio/ogg",
    "opus" to "audio/ogg", "flac" to "audio/flac", "wma" to "audio/x-ms-wma", "amr" to "audio/amr",
    "pdf" to "application/pdf", "txt" to "text/plain", "log" to "text/plain", "md" to "text/markdown", "csv" to "text/csv",
    "json" to "application/json", "xml" to "text/xml", "html" to "text/html", "htm" to "text/html",
    "doc" to "application/msword", "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "ppt" to "application/vnd.ms-powerpoint", "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "srt" to "text/srt",
    "zip" to "application/zip", "rar" to "application/vnd.rar", "7z" to "application/x-7z-compressed",
    "tar" to "application/x-tar", "gz" to "application/gzip", "bz2" to "application/x-bzip2", "xz" to "application/x-xz",
    "apk" to "application/vnd.android.package-archive",
)

private val ARCHIVES = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")

fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

fun mimeOf(name: String): String = MIME[extensionOf(name)] ?: "application/octet-stream"

fun kindOf(name: String, isFolder: Boolean = false): Kind {
    if (isFolder) return Kind.FOLDER
    val ext = extensionOf(name)
    val mime = MIME[ext] ?: return Kind.OTHER
    return when {
        ext == "apk" -> Kind.APK
        ext in ARCHIVES -> Kind.ARCHIVE
        mime.startsWith("image/") -> Kind.IMAGE
        mime.startsWith("video/") -> Kind.VIDEO
        mime.startsWith("audio/") -> Kind.AUDIO
        else -> Kind.DOCUMENT
    }
}

/** One row in a list: a file or folder on the phone, or on an FTP server. */
data class Entry(
    val path: String,
    val name: String,
    val isFolder: Boolean,
    val size: Long = 0,
    val modified: Long = 0,
    /** Items inside a folder, or -1 when unknown. */
    val children: Int = -1,
) {
    /** Worked out once: lists of thousands of files ask for it again and again. */
    val kind: Kind = kindOf(name, isFolder)

    companion object {
        fun of(f: File, countChildren: Boolean = true): Entry {
            // One question to the storage instead of three. On a phone each takes a while, and a camera folder has thousands.
            val about = runCatching { Files.readAttributes(f.toPath(), BasicFileAttributes::class.java) }.getOrNull()
            val dir = about?.isDirectory ?: false
            return Entry(
                path = f.absolutePath, name = f.name, isFolder = dir,
                size = if (dir) 0 else about?.size() ?: 0, modified = about?.lastModifiedTime()?.toMillis() ?: 0,
                children = if (dir && countChildren) (f.list()?.count { !it.startsWith(".") } ?: -1) else -1,
            )
        }
    }
}

enum class SortBy { NAME, DATE, SIZE, TYPE }

data class Sort(val by: SortBy = SortBy.NAME, val ascending: Boolean = true)

/** Folders always come first. Numbers in names sort by value, so "ep2" comes before "ep10". */
fun List<Entry>.sortedFor(sort: Sort): List<Entry> {
    val byName = Comparator<Entry> { a, b -> naturalCompare(a.name, b.name) }
    val main: Comparator<Entry> = when (sort.by) {
        SortBy.NAME -> byName
        SortBy.DATE -> compareBy<Entry> { it.modified }.then(byName)
        SortBy.SIZE -> compareBy<Entry> { it.size }.then(byName)
        SortBy.TYPE -> compareBy<Entry> { extensionOf(it.name) }.then(byName)
    }
    val ordered = if (sort.ascending) main else main.reversed()
    return sortedWith(compareByDescending<Entry> { it.isFolder }.then(ordered))
}

fun naturalCompare(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isDigit() && b[j].isDigit()) {
            var x = i
            var y = j
            while (x < a.length && a[x].isDigit()) x++
            while (y < b.length && b[y].isDigit()) y++
            while (i < x && a[i] == '0') i++
            while (j < y && b[j] == '0') j++
            if (x - i != y - j) return (x - i) - (y - j)
            while (i < x) {
                if (a[i] != b[j]) return a[i].compareTo(b[j])
                i++
                j++
            }
            i = x
            j = y
        } else {
            val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
            if (c != 0) return c
            i++
            j++
        }
    }
    val rest = (a.length - i) - (b.length - j)
    return if (rest != 0) rest else a.compareTo(b)
}

fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = bytes / 1024.0
    var u = 0
    while (v >= 1023.95 && u < units.lastIndex) {
        v /= 1024
        u++
    }
    return String.format(Locale.US, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[u])
}
