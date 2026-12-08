package app.linkload

import app.linkload.core.queue.DownloadManager
import app.linkload.core.storage.HistoryRepo
import app.linkload.core.storage.SettingsRepo
import app.linkload.core.tools.ToolManager
import app.linkload.core.x.XService
import app.linkload.core.ytdlp.YtDlpClient
import app.linkload.ui.components.Toaster
import app.linkload.ui.home.HomeViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Manual dependency injection: one place that builds everything. */
class AppContainer {
    /** UI-bound work (view models). */
    val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** Background work that should outlive a screen (downloads, tool installs). */
    val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settings = SettingsRepo()
    val history = HistoryRepo()
    val tools = ToolManager(useSystemBinaries = { settings.current.useSystemBinaries })
    val x = XService()
    val ytDlp = YtDlpClient(tools)
    val downloads = DownloadManager(tools, x, settings, history, ioScope)
    val home = HomeViewModel(ytDlp, x, downloads, settings, uiScope)
    val toaster = Toaster()

    fun shutdown() {
        downloads.cancelAll()
        settings.flush()
        uiScope.cancel()
        ioScope.cancel()
    }
}
