package app.linkload.core.drive

import app.linkload.core.platform.AppDirs
import app.linkload.core.platform.Os
import app.linkload.core.storage.atomicWrite
import app.linkload.core.storage.storageJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.util.Base64
import kotlin.coroutines.coroutineContext

@Serializable
data class DriveToken(
    val refreshToken: String,
    val accessToken: String = "",
    /** Epoch millis. */
    val expiresAt: Long = 0,
    val email: String? = null,
)

class DriveException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** OAuth 2.0 for installed apps (loopback redirect + PKCE). Pure helpers, tested. */
object DriveOAuth {
    const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    /** Only files LinkLoad creates are visible to it — no access to the rest of your Drive. */
    const val SCOPE = "https://www.googleapis.com/auth/drive.file"

    private val rnd = SecureRandom()
    private fun b64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun newVerifier(): String = b64(ByteArray(48).also(rnd::nextBytes))
    fun newState(): String = b64(ByteArray(16).also(rnd::nextBytes))
    fun challenge(verifier: String): String = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)))

    private fun enc(s: String) = URLEncoder.encode(s, StandardCharsets.UTF_8)

    fun authUrl(clientId: String, redirectUri: String, verifier: String, state: String): String =
        AUTH_URL + "?" + listOf(
            "client_id" to clientId,
            "redirect_uri" to redirectUri,
            "response_type" to "code",
            "scope" to SCOPE,
            "code_challenge" to challenge(verifier),
            "code_challenge_method" to "S256",
            "access_type" to "offline",
            "prompt" to "consent",
            "state" to state,
        ).joinToString("&") { (k, v) -> "$k=${enc(v)}" }

    fun form(vararg pairs: Pair<String, String>) = pairs.joinToString("&") { (k, v) -> "$k=${enc(v)}" }

    /** Parses the query of the loopback request line "GET /?code=…&state=… HTTP/1.1". */
    fun parseCallback(requestLine: String): Map<String, String> {
        val target = requestLine.split(' ').getOrNull(1) ?: return emptyMap()
        val query = target.substringAfter('?', "")
        return query.split('&').filter { '=' in it }.associate {
            URLDecoder.decode(it.substringBefore('='), StandardCharsets.UTF_8) to URLDecoder.decode(it.substringAfter('='), StandardCharsets.UTF_8)
        }
    }

    /** Resumable uploads must send chunks in multiples of 256 KiB (except the last). */
    const val CHUNK = 8 * 256 * 1024 * 4 // 8 MiB
}

/**
 * Google Drive connection and uploads. Uses the user's own OAuth "Desktop app" client (Settings → Accounts),
 * scope `drive.file`. Tokens are stored in the app data folder (owner-only permissions on macOS/Linux).
 */
