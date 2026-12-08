package app.linkload.core.ytdlp

import app.linkload.core.model.MediaInfo
import app.linkload.core.model.PlaylistEntry
import app.linkload.core.model.PlaylistInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** Parses `yt-dlp -J` output into [MediaInfo]. Pure. Tolerates missing fields. */
object MediaInfoParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String): MediaInfo {
        val root = json.parseToJsonElement(text).jsonObject
        val type = root.str("_type")
        return if (type == "playlist" && root["entries"] is JsonArray) parsePlaylist(root) else parseSingle(root)
    }

    private fun parseSingle(o: JsonObject): MediaInfo {
        val formats = (o["formats"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val heights = formats.mapNotNull { f ->
            val vcodec = f.str("vcodec")
            val h = f.long("height")?.toInt()
            // storyboards (mhtml) and audio-only formats have no usable video
            if (h != null && h > 0 && vcodec != "none" && f.str("ext") != "mhtml") h else null
        }.distinct().sortedDescending()
        val hasVideo = heights.isNotEmpty() || (formats.isEmpty() && (o.long("height") ?: 0) > 0)
        val hasAudio = formats.isEmpty() || formats.any { f ->
            val a = f.str("acodec"); a != null && a != "none"
        }
        val liveStatus = o.str("live_status")
        return MediaInfo(
            id = o.str("id") ?: "",
            title = o.str("title") ?: o.str("fulltitle") ?: "Untitled",
            uploader = o.str("uploader") ?: o.str("channel") ?: o.str("creator") ?: o.str("uploader_id"),
            durationSeconds = o.double("duration")?.toLong(),
            thumbnail = bestThumbnail(o),
            viewCount = o.long("view_count"),
            likeCount = o.long("like_count"),
            availableHeights = heights.ifEmpty { listOfNotNull(o.long("height")?.toInt()?.takeIf { it > 0 }) },
            hasVideo = hasVideo,
            hasAudio = hasAudio,
            isLive = o.bool("is_live") == true || liveStatus == "is_live",
            webpageUrl = o.str("webpage_url"),
        )
    }

    private fun parsePlaylist(o: JsonObject): MediaInfo {
        val entries = (o["entries"] as JsonArray).mapIndexedNotNull { i, e ->
            val eo = e as? JsonObject ?: return@mapIndexedNotNull null
            PlaylistEntry(
                index = eo.long("playlist_index")?.toInt() ?: (i + 1),
                id = eo.str("id") ?: "",
                title = eo.str("title") ?: "Untitled",
                durationSeconds = eo.double("duration")?.toLong(),
                url = eo.str("url") ?: eo.str("webpage_url"),
                thumbnail = bestThumbnail(eo),
            )
        }
        val title = o.str("title") ?: "Playlist"
        return MediaInfo(
            id = o.str("id") ?: "",
            title = title,
            uploader = o.str("uploader") ?: o.str("channel"),
            durationSeconds = entries.mapNotNull { it.durationSeconds }.takeIf { it.isNotEmpty() }?.sum(),
            thumbnail = bestThumbnail(o) ?: entries.firstNotNullOfOrNull { it.thumbnail },
            viewCount = o.long("view_count"),
            likeCount = null,
            availableHeights = listOf(2160, 1440, 1080, 720, 480, 360),
            hasVideo = true,
            hasAudio = true,
            isLive = false,
            webpageUrl = o.str("webpage_url"),
            playlist = PlaylistInfo(title, entries),
        )
    }

    private fun bestThumbnail(o: JsonObject): String? {
        o.str("thumbnail")?.let { return it }
        val thumbs = (o["thumbnails"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        return thumbs.maxByOrNull { (it.long("width") ?: 0) * (it.long("height") ?: 0) + (it.long("preference") ?: 0) }
            ?.str("url")
            ?: thumbs.lastOrNull()?.str("url")
    }

    // ---- JsonObject helpers
    private fun JsonObject.prim(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.str(key: String): String? = prim(key)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
    private fun JsonObject.long(key: String): Long? = prim(key)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
    private fun JsonObject.double(key: String): Double? = prim(key)?.doubleOrNull
    private fun JsonObject.bool(key: String): Boolean? = prim(key)?.booleanOrNull

    @Suppress("unused")
    private fun JsonElement.asObj(): JsonObject? = this as? JsonObject
}
