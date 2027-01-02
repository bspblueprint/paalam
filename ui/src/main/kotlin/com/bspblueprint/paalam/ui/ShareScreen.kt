@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.bspblueprint.paalam.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.bspblueprint.paalam.core.QrCode

@Composable
fun ShareScreen(state: ShareState, actions: ShareActions, modifier: Modifier = Modifier) {
    var editing by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Share", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineMedium)
        if (state.reach.isEmpty()) {
            Panel {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tile(Icons.Rounded.WifiOff, MaterialTheme.colorScheme.error, 40.dp)
                    Text(if (state.dlnaOn || state.ftpOn) "Waiting for Wi-Fi or the hotspot. Sharing goes on by itself when one is back." else "Join a Wi-Fi network or switch on the hotspot to share. Sharing never uses mobile data.", Modifier.padding(start = 12.dp))
                }
            }
        } else {
            state.reach.forEach { Text("This phone on ${it.network}: ${it.host}", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (state.vpn) {
            Text("A VPN is on. If the TV or PC can't reach this phone, turn the VPN off.", color = MaterialTheme.colorScheme.error)
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Panel {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Head(Icons.Rounded.Tv, "Play on TV or in a browser", status(state.dlnaOn, "DLNA", state), state.dlnaOn, state.reach.isNotEmpty() || state.dlnaOn, actions::dlna)
                if (state.dlnaOn) {
                    Text("On the Fire Stick, open VLC, then Browse, Local Network, and pick this phone.")
                    val urls = state.reach.filter { it.playlistUrl != null }
                    if (urls.isNotEmpty()) Text("Not in the list? In VLC on the TV, open Streams and type this address:", style = MaterialTheme.typography.bodyMedium)
                    urls.forEach {
                        if (urls.size > 1) Note("If the TV is on ${theirs(it.network)}")
                        Text(it.playlistUrl.orEmpty(), style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
                    }
                    if (urls.isNotEmpty()) Text("On another phone, a tablet or a PC: scan this with the camera, or open the address in a browser. No app is needed.")
                    urls.forEach {
                        val url = it.webUrl.orEmpty()
                        if (urls.size > 1) Note("If it is on ${theirs(it.network)}")
                        QrPicture(url)
                        Row(Modifier.fillMaxWidth().clickable { actions.copyAddress(url) }, verticalAlignment = Alignment.CenterVertically) {
                            Text(url, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
                            Icon(Icons.Rounded.ContentCopy, "Copy web address")
                        }
                    }
                }
                Text("Folders the TV and browsers can see", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.folders.forEach { f ->
                        FilterChip(
                            selected = f.on,
                            onClick = { actions.folder(f.path, !f.on) },
                            label = { Text(f.name) },
                            leadingIcon = if (f.on) ({ Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }) else null,
                        )
                    }
                    AssistChip(onClick = actions::addFolder, label = { Text("Add") }, leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)) })
                }
                Toggle("Include photos", state.photos, actions::photos)
                Note("There is no password: anyone on this Wi-Fi can play and download what these folders hold while it is on.")
            }
        }

        Panel {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Head(Icons.Rounded.Computer, "Access from a PC", status(state.ftpOn, "FTP", state), state.ftpOn, state.reach.isNotEmpty() || state.ftpOn, actions::ftp)
                val urls = state.reach.filter { it.ftpUrl != null }
                if (state.ftpOn && urls.isNotEmpty()) {
                    urls.forEach {
                        val url = it.ftpUrl.orEmpty()
                        if (urls.size > 1) Note("If the PC is on ${theirs(it.network)}")
                        Row(Modifier.fillMaxWidth().clickable { actions.copyAddress(url) }, verticalAlignment = Alignment.CenterVertically) {
                            Text(url, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace)
                            Icon(Icons.Rounded.ContentCopy, "Copy address")
                        }
                    }
                    Text("Type this into the address bar of File Explorer or an FTP program.", style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("User  ${state.ftpUser}", fontFamily = FontFamily.Monospace)
                        Text("Password  " + if (shown) state.ftpPassword else "••••••••", fontFamily = FontFamily.Monospace)
                    }
                    IconButton(onClick = { shown = !shown }) { Icon(if (shown) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (shown) "Hide password" else "Show password") }
                    if (!state.ftpOn) {
                        IconButton(onClick = { editing = true }) { Icon(Icons.Rounded.Edit, "Change user and password") }
                        IconButton(onClick = actions::newPassword) { Icon(Icons.Rounded.Refresh, "New password") }
                    }
                }
                Text("What the PC can reach", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val check: @Composable () -> Unit = { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }
                    val one = state.ftpFolder
                    FilterChip(one == null, actions::allFtpFiles, { Text("All files") }, enabled = !state.ftpOn, leadingIcon = if (one == null) check else null)
                    if (one != null) FilterChip(true, {}, { Text("Only $one") }, enabled = !state.ftpOn, leadingIcon = check)
                    AssistChip(
                        onClick = actions::chooseFtpFolder, label = { Text("Choose folder") }, enabled = !state.ftpOn,
                        leadingIcon = { Icon(Icons.Rounded.Folder, null, Modifier.size(18.dp)) },
                    )
                }
                if (state.ftpOn) Note("Switch this off to change the folder, the password or read only.")
                Toggle("Read only (the PC can't change anything)", state.readOnly, actions::readOnly, enabled = !state.ftpOn)
                Note("FTP is not encrypted, so the password and files can be read by others on the network. Use it at home only, and switch it off when done.")
            }
        }
        Text("Sharing follows the phone to another Wi-Fi or its hotspot, and stops after 5 minutes without either. Switch it off before you join a public Wi-Fi.", Modifier.padding(bottom = 16.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (editing) {
        var user by remember { mutableStateOf(state.ftpUser) }
        var password by remember { mutableStateOf(state.ftpPassword) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("FTP sign-in") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field("User name", user, { user = it })
                    Field("Password (6 or more)", password, { password = it })
                }
            },
            confirmButton = {
                TextButton(
                    enabled = user.isNotBlank() && !user.equals("anonymous", true) && password.length >= 6,
                    onClick = { editing = false; actions.credentials(user.trim(), password) },
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
        )
    }
}

/** Dark on white whatever the theme, as some cameras can't read it the other way round. */
@Composable
private fun QrPicture(url: String) {
    val code = remember(url) { QrCode.of(url) } ?: return
    Canvas(Modifier.size(200.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).semantics { contentDescription = "QR code for $url" }) {
        // Four empty squares on every side belong to the code.
        val square = size.width / (code.size + 8)
        code.cells.forEachIndexed { y, row ->
            row.forEachIndexed { x, dark ->
                // A little overlap, so that no thin light lines show between squares.
                if (dark) drawRect(Color.Black, Offset((x + 4) * square, (y + 4) * square), Size(square + 0.5f, square + 0.5f))
            }
        }
    }
}

private fun status(on: Boolean, how: String, state: ShareState) = when {
    !on -> "Off"
    state.reach.isEmpty() -> "Waiting for Wi-Fi"
    else -> "On · $how"
}

/** The network's name as seen from the other device. */
private fun theirs(network: String) = if (network == "its hotspot") "this phone's hotspot" else network

@Composable
private fun Head(icon: ImageVector, title: String, status: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Tile(icon, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, 48.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(status, style = MaterialTheme.typography.labelMedium, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, onChange, enabled = enabled)
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(on, onChange, enabled = enabled)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
