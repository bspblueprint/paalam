package com.bspblueprint.paalam.core

/**
 * Runs one server on each local network the phone is on, and keeps up as networks come and go.
 * Each server listens on its own network's address only, so nothing is ever open on mobile data.
 *
 * One thread at a time may call [update] and [stop]; the rest may be read from anywhere.
 */
class PerNetwork<S : Any>(private val start: (LanAddress) -> S, private val stop: (S) -> Unit) {
    @Volatile
    var servers: Map<LanAddress, S> = emptyMap()
        private set

    /** True when [now] differs from the networks that are served, so [update] has something to do. */
    fun isBehind(now: List<LanAddress>): Boolean = servers.keys != now.toSet()

    /**
     * Stops the servers of networks that are gone and starts one on each new network. The others are left alone,
     * so a film playing over Wi-Fi goes on when the hotspot is switched on. One network that fails doesn't stop
     * the rest: the first failure is returned, and the next call tries that network again.
     */
    fun update(now: List<LanAddress>): Exception? {
        val gone = servers.filterKeys { it !in now }
        servers = servers - gone.keys
        gone.values.forEach { runCatching { stop(it) } }
        var failure: Exception? = null
        for (lan in now) {
            if (lan in servers) continue
            try {
                servers = servers + (lan to start(lan))
            } catch (e: Exception) {
                if (failure == null) failure = e
            }
        }
        return failure
    }

    fun stop() {
        update(emptyList())
    }
}
