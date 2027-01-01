package com.bspblueprint.paalam.core

import java.io.IOException
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import kotlin.concurrent.thread
import kotlin.random.Random

/** Tells the network that the media server exists, and answers devices that look for one. */
internal class Ssdp(private val lan: LanAddress, private val udn: String, private val location: String) {
    private val group = InetAddress.getByName("239.255.255.250")
    private var socket: MulticastSocket? = null
    @Volatile private var running = false
    private var announcer: Thread? = null

    private val targets = listOf(
        "upnp:rootdevice",
        udn,
        "urn:schemas-upnp-org:device:MediaServer:1",
        "urn:schemas-upnp-org:service:ContentDirectory:1",
        "urn:schemas-upnp-org:service:ConnectionManager:1",
    )

    fun start() {
        val s = MulticastSocket(null as java.net.SocketAddress?)
        try {
            s.reuseAddress = true
            s.bind(InetSocketAddress(1900))
            val nic = NetworkInterface.getByName(lan.interfaceName) ?: NetworkInterface.getByInetAddress(lan.address)
            s.joinGroup(InetSocketAddress(group, 1900), nic)
            if (nic != null) s.networkInterface = nic
            s.timeToLive = 4
        } catch (e: IOException) {
            // A hotspot that is just starting may not be ready. This is tried again, so don't leave the socket behind.
            s.close()
            throw e
        }
        socket = s
        running = true
        thread(name = "ssdp-listen", isDaemon = true) { listen(s) }
        announcer = thread(name = "ssdp-announce", isDaemon = true) {
            try {
                while (running) {
                    notify("ssdp:alive")
                    Thread.sleep(250)
                    notify("ssdp:alive")
                    Thread.sleep(120_000)
                }
            } catch (e: InterruptedException) {
                // stopping
            }
        }
    }

    fun stop() {
        if (!running) return
        running = false
        announcer?.interrupt()
        // Say goodbye so the TV drops the server from its list at once. Network work, so not on the caller's thread.
        val goodbye = thread(isDaemon = true) { notify("ssdp:byebye") }
        goodbye.join(1000)
        socket?.close()
        socket = null
    }

    private fun usn(target: String) = if (target == udn) udn else "$udn::$target"

    private fun notify(state: String) {
        val s = socket ?: return
        for (t in targets) {
            val message = buildString {
                append("NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n")
                if (state == "ssdp:alive") append("CACHE-CONTROL: max-age=1800\r\nLOCATION: $location\r\nSERVER: Android UPnP/1.0 Paalam/1.0\r\n")
                append("NT: $t\r\nNTS: $state\r\nUSN: ${usn(t)}\r\n\r\n")
            }.toByteArray()
            try {
                s.send(DatagramPacket(message, message.size, group, 1900))
            } catch (e: IOException) {
                // Wi-Fi may have just dropped. The next round tries again.
            }
        }
    }

    private fun listen(s: MulticastSocket) {
        val buffer = ByteArray(2048)
        while (running) {
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                s.receive(packet)
            } catch (e: IOException) {
                if (running && !s.isClosed) continue else break
            }
            if (!lan.isLocal(packet.address)) continue
            val lines = String(packet.data, 0, packet.length).split("\r\n")
            if (!lines.first().startsWith("M-SEARCH")) continue
            val headers = lines.drop(1).mapNotNull {
                val c = it.indexOf(':')
                if (c <= 0) null else it.substring(0, c).trim().uppercase() to it.substring(c + 1).trim()
            }.toMap()
            if (headers["MAN"]?.trim('"') != "ssdp:discover") continue
            val wanted = headers["ST"] ?: continue
            val replies = if (wanted == "ssdp:all") targets else targets.filter { it == wanted }
            if (replies.isEmpty()) continue
            val to = packet.socketAddress
            thread(isDaemon = true) {
                Thread.sleep(Random.nextLong(20, 200))
                for (t in replies) {
                    val message = ("HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nEXT:\r\nLOCATION: $location\r\n" +
                        "SERVER: Android UPnP/1.0 Paalam/1.0\r\nST: $t\r\nUSN: ${usn(t)}\r\nContent-Length: 0\r\n\r\n").toByteArray()
                    try {
                        s.send(DatagramPacket(message, message.size, to))
                    } catch (e: IOException) {
                        break
                    }
                }
            }
        }
    }
}
