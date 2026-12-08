package app.linkload.core.update

import app.linkload.core.platform.AppDirs
import app.linkload.core.platform.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.coroutines.coroutineContext

object AppInfo {
    /** GitHub repository that publishes LinkLoad releases. */
    const val REPO = "JasonLiu1229/LinkLoad"

    /** Set at build time from Gradle's `appVersion` (resource written by the build), "dev" when unknown. */
    val version: String by lazy {
        System.getProperty("jpackage.app-version")
            ?: AppInfo::class.java.getResourceAsStream("/linkload-version.txt")?.use { it.readBytes().decodeToString().trim() }
            ?: "0.0.0"
    }
}

data class ReleaseAsset(val name: String, val url: String, val size: Long)

data class AppRelease(val version: String, val notes: String, val pageUrl: String, val assets: List<ReleaseAsset>) {
    /** Installer for this OS (MSI on Windows, DMG on macOS, DEB on Linux). */
    val installer: ReleaseAsset?
        get() = assets.firstOrNull {
            it.name.endsWith(
                when {
                    Os.isWindows -> ".msi"
                    Os.isMac -> ".dmg"
                    else -> ".deb"
                },
                ignoreCase = true,
            )
        }
}

/** Version handling. Pure, tested. */
object Versions {
    /** "v1.2.10" → [1, 2, 10]; non-numeric parts end the version ("1.3.0-beta" → [1, 3, 0]). */
    fun parse(v: String): List<Int> = v.trim().removePrefix("v").removePrefix("V")
        .split('.', '-', '+').map { it.takeWhile(Char::isDigit) }.takeWhile { it.isNotEmpty() }.map { it.toInt() }

    fun isNewer(candidate: String, current: String): Boolean {
        val a = parse(candidate)
        val b = parse(current)
        if (a.isEmpty()) return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun parseRelease(text: String): AppRelease? {
        val o = Json.parseToJsonElement(text).jsonObject
        if ((o["draft"] as? JsonPrimitive)?.booleanOrNull == true || (o["prerelease"] as? JsonPrimitive)?.booleanOrNull == true) return null
        val tag = (o["tag_name"] as? JsonPrimitive)?.content ?: return null
        val assets = (o["assets"] as? JsonArray)?.mapNotNull { e ->
            val a = e as? JsonObject ?: return@mapNotNull null
            ReleaseAsset(
                (a["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null,
                (a["browser_download_url"] as? JsonPrimitive)?.content ?: return@mapNotNull null,
                (a["size"] as? JsonPrimitive)?.longOrNull ?: 0,
            )
        }.orEmpty()
        return AppRelease(
            version = tag.removePrefix("v"),
            notes = (o["body"] as? JsonPrimitive)?.content.orEmpty(),
            pageUrl = (o["html_url"] as? JsonPrimitive)?.content ?: "https://github.com/${AppInfo.REPO}/releases",
            assets = assets,
        )
    }
}

/**
 * Checks GitHub Releases for a newer LinkLoad. On Windows it downloads the MSI and runs it (the installer
 * upgrades in place: same upgrade UUID); elsewhere it opens the release page.
 */
class AppUpdater {
    private val log = LoggerFactory.getLogger(AppUpdater::class.java)
    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(15)).build()

    /** The newer release, or null when up to date / no releases yet. */
    suspend fun check(): AppRelease? = withContext(Dispatchers.IO) {
        val req = HttpRequest.newBuilder(URI("https://api.github.com/repos/${AppInfo.REPO}/releases/latest"))
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "LinkLoad/${AppInfo.version}")
            .timeout(Duration.ofSeconds(20)).GET().build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
        when (resp.statusCode()) {
            404 -> null // no releases published yet
            in 200..299 -> Versions.parseRelease(resp.body())?.takeIf { Versions.isNewer(it.version, AppInfo.version) }
            else -> throw IOException("GitHub answered ${resp.statusCode()}")
        }
    }

    /** Downloads the installer; returns its path. */
    suspend fun download(asset: ReleaseAsset, onProgress: (Float?) -> Unit): Path = withContext(Dispatchers.IO) {
        val target = AppDirs.temp.resolve(asset.name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        val resp = http.send(
            HttpRequest.newBuilder(URI(asset.url)).header("User-Agent", "LinkLoad/${AppInfo.version}").timeout(Duration.ofMinutes(15)).GET().build(),
            HttpResponse.BodyHandlers.ofInputStream(),
        )
        if (resp.statusCode() !in 200..299) throw IOException("Download failed (HTTP ${resp.statusCode()})")
        val total = asset.size.takeIf { it > 0 }
        resp.body().use { input ->
            Files.newOutputStream(target).use { out ->
                val buf = ByteArray(256 * 1024)
                var done = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    onProgress(total?.let { (done.toDouble() / it).toFloat() })
                }
            }
        }
        target
    }

    /** Windows: starts the MSI (with a progress window, no questions). The app should quit right after. */
    fun launchInstaller(msi: Path) {
        log.info("launching installer {}", msi)
        ProcessBuilder("msiexec", "/i", msi.toString(), "/passive", "/norestart").start()
    }
}
