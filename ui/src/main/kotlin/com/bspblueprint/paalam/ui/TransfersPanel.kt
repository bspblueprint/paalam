package com.bspblueprint.paalam.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bspblueprint.paalam.core.Transfer
import com.bspblueprint.paalam.core.TransferState
import com.bspblueprint.paalam.core.Transfers
import com.bspblueprint.paalam.core.formatSize

interface TransferActions {
    fun pause() {}
    fun resume() {}
    fun retry(id: Long) {}
    fun remove(id: Long) {}
    fun removeAll() {}
}

private fun far(t: Transfer) = if (t.size > 0) "${formatSize(t.done)} of ${formatSize(t.size)}" else formatSize(t.done)

/** A title and a line under it, for the strip at the bottom and for the notification. */
fun transferWords(now: Transfers): Pair<String, String> {
    val t = now.running
    val waiting = now.items.count { it.state == TransferState.WAITING }
    return when {
        now.isPaused -> "Transfers paused" to "$waiting to go"
        t != null -> (if (t.isDownload) "Downloading " else "Uploading ") + t.name to (t.error ?: far(t)) + if (waiting > 0) " · $waiting more" else ""
        waiting > 0 -> "Transfers" to "$waiting to go"
        now.failed == 1 -> "1 file didn't arrive" to now.items.first { it.state == TransferState.FAILED }.name
        else -> "${now.failed} files didn't arrive" to "Tap Show to see why"
    }
}

/** The strip above the tabs while there is something in the queue. */
@Composable
internal fun TransferStrip(now: Transfers, actions: TransferActions) {
    var open by remember { mutableStateOf(false) }
    val (title, detail) = transferWords(now)
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(detail, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (now.isPaused) TextButton(onClick = actions::resume) { Text("Resume") }
                else if (now.isBusy) TextButton(onClick = actions::pause) { Text("Pause") }
                TextButton(onClick = { open = true }) { Text("Show") }
            }
            now.running?.let { if (it.size > 0) Bar(it.done.toFloat() / it.size, Modifier.padding(end = 8.dp)) }
        }
    }
    if (open) TransfersDialog(now, actions) { open = false }
}

@Composable
private fun TransfersDialog(now: Transfers, actions: TransferActions, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Downloads and uploads") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(now.items, key = { it.id }) { Line(it, actions) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        dismissButton = { TextButton(onClick = { onClose(); actions.removeAll() }) { Text("Stop all") } },
    )
}

@Composable
private fun Line(t: Transfer, actions: TransferActions) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val way = if (t.isDownload) "From ${t.siteName}" else "To ${t.siteName}"
                val failed = t.state == TransferState.FAILED
                Text(
                    when {
                        t.error != null -> t.error.orEmpty()
                        t.state == TransferState.RUNNING || t.done > 0 -> "$way · ${far(t)}"
                        t.isFolder -> "$way · folder"
                        else -> "$way · ${formatSize(t.size)}"
                    },
                    style = MaterialTheme.typography.labelMedium, maxLines = if (failed) 4 else 1, overflow = TextOverflow.Ellipsis,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (t.state == TransferState.FAILED) IconButton(onClick = { actions.retry(t.id) }) { Icon(Icons.Rounded.Refresh, "Try ${t.name} again") }
            IconButton(onClick = { actions.remove(t.id) }) { Icon(Icons.Rounded.Close, "Stop ${t.name}") }
        }
        if (t.state == TransferState.RUNNING && t.size > 0) Bar(t.done.toFloat() / t.size)
    }
}
