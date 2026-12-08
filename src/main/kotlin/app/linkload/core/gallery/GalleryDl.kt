package app.linkload.core.gallery

import app.linkload.core.model.DetectedLink
import app.linkload.core.model.ErrorKind
import app.linkload.core.model.UserError
import app.linkload.core.process.ProcessRunner
import app.linkload.core.process.ProcessTimeoutException
import app.linkload.core.ytdlp.ErrorMapper
import app.linkload.core.ytdlp.UserFacingException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

enum class GalleryItemType { PHOTO, VIDEO, AUDIO }

data class GalleryItem(
    /** 1-based position, as gallery-dl's `--range` counts files. */
    val index: Int,
    val url: String,
    val type: GalleryItemType,
    val extension: String,
    val width: Int?,
    val height: Int?,
    /** Preview image for videos, when the site provides one. */
    val thumbnail: String?,
)

data class GalleryInfo(
    val author: String?,
    val caption: String?,
    val items: List<GalleryItem>,
) {
    val photos get() = items.filter { it.type == GalleryItemType.PHOTO }
    val videos get() = items.filter { it.type == GalleryItemType.VIDEO }
    val title: String
        get() = listOfNotNull(author?.let { "@$it" }, caption?.lineSequence()?.firstOrNull()?.take(70)?.takeIf { it.isNotBlank() })
            .joinToString(" · ").ifBlank { "Post" }
}

/** gallery-dl arguments. Pure. */
object GalleryDlCommands {
    fun listArgs(galleryDl: String, url: String, cookiesFile: String?): List<String> = buildList {
        add(galleryDl); add("--config-ignore")
        cookiesFile?.let { add("--cookies"); add(it) }
        add("--dump-json")
        add("--"); add(url)
    }

    /** @param indices 1-based files to fetch, or null for all. */
    fun downloadArgs(galleryDl: String, url: String, dir: String, cookiesFile: String?, indices: List<Int>?): List<String> = buildList {
        add(galleryDl); add("--config-ignore")
        cookiesFile?.let { add("--cookies"); add(it) }
        add("--directory"); add(dir)
        indices?.takeIf { it.isNotEmpty() }?.let { add("--range"); add(compactRange(it)) }
        add("--"); add(url)
    }

    /** [1,2,3,5,7,8] → "1-3,5,7-8". */
    fun compactRange(indices: List<Int>): String {
        val sorted = indices.filter { it > 0 }.distinct().sorted()
        val parts = mutableListOf<String>()
        var i = 0
        while (i < sorted.size) {
            var j = i
            while (j + 1 < sorted.size && sorted[j + 1] == sorted[j] + 1) j++
            parts += if (j == i) "${sorted[i]}" else "${sorted[i]}-${sorted[j]}"
            i = j + 1
        }
        return parts.joinToString(",")
    }
}

