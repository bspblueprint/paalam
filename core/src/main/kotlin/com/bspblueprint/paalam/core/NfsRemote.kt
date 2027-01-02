package com.bspblueprint.paalam.core

import com.emc.ecs.nfsclient.nfs.NfsCreateMode
import com.emc.ecs.nfsclient.nfs.NfsDirectoryPlusEntry
import com.emc.ecs.nfsclient.nfs.NfsException
import com.emc.ecs.nfsclient.nfs.NfsSetAttributes
import com.emc.ecs.nfsclient.nfs.NfsType
import com.emc.ecs.nfsclient.nfs.NfsWriteRequest
import com.emc.ecs.nfsclient.nfs.io.Nfs3File
import com.emc.ecs.nfsclient.nfs.io.NfsFileInputStream
import com.emc.ecs.nfsclient.nfs.io.NfsFileOutputStream
import com.emc.ecs.nfsclient.nfs.nfs3.Nfs3
import com.emc.ecs.nfsclient.rpc.CredentialUnix
import com.emc.ecs.nfsclient.rpc.RpcException
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Files on an NFS server (version 3). NFS has no passwords: the server goes by the phone's address and a user number.
 * Apps can't use the low port numbers that servers ask for by default, so the export needs the "insecure" option.
 */
class NfsRemote(site: FtpSite) : RemoteFiles(site) {
    private var nfs: Nfs3? = null

    @Synchronized
    override fun connect() {
        val ids = site.user.split(':').map { it.trim().toIntOrNull() }
        val uid = ids.getOrNull(0) ?: 1000
        val who = CredentialUnix(uid, ids.getOrNull(1) ?: uid, null)
        ask("Can't open ${exported()} on ${site.host}") {
            nfs = Nfs3(site.host.trim(), exported(), who, 2)
            entries("/")
        }
    }

    private fun exported() = "/" + site.folder.trim('/')

    private fun file(path: String) = Nfs3File(nfs ?: throw IOException("The connection was lost"), "/" + path.trim('/'))

    private fun <T> ask(what: String, work: () -> T): T {
        try {
            return work()
        } catch (e: Cancelled) {
            throw e
        } catch (e: FileNotFoundException) {
            throw IOException("$what: it isn't there", e)
        } catch (e: NfsException) {
            throw IOException("$what: the server said ${e.status}", e)
        } catch (e: RpcException) {
            throw IOException("$what (${e.message?.take(120)})", e)
        } catch (e: IllegalArgumentException) {
            // This is how the library says that the server gives no right to write.
            throw IOException("$what: the server doesn't allow it", e)
        }
    }

    override fun home() = "/"

    override fun entries(path: String): List<Entry> = ask("Can't open this folder") {
        val dir = file(path)
        val found = ArrayList<NfsDirectoryPlusEntry>()
        var cookie = 0L
        var verifier = 0L
        while (true) {
            val answer = dir.readdirplus(cookie, verifier, 8 * 1024, 32 * 1024, found)
            if (answer.isEof || answer.cookie == cookie) break
            cookie = answer.cookie
            verifier = answer.cookieverf
        }
        found.filter { it.fileName != "." && it.fileName != ".." }.map { e ->
            val full = join(path, e.fileName)
            var about = e.attributes?.takeIf { it.isLoaded }
            // A server may leave these out, and a link says nothing about what it leads to.
            if (about == null || about.type == NfsType.NFS_LNK) about = runCatching { file(full).followLinks().attributes }.getOrNull() ?: about
            val folder = about?.type == NfsType.NFS_DIR
            Entry(full, e.fileName, folder, if (folder) 0 else about?.size ?: 0, about?.mtime?.timeInMillis ?: 0)
        }
    }

    override fun read(path: String, from: Long, use: (InputStream) -> Unit) = ask("Couldn't download ${path.substringAfterLast('/')}") {
        NfsFileInputStream(file(path), from, BLOCK).use(use)
    }

    override fun write(path: String, from: Long, fill: (OutputStream) -> Unit) = ask("Couldn't upload ${path.substringAfterLast('/')}") {
        val f = file(path)
        // Made here rather than by the library, which would keep everyone else on the NAS from reading it.
        if (from == 0L) f.create(NfsCreateMode.GUARDED, NfsSetAttributes().apply { setMode(420L) /* rw-r--r-- */ }, null)
        val out = NfsFileOutputStream(f, from, NfsWriteRequest.DATA_SYNC)
        try {
            fill(out)
            // close() hides a failure to write the last part, so that is done first.
            out.flush()
        } finally {
            out.close()
        }
    }

    override fun makeFolder(path: String) = ask("Couldn't create the folder") {
        file(path).mkdir(NfsSetAttributes().apply { setMode(493L) /* rwxr-xr-x */ })
        Unit
    }

    override fun move(from: String, to: String) = ask("Couldn't rename it") {
        if (!file(from).renameTo(file(to))) throw IOException("Couldn't rename it")
    }

    override fun isLink(path: String) = ask("Can't read this") { file(path).attributes.type == NfsType.NFS_LNK }

    override fun remove(path: String, isFolder: Boolean) = ask("Couldn't delete ${path.substringAfterLast('/')}") { file(path).delete() }

    @Synchronized
    override fun close() {
        // NFS itself keeps no session. The library closes the line when it is unused.
        nfs = null
    }

    private companion object {
        const val BLOCK = 256 * 1024
    }
}
