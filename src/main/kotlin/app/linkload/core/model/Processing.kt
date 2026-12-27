package app.linkload.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ShrinkLevel(val label: String) {
    OFF("Original"),
    /** Same resolution, more efficient encoding. */
    BALANCED("Balanced"),
    /** Up to 720p / 30 fps. */
    SMALL("Smallest"),
    /** As good as possible while staying under [Processing.targetMb]. */
    FIT("Fit a size"),
}

/** What happens to a file after it was downloaded. */
@Serializable
data class Processing(
    val shrink: ShrinkLevel = ShrinkLevel.OFF,
    /** Limit for [ShrinkLevel.FIT], in decimal megabytes (1 MB = 1,000,000 bytes, so it's safe for either definition). */
    val targetMb: Int = 10,
    /** H.265 instead of H.264: smaller, but not every player opens it. */
    val hevc: Boolean = false,
    /** Remove metadata, source links and IDs from the file. */
    val incognito: Boolean = false,
) {
    val isActive: Boolean get() = shrink != ShrinkLevel.OFF || incognito

    /** Short suffix for the library/downloads label: "Shrunk · Incognito". Null when nothing is on. */
    val label: String?
        get() = listOfNotNull(
            when (shrink) {
                ShrinkLevel.OFF -> null
                ShrinkLevel.FIT -> "Under $targetMb MB"
                else -> "Shrunk"
            },
            if (incognito) "Incognito" else null,
        ).joinToString(" · ").ifEmpty { null }
}
