@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.bspblueprint.paalam.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bspblueprint.paalam.core.Entry
import com.bspblueprint.paalam.core.Kind
import com.bspblueprint.paalam.core.Sort
import com.bspblueprint.paalam.core.SortBy
import com.bspblueprint.paalam.core.formatSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface Ask {
    data object NewFolder : Ask
    data class Rename(val entry: Entry) : Ask
    data class Delete(val items: List<Entry>) : Ask
    data class Details(val entry: Entry) : Ask
}

private fun date(millis: Long, pattern: String = "d MMM yyyy"): String =
    if (millis <= 0) "" else SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))

private fun subtitle(e: Entry): String {
    val main = when {
        !e.isFolder -> formatSize(e.size)
        e.children == 1 -> "1 item"
        e.children >= 0 -> "${e.children} items"
        else -> "Folder"
    }
    val day = date(e.modified)
    return if (day.isEmpty()) main else "$main · $day"
}

@Composable
fun BrowserScreen(state: BrowserState, actions: BrowserActions, modifier: Modifier = Modifier) {
    var ask by remember { mutableStateOf<Ask?>(null) }
    val selection = state.entries.orEmpty().filter { it.path in state.selected }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (state.selected.isNotEmpty()) SelectionBar(state, actions) else TitleBar(state, actions) { ask = Ask.NewFolder }
            if (state.query == null && state.crumbs.size > 1 && state.selected.isEmpty()) Crumbs(state.crumbs, actions)

            Box(Modifier.weight(1f)) {
                val entries = state.entries
                when {
                    state.error != null -> EmptyState(Icons.Rounded.ErrorOutline, "That didn't work", state.error) {
                        OutlinedButton(onClick = actions::refresh) { Text("Try again") }
                    }
                    entries == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    entries.isEmpty() -> EmptyState(
                        Icons.Rounded.FolderOpen,
                        if (state.query != null) "No matches" else "Nothing here yet",
                        if (state.query != null) "Try another part of the name." else "This folder is empty.",
                    )
                    state.grid -> Grid(state, entries, actions)
                    else -> Rows(state, entries, actions) { ask = it }
                }
            }

            when {
                state.pickingFolder != null -> BottomStrip(state.pickingFolder, "Choose", Icons.Rounded.Check, state.canCreate, actions::cancelPaste, actions::pickFolder)
                state.picking -> BottomStrip("${state.selected.size} chosen", "Upload", Icons.Rounded.Upload, state.selected.isNotEmpty(), actions::cancelPaste, actions::sendPicked)
                state.selected.isNotEmpty() -> SelectionActions(state, selection, actions) { ask = it }
                state.clipboard != null -> BottomStrip(state.clipboard, "Paste here", Icons.Rounded.ContentPaste, state.canCreate, actions::cancelPaste, actions::paste)
            }
        }
        if (state.remote && state.selected.isEmpty() && state.entries != null) {
            ExtendedFloatingActionButton(
                onClick = actions::upload,
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                icon = { Icon(Icons.Rounded.Upload, "Upload") },
                text = { Text("Upload") },
            )
        }
    }

    when (val a = ask) {
        null -> Unit
        Ask.NewFolder -> NameDialog("New folder", "", "Create", { ask = null }) { actions.newFolder(it) }
        is Ask.Rename -> NameDialog("Rename", a.entry.name, "Rename", { ask = null }) { actions.rename(a.entry, it) }
        is Ask.Delete -> ConfirmDialog(
            if (a.items.size == 1) "Delete ${a.items[0].name}?" else "Delete ${a.items.size} items?",
            (if (state.remote) "This removes them from the server." else "This removes them from the phone.") + " It can't be undone.",
            "Delete", { ask = null },
        ) { actions.delete(a.items) }
        is Ask.Details -> InfoDialog(
            a.entry.name,
            listOfNotNull(
                "Type" to (if (a.entry.isFolder) "Folder" else a.entry.kind.name.lowercase().replaceFirstChar { it.uppercase() }),
                if (a.entry.isFolder) null else "Size" to formatSize(a.entry.size),
                "Changed" to date(a.entry.modified, "d MMM yyyy, h:mm a"),
                "Path" to a.entry.path,
            ),
        ) { ask = null }
    }
}