/** Parses `gallery-dl --dump-json` output: a JSON list of messages, `[3, url, metadata]` per file. Pure. */
object GalleryJsonParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val VIDEO_EXT = setOf("mp4", "mov", "webm", "m4v", "mkv")
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav")
    private const val MSG_URL = 3

    fun parse(text: String): GalleryInfo {
        val root = json.parseToJsonElement(text.trim().ifEmpty { "[]" }) as? JsonArray ?: JsonArray(emptyList())
        var author: String? = null
        var caption: String? = null
        val items = mutableListOf<GalleryItem>()
        for (msg in root) {
            val arr = msg as? JsonArray ?: continue
            val type = (arr.getOrNull(0) as? JsonPrimitive)?.longOrNull?.toInt() ?: continue
            if (type != MSG_URL) continue
            val url = (arr.getOrNull(1) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
            val meta = arr.getOrNull(2) as? JsonObject ?: JsonObject(emptyMap())
            val ext = (meta.str("extension") ?: url.substringBefore('?').substringAfterLast('.', "")).lowercase()
            val kind = when {
                ext in VIDEO_EXT -> GalleryItemType.VIDEO
                ext in AUDIO_EXT -> GalleryItemType.AUDIO
                else -> GalleryItemType.PHOTO
            }
            author = author ?: meta.str("username") ?: meta.obj("author")?.str("uniqueId") ?: meta.obj("author")?.str("nickname")
                ?: meta.obj("user")?.str("name") ?: meta.str("author")
            caption = caption ?: meta.str("description") ?: meta.str("desc") ?: meta.str("content") ?: meta.str("title")
            items += GalleryItem(
                index = items.size + 1,
                url = url,
                type = kind,
                extension = ext.ifBlank { "jpg" },
                width = meta.int("width"),
                height = meta.int("height"),
                thumbnail = if (kind == GalleryItemType.VIDEO) meta.str("display_url") ?: meta.str("thumbnail") else null,
            )
        }
        return GalleryInfo(author, caption, items)
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content?.takeIf { it.isNotBlank() }
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull?.toInt()
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
}

/** Line parser for a gallery-dl download run. Pure. */
object GalleryOutputParser {
    sealed interface Event {
        /** A file was saved (or already existed). */
        data class File(val path: String) : Event
        data class Error(val message: String) : Event
    }

    private val ERROR = Regex("^\\[[^]]+]\\[error] (.+)$")

    fun parse(line: String, stderr: Boolean): Event? {
        val t = line.trim()
        if (t.isEmpty()) return null
        ERROR.find(t)?.let { return Event.Error(it.groupValues[1]) }
        if (stderr) return null
        // gallery-dl prints the path of each file; files that already exist are prefixed with "# "
        val path = t.removePrefix("# ")
        return if (path.contains('/') || path.contains('\\')) Event.File(path) else null
    }

    fun mapError(messages: List<String>, log: List<String>): UserError {
        val lower = messages.joinToString("\n").lowercase()
        return when {
            "login" in lower || "401" in lower || "authenticat" in lower || "cookies" in lower ->
                UserError(ErrorKind.NEEDS_ACCOUNT, ErrorMapper.messageFor(ErrorKind.NEEDS_ACCOUNT), log.takeLast(200).joinToString("\n"))
            "404" in lower || "not found" in lower || "unavailable" in lower ->
                UserError(ErrorKind.PRIVATE_OR_REMOVED, "This post is private or was removed.", log.takeLast(200).joinToString("\n"))
            "429" in lower || "rate limit" in lower ->
                UserError(ErrorKind.RATE_LIMITED, ErrorMapper.messageFor(ErrorKind.RATE_LIMITED), log.takeLast(200).joinToString("\n"))
            else -> ErrorMapper.fromYtDlp(messages, log)
        }
    }
}

/** Lists a post's photos/videos with gallery-dl (no download). */
class GalleryDlClient(
    private val galleryDlPath: () -> String?,
    private val cookiesFor: (DetectedLink) -> String?,
) {
    val isAvailable: Boolean get() = galleryDlPath() != null

    suspend fun list(link: DetectedLink, url: String = link.canonicalUrl): GalleryInfo {
        val gdl = galleryDlPath() ?: throw UserFacingException(
            UserError(ErrorKind.TOOLS_MISSING, "The photo downloader (gallery-dl) isn't installed yet."),
        )
        val r = try {
            ProcessRunner.run(GalleryDlCommands.listArgs(gdl, url, cookiesFor(link)), timeoutMs = 90_000)
        } catch (e: ProcessTimeoutException) {
            throw UserFacingException(UserError(ErrorKind.NETWORK, "The site took too long to answer. Try again.", e.message))
        }
        val info = runCatching { GalleryJsonParser.parse(r.stdout) }.getOrNull()
        if (info == null || info.items.isEmpty()) {
            val errors = r.stderr.lines().mapNotNull { (GalleryOutputParser.parse(it, true) as? GalleryOutputParser.Event.Error)?.message }
            throw UserFacingException(
                if (errors.isEmpty()) UserError(ErrorKind.NO_VIDEO, "Couldn't find any photos or videos in this post.", r.stderr)
                else GalleryOutputParser.mapError(errors, r.stderr.lines()),
            )
        }
        return info
    }
}
