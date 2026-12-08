package app.linkload.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkload.ui.theme.AppIcons
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicLong

enum class ToastKind { SUCCESS, ERROR, INFO }

data class ToastAction(val label: String, val onClick: () -> Unit)

data class Toast(
    val id: Long,
    val message: String,
    val kind: ToastKind,
    val actions: List<ToastAction>,
    val durationMs: Long,
)

/** Snackbar-style notifications that support several actions (Open, Show in folder, Retry, Details…). */
class Toaster {
    private val ids = AtomicLong()
    val toasts = mutableStateListOf<Toast>()

    fun show(message: String, kind: ToastKind = ToastKind.INFO, actions: List<ToastAction> = emptyList(), durationMs: Long = 6000) {
        toasts.add(Toast(ids.incrementAndGet(), message, kind, actions, durationMs))
        while (toasts.size > 3) toasts.removeAt(0)
    }

    fun dismiss(id: Long) {
        toasts.removeAll { it.id == id }
    }
}

@Composable
fun ToastHost(toaster: Toaster, modifier: Modifier = Modifier) {
    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        for (t in toaster.toasts.toList()) {
            androidx.compose.runtime.key(t.id) {
                LaunchedEffect(t.id) {
                    delay(t.durationMs)
                    toaster.dismiss(t.id)
                }
                val visible = androidx.compose.runtime.remember { androidx.compose.animation.core.MutableTransitionState(false).apply { targetState = true } }
                AnimatedVisibility(
                    visibleState = visible,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                ) {
                    ToastView(t, onDismiss = { toaster.dismiss(t.id) })
                }
            }
        }
    }
}

@Composable
private fun ToastView(t: Toast, onDismiss: () -> Unit) {
    val (icon, tint) = when (t.kind) {
        ToastKind.SUCCESS -> AppIcons.CheckCircle to Color(0xFF4CC38A)
        ToastKind.ERROR -> AppIcons.Error to (if (MaterialTheme.colorScheme.inverseSurface.luminanceIsDark()) Color(0xFFFF8A80) else Color(0xFFBA1A1A))
        ToastKind.INFO -> AppIcons.Info to MaterialTheme.colorScheme.inversePrimary
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
        modifier = Modifier.widthIn(min = 320.dp, max = 640.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(t.message, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).padding(vertical = 8.dp))
            Spacer(Modifier.width(8.dp))
            t.actions.forEach { a ->
                TextButton(onClick = { a.onClick(); onDismiss() }) {
                    Text(a.label, color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
            TipIconButton(AppIcons.Close, "Dismiss", onDismiss, tint = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.7f))
        }
    }
}

private fun Color.luminanceIsDark(): Boolean = (0.299 * red + 0.587 * green + 0.114 * blue) < 0.5
