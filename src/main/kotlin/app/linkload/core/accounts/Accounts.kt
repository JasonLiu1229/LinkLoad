package app.linkload.core.accounts

import app.linkload.core.model.ErrorKind
import app.linkload.core.model.Platform
import app.linkload.core.platform.AppDirs
import app.linkload.core.platform.Os
import app.linkload.core.process.ProcessRunner
import app.linkload.core.storage.atomicWrite
import app.linkload.core.storage.storageJson
import app.linkload.core.tools.ToolManager
import app.linkload.core.ytdlp.ErrorMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/** Browsers yt-dlp can read a signed-in session from. Firefox is the reliable one on Windows. */
val SIGN_IN_BROWSERS = listOf("firefox", "chrome", "edge", "brave", "opera", "vivaldi", "chromium", "safari")

/** What each site needs for sign-in: which cookie domains to keep and which cookie proves you're signed in. */
data class SiteAuth(val domains: List<String>, val authCookies: Set<String>, val loginUrl: String)

val SITE_AUTH: Map<Platform, SiteAuth> = mapOf(
    Platform.INSTAGRAM to SiteAuth(listOf("instagram.com"), setOf("sessionid"), "https://www.instagram.com/accounts/login/"),
    Platform.TIKTOK to SiteAuth(listOf("tiktok.com"), setOf("sessionid", "sessionid_ss", "sid_tt"), "https://www.tiktok.com/login"),
    Platform.X to SiteAuth(listOf("x.com", "twitter.com"), setOf("auth_token"), "https://x.com/login"),
    Platform.YOUTUBE to SiteAuth(listOf("youtube.com", "google.com"), setOf("SAPISID", "__Secure-3PAPISID", "LOGIN_INFO"), "https://accounts.google.com/ServiceLogin?service=youtube"),
    Platform.TWITCH to SiteAuth(listOf("twitch.tv"), setOf("auth-token"), "https://www.twitch.tv/login"),
)

/**
 * Netscape cookies.txt helpers. Pure and tested.
 * Lines: domain, includeSubdomains, path, secure, expiry, name, value (tab-separated).
 * "#HttpOnly_" prefixed lines are real cookies, other "#" lines are comments.
 */
object CookieJar {
    data class Cookie(val domain: String, val name: String, val expires: Long, val line: String)

    fun parse(text: String): List<Cookie> = text.lineSequence().mapNotNull { raw ->
        val line = raw.trimEnd('\r')
        val body = when {
            line.startsWith("#HttpOnly_") -> line.removePrefix("#HttpOnly_")
            line.startsWith("#") || line.isBlank() -> return@mapNotNull null
            else -> line
        }
        val f = body.split('\t')
        if (f.size < 7) return@mapNotNull null
        Cookie(f[0].trimStart('.').lowercase(), f[5], f[4].toLongOrNull() ?: 0L, line)
    }.toList()

    private fun matches(domain: String, site: String) = domain == site || domain.endsWith(".$site")

    /** Keeps only the cookies belonging to [auth]'s domains, so nothing else from the browser is stored. */
    fun filter(text: String, auth: SiteAuth): String = buildString {
        appendLine("# Netscape HTTP Cookie File")
        appendLine("# Saved by LinkLoad; only this site's cookies are kept.")
        parse(text).filter { c -> auth.domains.any { matches(c.domain, it) } }.forEach { appendLine(it.line) }
    }

    fun isSignedIn(text: String, auth: SiteAuth): Boolean =
        parse(text).any { c -> c.name in auth.authCookies && c.domain.let { d -> auth.domains.any { matches(d, it) } } }

    /** Expiry (epoch seconds) of the sign-in cookie, or null for session cookies / unknown. */
    fun authExpiry(text: String, auth: SiteAuth): Long? =
        parse(text).filter { it.name in auth.authCookies && it.expires > 0 }.maxOfOrNull { it.expires }
}

@Serializable
data class AccountInfo(
    val platform: Platform,
    /** "firefox", "chrome"… or "file" for an imported cookies.txt. */
    val source: String,
    val connectedAt: Long,
    /** Epoch seconds when the sign-in expires, if known. */
    val expiresAt: Long? = null,
)

class ConnectException(val kind: ErrorKind, message: String) : Exception(message)

/**
 * Connected sign-ins. Each site gets its own private cookies file (only that site's cookies), which yt-dlp
 * and gallery-dl receive via `--cookies`. Passwords are never seen or stored.
 */
