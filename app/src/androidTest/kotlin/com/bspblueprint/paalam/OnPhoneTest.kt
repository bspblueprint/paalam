package com.bspblueprint.paalam

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bspblueprint.paalam.core.FtpRemote
import com.bspblueprint.paalam.core.FtpShare
import com.bspblueprint.paalam.core.FtpSite
import com.bspblueprint.paalam.core.LanAddress
import com.bspblueprint.paalam.core.TransferQueue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress

/** Runs on a virtual phone: the FTP server and client, and the locked storage of passwords. */
@RunWith(AndroidJUnit4::class)
class OnPhoneTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun ftpWorksOnAndroid() {
        val root = File(context.cacheDir, "ftp").apply { deleteRecursively(); mkdirs() }
        File(root, "hello.txt").writeText("hello")
        val lan = LanAddress(InetAddress.getByName("127.0.0.1") as Inet4Address, 8, "lo")
        val server = FtpShare(lan, root, "paalam", "secret123", readOnly = true, port = 2199).also { it.start() }
        val remote = FtpRemote(FtpSite("x", "127.0.0.1", 2199, "paalam", "secret123"))
        try {
            remote.connect()
            val out = File(context.cacheDir, "ftp-out").apply { deleteRecursively(); mkdirs() }
            val site = FtpSite("x", "127.0.0.1", 2199, "paalam", "secret123", id = "s")
            val queue = TransferQueue({ FtpRemote(site) })
            queue.download(site, remote.list("/"), out)
            for (i in 1..100) if (queue.now.isBusy) Thread.sleep(100)
            assertEquals("hello", File(out, "hello.txt").readText())
        } finally {
            remote.close()
            server.stop()
        }
    }

    @Test fun passwordsSurviveLockingAndUnlocking() {
        val store = Store(context)
        store.sites = listOf(FtpSite("PC", "192.168.1.2", 21, "me", "p@ss word"))
        assertEquals("p@ss word", store.sites.single().password)
        store.sites = emptyList()
    }
}
