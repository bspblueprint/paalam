package com.bspblueprint.paalam.core

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** The phone's address on Wi-Fi (or its own hotspot), with the size of that network. */
data class LanAddress(val address: Inet4Address, val prefix: Int, val interfaceName: String) {
    val host: String get() = address.hostAddress ?: ""

    /** True when [peer] is on the same local network. Anything else is refused by both servers. */
    fun isLocal(peer: InetAddress): Boolean {
        if (peer.isLoopbackAddress) return address.isLoopbackAddress
        if (peer !is Inet4Address) return false
        val bits = prefix.coerceIn(8, 32)
        val mask = if (bits == 32) -1 else (-1 shl (32 - bits))
        return (toInt(peer) and mask) == (toInt(address) and mask)
    }

    private fun toInt(a: InetAddress): Int = a.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xff) }

    companion object {
        private val LAN_NAMES = Regex("^(wlan|swlan|ap|eth|en)\\d.*|^(softap|ap_br|br-lan).*")

        /** Wi-Fi, hotspot or Ethernet only: never mobile data or a VPN. Null when the phone is on none of them. */
        fun find(): LanAddress? {
            val all = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull() ?: return null
            return all.asSequence()
                .filter { runCatching { it.isUp && !it.isLoopback && !it.isPointToPoint }.getOrDefault(false) }
                .filter { LAN_NAMES.matches(it.name) }
                .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
                .flatMap { nic ->
                    nic.interfaceAddresses.asSequence().mapNotNull { ia ->
                        val a = ia.address as? Inet4Address ?: return@mapNotNull null
                        if (!a.isSiteLocalAddress) return@mapNotNull null
                        LanAddress(a, ia.networkPrefixLength.toInt(), nic.name)
                    }
                }
                .firstOrNull()
        }
    }
}
