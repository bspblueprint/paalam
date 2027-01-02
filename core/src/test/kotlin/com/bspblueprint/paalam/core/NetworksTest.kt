package com.bspblueprint.paalam.core

import com.bspblueprint.paalam.core.LanAddress.Companion.Nic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL

class NetworksTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun ip(text: String) = InetAddress.getByName(text)
    private fun nic(name: String, address: String, index: Int = 1, usable: Boolean = true) = Nic(name, index, usable, listOf(ip(address) to 24))
    private fun lan(address: String, name: String = "wlan0", index: Int = 1) = LanAddress(ip(address) as Inet4Address, 24, name, index)

    private val wifi = lan("192.168.1.20")
    private val hotspot = lan("192.168.43.1", "ap0", 7)

    @Test fun hotspotIsFoundBesideMobileData() {
        val found = LanAddress.pick(listOf(nic("rmnet0", "10.20.30.40"), nic("ccmni1", "10.9.8.7"), nic("ap0", "192.168.43.1")))
        assertEquals(listOf("192.168.43.1"), found.map { it.host })
    }

    @Test fun wifiAndHotspotAreBothFoundWithWifiFirst() {
        val found = LanAddress.pick(listOf(nic("swlan0", "192.168.43.1"), nic("rmnet_data0", "10.20.30.40"), nic("wlan0", "192.168.1.20")))
        assertEquals(listOf("192.168.1.20", "192.168.43.1"), found.map { it.host })
    }

    @Test fun everyUsualHotspotNameIsKnown() {
        for (name in listOf("ap0", "swlan0", "softap0", "wlan1", "ap_br_wlan2")) {
            assertEquals(name, 1, LanAddress.pick(listOf(nic(name, "192.168.43.1"))).size)
        }
    }

    @Test fun mobileDataTunnelsAndPublicAddressesAreNeverUsed() {
        val never = listOf("rmnet0", "rmnet_data1", "ccmni0", "clat4", "v4-rmnet0", "tun0", "ppp0", "wg0", "lo", "dummy0").map { nic(it, "10.0.0.5") }
        assertTrue(LanAddress.pick(never).isEmpty())
        assertTrue(LanAddress.pick(listOf(nic("wlan0", "8.8.4.4"), nic("wlan0", "192.168.1.2", usable = false), nic("wlan0", "fe80::1"))).isEmpty())
    }

    @Test fun theWifiThatWasLeftIsNotShownButTheHotspotIs() {
        val old = lan("10.0.0.7", "wlan1", 2)
        val joined = setOf("wlan0", "wlan1")
        assertEquals(listOf(wifi, hotspot), LanAddress.withoutOldWifi(listOf(wifi, old, hotspot), joined, wifi.host))
        // On some phones the hotspot is called wlan1 too. It isn't a joined Wi-Fi, so it stays.
        val wlanHotspot = lan("10.233.250.39", "wlan1", 2)
        assertEquals(listOf(wifi, wlanHotspot), LanAddress.withoutOldWifi(listOf(wifi, wlanHotspot), setOf("wlan0"), wifi.host))
    }

    @Test fun nothingIsLeftOutWhenTheWifiInUseIsUnknown() {
        val both = listOf(wifi, lan("10.0.0.7", "wlan1", 2))
        assertEquals(both, LanAddress.withoutOldWifi(both, setOf("wlan0", "wlan1"), null))
        assertEquals(both, LanAddress.withoutOldWifi(both, setOf("wlan0", "wlan1"), "0.0.0.0"))
    }

    /** Stands in for a server: remembers what was started and stopped. */
    private class Log {
        val lines = mutableListOf<String>()
        var broken: String? = null
        val servers = PerNetwork(
            start = { if (it.host == broken) throw IOException("busy"); lines += "start ${it.host}"; it.host },
            stop = { lines += "stop $it" },
        )
    }

    @Test fun switchingTheHotspotOnAndOffLeavesWifiAlone() {
        val log = Log()
        log.servers.update(listOf(wifi))
        assertTrue(log.servers.isBehind(listOf(wifi, hotspot)))
        log.servers.update(listOf(wifi, hotspot))
        assertFalse(log.servers.isBehind(listOf(hotspot, wifi)))
        log.servers.update(listOf(wifi))
        assertEquals(listOf("start 192.168.1.20", "start 192.168.43.1", "stop 192.168.43.1"), log.lines)
    }

    @Test fun aNewAddressOrANewHotspotGetsANewServer() {
        val log = Log()
        log.servers.update(listOf(wifi))
        log.servers.update(emptyList())
        assertTrue(log.servers.servers.isEmpty())
        log.servers.update(listOf(lan("192.168.1.31")))
        assertEquals(listOf("start 192.168.1.20", "stop 192.168.1.20", "start 192.168.1.31"), log.lines)
        // Same address, but the interface was made again: the old sockets no longer hear anything.
        assertTrue(log.servers.isBehind(listOf(lan("192.168.1.31", index = 9))))
    }

    @Test fun oneBrokenNetworkDoesNotStopTheOtherAndIsTriedAgain() {
        val log = Log()
        log.broken = wifi.host
        assertEquals("busy", log.servers.update(listOf(wifi, hotspot))?.message)
        assertEquals(setOf(hotspot), log.servers.servers.keys)
        assertTrue(log.servers.isBehind(listOf(wifi, hotspot)))
        log.broken = null
        assertNull(log.servers.update(listOf(wifi, hotspot)))
        assertEquals(listOf("start 192.168.43.1", "start 192.168.1.20"), log.lines)
    }

    /** Two loopback addresses stand in for Wi-Fi and the hotspot. Real servers, each with links that lead back to itself. */
    @Test fun eachNetworkGetsLinksWithItsOwnAddress() {
        val movies = tmp.newFolder("Movies")
        File(movies, "trip.mp4").writeText("film")
        val library = MediaLibrary(listOf(Shared("Movies", movies)))
        val networks = listOf("127.0.0.1", "127.0.0.2").map { LanAddress(ip(it) as Inet4Address, 8, "lo") }
        val dlna = PerNetwork({ DlnaServer(it, "Test", library, requestedPort = 0, announce = false).also(DlnaServer::start) }, DlnaServer::stop)
        try {
            assertNull(dlna.update(networks))
            assertEquals(2, dlna.servers.size)
            for ((lan, server) in dlna.servers) {
                val video = URL(server.playlistUrl).readText().trim().lines().last()
                assertTrue(video, video.startsWith("http://${lan.host}:${server.port}/media/"))
                assertEquals("film", URL(video).readText())
            }
        } finally {
            dlna.stop()
        }
    }
}
