package app.linkload.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkload.core.model.AudioFormat
import app.linkload.core.model.OutputFormat
import app.linkload.core.storage.Settings
import app.linkload.core.storage.ThemeMode
import app.linkload.core.ytdlp.YtDlpCommandBuilder
import app.linkload.ui.components.ChoiceChips
import app.linkload.ui.components.DropdownSelector
import app.linkload.ui.components.ProcessingOptions
import app.linkload.ui.components.clickableRow
import app.linkload.ui.theme.Corner
import app.linkload.ui.theme.Mono
import app.linkload.ui.theme.PageWidth
import app.linkload.ui.theme.Space

data class EngineInfo(val ytDlp: String?, val ffmpeg: String?, val deno: String?, val usingSystem: Boolean, val galleryDl: String? = null)

@Composable
fun SettingsScreen(
    settings: Settings,
    defaultFolder: String,
    engine: EngineInfo?,
    updating: Boolean,
    onChange: ((Settings) -> Settings) -> Unit,
    onPickFolder: () -> Unit,
    onUpdateEngine: () -> Unit,
    onRepairEngine: () -> Unit,
    onOpenLogs: () -> Unit,
    onShowLicenses: () -> Unit,
    onCheckAppUpdate: () -> Unit,
    checkingAppUpdate: Boolean,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.xxl, vertical = Space.xl), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = PageWidth).fillMaxWidth()) {
            Text("Settings", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(Space.xl))

            Section("Appearance") {
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("Theme", Modifier.weight(1f))
                    ChoiceChips(ThemeMode.entries.toList(), settings.theme, { it.name.lowercase().replaceFirstChar(Char::uppercase) }, { m -> onChange { it.copy(theme = m) } })
                }
                Divider()
                SwitchRow("Show recent downloads on Home", settings.showRecent) { v -> onChange { it.copy(showRecent = v) } }
            }

            Section("Saving") {
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label("Default download folder")
                        Text(settings.downloadDir ?: defaultFolder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick = onPickFolder, shape = Corner.medium) { Text("Change…") }
                }
                Divider()
                SwitchRow("Ask where to save every time", settings.askWhereToSave) { v -> onChange { it.copy(askWhereToSave = v) } }
                Divider()
                SwitchRow("Detect links in the clipboard", settings.clipboardDetection, "Shows a suggestion when you switch to LinkLoad. Never starts a download on its own.") { v ->
                    onChange { it.copy(clipboardDetection = v) }
                }
            }

            Section("Defaults") {
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("Format", Modifier.weight(1f))
                    ChoiceChips(listOf(OutputFormat.MP4, OutputFormat.MOV, OutputFormat.AUDIO), settings.defaultFormat, { it.label }, { f -> onChange { it.copy(defaultFormat = f) } })
                }
                Divider()
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("Max video quality", Modifier.weight(1f))
                    DropdownSelector(settings.defaultMaxHeight, listOf(null, 2160, 1440, 1080, 720, 480), { h -> h?.let { "${it}p" } ?: "Best available" }, { h -> onChange { it.copy(defaultMaxHeight = h) } })
                }
                Divider()
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("Audio format", Modifier.weight(1f))
                    ChoiceChips(AudioFormat.entries.toList(), settings.defaultAudioFormat, { it.label }, { a -> onChange { it.copy(defaultAudioFormat = a) } })
                }
                Divider()
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("MP3 bitrate", Modifier.weight(1f))
                    ChoiceChips(listOf(128, 192, 320), settings.mp3Bitrate, { "$it kbps" }, { b -> onChange { it.copy(mp3Bitrate = b) } })
                }
                Divider()
                SwitchRow("Embed cover art", settings.embedThumbnail) { v -> onChange { it.copy(embedThumbnail = v) } }
                SwitchRow("Embed title, artist and date", settings.embedMetadata) { v -> onChange { it.copy(embedMetadata = v) } }
                SwitchRow(
                    "Cut out sponsors and self-promo on YouTube",
                    settings.removeSponsors,
                    "Uses the community SponsorBlock database to remove sponsor reads, self-promotion and \"like and subscribe\" segments.",
                ) { v -> onChange { it.copy(removeSponsors = v) } }
                SwitchRow("Maximum compatibility", settings.maxCompatibility, "Re-encode to H.264/AAC so every player can open the file. Slower.") { v ->
                    onChange { it.copy(maxCompatibility = v) }
                }
            }

            Section("File size and Incognito") {
                Text("Used for every new download. You can change it per download on the Home screen.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(Space.m))
                ProcessingOptions(settings.processing, { p -> onChange { it.copy(processing = p) } })
            }

            Section("Downloads") {
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label("Videos at the same time")
                        Text("Video and audio downloads use lots of bandwidth and CPU.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    ChoiceChips(listOf(1, 2, 3, 4), settings.maxParallel, { it.toString() }, { n -> onChange { it.copy(maxParallel = n) } })
                }
                Divider()
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label("Photos at the same time")
                        Text("Photo posts are small, so more can run in parallel.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    ChoiceChips(listOf(2, 4, 6, 8, 12), settings.maxParallelPhotos, { it.toString() }, { n -> onChange { it.copy(maxParallelPhotos = n) } })
                }
                Divider()
                var template by remember(settings.filenameTemplate) { mutableStateOf(settings.filenameTemplate) }
                Label("Filename template (advanced)")
                Spacer(Modifier.height(Space.s))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = template, onValueChange = { template = it }, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
                        isError = !template.contains("%(ext)s"),
                        supportingText = { Text("yt-dlp output template. Must contain %(ext)s.") },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(Space.s))
                    TextButton(onClick = { onChange { it.copy(filenameTemplate = template) } }, enabled = template.contains("%(ext)s") && template != settings.filenameTemplate) { Text("Save") }
                    TextButton(onClick = { template = YtDlpCommandBuilder.DEFAULT_TEMPLATE; onChange { it.copy(filenameTemplate = YtDlpCommandBuilder.DEFAULT_TEMPLATE) } }) { Text("Reset") }
                }
            }

            Section("Download engine") {
                if (engine == null) {
                    Text("Checking…", style = MaterialTheme.typography.bodyMedium)
                } else {
                    EngineRow("yt-dlp", engine.ytDlp)
                    EngineRow("ffmpeg", engine.ffmpeg)
                    EngineRow("Deno", engine.deno)
                    EngineRow("gallery-dl", engine.galleryDl)
                }
                Spacer(Modifier.height(Space.s))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onUpdateEngine, enabled = !updating, shape = Corner.medium) {
                        if (updating) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(Space.s)) }
                        Text("Update now")
                    }
                    OutlinedButton(onClick = onRepairEngine, shape = Corner.medium) { Text("Repair") }
                }
                Divider()
                SwitchRow("Check for engine updates on launch", settings.autoUpdateEngine, "Sites change often; yt-dlp is updated at most once a day.") { v ->
                    onChange { it.copy(autoUpdateEngine = v) }
                }
                SwitchRow("Use system binaries", settings.useSystemBinaries, "Use yt-dlp, ffmpeg and deno from your PATH instead of LinkLoad's own copies.") { v ->
                    onChange { it.copy(useSystemBinaries = v) }
                }
            }

            Section("About") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("LinkLoad ${app.linkload.core.update.AppInfo.version}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = onCheckAppUpdate, enabled = !checkingAppUpdate, shape = Corner.medium) {
                        if (checkingAppUpdate) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(Space.s)) }
                        Text("Check for updates")
                    }
                }
                SwitchRow("Check for new versions on launch", settings.autoCheckAppUpdates) { v -> onChange { it.copy(autoCheckAppUpdates = v) } }
                Spacer(Modifier.height(Space.xs))
                Text(
                    "Only download content you own or have permission to download. Respect each platform's Terms of Service and copyright.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(Space.s))
                Row {
                    TextButton(onClick = onOpenLogs) { Text("Open logs folder") }
                    TextButton(onClick = onShowLicenses) { Text("Third-party licenses") }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = Space.s, top = Space.s))
    Surface(
        shape = Corner.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = Space.l, vertical = Space.m)) { content() }
    }
    Spacer(Modifier.height(Space.xl))
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) = Text(text, style = MaterialTheme.typography.titleSmall, modifier = modifier)

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(vertical = Space.s), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

@Composable
private fun SwitchRow(label: String, checked: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.clickableRow { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Spacer(Modifier.width(Space.m))
        Switch(checked, onChange)
    }
}

@Composable
private fun EngineRow(name: String, version: String?) {
    Row(Modifier.padding(vertical = Space.xs)) {
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(120.dp))
        Text(version ?: "not found", style = MaterialTheme.typography.bodyMedium, fontFamily = Mono,
            color = if (version == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
