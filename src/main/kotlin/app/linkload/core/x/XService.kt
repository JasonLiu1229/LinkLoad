package app.linkload.core.x

import app.linkload.core.model.DetectedLink
import app.linkload.core.model.ErrorKind
import app.linkload.core.model.UserError
import app.linkload.core.model.XMedia
import app.linkload.core.model.XPost
import app.linkload.core.util.FileNames
import app.linkload.core.ytdlp.UserFacingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * X/Twitter metadata via the public FxTwitter API (fallback: vxTwitter), plus original-quality image downloads.
 */
class XService {
    private val log = LoggerFactory.getLogger(XService::class.java)
    private val http = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(15))
        .build()

    private val userAgent = "LinkLoad/1.0 (desktop media downloader; +https://github.com/JasonLiu1229/LinkLoad)"
    private val imageCache = ConcurrentHashMap<String, ByteArray>()

    suspend fun fetchPost(link: DetectedLink): XPost = withContext(Dispatchers.IO) {
        val user = link.owner ?: "i"
        val attempts: List<Pair<String, (String) -> XPost>> = listOf(
            "https://api.fxtwitter.com/2/status/${link.id}" to XPostParser::parseFx,
            "https://api.fxtwitter.com/$user/status/${link.id}" to XPostParser::parseFx,
            "https://api.vxtwitter.com/$user/status/${link.id}" to XPostParser::parseVx,
        )
        var notFound = false
        var lastError: Exception? = null
        for ((url, parse) in attempts) {
            try {
                val (code, body) = getText(url)
                when {
                    code == 404 -> { notFound = true; continue }
                    code !in 200..299 -> throw IOException("HTTP $code")
                }
                return@withContext parse(body)
            } catch (e: XPostParser.NotFound) {
                notFound = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("X lookup failed at {}: {}", url, e.message)
                lastError = e
            }
        }
        if (notFound && lastError == null) {
            throw UserFacingException(UserError(ErrorKind.PRIVATE_OR_REMOVED, "This post is private or was deleted."))
        }
        val kind = if (lastError is IOException && lastError.message?.contains("429") == true) ErrorKind.RATE_LIMITED else ErrorKind.NETWORK
        throw UserFacingException(
            UserError(kind, if (kind == ErrorKind.RATE_LIMITED) "X is slowing us down. Try again in a minute." else "Couldn't load this post. The X preview service may be down.", lastError?.message),
        )
    }

    /** GET with retry + backoff on 429/5xx. */
    private suspend fun getText(url: String): Pair<Int, String> {
        var delayMs = 800L
        repeat(3) { attempt ->
            val req = HttpRequest.newBuilder(URI(url)).header("User-Agent", userAgent).timeout(Duration.ofSeconds(20)).GET().build()
            val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
            val code = resp.statusCode()
            if ((code == 429 || code >= 500) && attempt < 2) {
                delay(delayMs); delayMs *= 3
            } else return code to resp.body()
        }
        error("unreachable")
    }

    /** Raw bytes of an image (cached in memory for previews and the post card). */
    suspend fun fetchImage(url: String): ByteArray = withContext(Dispatchers.IO) {
        imageCache[url]?.let { return@withContext it }
        val req = HttpRequest.newBuilder(URI(url)).header("User-Agent", userAgent).timeout(Duration.ofSeconds(30)).GET().build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray())
        if (resp.statusCode() !in 200..299) throw IOException("HTTP ${resp.statusCode()} for image")
        resp.body().also { if (it.size < 8_000_000) imageCache[url] = it }
    }

    /**
     * Downloads [photos] at original resolution into [dir] as `{handle}_{id}_{n}.{ext}`.
     * @param onProgress (filesDone, totalFiles, fraction of all bytes or null)
     */
    suspend fun downloadPhotos(
        post: XPost,
        photos: List<XMedia>,
        dir: Path,
        onProgress: (Int, Int, Float?) -> Unit,
    ): List<Path> = withContext(Dispatchers.IO) {
        Files.createDirectories(dir)
        val results = mutableListOf<Path>()
        val allIndexes = post.photos
        photos.forEachIndexed { i, photo ->
            coroutineContext.ensureActive()
            val url = XPostParser.originalPhotoUrl(photo.url)
            val ext = XPostParser.photoExtension(url)
            val n = allIndexes.indexOf(photo).takeIf { it >= 0 }?.plus(1) ?: (i + 1)
            val base = FileNames.sanitize("${post.authorHandle}_${post.id}_$n")
            val target = FileNames.unique(dir, base, ext)
            val tmp = target.resolveSibling(target.fileName.toString() + ".part")
            try {
                val req = HttpRequest.newBuilder(URI(url)).header("User-Agent", userAgent).timeout(Duration.ofMinutes(2)).GET().build()
                val resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream())
                if (resp.statusCode() !in 200..299) {
                    resp.body().close()
                    throw IOException("HTTP ${resp.statusCode()} for image ${i + 1}")
                }
                val total = resp.headers().firstValueAsLong("content-length").orElse(-1)
                resp.body().use { input ->
                    Files.newOutputStream(tmp).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val r = input.read(buf); if (r < 0) break
                            out.write(buf, 0, r); done += r
                            val within = if (total > 0) done.toFloat() / total else 0f
                            onProgress(i, photos.size, (i + within) / photos.size)
                        }
                    }
                }
                Files.move(tmp, target)
                results.add(target)
            } catch (e: Throwable) {
                Files.deleteIfExists(tmp)
                throw e
            }
            onProgress(i + 1, photos.size, (i + 1).toFloat() / photos.size)
        }
        results
    }
}
