package com.bspblueprint.paalam.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bspblueprint.paalam.core.Transfers
import com.bspblueprint.paalam.core.formatSize

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AppScaffold(
    tab: Tab,
    onTab: (Tab) -> Unit,
    job: JobState?,
    onCancelJob: () -> Unit,
    message: String?,
    onDismissMessage: () -> Unit,
    shrinking: JobState? = null,
    onStopShrinking: () -> Unit = {},
    transfers: Transfers = Transfers(),
    onTransfers: TransferActions = object : TransferActions {},
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Column {
                if (message != null) Message(message, onDismissMessage)
                if (job != null) Job(job, onCancelJob)
                if (shrinking != null) Job(shrinking, onStopShrinking)
                if (transfers.items.isNotEmpty()) TransferStrip(transfers, onTransfers)
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                    listOf(
                        Triple(Tab.FILES, "Files", Icons.Rounded.Folder),
                        Triple(Tab.FTP, "Network", Icons.Rounded.Dns),
                        Triple(Tab.SHARE, "Share", Icons.Rounded.WifiTethering),
                        Triple(Tab.SETTINGS, "Settings", Icons.Rounded.Settings),
                    ).forEach { (t, label, icon) ->
                        NavigationBarItem(selected = tab == t, onClick = { onTab(t) }, icon = { Icon(icon, null) }, label = { Text(label) })
                    }
                }
            }
        },
    ) { padding: PaddingValues ->
        Box(Modifier.fillMaxSize().padding(padding)) { content(Modifier) }
    }
}

@Composable
private fun Job(job: JobState, onCancel: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(job.title, style = MaterialTheme.typography.titleSmall)
                    val amount = when {
                        job.percent != null -> "${job.percent}%"
                        job.total > 0 -> "${formatSize(job.done)} of ${formatSize(job.total)}"
                        else -> job.name
                    }
                    Text(if ((job.total > 0 || job.percent != null) && job.name.isNotEmpty()) "$amount · ${job.name}" else amount, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = onCancel) { Text("Stop") }
            }
            val fraction = job.percent?.let { it / 100f } ?: if (job.total > 0) job.done.toFloat() / job.total else 0f
            Bar(fraction, Modifier.padding(end = 8.dp))
        }
    }
}

@Composable
private fun Message(text: String, onDismiss: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.inverseSurface) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onDismiss) { Text("OK", color = MaterialTheme.colorScheme.inversePrimary) }
        }
    }
}
