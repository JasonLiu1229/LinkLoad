package app.linkload.ui.setup

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkload.core.tools.Tool
import app.linkload.core.tools.ToolsState
import app.linkload.core.util.Format
import app.linkload.ui.theme.AppColors
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.Corner
import app.linkload.ui.theme.Space

/**
 * First run: legal notice, default folder, and one-time download of the engine (~250 MB).
 */
@Composable
fun SetupScreen(
    appIcon: Painter,
    state: ToolsState,
    noticeAccepted: Boolean,
    folder: String,
    onAcceptNotice: (Boolean) -> Unit,
    onPickFolder: () -> Unit,
    onInstall: () -> Unit,
    onUseSystem: () -> Unit,
) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Surface(
            shape = Corner.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.padding(Space.xxl).widthIn(max = 620.dp).fillMaxWidth(),
        ) {
            Column(Modifier.padding(Space.xxl), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(appIcon, null, Modifier.size(84.dp).clip(Corner.large))
                Spacer(Modifier.height(Space.l))
                Text("Welcome to LinkLoad", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(Space.s))
                Text(
                    when (state) {
                        is ToolsState.Installing -> "Getting things ready… This happens only once."
                        is ToolsState.Failed -> "Something went wrong while getting ready."
                        else -> "LinkLoad needs a few free tools to download and convert videos (about 250 MB, one time)."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(Space.xl))

                // tools
                val tools = when (state) {
                    is ToolsState.Missing -> state.tools
                    is ToolsState.Installing -> state.progress.keys.toList()
                    is ToolsState.Failed -> state.missing
                    else -> Tool.entries.filter { it != Tool.GALLERY_DL }
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                    tools.forEach { tool ->
                        val p = (state as? ToolsState.Installing)?.progress?.get(tool)
                        ToolRow(tool, p)
                    }
                }

                if (state is ToolsState.Failed) {
                    Spacer(Modifier.height(Space.l))
                    Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                }

                Spacer(Modifier.height(Space.xl))
                // folder
                Surface(shape = Corner.medium, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = Space.l, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.Folder, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(Space.m))
                        Column(Modifier.weight(1f)) {
                            Text("Save downloads to", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(folder, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = onPickFolder) { Text("Change…") }
                    }
                }

                Spacer(Modifier.height(Space.l))
                // legal notice
                Row(verticalAlignment = Alignment.Top) {
                    Checkbox(noticeAccepted, onAcceptNotice)
                    Text(
                        "I'll only download content I own or have permission to download, and respect each platform's Terms of Service and copyright.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Space.m),
                    )
                }

                Spacer(Modifier.height(Space.xl))
                val installing = state is ToolsState.Installing
                Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onUseSystem, enabled = !installing) { Text("Use tools from my PATH") }
                    Button(
                        onClick = onInstall,
                        enabled = noticeAccepted && !installing && state !is ToolsState.Checking,
                        shape = Corner.medium,
                        modifier = Modifier.height(48.dp),
                    ) {
                        if (installing) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(Space.m))
                            Text("Downloading…")
                        } else {
                            Text(if (state is ToolsState.Failed) "Try again" else "Get started")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolRow(tool: app.linkload.core.tools.Tool, p: app.linkload.core.tools.ToolProgress?) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val icon = when {
                p?.done == true -> AppIcons.CheckCircle
                p?.error != null -> AppIcons.Error
                else -> AppIcons.Download
            }
            val tint = when {
                p?.done == true -> AppColors.status.success
                p?.error != null -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Space.m))
            Text(tool.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (p != null && !p.done && p.error == null) {
                Text(
                    when {
                        p.totalBytes != null -> "${Format.bytes(p.bytes)} / ${Format.bytes(p.totalBytes)}"
                        p.bytes > 0 -> Format.bytes(p.bytes)
                        p.fraction == null -> "Unpacking…"
                        else -> "Waiting…" // tools are downloaded one after another
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (p != null && !p.done && p.error == null) {
            Spacer(Modifier.height(Space.s))
            val f = p.fraction
            if (f == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(5.dp).clip(Corner.pill))
            } else {
                val anim by animateFloatAsState(f, label = "tool")
                LinearProgressIndicator(progress = { anim }, modifier = Modifier.fillMaxWidth().height(5.dp).clip(Corner.pill))
            }
        }
        p?.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = Space.xxl, top = Space.xs)) }
    }
}
