package com.bspblueprint.paalam

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bspblueprint.paalam.core.Entry
import com.bspblueprint.paalam.core.FileOps
import com.bspblueprint.paalam.core.Kind
import com.bspblueprint.paalam.core.Sort
import com.bspblueprint.paalam.media.EditActivity
import com.bspblueprint.paalam.media.Pictures
import com.bspblueprint.paalam.media.Player
import com.bspblueprint.paalam.core.sortedFor
import com.bspblueprint.paalam.ui.BrowserActions
import com.bspblueprint.paalam.ui.BrowserState
import com.bspblueprint.paalam.ui.Crumb
import com.bspblueprint.paalam.ui.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Place {
    data class Folder(val path: String) : Place
    data class ByKind(val kind: Kind) : Place
}

/** Why the person is choosing something in the file browser on behalf of another screen. */
enum class Pick { UPLOAD, TV_FOLDER, PC_FOLDER }

/** The files on the phone. */
class LocalBrowser(private val model: AppModel) : BrowserActions {
    private var place: Place? = null
    var state by mutableStateOf<BrowserState?>(null)
        private set
    var pick by mutableStateOf<Pick?>(null)
        private set
    private var clipboard: List<Entry> = emptyList()
    private var moving = false
    private var loading: Job? = null
    private var returnTo: Place? = null

    fun show(path: String) = go(Place.Folder(path))

    fun show(kind: Kind) = go(Place.ByKind(kind))

    fun startPicking(why: Pick) {
        returnTo = place
        pick = why
        go(Place.Folder(Phone.internal.path))
    }

    private fun endPicking() {
        pick = null
        val back = returnTo
        if (back == null) close() else go(back)
    }

    private fun close() {
        loading?.cancel()
        place = null
        state = null
        model.refreshHome()
    }

    private fun go(to: Place) {
        place = to
        state = BrowserState(
            title = title(to),
            crumbs = crumbs(to),
            grid = model.store.grid,
            sort = model.store.sort,
            clipboard = clipboardWords(),
            picking = pick == Pick.UPLOAD,
            pickingFolder = when (pick) {
                Pick.TV_FOLDER -> "Show this folder on the TV?"
                Pick.PC_FOLDER -> "Let the PC reach this folder?"
                else -> null
            },
            canCreate = to is Place.Folder,
        )
        load()
    }

    private fun volumeFor(path: String) = model.home.volumes.firstOrNull { path == it.path || path.startsWith(it.path + "/") }

    private fun title(p: Place): String = when (p) {
        is Place.ByKind -> model.home.categories.firstOrNull { it.kind == p.kind }?.label ?: "Files"
        is Place.Folder -> volumeFor(p.path)?.takeIf { it.path == p.path }?.name ?: File(p.path).name
    }

    private fun crumbs(p: Place): List<Crumb> {
        if (p !is Place.Folder) return emptyList()
        val volume = volumeFor(p.path) ?: return emptyList()
        var path = volume.path
        return listOf(Crumb(volume.name, path)) + p.path.removePrefix(volume.path).split('/').filter { it.isNotEmpty() }.map {
            path = "$path/$it"
            Crumb(it, path)
        }
    }

