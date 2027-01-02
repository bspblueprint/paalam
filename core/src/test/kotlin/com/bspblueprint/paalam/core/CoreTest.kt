package com.bspblueprint.paalam.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

private val LOOP = LanAddress(InetAddress.getByName("127.0.0.1") as Inet4Address, 8, "lo")

private fun freePort() = ServerSocket(0).use { it.localPort }

class FileOpsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(path: String, text: String = path): File =
        File(tmp.root, path).also { it.parentFile.mkdirs(); it.writeText(text) }

    @Test fun sortsNumbersByValueAndFoldersFirst() {
        file("ep10.mp4"); file("ep2.mp4"); tmp.newFolder("zeta"); file(".hidden")
        assertEquals(listOf("zeta", "ep2.mp4", "ep10.mp4"), FileOps.list(tmp.root).map { it.name })
        assertEquals(4, FileOps.list(tmp.root, showHidden = true).size)
    }

    @Test fun numbersWithZerosInFrontSortByValue() {
        val names = listOf("IMG_0009", "IMG_10", "IMG_010b", "IMG_11", "IMG_000", "IMG_")
        assertEquals(listOf("IMG_", "IMG_000", "IMG_0009", "IMG_10", "IMG_010b", "IMG_11"), names.sortedWith { a, b -> naturalCompare(a, b) })
    }

    @Test fun aListKnowsSizeDateAndFolders() {
        val f = file("a/x.txt", "12345")
        f.setLastModified(1_700_000_000_000)
        File(tmp.root, "a/sub").mkdir()
        val (sub, x) = FileOps.list(File(tmp.root, "a"))
        assertTrue(sub.isFolder && sub.children == 0)
        assertEquals(listOf(5L, 1_700_000_000_000L), listOf(x.size, x.modified))
        assertFalse(x.isFolder)
    }

    @Test fun copyNeverOverwrites() {
        val a = file("a/note.txt", "new")
        file("b/note.txt", "old")
        val out = FileOps.copy(listOf(a), File(tmp.root, "b"))
        assertEquals("note (1).txt", out.single().name)
        assertEquals("old", File(tmp.root, "b/note.txt").readText())
        assertEquals("new", out.single().readText())
    }

    @Test fun folderCannotGoInsideItself() {
        file("a/x/note.txt")
        assertThrows(IOException::class.java) { FileOps.copy(listOf(File(tmp.root, "a")), File(tmp.root, "a/x")) }
        assertThrows(IOException::class.java) { FileOps.move(listOf(File(tmp.root, "a")), File(tmp.root, "a")) }
    }

    @Test fun moveRenameDelete() {
        val a = file("a/note.txt", "hi")
        val b = tmp.newFolder("b")
        val moved = FileOps.move(listOf(a), b).single()
        assertFalse(a.exists())
        val renamed = FileOps.rename(moved, "other.txt")
        assertEquals("hi", renamed.readText())
        assertThrows(IllegalArgumentException::class.java) { FileOps.rename(renamed, "../x") }
        FileOps.delete(listOf(b))
        assertFalse(b.exists())
    }

    @Test fun deletingALinkKeepsItsTarget() {
        val keep = file("keep/precious.txt")
        val dir = tmp.newFolder("dir")
        java.nio.file.Files.createSymbolicLink(File(dir, "link").toPath(), File(tmp.root, "keep").toPath())
        FileOps.delete(listOf(dir))
        assertTrue(keep.exists())
        assertFalse(dir.exists())
    }

    @Test fun cancelLeavesNoHalfFile() {
        val a = file("big.bin", "x".repeat(1_000_000))
        val into = tmp.newFolder("to")
        val p = Progress()
        p.cancelled = true
        assertThrows(Cancelled::class.java) { FileOps.copy(listOf(a), into, p) }
        assertEquals(0, into.list()!!.size)
    }

    @Test fun zipAndUnzip() {
        file("src/one.txt", "1"); file("src/deep/two.txt", "2")
        val z = FileOps.zip(listOf(File(tmp.root, "src")), tmp.root, "src.zip")
        val out = FileOps.unzip(z, tmp.newFolder("out"))
        assertEquals("2", File(out, "src/deep/two.txt").readText())
    }

    @Test fun unsafeZipIsRefused() {
        val z = File(tmp.root, "bad.zip")
        ZipOutputStream(z.outputStream()).use { it.putNextEntry(ZipEntry("../../escape.txt")); it.write(1); it.closeEntry() }
        val into = tmp.newFolder("into")
        assertThrows(IOException::class.java) { FileOps.unzip(z, into) }
        assertFalse(File(tmp.root, "escape.txt").exists())
        assertEquals(0, into.list()!!.size)
    }

    @Test fun search() {
        file("a/b/Holiday.mp4"); file("a/notes.txt")
        assertEquals(listOf("Holiday.mp4"), FileOps.search(tmp.root, "holi").map { it.name })
    }
}

class FtpTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun share(root: File, readOnly: Boolean, port: Int) =
        FtpShare(LOOP, root, "paalam", "secret123", readOnly, port).also { it.start() }

    private fun remoteAgain(port: Int) = FtpRemote(FtpSite("x", "127.0.0.1", port, "paalam", "secret123"))

    @Test fun roundTrip() {
        val phone = tmp.newFolder("phone")
        val pc = tmp.newFolder("pc")
        val bytes = Random(1).nextBytes(3_000_000)
        File(phone, "clip.mp4").writeBytes(bytes)
        File(phone, "Docs").mkdir(); File(phone, "Docs/a.txt").writeText("a")
        val port = freePort()
        val server = share(phone, readOnly = false, port = port)
        val remote = FtpRemote(FtpSite("x", "127.0.0.1", port, "paalam", "secret123"))
        val queue = TransferQueue({ remoteAgain(port) })
        val site = FtpSite("x", "127.0.0.1", id = "s")
        try {
            remote.connect()
            val list = remote.list("/")
            assertEquals(listOf("Docs", "clip.mp4"), list.map { it.name })
            queue.download(site, list, pc); queue.settle()
            assertArrayEquals(bytes, File(pc, "clip.mp4").readBytes())
            assertEquals("a", File(pc, "Docs/a.txt").readText())
            queue.download(site, listOf(list.last()), pc); queue.settle()
            assertTrue(File(pc, "clip (1).mp4").exists())
            queue.upload(site, listOf(File(pc, "clip.mp4")), "/"); queue.settle()
            assertArrayEquals(bytes, File(phone, "clip (1).mp4").readBytes())
            remote.mkdir("/", "New")
            queue.upload(site, listOf(File(pc, "Docs")), "/New"); queue.settle()
            assertEquals("a", File(phone, "New/Docs/a.txt").readText())
            val made = remote.list("/").first { it.name == "New" }
            remote.rename(made, "Renamed")
            remote.delete(listOf(remote.list("/").first { it.name == "Renamed" }))
            assertFalse(File(phone, "Renamed").exists())
            assertTrue(File(phone, "clip.mp4").exists())
        } finally {
            remote.close()
            server.stop()
        }
    }

    @Test fun wrongPasswordAndAnonymousAreRefused() {
        val port = freePort()
        val server = share(tmp.newFolder("p"), readOnly = false, port = port)
        try {
            assertThrows(IOException::class.java) { FtpRemote(FtpSite("x", "127.0.0.1", port, "paalam", "nope")).connect() }
            assertThrows(IOException::class.java) { FtpRemote(FtpSite("x", "127.0.0.1", port)).connect() }
        } finally {
            server.stop()
        }
    }

    @Test fun readOnlyBlocksChanges() {
        val phone = tmp.newFolder("p")
        File(phone, "keep.txt").writeText("k")
        val port = freePort()
        val server = share(phone, readOnly = true, port = port)
        val remote = FtpRemote(FtpSite("x", "127.0.0.1", port, "paalam", "secret123"))
        try {
            remote.connect()
            assertThrows(IOException::class.java) { remote.delete(remote.list("/")) }
            assertThrows(IOException::class.java) { remote.mkdir("/", "n") }
            val queue = TransferQueue({ remoteAgain(port) }, waits = listOf(1L))
            queue.upload(FtpSite("x", "127.0.0.1", id = "s"), listOf(File(phone, "keep.txt")), "/")
            queue.settle()
            assertEquals(1, queue.now.failed)
            assertEquals(listOf("keep.txt"), phone.list()!!.toList())
        } finally {
            remote.close()
            server.stop()
        }
    }

    @Test fun nothingOutsideTheChosenFolderCanBeReached() {
        val phone = tmp.newFolder("p")
        File(phone, "private.txt").writeText("p")
        val chosen = File(phone, "Camera").apply { mkdir() }
        File(chosen, "a.jpg").writeText("a")
        val port = freePort()
        val server = share(chosen, readOnly = false, port = port)
        val client = org.apache.commons.net.ftp.FTPClient()
        try {
            client.connect("127.0.0.1", port)
            assertTrue(client.login("paalam", "secret123"))
            client.enterLocalPassiveMode()
            assertEquals(listOf("a.jpg"), client.listNames()!!.toList())
            client.changeWorkingDirectory("..")
            assertEquals("/", client.printWorkingDirectory())
            for (path in listOf("../private.txt", "/../private.txt", "/Camera/../../private.txt", phone.path + "/private.txt")) {
                assertEquals(path, null, client.retrieveFileStream(path))
                assertFalse(path, client.deleteFile(path))
            }
            assertTrue(File(phone, "private.txt").exists())
        } finally {
            runCatching { client.disconnect() }
            server.stop()
        }
    }

    @Test fun aMissingFolderIsNotShared() {
        assertThrows(IllegalArgumentException::class.java) { share(File(tmp.root, "gone"), readOnly = true, port = freePort()) }
    }

    @Test fun serverNamesCannotEscape() {
        assertEquals(null, RemoteFiles.safeName("../x"))
        assertEquals(null, RemoteFiles.safeName(".."))
        assertEquals(null, RemoteFiles.safeName("a\\b"))
    }
}

class DlnaTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: DlnaServer

    private fun start(photos: Boolean = false): File {
        val movies = tmp.newFolder("Movies")
        File(movies, "trip.mp4").writeBytes(ByteArray(1000) { (it % 251).toByte() })
        File(movies, "trip.srt").writeText("1")
        File(movies, "photo.jpg").writeText("j")
        File(movies, "notes.txt").writeText("n")
        File(movies, "Series").mkdir(); File(movies, "Series/ep1.mkv").writeText("e")
        File(movies, "Empty").mkdir()
        File(tmp.root, "private.mp4").writeText("p")
        java.nio.file.Files.createSymbolicLink(File(movies, "leak.mp4").toPath(), File(tmp.root, "private.mp4").toPath())
        server = DlnaServer(LOOP, "Test <phone>", MediaLibrary(listOf(Shared("Movies", movies)), photos), requestedPort = 0, announce = false)
        server.start()
        return movies
    }

    private fun get(path: String, headers: Map<String, String> = emptyMap()): Triple<Int, ByteArray, HttpURLConnection> {
        val c = URL(server.baseUrl + path).openConnection() as HttpURLConnection
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        val code = c.responseCode
        return Triple(code, (if (code < 400) c.inputStream else c.errorStream)?.readBytes() ?: ByteArray(0), c)
    }

    private fun browse(id: String, start: Int = 0, count: Int = 0): String {
        val c = URL(server.baseUrl + "/control/cds").openConnection() as HttpURLConnection
        c.doOutput = true
        c.setRequestProperty("SOAPACTION", "\"urn:schemas-upnp-org:service:ContentDirectory:1#Browse\"")
        c.outputStream.write(
            "<s:Envelope><s:Body><u:Browse><ObjectID>$id</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter><StartingIndex>$start</StartingIndex><RequestedCount>$count</RequestedCount><SortCriteria></SortCriteria></u:Browse></s:Body></s:Envelope>".toByteArray(),
        )
        val code = c.responseCode
        val body = (if (code < 400) c.inputStream else c.errorStream).readBytes().decodeToString()
        return body.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
    }

    private fun idOf(xml: String, title: String): String =
        Regex("id=\"(\\d+)\"[^>]*><dc:title>${Regex.escape(title)}</dc:title>").find(xml)!!.groupValues[1]

    @Test fun browsesOnlyMediaInSharedFolders() {
        start()
        try {
            val description = get("/device.xml").second.decodeToString()
            assertTrue(description.contains("Test &lt;phone&gt;"))
            assertEquals(200, get("/cds.xml").first)
            val top = browse("0")
            val movies = browse(idOf(top, "Movies"))
            assertTrue(movies.contains("trip.mp4"))
            assertTrue(movies.contains("Series"))
            assertTrue(movies.contains("text/srt"))
            for (hidden in listOf("photo.jpg", "notes.txt", "Empty", "leak.mp4", "private.mp4")) assertFalse(hidden, movies.contains(hidden))
            assertTrue(browse(idOf(top, "Movies"), count = 1).contains("<NumberReturned>1</NumberReturned><TotalMatches>2</TotalMatches>"))
            assertTrue(browse("999").contains("<errorCode>701</errorCode>"))
        } finally {
            server.stop()
        }
    }

    @Test fun photosOnlyWhenAsked() {
        start(photos = true)
        try {
            assertTrue(browse(idOf(browse("0"), "Movies")).contains("photo.jpg"))
        } finally {
            server.stop()
        }
    }

    @Test fun streamsWithSeeking() {
        val movies = start()
        try {
            val xml = browse(idOf(browse("0"), "Movies"))
            val url = Regex("http://127.0.0.1:\\d+(/media/\\d+\\.mp4)").find(xml)!!.groupValues[1]
            val all = File(movies, "trip.mp4").readBytes()
            assertArrayEquals(all, get(url).second)
            val part = get(url, mapOf("Range" to "bytes=100-199"))
            assertEquals(206, part.first)
            assertEquals("bytes 100-199/1000", part.third.getHeaderField("Content-Range"))
            assertArrayEquals(all.copyOfRange(100, 200), part.second)
            assertArrayEquals(all.copyOfRange(990, 1000), get(url, mapOf("Range" to "bytes=-10")).second)
            assertArrayEquals(all.copyOfRange(500, 1000), get(url, mapOf("Range" to "bytes=500-")).second)
            assertEquals(416, get(url, mapOf("Range" to "bytes=5000-")).first)
            assertEquals(404, get("/media/../../etc/passwd").first)
            assertEquals(404, get("/media/999.mp4").first)
        } finally {
            server.stop()
        }
    }

    @Test fun playlistListsEverySharedVideoWithAnAddressThatPlays() {
        val movies = start()
        try {
            val answer = get("/tv.m3u")
            assertEquals(200, answer.first)
            assertTrue(answer.third.contentType.startsWith("audio/x-mpegurl"))
            val lines = answer.second.decodeToString().trim().lines()
            assertEquals("#EXTM3U", lines.first())
            assertEquals(listOf("#EXTINF:-1,Movies / Series / ep1.mkv", "#EXTINF:-1,Movies / trip.mp4"), lines.filter { it.startsWith("#EXTINF") })
            val trip = lines.last()
            assertTrue(trip, trip.startsWith(server.baseUrl + "/media/") && trip.endsWith(".mp4"))
            assertArrayEquals(File(movies, "trip.mp4").readBytes(), get(trip.removePrefix(server.baseUrl)).second)
        } finally {
            server.stop()
        }
    }

    private fun textOf(path: String, headers: Map<String, String> = emptyMap()) = get(path, headers).second.decodeToString()

    private fun linkTo(page: String, title: String) = Regex("href=\"([^\"]+)\"><span[^>]*>(?:<img[^>]*>)?</span><span class=\"name\">${Regex.escape(title)}<").find(page)!!.groupValues[1]

    @Test fun webPagesShowPlayAndSaveWhatTheTvSees() {
        val movies = start()
        File(movies, "trip.srt").writeBytes("1\r\n00:00:01,500 --> 00:00:02,000\r\ncaf\u00e9".toByteArray(Charsets.ISO_8859_1))
        File(movies, "a<script>&.mp4").writeText("x")
        try {
            val home = get("/")
            assertEquals(200, home.first)
            assertTrue(home.third.getHeaderField("Content-Security-Policy").contains("default-src 'none'"))
            assertTrue(home.second.decodeToString().contains("Test &lt;phone&gt;"))
            val list = textOf(linkTo(home.second.decodeToString(), "Movies"))
            for (hidden in listOf("photo.jpg", "notes.txt", "Empty", "leak.mp4", "private.mp4", "a<script>")) assertFalse(hidden, list.contains(hidden))
            assertTrue(list.contains("a&lt;script&gt;&amp;.mp4"))
            val page = textOf(linkTo(list, "trip.mp4"), mapOf("User-Agent" to "Android"))
            val src = Regex("<video[^>]* src=\"([^\"]+)\"").find(page)!!.groupValues[1]
            assertArrayEquals(File(movies, "trip.mp4").readBytes(), get(src).second)
            assertTrue(page.contains("package=org.videolan.vlc"))
            val words = Regex("<track[^>]* src=\"([^\"]+)\"").find(page)!!.groupValues[1]
            assertEquals("WEBVTT\n\n1\n00:00:01.500 --> 00:00:02.000\ncaf\u00e9", textOf(words))
            val saved = get(Regex("href=\"(/save/[^\"]+)\"").find(page)!!.groupValues[1])
            assertTrue(saved.third.getHeaderField("Content-Disposition").endsWith("''trip.mp4"))
            assertArrayEquals(File(movies, "trip.mp4").readBytes(), saved.second)
            val onPc = Regex("href=\"(/list/[^\"]+)\"").find(textOf(linkTo(list, "trip.mp4")))!!.groupValues[1]
            assertTrue(textOf(onPc).trim().endsWith(server.baseUrl + src))
            for (gone in listOf("/open/999", "/play/999", "/play/0", "/words/999.vtt", "/save/999.mp4", "/small/999-1", "/list/999.m3u", "/../etc/passwd", "/nothing")) assertEquals(gone, 404, get(gone).first)
        } finally {
            server.stop()
        }
    }

    @Test fun refusesOtherNetworksAndOtherHostNames() {
        val home = LanAddress(InetAddress.getByName("192.168.1.20") as Inet4Address, 24, "wlan0")
        assertTrue(home.isLocal(InetAddress.getByName("192.168.1.99")))
        assertFalse(home.isLocal(InetAddress.getByName("192.168.2.1")))
        assertFalse(home.isLocal(InetAddress.getByName("8.8.8.8")))
        assertFalse(home.isLocal(InetAddress.getByName("127.0.0.1")))
        start()
        try {
            java.net.Socket("127.0.0.1", server.port).use { s ->
                s.getOutputStream().write("GET /device.xml HTTP/1.1\r\nHost: evil.example\r\n\r\n".toByteArray())
                assertTrue(s.getInputStream().readBytes().decodeToString().startsWith("HTTP/1.1 403"))
            }
        } finally {
            server.stop()
        }
    }
}
