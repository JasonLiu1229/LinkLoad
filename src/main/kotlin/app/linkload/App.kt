@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.linkload

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import app.linkload.core.model.DownloadJob
import app.linkload.core.model.DownloadRequest
import app.linkload.core.model.Platform
import app.linkload.core.model.XPost
import app.linkload.core.platform.AppDirs
import app.linkload.core.platform.Os
import app.linkload.core.platform.OsIntegration
import app.linkload.core.queue.DownloadEvent
import app.linkload.core.storage.HistoryEntry
import app.linkload.core.storage.LibraryView
import app.linkload.core.storage.ThemeMode
import app.linkload.core.tools.Tool
import app.linkload.core.tools.ToolsState
import app.linkload.core.tools.UpdateResult
import app.linkload.core.update.AppInfo
import app.linkload.core.update.AppRelease
import app.linkload.ui.accounts.AccountsScreen
import app.linkload.ui.accounts.ConnectSiteDialog
import app.linkload.ui.card.PostCardEditor
import app.linkload.ui.components.Modal
import app.linkload.ui.components.TimelineFrames
import app.linkload.ui.components.ToastAction
import app.linkload.ui.components.ToastHost
import app.linkload.ui.components.ToastKind
import app.linkload.ui.downloads.DownloadsScreen
import app.linkload.ui.home.HomeScreen
import app.linkload.ui.library.LibraryActions
import app.linkload.ui.library.LibraryScreen
import app.linkload.ui.library.ProcessFilesDialog
import app.linkload.ui.settings.EngineInfo
import app.linkload.ui.settings.SettingsScreen
import app.linkload.ui.setup.SetupScreen
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.AppTheme
import app.linkload.ui.theme.Corner
import app.linkload.ui.theme.Mono
import app.linkload.ui.theme.Space
import app.linkload.ui.theme.isDark
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.openDirectoryPicker
import java.awt.datatransfer.DataFlavor
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen(val label: String) { HOME("Home"), DOWNLOADS("Downloads"), LIBRARY("Library"), ACCOUNTS("Accounts"), SETTINGS("Settings") }

sealed interface ModalState {
    data class CardEditor(val post: XPost) : ModalState
    data class Details(val job: DownloadJob) : ModalState
    data object Licenses : ModalState
    data object ConfirmExit : ModalState
    data class ConnectSite(val platform: Platform) : ModalState
    data class ProcessFiles(val entry: HistoryEntry) : ModalState
    data class UpdateAvailable(val release: AppRelease) : ModalState
}

/** UI navigation state shared with the window (keyboard shortcuts, close handling). */
class AppController {
    var screen by mutableStateOf(Screen.HOME)
    var modal by mutableStateOf<ModalState?>(null)
    var inputFocused by mutableStateOf(false)
    val inputFocus = FocusRequester()

    /** Window-level shortcuts (PLAN §6). Returns true when handled. */
    fun onKey(e: KeyEvent, container: AppContainer): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        val mod = if (Os.isMac) e.isMetaPressed else e.isCtrlPressed
        return when {
            e.key == Key.Escape && modal != null -> {
                if (modal !is ModalState.ConfirmExit) modal = null; true
            }
            mod && e.key == Key.Comma -> { screen = Screen.SETTINGS; true }
            mod && e.key == Key.L -> { focusInput(); true }
            mod && e.key == Key.V && !inputFocused && modal == null -> {
                OsIntegration.readClipboardText()?.let { container.home.paste(it) }
                screen = Screen.HOME
                true
            }
            else -> false
        }
    }

    fun focusInput() {
        screen = Screen.HOME
        runCatching { inputFocus.requestFocus() }
    }
}

/**
 * Native folder picker; null when cancelled.
 * [title] is kept for call-site readability; FileKit 0.17's directory picker doesn't take a title.
 */
@Suppress("UNUSED_PARAMETER")
suspend fun pickFolder(title: String = "Choose a folder"): Path? =
    runCatching { FileKit.openDirectoryPicker() }.getOrNull()?.file?.toPath()

