@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.linkload.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkload.core.media.MediaTypes
import app.linkload.core.model.Platform
import app.linkload.core.storage.HistoryEntry
import app.linkload.core.storage.LibraryView
import app.linkload.core.util.Format
import app.linkload.ui.components.EmptyState
import app.linkload.ui.components.LocalImage
import app.linkload.ui.components.NetImage
import app.linkload.ui.components.PlatformBadge
import app.linkload.ui.components.TipIconButton
import app.linkload.ui.theme.AppColors
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.Corner
import app.linkload.ui.theme.Space
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif")
private val AUDIO_EXT = setOf("mp3", "m4a", "opus", "wav", "ogg", "flac", "aac")

interface LibraryActions {
    fun open(path: Path)
    fun reveal(path: Path)
    fun copyPaths(paths: List<Path>)
    fun delete(entries: List<HistoryEntry>, deleteFiles: Boolean)
    fun redownload(entry: HistoryEntry)
    fun setView(view: LibraryView)
    fun shrinkOrClean(entry: HistoryEntry)
    /** Null when Google Drive isn't connected (the menu item is hidden). */
    val uploadToDrive: ((HistoryEntry) -> Unit)?
}

@Composable
fun LibraryScreen(entries: List<HistoryEntry>, view: LibraryView, actions: LibraryActions, onGoHome: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var platform by remember { mutableStateOf<Platform?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirmDelete by remember { mutableStateOf<List<HistoryEntry>?>(null) }
    var missing by remember { mutableStateOf(setOf<String>()) }

    // mark entries whose files are gone (moved/deleted outside the app)
    LaunchedEffect(entries) {
        missing = withContext(Dispatchers.IO) {
            entries.filter { e -> e.files.none { runCatching { Files.exists(Path.of(it)) }.getOrDefault(false) } }.map { it.id }.toSet()
        }
        selected = selected.filter { id -> entries.any { it.id == id } }.toSet()
    }

    val filtered = entries.filter { e ->
        (platform == null || e.platform == platform) &&
            (query.isBlank() || e.title.contains(query, ignoreCase = true) || e.formatLabel.contains(query, ignoreCase = true))
    }

    Column(Modifier.fillMaxSize().padding(horizontal = Space.xxl, vertical = Space.xl)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Library", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            if (entries.isNotEmpty()) {
                Text("${entries.size} items · ${Format.bytes(entries.sumOf { it.sizeBytes })}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(Space.m))
                TipIconButton(AppIcons.Grid, "Grid view", { actions.setView(LibraryView.GRID) },
                    tint = if (view == LibraryView.GRID) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                TipIconButton(AppIcons.List, "List view", { actions.setView(LibraryView.LIST) },
                    tint = if (view == LibraryView.LIST) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (entries.isEmpty()) {
            EmptyState(AppIcons.Library, "Your downloads will show up here", "Everything you save with LinkLoad is listed here so you can open, find or delete it later.",
                action = { androidx.compose.material3.Button(onClick = onGoHome) { Text("Download something") } })
        } else {
            Spacer(Modifier.height(Space.m))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text("Search your library") },
                    leadingIcon = { Icon(AppIcons.Search, null) },
                    shape = Corner.medium,
                    modifier = Modifier.width(320.dp),
                )
                Spacer(Modifier.width(Space.m))
                (listOf<Platform?>(null) + Platform.entries).forEach { p ->
                    FilterChip(selected = platform == p, onClick = { platform = p }, label = { Text(p?.displayName ?: "All") }, modifier = Modifier.padding(end = Space.s))
                }
            }

            // selection action bar
            if (selected.isNotEmpty()) {
                Spacer(Modifier.height(Space.m))
                val sel = entries.filter { it.id in selected }
                Surface(shape = Corner.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                        Text("${selected.size} selected", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                        TextButton(onClick = { sel.flatMap { it.files }.firstOrNull()?.let { actions.reveal(Path.of(it)) } }) { Text("Show in folder") }
                        TextButton(onClick = { actions.copyPaths(sel.flatMap { e -> e.files.map { Path.of(it) } }) }) { Text("Copy paths") }
                        TextButton(onClick = { confirmDelete = sel }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                        TextButton(onClick = { selected = filtered.map { it.id }.toSet() }) { Text("Select all") }
                        TextButton(onClick = { selected = emptySet() }) { Text("Done") }
                    }
                }
            }
            Spacer(Modifier.height(Space.l))

            if (filtered.isEmpty()) {
                EmptyState(AppIcons.Search, "No matches", "Try a different search or filter.")
            } else {
                val toggle: (HistoryEntry) -> Unit = { e -> selected = if (e.id in selected) selected - e.id else selected + e.id }
                val primary: (HistoryEntry) -> Unit = { e ->
                    if (selected.isNotEmpty()) toggle(e) else e.files.firstOrNull()?.let { actions.open(Path.of(it)) }
                }
                if (view == LibraryView.GRID) {
                    LazyVerticalGrid(GridCells.Adaptive(220.dp), horizontalArrangement = Arrangement.spacedBy(Space.l), verticalArrangement = Arrangement.spacedBy(Space.l)) {
                        items(filtered, key = { it.id }) { e ->
                            GridItem(e, e.id in selected, e.id in missing, selected.isNotEmpty(), { primary(e) }, { toggle(e) }, actions) { confirmDelete = listOf(e) }
                        }
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        items(filtered, key = { it.id }) { e ->
                            ListItem(e, e.id in selected, e.id in missing, { primary(e) }, { toggle(e) }, actions) { confirmDelete = listOf(e) }
                        }
                    }
                }
            }
        }
    }

    confirmDelete?.let { list ->
        val fileCount = list.sumOf { it.files.size }
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(if (list.size == 1) "Delete this download?" else "Delete ${list.size} downloads?") },
            text = { Text("This permanently deletes $fileCount file${if (fileCount == 1) "" else "s"} from your computer. You can also just remove ${if (list.size == 1) "it" else "them"} from the library and keep the files.") },
            confirmButton = {
                TextButton(onClick = { actions.delete(list, deleteFiles = true); selected = selected - list.map { it.id }.toSet(); confirmDelete = null }) {
                    Text("Delete files", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { actions.delete(list, deleteFiles = false); selected = selected - list.map { it.id }.toSet(); confirmDelete = null }) { Text("Remove from list") }
                    TextButton(onClick = { confirmDelete = null }) { Text("Cancel") }
                }
            },
        )
    }
}

