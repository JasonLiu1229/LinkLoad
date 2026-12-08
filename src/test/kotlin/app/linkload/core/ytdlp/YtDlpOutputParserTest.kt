package app.linkload.core.ytdlp

import app.linkload.core.model.ErrorKind
import app.linkload.core.model.Stage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YtDlpOutputParserTest {

    private fun fixture(name: String): List<String> =
        javaClass.getResourceAsStream("/ytdlp/$name")!!.bufferedReader().readLines()

    private fun runAll(parser: YtDlpOutputParser, lines: List<String>) = lines.flatMap { parser.parse(it) }

    @Test fun progressLine() {
        val e = YtDlpOutputParser().parse("LLPROG|downloading|5242880|10485760|NA|1048576.0|5").single()
        val p = assertIs<YtDlpEvent.Progress>(e)
        assertEquals(0.5f, p.fraction)
        assertEquals(5L, p.etaSeconds)
        assertEquals(1048576.0, p.speedBytesPerSec)
    }

    @Test fun progressUsesEstimateWhenTotalMissing() {
        val p = YtDlpOutputParser().parse("LLPROG|downloading|250|NA|1000.0|NA|NA").single() as YtDlpEvent.Progress
        assertEquals(0.25f, p.fraction)
        assertNull(p.speedBytesPerSec)
        assertNull(p.etaSeconds)
    }

    @Test fun progressUnknownTotal() {
        val p = YtDlpOutputParser().parse("LLPROG|downloading|250|NA|NA|NA|NA").single() as YtDlpEvent.Progress
        assertNull(p.fraction)
    }

    @Test fun progressFinished() {
        val p = YtDlpOutputParser().parse("LLPROG|finished|1000|1000|NA|NA|NA").single() as YtDlpEvent.Progress
        assertEquals(1f, p.fraction)
    }

    @Test fun malformedProgressIgnored() = assertTrue(YtDlpOutputParser().parse("LLPROG|garbage").isEmpty())

    @Test fun mergedVideoStages() {
        val events = runAll(YtDlpOutputParser(expectsMerge = true), fixture("video_merge.txt"))
        val stages = events.filterIsInstance<YtDlpEvent.StageChanged>().map { it.stage }
        assertEquals(
            listOf(Stage.DOWNLOADING_VIDEO, Stage.DOWNLOADING_AUDIO, Stage.MERGING, Stage.EMBEDDING),
            stages.distinctConsecutive(),
        )
        assertEquals(2, events.filterIsInstance<YtDlpEvent.Destination>().size)
        assertTrue(events.filterIsInstance<YtDlpEvent.Progress>().any { it.fraction == 1f })
    }

    @Test fun audioStages() {
        val events = runAll(YtDlpOutputParser(expectsMerge = false, audioOnly = true), fixture("audio_mp3.txt"))
        val stages = events.filterIsInstance<YtDlpEvent.StageChanged>().map { it.stage }.distinctConsecutive()
        assertEquals(listOf(Stage.DOWNLOADING_AUDIO, Stage.EXTRACTING_AUDIO, Stage.EMBEDDING), stages)
    }

    @Test fun playlistItems() {
        val events = runAll(YtDlpOutputParser(), fixture("playlist.txt"))
        val items = events.filterIsInstance<YtDlpEvent.PlaylistItem>()
        assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), items.map { it.index to it.count })
    }

    @Test fun clipFfmpegProgress() {
        val parser = YtDlpOutputParser(clipDurationSeconds = 20.0)
        val events = runAll(parser, fixture("clip_section.txt"))
        val fractions = events.filterIsInstance<YtDlpEvent.Progress>().mapNotNull { it.fraction }
        assertTrue(fractions.isNotEmpty())
        assertEquals(0.5f, fractions.first(), 0.01f)
        assertTrue(fractions.last() >= 0.99f)
        assertTrue(events.filterIsInstance<YtDlpEvent.StageChanged>().any { it.stage == Stage.DOWNLOADING })
    }

    @Test fun errorAndMapping() {
        val events = runAll(YtDlpOutputParser(), fixture("error_private.txt"))
        val errors = events.filterIsInstance<YtDlpEvent.Error>().map { it.message }
        assertEquals(1, errors.size)
        assertEquals(ErrorKind.PRIVATE_OR_REMOVED, ErrorMapper.fromYtDlp(errors).kind)
    }

    @Test fun errorMappingVariants() {
        assertEquals(ErrorKind.RATE_LIMITED, ErrorMapper.fromYtDlp(listOf("[youtube] abc: Sign in to confirm you're not a bot")).kind)
        assertEquals(ErrorKind.NEEDS_ACCOUNT, ErrorMapper.fromYtDlp(listOf("[youtube] abc: Sign in to confirm your age.")).kind)
        assertEquals(ErrorKind.GEO_BLOCKED, ErrorMapper.fromYtDlp(listOf("The uploader has not made this video available in your country")).kind)
        assertEquals(ErrorKind.DISK, ErrorMapper.fromYtDlp(listOf("unable to open for writing: [Errno 28] No space left on device")).kind)
        assertEquals(ErrorKind.NETWORK, ErrorMapper.fromYtDlp(listOf("Unable to download webpage: <urlopen error [Errno 11001] getaddrinfo failed>")).kind)
        assertEquals(ErrorKind.LIVE_NOT_STARTED, ErrorMapper.fromYtDlp(listOf("[twitch:stream] somestreamer: The channel is not currently live")).kind)
        assertEquals(ErrorKind.NEEDS_ACCOUNT, ErrorMapper.fromYtDlp(listOf("[Instagram] CpzNBoHjXRg: Requested content is not available, rate-limit reached or login required. Use --cookies, --cookies-from-browser, --username and --password, or --netrc (instagram) to provide account credentials")).kind)
        assertEquals(ErrorKind.COOKIES, ErrorMapper.fromYtDlp(listOf("Could not copy Chrome cookie database. See  https://github.com/yt-dlp/yt-dlp/issues/7271 for more info")).kind)
        assertEquals(ErrorKind.COOKIES, ErrorMapper.fromYtDlp(listOf("Failed to decrypt with DPAPI. See  https://github.com/yt-dlp/yt-dlp/issues/10927 for more info")).kind)
        assertEquals(ErrorKind.ENGINE_OUTDATED, ErrorMapper.fromYtDlp(listOf("[Instagram] DaI91choaNb: The extractor is attempting impersonation, but no impersonate target is available.")).kind)
        assertEquals(ErrorKind.NO_VIDEO, ErrorMapper.fromYtDlp(listOf("[Instagram] C1a2B3c4D5e: No video formats found!")).kind)
        val unknown = ErrorMapper.fromYtDlp(listOf("[generic] weird: something odd happened"))
        assertEquals(ErrorKind.UNKNOWN, unknown.kind)
        assertTrue(unknown.message.contains("something odd happened"))
    }

    @Test fun warningsParsed() =
        assertIs<YtDlpEvent.Warning>(YtDlpOutputParser().parse("WARNING: [youtube] Falling back to generic n function search").single())

    private fun <T> List<T>.distinctConsecutive(): List<T> = fold(mutableListOf()) { acc, v -> if (acc.lastOrNull() != v) acc.add(v); acc }
}