@Composable
fun App(container: AppContainer, controller: AppController, appIcon: Painter, onExit: () -> Unit) {
    val settings by container.settings.settings.collectAsState()
    val toolsState by container.tools.state.collectAsState()
    val jobs by container.downloads.jobs.collectAsState()
    val history by container.history.entries.collectAsState()
    val scope = rememberCoroutineScope()
    val toaster = container.toaster

    // ---- startup: find tools, update the engine at most once a day
    LaunchedEffect(Unit) {
        val state = container.tools.check()
        if (state is ToolsState.Ready) {
            maybeAutoUpdate(container)
        }
    }
    // gallery-dl (photos) is optional: fetch it quietly once the main tools are ready
    LaunchedEffect(toolsState is ToolsState.Ready) {
        if (toolsState is ToolsState.Ready) container.tools.ensureGalleryDl()
    }
    // new LinkLoad version? (GitHub Releases)
    LaunchedEffect(Unit) {
        if (!settings.autoCheckAppUpdates) return@LaunchedEffect
        val release = runCatching { container.updater.check() }.getOrNull() ?: return@LaunchedEffect
        toaster.show(
            "LinkLoad ${release.version} is available",
            ToastKind.INFO,
            listOf(ToastAction("See what's new") { controller.modal = ModalState.UpdateAvailable(release) }),
            durationMs = 15_000,
        )
    }
    LaunchedEffect(settings.useSystemBinaries) { container.tools.check() }
    LaunchedEffect(settings.maxParallel, settings.maxParallelPhotos) { container.downloads.schedule() }

    // ---- download events → toasts
    LaunchedEffect(Unit) {
        container.downloads.events.collect { ev ->
            when (ev) {
                is DownloadEvent.Completed -> {
                    val files = ev.job.outputFiles
                    val where = files.firstOrNull()?.parent?.fileName?.toString() ?: "folder"
                    val saved = if (files.size == 1) "Saved to $where" else "Saved ${files.size} files to $where"
                    val warning = ev.job.warning
                    toaster.show(
                        listOfNotNull(saved, warning ?: ev.job.note).joinToString(" · "),
                        if (warning != null) ToastKind.ERROR else ToastKind.SUCCESS,
                        listOf(
                            ToastAction("Open") { files.firstOrNull()?.let(OsIntegration::open) },
                            ToastAction("Show in folder") { files.firstOrNull()?.let(OsIntegration::reveal) },
                        ),
                    )
                }
                // the Downloads page already shows the error, with the same buttons
                is DownloadEvent.Failed -> if (controller.screen != Screen.DOWNLOADS) toaster.show(
                    ev.job.error?.message ?: "Download failed",
                    ToastKind.ERROR,
                    listOf(
                        ToastAction("Details") { controller.modal = ModalState.Details(ev.job) },
                        ToastAction("Retry") { container.downloads.retry(ev.job.id) },
                    ),
                    durationMs = 9000,
                )
                is DownloadEvent.DriveUploadFailed -> toaster.show(
                    "Saved on this computer, but the Google Drive upload failed: ${ev.message}",
                    ToastKind.ERROR,
                    listOf(ToastAction("Accounts") { controller.screen = Screen.ACCOUNTS }),
                    durationMs = 9000,
                )
            }
        }
    }

    // ---- clipboard auto-detect when the window gains focus (never auto-starts)
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) {
        if (windowFocused) container.home.onClipboard(withContext(Dispatchers.IO) { OsIntegration.readClipboardText() })
    }

    fun destinationLabel(): String = container.settings.downloadDir().toString().replace(System.getProperty("user.home"), "~")

    fun startDownload(pick: Boolean) {
        scope.launch {
            val dest = if (pick || settings.askWhereToSave) pickFolder("Save to…") ?: return@launch else container.settings.downloadDir()
            val title = container.home.download(dest) ?: return@launch
            toaster.show("Added to downloads: $title", ToastKind.INFO, listOf(ToastAction("View") { controller.screen = Screen.DOWNLOADS }), durationMs = 3500)
        }
    }

    val dark = isDark(settings.theme)
    AppTheme(dark) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            val ready = toolsState is ToolsState.Ready
            val dropTarget = remember {
                object : DragAndDropTarget {
                    override fun onDrop(event: DragAndDropEvent): Boolean {
                        val t = event.awtTransferable
                        val text = runCatching {
                            when {
                                t.isDataFlavorSupported(DataFlavor.stringFlavor) -> t.getTransferData(DataFlavor.stringFlavor) as? String
                                else -> null
                            }
                        }.getOrNull() ?: return false
                        container.home.paste(text)
                        controller.screen = Screen.HOME
                        return true
                    }
                }
            }
            Box(Modifier.fillMaxSize().dragAndDropTarget(shouldStartDragAndDrop = { true }, target = dropTarget)) {
                when {
                    toolsState is ToolsState.Checking && !settings.acceptedNotice -> Splash()
                    !ready && toolsState !is ToolsState.Checking -> SetupScreen(
                        appIcon = appIcon,
                        state = toolsState,
                        noticeAccepted = settings.acceptedNotice,
                        folder = destinationLabel(),
                        onAcceptNotice = { v -> container.settings.update { it.copy(acceptedNotice = v) } },
                        onPickFolder = { scope.launch { pickFolder("Default download folder")?.let { p -> container.settings.update { it.copy(downloadDir = p.toString()) } } } },
                        onInstall = { container.ioScope.launch { container.tools.installMissing() } },
                        onUseSystem = { container.settings.update { it.copy(useSystemBinaries = true, acceptedNotice = true) } },
                    )
                    !ready -> Splash()
                    else -> MainLayout(container, controller, appIcon, settings.theme, jobs, history, ::destinationLabel, ::startDownload)
                }

                // Home keeps Download at the bottom of the window: messages go above it, not over it
                val homeLoaded by remember { container.home.state.map { it.loaded }.distinctUntilChanged() }.collectAsState(false)
                val overActions = ready && controller.screen == Screen.HOME && homeLoaded
                ToastHost(toaster, Modifier.align(Alignment.BottomCenter).padding(bottom = if (overActions) 120.dp else 0.dp))

                // ---- modals
                controller.modal?.let { m ->
                    when (m) {
                        is ModalState.CardEditor -> Modal(onDismiss = { controller.modal = null }) {
                            PostCardEditor(
                                post = m.post,
                                x = container.x,
                                destination = container.settings.downloadDir(),
                                onExported = { path ->
                                    controller.modal = null
                                    container.history.add(
                                        HistoryEntry(
                                            id = java.util.UUID.randomUUID().toString(),
                                            title = "@${m.post.authorHandle} · post card",
                                            platform = Platform.X,
                                            sourceUrl = m.post.url,
                                            thumbnail = m.post.avatarUrl,
                                            files = listOf(path.toString()),
                                            formatLabel = "Post card PNG",
                                            sizeBytes = runCatching { Files.size(path) }.getOrDefault(0L),
                                        ),
                                    )
                                    toaster.show("Saved ${path.fileName}", ToastKind.SUCCESS, listOf(
                                        ToastAction("Open") { OsIntegration.open(path) },
                                        ToastAction("Show in folder") { OsIntegration.reveal(path) },
                                    ))
                                },
                                onError = { toaster.show(it, ToastKind.ERROR) },
                                onClose = { controller.modal = null },
                            )
                        }
                        is ModalState.Details -> Modal(onDismiss = { controller.modal = null }) {
                            DetailsView(m.job, onCopy = { OsIntegration.copyText(it); toaster.show("Copied", ToastKind.INFO, durationMs = 2000) }, onClose = { controller.modal = null })
                        }
                        ModalState.Licenses -> Modal(onDismiss = { controller.modal = null }) { LicensesView { controller.modal = null } }
                        is ModalState.ConnectSite -> Modal(onDismiss = { controller.modal = null }) {
                            ConnectSiteDialog(
                                platform = m.platform,
                                accounts = container.accounts,
                                onOpenUrl = { OsIntegration.openUrl(it) },
                                onDone = { info ->
                                    controller.modal = null
                                    toaster.show("${info.platform.displayName} connected", ToastKind.SUCCESS)
                                    container.home.retryPreview()
                                },
                                onClose = { controller.modal = null },
                            )
                        }
                        is ModalState.ProcessFiles -> Modal(onDismiss = { controller.modal = null }) {
                            ProcessFilesDialog(
                                entry = m.entry,
                                defaults = settings.processing,
                                onStart = { p ->
                                    controller.modal = null
                                    val files = m.entry.files.map { Path.of(it) }
                                    container.downloads.enqueue(
                                        DownloadRequest.LocalFiles(files, m.entry.title, m.entry.thumbnail, m.entry.sourceUrl, m.entry.platform, p),
                                        files.first().toAbsolutePath().parent,
                                    )
                                    toaster.show("Working on it…", ToastKind.INFO, listOf(ToastAction("View") { controller.screen = Screen.DOWNLOADS }), durationMs = 3500)
                                },
                                onClose = { controller.modal = null },
                            )
                        }
                        is ModalState.UpdateAvailable -> Modal(onDismiss = { controller.modal = null }) {
                            UpdateView(m.release, container, onExit = onExit, onClose = { controller.modal = null })
                        }
                        ModalState.ConfirmExit -> androidx.compose.material3.AlertDialog(
                            onDismissRequest = { controller.modal = null },
                            title = { Text("Quit LinkLoad?") },
                            text = { Text("${container.downloads.activeCount} download(s) are still running. Quitting will stop them.") },
                            confirmButton = { TextButton(onClick = onExit) { Text("Quit", color = MaterialTheme.colorScheme.error) } },
                            dismissButton = { TextButton(onClick = { controller.modal = null }) { Text("Keep downloading") } },
                        )
                    }
                }
            }
        }
    }
}

