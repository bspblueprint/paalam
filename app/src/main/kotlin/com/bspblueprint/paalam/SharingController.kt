package com.bspblueprint.paalam

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bspblueprint.paalam.core.DlnaServer
import com.bspblueprint.paalam.core.FtpShare
import com.bspblueprint.paalam.core.LanAddress
import com.bspblueprint.paalam.core.MediaLibrary
import com.bspblueprint.paalam.core.PerNetwork
import com.bspblueprint.paalam.core.Shared
import com.bspblueprint.paalam.ui.Reach
import com.bspblueprint.paalam.ui.ShareActions
import com.bspblueprint.paalam.ui.ShareState
import com.bspblueprint.paalam.ui.TvFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Turns the two servers on and off. Both are off until the person turns them on, every time the app starts.
 * While one is on it runs on every local network the phone is on, and follows as Wi-Fi and the hotspot come and go.
 */
class SharingController(private val model: AppModel) : ShareActions {
    private val store = model.store
    /** Null while switched off. Switched on without a network, it has no servers and waits. */
    @Volatile private var dlna: PerNetwork<DlnaServer>? = null
    @Volatile private var ftp: PerNetwork<FtpShare>? = null
    private val on get() = dlna != null || ftp != null
    private val lock = Mutex()

    var state by mutableStateOf(ShareState())
        private set

    private fun builtIn(): List<Pair<String, File>> = listOf(
        "Movies" to Phone.publicFolder(Environment.DIRECTORY_MOVIES),
        "Camera" to Phone.publicFolder(Environment.DIRECTORY_DCIM),
        "Download" to Phone.publicFolder(Environment.DIRECTORY_DOWNLOADS),
        "Music" to Phone.publicFolder(Environment.DIRECTORY_MUSIC),
    )

    private fun chosen(): Set<String> = store.tvFolders ?: setOf(Phone.publicFolder(Environment.DIRECTORY_MOVIES).path)

    private fun folders(): List<TvFolder> {
        val on = chosen()
        val basic = builtIn().map { (name, dir) -> TvFolder(name, dir.path, dir.path in on) }
        val added = store.addedFolders.filter { path -> basic.none { it.path == path } && File(path).isDirectory }.sorted()
            .map { TvFolder(File(it).name, it, it in on) }
        return basic + added
    }

    private fun ftpRoot(): File = store.ftpFolder?.let { File(it) } ?: Phone.internal

    fun refresh() {
        state = state.copy(
            reach = reach(LanAddress.all()), folders = folders(), photos = store.photos,
            readOnly = store.readOnly, ftpUser = store.ftpUser, ftpPassword = store.ftpPassword,
            ftpFolder = store.ftpFolder?.let { File(it).name },
            dlnaOn = dlna != null, ftpOn = ftp != null, vpn = vpnOn(),
        )
        model.sharingChanged(words())
    }

    private fun reach(now: List<LanAddress>): List<Reach> {
        val joined = joined()
        return now.map { lan ->
            val network = when {
                lan.interfaceName.startsWith("e") -> "cable"
                lan.interfaceName in joined -> "Wi-Fi"
                else -> "its hotspot"
            }
            Reach(network, lan.host, dlna?.servers?.get(lan)?.playlistUrl, ftp?.servers?.get(lan)?.url, dlna?.servers?.get(lan)?.baseUrl)
        }
    }

    /** The interfaces of networks the phone has joined. Android doesn't list the phone's own hotspot among them. */
    @Suppress("DEPRECATION")
    private fun joined(): Set<String> {
        val connectivity = model.app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return connectivity.allNetworks.mapNotNull { connectivity.getLinkProperties(it)?.interfaceName }.toSet()
    }

