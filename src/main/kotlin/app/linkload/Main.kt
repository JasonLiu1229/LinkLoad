package app.linkload

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.linkload.core.platform.AppDirs
import app.linkload.core.platform.TitleBar
import app.linkload.core.storage.WindowPlacement
import app.linkload.ui.theme.isDark
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.request.crossfade
import org.slf4j.LoggerFactory
import java.awt.Dimension
import androidx.compose.ui.window.WindowPlacement as ComposeWindowPlacement

fun main() {
    // Must be set before the first logger is created (logback.xml reads it).
    System.setProperty("linkload.logdir", AppDirs.logs.toString())
    val log = LoggerFactory.getLogger("LinkLoad")
    Thread.setDefaultUncaughtExceptionHandler { t, e -> log.error("Uncaught exception on {}", t.name, e) }
    log.info("Starting LinkLoad on {} {}", System.getProperty("os.name"), System.getProperty("os.arch"))

    val container = AppContainer()
    val controller = AppController()
    val iconBitmap = requireNotNull(AppController::class.java.getResourceAsStream("/icon.png")).use {
        org.jetbrains.skia.Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap()
    }

    application {
        setSingletonImageLoaderFactory { context -> ImageLoader.Builder(context).crossfade(true).build() }
        val appIcon = remember { BitmapPainter(iconBitmap) }
        val saved = remember { container.settings.current.window }
        val windowState = rememberWindowState(
            placement = if (saved.maximized) ComposeWindowPlacement.Maximized else ComposeWindowPlacement.Floating,
            position = if (saved.x != null && saved.y != null) WindowPosition(saved.x.dp, saved.y.dp) else WindowPosition.PlatformDefault,
            size = DpSize(saved.width.coerceAtLeast(900).dp, saved.height.coerceAtLeast(600).dp),
        )

        fun rememberPlacement() {
            val pos = windowState.position
            container.settings.update {
                it.copy(
                    window = WindowPlacement(
                        x = if (pos is WindowPosition.Absolute) pos.x.value.toInt() else null,
                        y = if (pos is WindowPosition.Absolute) pos.y.value.toInt() else null,
                        width = windowState.size.width.value.toInt(),
                        height = windowState.size.height.value.toInt(),
                        maximized = windowState.placement == ComposeWindowPlacement.Maximized,
                    ),
                )
            }
        }

        fun quit() {
            rememberPlacement()
            container.shutdown()
            exitApplication()
        }

        Window(
            onCloseRequest = {
                if (container.downloads.activeCount > 0) controller.modal = ModalState.ConfirmExit else quit()
            },
            state = windowState,
            title = "LinkLoad",
            icon = appIcon,
            onPreviewKeyEvent = { controller.onKey(it, container) },
        ) {
            LaunchedEffect(Unit) { window.minimumSize = Dimension(900, 600) }
            val settings by container.settings.settings.collectAsState()
            val dark = isDark(settings.theme)
            LaunchedEffect(dark) { TitleBar.setDark(window.windowHandle, dark) }
            App(container, controller, appIcon, onExit = ::quit)
        }
    }
}
