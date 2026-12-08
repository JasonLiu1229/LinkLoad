package app.linkload.core.tools

import app.linkload.core.platform.AppDirs
import app.linkload.core.platform.Os
import app.linkload.core.platform.OsType
import app.linkload.core.process.ProcessRunner
import app.linkload.core.ytdlp.ToolPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

enum class Tool(val label: String) {
    YT_DLP("Download engine (yt-dlp)"),
    FFMPEG("Video converter (ffmpeg)"),
    DENO("YouTube helper (Deno)"),
    GALLERY_DL("Photo downloader (gallery-dl)"),
}

data class ToolProgress(val tool: Tool, val fraction: Float?, val bytes: Long, val totalBytes: Long?, val done: Boolean = false, val error: String? = null)

sealed interface ToolsState {
    data object Checking : ToolsState
    data class Missing(val tools: List<Tool>) : ToolsState
    data class Installing(val progress: Map<Tool, ToolProgress>) : ToolsState
    data class Ready(val paths: ToolPaths, val usingSystem: Boolean) : ToolsState
    data class Failed(val message: String, val missing: List<Tool>) : ToolsState
}

sealed interface UpdateResult {
    data class Updated(val version: String) : UpdateResult
    data class UpToDate(val version: String) : UpdateResult
    data class Failed(val message: String) : UpdateResult
}

/**
 * Finds, installs and updates yt-dlp, ffmpeg/ffprobe and deno (PLAN §5.1).
 * Binaries are downloaded once into the app data dir, from official release sources.
 */
