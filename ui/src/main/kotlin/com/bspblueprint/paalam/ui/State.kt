package com.bspblueprint.paalam.ui

import com.bspblueprint.paalam.core.Entry
import com.bspblueprint.paalam.core.FtpSite
import com.bspblueprint.paalam.core.Kind
import com.bspblueprint.paalam.core.Sort

enum class Tab { FILES, FTP, SHARE, SETTINGS }

/** A long job (copy, move, download) shown with a bar and a stop button. */
data class JobState(val title: String, val name: String = "", val done: Long = 0, val total: Long = 0, /** A job measured in percent instead of bytes. */ val percent: Int? = null)

/** What the person is asked before a video is made smaller. */
data class ShrinkAsk(val title: String, val lines: List<Pair<String, String>>, val note: String, /** False when there is nothing to do. */ val canStart: Boolean, /** True while the videos are still being read. */ val reading: Boolean = false, /** How much quality to keep: the names to pick from, and the one picked. */ val choices: List<String> = emptyList(), val chosen: Int = 0)

data class Crumb(val label: String, val path: String)

data class BrowserState(
    val title: String,
    val crumbs: List<Crumb> = emptyList(),
    /** Null while the list is loading. */
    val entries: List<Entry>? = null,
    val selected: Set<String> = emptySet(),
    val grid: Boolean = false,
    val sort: Sort = Sort(),
    /** Null when search is closed. */
    val query: String? = null,
    val error: String? = null,
    /** Words for the paste bar, such as "2 items to copy", or null. */
    val clipboard: String? = null,
    val remote: Boolean = false,
    /** True while picking files to upload to an FTP server. */
    val picking: Boolean = false,
    /** The question to ask while choosing a folder to share, or null. */
    val pickingFolder: String? = null,
    /** A list by kind (all videos) has no folder to create things in. */
    val canCreate: Boolean = true,
)

interface BrowserActions {
    fun open(e: Entry) {}
    fun toggle(e: Entry) {}
    fun clearSelection() {}
    fun selectAll() {}
    fun back() {}
    fun crumb(path: String) {}
    fun sort(sort: Sort) {}
    fun grid(on: Boolean) {}
    fun search(query: String?) {}
    fun refresh() {}
    fun newFolder(name: String) {}
    fun rename(e: Entry, name: String) {}
    fun delete(items: List<Entry>) {}
    fun copy(items: List<Entry>) {}
    fun move(items: List<Entry>) {}
    fun paste() {}
    fun cancelPaste() {}
    fun share(items: List<Entry>) {}
    fun zip(items: List<Entry>) {}
    fun unzip(e: Entry) {}
    fun download(items: List<Entry>) {}
    fun upload() {}
    fun sendPicked() {}
    fun pickFolder() {}
    fun openWith(e: Entry) {}
    fun shrink(items: List<Entry>) {}
    fun edit(e: Entry) {}
}

data class Volume(val name: String, val path: String, val total: Long, val free: Long)

data class Category(val kind: Kind, val label: String, val count: Int, val bytes: Long)

data class HomeState(
    val hasAccess: Boolean = true,
    val volumes: List<Volume> = emptyList(),
    val categories: List<Category> = emptyList(),
    /** Words such as "Sharing to TV", or null when both servers are off. */
    val sharing: String? = null,
)

interface HomeActions {
    fun grantAccess() {}
    fun openFolder(path: String) {}
    fun openCategory(kind: Kind) {}
    fun openDownloads() {}
    fun openSharing() {}
}

data class FtpState(val sites: List<FtpSite> = emptyList(), val connecting: String? = null, val error: String? = null)

interface FtpActions {
    fun connect(index: Int) {}
    fun save(index: Int?, site: FtpSite) {}
    fun remove(index: Int) {}
}

data class TvFolder(val name: String, val path: String, val on: Boolean)

/** One network that others can reach the phone on, with the addresses to use there. */
data class Reach(
    /** "Wi-Fi", "its hotspot" or "cable". */
    val network: String,
    val host: String,
    /** For a TV that can't find the phone by itself; null while TV sharing is off. */
    val playlistUrl: String? = null,
    val ftpUrl: String? = null,
    /** The web pages with the same folders as the TV sees; null while TV sharing is off. */
    val webUrl: String? = null,
)

data class ShareState(
    /** Empty when the phone is on no Wi-Fi and its hotspot is off. Sharing that is on then waits for one. */
    val reach: List<Reach> = emptyList(),
    val dlnaOn: Boolean = false,
    /** A VPN is on, which can stop other devices from reaching the phone. */
    val vpn: Boolean = false,
    val folders: List<TvFolder> = emptyList(),
    val photos: Boolean = false,
    val ftpOn: Boolean = false,
    /** The name of the one folder a PC can reach, or null for all files. */
    val ftpFolder: String? = null,
    val ftpUser: String = "paalam",
    val ftpPassword: String = "",
    val readOnly: Boolean = true,
    val error: String? = null,
)

interface ShareActions {
    fun dlna(on: Boolean) {}
    fun folder(path: String, on: Boolean) {}
    fun addFolder() {}
    fun photos(on: Boolean) {}
    fun ftp(on: Boolean) {}
    fun readOnly(on: Boolean) {}
    fun credentials(user: String, password: String) {}
    fun newPassword() {}
    fun chooseFtpFolder() {}
    fun allFtpFiles() {}
    fun copyAddress(url: String) {}
}

data class SettingsState(
    val showHidden: Boolean = false,
    val version: String = "",
    val updateStatus: String = "",
    /** "Check for updates", "Download 1.0.4", or null while busy. */
    val updateButton: String? = "Check for updates",
    val hasToken: Boolean = false,
)

interface SettingsActions {
    fun showHidden(on: Boolean) {}
    fun update() {}
    fun token(value: String) {}
}
