package com.bspblueprint.paalam.core

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class Cancelled : IOException("Cancelled")

/** Reports how far a long job is, and lets the person stop it. */
class Progress(private val report: (done: Long, total: Long, name: String) -> Unit = { _, _, _ -> }) {
    @Volatile var cancelled = false
    var total = 0L
    var done = 0L
    private var name = ""
    private var last = 0L

    fun file(n: String) {
        name = n
        check()
        report(done, total, name)
    }

    fun add(n: Long) {
        done += n
        val now = System.nanoTime()
        if (now - last > 100_000_000L) {
            last = now
            report(done, total, name)
        }
    }

    fun check() {
        if (cancelled) throw Cancelled()
    }

    fun copy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            check()
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            add(n.toLong())
        }
    }
}

/**
 * File work on the phone. Nothing here ever writes over an existing file: a clash gets a new name like "photo (1).jpg".
 */
object FileOps {
    fun list(dir: File, showHidden: Boolean = false, sort: Sort = Sort()): List<Entry> {
        val files = dir.listFiles() ?: throw IOException("Can't open ${dir.name}")
        return files.filter { showHidden || !it.name.startsWith(".") }.map { Entry.of(it) }.sortedFor(sort)
    }

    /** Walks [root] and returns names that contain [query]. Stops at [limit] results. */
    fun search(root: File, query: String, showHidden: Boolean = false, limit: Int = 300, stop: () -> Boolean = { false }): List<Entry> {
        val found = ArrayList<Entry>()
        val q = query.trim()
        if (q.isEmpty()) return found
        val queue = ArrayDeque<File>().apply { add(root) }
        while (queue.isNotEmpty() && found.size < limit && !stop()) {
            val children = queue.removeFirst().listFiles() ?: continue
            for (f in children) {
                if (!showHidden && f.name.startsWith(".")) continue
                if (f.name.contains(q, ignoreCase = true)) found += Entry.of(f, countChildren = false)
                if (f.isDirectory && !isLink(f)) queue.add(f)
                if (found.size >= limit) break
            }
        }
        return found
    }

    fun checkName(name: String): String {
        val n = name.trim()
        require(n.isNotEmpty() && n != "." && n != "..") { "Type a name" }
        require('/' !in n && '\u0000' !in n) { "A name can't contain /" }
        require(n.toByteArray().size <= 255) { "That name is too long" }
        return n
    }

    fun mkdir(parent: File, name: String): File {
        val dir = File(parent, checkName(name))
        if (dir.exists()) throw IOException("${dir.name} already exists")
        if (!dir.mkdir()) throw IOException("Couldn't create the folder here")
        return dir
    }

    fun rename(file: File, name: String): File {
        val to = File(file.parentFile, checkName(name))
        if (to.path == file.path) return file
        // Phone storage ignores capital letters, so "a.txt" -> "A.txt" looks like a clash with itself.
        val onlyCase = to.name.equals(file.name, ignoreCase = true)
        if (!onlyCase && to.exists()) throw IOException("${to.name} already exists")
        if (!file.renameTo(to)) throw IOException("Couldn't rename ${file.name}")
        return to
    }

