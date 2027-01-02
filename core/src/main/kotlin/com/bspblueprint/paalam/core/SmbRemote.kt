package com.bspblueprint.paalam.core

import jcifs.CIFSContext
import jcifs.CIFSException
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbAuthException
import jcifs.smb.SmbException
import jcifs.smb.SmbFile
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties

/**
 * Files shared by Windows, Samba or a NAS. The first folder of a path is the share; "/" lists the shares.
 * Uses SMB 2 and 3 only: version 1 is unsafe, and current systems have it switched off.
 */
class SmbRemote(site: FtpSite) : RemoteFiles(site) {
    private var context: CIFSContext? = null

    @Synchronized
    override fun connect() {
        close()
        val guest = site.user.isBlank()
        val settings = Properties().apply {
            put("jcifs.smb.client.minVersion", "SMB202")
            put("jcifs.smb.client.maxVersion", "SMB311")
            put("jcifs.resolveOrder", "DNS")
            put("jcifs.smb.client.connTimeout", "10000")
            put("jcifs.smb.client.responseTimeout", "30000")
            put("jcifs.smb.client.soTimeout", "35000")
            // The size and date that came with a list stay good while the list is being read.
            put("jcifs.smb.client.attrExpirationPeriod", "30000")
            put("jcifs.smb.client.dfs.disabled", "true")
            // A guest has no password to sign messages with.
            if (guest) put("jcifs.smb.client.ipcSigningEnforced", "false")
        }
        val base = BaseContext(PropertyConfiguration(settings))
        val domain = site.user.substringBefore('\\', "")
        val c = if (guest) base.withGuestCrendentials() else base.withCredentials(NtlmPasswordAuthenticator(domain, site.user.substringAfter('\\'), site.password))
        context = c
        try {
            // Reading the first folder proves that the address, the name and the password are right.
            entries(home())
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    private fun file(path: String, folder: Boolean = false): SmbFile {
        val c = context ?: throw IOException("The connection was lost")
        val port = if (site.port == SiteKind.SMB.port) "" else ":${site.port}"
        return SmbFile("smb://${site.host.trim()}$port/" + path.trim('/') + if (folder && path.trim('/').isNotEmpty()) "/" else "", c)
    }

    private fun <T> ask(what: String, work: () -> T): T {
        try {
            return work()
        } catch (e: Cancelled) {
            throw e
        } catch (e: SmbAuthException) {
            throw Refused(if (site.user.isBlank()) "This server doesn't let guests in. Add a user name and password." else "Wrong user name or password, or no right to do this", e)
        } catch (e: SmbException) {
            throw IOException("$what (${e.message?.lineSequence()?.first()?.take(120)})", e)
        } catch (e: CIFSException) {
            throw IOException("No file sharing answered at ${site.host} (${(e.cause ?: e).message?.lineSequence()?.first()?.take(120)})", e)
        }
    }

    override fun home(): String = "/" + site.folder.trim('/')

    override fun entries(path: String): List<Entry> = ask("Can't open this folder") {
        val top = path.trim('/').isEmpty()
        file(path, folder = true).use { dir ->
            dir.listFiles().mapNotNull { f ->
                f.use {
                    val name = it.name.trimEnd('/')
                    // Shares that end in $ are hidden ones for the system. Printers are shares too, and no folders.
                    if (top && (name.endsWith("$") || it.type != SmbFile.TYPE_SHARE)) return@mapNotNull null
                    val folder = top || it.isDirectory
                    Entry(join(path, name), name, folder, if (folder) 0 else it.length(), if (top) 0 else it.lastModified())
                }
            }
        }
    }

    override fun read(path: String, from: Long, use: (InputStream) -> Unit) = ask("Couldn't download ${path.substringAfterLast('/')}") {
        file(path).use { f ->
            f.openInputStream().use { input ->
                // Only moves the place to read from; nothing is fetched.
                input.skip(from)
                use(input)
            }
        }
    }

    override fun write(path: String, from: Long, fill: (OutputStream) -> Unit) = ask("Couldn't upload ${path.substringAfterLast('/')}") {
        file(path).use { f -> f.openOutputStream(from > 0).use(fill) }
    }

    override fun makeFolder(path: String) = ask("Couldn't create the folder") { file(path, folder = true).use { it.mkdir() } }

    override fun move(from: String, to: String) = ask("Couldn't rename it") { file(from).use { a -> file(to).use { b -> a.renameTo(b) } } }

    override fun remove(path: String, isFolder: Boolean) = ask("Couldn't delete ${path.substringAfterLast('/')}") { file(path, isFolder).use { it.delete() } }

    @Synchronized
    override fun close() {
        context?.let { runCatching { it.close() } }
        context = null
    }
}
