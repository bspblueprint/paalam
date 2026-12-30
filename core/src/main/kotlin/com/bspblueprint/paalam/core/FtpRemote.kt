package com.bspblueprint.paalam.core

import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import java.io.File
import java.io.IOException
import java.time.Duration

data class FtpSite(
    val name: String,
    val host: String,
    val port: Int = 21,
    val user: String = "",
    val password: String = "",
) {
    val label: String get() = name.ifBlank { host }
}

/**
 * A connection to someone's FTP server (a PC, NAS or router). One job runs at a time.
 */
class FtpRemote(private val site: FtpSite) {
    private val client = FTPClient()

    @Synchronized
    fun connect() {
        close()
        client.controlEncoding = "UTF-8"
        client.setAutodetectUTF8(true)
        client.connectTimeout = 10_000
        client.defaultTimeout = 20_000
        client.setDataTimeout(Duration.ofSeconds(30))
        client.connect(site.host.trim(), site.port)
        if (!FTPReply.isPositiveCompletion(client.replyCode)) fail("The server refused the connection")
        client.soTimeout = 30_000
        val anonymous = site.user.isBlank()
        if (!client.login(if (anonymous) "anonymous" else site.user, if (anonymous) "paalam@phone" else site.password)) {
            fail("Wrong user name or password")
        }
        client.enterLocalPassiveMode()
        client.setFileType(FTP.BINARY_FILE_TYPE)
        client.bufferSize = 64 * 1024
    }

    val connected: Boolean @Synchronized get() = client.isConnected

    @Synchronized
    fun home(): String = client.printWorkingDirectory() ?: "/"

    @Synchronized
    fun list(path: String, sort: Sort = Sort()): List<Entry> {
        var files: Array<FTPFile> = client.mlistDir(path)
        if (!FTPReply.isPositiveCompletion(client.replyCode)) {
            // Older servers don't have MLSD.
            files = client.listFiles(path)
            if (!FTPReply.isPositiveCompletion(client.replyCode)) fail("Can't open this folder")
        }
        return files.filterNotNull()
            .filter { it.name != "." && it.name != ".." && safeName(it.name) != null }
            .map {
                Entry(
                    path = join(path, it.name), name = it.name, isFolder = it.isDirectory,
                    size = if (it.isDirectory) 0 else it.size.coerceAtLeast(0), modified = it.timestamp?.timeInMillis ?: 0,
                )
            }
            .sortedFor(sort)
    }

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
            val input = client.retrieveFileStream(item.path) ?: fail("Couldn't download $name")
            input.use { i -> part.outputStream().use { o -> progress.copy(i, o) } }
            if (!client.completePendingCommand()) fail("Download of $name didn't finish")
            if (!part.renameTo(target)) throw IOException("Couldn't save $name")
            ok = true
        } finally {
            if (!ok) {
                part.delete()
                // A half-done transfer leaves the connection out of step, so start a fresh one.
                reconnectQuietly()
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
        val taken = list(remoteDir).map { it.name.lowercase() }.toSet()
        var name = file.name
        var i = 1
        val dot = if (file.isDirectory) -1 else file.name.lastIndexOf('.')
        while (name.lowercase() in taken) {
            name = if (dot > 0) "${file.name.substring(0, dot)} (${i++})${file.name.substring(dot)}" else "${file.name} (${i++})"
        }
        val remote = join(remoteDir, name)
        if (file.isDirectory) {
            if (!client.makeDirectory(remote)) fail("Couldn't create $name on the server")
            file.listFiles()?.forEach { send(it, remote, progress) }
            return
        }
        var ok = false
        try {
            val output = client.storeFileStream(remote) ?: fail("The server didn't accept $name")
            file.inputStream().use { i2 -> output.use { o -> progress.copy(i2, o) } }
            if (!client.completePendingCommand()) fail("Upload of $name didn't finish")
            ok = true
        } finally {
            if (!ok) {
                reconnectQuietly()
                runCatching { client.deleteFile(remote) }
            }
        }
    }

    @Synchronized
    fun mkdir(parent: String, name: String) {
        if (!client.makeDirectory(join(parent, FileOps.checkName(name)))) fail("Couldn't create the folder")
    }

    @Synchronized
    fun rename(item: Entry, name: String) {
        val to = join(item.path.substringBeforeLast('/', ""), FileOps.checkName(name))
        if (to == item.path) return
        if (list(item.path.substringBeforeLast('/', "").ifEmpty { "/" }).any { it.name == name.trim() }) throw IOException("$name already exists")
        if (!client.rename(item.path, to)) fail("Couldn't rename ${item.name}")
    }

    @Synchronized
    fun delete(items: List<Entry>, progress: Progress = Progress()) {
        fun remove(e: Entry, depth: Int) {
            progress.file(e.name)
            if (e.isFolder) {
                if (depth > 32) throw IOException("Folders are nested too deeply")
                list(e.path).forEach { remove(it, depth + 1) }
                if (!client.removeDirectory(e.path)) fail("Couldn't delete ${e.name}")
            } else if (!client.deleteFile(e.path)) {
                fail("Couldn't delete ${e.name}")
            }
        }
        items.forEach { remove(it, 0) }
    }

    @Synchronized
    fun close() {
        if (client.isConnected) {
            runCatching { client.logout() }
            runCatching { client.disconnect() }
        }
    }

    private fun reconnectQuietly() {
        runCatching { client.disconnect() }
        runCatching { connect() }
    }

    private fun fail(message: String): Nothing {
        val reply = client.replyString?.trim().orEmpty()
        throw IOException(if (reply.isEmpty()) message else "$message ($reply)")
    }

    companion object {
        fun join(dir: String, name: String): String = if (dir.endsWith("/")) dir + name else if (dir.isEmpty()) name else "$dir/$name"

        fun safeName(name: String): String? =
            name.takeIf { it.isNotBlank() && it != "." && it != ".." && '/' !in it && '\\' !in it && '\u0000' !in it }
    }
}