    /** A name in [dir] that is free: "name", then "name (1)", "name (2)" and so on. */
    fun freeName(dir: File, name: String, isFolder: Boolean = false): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val dot = if (isFolder) -1 else name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (f.exists()) f = File(dir, "$stem (${i++})$ext")
        return f
    }

    fun sizeOf(f: File): Long =
        if (f.isDirectory && !isLink(f)) f.listFiles()?.sumOf { sizeOf(it) } ?: 0 else f.length()

    fun copy(sources: List<File>, into: File, progress: Progress = Progress()): List<File> {
        sources.forEach { checkNotInside(it, into) }
        progress.total = sources.sumOf { sizeOf(it) }
        if (progress.total > into.usableSpace && into.usableSpace > 0) throw IOException("Not enough space: ${formatSize(progress.total)} needed")
        return sources.map { copyOne(it, freeName(into, it.name, it.isDirectory), progress) }
    }

    fun move(sources: List<File>, into: File, progress: Progress = Progress()): List<File> {
        sources.forEach { checkNotInside(it, into) }
        progress.total = sources.sumOf { sizeOf(it) }
        return sources.map { src ->
            progress.file(src.name)
            if (src.parentFile?.canonicalPath == into.canonicalPath) return@map src
            val to = freeName(into, src.name, src.isDirectory)
            val size = sizeOf(src)
            if (src.renameTo(to)) {
                progress.add(size)
            } else {
                // Across two storages: copy everything first, and remove the original only when the copy is complete.
                copyOne(src, to, progress)
                delete(listOf(src))
            }
            to
        }
    }

    private fun checkNotInside(source: File, into: File) {
        if (!source.exists()) throw IOException("${source.name} is no longer there")
        if (source.isDirectory) {
            val from = source.canonicalPath + File.separator
            if ((into.canonicalPath + File.separator).startsWith(from)) throw IOException("A folder can't go inside itself")
        }
    }

    private fun copyOne(source: File, to: File, progress: Progress): File {
        progress.file(source.name)
        if (source.isDirectory) {
            if (!to.mkdir()) throw IOException("Couldn't create ${to.name}")
            val children = source.listFiles() ?: throw IOException("Can't open ${source.name}")
            for (c in children) if (!(isLink(c) && c.isDirectory)) copyOne(c, File(to, c.name), progress)
        } else {
            var ok = false
            try {
                source.inputStream().use { i -> to.outputStream().use { o -> progress.copy(i, o) } }
                ok = true
            } finally {
                if (!ok) to.delete()
            }
        }
        to.setLastModified(source.lastModified())
        return to
    }

    fun delete(files: List<File>, progress: Progress = Progress()) {
        var failed = 0
        fun remove(f: File) {
            progress.check()
            if (f.isDirectory && !isLink(f)) f.listFiles()?.forEach { remove(it) }
            if (!f.delete() && f.exists()) failed++
        }
        files.forEach {
            progress.file(it.name)
            remove(it)
        }
        if (failed > 0) throw IOException("Couldn't delete $failed item(s)")
    }

    private fun isLink(f: File): Boolean {
        val parent = f.parentFile ?: return false
        val direct = File(parent.canonicalFile, f.name)
        return direct.canonicalPath != direct.absolutePath
    }

    fun zip(sources: List<File>, into: File, zipName: String, progress: Progress = Progress()): File {
        progress.total = sources.sumOf { sizeOf(it) }
        val out = freeName(into, checkName(zipName))
        var ok = false
        try {
            ZipOutputStream(out.outputStream().buffered()).use { zip ->
                fun add(f: File, path: String) {
                    if (f.canonicalPath == out.canonicalPath) return
                    progress.file(f.name)
                    if (f.isDirectory) {
                        if (isLink(f)) return
                        zip.putNextEntry(ZipEntry("$path/"))
                        zip.closeEntry()
                        f.listFiles()?.forEach { add(it, "$path/${it.name}") }
                    } else {
                        zip.putNextEntry(ZipEntry(path).apply { time = f.lastModified() })
                        f.inputStream().use { progress.copy(it, zip) }
                        zip.closeEntry()
                    }
                }
                sources.forEach { add(it, it.name) }
            }
            ok = true
        } finally {
            if (!ok) out.delete()
        }
        return out
    }

    /** Unpacks into a new folder named after the zip file. Entries that point outside that folder are refused. */
    fun unzip(archive: File, into: File, progress: Progress = Progress()): File {
        val target = freeName(into, archive.name.substringBeforeLast('.').ifEmpty { "Unzipped" }, isFolder = true)
        if (!target.mkdirs()) throw IOException("Couldn't create ${target.name}")
        val root = target.canonicalPath + File.separator
        var ok = false
        try {
            progress.total = 0
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val f = File(target, e.name)
                    if (!f.canonicalPath.startsWith(root)) throw IOException("This zip is unsafe: it tries to write outside its folder")
                    progress.file(f.name)
                    if (e.isDirectory) {
                        f.mkdirs()
                    } else {
                        f.parentFile?.mkdirs()
                        if (f.exists()) throw IOException("This zip holds the same file twice")
                        f.outputStream().use { progress.copy(zip, it) }
                    }
                    if (into.usableSpace in 1 until 50_000_000) throw IOException("Not enough space to unzip")
                }
            }
            ok = true
        } finally {
            if (!ok) target.deleteRecursively()
        }
        return target
    }
}