    private fun load() {
        val where = place ?: return
        loading?.cancel()
        loading = model.scope.launch {
            if (where is Place.ByKind && state?.entries == null) showAtOnce(where.kind)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    when (where) {
                        is Place.Folder -> {
                            val list = FileOps.list(File(where.path), model.store.showHidden, model.store.sort)
                            if (pick == Pick.TV_FOLDER || pick == Pick.PC_FOLDER) list.filter { it.isFolder } else list
                        }
                        is Place.ByKind -> present(where.kind)
                    }
                }
            }
            val s = state ?: return@launch
            if (where is Place.ByKind && result.getOrNull() == s.entries) return@launch
            state = result.fold(
                onSuccess = { list -> s.copy(entries = list, error = null, selected = s.selected.intersect(list.map { it.path }.toSet())) },
                onFailure = { s.copy(entries = emptyList(), error = it.message ?: "Can't open this folder") },
            )
        }
    }

    /** Shows what Android has on its list, without waiting to check that each of thousands of files is still there. */
    private suspend fun showAtOnce(kind: Kind) {
        val started = SystemClock.elapsedRealtime()
        val list = withContext(Dispatchers.IO) {
            runCatching {
                model.allFiles.filter { it.kind == kind }.ifEmpty { Phone.allFiles(model.app, kind) }.sortedFor(model.store.sort)
            }.getOrDefault(emptyList())
        }
        if (list.isEmpty()) return
        state = state?.copy(entries = list, error = null)
        Log.i("Paalam", "Listed ${list.size} of $kind in ${SystemClock.elapsedRealtime() - started} ms")
    }

    /** The same list with files that are gone taken out. This is the slow part, so it runs behind the list on screen. */
    private fun present(kind: Kind): List<Entry> {
        val started = SystemClock.elapsedRealtime()
        val all = model.allFiles.filter { it.kind == kind }.ifEmpty { Phone.allFiles(model.app, kind) }
        val (there, gone) = all.partition { File(it.path).exists() }
        if (gone.isNotEmpty()) model.scope.launch { model.forget(gone.map { it.path }.toSet()) }
        Log.i("Paalam", "Checked ${all.size} of $kind in ${SystemClock.elapsedRealtime() - started} ms")
        return there.sortedFor(model.store.sort)
    }

    override fun refresh() {
        if (place != null) load()
    }

    override fun open(e: Entry) {
        if (e.isFolder) {
            go(Place.Folder(e.path))
        } else if (pick == null) {
            if (e.kind == Kind.VIDEO || e.kind == Kind.IMAGE) openHere(e) else openWith(e)
        }
    }

    /** Plays the video or shows the picture here. Next and previous step through the others of its kind in the same list. */
    private fun openHere(e: Entry) {
        val same = state?.entries.orEmpty().filter { it.kind == e.kind }.map { it.path }
        val opened = if (e.kind == Kind.VIDEO) Player.open(model.app, same, e.path) else Pictures.open(model.app, same, e.path)
        if (!opened) openWith(e)
    }

    override fun openWith(e: Entry) {
        if (!Phone.open(model.app, File(e.path))) model.message = "No app on this phone opens ${e.name}"
    }

    override fun edit(e: Entry) {
        if (!EditActivity.open(model.app, e.path)) model.message = "Couldn't open the editor"
    }

    override fun shrink(items: List<Entry>) {
        clearSelection()
        model.shrinker.propose(items.map { File(it.path) })
    }

    override fun back() {
        val s = state ?: return
        val where = place
        when {
            s.selected.isNotEmpty() -> clearSelection()
            s.query != null -> search(null)
            where is Place.Folder && volumeFor(where.path)?.path != where.path && File(where.path).parent != null -> go(Place.Folder(File(where.path).parent!!))
            pick != null -> endPicking()
            else -> close()
        }
    }

    override fun crumb(path: String) = go(Place.Folder(path))

    override fun toggle(e: Entry) {
        val s = state ?: return
        state = s.copy(selected = if (e.path in s.selected) s.selected - e.path else s.selected + e.path)
    }

    override fun clearSelection() {
        state = state?.copy(selected = emptySet())
    }

    override fun selectAll() {
        val s = state ?: return
        state = s.copy(selected = s.entries.orEmpty().map { it.path }.toSet())
    }

    override fun sort(sort: Sort) {
        model.store.sort = sort
        state = state?.let { it.copy(sort = sort, entries = it.entries?.sortedFor(sort)) }
    }

    override fun grid(on: Boolean) {
        model.store.grid = on
        state = state?.copy(grid = on)
    }

    override fun search(query: String?) {
        val s = state ?: return
        state = s.copy(query = query, selected = emptySet())
        val where = place
        loading?.cancel()
        if (query.isNullOrBlank()) {
            load()
            return
        }
        loading = model.scope.launch {
            delay(300)
            val found = withContext(Dispatchers.IO) {
                when (where) {
                    is Place.Folder -> FileOps.search(File(where.path), query, model.store.showHidden, stop = { state?.query != query })
                    is Place.ByKind -> model.allFiles.filter { it.kind == where.kind && it.name.contains(query, ignoreCase = true) }
                    null -> emptyList()
                }.sortedFor(model.store.sort)
            }
            if (state?.query == query) state = state?.copy(entries = found, error = null)
        }
    }

    private fun changed(paths: List<String>) {
        Phone.rescan(model.app, paths)
        refresh()
    }

    private fun quick(work: () -> List<File>) {
        model.scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(work) }
            result.onFailure { model.message = it.message ?: "That didn't work" }
            changed(result.getOrDefault(emptyList()).map { it.path })
        }
    }

    override fun newFolder(name: String) {
        val where = place as? Place.Folder ?: return
        quick { listOf(FileOps.mkdir(File(where.path), name)) }
    }

    override fun rename(e: Entry, name: String) = quick {
        val old = File(e.path)
        listOf(old, FileOps.rename(old, name))
    }

    override fun delete(items: List<Entry>) {
        clearSelection()
        val touched = items.map { it.path }
        model.runJob("Deleting", "Deleted", { p -> FileOps.delete(items.map { File(it.path) }, p) }) { changed(touched) }
    }

    override fun copy(items: List<Entry>) = remember(items, move = false)

    override fun move(items: List<Entry>) = remember(items, move = true)

    private fun remember(items: List<Entry>, move: Boolean) {
        clipboard = items
        moving = move
        state = state?.copy(selected = emptySet(), clipboard = clipboardWords())
        model.message = "Open the folder to " + (if (move) "move" else "copy") + " into, then tap Paste here"
    }

    private fun clipboardWords(): String? {
        if (clipboard.isEmpty()) return null
        val what = if (clipboard.size == 1) clipboard[0].name.let { if (it.length > 18) it.take(17) + "…" else it } else "${clipboard.size} items"
        return "$what to " + if (moving) "move" else "copy"
    }

    override fun paste() {
        val where = place as? Place.Folder ?: return
        val sources = clipboard.map { File(it.path) }
        if (sources.isEmpty()) return
        val move = moving
        val made = ArrayList<String>()
        model.message = null
        clipboard = emptyList()
        state = state?.copy(clipboard = null)
        model.runJob(if (move) "Moving" else "Copying", if (move) "Moved" else "Copied", { p ->
            val into = File(where.path)
            val result = if (move) FileOps.move(sources, into, p) else FileOps.copy(sources, into, p)
            made += result.map { it.path }
            if (move) made += sources.map { it.path }
        }) { changed(made) }
    }

    override fun cancelPaste() {
        if (pick != null) {
            endPicking()
            return
        }
        clipboard = emptyList()
        state = state?.copy(clipboard = null)
    }

    override fun share(items: List<Entry>) {
        clearSelection()
        if (!Phone.share(model.app, items.map { File(it.path) })) model.message = "Couldn't share these files"
    }

    override fun zip(items: List<Entry>) {
        val folder = (place as? Place.Folder)?.let { File(it.path) } ?: File(items.first().path).parentFile ?: return
        val name = (if (items.size == 1) items[0].name.substringBeforeLast('.') else folder.name) + ".zip"
        val made = ArrayList<String>()
        model.runJob("Compressing", "Zip made", { p -> made += FileOps.zip(items.map { File(it.path) }, folder, name, p).path }) { changed(made) }
    }

    override fun unzip(e: Entry) {
        val archive = File(e.path)
        val folder = archive.parentFile ?: return
        model.runJob("Unzipping", "Unzipped", { p -> FileOps.unzip(archive, folder, p) }) { refresh() }
    }

    override fun sendPicked() {
        val s = state ?: return
        val chosen = s.entries.orEmpty().filter { it.path in s.selected }.map { File(it.path) }
        endPicking()
        model.tab = Tab.FTP
        model.remote.upload(chosen)
    }

    override fun pickFolder() {
        val where = place as? Place.Folder ?: return
        val why = pick
        endPicking()
        model.tab = Tab.SHARE
        if (why == Pick.PC_FOLDER) model.sharing.ftpFolder(where.path) else model.sharing.added(where.path)
    }
}