private suspend fun maybeAutoUpdate(container: AppContainer) {
    val s = container.settings.current
    if (!s.autoUpdateEngine || s.useSystemBinaries) return
    val now = System.currentTimeMillis()
    if (now - s.lastEngineUpdateCheck < 24 * 3600 * 1000L) return
    container.settings.update { it.copy(lastEngineUpdateCheck = now) }
    when (val r = withContext(Dispatchers.IO) { container.tools.updateYtDlp() }) {
        is UpdateResult.Updated -> container.toaster.show("Updated download engine to ${r.version}", ToastKind.SUCCESS, durationMs = 4000)
        else -> Unit // failures are silent here; the app keeps working with the current engine
    }
}

@Composable
private fun Splash() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun MainLayout(
    container: AppContainer,
    controller: AppController,
    appIcon: Painter,
    theme: ThemeMode,
    jobs: List<DownloadJob>,
    history: List<HistoryEntry>,
    destinationLabel: () -> String,
    startDownload: (Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toaster = container.toaster
    val settings by container.settings.settings.collectAsState()
    var engine by remember { mutableStateOf<EngineInfo?>(null) }
    var updating by remember { mutableStateOf(false) }
    var checkingApp by remember { mutableStateOf(false) }
    val connectedAccounts by container.accounts.accounts.collectAsState()
    val driveToken by container.drive.token.collectAsState()

    suspend fun refreshEngine() {
        val t = container.tools
        engine = withContext(Dispatchers.IO) {
            EngineInfo(t.version(Tool.YT_DLP), t.version(Tool.FFMPEG), t.version(Tool.DENO), (t.state.value as? ToolsState.Ready)?.usingSystem == true, t.version(Tool.GALLERY_DL))
        }
    }

    fun updateEngine() {
        updating = true
        scope.launch {
            when (val r = withContext(Dispatchers.IO) { container.tools.updateYtDlp() }) {
                is UpdateResult.Updated -> toaster.show("Updated download engine to ${r.version}", ToastKind.SUCCESS)
                is UpdateResult.UpToDate -> toaster.show("The download engine is up to date (${r.version})", ToastKind.INFO)
                is UpdateResult.Failed -> toaster.show(r.message, ToastKind.ERROR)
            }
            container.settings.update { it.copy(lastEngineUpdateCheck = System.currentTimeMillis()) }
            refreshEngine()
            updating = false
        }
    }

    fun repairEngine() {
        toaster.show("Re-downloading the download engine…", ToastKind.INFO)
        container.ioScope.launch { container.tools.repair() }
    }

    Row(Modifier.fillMaxSize()) {
        val active = jobs.count { it.isActive }
        NavigationRail(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            header = {
                Image(appIcon, "LinkLoad", Modifier.padding(top = Space.m, bottom = Space.l).size(40.dp).clip(Corner.small))
            },
        ) {
            Screen.entries.forEach { s ->
                NavigationRailItem(
                    selected = controller.screen == s,
                    onClick = { controller.screen = s },
                    label = { Text(s.label) },
                    icon = {
                        val icon = when (s) {
                            Screen.HOME -> AppIcons.Home
                            Screen.DOWNLOADS -> AppIcons.Download
                            Screen.LIBRARY -> AppIcons.Library
                            Screen.ACCOUNTS -> AppIcons.Accounts
                            Screen.SETTINGS -> AppIcons.Settings
                        }
                        if (s == Screen.DOWNLOADS && active > 0) {
                            BadgedBox(badge = { Badge { Text("$active") } }) { Icon(icon, s.label) }
                        } else Icon(icon, s.label)
                    },
                )
            }
            Spacer(Modifier.weight(1f))
            val (nextIcon, nextTheme, tip) = when (theme) {
                ThemeMode.SYSTEM -> Triple(AppIcons.AutoMode, ThemeMode.LIGHT, "Theme: System (click for Light)")
                ThemeMode.LIGHT -> Triple(AppIcons.LightMode, ThemeMode.DARK, "Theme: Light (click for Dark)")
                ThemeMode.DARK -> Triple(AppIcons.DarkMode, ThemeMode.SYSTEM, "Theme: Dark (click for System)")
            }
            app.linkload.ui.components.TipIconButton(nextIcon, tip, { container.settings.update { it.copy(theme = nextTheme) } }, modifier = Modifier.padding(bottom = Space.l))
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        AnimatedContent(controller.screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen", modifier = Modifier.fillMaxSize()) { screen ->
            when (screen) {
                Screen.HOME -> HomeScreen(
                    vm = container.home,
                    destinationLabel = destinationLabel(),
                    recent = if (settings.showRecent) history else emptyList(),
                    inputFocus = controller.inputFocus,
                    onInputFocused = { controller.inputFocused = it },
                    onDownload = startDownload,
                    onOpenCardEditor = { controller.modal = ModalState.CardEditor(it) },
                    onPasteFromClipboard = { OsIntegration.readClipboardText()?.let(container.home::paste) },
                    onOpenUrl = { OsIntegration.openUrl(it) },
                    onCopyText = { OsIntegration.copyText(it); toaster.show("Text copied", ToastKind.INFO, durationMs = 2000) },
                    timelineFramesFor = { info, frameScope -> TimelineFrames.create(info, frameScope, container.tools.paths?.ffmpeg) },
                    onOpenRecent = { e -> e.files.firstOrNull()?.let { OsIntegration.open(Path.of(it)) } },
                    onShowAllRecent = { controller.screen = Screen.LIBRARY },
                    onHideRecent = {
                        container.settings.update { it.copy(showRecent = false) }
                        toaster.show("Recent is hidden. You can turn it back on in Settings.", ToastKind.INFO,
                            listOf(ToastAction("Undo") { container.settings.update { it.copy(showRecent = true) } }))
                    },
                    onOpenSignInSettings = { controller.screen = Screen.ACCOUNTS },
                    isSignedIn = { platform -> platform in connectedAccounts },
                )
                Screen.DOWNLOADS -> DownloadsScreen(
                    jobs = jobs,
                    onCancel = container.downloads::cancel,
                    onStop = container.downloads::stopRecording,
                    onRetry = container.downloads::retry,
                    onRemove = container.downloads::remove,
                    onClearFinished = container.downloads::clearFinished,
                    onOpen = { j -> j.outputFiles.firstOrNull()?.let(OsIntegration::open) },
                    onReveal = { j -> j.outputFiles.firstOrNull()?.let(OsIntegration::reveal) ?: OsIntegration.reveal(j.destinationDir) },
                    onDetails = { controller.modal = ModalState.Details(it) },
                    onRepairEngine = ::repairEngine,
                    onUpdateEngine = ::updateEngine,
                    onPickFolder = { j ->
                        scope.launch {
                            val dir = pickFolder("Save to…") ?: return@launch
                            container.downloads.remove(j.id)
                            container.downloads.enqueue(j.request, dir)
                        }
                    },
                    onGoHome = { controller.focusInput() },
                    onOpenSignInSettings = { controller.screen = Screen.ACCOUNTS },
                )
                Screen.LIBRARY -> LibraryScreen(
                    entries = history,
                    view = settings.libraryView,
                    actions = object : LibraryActions {
                        override fun open(path: Path) { if (!OsIntegration.open(path)) toaster.show("Couldn't open ${path.fileName}", ToastKind.ERROR) }
                        override fun reveal(path: Path) { OsIntegration.reveal(path) }
                        override fun copyPaths(paths: List<Path>) {
                            OsIntegration.copyText(paths.joinToString("\n"))
                            toaster.show(if (paths.size == 1) "Path copied" else "${paths.size} paths copied", ToastKind.INFO, durationMs = 2000)
                        }
                        override fun delete(entries: List<HistoryEntry>, deleteFiles: Boolean) {
                            scope.launch {
                                var failed = 0
                                if (deleteFiles) withContext(Dispatchers.IO) {
                                    entries.flatMap { it.files }.forEach { f ->
                                        if (runCatching { Files.deleteIfExists(Path.of(f)) }.isFailure) failed++
                                    }
                                }
                                container.history.remove(entries.map { it.id }.toSet())
                                toaster.show(
                                    when {
                                        failed > 0 -> "Couldn't delete $failed file(s)"
                                        deleteFiles -> "Deleted"
                                        else -> "Removed from library"
                                    },
                                    if (failed > 0) ToastKind.ERROR else ToastKind.INFO,
                                )
                            }
                        }
                        override fun redownload(entry: HistoryEntry) {
                            container.home.paste(entry.sourceUrl)
                            controller.screen = Screen.HOME
                        }
                        override fun shrinkOrClean(entry: HistoryEntry) { controller.modal = ModalState.ProcessFiles(entry) }
                        override fun setView(view: LibraryView) = container.settings.update { it.copy(libraryView = view) }
                        override val uploadToDrive: ((HistoryEntry) -> Unit)? = if (driveToken == null) null else { entry ->
                            toaster.show("Uploading to Google Drive…", ToastKind.INFO, durationMs = 3000)
                            container.ioScope.launch {
                                val result = runCatching {
                                    entry.files.map { Path.of(it) }.filter { Files.exists(it) }
                                        .forEach { container.drive.upload(it, container.settings.current.driveFolder) }
                                }
                                withContext(Dispatchers.Main) {
                                    result.fold(
                                        { toaster.show("Uploaded to Google Drive", ToastKind.SUCCESS) },
                                        { e -> toaster.show(e.message ?: "Upload failed", ToastKind.ERROR) },
                                    )
                                }
                            }
                        }
                    },
                    onGoHome = { controller.focusInput() },
                )
                Screen.ACCOUNTS -> AccountsScreen(
                    accounts = container.accounts,
                    drive = container.drive,
                    settings = settings,
                    onChangeSettings = { container.settings.update(it) },
                    onOpenUrl = { OsIntegration.openUrl(it) },
                    onMessage = { msg, isError -> toaster.show(msg, if (isError) ToastKind.ERROR else ToastKind.SUCCESS) },
                    onConnect = { controller.modal = ModalState.ConnectSite(it) },
                )
                Screen.SETTINGS -> {
                    LaunchedEffect(Unit) { refreshEngine() }
                    SettingsScreen(
                        settings = settings,
                        defaultFolder = AppDirs.defaultDownloads.toString(),
                        engine = engine,
                        updating = updating,
                        onChange = { container.settings.update(it) },
                        onPickFolder = { scope.launch { pickFolder("Default download folder")?.let { p -> container.settings.update { it.copy(downloadDir = p.toString()) } } } },
                        onUpdateEngine = ::updateEngine,
                        onRepairEngine = ::repairEngine,
                        onOpenLogs = { OsIntegration.open(AppDirs.logs) },
                        onShowLicenses = { controller.modal = ModalState.Licenses },
                        onCheckAppUpdate = {
                            checkingApp = true
                            scope.launch {
                                val r = runCatching { container.updater.check() }
                                checkingApp = false
                                r.fold(
                                    { rel -> if (rel != null) controller.modal = ModalState.UpdateAvailable(rel) else toaster.show("You're on the latest version", ToastKind.INFO) },
                                    { toaster.show("Couldn't check for updates", ToastKind.ERROR) },
                                )
                            }
                        },
                        checkingAppUpdate = checkingApp,
                    )
                }
            }
        }
    }

    // focus the paste field on first show
    LaunchedEffect(Unit) { runCatching { controller.inputFocus.requestFocus() } }
}

@Composable
private fun DetailsView(job: DownloadJob, onCopy: (String) -> Unit, onClose: () -> Unit) {
    val text = buildString {
        appendLine("Title: ${job.request.title}")
        appendLine("Source: ${job.request.sourceUrl}")
        appendLine("Folder: ${job.destinationDir}")
        appendLine("State: ${job.state}")
        job.error?.let { appendLine("Error: ${it.message}") }
        appendLine()
        append(job.error?.details ?: job.log.joinToString("\n"))
    }
    Column(Modifier.widthIn(max = 860.dp).padding(Space.xl)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Details", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { onCopy(text) }) { Text("Copy") }
            app.linkload.ui.components.TipIconButton(AppIcons.Close, "Close", onClose)
        }
        Spacer(Modifier.height(Space.m))
        Surface(shape = Corner.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            SelectionContainer {
                Text(
                    text,
                    fontFamily = Mono,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().height(460.dp).verticalScroll(rememberScrollState()).padding(Space.m),
                )
            }
        }
    }
}

@Composable
private fun LicensesView(onClose: () -> Unit) {
    val text = remember {
        object {}.javaClass.getResourceAsStream("/THIRD_PARTY_NOTICES.md")?.use { it.readBytes().decodeToString() } ?: "See THIRD_PARTY_NOTICES.md"
    }
    Column(Modifier.widthIn(max = 760.dp).padding(Space.xl)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Third-party licenses", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            app.linkload.ui.components.TipIconButton(AppIcons.Close, "Close", onClose)
        }
        Spacer(Modifier.height(Space.m))
        SelectionContainer {
            Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.height(480.dp).verticalScroll(rememberScrollState()))
        }
    }
}