class GoogleDrive(
    private val clientId: () -> String,
    private val clientSecret: () -> String,
    private val tokenFile: Path = AppDirs.data.resolve("accounts").resolve("google_drive.json"),
) {
    private val log = LoggerFactory.getLogger(GoogleDrive::class.java)
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val tokenLock = Mutex()
    private val folderIds = mutableMapOf<String, String>()

    private val _token = MutableStateFlow(load())
    /** Null when not connected. */
    val token: StateFlow<DriveToken?> = _token.asStateFlow()
    val isConnected: Boolean get() = _token.value != null
    val isConfigured: Boolean get() = clientId().isNotBlank() && clientSecret().isNotBlank()

    // ------------------------------------------------------------------ connect

    /**
     * Opens Google's consent page in the browser ([openBrowser]) and waits for the redirect to a temporary
     * local port. Returns the account e-mail.
     */
    suspend fun connect(openBrowser: (String) -> Unit): String = withContext(Dispatchers.IO) {
        if (!isConfigured) throw DriveException("Add your Google OAuth client ID and secret first.")
        val verifier = DriveOAuth.newVerifier()
        val state = DriveOAuth.newState()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val redirect = "http://127.0.0.1:${server.localPort}"
            openBrowser(DriveOAuth.authUrl(clientId(), redirect, verifier, state))
            val params = withTimeout(5 * 60_000) { awaitCallback(server) }
            when {
                params["state"] != state -> throw DriveException("Sign-in was interrupted. Please try again.")
                params["error"] != null -> throw DriveException(
                    if (params["error"] == "access_denied") "Google Drive access wasn't granted." else "Google sign-in failed: ${params["error"]}",
                )
            }
            val code = params["code"] ?: throw DriveException("Google didn't return a sign-in code.")
            val tok = postToken(
                DriveOAuth.form(
                    "code" to code, "client_id" to clientId(), "client_secret" to clientSecret(),
                    "redirect_uri" to redirect, "grant_type" to "authorization_code", "code_verifier" to verifier,
                ),
            )
            val refresh = tok.str("refresh_token") ?: throw DriveException("Google didn't return a refresh token. Remove LinkLoad's access in your Google account and connect again.")
            var t = DriveToken(refresh, tok.str("access_token") ?: "", System.currentTimeMillis() + (tok.long("expires_in") ?: 3600) * 1000)
            _token.value = t
            val email = runCatching { fetchEmail() }.getOrNull()
            t = t.copy(email = email)
            _token.value = t
            save(t)
            email ?: "Google account"
        }
    }

    fun disconnect() {
        val t = _token.value
        _token.value = null
        folderIds.clear()
        Files.deleteIfExists(tokenFile)
        // best effort: revoke the token at Google too
        if (t != null) runCatching {
            http.sendAsync(
                HttpRequest.newBuilder(URI("https://oauth2.googleapis.com/revoke"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(DriveOAuth.form("token" to t.refreshToken))).build(),
                HttpResponse.BodyHandlers.discarding(),
            )
        }
    }

    private suspend fun awaitCallback(server: ServerSocket): Map<String, String> = runInterruptible(Dispatchers.IO) {
        // accept() can't be interrupted, so poll with a short timeout and check for cancellation in between
        server.soTimeout = 1000
        while (true) {
            val client = try {
                server.accept()
            } catch (_: java.net.SocketTimeoutException) {
                if (Thread.interrupted()) throw InterruptedException()
                continue
            }
            client.use { sock ->
                val reader = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                val requestLine = reader.readLine() ?: ""
                val params = DriveOAuth.parseCallback(requestLine)
                val ok = params.containsKey("code")
                val body = """<!doctype html><html><head><meta charset="utf-8"><title>LinkLoad</title>
                    <style>body{font-family:system-ui,sans-serif;display:grid;place-items:center;height:90vh;color:#222}</style></head>
                    <body><div><h2>${if (ok) "Google Drive is connected ✓" else "Sign-in didn't finish"}</h2>
                    <p>You can close this tab and go back to LinkLoad.</p></div></body></html>""".trimIndent()
                val bytes = body.toByteArray(StandardCharsets.UTF_8)
                sock.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    write(bytes); flush()
                }
                // ignore stray requests such as /favicon.ico
                if (params.containsKey("code") || params.containsKey("error")) return@runInterruptible params
            }
        }
        @Suppress("UNREACHABLE_CODE") emptyMap()
    }

    // ------------------------------------------------------------------ tokens

    private suspend fun accessToken(): String = tokenLock.withLock {
        val t = _token.value ?: throw DriveException("Google Drive isn't connected.")
        if (t.accessToken.isNotBlank() && System.currentTimeMillis() < t.expiresAt - 60_000) return t.accessToken
        val tok = postToken(
            DriveOAuth.form("refresh_token" to t.refreshToken, "client_id" to clientId(), "client_secret" to clientSecret(), "grant_type" to "refresh_token"),
        )
        val next = t.copy(
            accessToken = tok.str("access_token") ?: throw DriveException("Couldn't refresh the Google sign-in."),
            expiresAt = System.currentTimeMillis() + (tok.long("expires_in") ?: 3600) * 1000,
        )
        _token.value = next
        save(next)
        next.accessToken
    }

    private fun postToken(body: String): JsonObject {
        val resp = http.send(
            HttpRequest.newBuilder(URI(DriveOAuth.TOKEN_URL)).header("Content-Type", "application/x-www-form-urlencoded")
                .timeout(Duration.ofSeconds(30)).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        val obj = runCatching { json.parseToJsonElement(resp.body()).jsonObject }.getOrNull()
        if (resp.statusCode() !in 200..299 || obj == null) {
            val err = obj?.str("error")
            if (err == "invalid_grant") {
                // refresh token revoked or expired: force a reconnect
                _token.value = null; Files.deleteIfExists(tokenFile)
                throw DriveException("Google Drive access expired. Connect it again in Accounts.")
            }
            throw DriveException("Google sign-in failed (${err ?: resp.statusCode()}).")
        }
        return obj
    }

    private suspend fun fetchEmail(): String? {
        val r = api("GET", "https://www.googleapis.com/drive/v3/about?fields=user(emailAddress)")
        return (r["user"] as? JsonObject)?.str("emailAddress")
    }

    // ------------------------------------------------------------------ uploads

    /** Uploads [file] into the folder [folderName] (created on first use). [onProgress] gets 0..1. */
    suspend fun upload(file: Path, folderName: String, onProgress: (Float) -> Unit = {}): String = withContext(Dispatchers.IO) {
        val folderId = ensureFolder(folderName.ifBlank { "LinkLoad" })
        val size = Files.size(file)
        val mime = Files.probeContentType(file) ?: "application/octet-stream"
        val meta = buildJsonObject {
            put("name", file.fileName.toString())
            put("parents", buildJsonArray { add(JsonPrimitive(folderId)) })
        }.toString()

        val start = http.send(
            HttpRequest.newBuilder(URI("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id"))
                .header("Authorization", "Bearer ${accessToken()}")
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("X-Upload-Content-Type", mime)
                .header("X-Upload-Content-Length", size.toString())
                .POST(HttpRequest.BodyPublishers.ofString(meta)).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        if (start.statusCode() !in 200..299) throw DriveException(driveError("start the upload", start.statusCode(), start.body()))
        val session = start.headers().firstValue("Location").orElseThrow { DriveException("Google Drive didn't accept the upload.") }

        RandomAccessFile(file.toFile(), "r").use { raf ->
            var offset = 0L
            val buf = ByteArray(DriveOAuth.CHUNK)
            while (true) {
                coroutineContext.ensureActive()
                raf.seek(offset)
                val n = if (size == 0L) 0 else raf.read(buf, 0, minOf(buf.size.toLong(), size - offset).toInt())
                val end = offset + n - 1
                val range = if (size == 0L) "bytes */0" else "bytes $offset-$end/$size"
                val resp = http.send(
                    HttpRequest.newBuilder(URI(session)).header("Content-Range", range)
                        .timeout(Duration.ofMinutes(5))
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(buf, 0, maxOf(n, 0))).build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
                when (resp.statusCode()) {
                    200, 201 -> {
                        onProgress(1f)
                        return@withContext runCatching { json.parseToJsonElement(resp.body()).jsonObject.str("id") }.getOrNull() ?: ""
                    }
                    308 -> {
                        // "Range: bytes=0-N" tells how much Google has stored
                        offset = resp.headers().firstValue("Range").map { it.substringAfterLast('-').toLong() + 1 }.orElse(offset + n)
                        onProgress((offset.toDouble() / size).toFloat())
                    }
                    else -> throw DriveException(driveError("upload ${file.fileName}", resp.statusCode(), resp.body()))
                }
            }
        }
        @Suppress("UNREACHABLE_CODE") ""
    }

    private suspend fun ensureFolder(name: String): String {
        folderIds[name]?.let { return it }
        val q = "name = '${name.replace("\\", "\\\\").replace("'", "\\'")}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false"
        val found = api("GET", "https://www.googleapis.com/drive/v3/files?fields=files(id)&q=" + URLEncoder.encode(q, StandardCharsets.UTF_8))
        val id = ((found["files"] as? JsonArray)?.firstOrNull() as? JsonObject)?.str("id")
            ?: api(
                "POST", "https://www.googleapis.com/drive/v3/files?fields=id",
                buildJsonObject { put("name", name); put("mimeType", "application/vnd.google-apps.folder") }.toString(),
            ).str("id")
            ?: throw DriveException("Couldn't create the \"$name\" folder in Google Drive.")
        folderIds[name] = id
        return id
    }

    private suspend fun api(method: String, url: String, body: String? = null): JsonObject {
        val b = HttpRequest.newBuilder(URI(url)).header("Authorization", "Bearer ${accessToken()}").timeout(Duration.ofSeconds(30))
        if (body != null) b.header("Content-Type", "application/json; charset=UTF-8")
        val req = b.method(method, if (body != null) HttpRequest.BodyPublishers.ofString(body) else HttpRequest.BodyPublishers.noBody()).build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() !in 200..299) throw DriveException(driveError("reach Google Drive", resp.statusCode(), resp.body()))
        return json.parseToJsonElement(resp.body()).jsonObject
    }

    private fun driveError(what: String, code: Int, body: String): String {
        log.warn("drive error {} {}: {}", what, code, body.take(500))
        return when (code) {
            401 -> "Google Drive sign-in expired. Reconnect it in Accounts."
            403 -> if ("storageQuotaExceeded" in body) "Your Google Drive is full." else "Google Drive refused the request (403)."
            else -> "Couldn't $what (HTTP $code)."
        }
    }

    // ------------------------------------------------------------------ storage

    private fun load(): DriveToken? = runCatching {
        if (Files.exists(tokenFile)) storageJson.decodeFromString<DriveToken>(Files.readString(tokenFile)) else null
    }.getOrNull()

    private fun save(t: DriveToken) {
        Files.createDirectories(tokenFile.parent)
        atomicWrite(tokenFile, storageJson.encodeToString(t))
        if (!Os.isWindows) runCatching { Files.setPosixFilePermissions(tokenFile, PosixFilePermissions.fromString("rw-------")) }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
}
