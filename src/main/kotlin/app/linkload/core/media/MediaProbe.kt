package app.linkload.core.media

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The parts of `ffprobe -show_format -show_streams -show_chapters` we need. Pure. */
data class MediaProbe(
    val durationSeconds: Double?,
    val videoCodec: String?,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val audioCodec: String?,
    val audioKbps: Int?,
    val isHdr: Boolean,
    /** Stream index of embedded cover art, if any. */
    val coverIndex: Int?,
    /** Tags that could identify the source, e.g. "comment", "creation_time". Technical tags are left out. */
    val identifyingTags: List<String>,
) {
    companion object {
        private val TECHNICAL = setOf("major_brand", "minor_version", "compatible_brands", "language", "vendor_id", "duration")
        private val DEFAULT_HANDLERS = setOf("VideoHandler", "SoundHandler", "SubtitleHandler", "DataHandler")

        fun args(ffprobe: String, file: String): List<String> =
            listOf(ffprobe, "-v", "error", "-of", "json", "-show_format", "-show_streams", "-show_chapters", file)

        /** Null when the output isn't usable (not a media file, ffprobe failed). */
        fun parse(json: String): MediaProbe? {
            val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
            val streams = (root["streams"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.takeIf { it.isNotEmpty() } ?: return null
            val format = root["format"] as? JsonObject

            fun isCover(s: JsonObject) = (s["disposition"] as? JsonObject)?.str("attached_pic") == "1"
            val video = streams.firstOrNull { it.str("codec_type") == "video" && !isCover(it) }
            val cover = streams.firstOrNull { it.str("codec_type") == "video" && isCover(it) }
            val audio = streams.firstOrNull { it.str("codec_type") == "audio" }

            val tags = buildList {
                (listOfNotNull(format) + streams).forEach { addAll(identifying(it["tags"] as? JsonObject)) }
                if ((root["chapters"] as? JsonArray)?.isNotEmpty() == true) add("chapters")
                if (cover != null) add("cover art")
                if (streams.any { it.str("codec_type") in setOf("data", "attachment") }) add("extra data")
            }
            return MediaProbe(
                durationSeconds = (format?.str("duration") ?: video?.str("duration"))?.toDoubleOrNull()?.takeIf { it > 0 },
                videoCodec = video?.str("codec_name"),
                hasVideo = video != null,
                hasAudio = audio != null,
                audioCodec = audio?.str("codec_name"),
                audioKbps = audio?.str("bit_rate")?.toLongOrNull()?.let { (it / 1000).toInt() },
                isHdr = video?.str("color_transfer") in setOf("smpte2084", "arib-std-b67"),
                coverIndex = cover?.str("index")?.toIntOrNull(),
                identifyingTags = tags.distinct(),
            )
        }

        private fun identifying(tags: JsonObject?): List<String> = tags.orEmpty().mapNotNull { (key, value) ->
            val k = key.lowercase()
            val v = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
            when {
                k in TECHNICAL -> null
                k == "handler_name" && v in DEFAULT_HANDLERS -> null
                // ffmpeg's own name, the same in every file it writes
                k == "encoder" && (v.startsWith("Lavf") || v.startsWith("Lavc") || v == "ffmpeg") -> null
                else -> k
            }
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
