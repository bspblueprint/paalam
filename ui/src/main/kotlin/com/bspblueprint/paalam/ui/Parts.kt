package com.bspblueprint.paalam.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bspblueprint.paalam.core.Entry
import com.bspblueprint.paalam.core.Kind

/** How the app gets a small picture of a photo or video. Returns null to show the icon instead. */
val LocalThumbnails = compositionLocalOf<suspend (Entry) -> ImageBitmap?> { { null } }

fun kindIcon(kind: Kind): ImageVector = when (kind) {
    Kind.FOLDER -> Icons.Rounded.Folder
    Kind.IMAGE -> Icons.Rounded.Image
    Kind.VIDEO -> Icons.Rounded.Movie
    Kind.AUDIO -> Icons.Rounded.MusicNote
    Kind.DOCUMENT -> Icons.Rounded.Description
    Kind.ARCHIVE -> Icons.Rounded.FolderZip
    Kind.APK -> Icons.Rounded.Android
    Kind.OTHER -> Icons.Rounded.InsertDriveFile
}

@Composable
fun FileBadge(entry: Entry, size: Dp, remote: Boolean = false, modifier: Modifier = Modifier) {
    val load = LocalThumbnails.current
    val picture by produceState<ImageBitmap?>(null, entry.path, entry.modified) {
        value = if (!remote && (entry.kind == Kind.IMAGE || entry.kind == Kind.VIDEO)) load(entry) else null
    }
    Tile(kindIcon(entry.kind), kindColor(entry.kind), size, modifier, picture)
}

@Composable
fun Tile(icon: ImageVector, color: Color, size: Dp, modifier: Modifier = Modifier, picture: ImageBitmap? = null) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size / 3.5f)).background(color.copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center,
    ) {
        if (picture != null) {
            Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(icon, null, Modifier.size(size * 0.55f), tint = color)
        }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
    ) { content() }
}

@Composable
fun Bar(fraction: Float, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Box(modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.outlineVariant)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(8.dp).background(color))
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Tile(icon, MaterialTheme.colorScheme.primary, 72.dp)
        Text(title, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) Box(Modifier.padding(top = 16.dp)) { action() }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, secret: Boolean = false, onConfirm: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Field("", value, { value = it }, secret = secret) },
        confirmButton = { TextButton(enabled = value.isNotBlank(), onClick = { onDismiss(); onConfirm(value) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, secret: Boolean = false, number: Boolean = false) {
    OutlinedTextField(
        value, onChange,
        Modifier.fillMaxWidth(),
        singleLine = true,
        label = if (label.isEmpty()) null else ({ Text(label) }),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (number) KeyboardType.Number else if (secret) KeyboardType.Password else KeyboardType.Text,
            autoCorrect = false,
        ),
    )
}

@Composable
fun InfoDialog(title: String, lines: List<Pair<String, String>>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                lines.forEach { (label, value) ->
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text(label, Modifier.weight(0.3f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value, Modifier.weight(0.7f))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
fun ShrinkDialog(ask: ShrinkAsk, onDismiss: () -> Unit, onStart: () -> Unit, onChoose: (Int) -> Unit = {}) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(ask.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ask.choices.forEachIndexed { i, name ->
                    Row(Modifier.fillMaxWidth().clickable { onChoose(i) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(i == ask.chosen, { onChoose(i) })
                        Text(name)
                    }
                }
                ask.lines.forEach { (label, value) ->
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text(label, Modifier.weight(0.45f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value, Modifier.weight(0.55f))
                    }
                }
                Text(ask.note, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            if (ask.canStart) TextButton(onClick = onStart) { Text("Make smaller") } else if (!ask.reading) TextButton(onClick = onDismiss) { Text("Close") }
        },
        dismissButton = { if (ask.canStart || ask.reading) TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
