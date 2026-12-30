package com.bspblueprint.paalam.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen(state: SettingsState, actions: SettingsActions, modifier: Modifier = Modifier) {
    var token by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineMedium)
        Panel {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Show hidden files", style = MaterialTheme.typography.titleSmall)
                    Text("Files whose names start with a dot", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(state.showHidden, actions::showHidden)
            }
        }
        Panel {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("App updates", style = MaterialTheme.typography.titleSmall)
                Text("Version ${state.version}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.updateStatus.isNotEmpty()) Text(state.updateStatus)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = actions::update, enabled = state.updateButton != null) { Text(state.updateButton ?: "Please wait…") }
                    TextButton(onClick = { token = true }) { Text(if (state.hasToken) "Change token" else "Add token") }
                }
                Text("A read-only GitHub token is needed only while the project is private.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("Paalam means bridge. Your files stay on your devices; the app sends nothing anywhere else except the update check to GitHub.", Modifier.padding(4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (token) NameDialog("GitHub token", "", "Save", { token = false }, secret = true) { actions.token(it.trim()) }
}
