package app.linkload.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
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
import app.linkload.core.media.MediaTypes
import app.linkload.core.model.Processing
import app.linkload.core.model.ShrinkLevel
import app.linkload.core.storage.HistoryEntry
import app.linkload.core.util.Format
import app.linkload.ui.components.ProcessingOptions
import app.linkload.ui.components.TipIconButton
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.Corner
import app.linkload.ui.theme.Space
import java.nio.file.Path

/** Makes a smaller and/or Incognito copy of something already in the library. */
@Composable
fun ProcessFilesDialog(entry: HistoryEntry, defaults: Processing, onStart: (Processing) -> Unit, onClose: () -> Unit) {
    val hasVideo = remember(entry) { entry.files.any { MediaTypes.isVideo(Path.of(it)) } }
    var p by remember(entry) {
        mutableStateOf(
            when {
                !hasVideo -> defaults.copy(shrink = ShrinkLevel.OFF, incognito = true)
                defaults.isActive -> defaults
                else -> defaults.copy(shrink = ShrinkLevel.BALANCED)
            },
        )
    }
    Column(Modifier.widthIn(max = 560.dp).padding(Space.xl)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (hasVideo) "Shrink or clean" else "Remove tracking info", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TipIconButton(AppIcons.Close, "Close", onClose)
        }
        Text(
            "${entry.title} · ${Format.bytes(entry.sizeBytes)}",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(Space.l))
        ProcessingOptions(p, { p = it }, canShrink = hasVideo)
        Spacer(Modifier.height(Space.l))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Saves a copy. The original stays.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Cancel") }
            Button(onClick = { onStart(p) }, enabled = p.isActive, shape = Corner.medium) { Text("Create copy") }
        }
    }
}
