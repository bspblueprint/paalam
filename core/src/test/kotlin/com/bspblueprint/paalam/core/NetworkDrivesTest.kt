package com.bspblueprint.paalam.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.random.Random

/** Talks to the real servers that tools/test-servers.sh starts. Skipped where there are none. */
class NetworkDrivesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val host = System.getenv("PAALAM_SERVERS").orEmpty()

    @Before fun onlyWithServers() = assumeTrue(host.isNotEmpty())

    private fun site(kind: SiteKind, user: String = "tester", password: String = "nas-secret", folder: String = "") =
        FtpSite("x", host, kind.port, user, password, kind, folder)

    /** Everything the app does with a server, on names that are easy to get wrong. */
    private fun everything(site: FtpSite, base: String, extraNames: List<String> = emptyList()) {
        val remote = RemoteFiles.of(site)
        remote.connect()
        try {
            val here = base.ifEmpty { "/" }
            val seen = remote.list(here)
            val hello = seen.first { it.name == "hello nas.txt" }
            assertEquals(13L, hello.size)
            assertTrue(hello.modified > 1_700_000_000_000)
            assertTrue(seen.first { it.name == "films" }.isFolder)

            val room = "room-${site.kind}-${Random.nextInt(1_000_000)}"
            remote.mkdir(here, room)
            val at = RemoteFiles.join(here, room)
            assertThrows(IOException::class.java) { remote.mkdir(here, room) }

            val phone = tmp.newFolder()
            val bytes = Random(3).nextBytes(5_000_000)
            val names = listOf("100% #1 [a] & b+c.bin", "பாலம் café.txt", "empty.txt") + extraNames
            File(phone, names[0]).writeBytes(bytes)
            File(phone, names[1]).writeText("bridge")
            File(phone, names[2]).writeText("")
            extraNames.forEach { File(phone, it).writeText(it) }
            val trip = File(phone, "Trip").apply { mkdir() }
            File(trip, "day 1").mkdir()
            File(trip, "day 1/note.txt").writeText("n")
            var told = 0L
            remote.upload(phone.listFiles()!!.toList(), at, Progress { done, _, _ -> told = done })
            assertEquals((names + "Trip").toSet(), remote.list(at).map { it.name }.toSet())
            assertEquals(5_000_000L, remote.list(at).first { it.name == names[0] }.size)
            assertTrue(told > 0)

            // The same name again is kept beside the first.
            remote.upload(listOf(File(phone, names[1])), at)
            assertTrue(remote.list(at).any { it.name == "பாலம் café (1).txt" })

            val back = tmp.newFolder()
            remote.download(remote.list(at), back)
            assertArrayEquals(bytes, File(back, names[0]).readBytes())
            assertEquals("bridge", File(back, names[1]).readText())
            assertEquals(0L, File(back, names[2]).length())
            extraNames.forEach { assertEquals(it, File(back, it).readText()) }
            assertEquals("n", File(back, "Trip/day 1/note.txt").readText())

            val first = remote.list(at).first { it.name == names[0] }
            remote.rename(first, "renamed #2.bin")
            assertThrows(IOException::class.java) { remote.rename(remote.list(at).first { it.name == names[1] }, "renamed #2.bin") }
            assertTrue(remote.list(at).any { it.name == "renamed #2.bin" })

            // Stopped half way: nothing half-made stays, and the connection still works.
            lateinit var stopping: Progress
            stopping = Progress { done, _, _ -> if (done > 0) stopping.cancelled = true }
            val big = File(phone, "big.bin").apply { writeBytes(Random(4).nextBytes(40_000_000)) }
            assertThrows(Cancelled::class.java) { remote.upload(listOf(big), at, stopping) }
            assertFalse(remote.list(at).any { it.name == "big.bin" })

            remote.delete(remote.list(here).filter { it.name == room })
            assertFalse(remote.list(here).any { it.name == room })
            assertTrue(remote.list(here).any { it.name == "hello nas.txt" })
            assertThrows(IOException::class.java) { remote.list(RemoteFiles.join(here, "not there")) }
        } finally {
            remote.close()
        }
    }

    @Test fun smb() = everything(site(SiteKind.SMB, folder = "media"), "/media")

    @Test fun smbListsSharesAndRefusesAWrongPassword() {
        val remote = RemoteFiles.of(site(SiteKind.SMB))
        remote.connect()
        assertEquals(setOf("media", "open"), remote.list("/").map { it.name }.toSet())
        assertTrue(remote.list("/").all { it.isFolder })
        remote.close()
        val wrong = assertThrows(IOException::class.java) { RemoteFiles.of(site(SiteKind.SMB, password = "nope", folder = "media")).connect() }
        assertTrue(wrong.message, wrong.message!!.startsWith("Wrong user name or password"))
    }

    @Test fun smbGuest() {
        val remote = RemoteFiles.of(site(SiteKind.SMB, user = "", password = "", folder = "open"))
        remote.connect()
        val out = tmp.newFolder()
        remote.download(remote.list("/open"), out)
        assertEquals("for everyone\n", File(out, "guest.txt").readText())
        assertThrows(IOException::class.java) { remote.upload(listOf(File(out, "guest.txt")), "/open") }
        assertThrows(IOException::class.java) { remote.list("/media") }
        remote.close()
    }

    @Test fun sftp() = everything(site(SiteKind.SFTP, folder = "/srv/nas"), "/srv/nas", listOf("what? * \\[x].txt".replace("\\", "")))

    @Test fun sftpWithAKeyAndStartsAtHome() {
        val key = File("/tmp/paalam-key").readText()
        val remote = RemoteFiles.of(site(SiteKind.SFTP, password = "key-secret").copy(privateKey = key))
        remote.connect()
        assertEquals("/home/tester", remote.home())
        remote.close()
        assertThrows(IOException::class.java) { RemoteFiles.of(site(SiteKind.SFTP, password = "wrong").copy(privateKey = key)).connect() }
        assertThrows(IOException::class.java) { RemoteFiles.of(site(SiteKind.SFTP).copy(privateKey = "not a key")).connect() }
    }

    @Test fun sftpRemembersTheServerAndRefusesAnother() {
        val first = RemoteFiles.of(site(SiteKind.SFTP))
        first.connect()
        first.close()
        assertTrue(SftpRemote.fingerprint(first.hostKey).startsWith("SHA256:"))
        val again = RemoteFiles.of(site(SiteKind.SFTP).copy(hostKey = first.hostKey))
        again.connect()
        again.close()
        assertEquals(first.hostKey, again.hostKey)
        // The same kind of key with one byte changed stands in for another computer.
        val bytes = java.util.Base64.getDecoder().decode(first.hostKey).also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        val other = java.util.Base64.getEncoder().encodeToString(bytes)
        val refused = assertThrows(IOException::class.java) { RemoteFiles.of(site(SiteKind.SFTP).copy(hostKey = other)).connect() }
        assertTrue(refused.message, refused.message!!.contains("identity has changed"))
        val wrong = assertThrows(IOException::class.java) { RemoteFiles.of(site(SiteKind.SFTP, password = "nope")).connect() }
        assertEquals("Wrong user name or password", wrong.message)
    }

    @Test fun deletingALinkOnTheServerKeepsWhatItLeadsTo() {
        val remote = RemoteFiles.of(site(SiteKind.SFTP, folder = "/srv/nas"))
        remote.connect()
        remote.mkdir("/home/tester", "kept")
        val note = tmp.newFile("note.txt").apply { writeText("keep") }
        remote.upload(listOf(note), "/home/tester/kept")
        val ssh = com.jcraft.jsch.JSch().getSession("tester", host, 22).apply { setPassword("nas-secret"); setConfig("StrictHostKeyChecking", "no"); connect() }
        val shell = ssh.openChannel("exec") as com.jcraft.jsch.ChannelExec
        shell.setCommand("ln -sfn /home/tester/kept /srv/nas/link")
        shell.connect()
        while (!shell.isClosed) Thread.sleep(50)
        ssh.disconnect()
        val nfs = RemoteFiles.of(site(SiteKind.NFS, user = "1500", folder = "/srv/nas"))
        nfs.connect()
        for (server in listOf(remote to "/srv/nas", nfs to "/")) {
            assertTrue(server.first.list(server.second).any { it.name == "link" })
        }
        val link = remote.list("/srv/nas").first { it.name == "link" }
        assertTrue(link.isFolder)
        remote.delete(listOf(link))
        assertFalse(remote.list("/srv/nas").any { it.name == "link" })
        assertEquals(listOf("note.txt"), remote.list("/home/tester/kept").map { it.name })
        remote.delete(remote.list("/home/tester").filter { it.name == "kept" })
        remote.close()
        nfs.close()
    }

    @Test fun nfs() = everything(site(SiteKind.NFS, user = "1500", folder = "/srv/nas"), "")

    @Test fun nfsSaysWhenAnExportIsNotThere() {
        assertThrows(IOException::class.java) { RemoteFiles.of(site(SiteKind.NFS, folder = "/srv/none")).connect() }
    }
}
