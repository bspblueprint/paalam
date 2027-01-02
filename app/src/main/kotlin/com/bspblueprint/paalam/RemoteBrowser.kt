package com.bspblueprint.paalam

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bspblueprint.paalam.core.Entry
import com.bspblueprint.paalam.core.FtpSite
import com.bspblueprint.paalam.core.RemoteFiles
import com.bspblueprint.paalam.core.SftpRemote
import com.bspblueprint.paalam.core.Sort
import com.bspblueprint.paalam.core.sortedFor
import com.bspblueprint.paalam.ui.BrowserActions
import com.bspblueprint.paalam.ui.BrowserState
import com.bspblueprint.paalam.ui.Crumb
import com.bspblueprint.paalam.ui.FtpActions
import com.bspblueprint.paalam.ui.FtpState
import com.bspblueprint.paalam.ui.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Saved servers, and the folders of the one that is connected. */
class RemoteBrowser(private val model: AppModel) : BrowserActions, FtpActions {
    var sites by mutableStateOf(FtpState(model.store.sites))
        private set
    var state by mutableStateOf<BrowserState?>(null)
        private set
    private var server: RemoteFiles? = null
    private var label = ""
    private var home = "/"
    private var path = "/"

    override fun connect(index: Int) {
        val site = sites.sites.getOrNull(index) ?: return
        if (sites.connecting != null) return
        sites = sites.copy(connecting = site.label, error = null)
        model.scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val remote = RemoteFiles.of(site)
                    remote.connect()
                    remote to remote.home()
                }
            }
            result.onSuccess { (remote, start) ->
                server = remote
                label = site.label
                home = start
                sites = sites.copy(connecting = null)
                if (remote.hostKey != site.hostKey && sites.sites.getOrNull(index) == site) {
                    save(index, site.copy(hostKey = remote.hostKey))
                    model.message = "First visit to ${site.label}. Its identity is ${SftpRemote.fingerprint(remote.hostKey)}. Paalam warns you if it ever changes."
                }
                go(start)
            }.onFailure {
                sites = sites.copy(connecting = null, error = "Couldn't connect to ${site.label}: ${it.message ?: "no answer"}")
            }
        }
    }

    override fun save(index: Int?, site: FtpSite) {
        val list = sites.sites.toMutableList()
        if (index == null) list += site else list[index] = site
        model.store.sites = list
        sites = sites.copy(sites = list, error = null)
    }

    override fun remove(index: Int) {
        val list = sites.sites.filterIndexed { i, _ -> i != index }
        model.store.sites = list
        sites = sites.copy(sites = list)
    }

    private fun go(to: String) {
        path = to
        var walked = ""
        val crumbs = listOf(Crumb(label, "/")) + to.split('/').filter { it.isNotEmpty() }.map {
            walked = "$walked/$it"
            Crumb(it, walked)
        }
        state = BrowserState(
            title = crumbs.last().label, crumbs = crumbs, remote = true,
            grid = model.store.grid, sort = model.store.sort,
        )
        refresh()
    }

    /** Runs a command on the server, then lists the folder again. A dropped connection is opened once more. */
    private fun command(work: (RemoteFiles) -> Unit) {
        val remote = server ?: return
        val where = path
        model.scope.launch {
            val result = withContext(Dispatchers.IO) {
                var failure: Throwable? = runCatching { work(remote) }.exceptionOrNull()
                var list = runCatching { remote.list(where, model.store.sort) }
                if (list.isFailure) {
                    list = runCatching {
                        remote.connect()
                        remote.list(where, model.store.sort)
                    }
                }
                if (failure == null) failure = list.exceptionOrNull()
                list to failure
            }
            val s = state ?: return@launch
            if (path != where) return@launch
            val (list, failure) = result
            if (failure != null) model.message = failure.message ?: "The server didn't answer"
            state = list.fold(
                onSuccess = { s.copy(entries = it, error = null, selected = emptySet()) },
                onFailure = { s.copy(entries = emptyList(), error = it.message ?: "The server didn't answer") },
            )
        }
    }

    override fun refresh() = command { }

    override fun open(e: Entry) {
        if (e.isFolder) go(e.path) else download(listOf(e))
    }

    override fun back() {
        val s = state ?: return
        when {
            s.selected.isNotEmpty() -> clearSelection()
            path == "/" || path == home -> disconnect()
            else -> go(path.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" })
        }
    }

    fun disconnect() {
        val remote = server
        server = null
        state = null
        if (remote != null) model.scope.launch(Dispatchers.IO) { remote.close() }
    }

    override fun crumb(path: String) = go(path)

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

    override fun newFolder(name: String) = command { it.mkdir(path, name) }

    override fun rename(e: Entry, name: String) = command { it.rename(e, name) }

    override fun delete(items: List<Entry>) {
        val remote = server ?: return
        clearSelection()
        model.runJob("Deleting on the server", "Deleted", { p -> remote.delete(items, p) }) { refresh() }
    }

    override fun download(items: List<Entry>) {
        val remote = server ?: return
        clearSelection()
        val into = Phone.downloads
        model.runJob("Downloading", "Saved in Download/Paalam", { p -> remote.download(items, into, p) }) {
            Phone.rescan(model.app, into.listFiles()?.filter { it.isFile }?.map { it.path }.orEmpty())
        }
    }

    override fun upload() {
        model.tab = Tab.FILES
        model.files.startPicking(Pick.UPLOAD)
    }

    fun upload(files: List<File>) {
        val remote = server ?: return
        val where = path
        if (files.isEmpty()) return
        model.runJob("Uploading", "Uploaded", { p -> remote.upload(files, where, p) }) { refresh() }
    }
}
