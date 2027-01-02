package com.bspblueprint.paalam

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bspblueprint.paalam.core.Entry
import com.bspblueprint.paalam.core.FtpSite
import com.bspblueprint.paalam.core.RemoteFiles
import com.bspblueprint.paalam.core.Transfer
import com.bspblueprint.paalam.core.TransferQueue
import com.bspblueprint.paalam.core.TransferState
import com.bspblueprint.paalam.core.Transfers
import com.bspblueprint.paalam.ui.TransferActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The downloads and uploads: shows them, keeps them running in the background, and remembers them when the app closes. */
class TransferController(private val model: AppModel) : TransferActions {
    private val main = Handler(Looper.getMainLooper())
    private val file = File(model.app.filesDir, "transfers.json")
    private val queue = TransferQueue(
        serverFor = { id -> model.store.sites.firstOrNull { it.id == id }?.let { RemoteFiles.of(it) } },
        changed = ::changed,
        arrived = { t, path -> main.post { arrived(t, path) } },
    )

    var state by mutableStateOf(Transfers())
        private set

    @Volatile private var latest = Transfers()
    private val show = Runnable { shown(latest) }
    private var saving: Job? = null
    private var savedShape: Any? = null
    private var downloads = 0
    private var uploads = 0

    /** Until the list from last time is back, nothing may be written over it. */
    private val loaded: Job = model.scope.launch {
        val before = withContext(Dispatchers.IO) { runCatching { read() }.getOrNull() }
        if (before != null && before.items.isNotEmpty()) queue.restore(before)
    }

    /** The app came to the front. What was left from last time goes on, unless the person had paused it. */
    fun opened() {
        model.scope.launch {
            loaded.join()
            if (queue.now.items.isNotEmpty()) queue.wake()
        }
    }

    fun networkIsBack() = queue.wake()

    fun networkChanged() = queue.networkChanged()

    fun download(site: FtpSite, items: List<Entry>) = whenLoaded { queue.download(site, items, Phone.downloads) }

    fun upload(site: FtpSite, files: List<File>, remoteDir: String) = whenLoaded { queue.upload(site, files, remoteDir) }

    private fun whenLoaded(work: () -> Unit) {
        model.scope.launch {
            loaded.join()
            work()
        }
    }

    override fun pause() = queue.pause()

    override fun resume() = queue.resume()

    override fun retry(id: Long) = queue.retry(id)

    override fun remove(id: Long) = queue.remove(id)

    override fun removeAll() = queue.removeAll()

    /** Called from the queue's own thread, up to ten times a second. */
    private fun changed(now: Transfers) {
        latest = now
        main.removeCallbacks(show)
        main.post(show)
    }

    private fun shown(now: Transfers) {
        val before = state
        state = now
        if (now.isBusy) TransferService.start(model.app, now) else TransferService.stop(model.app)
        // How far a file is need not be kept: that is read from the half-made file itself.
        val running = now.running
        val shape = listOf(now.items.size, now.isPaused, now.failed, running?.id, running?.target, now.finished)
        if (shape != savedShape) {
            savedShape = shape
            save()
        }
        if (before.isBusy && !now.isBusy && !now.isPaused) finished(now)
    }

    private fun finished(now: Transfers) {
        val said = listOfNotNull(
            if (downloads > 0) "${files(downloads)} saved in Download/Paalam." else null,
            if (uploads > 0) "${files(uploads)} uploaded." else null,
            if (now.failed > 0) "${files(now.failed)} didn't arrive." else null,
        )
        downloads = 0
        uploads = 0
        if (said.isNotEmpty()) model.message = said.joinToString(" ")
    }

    private fun files(n: Int) = if (n == 1) "1 file" else "$n files"

    private fun arrived(t: Transfer, path: String) {
        Log.i("Paalam", "Arrived: ${if (t.isDownload) "download" else "upload"} of ${t.size} bytes")
        if (t.isDownload) {
            downloads++
            model.added(File(path))
        } else {
            uploads++
            model.remote.arrivedIn(t.siteId, t.remote)
        }
    }

    private fun save() {
        if (saving?.isActive == true) return
        saving = model.scope.launch {
            // Many small files finish in a second; one write is enough for them.
            delay(700)
            val now = latest
            withContext(Dispatchers.IO) { runCatching { write(now) } }
            val again = latest
            if (again.items.size != now.items.size || again.running?.target != now.running?.target || again.isPaused != now.isPaused) {
                saving = null
                save()
            }
        }
    }

    private fun write(now: Transfers) {
        val list = JSONArray()
        now.items.forEach {
            list.put(
                JSONObject().put("id", it.id).put("site", it.siteId).put("siteName", it.siteName).put("down", it.isDownload).put("name", it.name)
                    .put("folder", it.isFolder).put("remote", it.remote).put("local", it.local).put("size", it.size).put("modified", it.modified)
                    .put("target", it.target).put("done", it.done).put("failed", it.state == TransferState.FAILED).put("error", it.error.orEmpty())
                    .put("lost", it.isLost).put("depth", it.depth),
            )
        }
        val part = File(file.path + ".new")
        part.writeText(JSONObject().put("paused", now.isPaused).put("finished", now.finished).put("items", list).toString())
        part.renameTo(file)
    }

    private fun read(): Transfers? {
        if (!file.isFile) return null
        val all = JSONObject(file.readText())
        val list = all.getJSONArray("items")
        return Transfers(
            (0 until list.length()).map {
                val o = list.getJSONObject(it)
                Transfer(
                    o.getLong("id"), o.getString("site"), o.getString("siteName"), o.getBoolean("down"), o.getString("name"), o.getBoolean("folder"),
                    o.getString("remote"), o.getString("local"), o.getLong("size"), o.getLong("modified"), o.getString("target"), o.getLong("done"),
                    if (o.getBoolean("failed")) TransferState.FAILED else TransferState.WAITING, o.getString("error").ifEmpty { null }, o.getBoolean("lost"), o.getInt("depth"),
                )
            },
            all.getBoolean("paused"), all.getInt("finished"),
        )
    }

    /** Android has no more background hours for the app today. */
    fun outOfTime() {
        queue.pause()
        model.message = "Transfers paused: Android lets an app copy for 6 hours a day in the background. Tap Resume to go on."
    }
}