@Composable
private fun TitleBar(state: BrowserState, actions: BrowserActions, onNewFolder: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = actions::back) { Icon(Icons.Rounded.ArrowBack, "Back") }
        val query = state.query
        if (query != null) {
            OutlinedTextField(
                query, { actions.search(it) }, Modifier.weight(1f),
                placeholder = { Text("Search in ${state.title}") }, singleLine = true, shape = CircleShape,
            )
            IconButton(onClick = { actions.search(null) }) { Icon(Icons.Rounded.Close, "Close search") }
        } else {
            Text(state.title, Modifier.weight(1f).padding(horizontal = 4.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!state.remote) IconButton(onClick = { actions.search("") }) { Icon(Icons.Rounded.Search, "Search") }
            IconButton(onClick = { actions.grid(!state.grid) }) {
                Icon(if (state.grid) Icons.Rounded.ViewList else Icons.Rounded.GridView, if (state.grid) "Show as list" else "Show as grid")
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.Sort, "Sort and more") }
                DropdownMenu(menu, { menu = false }) {
                    SortBy.values().forEach { by ->
                        val on = state.sort.by == by
                        DropdownMenuItem(
                            text = { Text(sortLabel(by) + if (on) (if (state.sort.ascending) "  ↑" else "  ↓") else "") },
                            leadingIcon = { if (on) Icon(Icons.Rounded.Check, null) },
                            onClick = { menu = false; actions.sort(Sort(by, if (on) !state.sort.ascending else by == SortBy.NAME || by == SortBy.TYPE)) },
                        )
                    }
                    if (state.canCreate) {
                        DropdownMenuItem(text = { Text("New folder") }, leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null) }, onClick = { menu = false; onNewFolder() })
                    }
                    DropdownMenuItem(text = { Text("Refresh") }, leadingIcon = { Icon(Icons.Rounded.Refresh, null) }, onClick = { menu = false; actions.refresh() })
                }
            }
        }
    }
}

private fun sortLabel(by: SortBy) = when (by) {
    SortBy.NAME -> "Name"
    SortBy.DATE -> "Date"
    SortBy.SIZE -> "Size"
    SortBy.TYPE -> "Type"
}

@Composable
private fun SelectionBar(state: BrowserState, actions: BrowserActions) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = actions::clearSelection) { Icon(Icons.Rounded.Close, "Clear selection") }
            Text("${state.selected.size} selected", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = actions::selectAll) { Icon(Icons.Rounded.SelectAll, "Select all") }
        }
    }
}

