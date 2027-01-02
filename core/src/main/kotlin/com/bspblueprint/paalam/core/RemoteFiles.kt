package com.bspblueprint.paalam.core

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The ways Paalam can reach files on another computer. */
enum class SiteKind(val label: String, val port: Int) { FTP("FTP", 21), SFTP("SFTP", 22), SMB("SMB", 445), NFS("NFS", 2049) }

/** A saved server: a PC, NAS or router. */
data class FtpSite(
    val name: String,
    val host: String,
    val port: Int = 21,
    val user: String = "",
    /** For SFTP with a private key, this is the key's own password. */
    val password: String = "",
    val kind: SiteKind = SiteKind.FTP,
    /** The folder to open first. For SMB it starts with the share's name. For NFS it is the exported folder, and nothing above it can be seen. */
    val folder: String = "",
    /** SFTP only: the text of an OpenSSH or PEM private key. */
    val privateKey: String = "",
    /** SFTP only: what the server showed as its identity the first time, in base64. */
    val hostKey: String = "",
) {
    val label: String get() = name.ifBlank { host }

    /** The words under the name in the list of servers. */
    val address: String get() {
        val who = if (kind == SiteKind.NFS) "" else user.ifBlank { if (kind == SiteKind.SMB) "guest" else "anonymous" } + "@"
        return "${kind.label} · $who$host" + (if (port == kind.port) "" else ":$port") + folder.trim('/').let { if (it.isEmpty()) "" else "/$it" }
    }
}

/**
 * A connection to another computer's files. One job runs at a time. What differs between the ways of connecting is in
 * the protected functions; downloading and uploading whole folders, and never writing over a file, is the same for all.
 * Paths are like "/folder/file" everywhere.
 */
abstract class RemoteFiles(protected val site: FtpSite) {
    /** Connects, or connects again after the line dropped. */
    abstract fun connect()

    abstract fun close()

    /** The folder to show first. */
    abstract fun home(): String

    /** What the server showed as its identity, when it has one (SFTP). */
    open val hostKey: String get() = ""

    protected abstract fun entries(path: String): List<Entry>

    /** Hands the file's contents to [use]. */
    protected abstract fun read(path: String, use: (InputStream) -> Unit)

    /** Makes a new file from what [fill] writes. It must fail if not everything arrived. */
    protected abstract fun write(path: String, fill: (OutputStream) -> Unit)

    protected abstract fun makeFolder(path: String)

    protected abstract fun move(from: String, to: String)

    protected abstract fun remove(path: String, isFolder: Boolean)

    /** True for a link to something elsewhere. Deleting one must never touch what it leads to. */
    protected open fun isLink(path: String) = false

    /** Called after a transfer broke off half way, before anything else is asked of the server. */
    protected open fun recover() = Unit

    @Synchronized
    fun list(path: String, sort: Sort = Sort()): List<Entry> = entries(path).filter { safeName(it.name) != null }.sortedFor(sort)

    /** Downloads files and whole folders into [into]. Existing files are kept: a clash gets a new name. */
    @Synchronized
    fun download(items: List<Entry>, into: File, progress: Progress = Progress()) {
        into.mkdirs()
        progress.total = items.sumOf { if (it.isFolder) 0 else it.size }
        items.forEach { fetch(it, into, progress, 0) }
    }

    private fun fetch(item: Entry, into: File, progress: Progress, depth: Int) {
        // The name comes from the other computer, so it must never be able to point outside the chosen folder.
        val name = safeName(item.name) ?: return
        progress.file(name)
        val target = FileOps.freeName(into, name, item.isFolder)
        if (item.isFolder) {
            if (depth > 32) throw IOException("Folders are nested too deeply")
            if (!target.mkdir()) throw IOException("Couldn't create ${target.name}")
            val children = list(item.path)
            progress.total += children.sumOf { if (it.isFolder) 0 else it.size }
            children.forEach { fetch(it, target, progress, depth + 1) }
            return
        }
        val part = File(into, ".${target.name}.part")
        var ok = false
        try {
            read(item.path) { i -> part.outputStream().use { o -> progress.copy(i, o) } }
            if (!part.renameTo(target)) throw IOException("Couldn't save $name")
            ok = true
        } finally {
            if (!ok) {
                part.delete()
                recover()
            }
        }
    }

    /** Uploads files and whole folders into the folder [remoteDir]. A clash on the server gets a new name. */
    @Synchronized
    fun upload(files: List<File>, remoteDir: String, progress: Progress = Progress()) {
        progress.total = files.sumOf { FileOps.sizeOf(it) }
        files.forEach { send(it, remoteDir, progress) }
    }

    private fun send(file: File, remoteDir: String, progress: Progress) {
        progress.file(file.name)
        val taken = entries(remoteDir).map { it.name.lowercase() }.toSet()
        var name = file.name
        var i = 1
        val dot = if (file.isDirectory) -1 else file.name.lastIndexOf('.')
        while (name.lowercase() in taken) {
            name = if (dot > 0) "${file.name.substring(0, dot)} (${i++})${file.name.substring(dot)}" else "${file.name} (${i++})"
        }
        val remote = join(remoteDir, name)
        if (file.isDirectory) {
            makeFolder(remote)
            file.listFiles()?.forEach { send(it, remote, progress) }
            return
        }
        var begun = false
        var ok = false
        try {
            write(remote) { o ->
                begun = true
                file.inputStream().use { progress.copy(it, o) }
            }
            ok = true
        } finally {
            if (!ok) {
                recover()
                if (begun) runCatching { remove(remote, isFolder = false) }
            }
        }
    }

    @Synchronized
    fun mkdir(parent: String, name: String) {
        val wanted = FileOps.checkName(name)
        if (entries(parent).any { it.name.equals(wanted, ignoreCase = true) }) throw IOException("$wanted already exists")
        makeFolder(join(parent, wanted))
    }

    @Synchronized
    fun rename(item: Entry, name: String) {
        val parent = item.path.substringBeforeLast('/', "").ifEmpty { "/" }
        val to = join(parent, FileOps.checkName(name))
        if (to == item.path) return
        if (entries(parent).any { it.name == name.trim() }) throw IOException("${name.trim()} already exists")
        move(item.path, to)
    }

    @Synchronized
    fun delete(items: List<Entry>, progress: Progress = Progress()) {
        fun gone(e: Entry, depth: Int) {
            progress.file(e.name)
            val folder = e.isFolder && !isLink(e.path)
            if (folder) {
                if (depth > 32) throw IOException("Folders are nested too deeply")
                entries(e.path).forEach { gone(it, depth + 1) }
            }
            remove(e.path, folder)
        }
        items.forEach { gone(it, 0) }
    }

    companion object {
        fun of(site: FtpSite): RemoteFiles = when (site.kind) {
            SiteKind.FTP -> FtpRemote(site)
            SiteKind.SFTP -> SftpRemote(site)
            SiteKind.SMB -> SmbRemote(site)
            SiteKind.NFS -> NfsRemote(site)
        }

        fun join(dir: String, name: String): String = if (dir.endsWith("/")) dir + name else if (dir.isEmpty()) name else "$dir/$name"

        fun safeName(name: String): String? =
            name.takeIf { it.isNotBlank() && it != "." && it != ".." && '/' !in it && '\\' !in it && '\u0000' !in it }
    }
}
