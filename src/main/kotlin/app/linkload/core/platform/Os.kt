package app.linkload.core.platform

import org.slf4j.LoggerFactory
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

enum class OsType { WINDOWS, MAC, LINUX }

object Os {
    val type: OsType = System.getProperty("os.name").lowercase().let {
        when {
            it.contains("win") -> OsType.WINDOWS
            it.contains("mac") || it.contains("darwin") -> OsType.MAC
            else -> OsType.LINUX
        }
    }
    val isWindows get() = type == OsType.WINDOWS
    val isMac get() = type == OsType.MAC

    /** "x64" or "arm64". */
    val arch: String = System.getProperty("os.arch").lowercase().let {
        if (it.contains("aarch64") || it.contains("arm64")) "arm64" else "x64"
    }

    val exe: String get() = if (isWindows) ".exe" else ""
}

/** Per-OS application directories. */
object AppDirs {
    const val APP_NAME = "LinkLoad"

    val data: Path by lazy {
        val home = System.getProperty("user.home")
        val dir = when (Os.type) {
            OsType.WINDOWS -> Paths.get(System.getenv("APPDATA") ?: "$home\\AppData\\Roaming", APP_NAME)
            OsType.MAC -> Paths.get(home, "Library", "Application Support", APP_NAME)
            OsType.LINUX -> Paths.get(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.local/share", "linkload")
        }
        Files.createDirectories(dir)
        dir
    }

    val bin: Path get() = data.resolve("bin").also { Files.createDirectories(it) }
    val logs: Path get() = data.resolve("logs").also { Files.createDirectories(it) }
    val temp: Path get() = data.resolve("tmp").also { Files.createDirectories(it) }

    val defaultDownloads: Path by lazy {
        val home = Paths.get(System.getProperty("user.home"))
        val downloads = home.resolve("Downloads").takeIf { Files.isDirectory(it) } ?: home
        downloads.resolve(APP_NAME)
    }
}

/** Opening files, revealing them, clipboard. All best effort, never throws. */
object OsIntegration {
    private val log = LoggerFactory.getLogger(OsIntegration::class.java)

    fun open(path: Path): Boolean = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            Desktop.getDesktop().open(path.toFile()); true
        } else {
            launch(
                when (Os.type) {
                    OsType.WINDOWS -> listOf("cmd", "/c", "start", "", path.toString())
                    OsType.MAC -> listOf("open", path.toString())
                    OsType.LINUX -> listOf("xdg-open", path.toString())
                },
            )
        }
    }.onFailure { log.warn("open failed for {}", path, it) }.getOrDefault(false)

    fun reveal(path: Path): Boolean = runCatching {
        val target = path.toAbsolutePath()
        when (Os.type) {
            OsType.WINDOWS ->
                if (Files.exists(target)) launch(listOf("explorer.exe", "/select,", target.toString()))
                else launch(listOf("explorer.exe", (target.parent ?: target).toString()))
            OsType.MAC ->
                if (Files.exists(target)) launch(listOf("open", "-R", target.toString()))
                else launch(listOf("open", (target.parent ?: target).toString()))
            OsType.LINUX -> {
                val uri = target.toUri().toString()
                val viaDbus = Files.exists(target) && launch(
                    listOf(
                        "dbus-send", "--session", "--dest=org.freedesktop.FileManager1", "--type=method_call",
                        "/org/freedesktop/FileManager1", "org.freedesktop.FileManager1.ShowItems",
                        "array:string:$uri", "string:",
                    ),
                    waitForSuccess = true,
                )
                viaDbus || launch(listOf("xdg-open", (if (Files.isDirectory(target)) target else target.parent).toString()))
            }
        }
    }.onFailure { log.warn("reveal failed for {}", path, it) }.getOrDefault(false)

    fun openUrl(url: String): Boolean = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url)); true
        } else {
            launch(
                when (Os.type) {
                    OsType.WINDOWS -> listOf("rundll32", "url.dll,FileProtocolHandler", url)
                    OsType.MAC -> listOf("open", url)
                    OsType.LINUX -> listOf("xdg-open", url)
                },
            )
        }
    }.getOrDefault(false)

    fun readClipboardText(): String? = runCatching {
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        if (cb.isDataFlavorAvailable(DataFlavor.stringFlavor)) cb.getData(DataFlavor.stringFlavor) as? String else null
    }.getOrNull()

    fun copyText(text: String) {
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
    }

    private fun launch(cmd: List<String>, waitForSuccess: Boolean = false): Boolean {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        // Drain output so the child never blocks.
        Thread { runCatching { p.inputStream.readAllBytes() } }.apply { isDaemon = true }.start()
        return if (waitForSuccess) p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0 else true
    }
}
