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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.linkload.ui.theme.AppIcons

/**
 * First run: legal notice, default folder, and one-time download of the engine (~150 MB).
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
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.padding(32.dp).widthIn(max = 620.dp).fillMaxWidth(),
        ) {
            Column(Modifier.padding(36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(appIcon, null, Modifier.size(84.dp).clip(RoundedCornerShape(20.dp)))
                Spacer(Modifier.height(18.dp))
                Text("Welcome to LinkLoad", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    when (state) {
                        is ToolsState.Installing -> "Getting things ready… This happens only once."
                        is ToolsState.Failed -> "Something went wrong while getting ready."
                        else -> "LinkLoad needs a few free tools to download and convert videos (about 150 MB, one time)."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(24.dp))

                // tools
                val tools = when (state) {
                    is ToolsState.Missing -> state.tools
                    is ToolsState.Installing -> state.progress.keys.toList()
                    is ToolsState.Failed -> state.missing
                    else -> Tool.entries.filter { it != Tool.GALLERY_DL }
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    tools.forEach { tool ->
                        val p = (state as? ToolsState.Installing)?.progress?.get(tool)
                        ToolRow(tool, p)
                    }
                }

                if (state is ToolsState.Failed) {
                    Spacer(Modifier.height(16.dp))
                    Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                }

                Spacer(Modifier.height(24.dp))
                // folder
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.Folder, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Save downloads to", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(folder, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = onPickFolder) { Text("Change…") }
                    }
                }

                Spacer(Modifier.height(16.dp))
                // legal notice
                Row(verticalAlignment = Alignment.Top) {
                    Checkbox(noticeAccepted, onAcceptNotice)
                    Text(
                        "I'll only download content I own or have permission to download, and respect each platform's Terms of Service and copyright.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }

                Spacer(Modifier.height(24.dp))
                val installing = state is ToolsState.Installing
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onUseSystem, enabled = !installing) { Text("Use tools from my PATH") }
                    Button(
                        onClick = onInstall,
                        enabled = noticeAccepted && !installing && state !is ToolsState.Checking,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp),
                    ) {
                        if (installing) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(10.dp))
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
                p?.done == true -> Color(0xFF2E9E6A)
                p?.error != null -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(tool.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (p != null && !p.done && p.error == null) {
                Text(
                    if (p.totalBytes != null) "${Format.bytes(p.bytes)} / ${Format.bytes(p.totalBytes)}" else if (p.bytes > 0) Format.bytes(p.bytes) else "Unpacking…",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (p != null && !p.done && p.error == null) {
            Spacer(Modifier.height(6.dp))
            val f = p.fraction
            if (f == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)))
            } else {
                val anim by animateFloatAsState(f, label = "tool")
                LinearProgressIndicator(progress = { anim }, modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)))
            }
        }
        p?.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 30.dp, top = 2.dp)) }
    }
}
