package com.bspblueprint.paalam.core

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.channels.Channels

/** The ways Paalam can reach files on another computer. */
enum class SiteKind(val label: String, val port: Int) { FTP("FTP", 21), SFTP("SFTP", 22), SMB("SMB", 445), NFS("NFS", 2049) }

/** The server said no: a wrong password, or not the server it was. Asking again won't help, and could lock the person out. */
class Refused(message: String, cause: Throwable? = null) : IOException(message, cause)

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
    /** Stays the same when the server is renamed or edited, so that waiting transfers still find it. */
    val id: String = "",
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
 * the protected functions. [TransferQueue] downloads and uploads through it.
 * Paths are like "/folder/file" everywhere.
 */
abstract class RemoteFiles(protected val site: FtpSite) {
    /** Connects, or connects again after the line dropped. */
    abstract fun connect()

    abstract fun close()

    /**
     * Cuts the line at once, from any thread, even in the middle of a transfer, which then fails.
     * Ways of connecting that can't do this notice a dead line by themselves, after half a minute or so.
     */
    open fun cut() = Unit

    /** The folder to show first. */
    abstract fun home(): String

    /** What the server showed as its identity, when it has one (SFTP). */
    open val hostKey: String get() = ""

    protected abstract fun entries(path: String): List<Entry>

    /** Hands the file's contents to [use], leaving out the first [from] bytes. */
    protected abstract fun read(path: String, from: Long, use: (InputStream) -> Unit)

    /**
     * Writes what [fill] gives: to a new file, or after the first [from] bytes of a file that is just that long.
     * It must fail if not everything arrived.
     */
    protected abstract fun write(path: String, from: Long, fill: (OutputStream) -> Unit)

    protected abstract fun makeFolder(path: String)

    protected abstract fun move(from: String, to: String)

    protected abstract fun remove(path: String, isFolder: Boolean)

    /** True for a link to something elsewhere. Deleting one must never touch what it leads to. */
    protected open fun isLink(path: String) = false

    @Synchronized
    fun list(path: String, sort: Sort = Sort()): List<Entry> = entries(path).filter { safeName(it.name) != null }.sortedFor(sort)

    // What TransferQueue needs. After any of these fails or is stopped, the connection must be opened again.

    @Synchronized
    internal fun about(path: String): Entry? {
        val name = path.substringAfterLast('/')
        return entries(path.substringBeforeLast('/', "").ifEmpty { "/" }).firstOrNull { it.name == name }
    }

    @Synchronized
    internal fun leadsElsewhere(path: String) = isLink(path)

    /** Adds the rest of the file to [part], which already holds the first [from] bytes. */
    @Synchronized
    internal fun fetch(path: String, part: File, from: Long, progress: Progress) {
        RandomAccessFile(part, "rw").use { out ->
            out.setLength(from)
            out.seek(from)
            read(path, from) { input -> progress.copy(input, Channels.newOutputStream(out.channel)) }
        }
    }

    /** Adds the rest of [file] to the file on the server, which already holds the first [from] bytes. */
    @Synchronized
    internal fun send(file: File, path: String, from: Long, progress: Progress) {
        file.inputStream().use { input ->
            input.channel.position(from)
            write(path, from) { progress.copy(input, it) }
        }
    }

    @Synchronized
    internal fun finish(from: String, to: String) = move(from, to)

    @Synchronized
    internal fun newFolder(path: String) = makeFolder(path)

    @Synchronized
    internal fun discard(path: String) = remove(path, isFolder = false)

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