    @Suppress("DEPRECATION")
    private fun vpnOn(): Boolean {
        val connectivity = model.app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return connectivity.allNetworks.any {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }

    private fun words(): String? = when {
        !on -> null
        (dlna?.servers.orEmpty() + ftp?.servers.orEmpty()).isEmpty() -> "Sharing is waiting for Wi-Fi"
        dlna != null && ftp != null -> "Sharing to TV and PC is on"
        dlna != null -> "Sharing to TV is on"
        else -> "Sharing to PC is on"
    }

    /** Server work happens off the screen's thread, one step at a time, so quick taps can't cross. */
    private fun change(work: () -> Unit) {
        model.scope.launch {
            lock.withLock {
                val failure = withContext(Dispatchers.IO) { runCatching(work).exceptionOrNull() }
                state = state.copy(error = failure?.message)
                refresh()
                service()
            }
            watch()
        }
    }

    private fun startDlna() {
        dlna?.stop()
        dlna = null
        check(Phone.hasAccess(model.app)) { "Allow file access first, on the Files tab." }
        val shares = folders().filter { it.on }.map { Shared(it.name, File(it.path)) }.filter { it.folder.isDirectory }
        check(shares.isNotEmpty()) { "Pick at least one folder for the TV." }
        val library = MediaLibrary(shares, store.photos)
        val id = store.serverId
        val servers = PerNetwork(
            start = { lan ->
                val server = DlnaServer(lan, "Paalam (${Build.MODEL})", library, id, small = { Phone.small(model.app, it) })
                try {
                    server.start()
                } catch (e: Exception) {
                    server.stop()
                    throw e
                }
                server
            },
            stop = DlnaServer::stop,
        )
        begin(servers)
        dlna = servers
    }

    private fun startFtp() {
        check(Phone.hasAccess(model.app)) { "Allow file access first, on the Files tab." }
        val root = ftpRoot()
        check(root.isDirectory) { "The folder for the PC is gone. Choose another one." }
        val user = store.ftpUser
        val password = store.ftpPassword
        val readOnly = store.readOnly
        val servers = PerNetwork(
            start = { lan ->
                val server = FtpShare(lan, root, user, password, readOnly)
                try {
                    server.start()
                } catch (e: Exception) {
                    server.stop()
                    throw IllegalStateException("Couldn't start FTP. Another app may be using port 2121.", e)
                }
                server
            },
            stop = FtpShare::stop,
        )
        begin(servers)
        ftp = servers
    }

    /** One network that works is enough; the others are tried again by [watch]. */
    private fun begin(servers: PerNetwork<*>) {
        val failure = servers.update(LanAddress.all())
        if (failure != null && servers.servers.isEmpty()) throw failure
    }

    private fun needNetwork() = check(LanAddress.all().isNotEmpty()) { "Join a Wi-Fi network or switch on the hotspot first." }

    private fun stopServers() {
        dlna?.stop()
        dlna = null
        ftp?.stop()
        ftp = null
    }

    override fun dlna(on: Boolean) = change {
        if (on) {
            needNetwork()
            startDlna()
        } else {
            dlna?.stop()
            dlna = null
        }
    }

    override fun ftp(on: Boolean) = change {
        ftp?.stop()
        ftp = null
        if (on) {
            needNetwork()
            startFtp()
        }
    }

    private fun restartDlnaIfOn() = change { if (dlna != null) startDlna() }

    override fun folder(path: String, on: Boolean) {
        store.tvFolders = if (on) chosen() + path else chosen() - path
        state = state.copy(folders = folders())
        restartDlnaIfOn()
    }

    override fun addFolder() {
        model.tab = com.bspblueprint.paalam.ui.Tab.FILES
        model.files.startPicking(Pick.TV_FOLDER)
    }

    fun added(path: String) {
        store.addedFolders = store.addedFolders + path
        folder(path, true)
    }

    override fun photos(on: Boolean) {
        store.photos = on
        state = state.copy(photos = on)
        restartDlnaIfOn()
    }

    override fun readOnly(on: Boolean) {
        store.readOnly = on
        state = state.copy(readOnly = on)
    }

    override fun credentials(user: String, password: String) {
        store.ftpUser = user
        store.ftpPassword = password
        state = state.copy(ftpUser = user, ftpPassword = password)
    }

    override fun newPassword() {
        store.ftpPassword = store.newPassword()
        state = state.copy(ftpPassword = store.ftpPassword)
    }

    override fun chooseFtpFolder() {
        model.tab = com.bspblueprint.paalam.ui.Tab.FILES
        model.files.startPicking(Pick.PC_FOLDER)
    }

    override fun allFtpFiles() = ftpFolder(Phone.internal.path)

    fun ftpFolder(path: String) {
        store.ftpFolder = path.takeIf { it != Phone.internal.path }
        refresh()
    }

    override fun copyAddress(url: String) {
        val clipboard = model.app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("FTP address", url))
        model.message = "Address copied"
    }

    fun stopAll() = change { stopServers() }

    /** True while the app is on screen, so the addresses shown there stay right with sharing off too. */
    var visible = false
        set(value) {
            field = value
            watch()
        }
    private var watcher: Job? = null
    private var lostAt: Long? = null

    /**
     * Looks at the phone's networks every few seconds. Android tells apps when a Wi-Fi comes or goes,
     * but has no public way to say that the phone's own hotspot did.
     */
    private fun watch() {
        if (watcher?.isActive == true) return
        watcher = model.scope.launch {
            while (visible || on) {
                look()
                delay(LOOK_EVERY)
            }
        }
    }

    /** Called when Android says a network changed, so that the next look doesn't have to wait. */
    fun networkChanged() {
        model.scope.launch { look() }
    }

    private suspend fun look() {
        fun behind(now: List<LanAddress>) = dlna?.isBehind(now) == true || ftp?.isBehind(now) == true
        var now = withContext(Dispatchers.IO) { LanAddress.all() }
        if (behind(now)) {
            // Wi-Fi often drops for a moment. Look again before cutting off a film for it.
            delay(1500)
            now = withContext(Dispatchers.IO) { LanAddress.all() }
        }
        when {
            behind(now) -> lock.withLock {
                withContext(Dispatchers.IO) {
                    dlna?.update(now)
                    ftp?.update(now)
                }
                refresh()
                service()
            }
            now.map { it.host } != state.reach.map { it.host } -> refresh()
        }
        if (!on || now.isNotEmpty()) {
            lostAt = null
            return
        }
        val since = lostAt ?: SystemClock.elapsedRealtime().also { lostAt = it }
        if (SystemClock.elapsedRealtime() - since > WAIT_FOR_NETWORK) {
            lostAt = null
            model.message = "Sharing stopped: no Wi-Fi or hotspot for 5 minutes"
            stopAll()
        }
    }

    private var shown: String? = null

    /** Keeps the notification in step. Called with [lock] held. */
    private fun service() {
        val words = words()
        if (words == shown && words != null) return
        val intent = Intent(model.app, SharingService::class.java)
        shown = when {
            words == null -> {
                model.app.stopService(intent)
                null
            }
            shown != null -> {
                // Android may refuse to start a service from the background, but the running one's words can change.
                SharingService.say(model.app, words)
                words
            }
            // Android refuses this when the app is in the background; the servers then run only while it stays open.
            else -> words.takeIf { runCatching { model.app.startForegroundService(intent.putExtra(SharingService.TEXT, words)) }.isSuccess }
        }
    }

    private companion object {
        const val LOOK_EVERY = 5_000L
        const val WAIT_FOR_NETWORK = 5 * 60_000L
    }
}