@Composable
private fun Crumbs(crumbs: List<Crumb>, actions: BrowserActions) {
    val scroll = rememberScrollState(Int.MAX_VALUE)
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        crumbs.forEachIndexed { i, c ->
            val last = i == crumbs.lastIndex
            Text(
                c.label,
                Modifier.clip(RoundedCornerShape(8.dp))
                    .background(if (last) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                    .clickable { actions.crumb(c.path) }.padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
            if (!last) Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun Rows(state: BrowserState, entries: List<Entry>, actions: BrowserActions, onAsk: (Ask) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp, horizontal = 8.dp)) {
        items(entries, key = { it.path }) { e ->
            val chosen = e.path in state.selected
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                    .combinedClickable(
                        onClick = { if (state.selected.isEmpty() && (!state.picking || e.isFolder)) actions.open(e) else actions.toggle(e) },
                        onLongClick = { if (state.pickingFolder == null) actions.toggle(e) },
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (chosen) Tile(Icons.Rounded.Check, MaterialTheme.colorScheme.primary, 48.dp) else FileBadge(e, 48.dp, state.remote)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(e.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(subtitle(e), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                if (state.selected.isEmpty() && !state.picking && state.pickingFolder == null) EntryMenu(state, e, actions, onAsk)
            }
        }
    }
}

@Composable
private fun EntryMenu(state: BrowserState, e: Entry, actions: BrowserActions, onAsk: (Ask) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, "More for ${e.name}", tint = MaterialTheme.colorScheme.outline) }
        DropdownMenu(open, { open = false }) {
            fun close(run: () -> Unit): () -> Unit = { open = false; run() }
            if (state.remote) {
                DropdownMenuItem(text = { Text("Download") }, onClick = close { actions.download(listOf(e)) })
            } else {
                DropdownMenuItem(text = { Text("Copy") }, onClick = close { actions.copy(listOf(e)) })
                DropdownMenuItem(text = { Text("Move") }, onClick = close { actions.move(listOf(e)) })
                if (!e.isFolder) DropdownMenuItem(text = { Text("Share") }, onClick = close { actions.share(listOf(e)) })
                if (e.kind == Kind.VIDEO) {
                    DropdownMenuItem(text = { Text("Make smaller") }, onClick = close { actions.shrink(listOf(e)) })
                    DropdownMenuItem(text = { Text("Open with another app") }, onClick = close { actions.openWith(e) })
                }
                if (e.kind == Kind.IMAGE) {
                    if (!e.name.endsWith(".gif", ignoreCase = true)) DropdownMenuItem(text = { Text("Crop or make smaller") }, onClick = close { actions.edit(e) })
                    DropdownMenuItem(text = { Text("Open with another app") }, onClick = close { actions.openWith(e) })
                }
                if (e.kind == Kind.ARCHIVE && e.name.endsWith(".zip", ignoreCase = true)) DropdownMenuItem(text = { Text("Unzip") }, onClick = close { actions.unzip(e) })
                DropdownMenuItem(text = { Text("Compress to zip") }, onClick = close { actions.zip(listOf(e)) })
            }
            DropdownMenuItem(text = { Text("Rename") }, onClick = close { onAsk(Ask.Rename(e)) })
            DropdownMenuItem(text = { Text("Details") }, onClick = close { onAsk(Ask.Details(e)) })
            DropdownMenuItem(text = { Text("Delete") }, onClick = close { onAsk(Ask.Delete(listOf(e))) })
        }
    }
}

@Composable
private fun Grid(state: BrowserState, entries: List<Entry>, actions: BrowserActions) {
    LazyVerticalGrid(
        GridCells.Adaptive(108.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(entries, key = { it.path }) { e ->
            val chosen = e.path in state.selected
            Column(
                Modifier.clip(RoundedCornerShape(18.dp))
                    .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                    .combinedClickable(
                        onClick = { if (state.selected.isEmpty() && (!state.picking || e.isFolder)) actions.open(e) else actions.toggle(e) },
                        onLongClick = { if (state.pickingFolder == null) actions.toggle(e) },
                    )
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (chosen) Tile(Icons.Rounded.Check, MaterialTheme.colorScheme.primary, 88.dp) else FileBadge(e, 88.dp, state.remote)
                Text(e.name, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun SelectionActions(state: BrowserState, selection: List<Entry>, actions: BrowserActions, onAsk: (Ask) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            if (state.remote) {
                Action(Icons.Rounded.Download, "Download") { actions.download(selection) }
            } else {
                Action(Icons.Rounded.ContentCopy, "Copy") { actions.copy(selection) }
                Action(Icons.Rounded.DriveFileMove, "Move") { actions.move(selection) }
                if (selection.none { it.isFolder }) Action(Icons.Rounded.Share, "Share") { actions.share(selection) }
                if (selection.isNotEmpty() && selection.all { it.kind == Kind.VIDEO }) Action(Icons.Rounded.Compress, "Smaller") { actions.shrink(selection) }
            }
            Action(Icons.Rounded.Delete, "Delete") { onAsk(Ask.Delete(selection)) }
        }
    }
}

@Composable
private fun Action(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null)
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun BottomStrip(text: String, confirm: String, icon: ImageVector, enabled: Boolean, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = onCancel) { Text("Cancel") }
            androidx.compose.material3.Button(onClick = onConfirm, enabled = enabled) {
                Icon(icon, null, Modifier.size(18.dp))
                Text(confirm, Modifier.padding(start = 6.dp))
            }
        }
    }
}
