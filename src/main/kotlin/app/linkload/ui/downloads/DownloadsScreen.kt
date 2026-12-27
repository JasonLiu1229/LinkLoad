package app.linkload.ui.downloads

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkload.core.model.DownloadJob
import app.linkload.core.model.ErrorKind
import app.linkload.core.model.JobState
import app.linkload.core.queue.DownloadManager
import app.linkload.ui.components.EmptyState
import app.linkload.ui.components.NetImage
import app.linkload.ui.components.PlatformBadge
import app.linkload.ui.components.TipIconButton
import app.linkload.ui.theme.AppColors
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.Corner
import app.linkload.ui.theme.Mono
import app.linkload.ui.theme.Space

@Composable
fun DownloadsScreen(
    jobs: List<DownloadJob>,
    onCancel: (String) -> Unit,
    onStop: (String) -> Unit,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearFinished: () -> Unit,
    onOpen: (DownloadJob) -> Unit,
    onReveal: (DownloadJob) -> Unit,
    onDetails: (DownloadJob) -> Unit,
    onRepairEngine: () -> Unit,
    onUpdateEngine: () -> Unit,
    onPickFolder: (DownloadJob) -> Unit,
    onGoHome: () -> Unit,
    onOpenSignInSettings: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = Space.xxl, vertical = Space.xl)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Downloads", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            val active = jobs.count { it.isActive }
            if (active > 0) {
                Text("$active active", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(Space.l))
            }
            if (jobs.any { !it.isActive }) TextButton(onClick = onClearFinished) { Text("Clear finished") }
        }
        Spacer(Modifier.height(Space.l))
        if (jobs.isEmpty()) {
            EmptyState(
                AppIcons.Download,
                "No downloads yet",
                "Paste a link on the Home screen and press Download. Progress shows up here.",
                action = { Button(onClick = onGoHome) { Text("Go to Home") } },
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.m), modifier = Modifier.fillMaxSize()) {
                items(jobs, key = { it.id }) { job ->
                    JobRow(job, onCancel, onStop, onRetry, onRemove, onOpen, onReveal, onDetails, onRepairEngine, onUpdateEngine, onPickFolder, onOpenSignInSettings)
                }
            }
        }
    }
}

@Composable
private fun JobRow(
    job: DownloadJob,
    onCancel: (String) -> Unit,
    onStop: (String) -> Unit,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
    onOpen: (DownloadJob) -> Unit,
    onReveal: (DownloadJob) -> Unit,
    onDetails: (DownloadJob) -> Unit,
    onRepairEngine: () -> Unit,
    onUpdateEngine: () -> Unit,
    onPickFolder: (DownloadJob) -> Unit,
    onOpenSignInSettings: () -> Unit,
) {
    Surface(
        shape = Corner.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().animateContentSize(),
    ) {
        Row(Modifier.padding(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(128.dp).aspectRatio(16f / 9f).clip(Corner.small)) {
                NetImage(job.request.thumbnail, Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(Space.l))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlatformBadge(job.request.platform)
                    Spacer(Modifier.width(Space.s))
                    Text(
                        DownloadManager.formatLabel(job.request),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(Space.s))
                Text(job.request.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(Space.s))
                when (job.state) {
                    JobState.QUEUED, JobState.RUNNING -> RunningInfo(job)
                    JobState.COMPLETED -> {
                        StatusLine(AppIcons.CheckCircle, AppColors.status.success,
                            if (job.outputFiles.size == 1) "Saved · ${job.outputFiles.first().fileName}" else "Saved ${job.outputFiles.size} files")
                        job.note?.let { Spacer(Modifier.height(Space.xs)); StatusLine(AppIcons.Compress, MaterialTheme.colorScheme.onSurfaceVariant, it) }
                        job.warning?.let { Spacer(Modifier.height(Space.xs)); StatusLine(AppIcons.Warning, MaterialTheme.colorScheme.error, it) }
                    }
                    JobState.FAILED -> StatusLine(AppIcons.Error, MaterialTheme.colorScheme.error, job.error?.message ?: "Failed")
                    JobState.CANCELLED -> StatusLine(AppIcons.Close, MaterialTheme.colorScheme.onSurfaceVariant, "Cancelled")
                }
            }
            Spacer(Modifier.width(Space.m))
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (job.state) {
                    JobState.QUEUED -> TipIconButton(AppIcons.Close, "Cancel", { onCancel(job.id) })
                    JobState.RUNNING ->
                        if (job.isLive) {
                            Button(onClick = { onStop(job.id) }, shape = Corner.medium) {
                                Icon(AppIcons.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(Space.s)); Text("Stop & save")
                            }
                        } else TipIconButton(AppIcons.Close, "Cancel", { onCancel(job.id) })
                    JobState.COMPLETED -> {
                        OutlinedButton(onClick = { onOpen(job) }, shape = Corner.medium) { Text("Open") }
                        TipIconButton(AppIcons.Folder, "Show in folder", { onReveal(job) })
                        TipIconButton(AppIcons.Delete, "Remove from list", { onRemove(job.id) })
                    }
                    JobState.FAILED -> {
                        when (job.error?.kind) {
                            ErrorKind.TOOLS_MISSING -> TextButton(onClick = onRepairEngine) { Text("Repair") }
                            ErrorKind.RATE_LIMITED, ErrorKind.ENGINE_OUTDATED -> TextButton(onClick = onUpdateEngine) { Text("Update engine") }
                            ErrorKind.NEEDS_ACCOUNT, ErrorKind.COOKIES -> TextButton(onClick = onOpenSignInSettings) { Text("Sign-in settings") }
                            ErrorKind.DISK -> TextButton(onClick = { onPickFolder(job) }) { Text("Choose folder") }
                            else -> Unit
                        }
                        TextButton(onClick = { onDetails(job) }) { Text("Details") }
                        OutlinedButton(onClick = { onRetry(job.id) }, shape = Corner.medium) { Text("Retry") }
                        TipIconButton(AppIcons.Delete, "Remove from list", { onRemove(job.id) })
                    }
                    JobState.CANCELLED -> {
                        OutlinedButton(onClick = { onRetry(job.id) }, shape = Corner.medium) { Text("Retry") }
                        TipIconButton(AppIcons.Delete, "Remove from list", { onRemove(job.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun RunningInfo(job: DownloadJob) {
    val target = job.progress
    Column(Modifier.widthIn(max = 640.dp)) {
        if (target == null || job.state == JobState.QUEUED) {
            if (job.state == JobState.QUEUED) {
                LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(Corner.pill))
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(Corner.pill))
            }
        } else {
            val animated by animateFloatAsState(target, tween(250), label = "progress")
            LinearProgressIndicator(progress = { animated }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(Corner.pill))
        }
        Spacer(Modifier.height(Space.s))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val stageText = buildString {
                append(job.stage.label)
                job.subLabel?.let { append(" · ").append(it) }
            }
            Text(stageText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 1)
            val right = listOfNotNull(
                target?.takeIf { job.state == JobState.RUNNING && !job.isLive }?.let { "${(it * 100).toInt()}%" },
                job.speed,
                job.eta,
            )
            if (right.isNotEmpty()) {
                Text(right.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall, fontFamily = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun StatusLine(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(Space.s))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
