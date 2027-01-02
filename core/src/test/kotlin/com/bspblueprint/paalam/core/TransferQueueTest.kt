package com.bspblueprint.paalam.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.Collections
import kotlin.random.Random

/** Waits until the queue has nothing left to do, and fails the test if that takes too long. */
internal fun TransferQueue.settle(seconds: Int = 60) {
    val until = System.nanoTime() + seconds * 1_000_000_000L
    while (now.isBusy) {
        check(System.nanoTime() < until) { "still busy: $now" }
        Thread.sleep(5)
    }
}

internal fun waitFor(what: String, seconds: Int = 60, test: () -> Boolean) {
    val until = System.nanoTime() + seconds * 1_000_000_000L
    while (!test()) {
        check(System.nanoTime() < until) { "waited too long for: $what" }
        Thread.sleep(2)
    }
}

/** A folder on this computer that plays the part of a server, and loses the line when told to. */
private class PretendServer(val root: File) {
    /** The line breaks after this many more bytes; -1 is never. */
    @Volatile var breakAfter = -1L
    @Volatile var isOff = false
    /** Nothing comes any more, and nothing says so: what a phone sees when its Wi-Fi goes. */
    @Volatile var isSilent = false
    @Volatile var isCut = false
    @Volatile var isSlow = false
    @Volatile var refuses = false
    @Volatile var canSkip = true
    @Volatile var visits = 0
    val sent = Collections.synchronizedList(ArrayList<Pair<String, Long>>())

    fun count(n: Int) {
        if (isSlow) Thread.sleep(3)
        while (isSilent && !isCut) Thread.sleep(5)
        if (isCut) throw IOException("the line was cut")
        if (isOff) throw IOException("the line is dead")
        if (breakAfter >= 0) {
            breakAfter -= n
            if (breakAfter < 0) {
                isOff = true
                throw IOException("the line broke")
            }
        }
    }
}

private class PretendRemote(private val server: PretendServer) : RemoteFiles(FtpSite("x", "pretend", id = "s")) {
    private var open = false
    private fun file(path: String): File {
        if (!open || server.isOff) throw IOException("not connected")
        return File(server.root, path.trim('/'))
    }

    override fun connect() {
        server.visits++
        if (server.refuses) throw Refused("Wrong user name or password")
        if (server.isOff) throw IOException("no answer")
        server.isCut = false
        open = true
    }

    override fun close() { open = false }
    override fun cut() { server.isCut = true }
    override fun home() = "/"
    override fun entries(path: String) = file(path).listFiles()!!.map { Entry(join(path, it.name), it.name, it.isDirectory, it.length(), it.lastModified()) }
    override fun makeFolder(path: String) { if (!file(path).mkdir()) throw IOException("no folder") }
    override fun move(from: String, to: String) { if (!file(from).renameTo(file(to))) throw IOException("no rename") }
    override fun remove(path: String, isFolder: Boolean) { if (!file(path).delete()) throw IOException("no delete") }

    override fun read(path: String, from: Long, use: (InputStream) -> Unit) {
        val f = file(path)
        if (from > 0 && !server.canSkip) throw IOException("can't skip")
        server.sent += path to from
        f.inputStream().use { i ->
            i.skip(from)
            use(object : FilterInputStream(i) {
                override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also { if (it > 0) server.count(it) }
            })
        }
    }

    override fun write(path: String, from: Long, fill: (OutputStream) -> Unit) {
        val f = file(path)
        server.sent += path to from
        check(from == 0L || f.length() == from) { "the part on the server is ${f.length()}, not $from" }
        RandomAccessFile(f, "rw").use { r ->
            r.setLength(from)
            r.seek(from)
            fill(object : FilterOutputStream(java.io.FileOutputStream(r.fd)) {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    server.count(len)
                    out.write(b, off, len)
                }
            })
        }
    }
}

class TransferQueueTest {
    @get:Rule val tmp = TemporaryFolder()
    private val site = FtpSite("NAS", "pretend", id = "s")
    private val arrived = Collections.synchronizedList(ArrayList<String>())
    private val quick = List(20) { 20L }

    private fun nas() = PretendServer(tmp.newFolder("nas"))
    private fun queue(server: PretendServer, waits: List<Long> = quick) =
        TransferQueue({ if (it == "s") PretendRemote(server) else null }, arrived = { _, path -> arrived += File(path).name }, waits = waits)
    private fun entry(f: File, path: String = "/" + f.name) = Entry(path, f.name, f.isDirectory, f.length(), f.lastModified())
    private fun leftovers(dir: File) = dir.walk().filter { it.name.endsWith(TransferQueue.PART) }.toList()

