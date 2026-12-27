package app.linkload.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Keeps screens on the shared spacing and corner values (ui/theme/Tokens.kt) instead of one-off numbers. */
class DesignTokensTest {
    private val root = File("src/main/kotlin/app/linkload")

    // The post card is an exported picture with its own design, and the theme is where the values are defined.
    private val sources = (root.resolve("ui").walk() + root.resolve("App.kt"))
        .filter { it.extension == "kt" && it.parentFile.name != "theme" && it.name !in setOf("PostCard.kt", "PostCardRenderer.kt") }
        .toList()

    private fun offenders(pattern: Regex) = sources.flatMap { f ->
        f.readLines().withIndex().filter { (_, line) -> pattern.containsMatchIn(line) }.map { (i, line) -> "${f.name}:${i + 1} ${line.trim()}" }
    }

    @Test fun sourcesAreFound() = assertTrue(sources.size > 10)

    /** 0 and large one-off offsets (three digits) are layout, not spacing. */
    @Test fun spacingUsesTheScale() = assertEquals(
        emptyList(),
        offenders(Regex("""(\bpadding\(|spacedBy\(|Spacer\(Modifier\.\w+\()[^()]*(?<![\d.])(?!0\.dp)\d{1,2}(\.\d+)?\.dp""")),
        "use Space.* instead",
    )

    @Test fun cornersUseTheScale() = assertEquals(emptyList(), offenders(Regex("""RoundedCornerShape\(""")), "use Corner.* instead")

    @Test fun coloursComeFromTheTheme() = assertEquals(emptyList(), offenders(Regex("""Color\(0x""")), "use the color scheme or AppColors")
}
