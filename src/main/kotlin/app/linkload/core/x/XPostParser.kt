package app.linkload.core.x

import app.linkload.core.model.XMedia
import app.linkload.core.model.XMediaType
import app.linkload.core.model.XPost
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Parses FxTwitter (v2 `status` / v1 `tweet`) and vxTwitter JSON into [XPost]. Pure.
 */
object XPostParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    class NotFound(message: String) : Exception(message)

    fun parseFx(text: String): XPost {
        val root = json.parseToJsonElement(text).jsonObject
        val code = root.long("code")
        val status = (root["status"] as? JsonObject) ?: (root["tweet"] as? JsonObject)
        if (status == null || status.str("type") == "tombstone" || (code != null && code >= 400)) {
            throw NotFound(root.str("message") ?: status?.str("message") ?: "Post not found")
        }
        return parseFxPost(status)
    }

    private fun parseFxPost(o: JsonObject): XPost {
        val author = o.obj("author") ?: JsonObject(emptyMap())
        val verification = author.obj("verification")
        val mediaObj = o.obj("media")
        val media = buildList {
            mediaObj?.arr("photos")?.forEach { e ->
                val m = e as? JsonObject ?: return@forEach
                val type = if (m.str("type") == "gif") XMediaType.GIF else XMediaType.PHOTO
                val url = m.str("url") ?: return@forEach
                add(XMedia(type, url, m.str("thumbnail_url") ?: url, m.int("width"), m.int("height")))
            }
            mediaObj?.arr("videos")?.forEach { e ->
                val m = e as? JsonObject ?: return@forEach
                val type = if (m.str("type") == "gif") XMediaType.GIF else XMediaType.VIDEO
                val url = m.str("url") ?: return@forEach
                add(XMedia(type, url, m.str("thumbnail_url"), m.int("width"), m.int("height")))
            }
        }
        val created = o.long("created_timestamp") ?: o.str("created_at")?.let(::parseTwitterDate)
        val quote = (o["quote"] as? JsonObject)?.takeIf { it.str("type") != "tombstone" && it.str("id") != null }
            ?.let { runCatching { parseFxPost(it) }.getOrNull() }
        val handle = author.str("screen_name") ?: ""
        val id = o.str("id") ?: ""
        return XPost(
            id = id,
            url = o.str("url") ?: "https://x.com/$handle/status/$id",
            text = (o.obj("raw_text")?.str("text") ?: o.str("text") ?: "").let(::unescapeHtml),
            authorName = author.str("name") ?: handle,
            authorHandle = handle,
            avatarUrl = author.str("avatar_url")?.let(::largeAvatar),
            verified = verification?.bool("verified") ?: author.bool("verified") ?: false,
            createdAtEpoch = created,
            likes = o.long("likes"),
            reposts = o.long("reposts") ?: o.long("retweets"),
            replies = o.long("replies"),
            views = o.long("views"),
            media = media,
            quote = quote,
        )
    }

    fun parseVx(text: String): XPost {
        val o = json.parseToJsonElement(text).jsonObject
        val id = o.str("tweetID") ?: throw NotFound("Post not found")
        val handle = o.str("user_screen_name") ?: ""
        val media = o.arr("media_extended")?.mapNotNull { e ->
            val m = e as? JsonObject ?: return@mapNotNull null
            val type = when (m.str("type")) {
                "video" -> XMediaType.VIDEO
                "gif" -> XMediaType.GIF
                else -> XMediaType.PHOTO
            }
            val url = m.str("url") ?: return@mapNotNull null
            val size = m.obj("size")
            XMedia(type, url, m.str("thumbnail_url"), size?.int("width"), size?.int("height"))
        }.orEmpty()
        return XPost(
            id = id,
            url = o.str("tweetURL") ?: "https://x.com/$handle/status/$id",
            text = unescapeHtml(o.str("text") ?: ""),
            authorName = o.str("user_name") ?: handle,
            authorHandle = handle,
            avatarUrl = o.str("user_profile_image_url")?.let(::largeAvatar),
            verified = false,
            createdAtEpoch = o.long("date_epoch"),
            likes = o.long("likes"),
            reposts = o.long("retweets"),
            replies = o.long("replies"),
            views = null,
            media = media,
            quote = (o["qrt"] as? JsonObject)?.let { q -> runCatching { parseVx(q.toString()) }.getOrNull() },
        )
    }

    /** pbs.twimg.com photo URL at original resolution. */
    fun originalPhotoUrl(url: String): String {
        if (!url.contains("pbs.twimg.com/media/")) return url
        val base = url.substringBefore('?')
        val query = url.substringAfter('?', "")
        val params = query.split('&').filter { it.isNotEmpty() && !it.startsWith("name=") }
        val hasFormat = params.any { it.startsWith("format=") }
        val ext = base.substringAfterLast('.', "").takeIf { '/' !in it && it.length in 3..4 }
        return if (hasFormat || ext == null) {
            base + "?" + (params + "name=orig").joinToString("&")
        } else {
            "${base.substringBeforeLast('.')}?format=$ext&name=orig"
        }
    }

    /** File extension for a pbs.twimg.com URL (format= param or path suffix). */
    fun photoExtension(url: String): String {
        val fmt = Regex("[?&]format=([a-zA-Z]+)").find(url)?.groupValues?.get(1)
        val ext = fmt ?: url.substringBefore('?').substringAfterLast('.', "jpg")
        return when (ext.lowercase()) {
            "jpeg", "jpg" -> "jpg"
            "png" -> "png"
            "webp" -> "webp"
            "gif" -> "gif"
            else -> "jpg"
        }
    }

    private fun largeAvatar(url: String): String =
        url.replace(Regex("_(normal|bigger|mini|200x200)\\.(jpg|jpeg|png|webp)$"), "_400x400.$2")

    private val TWITTER_DATE = DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss Z yyyy", Locale.US)

    private fun parseTwitterDate(s: String): Long? =
        runCatching { ZonedDateTime.parse(s, TWITTER_DATE).toEpochSecond() }.getOrNull()
            ?: runCatching { ZonedDateTime.parse(s).toEpochSecond() }.getOrNull()

    private fun unescapeHtml(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'")

    private fun JsonObject.prim(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.str(key: String): String? = prim(key)?.takeIf { it.isString }?.content
    private fun JsonObject.long(key: String): Long? = prim(key)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() ?: it.content.toLongOrNull() }
    private fun JsonObject.int(key: String): Int? = long(key)?.toInt()
    private fun JsonObject.bool(key: String): Boolean? = prim(key)?.booleanOrNull
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
}
