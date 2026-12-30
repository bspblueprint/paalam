package com.bspblueprint.paalam.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import com.bspblueprint.paalam.core.FtpSite

@Composable
fun FtpScreen(state: FtpState, actions: FtpActions, modifier: Modifier = Modifier) {
    /** -1 is a new server. */
    var editing by remember { mutableStateOf<Int?>(null) }
    var removing by remember { mutableStateOf<Int?>(null) }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("FTP servers", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineMedium)
            Text("Connect to a PC, NAS or router to move files both ways.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (state.sites.isEmpty()) {
                Panel {
                    Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Tile(Icons.Rounded.Dns, MaterialTheme.colorScheme.primary, 64.dp)
                        Text("No servers yet", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
                        Text("Tap Add server to save one.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            state.sites.forEachIndexed { i, site ->
                Panel(Modifier.clickable(enabled = state.connecting == null) { actions.connect(i) }) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Tile(Icons.Rounded.Dns, MaterialTheme.colorScheme.primary, 48.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                            Text(site.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${site.user.ifBlank { "anonymous" }}@${site.host}:${site.port}",
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            )
                        }
                        if (state.connecting == site.label) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        } else {
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; editing = i })
                                    DropdownMenuItem(text = { Text("Remove") }, onClick = { menu = false; removing = i })
                                }
                            }
                        }
                    }
                }
            }
            Box(Modifier.size(88.dp))
        }
        ExtendedFloatingActionButton(
            onClick = { editing = -1 },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Rounded.Add, null) },
            text = { Text("Add server") },
        )
    }
    editing?.let { i ->
        SiteDialog(state.sites.getOrNull(i), { editing = null }) { actions.save(if (i < 0) null else i, it) }
    }
    removing?.let { i ->
        state.sites.getOrNull(i)?.let { site ->
            ConfirmDialog("Remove ${site.label}?", "Only the saved entry goes. Nothing on the server changes.", "Remove", { removing = null }) { actions.remove(i) }
        }
    }
}

@Composable
private fun SiteDialog(site: FtpSite?, onDismiss: () -> Unit, onSave: (FtpSite) -> Unit) {
    var name by remember { mutableStateOf(site?.name.orEmpty()) }
    var host by remember { mutableStateOf(site?.host.orEmpty()) }
    var port by remember { mutableStateOf((site?.port ?: 21).toString()) }
    var user by remember { mutableStateOf(site?.user.orEmpty()) }
    var password by remember { mutableStateOf(site?.password.orEmpty()) }
    val number = port.toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (site == null) "Add server" else "Edit server") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Name (optional)", name, { name = it })
                Field("Address, e.g. 192.168.1.10", host, { host = it })
                Field("Port", port, { port = it.filter(Char::isDigit).take(5) }, number = true)
                Field("User name (empty for anonymous)", user, { user = it })
                Field("Password", password, { password = it }, secret = true)
                Text("FTP is not encrypted. Use it only on networks you trust.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(
                enabled = host.isNotBlank() && number != null && number in 1..65535,
                onClick = {
                    onDismiss()
                    onSave(FtpSite(name.trim(), host.trim().removePrefix("ftp://").trimEnd('/'), number ?: 21, user.trim(), password))
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