@Composable
private fun UpdateView(release: AppRelease, container: AppContainer, onExit: () -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val installer = release.installer
    Column(Modifier.widthIn(min = 460.dp, max = 640.dp).padding(Space.xl)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("LinkLoad ${release.version} is available", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            app.linkload.ui.components.TipIconButton(AppIcons.Close, "Close", onClose)
        }
        Text("You have ${AppInfo.version}.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (release.notes.isNotBlank()) {
            Spacer(Modifier.height(Space.m))
            Surface(shape = Corner.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Text(release.notes, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().height(200.dp).verticalScroll(rememberScrollState()).padding(Space.m))
            }
        }
        Spacer(Modifier.height(Space.l))
        if (busy) {
            val p = progress
            if (p == null) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            else androidx.compose.material3.LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(Space.m))
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall); Spacer(Modifier.height(Space.s)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { OsIntegration.openUrl(release.pageUrl) }) { Text("Release page") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Later") }
            if (Os.isWindows && installer != null) {
                androidx.compose.material3.Button(
                    enabled = !busy,
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            try {
                                val msi = container.updater.download(installer) { progress = it }
                                if (container.downloads.activeCount > 0) container.downloads.cancelAll()
                                container.updater.launchInstaller(msi)
                                onExit() // the installer replaces the app; it must not be running
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = "Couldn't download the update: ${e.message}"
                                busy = false
                            }
                        }
                    },
                    shape = Corner.medium,
                ) { Text("Download & install") }
            } else {
                androidx.compose.material3.Button(onClick = { OsIntegration.openUrl(installer?.url ?: release.pageUrl); onClose() }, shape = Corner.medium) {
                    Text("Download")
                }
            }
        }
    }
}
