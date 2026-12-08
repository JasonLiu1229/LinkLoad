package app.linkload.core.preview

import app.linkload.core.platform.AppDirs
import app.linkload.core.process.ProcessRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.Locale

/** Small in-memory cache for preview images (storyboard sheets, thumbnails). */
object PreviewImages {
    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(15)).build()
    private const val MAX_BYTES = 48L * 1024 * 1024

    private val cache = object : LinkedHashMap<String, ByteArray>(64, 0.75f, true) {
        var bytes = 0L
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>): Boolean {
            if (bytes > MAX_BYTES) {
                bytes -= eldest.value.size
                return true
            }
            return false
        }
    }

    suspend fun fetch(url: String): ByteArray = withContext(Dispatchers.IO) {
        synchronized(cache) { cache[url] }?.let { return@withContext it }
        val req = HttpRequest.newBuilder(URI(url)).header("User-Agent", "LinkLoad/1.0").timeout(Duration.ofSeconds(20)).GET().build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray())
        if (resp.statusCode() !in 200..299) throw IOException("HTTP ${resp.statusCode()}")
        val body = resp.body()
        synchronized(cache) {
            cache[url] = body
            cache.bytes += body.size
        }
        body
    }
}

/**
 * Grabs single frames from a stream with ffmpeg (used where no storyboard exists, e.g. Twitch VODs/clips).
 * Seeks before opening the input so only a few seconds of the lowest-quality stream are fetched per frame.
 */
object FrameGrabber {
    private val log = LoggerFactory.getLogger(FrameGrabber::class.java)

    /** Returns JPEG bytes per requested time; frames that fail are left out. */
    suspend fun grab(ffmpeg: String, streamUrl: String, times: List<Double>, width: Int = 240, parallel: Int = 3): Map<Double, ByteArray> =
        coroutineScope {
            val permits = Semaphore(parallel)
            times.map { t ->
                async(Dispatchers.IO) {
                    permits.withPermit { t to grabOne(ffmpeg, streamUrl, t, width) }
                }
            }.awaitAll().mapNotNull { (t, bytes) -> bytes?.let { t to it } }.toMap()
        }

    private suspend fun grabOne(ffmpeg: String, url: String, t: Double, width: Int): ByteArray? {
        val out = Files.createTempFile(AppDirs.temp, "frame-", ".jpg")
        return try {
            val r = ProcessRunner.run(
                listOf(
                    ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y",
                    "-ss", String.format(Locale.US, "%.2f", t),
                    "-i", url,
                    "-frames:v", "1", "-vf", "scale=$width:-2", "-q:v", "6",
                    out.toString(),
                ),
                timeoutMs = 25_000,
            )
            if (r.exitCode == 0 && Files.size(out) > 0) Files.readAllBytes(out) else {
                log.debug("frame grab failed at {}: {}", t, r.stderr.take(200)); null
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            log.debug("frame grab error at {}: {}", t, e.message); null
        } finally {
            Files.deleteIfExists(out)
        }
    }
}
