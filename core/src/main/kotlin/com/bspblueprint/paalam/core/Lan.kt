package com.bspblueprint.paalam.core

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** One of the phone's addresses on Wi-Fi or its own hotspot, with the size of that network. */
data class LanAddress(
    val address: Inet4Address,
    val prefix: Int,
    val interfaceName: String,
    /** Android's number for the interface. A hotspot that was switched off and on again gets a new one. */
    val interfaceIndex: Int = 0,
) {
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

        /** What the phone says about one of its network interfaces. */
        internal data class Nic(val name: String, val index: Int, val usable: Boolean, val addresses: List<Pair<InetAddress, Int>>)

        /**
         * Every Wi-Fi, hotspot and Ethernet network the phone is on, joined Wi-Fi first: never mobile data or a VPN.
         * There are two when the phone is on Wi-Fi and runs its hotspot too, and none when it is on neither.
         */
        fun all(): List<LanAddress> = pick(
            runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull().orEmpty().mapNotNull { nic ->
                // An interface can vanish while it is being read, when a hotspot is switched off.
                runCatching {
                    Nic(
                        nic.name, nic.index, nic.isUp && !nic.isLoopback && !nic.isPointToPoint,
                        nic.interfaceAddresses.mapNotNull { a -> a.address?.let { it to a.networkPrefixLength.toInt() } },
                    )
                }.getOrNull()
            },
        )

        /**
         * [all] without a Wi-Fi the phone is leaving. After a change of Wi-Fi, newer phones hold on to the old one for a while.
         * [joinedWifi] has the interfaces of joined Wi-Fi networks, and [current] is the address on the one in use.
         * When that one isn't among them, nothing is left out.
         */
        fun withoutOldWifi(all: List<LanAddress>, joinedWifi: Set<String>, current: String?): List<LanAddress> {
            if (all.none { it.interfaceName in joinedWifi && it.host == current }) return all
            return all.filter { it.interfaceName !in joinedWifi || it.host == current }
        }

        internal fun pick(nics: List<Nic>): List<LanAddress> = nics
            .filter { it.usable && LAN_NAMES.matches(it.name) }
            .sortedWith(compareBy({ if (it.name.startsWith("wlan")) 0 else 1 }, { it.name }))
            .flatMap { nic ->
                nic.addresses.mapNotNull { (a, prefix) ->
                    if (a is Inet4Address && a.isSiteLocalAddress) LanAddress(a, prefix, nic.name, nic.index) else null
                }
            }
    }
}
