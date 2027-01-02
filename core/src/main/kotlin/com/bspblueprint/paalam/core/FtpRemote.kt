package com.bspblueprint.paalam.core

import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Duration

/** Files on an FTP server. */
class FtpRemote(site: FtpSite) : RemoteFiles(site) {
    private val client = FTPClient()

    @Synchronized
    override fun connect() {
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

    @Synchronized
    override fun home(): String = site.folder.trim('/').let { if (it.isEmpty()) client.printWorkingDirectory() ?: "/" else "/$it" }

    override fun entries(path: String): List<Entry> {
        var files: Array<FTPFile> = client.mlistDir(path)
        if (!FTPReply.isPositiveCompletion(client.replyCode)) {
            // Older servers don't have MLSD.
            files = client.listFiles(path)
            if (!FTPReply.isPositiveCompletion(client.replyCode)) fail("Can't open this folder")
        }
        return files.filterNotNull().filter { it.name != "." && it.name != ".." }.map {
            Entry(
                path = join(path, it.name), name = it.name, isFolder = it.isDirectory,
                size = if (it.isDirectory) 0 else it.size.coerceAtLeast(0), modified = it.timestamp?.timeInMillis ?: 0,
            )
        }
    }

    override fun read(path: String, use: (InputStream) -> Unit) {
        val input = client.retrieveFileStream(path) ?: fail("Couldn't download ${path.substringAfterLast('/')}")
        input.use(use)
        if (!client.completePendingCommand()) fail("The download didn't finish")
    }

    override fun write(path: String, fill: (OutputStream) -> Unit) {
        val output = client.storeFileStream(path) ?: fail("The server didn't accept ${path.substringAfterLast('/')}")
        output.use(fill)
        if (!client.completePendingCommand()) fail("The upload didn't finish")
    }

    override fun makeFolder(path: String) {
        if (!client.makeDirectory(path)) fail("Couldn't create the folder")
    }

    override fun move(from: String, to: String) {
        if (!client.rename(from, to)) fail("Couldn't rename it")
    }

    override fun remove(path: String, isFolder: Boolean) {
        if (!(if (isFolder) client.removeDirectory(path) else client.deleteFile(path))) fail("Couldn't delete ${path.substringAfterLast('/')}")
    }

    @Synchronized
    override fun close() {
        if (client.isConnected) {
            runCatching { client.logout() }
            runCatching { client.disconnect() }
        }
    }

    /** A half-done transfer leaves the connection out of step, so start a fresh one. */
    override fun recover() {
        runCatching { client.disconnect() }
        runCatching { connect() }
    }

    private fun fail(message: String): Nothing {
        val reply = client.replyString?.trim().orEmpty()
        throw IOException(if (reply.isEmpty()) message else "$message ($reply)")
    }
}