@Composable
private fun Thumb(e: HistoryEntry, modifier: Modifier) {
    val first = e.files.firstOrNull()?.let { Path.of(it) }
    val ext = first?.fileName?.toString()?.substringAfterLast('.', "")?.lowercase().orEmpty()
    Box(modifier.clip(Corner.small)) {
        when {
            ext in IMAGE_EXT && first != null && Files.exists(first) -> LocalImage(first, Modifier.fillMaxSize())
            e.thumbnail != null -> NetImage(e.thumbnail, Modifier.fillMaxSize())
            else -> Box(Modifier.fillMaxSize()) {
                NetImage(null, Modifier.fillMaxSize())
                Icon(if (ext in AUDIO_EXT) AppIcons.Music else AppIcons.Movie, null, Modifier.align(Alignment.Center).size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (ext in AUDIO_EXT) {
            Surface(color = AppColors.overlay, shape = Corner.small, modifier = Modifier.align(Alignment.BottomStart).padding(Space.s)) {
                Icon(AppIcons.Music, null, Modifier.padding(Space.xs).size(14.dp), tint = AppColors.onOverlay)
            }
        }
        if (e.files.size > 1) {
            Surface(color = AppColors.overlay, shape = Corner.small, modifier = Modifier.align(Alignment.BottomEnd).padding(Space.s)) {
                Text("${e.files.size} files", color = AppColors.onOverlay, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = Space.s, vertical = Space.xs))
            }
        }
    }
}

@Composable
private fun GridItem(
    e: HistoryEntry, isSelected: Boolean, isMissing: Boolean, selectionMode: Boolean,
    onClick: () -> Unit, onToggle: () -> Unit, actions: LibraryActions, onDelete: () -> Unit,
) {
    Surface(
        shape = Corner.large,
        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onToggle, onDoubleClick = onClick),
    ) {
        Column(Modifier.padding(Space.s)) {
            Box {
                Thumb(e, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                if (selectionMode || isSelected) Checkbox(isSelected, { onToggle() }, Modifier.align(Alignment.TopStart))
                if (isMissing) MissingBadge(Modifier.align(Alignment.TopEnd).padding(Space.s))
            }
            Spacer(Modifier.height(Space.s))
            Text(e.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.height(40.dp))
            Spacer(Modifier.height(Space.s))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlatformBadge(e.platform)
                Spacer(Modifier.width(Space.s))
                Text(e.formatLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${Format.bytes(e.sizeBytes)} · ${Format.shortDate(e.completedAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                ItemMenu(e, isMissing, actions, onToggle, onDelete)
            }
        }
    }
}

@Composable
private fun ListItem(
    e: HistoryEntry, isSelected: Boolean, isMissing: Boolean,
    onClick: () -> Unit, onToggle: () -> Unit, actions: LibraryActions, onDelete: () -> Unit,
) {
    Surface(
        shape = Corner.medium,
        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onToggle),
    ) {
        Row(Modifier.padding(Space.s), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(isSelected, { onToggle() })
            Thumb(e, Modifier.width(96.dp).aspectRatio(16f / 9f))
            Spacer(Modifier.width(Space.m))
            Column(Modifier.weight(1f)) {
                Text(e.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(e.files.firstOrNull()?.let { Path.of(it).fileName.toString() } ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (isMissing) MissingBadge(Modifier.padding(horizontal = Space.s))
            PlatformBadge(e.platform)
            Spacer(Modifier.width(Space.m))
            Text(e.formatLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(150.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(Format.bytes(e.sizeBytes), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(72.dp))
            Text(Format.shortDate(e.completedAt), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
            ItemMenu(e, isMissing, actions, onToggle, onDelete)
        }
    }
}

@Composable
private fun MissingBadge(modifier: Modifier) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = Corner.small, modifier = modifier) {
        Text("Missing", color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = Space.s, vertical = Space.xs))
    }
}

@Composable
private fun ItemMenu(e: HistoryEntry, isMissing: Boolean, actions: LibraryActions, onSelect: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TipIconButton(AppIcons.ExpandMore, "Actions", { open = true })
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val first = e.files.firstOrNull()?.let { Path.of(it) }
            val close = { open = false }
            MenuItem("Open", AppIcons.Play, !isMissing && first != null) { close(); first?.let(actions::open) }
            MenuItem("Show in folder", AppIcons.Folder, first != null) { close(); first?.let(actions::reveal) }
            MenuItem("Copy path", AppIcons.Copy, first != null) { close(); actions.copyPaths(e.files.map { Path.of(it) }) }
            MenuItem("Download again", AppIcons.Refresh) { close(); actions.redownload(e) }
            val hasVideo = e.files.any { MediaTypes.isVideo(Path.of(it)) }
            MenuItem(if (hasVideo) "Shrink or clean…" else "Remove tracking info…", if (hasVideo) AppIcons.Compress else AppIcons.Incognito, !isMissing) { close(); actions.shrinkOrClean(e) }
            actions.uploadToDrive?.let { upload ->
                MenuItem("Upload to Google Drive", AppIcons.Cloud, !isMissing) { close(); upload(e) }
            }
            MenuItem("Select", AppIcons.SelectAll) { close(); onSelect() }
            MenuItem("Delete…", AppIcons.Delete) { close(); onDelete() }
        }
    }
}

@Composable
private fun MenuItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    androidx.compose.material3.DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
        enabled = enabled,
        onClick = onClick,
    )
}
