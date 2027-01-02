package com.bspblueprint.paalam.core

import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

enum class TransferState {
    WAITING, RUNNING,
    /** It can't go on by itself: [Transfer.error] says why. */
    FAILED,
}

/** One file or folder on its way to or from a server. */
data class Transfer(
    val id: Long,
    val siteId: String,
    val siteName: String,
    val isDownload: Boolean,
    val name: String,
    val isFolder: Boolean,
    /** Download: the file on the server. Upload: the folder there to put it in. */
    val remote: String,
    /** Download: the folder on the phone to put it in. Upload: the file on the phone. */
    val local: String,
    /** Size and date of the original when it was begun. If they differ later, it is another file, and starts again. */
    val size: Long = 0,
    val modified: Long = 0,
    /** The free name it was given once it began, or empty. The half-made file is named after it. */
    val target: String = "",
    val done: Long = 0,
    val state: TransferState = TransferState.WAITING,
    val error: String? = null,
    /** The connection was lost, so it is worth trying again when there is a network. */
    val isLost: Boolean = false,
    val depth: Int = 0,
)

/** What the screen and the notification show. */
data class Transfers(
    val items: List<Transfer> = emptyList(),
    val isPaused: Boolean = false,
    /** Files that arrived since the queue was last empty. */
    val finished: Int = 0,
) {
    val running: Transfer? get() = items.firstOrNull { it.state == TransferState.RUNNING }
    val failed: Int get() = items.count { it.state == TransferState.FAILED }
    /** True while there is work to do now. */
    val isBusy: Boolean get() = !isPaused && items.any { it.state != TransferState.FAILED }
}

/**
 * Downloads and uploads one file after another, over its own connection, so browsing goes on meanwhile.
 *
 * A file is first written under a name that ends in [PART], and gets its real name when all of it has arrived.
 * If the line drops, the app closes or the person pauses, it goes on from the bytes that are already there.
 * Nothing is ever written over: a clash gets a new name.
 */
