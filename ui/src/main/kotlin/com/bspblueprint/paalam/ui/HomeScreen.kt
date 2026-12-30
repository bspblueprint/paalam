package com.bspblueprint.paalam.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bspblueprint.paalam.core.formatSize

@Composable
fun HomeScreen(state: HomeState, actions: HomeActions, modifier: Modifier = Modifier) {
    if (!state.hasAccess) {
        EmptyState(Icons.Rounded.Lock, "Allow file access", "Paalam needs \"All files access\" to show and manage the files on this phone.", modifier) {
            Button(onClick = actions::grantAccess) { Text("Open settings") }
        }
        return
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Paalam", Modifier.padding(top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.headlineMedium)

        state.volumes.firstOrNull()?.let { v -> StorageCard(v) { actions.openFolder(v.path) } }

        if (state.sharing != null) {
            Panel(Modifier.clickable(onClick = actions::openSharing)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tile(Icons.Rounded.Wifi, MaterialTheme.colorScheme.secondary, 40.dp)
                    Text(state.sharing, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.titleSmall)
                    Icon(Icons.Rounded.ChevronRight, "Open sharing")
                }
            }
        }

        state.categories.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { c ->
                    Panel(Modifier.weight(1f)) {
                        Column(Modifier.fillMaxWidth().clickable { actions.openCategory(c.kind) }.padding(12.dp)) {
                            Tile(kindIcon(c.kind), kindColor(c.kind), 44.dp)
                            Text(c.label, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (c.count < 0) "Counting…" else formatSize(c.bytes),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            )
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        Panel {
            Column {
                Location(Icons.Rounded.Download, "Downloads", "Saved from the web and FTP", actions::openDownloads)
                state.volumes.forEachIndexed { i, v ->
                    Location(if (i == 0) Icons.Rounded.Smartphone else Icons.Rounded.SdStorage, v.name, "${formatSize(v.free)} free") { actions.openFolder(v.path) }
                }
            }
        }
        Spacer(Modifier.size(8.dp))
    }
}

@Composable
private fun StorageCard(v: Volume, onClick: () -> Unit) {
    val used = (v.total - v.free).coerceAtLeast(0)
    val fraction = if (v.total > 0) used.toFloat() / v.total else 0f
    Panel(Modifier.clickable(onClick = onClick)) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            val ring = MaterialTheme.colorScheme.primary
            val track = MaterialTheme.colorScheme.outlineVariant
            Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = 11.dp.toPx()
                    val area = Size(size.width - w, size.height - w)
                    val at = Offset(w / 2, w / 2)
                    drawArc(track, 0f, 360f, false, at, area, style = Stroke(w))
                    drawArc(ring, -90f, 360f * fraction, false, at, area, style = Stroke(w, cap = StrokeCap.Round))
                }
                Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.width(20.dp))
            Column {
                Text("Phone storage", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${formatSize(v.free)} free", style = MaterialTheme.typography.headlineMedium)
                Text("${formatSize(used)} of ${formatSize(v.total)} used", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Location(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Tile(icon, MaterialTheme.colorScheme.primary, 40.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.outline)
    }
}