class ToolManager(
    private val binDir: Path = AppDirs.bin,
    private val useSystemBinaries: () -> Boolean = { false },
) {
    private val log = LoggerFactory.getLogger(ToolManager::class.java)
    private val http: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(20))
        .build()

    private val _state = MutableStateFlow<ToolsState>(ToolsState.Checking)
    val state: StateFlow<ToolsState> = _state.asStateFlow()

    val paths: ToolPaths? get() = (state.value as? ToolsState.Ready)?.paths

    private fun bundled(name: String): Path = binDir.resolve(name + Os.exe)

    private val ytDlpPath get() = bundled("yt-dlp")
    private val ffmpegPath get() = bundled("ffmpeg")
    private val ffprobePath get() = bundled("ffprobe")
    private val denoPath get() = bundled("deno")
    private val galleryDlPath get() = bundled("gallery-dl")

    /** gallery-dl ships standalone builds for Windows and x64 Linux only; macOS uses Homebrew's. */
    val canInstallGalleryDl: Boolean get() = Os.isWindows || (Os.type == OsType.LINUX && Os.arch == "x64")

    private fun galleryDlLocation(): String? =
        galleryDlPath.takeIf { it.isRegularFile() }?.toString() ?: findOnPath("gallery-dl")?.toString()

    /** Checks which tools are present and publishes [state]. */
    suspend fun check(): ToolsState = withContext(Dispatchers.IO) {
        _state.value = ToolsState.Checking
        val result = if (useSystemBinaries()) {
            val ytdlp = findOnPath("yt-dlp")
            val ffmpeg = findOnPath("ffmpeg")
            val deno = findOnPath("deno")
            val missing = buildList {
                if (ytdlp == null) add(Tool.YT_DLP)
                if (ffmpeg == null) add(Tool.FFMPEG)
            }
            if (missing.isEmpty()) {
                ToolsState.Ready(
                    ToolPaths(ytdlp.toString(), ffmpeg!!.parent?.toString(), ffmpeg.toString(), deno?.toString(), findOnPath("gallery-dl")?.toString()),
                    usingSystem = true,
                )
            } else ToolsState.Failed("Couldn't find ${missing.joinToString { it.label }} on your PATH.", missing)
        } else {
            val missing = buildList {
                if (!ytDlpPath.isRegularFile()) add(Tool.YT_DLP)
                if (!ffmpegPath.isRegularFile() || !ffprobePath.isRegularFile()) add(Tool.FFMPEG)
                if (!denoPath.isRegularFile()) add(Tool.DENO)
            }
            if (missing.isEmpty()) readyBundled() else ToolsState.Missing(missing)
        }
        _state.value = result
        result
    }

    private fun readyBundled() = ToolsState.Ready(
        ToolPaths(ytDlpPath.toString(), binDir.toString(), ffmpegPath.toString(), denoPath.toString(), galleryDlLocation()),
        usingSystem = false,
    )

    /** Downloads every missing tool. Safe to call again after a failure. */
    suspend fun installMissing() = withContext(Dispatchers.IO) {
        val missing = when (val s = check()) {
            is ToolsState.Missing -> s.tools
            is ToolsState.Failed -> s.missing
            else -> return@withContext
        }
        val progress = missing.associateWith { ToolProgress(it, 0f, 0, null) }.toMutableMap()
        _state.value = ToolsState.Installing(progress.toMap())

        fun report(p: ToolProgress) {
            progress[p.tool] = p
            _state.value = ToolsState.Installing(progress.toMap())
        }

        val errors = mutableListOf<Tool>()
        for (tool in missing) {
            coroutineContext.ensureActive()
            try {
                when (tool) {
                    Tool.YT_DLP -> installYtDlp { report(it) }
                    Tool.FFMPEG -> installFfmpeg { report(it) }
                    Tool.DENO -> installDeno { report(it) }
                    Tool.GALLERY_DL -> installGalleryDl { report(it) }
                }
                report(progress.getValue(tool).copy(fraction = 1f, done = true))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Installing {} failed", tool, e)
                errors += tool
                report(progress.getValue(tool).copy(error = e.message ?: e.javaClass.simpleName))
            }
        }
        if (errors.isEmpty()) {
            _state.value = readyBundled()
        } else {
            _state.value = ToolsState.Failed(
                "Couldn't download ${errors.joinToString { it.label }}. Check your internet connection and try again.",
                errors,
            )
        }
    }

    // ------------------------------------------------------------------ yt-dlp

    private suspend fun installYtDlp(report: (ToolProgress) -> Unit) {
        val asset = when (Os.type) {
            OsType.WINDOWS -> "yt-dlp.exe"
            OsType.MAC -> "yt-dlp_macos"
            OsType.LINUX -> if (Os.arch == "arm64") "yt-dlp_linux_aarch64" else "yt-dlp_linux"
        }
        val base = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/"
        val tmp = binDir.resolve("$asset.download")
        download(base + asset, tmp) { done, total -> report(ToolProgress(Tool.YT_DLP, total?.let { done.toFloat() / it }, done, total)) }
        // Verify against the published checksum list.
        val sums = runCatching { fetchText(base + "SHA2-256SUMS") }.getOrNull()
        val expected = sums?.lineSequence()?.map { it.trim().split(Regex("\\s+")) }
            ?.firstOrNull { it.size >= 2 && it.last().removePrefix("*") == asset }?.first()
        verify(tmp, expected)
        moveExecutable(tmp, ytDlpPath)
    }

    // ------------------------------------------------------------------ ffmpeg

    private suspend fun installFfmpeg(report: (ToolProgress) -> Unit) {
        val work = Files.createTempDirectory(AppDirs.temp, "ffmpeg")
        try {
            when (Os.type) {
                OsType.WINDOWS, OsType.LINUX -> {
                    // yt-dlp's own FFmpeg builds (BtbN based, with fixes yt-dlp relies on).
                    val target = when {
                        Os.isWindows -> "win64-gpl.zip"
                        Os.arch == "arm64" -> "linuxarm64-gpl.tar.xz"
                        else -> "linux64-gpl.tar.xz"
                    }
                    val name = "ffmpeg-master-latest-$target"
                    val urls = listOf(
                        "https://github.com/yt-dlp/FFmpeg-Builds/releases/download/latest/$name",
                        "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/$name",
                    )
                    val archive = work.resolve(name)
                    downloadFirst(urls, archive) { d, t -> report(ToolProgress(Tool.FFMPEG, t?.let { d.toFloat() / it }, d, t)) }
                    report(ToolProgress(Tool.FFMPEG, null, 0, null))
                    val out = work.resolve("x")
                    if (name.endsWith(".zip")) unzip(archive, out) else untar(archive, out)
                    moveExecutable(findFile(out, "ffmpeg" + Os.exe), ffmpegPath)
                    moveExecutable(findFile(out, "ffprobe" + Os.exe), ffprobePath)
                }
                OsType.MAC -> {
                    val arch = if (Os.arch == "arm64") "arm64" else "amd64"
                    for ((exe, target) in listOf("ffmpeg" to ffmpegPath, "ffprobe" to ffprobePath)) {
                        val urls = listOf(
                            "https://ffmpeg.martin-riedl.de/redirect/latest/macos/$arch/release/$exe.zip",
                            // Intel build; runs under Rosetta on Apple Silicon.
                            if (exe == "ffmpeg") "https://evermeet.cx/ffmpeg/getrelease/zip" else "https://evermeet.cx/ffmpeg/getrelease/ffprobe/zip",
                        )
                        val archive = work.resolve("$exe.zip")
                        downloadFirst(urls, archive) { d, t -> report(ToolProgress(Tool.FFMPEG, t?.let { d.toFloat() / it }, d, t)) }
                        val out = work.resolve("x-$exe")
                        unzip(archive, out)
                        moveExecutable(findFile(out, exe), target)
                    }
                }
            }
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    // ------------------------------------------------------------------ deno

    private suspend fun installDeno(report: (ToolProgress) -> Unit) {
        val triple = when (Os.type) {
            OsType.WINDOWS -> "x86_64-pc-windows-msvc"
            OsType.MAC -> if (Os.arch == "arm64") "aarch64-apple-darwin" else "x86_64-apple-darwin"
            OsType.LINUX -> if (Os.arch == "arm64") "aarch64-unknown-linux-gnu" else "x86_64-unknown-linux-gnu"
        }
        val url = "https://github.com/denoland/deno/releases/latest/download/deno-$triple.zip"
        val work = Files.createTempDirectory(AppDirs.temp, "deno")
        try {
            val archive = work.resolve("deno.zip")
            download(url, archive) { d, t -> report(ToolProgress(Tool.DENO, t?.let { d.toFloat() / it }, d, t)) }
            val expected = runCatching { fetchText("$url.sha256sum") }.getOrNull()
                ?.let { Regex("\\b[0-9a-fA-F]{64}\\b").find(it)?.value }
            verify(archive, expected)
            val out = work.resolve("x")
            unzip(archive, out)
            moveExecutable(findFile(out, "deno" + Os.exe), denoPath)
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    // ------------------------------------------------------------------ updates & versions

    /** `yt-dlp -U`. Only for the bundled binary (system installs are managed by the user's package manager). */
    suspend fun updateYtDlp(): UpdateResult {
        val p = paths ?: return UpdateResult.Failed("Download engine missing.")
        if ((state.value as? ToolsState.Ready)?.usingSystem == true) {
            return UpdateResult.Failed("You're using the system yt-dlp. Update it with your package manager.")
        }
        return try {
            val r = ProcessRunner.run(listOf(p.ytDlp, "-U"), timeoutMs = 180_000)
            val text = r.stdout + "\n" + r.stderr
            val version = Regex("(?:Updated yt-dlp to|Latest version:)\\s*(?:stable@)?([0-9.]+)").find(text)?.groupValues?.get(1)
                ?: version(Tool.YT_DLP) ?: "?"
            when {
                "Updated yt-dlp to" in text -> UpdateResult.Updated(version)
                "is up to date" in text -> UpdateResult.UpToDate(version)
                r.exitCode == 0 -> UpdateResult.UpToDate(version)
                else -> UpdateResult.Failed(text.lineSequence().lastOrNull { it.isNotBlank() } ?: "Update failed")
            }
        } catch (e: Exception) {
            UpdateResult.Failed(e.message ?: "Update failed")
        }
    }

    suspend fun version(tool: Tool): String? {
        val p = paths ?: return null
        val args = when (tool) {
            Tool.YT_DLP -> listOf(p.ytDlp, "--version")
            Tool.FFMPEG -> listOf(p.ffmpeg, "-version")
            Tool.DENO -> listOf(p.deno ?: return null, "--version")
            Tool.GALLERY_DL -> listOf(p.galleryDl ?: return null, "--version")
        }
        return runCatching { ProcessRunner.run(args, timeoutMs = 20_000) }.getOrNull()
            ?.takeIf { it.exitCode == 0 }?.stdout?.lineSequence()?.firstOrNull()?.let { line ->
                when (tool) {
                    Tool.FFMPEG -> line.removePrefix("ffmpeg version ").substringBefore(" ")
                    Tool.DENO -> line.removePrefix("deno ").substringBefore(" ")
                    Tool.YT_DLP, Tool.GALLERY_DL -> line.trim()
                }
            }
    }

    /** Deletes bundled tools and downloads them again. */
    suspend fun repair() = withContext(Dispatchers.IO) {
        listOf(ytDlpPath, ffmpegPath, ffprobePath, denoPath, galleryDlPath).forEach { Files.deleteIfExists(it) }
        installMissing()
        ensureGalleryDl()
    }

    /**
     * Installs gallery-dl in the background when the main tools are ready but it's missing (it's optional:
     * only photo posts need it). Returns true when it's available afterwards.
     */
    suspend fun ensureGalleryDl(): Boolean = withContext(Dispatchers.IO) {
        val ready = state.value as? ToolsState.Ready ?: return@withContext false
        if (ready.paths.galleryDl != null) return@withContext true
        if (ready.usingSystem || !canInstallGalleryDl) return@withContext false
        try {
            installGalleryDl { }
            _state.value = ready.copy(paths = ready.paths.copy(galleryDl = galleryDlLocation()))
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("gallery-dl install failed: {}", e.message)
            false
        }
    }

    private suspend fun installGalleryDl(report: (ToolProgress) -> Unit) {
        val asset = if (Os.isWindows) "gallery-dl.exe" else "gallery-dl.bin"
        // Development moved to Codeberg; ask its (Forgejo) API for the latest release, with a known version as fallback.
        val latest = runCatching {
            val body = fetchText("https://codeberg.org/api/v1/repos/mikf/gallery-dl/releases/latest")
            Regex("\"browser_download_url\"\\s*:\\s*\"([^\"]+/${Regex.escape(asset)})\"").find(body)?.groupValues?.get(1)
        }.getOrNull()
        val urls = listOfNotNull(latest, "https://codeberg.org/mikf/gallery-dl/releases/download/v1.32.21/$asset")
        val tmp = binDir.resolve("$asset.download")
        downloadFirst(urls, tmp) { d, t -> report(ToolProgress(Tool.GALLERY_DL, t?.let { d.toFloat() / it }, d, t)) }
        moveExecutable(tmp, galleryDlPath)
    }

    // ------------------------------------------------------------------ helpers

    private suspend fun downloadFirst(urls: List<String>, target: Path, onProgress: (Long, Long?) -> Unit) {
        var last: Exception? = null
        for (u in urls) {
            try {
                download(u, target, onProgress); return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("download failed from {}: {}", u, e.message)
                last = e
            }
        }
        throw last ?: IllegalStateException("No download source")
    }

    private suspend fun download(url: String, target: Path, onProgress: (Long, Long?) -> Unit) {
        log.info("downloading {}", url)
        val req = HttpRequest.newBuilder(URI(url))
            .header("User-Agent", "LinkLoad/1.0 (+desktop app)")
            .timeout(Duration.ofMinutes(10))
            .GET().build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream())
        if (resp.statusCode() !in 200..299) {
            resp.body().close()
            throw java.io.IOException("HTTP ${resp.statusCode()} for $url")
        }
        val total = resp.headers().firstValueAsLong("content-length").let { if (it.isPresent && it.asLong > 0) it.asLong else null }
        Files.createDirectories(target.parent)
        resp.body().use { input ->
            Files.newOutputStream(target).use { out ->
                val buf = ByteArray(256 * 1024)
                var done = 0L
                var lastReport = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (done - lastReport > 512 * 1024) {
                        onProgress(done, total); lastReport = done
                    }
                }
                onProgress(done, total)
            }
        }
    }

    private fun fetchText(url: String): String {
        val req = HttpRequest.newBuilder(URI(url)).header("User-Agent", "LinkLoad/1.0").timeout(Duration.ofSeconds(30)).GET().build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() !in 200..299) throw java.io.IOException("HTTP ${resp.statusCode()}")
        return resp.body()
    }

    private fun verify(file: Path, expectedSha256: String?) {
        if (expectedSha256 == null) {
            log.warn("No checksum published for {}, skipping verification", file.name); return
        }
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file).use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf); if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(expectedSha256, ignoreCase = true)) {
            Files.deleteIfExists(file)
            throw SecurityException("Checksum mismatch for ${file.name}")
        }
    }

    private fun unzip(archive: Path, out: Path) {
        Files.createDirectories(out)
        val root = out.toAbsolutePath().normalize()
        ZipInputStream(Files.newInputStream(archive)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val dest = root.resolve(entry.name).normalize()
                require(dest.startsWith(root)) { "Bad zip entry ${entry.name}" } // zip-slip guard
                if (entry.isDirectory) Files.createDirectories(dest)
                else {
                    Files.createDirectories(dest.parent)
                    Files.copy(zip, dest, StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }

    private suspend fun untar(archive: Path, out: Path) {
        Files.createDirectories(out)
        val r = ProcessRunner.run(listOf("tar", "-xJf", archive.toString(), "-C", out.toString()), timeoutMs = 300_000)
        if (r.exitCode != 0) throw java.io.IOException("Couldn't extract ffmpeg: ${r.stderr.take(300)}")
    }

    private fun findFile(dir: Path, name: String): Path =
        Files.walk(dir).use { s -> s.filter { it.isRegularFile() && it.fileName.toString() == name }.findFirst().orElse(null) }
            ?: throw java.io.IOException("$name not found in download")

    private fun moveExecutable(from: Path, to: Path) {
        Files.createDirectories(to.parent)
        Files.move(from, to, StandardCopyOption.REPLACE_EXISTING)
        if (!Os.isWindows) {
            to.toFile().setExecutable(true, false)
            if (Os.isMac) runCatching {
                ProcessBuilder("xattr", "-d", "com.apple.quarantine", to.toString()).redirectErrorStream(true).start().waitFor()
            }
        }
    }

    private fun findOnPath(name: String): Path? {
        val path = System.getenv("PATH") ?: return null
        val names = if (Os.isWindows) listOf("$name.exe", "$name.cmd", "$name.bat") else listOf(name)
        val extra = if (Os.isMac) listOf("/opt/homebrew/bin", "/usr/local/bin") else emptyList()
        for (dir in path.split(java.io.File.pathSeparator) + extra) {
            for (n in names) {
                val p = runCatching { Path.of(dir, n) }.getOrNull() ?: continue
                if (p.exists() && Files.isExecutable(p)) return p
            }
        }
        return null
    }
}
