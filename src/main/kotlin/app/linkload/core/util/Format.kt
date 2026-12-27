package app.linkload.core.util

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Small pure formatting helpers shared by engine and UI. */
object Format {

    /** 75 → "1:15", 3725 → "1:02:05". */
    fun duration(seconds: Long?): String {
        if (seconds == null || seconds < 0) return "–:––"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** Like [duration] but with tenths: 62.5 → "1:02.5". Used by the clip editor. */
    fun clipTime(seconds: Double): String {
        val totalTenths = (seconds * 10).roundToLong().coerceAtLeast(0)
        val whole = totalTenths / 10
        val tenth = totalTenths % 10
        return duration(whole) + "." + tenth
    }

    /**
     * Parses "90", "1:30", "1:02:03", "1:30.5", "90.25" into seconds. Returns null if invalid.
     */
    fun parseClipTime(text: String): Double? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val parts = t.split(':')
        if (parts.size > 3 || parts.any { it.isEmpty() }) return null
        var total = 0.0
        for ((i, p) in parts.withIndex()) {
            val isLast = i == parts.lastIndex
            val v = if (isLast) p.toDoubleOrNull() else p.toLongOrNull()?.toDouble()
            if (v == null || v < 0) return null
            if (!isLast && i > 0 && v >= 60) return null
            if (isLast && parts.size > 1 && v >= 60) return null
            total = total * 60 + v
        }
        return total
    }

    /** yt-dlp `--download-sections` accepts plain seconds; keep at most 3 decimals. */
    fun sectionSeconds(seconds: Double): String {
        val millis = (seconds * 1000).roundToLong()
        val whole = millis / 1000
        val frac = millis % 1000
        return if (frac == 0L) whole.toString() else "%d.%03d".format(whole, frac).trimEnd('0')
    }

    /** Compact label for filenames: 62.5 → "1m02s". */
    fun clipLabel(seconds: Double): String {
        val s = seconds.roundToLong()
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return when {
            h > 0 -> "%dh%02dm%02ds".format(h, m, sec)
            else -> "%dm%02ds".format(m, sec)
        }
    }

    fun bytes(value: Long?): String {
        if (value == null || value < 0) return "–"
        if (value < 1024) return "$value B"
        val units = listOf("KB", "MB", "GB", "TB")
        var v = value.toDouble() / 1024
        var i = 0
        while (v >= 1024 && i < units.lastIndex) {
            v /= 1024; i++
        }
        return if (v >= 100) "%.0f %s".format(Locale.US, v, units[i]) else "%.1f %s".format(Locale.US, v, units[i])
    }

    /** "24.0 MB → 9.6 MB (60% smaller)". */
    fun savings(before: Long, after: Long): String {
        val percent = if (before > 0) ((before - after) * 100.0 / before).roundToLong() else 0
        return "${bytes(before)} → ${bytes(after)} ($percent% smaller)"
    }

    fun speed(bytesPerSecond: Double?): String? =
        bytesPerSecond?.takeIf { it > 0 }?.let { bytes(it.toLong()) + "/s" }

    fun eta(seconds: Long?): String? = seconds?.takeIf { it >= 0 }?.let { duration(it) + " left" }

    /** 1234 → "1.2K", 3_400_000 → "3.4M". */
    fun compactCount(value: Long?): String {
        if (value == null) return ""
        val a = abs(value)
        return when {
            a < 1_000 -> value.toString()
            a < 10_000 -> "%.1fK".format(Locale.US, value / 1_000.0).replace(".0K", "K")
            a < 1_000_000 -> "${value / 1_000}K"
            a < 10_000_000 -> "%.1fM".format(Locale.US, value / 1_000_000.0).replace(".0M", "M")
            a < 1_000_000_000 -> "${value / 1_000_000}M"
            else -> "%.1fB".format(Locale.US, value / 1_000_000_000.0).replace(".0B", "B")
        }
    }

    private val postDateFormat = DateTimeFormatter.ofPattern("h:mm a · MMM d, yyyy", Locale.US)
    private val shortDateFormat = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

    /** "3:42 PM · Dec 8, 2026" (X style). */
    fun postDate(epochSeconds: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        postDateFormat.format(Instant.ofEpochSecond(epochSeconds).atZone(zone))

    fun shortDate(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        shortDateFormat.format(Instant.ofEpochMilli(epochMillis).atZone(zone))
}

/** Safe, cross-platform file names. Pure. */
object FileNames {
    private val ILLEGAL = Regex("[\\\\/:*?\"<>|\\x00-\\x1F]")
    private val RESERVED = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )

    /** Removes characters Windows/macOS/Linux reject, trims to [maxLength] UTF-16 chars, never empty. */
    fun sanitize(name: String, maxLength: Int = 150): String {
        var s = name.replace(ILLEGAL, "_").replace(Regex("\\s+"), " ").trim().trim('.', ' ')
        if (s.length > maxLength) {
            var cut = maxLength
            // don't split a surrogate pair (emoji)
            if (Character.isHighSurrogate(s[cut - 1])) cut--
            s = s.substring(0, cut).trimEnd('.', ' ')
        }
        if (s.isEmpty()) s = "download"
        if (s.substringBefore('.').uppercase() in RESERVED) s = "_$s"
        return s
    }

    /** "My video [dQw4w9WgXcQ]" → "My video": removes the ID LinkLoad's default template adds. */
    fun withoutId(base: String): String = base.replace(Regex("\\s*\\[[A-Za-z0-9_-]{6,}](?!.*\\[)"), "").trim().ifEmpty { "video" }

    /** Returns `base.ext`, or `base (2).ext`, `base (3).ext`… whichever doesn't exist yet. */
    fun unique(dir: java.nio.file.Path, base: String, ext: String): java.nio.file.Path {
        var candidate = dir.resolve("$base.$ext")
        var n = 2
        while (java.nio.file.Files.exists(candidate)) {
            candidate = dir.resolve("$base ($n).$ext")
            n++
        }
        return candidate
    }
}
