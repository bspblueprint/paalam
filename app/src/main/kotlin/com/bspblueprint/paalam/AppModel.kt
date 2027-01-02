package com.bspblueprint.paalam

import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bspblueprint.paalam.core.Cancelled
import com.bspblueprint.paalam.core.Entry
import com.bspblueprint.paalam.core.Kind
import com.bspblueprint.paalam.core.Progress
import com.bspblueprint.paalam.media.Shrinker
import com.bspblueprint.paalam.ui.Category
import com.bspblueprint.paalam.ui.HomeActions
import com.bspblueprint.paalam.ui.HomeState
import com.bspblueprint.paalam.ui.JobState
import com.bspblueprint.paalam.ui.SettingsActions
import com.bspblueprint.paalam.ui.SettingsState
import com.bspblueprint.paalam.ui.Tab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Everything the screens show. It lives as long as the app, so turning the phone loses nothing. */
class AppModel(val app: Application) : HomeActions, SettingsActions {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val store = Store(app)
    private val main = Handler(Looper.getMainLooper())

    var tab by mutableStateOf(Tab.FILES)
    var message by mutableStateOf<String?>(null)
    var job by mutableStateOf<JobState?>(null)
        private set
    private var progress: Progress? = null

    var home by mutableStateOf(HomeState(hasAccess = false))
        private set
    var allFiles: List<Entry> = emptyList()
        private set

    var settings by mutableStateOf(SettingsState(version = BuildConfig.VERSION_NAME, showHidden = store.showHidden, hasToken = store.token.isNotEmpty()))
        private set

    val files = LocalBrowser(this)
    val remote = RemoteBrowser(this)
    val sharing = SharingController(this)
    val shrinker = Shrinker(this)
    val transfers = TransferController(this)

    /** Runs one long job at a time, with a progress bar and a Stop button. */
    fun runJob(title: String, done: String?, work: (Progress) -> Unit, after: () -> Unit = {}) {
        if (progress != null) {
            message = "Please wait for the current job to finish"
            return
        }
        lateinit var p: Progress
        p = Progress { d, t, n -> main.post { if (progress === p) job = JobState(title, n, d, t) } }
        progress = p
        job = JobState(title)
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { work(p) } }
            progress = null
            job = null
            message = result.fold(
                onSuccess = { done },
                onFailure = { if (it is Cancelled) "Stopped" else it.message ?: "That didn't work" },
            )
            after()
        }
    }

    fun cancelJob() {
        progress?.cancelled = true
    }

    /** Called when the app comes to the front: the permission, the storage and the network may have changed. */
    fun resume() {
        val access = Phone.hasAccess(app)
        val gained = access && !home.hasAccess
        home = home.copy(hasAccess = access)
        sharing.refresh()
        if (access) {
            refreshHome()
            if (gained) files.refresh()
        }
    }

    /** A new file was written: tell Android, then bring the lists up to date. */
    fun added(file: File) {
        Phone.rescan(app, listOf(file.path))
        files.refresh()
        scope.launch {
            delay(1500)
            refreshHome().join()
            files.refresh()
        }
    }

    /** These are gone from the phone, though Android's own list may still name them. */
    fun forget(paths: Set<String>) {
        allFiles = allFiles.filter { it.path !in paths }
    }

    init {
        scope.launch(Dispatchers.IO) { runCatching { Phone.tidy(app) } }
    }

    fun refreshHome(): Job =
        scope.launch {
            val volumes = withContext(Dispatchers.IO) { Phone.volumes(app) }
            home = home.copy(volumes = volumes, categories = home.categories.ifEmpty { categories(null) })
            allFiles = withContext(Dispatchers.IO) { runCatching { Phone.allFiles(app) }.getOrDefault(emptyList()) }
            home = home.copy(categories = categories(allFiles))
        }

    private fun categories(files: List<Entry>?): List<Category> {
        val byKind = files?.groupBy { it.kind }
        return listOf(Kind.IMAGE to "Images", Kind.VIDEO to "Videos", Kind.AUDIO to "Audio", Kind.DOCUMENT to "Docs", Kind.ARCHIVE to "Archives", Kind.APK to "APKs")
            .map { (kind, label) ->
                val list = byKind?.get(kind).orEmpty()
                Category(kind, label, if (byKind == null) -1 else list.size, list.sumOf { it.size })
            }
    }

    fun sharingChanged(words: String?) {
        home = home.copy(sharing = words)
    }

    fun stopSharing() = sharing.stopAll()

    fun networkChanged() = sharing.networkChanged()

    override fun openFolder(path: String) {
        tab = Tab.FILES
        files.show(path)
    }

    override fun openCategory(kind: Kind) = files.show(kind)

    override fun openDownloads() {
        Phone.downloads.mkdirs()
        openFolder(Phone.publicFolder(android.os.Environment.DIRECTORY_DOWNLOADS).path)
    }

    override fun openSharing() {
        tab = Tab.SHARE
    }

    override fun showHidden(on: Boolean) {
        store.showHidden = on
        settings = settings.copy(showHidden = on)
        files.refresh()
    }

    override fun token(value: String) {
        store.token = value
        settings = settings.copy(hasToken = value.isNotEmpty())
    }

    private var found: Release? = null
    private var downloaded: File? = null

    override fun update() {
        val file = downloaded
        val release = found
        val token = store.token
        scope.launch {
            try {
                when {
                    file != null -> install(file)
                    release != null -> {
                        settings = settings.copy(updateStatus = "Downloading ${release.version}…", updateButton = null)
                        val got = withContext(Dispatchers.IO) { Updater.download(app, release, token) }
                        downloaded = got
                        install(got)
                    }
                    else -> {
                        settings = settings.copy(updateStatus = "Checking…", updateButton = null)
                        val newest = withContext(Dispatchers.IO) { Updater.newest(token) }
                        settings = if (newest.number > BuildConfig.VERSION_CODE) {
                            found = newest
                            settings.copy(updateStatus = "Version ${newest.version} is ready.", updateButton = "Download and install")
                        } else {
                            settings.copy(updateStatus = "You have the newest version.", updateButton = "Check for updates")
                        }
                    }
                }
            } catch (e: Exception) {
                updateFailed(e.message ?: "Couldn't reach GitHub")
            }
        }
    }

    private fun install(file: File) {
        val asked = Updater.install(app, file)
        settings = settings.copy(
            updateStatus = if (asked) "Android will ask you to install it." else "Allow installs from Paalam, then tap Install.",
            updateButton = "Install",
        )
    }

    fun updateFailed(why: String) {
        found = null
        downloaded = null
        settings = settings.copy(updateStatus = why, updateButton = "Check for updates")
    }
}