    @Test fun foldersGoBothWaysAndNothingIsWrittenOver() {
        val server = nas()
        File(server.root, "Trip/day 1").mkdirs()
        File(server.root, "Trip/day 1/a.txt").writeText("a")
        File(server.root, "Trip/b.txt").writeText("b")
        val phone = tmp.newFolder("phone")
        File(phone, "b.txt").writeText("mine")
        val q = queue(server)
        q.download(site, listOf(entry(File(server.root, "Trip")), entry(File(server.root, "Trip/b.txt"), "/Trip/b.txt")), phone)
        q.settle()
        assertEquals("a", File(phone, "Trip/day 1/a.txt").readText())
        assertEquals("mine", File(phone, "b.txt").readText())
        assertEquals("b", File(phone, "b (1).txt").readText())
        assertEquals(3, q.now.finished)

        q.upload(site, listOf(File(phone, "Trip"), File(phone, "b.txt"), File(phone, "b.txt")), "/")
        q.settle()
        assertEquals("a", File(server.root, "Trip (1)/day 1/a.txt").readText())
        assertEquals(listOf("mine", "mine"), listOf("b.txt", "b (1).txt").map { File(server.root, it).readText() })
        assertTrue(q.now.items.isEmpty())
        assertTrue(leftovers(tmp.root).isEmpty())
    }

    @Test fun aBrokenLineGoesOnWhereItStopped() {
        val server = nas()
        val bytes = Random(1).nextBytes(3_000_000)
        val film = File(server.root, "film.bin").apply { writeBytes(bytes) }
        val phone = tmp.newFolder("phone")
        val q = queue(server)
        server.breakAfter = 2_000_000
        q.download(site, listOf(entry(film)), phone)
        waitFor("the line to break") { server.isOff }
        waitFor("a word about it") { q.now.running?.error == "No connection. Trying again…" }
        server.breakAfter = -1
        server.isOff = false
        q.settle()
        assertArrayEquals(bytes, File(phone, "film.bin").readBytes())
        val second = server.sent.last().second
        assertTrue("went on from $second", second in 1_500_000L..2_000_000L)

        server.sent.clear()
        server.breakAfter = 1_000_000
        q.upload(site, listOf(File(phone, "film.bin")), "/")
        waitFor("the line to break") { server.isOff }
        server.breakAfter = -1
        server.isOff = false
        q.settle()
        assertArrayEquals(bytes, File(server.root, "film (1).bin").readBytes())
        assertTrue("went on from ${server.sent.last().second}", server.sent.last().second in 800_000L..1_000_000L)
        assertTrue(leftovers(tmp.root).isEmpty())
    }

    @Test fun aServerThatCannotSkipSendsItAllAgain() {
        val server = nas().apply { canSkip = false }
        val bytes = Random(2).nextBytes(1_000_000)
        val film = File(server.root, "film.bin").apply { writeBytes(bytes) }
        val phone = tmp.newFolder("phone")
        val q = queue(server)
        server.breakAfter = 500_000
        q.download(site, listOf(entry(film)), phone)
        waitFor("the line to break") { server.isOff }
        server.breakAfter = -1
        server.isOff = false
        q.settle()
        assertArrayEquals(bytes, File(phone, "film.bin").readBytes())
    }

    @Test fun pausedAndClosedItGoesOnLater() {
        val server = nas().apply { isSlow = true }
        val bytes = Random(3).nextBytes(20_000_000)
        val film = File(server.root, "film.bin").apply { writeBytes(bytes) }
        File(server.root, "next.txt").writeText("n")
        val phone = tmp.newFolder("phone")
        val first = queue(server)
        first.download(site, listOf(entry(film), entry(File(server.root, "next.txt"))), phone)
        waitFor("the first bytes") { (first.now.running?.done ?: 0) > 500_000 }
        first.pause()
        waitFor("it to stop") { first.now.running == null }
        Thread.sleep(100)
        val saved = first.now
        assertTrue(saved.isPaused && saved.items.size == 2)
        assertFalse(File(phone, "film.bin").exists())
        // A new queue stands in for the app being opened again.
        server.isSlow = false
        server.sent.clear()
        val second = queue(server)
        second.restore(saved)
        Thread.sleep(50)
        assertTrue(server.sent.isEmpty())
        second.resume()
        second.settle()
        assertArrayEquals(bytes, File(phone, "film.bin").readBytes())
        assertTrue(server.sent.first().second > 300_000)
        assertEquals("n", File(phone, "next.txt").readText())
    }

