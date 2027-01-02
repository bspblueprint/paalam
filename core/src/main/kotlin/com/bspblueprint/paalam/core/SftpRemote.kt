package com.bspblueprint.paalam.core

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.SftpProgressMonitor
import com.jcraft.jsch.UserInfo
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64

/**
 * Files on any computer with SSH. Everything is encrypted. The server's identity is remembered the first time;
 * if it is ever different, something else is answering in its place, and nothing is sent to it.
 */
class SftpRemote(site: FtpSite) : RemoteFiles(site) {
    @Volatile private var session: Session? = null
    private var channel: ChannelSftp? = null
    private var seen = site.hostKey
    override val hostKey: String get() = seen

    private inner class KnownServer : HostKeyRepository {
        override fun check(host: String?, key: ByteArray): Int {
            val shown = Base64.getEncoder().encodeToString(key)
            if (seen.isEmpty()) seen = shown
            return if (seen == shown) HostKeyRepository.OK else HostKeyRepository.CHANGED
        }

        override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
        override fun remove(host: String?, type: String?) = Unit
        override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
        override fun getKnownHostsRepositoryID() = "paalam"
        override fun getHostKey(): Array<HostKey> = getHostKey(site.host, null)

        /** Lets the server be asked for the same kind of key as last time, as it may have several. */
        override fun getHostKey(host: String?, type: String?): Array<HostKey> {
            if (seen.isEmpty()) return emptyArray()
            val known = HostKey(host ?: site.host, Base64.getDecoder().decode(seen))
            return if (type == null || type == known.type) arrayOf(known) else emptyArray()
        }
    }

    @Synchronized
    override fun connect() {
        close()
        val ssh = JSch()
        ssh.hostKeyRepository = KnownServer()
        try {
            if (site.privateKey.isNotBlank()) {
                ssh.addIdentity("paalam", (site.privateKey.trim() + "\n").toByteArray(), null, site.password.ifEmpty { null }?.toByteArray())
            }
        } catch (e: JSchException) {
            throw Refused("That private key can't be read. Paste all of it, with the BEGIN and END lines.", e)
        }
        val s = ssh.getSession(site.user, site.host.trim(), site.port)
        session = s
        if (site.password.isNotEmpty()) s.setPassword(site.password)
        s.setConfig("StrictHostKeyChecking", "yes")
        s.setConfig("PreferredAuthentications", "publickey,password,keyboard-interactive")
        s.timeout = 30_000
        try {
            s.connect(10_000)
            channel = (s.openChannel("sftp") as ChannelSftp).also { it.connect(10_000) }
        } catch (e: JSchException) {
            close()
            val said = e.message.orEmpty()
            when {
                "HostKey" in said || "host key" in said.lowercase() -> throw Refused("This is not the server you connected to before: its identity has changed. If you set it up again yourself, remove it here and add it again.", e)
                "Auth" in said && site.privateKey.isNotBlank() -> throw Refused("The server didn't accept the key or password", e)
                "Auth" in said -> throw Refused("Wrong user name or password", e)
                "USERAUTH fail" in said -> throw Refused("Wrong password for the private key", e)
                else -> throw IOException("No SSH server answered (${said.substringAfter(": ").ifEmpty { "no reason given" }})", e)
            }
        }
    }

    private fun <T> ask(what: String, work: (ChannelSftp) -> T): T {
        val c = channel?.takeIf { it.isConnected } ?: throw IOException("The connection was lost")
        try {
            return work(c)
        } catch (e: SftpException) {
            (e.cause as? Cancelled)?.let { throw it }
            throw IOException(if (e.id == ChannelSftp.SSH_FX_PERMISSION_DENIED) "$what: the server doesn't allow it" else "$what (${e.message})", e)
        }
    }

    /** The library reads * and ? as patterns, so they are marked as plain letters. */
    private fun plain(path: String) = path.replace(Regex("[\\\\*?]")) { "\\" + it.value }

    @Synchronized
    override fun home(): String = site.folder.trim('/').let { f -> if (f.isEmpty()) ask("Can't open the first folder") { it.home } else "/$f" }

    override fun entries(path: String): List<Entry> = ask("Can't open this folder") { c ->
        val found = ArrayList<Entry>()
        c.ls(plain(path)) { e ->
            if (e.filename != "." && e.filename != "..") {
                val full = join(path, e.filename)
                val a = e.attrs
                found += Entry(full, e.filename, a.isDir, if (a.isDir) 0 else a.size, a.mTime.toLong().and(0xffffffffL) * 1000)
                if (a.isLink) links += full
            }
            ChannelSftp.LsEntrySelector.CONTINUE
        }
        // A link says nothing about what it leads to, so ask. One that leads nowhere stays a small file.
        val asked = links.toSet()
        links.clear()
        found.map { e ->
            if (e.path !in asked) return@map e
            val to = runCatching { c.stat(plain(e.path)) }.getOrNull() ?: return@map e
            Entry(e.path, e.name, to.isDir, if (to.isDir) 0 else to.size, e.modified)
        }
    }

    private val links = ArrayList<String>()

    override fun read(path: String, from: Long, use: (InputStream) -> Unit) =
        ask("Couldn't download ${path.substringAfterLast('/')}") { it.get(plain(path), null as SftpProgressMonitor?, from).use(use) }

    override fun write(path: String, from: Long, fill: (OutputStream) -> Unit) =
        ask("Couldn't upload ${path.substringAfterLast('/')}") { it.put(plain(path), if (from > 0) ChannelSftp.APPEND else ChannelSftp.OVERWRITE).use(fill) }

    override fun makeFolder(path: String) = ask("Couldn't create the folder") { it.mkdir(path) }

    override fun move(from: String, to: String) = ask("Couldn't rename it") { it.rename(plain(from), plain(to)) }

    override fun isLink(path: String) = ask("Can't read this") { it.lstat(plain(path)).isLink }

    override fun remove(path: String, isFolder: Boolean) = ask("Couldn't delete ${path.substringAfterLast('/')}") { c ->
        if (isFolder) c.rmdir(plain(path)) else c.rm(plain(path))
    }

    @Synchronized
    override fun close() {
        channel?.disconnect()
        channel = null
        session?.disconnect()
        session = null
    }

    override fun cut() {
        session?.disconnect()
    }

    companion object {
        /** The short form of a server's identity, as ssh shows it. */
        fun fingerprint(hostKey: String): String =
            "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(hostKey)))
    }
}
