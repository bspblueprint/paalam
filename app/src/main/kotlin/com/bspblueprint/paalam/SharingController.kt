package com.bspblueprint.paalam

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bspblueprint.paalam.core.DlnaServer
import com.bspblueprint.paalam.core.FtpShare
import com.bspblueprint.paalam.core.LanAddress
import com.bspblueprint.paalam.core.MediaLibrary
import com.bspblueprint.paalam.core.Shared
import com.bspblueprint.paalam.ui.ShareActions
import com.bspblueprint.paalam.ui.ShareState
import com.bspblueprint.paalam.ui.TvFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Turns the two servers on and off. Both are off until the person turns them on, every time the app starts. */
class SharingController(private val model: AppModel) : ShareActions {
    private val store = model.store
    private var dlna: DlnaServer? = null
    private var ftp: FtpShare? = null
    private var lan: LanAddress? = null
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

    fun refresh() {
        state = state.copy(
            address = LanAddress.find()?.host, folders = folders(), photos = store.photos,
            readOnly = store.readOnly, ftpUser = store.ftpUser, ftpPassword = store.ftpPassword,
            dlnaOn = dlna != null, ftpOn = ftp != null, ftpUrl = ftp?.url,
            playlistUrl = dlna?.playlistUrl, vpn = vpnOn(),
        )
        model.sharingChanged(words())
    }

    @Suppress("DEPRECATION")
    private fun vpnOn(): Boolean {
        val connectivity = model.app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return connectivity.allNetworks.any {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }

    private fun words(): String? = when {
        dlna != null && ftp != null -> "Sharing to TV and PC is on"
        dlna != null -> "Sharing to TV is on"
        ftp != null -> "Sharing to PC is on"
        else -> null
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
        }
    }

    private fun network(): LanAddress {
        check(Phone.hasAccess(model.app)) { "Allow file access first, on the Files tab." }
        val now = LanAddress.find() ?: error("Join a Wi-Fi network first.")
        val used = lan
        if (used != null && (dlna != null || ftp != null) && used.host != now.host) stopServers()
        lan = now
        return now
    }

    private fun startDlna() {
        dlna?.stop()
        dlna = null
        val address = network()
        val shares = folders().filter { it.on }.map { Shared(it.name, File(it.path)) }.filter { it.folder.isDirectory }
        check(shares.isNotEmpty()) { "Pick at least one folder for the TV." }
        val server = DlnaServer(address, "Paalam (${Build.MODEL})", MediaLibrary(shares, store.photos), store.serverId)
        try {
            server.start()
        } catch (e: Exception) {
            server.stop()
            throw e
        }
        dlna = server
    }

    private fun stopServers() {
        dlna?.stop()
        dlna = null
        ftp?.stop()
        ftp = null
    }

    override fun dlna(on: Boolean) = change {
        if (on) {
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
            val server = FtpShare(network(), Phone.internal, store.ftpUser, store.ftpPassword, store.readOnly)
            try {
                server.start()
            } catch (e: Exception) {
                server.stop()
                throw IllegalStateException("Couldn't start FTP. Another app may be using port 2121.", e)
            }
            ftp = server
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

    override fun copyAddress() {
        val url = state.ftpUrl ?: return
        val clipboard = model.app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("FTP address", url))
        model.message = "Address copied"
    }

    fun stopAll() = change { stopServers() }

    fun networkChanged(now: LanAddress?) {
        if ((dlna != null || ftp != null) && now?.host != lan?.host) {
            model.message = "Sharing stopped because the Wi-Fi changed"
            stopAll()
        } else {
            refresh()
        }
    }

    private var serviceOn = false

    private fun service() {
        val intent = Intent(model.app, SharingService::class.java)
        val words = words()
        if (words != null) {
            intent.putExtra(SharingService.TEXT, words)
            // Android refuses this when the app is in the background; the servers then run only while it stays open.
            runCatching { model.app.startForegroundService(intent) }
            serviceOn = true
        } else if (serviceOn) {
            model.app.stopService(intent)
            serviceOn = false
        }
    }
}
