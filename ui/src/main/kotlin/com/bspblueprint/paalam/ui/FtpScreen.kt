@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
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
import com.bspblueprint.paalam.core.SiteKind

@Composable
fun FtpScreen(state: FtpState, actions: FtpActions, modifier: Modifier = Modifier) {
    /** -1 is a new server. */
    var editing by remember { mutableStateOf<Int?>(null) }
    var removing by remember { mutableStateOf<Int?>(null) }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Network", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineMedium)
            Text("Open the files of a PC, NAS or router and copy them both ways.", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                site.address,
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
            // The library hides the words from screen readers, so the picture carries them.
            icon = { Icon(Icons.Rounded.Add, "Add server") },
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
    var kind by remember { mutableStateOf(site?.kind ?: SiteKind.SMB) }
    var name by remember { mutableStateOf(site?.name.orEmpty()) }
    var host by remember { mutableStateOf(site?.host.orEmpty()) }
    var port by remember { mutableStateOf((site?.port ?: kind.port).toString()) }
    var folder by remember { mutableStateOf(site?.folder.orEmpty()) }
    var user by remember { mutableStateOf(site?.user.orEmpty()) }
    var password by remember { mutableStateOf(site?.password.orEmpty()) }
    var key by remember { mutableStateOf(site?.privateKey.orEmpty()) }
    val number = port.toIntOrNull()
    val ready = host.isNotBlank() && number != null && number in 1..65535 &&
        (kind != SiteKind.NFS || folder.isNotBlank()) && (kind != SiteKind.SFTP || user.isNotBlank())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (site == null) "Add server" else "Edit server") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SiteKind.values().forEach { k ->
                        FilterChip(k == kind, {
                            if (number == null || number == kind.port) port = k.port.toString()
                            kind = k
                        }, { Text(k.label) })
                    }
                }
                Small(
                    when (kind) {
                        SiteKind.SMB -> "For Windows shares, Samba and most NAS boxes. Needs SMB version 2 or 3."
                        SiteKind.SFTP -> "For any computer with SSH. Everything is encrypted."
                        SiteKind.NFS -> "For NFS version 3 exports. The export needs the \"insecure\" option, as Android apps can't use low port numbers. NFS is not encrypted."
                        SiteKind.FTP -> "FTP is not encrypted. Use it only on networks you trust."
                    },
                )
                Field("Name (optional)", name, { name = it })
                Field("Address, e.g. 192.168.1.10", host, { host = it })
                Field(
                    when (kind) {
                        SiteKind.SMB -> "Share (empty to list them)"
                        SiteKind.NFS -> "Exported folder, e.g. /volume1/media"
                        else -> "Folder to open first (optional)"
                    },
                    folder, { folder = it },
                )
                if (kind != SiteKind.NFS) Field("Port", port, { port = it.filter(Char::isDigit).take(5) }, number = true)
                Field(
                    when (kind) {
                        SiteKind.FTP -> "User name (empty for anonymous)"
                        SiteKind.SMB -> "User name (empty for guest)"
                        SiteKind.NFS -> "User number, uid:gid (empty for 1000)"
                        SiteKind.SFTP -> "User name"
                    },
                    user, { user = it },
                )
                if (kind != SiteKind.NFS) Field(if (kind == SiteKind.SFTP && key.isNotBlank()) "Password of the key, if it has one" else "Password", password, { password = it }, secret = true)
                if (kind == SiteKind.SFTP) {
                    OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("Private key (optional, paste it)") }, maxLines = 3)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = ready,
                onClick = {
                    onDismiss()
                    // A whole address such as smb://nas/media may be typed too.
                    val typed = host.trim().substringAfter("://").trim('/')
                    val at = typed.substringBefore('/')
                    val inside = folder.trim().ifEmpty { typed.substringAfter('/', "") }
                    val same = site != null && site.kind == kind && site.host == at && site.port == number
                    onSave(
                        FtpSite(
                            name.trim(), at, if (kind == SiteKind.NFS) kind.port else number ?: kind.port, user.trim(), if (kind == SiteKind.NFS) "" else password,
                            kind, inside, if (kind == SiteKind.SFTP) key.trim() else "", if (same) site?.hostKey.orEmpty() else "", site?.id.orEmpty(),
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Small(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