    @Test fun anOriginalThatChangedMeanwhileStartsAgain() {
        val server = nas().apply { isSlow = true }
        val film = File(server.root, "film.bin").apply { writeBytes(Random(4).nextBytes(20_000_000)) }
        val phone = tmp.newFolder("phone")
        val q = queue(server)
        q.download(site, listOf(entry(film)), phone)
        waitFor("the first bytes") { (q.now.running?.done ?: 0) > 500_000 }
        q.pause()
        waitFor("it to stop") { q.now.running == null }
        Thread.sleep(100)
        val other = Random(5).nextBytes(20_000_000)
        film.writeBytes(other)
        film.setLastModified(film.lastModified() + 5000)
        server.isSlow = false
        q.resume()
        q.settle()
        assertArrayEquals(other, File(phone, "film.bin").readBytes())
    }

    @Test fun takingOneOutRemovesItsHalfAndTheNextGoesOn() {
        val server = nas().apply { isSlow = true }
        val phone = tmp.newFolder("phone")
        val big = File(phone, "big.bin").apply { writeBytes(Random(6).nextBytes(20_000_000)) }
        val small = File(phone, "small.txt").apply { writeText("s") }
        val q = queue(server)
        q.upload(site, listOf(big, small), "/")
        waitFor("the first bytes") { (q.now.running?.done ?: 0) > 500_000 }
        q.remove(q.now.running!!.id)
        q.settle()
        assertEquals(listOf("small.txt"), server.root.list()!!.toList())
        // Taken out while paused: the half is still cleaned up.
        q.upload(site, listOf(big), "/")
        waitFor("the first bytes") { (q.now.running?.done ?: 0) > 500_000 }
        q.pause()
        waitFor("it to stop") { q.now.running == null }
        q.removeAll()
        waitFor("the half to go") { server.root.list()!!.toList() == listOf("small.txt") }
        assertFalse(q.now.isPaused)
    }

    @Test fun aWrongPasswordIsAskedOnceAndOneBadFileDoesNotHoldUpTheRest() {
        val server = nas().apply { refuses = true }
        val phone = tmp.newFolder("phone")
        val file = File(phone, "a.txt").apply { writeText("a") }
        val q = queue(server)
        q.upload(site, listOf(file), "/")
        q.settle()
        assertEquals(1, server.visits)
        assertEquals("Wrong user name or password", q.now.items.single().error)
        server.refuses = false
        q.retry(q.now.items.single().id)
        q.settle()
        assertEquals("a", File(server.root, "a.txt").readText())

        q.upload(site, listOf(File(phone, "gone.txt"), file), "/")
        q.download(FtpSite("old", "x", id = "removed"), listOf(Entry("/x", "x", false)), phone)
        q.settle()
        assertEquals(listOf("gone.txt", "x"), q.now.items.map { it.name })
        assertEquals("a", File(server.root, "a (1).txt").readText())
    }

    @Test fun withoutANetworkItGivesUpAndIsWokenLater() {
        val server = nas().apply { isOff = true }
        File(server.root, "a.txt").writeText("a")
        val phone = tmp.newFolder("phone")
        val q = queue(server, listOf(5L, 5L))
        q.download(site, listOf(entry(File(server.root, "a.txt"))), phone)
        q.settle()
        assertTrue(q.now.items.single().isLost)
        server.isOff = false
        q.wake()
        q.settle()
        assertEquals("a", File(phone, "a.txt").readText())
        // A network that comes back ends a long wait at once.
        server.isOff = true
        val patient = queue(server, listOf(60_000L))
        patient.download(site, listOf(entry(File(server.root, "a.txt"))), phone)
        waitFor("it to wait") { patient.now.running?.error != null }
        server.isOff = false
        patient.wake()
        patient.settle(10)
        assertEquals("a", File(phone, "a (1).txt").readText())
    }

    @Test fun aDeadLineIsCutWhenThePhoneMovesToAnotherNetwork() {
        val server = nas().apply { isSlow = true }
        val bytes = Random(8).nextBytes(5_000_000)
        val film = File(server.root, "film.bin").apply { writeBytes(bytes) }
        val phone = tmp.newFolder("phone")
        val q = queue(server)
        q.download(site, listOf(entry(film)), phone)
        waitFor("the first bytes") { (q.now.running?.done ?: 0) > 500_000 }
        server.isSilent = true
        Thread.sleep(100)
        server.isSilent = false
        server.isCut = false
        server.isSilent = true
        q.networkChanged()
        server.isSilent = false
        q.settle(10)
        assertArrayEquals(bytes, File(phone, "film.bin").readBytes())
        assertEquals(2, server.visits)
    }

    @Test fun namesFromTheServerCannotLeaveTheFolder() {
        val server = nas()
        File(server.root, "evil").writeText("e")
        val phone = tmp.newFolder("phone")
        val q = queue(server)
        q.download(site, listOf(Entry("/evil", "../evil", false, 1)), phone)
        q.settle()
        assertEquals(1, q.now.failed)
        assertFalse(File(tmp.root, "evil").exists())
    }
}