class AccountStore(
    private val tools: ToolManager,
    private val dir: Path = AppDirs.data.resolve("accounts"),
) {
    private val log = LoggerFactory.getLogger(AccountStore::class.java)
    private val indexFile get() = dir.resolve("accounts.json")

    private val _accounts = MutableStateFlow(load())
    val accounts: StateFlow<Map<Platform, AccountInfo>> = _accounts.asStateFlow()

    fun isConnected(platform: Platform) = platform in _accounts.value && Files.exists(cookieFilePath(platform))

    /** Path to pass as `--cookies`, or null when the site isn't connected. */
    fun cookieFile(platform: Platform): Path? = cookieFilePath(platform).takeIf { isConnected(platform) }

    private fun cookieFilePath(platform: Platform) = dir.resolve("${platform.name.lowercase()}.cookies.txt")

    /** Reads the site's session from [browser] (the user must be signed in there). */
    suspend fun connectFromBrowser(platform: Platform, browser: String): AccountInfo = withContext(Dispatchers.IO) {
        require(browser in SIGN_IN_BROWSERS) { "Unknown browser $browser" }
        val auth = SITE_AUTH.getValue(platform)
        val ytDlp = tools.paths?.ytDlp ?: throw ConnectException(ErrorKind.TOOLS_MISSING, "The download engine isn't ready yet.")
        Files.createDirectories(dir)
        val dump = Files.createTempFile(AppDirs.temp, "cookies-", ".txt")
        try {
            // yt-dlp loads the browser's cookies and writes its cookie jar to --cookies on exit. The URL points at a
            // closed local port so it fails instantly without contacting any site.
            val r = ProcessRunner.run(
                listOf(ytDlp, "--ignore-config", "--no-warnings", "--cookies-from-browser", browser, "--cookies", dump.toString(),
                    "--skip-download", "--", "http://127.0.0.1:9/"),
                timeoutMs = 60_000,
            )
            val text = runCatching { Files.readString(dump) }.getOrDefault("")
            if (CookieJar.parse(text).isEmpty()) {
                val err = ErrorMapper.fromYtDlp(r.stderr.lines().filter { it.startsWith("ERROR:") }.map { it.removePrefix("ERROR:").trim() }, r.stderr.lines())
                val msg = if (err.kind == ErrorKind.COOKIES) cookieReadHint(browser)
                else "Couldn't read sign-in data from ${browser.replaceFirstChar(Char::uppercase)}. ${cookieReadHint(browser)}"
                throw ConnectException(ErrorKind.COOKIES, msg)
            }
            save(platform, text, browser)
        } finally {
            // the dump holds every cookie from the browser: never keep it
            Files.deleteIfExists(dump)
        }
    }

    /** Imports a cookies.txt exported with a browser extension. */
    suspend fun importCookiesFile(platform: Platform, file: Path): AccountInfo = withContext(Dispatchers.IO) {
        val text = runCatching { Files.readString(file) }.getOrElse { throw ConnectException(ErrorKind.DISK, "Couldn't read that file.") }
        if (CookieJar.parse(text).isEmpty()) throw ConnectException(ErrorKind.COOKIES, "That doesn't look like a cookies.txt file.")
        save(platform, text, "file")
    }

    fun disconnect(platform: Platform) {
        Files.deleteIfExists(cookieFilePath(platform))
        _accounts.update { it - platform }
        persist()
    }

    private fun save(platform: Platform, fullText: String, source: String): AccountInfo {
        val auth = SITE_AUTH.getValue(platform)
        if (!CookieJar.isSignedIn(fullText, auth)) {
            throw ConnectException(
                ErrorKind.NEEDS_ACCOUNT,
                "You don't seem to be signed in to ${platform.displayName} there. Sign in on the website first, then try again.",
            )
        }
        val target = cookieFilePath(platform)
        atomicWrite(target, CookieJar.filter(fullText, auth))
        restrictPermissions(target)
        val info = AccountInfo(platform, source, System.currentTimeMillis(), CookieJar.authExpiry(fullText, auth))
        _accounts.update { it + (platform to info) }
        persist()
        log.info("connected {} via {}", platform, source)
        return info
    }

    private fun cookieReadHint(browser: String) =
        if (Os.isWindows && browser != "firefox") {
            "Chrome-based browsers on Windows lock and encrypt sign-in data. Close the browser completely and retry, use Firefox, or import a cookies.txt file."
        } else "Close the browser completely and try again, or import a cookies.txt file."

    private fun restrictPermissions(p: Path) {
        if (!Os.isWindows) runCatching { Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-------")) }
    }

    private fun load(): Map<Platform, AccountInfo> = try {
        if (Files.exists(indexFile)) storageJson.decodeFromString<List<AccountInfo>>(Files.readString(indexFile)).associateBy { it.platform }
        else emptyMap()
    } catch (e: Exception) {
        log.warn("accounts index unreadable", e); emptyMap()
    }

    private fun persist() {
        runCatching { atomicWrite(indexFile, storageJson.encodeToString(_accounts.value.values.toList())) }
            .onFailure { log.error("couldn't save accounts", it) }
    }
}