class TransferQueue(
    /** Gives a connection, not yet opened, to a saved server; null when it was removed. */
    private val serverFor: (siteId: String) -> RemoteFiles?,
    /** Called with every change, from any thread, one call at a time. */
    private val changed: (Transfers) -> Unit = {},
    /** Called with each file that arrived: on the phone for a download, its path on the server for an upload. */
    private val arrived: (Transfer, path: String) -> Unit = { _, _ -> },
    /** How long to wait before each new try, in milliseconds. After the last one the file is marked as failed. */
    private val waits: List<Long> = listOf(2_000L, 5_000L, 10_000L, 20_000L, 30_000L) + List(8) { 60_000L },
) {
    private val lock = Object()
    private var items: List<Transfer> = emptyList()
    private var paused = false
    private var finished = 0
    private var lastId = 0L
    private var worker: Thread? = null
    private var progress: Progress? = null
    private var current: Long? = null
    private val dropped = ArrayList<Transfer>()
    /** Set to end a wait early: something changed that makes another try worthwhile. */
    private var nudged = false

    // These belong to the worker alone.
    @Volatile private var server: RemoteFiles? = null
    private var serverId: String? = null
    private val names = HashMap<String, Names>()

    private class Names(val taken: MutableSet<String>, val at: Long)

    val now: Transfers get() = synchronized(lock) { Transfers(items, paused, finished) }

    private fun tell() = synchronized(lock) { changed(Transfers(items, paused, finished)) }

    /** Puts back what was waiting when the app was closed. */
    fun restore(saved: Transfers) = synchronized(lock) {
        items = saved.items.map { if (it.state == TransferState.RUNNING) it.copy(state = TransferState.WAITING) else it } + items
        lastId = maxOf(lastId, items.maxOfOrNull { it.id } ?: 0)
        paused = saved.isPaused
        finished = saved.finished
        tell()
    }

    fun download(site: FtpSite, entries: List<Entry>, into: File) = add(
        entries.map { Transfer(0, site.id, site.label, true, it.name, it.isFolder, it.path, into.path, it.size, it.modified) },
    )

    fun upload(site: FtpSite, files: List<File>, remoteDir: String) = add(files.map { outgoing(it, site.id, site.label, remoteDir, 0) })

    private fun outgoing(f: File, siteId: String, siteName: String, dir: String, depth: Int) =
        Transfer(0, siteId, siteName, false, f.name, f.isDirectory, dir, f.path, if (f.isDirectory) 0 else f.length(), f.lastModified(), depth = depth)

    private fun add(new: List<Transfer>) = synchronized(lock) {
        if (items.isEmpty()) finished = 0
        items = items + new.map { it.copy(id = ++lastId) }
        tell()
        go()
    }

    /** Starts the worker when there is something to do. Called with the lock held. */
    private fun go() {
        nudged = true
        lock.notifyAll()
        if (worker == null && (dropped.isNotEmpty() || Transfers(items, paused).isBusy)) {
            worker = thread(name = "transfers", isDaemon = true) { work() }
        }
    }

    fun pause() = synchronized(lock) {
        paused = true
        progress?.cancelled = true
        items = items.map { if (it.state == TransferState.RUNNING) it.copy(state = TransferState.WAITING, error = null) else it }
        lock.notifyAll()
        tell()
    }

    fun resume() = synchronized(lock) {
        paused = false
        tell()
        go()
    }

    /** There is a network again, or the app was opened: whatever failed for want of one is tried again. */
    fun wake() = synchronized(lock) {
        items = items.map { if (it.state == TransferState.FAILED && it.isLost) it.copy(state = TransferState.WAITING, error = null, isLost = false) else it }
        tell()
        go()
    }

    /** The phone moved to another network. The old line is dead, though it may take a minute to show, so it is cut. */
    fun networkChanged() {
        server?.cut()
        wake()
    }

    fun retry(id: Long) = synchronized(lock) {
        items = items.map { if (it.id == id && it.state == TransferState.FAILED) it.copy(state = TransferState.WAITING, error = null, isLost = false) else it }
        tell()
        go()
    }

    /** Takes one out, with the half-made file it left behind. */
    fun remove(id: Long) = take { it.id == id }

    fun removeAll() = take { true }

    private fun take(which: (Transfer) -> Boolean) = synchronized(lock) {
        val (out, left) = items.partition(which)
        items = left
        dropped += out.filter { it.target.isNotEmpty() && !it.isFolder }
        if (out.any { it.id == current }) progress?.cancelled = true
        if (items.isEmpty()) paused = false
        tell()
        go()
    }

    private fun update(t: Transfer) = synchronized(lock) {
        items = items.map { if (it.id == t.id) t else it }
        tell()
    }

    private fun isIn(id: Long) = synchronized(lock) { items.any { it.id == id } }

    private fun work() {
        try {
            while (true) {
                tidy()
                val next = synchronized(lock) {
                    val t = if (paused) null else items.firstOrNull { it.state == TransferState.WAITING }
                    if (t == null) {
                        // Hang up first: once this worker is off the books, a new one may be dialling.
                        if (dropped.isNotEmpty() || server != null) return@synchronized null
                        worker = null
                        return
                    }
                    current = t.id
                    val running = t.copy(state = TransferState.RUNNING, error = null, isLost = false)
                    update(running)
                    running
                }
                if (next == null) {
                    tidy()
                    hangUp()
                    continue
                }
                carry(next)
                synchronized(lock) { current = null }
            }
        } finally {
            // Only after something unforeseen; otherwise the worker has already left.
            synchronized(lock) { if (worker === Thread.currentThread()) worker = null }
        }
    }

    /** Removes what taken-out transfers left half done. What can't be reached is left: it is only a file ending in [PART]. */
    private fun tidy() {
        while (true) {
            val t = synchronized(lock) { dropped.removeFirstOrNull() } ?: return
            runCatching { if (t.isDownload) partOnPhone(t).delete() else connection(t.siteId).discard(partOnServer(t)) }.onFailure { hangUp() }
        }
    }

    /** Brings one file over, trying again for as long as that makes sense. */
    private fun carry(first: Transfer) {
        var t = first
        var tries = 0
        var fromStart = false
        while (true) {
            val before = t.done
            var resumed = false
            val p = Progress { done, _, _ -> synchronized(lock) { if (current == t.id && !paused && isIn(t.id)) update(t.copy(done = done)) } }
            synchronized(lock) {
                if (paused || !isIn(t.id)) return
                progress = p
                nudged = false
            }
            val problem = try {
                val done = one(t, p, fromStart, {
                    t = it
                    update(it)
                    // Taken out just now, before it had a half-made file to clean up.
                    if (!isIn(it.id)) throw Cancelled()
                }, { resumed = true })
                synchronized(lock) {
                    items = items.flatMap { if (it.id == t.id) done else listOf(it) }
                    if (!t.isFolder) finished++
                    if (items.isEmpty()) paused = false
                    tell()
                }
                return
            } catch (e: Cancelled) {
                hangUp()
                synchronized(lock) { if (isIn(t.id)) update(t.copy(done = if (p.done > 0) p.done else t.done, state = TransferState.WAITING, error = null)) }
                return
            } catch (e: IOException) {
                e
            } catch (e: RuntimeException) {
                IOException(e.message ?: "Something went wrong", e)
            } finally {
                synchronized(lock) { progress = null }
            }
            hangUp()
            if (p.done > 0) t = t.copy(done = p.done)
            if (t.done > before) tries = 0
            // Is it the line, or this one file?
            val lineProblem = if (problem is Refused || problem is Final) null else runCatching { connection(t.siteId) }.exceptionOrNull()
            val final = problem is Refused || problem is Final || lineProblem is Refused || lineProblem is Final ||
                (lineProblem == null && tries >= 2) || tries >= waits.size
            if (final) {
                update(t.copy(state = TransferState.FAILED, error = (lineProblem ?: problem).message, isLost = lineProblem is IOException && lineProblem !is Refused && lineProblem !is Final))
                return
            }
            // A server that can't go on from the middle gets asked for all of it.
            if (lineProblem == null && resumed && t.done <= before) fromStart = true
            synchronized(lock) {
                if (paused || !isIn(t.id)) return
                update(t.copy(error = if (lineProblem != null) "No connection. Trying again…" else "Trying again…"))
                val until = System.nanoTime() + waits[tries] * 1_000_000
                while (!nudged && !paused && isIn(t.id)) {
                    val left = (until - System.nanoTime()) / 1_000_000
                    if (left <= 0) break
                    lock.wait(left)
                }
                t = t.copy(error = null)
            }
            tries++
        }
    }

    /** Trying again won't help. */
    private class Final(message: String) : IOException(message)

    /** Returns what takes the transfer's place in the queue: nothing for a file, and for a folder what is in it. */
    private fun one(t: Transfer, p: Progress, fromStart: Boolean, begun: (Transfer) -> Unit, resumed: () -> Unit): List<Transfer> = when {
        t.isFolder && t.depth > 32 -> throw Final("Folders are nested too deeply")
        t.isDownload && t.isFolder -> downloadFolder(t)
        t.isDownload -> downloadFile(t, p, fromStart, begun, resumed)
        t.isFolder -> uploadFolder(t)
        else -> uploadFile(t, p, fromStart, begun, resumed)
    }

    private fun numbered(list: List<Transfer>) = synchronized(lock) { list.map { it.copy(id = ++lastId) } }

    private fun downloadFolder(t: Transfer): List<Transfer> {
        val from = connection(t.siteId)
        // Inside a folder, a link could lead back up and go round for ever.
        if (t.depth > 0 && from.leadsElsewhere(t.remote)) return emptyList()
        val inside = from.list(t.remote)
        val into = File(t.local).apply { mkdirs() }
        // The name comes from the other computer, so it must never be able to point outside the chosen folder.
        val name = RemoteFiles.safeName(t.name) ?: throw Final("This name can't be used on the phone")
        val folder = FileOps.freeName(into, name, isFolder = true)
        if (!folder.mkdir()) throw Final("Couldn't create ${folder.name}")
        return numbered(inside.map { Transfer(0, t.siteId, t.siteName, true, it.name, it.isFolder, it.path, folder.path, it.size, it.modified, depth = t.depth + 1) })
    }

    private fun downloadFile(first: Transfer, p: Progress, fromStart: Boolean, begun: (Transfer) -> Unit, resumed: () -> Unit): List<Transfer> {
        var t = first
        val into = File(t.local).apply { mkdirs() }
        val from = connection(t.siteId)
        var have = 0L
        if (t.target.isEmpty()) {
            val name = RemoteFiles.safeName(t.name) ?: throw Final("This name can't be used on the phone")
            t = t.copy(target = freeOnPhone(into, name))
            begun(t)
        } else {
            val original = from.about(t.remote) ?: throw Final("It isn't on the server any more")
            val part = partOnPhone(t)
            val same = original.size == t.size && original.modified == t.modified
            // The last bytes before the phone was switched off may never have reached the storage, so they are fetched again.
            if (same && !fromStart) have = (minOf(part.length(), t.size) - STEP_BACK).coerceAtLeast(0)
            t = t.copy(size = original.size, modified = original.modified)
            begun(t)
        }
        val part = partOnPhone(t)
        val room = into.usableSpace
        if (room > 0 && t.size - have > room) throw Final("Not enough space: ${formatSize(t.size - have)} needed")
        if (have > 0) resumed()
        p.done = have
        from.fetch(t.remote, part, have, p)
        if (part.length() < t.size) throw IOException("The file didn't arrive whole")
        val file = FileOps.freeName(into, t.target)
        if (!part.renameTo(file)) throw Final("Couldn't save ${file.name}")
        arrived(t, file.path)
        return emptyList()
    }

    private fun uploadFolder(t: Transfer): List<Transfer> {
        val folder = File(t.local)
        val inside = folder.listFiles() ?: throw Final("It isn't on the phone any more")
        val to = connection(t.siteId)
        val path = RemoteFiles.join(t.remote, freeOnServer(to, t.remote, t.name, isFolder = true))
        to.newFolder(path)
        return numbered(inside.sortedBy { it.name }.map { outgoing(it, t.siteId, t.siteName, path, t.depth + 1) })
    }

    private fun uploadFile(first: Transfer, p: Progress, fromStart: Boolean, begun: (Transfer) -> Unit, resumed: () -> Unit): List<Transfer> {
        var t = first
        val file = File(t.local)
        if (!file.isFile) throw Final("It isn't on the phone any more")
        val to = connection(t.siteId)
        var have = 0L
        if (t.target.isEmpty()) {
            t = t.copy(target = freeOnServer(to, t.remote, t.name, isFolder = false), size = file.length(), modified = file.lastModified())
            begun(t)
        } else {
            val there = to.about(partOnServer(t))?.size
            val same = file.length() == t.size && file.lastModified() == t.modified
            if (there != null && same && !fromStart && there <= t.size) have = there
            if (there != null && have == 0L) to.discard(partOnServer(t))
            t = t.copy(size = file.length(), modified = file.lastModified())
            begun(t)
        }
        if (have > 0) resumed()
        p.done = have
        if (have == 0L || have < t.size) to.send(file, partOnServer(t), have, p)
        if (have > 0 && to.about(partOnServer(t))?.size != t.size) {
            // Should a server count wrongly, start again rather than keep a broken file.
            to.discard(partOnServer(t))
            throw IOException("The file didn't arrive whole")
        }
        // Some servers write over an existing file when renaming, so look again if the last look was a while ago.
        val known = names[t.remote]
        val name = if (known != null && System.nanoTime() - known.at < FRESH) t.target else {
            names.remove(t.remote)
            freeOnServer(to, t.remote, t.target, isFolder = false, self = true)
        }
        val path = RemoteFiles.join(t.remote, name)
        to.finish(partOnServer(t), path)
        arrived(t, path)
        return emptyList()
    }

    private fun partOnPhone(t: Transfer) = File(t.local, "." + t.target + PART)

    private fun partOnServer(t: Transfer) = RemoteFiles.join(t.remote, t.target + PART)

    /** A name that neither a file nor a half-made one has. */
    private fun freeOnPhone(dir: File, name: String) = free(name, false) { File(dir, it).exists() || File(dir, ".$it$PART").exists() }

    private fun freeOnServer(to: RemoteFiles, dir: String, name: String, isFolder: Boolean, self: Boolean = false): String {
        val taken = names.getOrPut(dir) { Names(to.list(dir).map { it.name.lowercase() }.toMutableSet(), System.nanoTime()) }.taken
        return free(name, isFolder) { it.lowercase() in taken || (!self && (it + PART).lowercase() in taken) }.also { taken += it.lowercase() }
    }

    private fun free(name: String, isFolder: Boolean, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        val dot = if (isFolder) -1 else name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        return generateSequence(1) { it + 1 }.map { "$stem ($it)$ext" }.first { !taken(it) }
    }

    private fun connection(siteId: String): RemoteFiles {
        server?.takeIf { serverId == siteId }?.let { return it }
        hangUp()
        val new = serverFor(siteId) ?: throw Final("This server is no longer saved in Paalam")
        new.connect()
        server = new
        serverId = siteId
        return new
    }

    private fun hangUp() {
        runCatching { server?.close() }
        server = null
        serverId = null
        names.clear()
    }

    companion object {
        const val PART = ".paalam-part"
        private const val STEP_BACK = 64 * 1024L
        private const val FRESH = 10_000_000_000L
    }
}
