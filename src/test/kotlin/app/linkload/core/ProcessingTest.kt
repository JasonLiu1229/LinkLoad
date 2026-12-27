package app.linkload.core

import app.linkload.core.link.DetectionResult
import app.linkload.core.link.LinkDetector
import app.linkload.core.media.FfmpegCommands
import app.linkload.core.media.ImageCleaner
import app.linkload.core.media.MediaProbe
import app.linkload.core.model.DownloadJob
import app.linkload.core.model.DownloadRequest
import app.linkload.core.model.JobState
import app.linkload.core.model.MediaOptions
import app.linkload.core.model.OutputFormat
import app.linkload.core.model.Platform
import app.linkload.core.model.Processing
import app.linkload.core.model.ShrinkLevel
import app.linkload.core.model.Stage
import app.linkload.core.queue.DownloadManager
import app.linkload.core.storage.HistoryRepo
import app.linkload.core.storage.Settings
import app.linkload.core.storage.SettingsRepo
import app.linkload.core.storage.storageJson
import app.linkload.core.tools.ToolManager
import app.linkload.core.util.FileNames
import app.linkload.core.x.XService
import app.linkload.core.ytdlp.ToolPaths
import app.linkload.core.ytdlp.YtDlpCommandBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Shrinking and Incognito. */
class ProcessingTest {

    // ------------------------------------------------------------------ pure

    private val probe = MediaProbe(60.0, "h264", true, true, "aac", 128, false, null, emptyList())

    @Test fun fitPlanStaysUnderTheLimit() {
        for (seconds in listOf(15.0, 60.0, 300.0, 900.0)) for (mb in listOf(10, 25, 100)) {
            val plan = FfmpegCommands.planFit(mb * 1_000_000L, seconds, hasAudio = true, hevc = false) ?: continue
            val bytes = (plan.videoKbps + plan.audioKbps) * 1000.0 / 8 * seconds
            assertTrue(bytes < mb * 1_000_000L, "$mb MB, $seconds s → $bytes")
        }
    }

    @Test fun fitPlanLowersResolutionWithLength() {
        fun side(seconds: Double) = FfmpegCommands.planFit(10_000_000, seconds, hasAudio = true, hevc = false)?.shortSide
        assertEquals(1080, side(20.0))
        assertEquals(480, side(120.0))
        assertNull(side(3600.0), "an hour can't fit in 10 MB")
    }

    @Test fun smallAacIsCopiedNotReencoded() {
        val args = FfmpegCommands.shrinkArgs("ffmpeg", "in.mp4", "out.mp4", probe, ShrinkLevel.BALANCED, hevc = false)
        assertEquals("copy", args[args.indexOf("-c:a") + 1])
        val loud = FfmpegCommands.shrinkArgs("ffmpeg", "in.mp4", "out.mp4", probe.copy(audioKbps = 384), ShrinkLevel.BALANCED, hevc = false)
        assertEquals("aac", loud[loud.indexOf("-c:a") + 1])
    }

    @Test fun hdrAlwaysUsesTenBitHevc() {
        val args = FfmpegCommands.shrinkArgs("ffmpeg", "in.mp4", "out.mp4", probe.copy(isHdr = true), ShrinkLevel.BALANCED, hevc = false)
        assertTrue("libx265" in args && "yuv420p10le" in args)
    }

    @Test fun progressLines() {
        assertEquals(0.5f, FfmpegCommands.progress("out_time_us=5000000", 10.0))
        assertNull(FfmpegCommands.progress("out_time_us=N/A", 10.0))
        assertNull(FfmpegCommands.progress("speed=2x", 10.0))
    }

    @Test fun probeFindsIdentifyingTagsOnly() {
        val p = MediaProbe.parse(
            """{"streams":[{"index":0,"codec_type":"video","codec_name":"h264","tags":{"language":"und","handler_name":"ISO Media file produced by Google Inc."}},
               {"index":1,"codec_type":"audio","codec_name":"aac","bit_rate":"129000","tags":{"handler_name":"SoundHandler"}}],
               "chapters":[],"format":{"duration":"12.5","tags":{"major_brand":"isom","encoder":"Lavf60.1","comment":"https://x.com/a"}}}""",
        )!!
        assertEquals(listOf("comment", "handler_name"), p.identifyingTags)
        assertEquals(129, p.audioKbps)
        assertNull(MediaProbe.parse("{}"))
        assertNull(MediaProbe.parse(""))
    }

    private fun link(url: String) = (LinkDetector.detect(url) as DetectionResult.Success).link

    @Test fun incognitoDownloadArgs() {
        fun args(incognito: Boolean) = YtDlpCommandBuilder.downloadArgs(
            YtDlpCommandBuilder.Input(link("https://youtu.be/dQw4w9WgXcQ"), MediaOptions(processing = Processing(incognito = incognito)), "/d",
                ToolPaths("yt-dlp", null, "ffmpeg", null), "/l", false),
        )
        assertTrue("--embed-metadata" in args(false))
        assertFalse("--embed-metadata" in args(true))
        assertFalse("--embed-thumbnail" in args(true))
        assertTrue("%(title).150B.%(ext)s" in args(true))
    }

    @Test fun idsLeaveFileNames() {
        assertEquals("%(uploader)s - %(title)s.%(ext)s", YtDlpCommandBuilder.withoutIds("%(uploader)s - %(title)s (%(id)s).%(ext)s"))
        assertEquals("video.%(ext)s", YtDlpCommandBuilder.withoutIds("%(id)s.%(ext)s"))
        assertEquals("List/%(playlist_index)03d.%(ext)s", YtDlpCommandBuilder.withoutIds("List/%(playlist_index)03d [%(id)s].%(ext)s"))
        assertEquals("Song [Remastered]", FileNames.withoutId("Song [Remastered] [dQw4w9WgXcQ]"))
        assertEquals("Song [Live 2020]", FileNames.withoutId("Song [Live 2020]"))
    }

    @Test fun processingIsLimitedToWhatMakesSense() {
        fun effective(o: MediaOptions) = DownloadRequest.YtDlp(link("https://youtu.be/dQw4w9WgXcQ"), "t", null, o).processing
        val on = Processing(shrink = ShrinkLevel.SMALL, hevc = true, incognito = true)
        assertEquals(Processing(hevc = true, incognito = true), effective(MediaOptions(format = OutputFormat.AUDIO, processing = on)))
        assertEquals(ShrinkLevel.OFF, effective(MediaOptions(liveRecording = true, processing = on)).shrink)
        assertFalse(effective(MediaOptions(maxCompatibility = true, processing = on)).hevc)
    }

    @Test fun oldSettingsFilesStillLoad() {
        assertEquals(Processing(), storageJson.decodeFromString<Settings>("""{"removeSponsors":false}""").processing)
    }

    // ------------------------------------------------------------------ images

    private fun image() = BufferedImage(40, 24, BufferedImage.TYPE_INT_RGB).apply {
        for (x in 0 until width) for (y in 0 until height) setRGB(x, y, (x * 6 shl 16) or (y * 10 shl 8) or 90)
    }
    private fun encode(format: String) = ByteArrayOutputStream().also { ImageIO.write(image(), format, it) }.toByteArray()
    private fun pixels(data: ByteArray) = ImageIO.read(ByteArrayInputStream(data)).let { it.getRGB(0, 0, it.width, it.height, null, 0, it.width) }
    private fun ByteArray.has(text: String) = String(this, Charsets.ISO_8859_1).contains(text)
    private fun segment(marker: Int, body: ByteArray) =
        byteArrayOf(0xFF.toByte(), marker.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte()) + body

    @Test fun jpegLosesMetadataButNotPixelsOrRotation() {
        val plain = encode("jpg")
        val exif = "Exif".toByteArray() + byteArrayOf(0, 0, 'I'.code.toByte(), 'I'.code.toByte(), 42, 0, 8, 0, 0, 0, 1, 0, 0x12, 1, 3, 0, 1, 0, 0, 0, 6, 0, 0, 0, 0, 0, 0, 0) + "GPS-SECRET".toByteArray()
        val dirty = plain.copyOf(2) + segment(0xE1, exif) + segment(0xED, "Photoshop 3.0 FBMD0123".toByteArray()) + segment(0xFE, "comment".toByteArray()) +
            plain.copyOfRange(2, plain.size) + "TRAILER".toByteArray()
        val clean = assertNotNull(ImageCleaner.clean(dirty))
        for (secret in listOf("GPS-SECRET", "FBMD", "comment", "TRAILER")) assertFalse(clean.has(secret), secret)
        assertTrue(clean.has("Exif"), "rotation flag is kept")
        assertContentEquals(pixels(plain), pixels(clean))
        assertContentEquals(clean, ImageCleaner.clean(clean), "cleaning twice changes nothing")
        assertFalse(ImageCleaner.clean(plain)!!.has("Exif"), "no rotation, no EXIF")
    }

    @Test fun pngAndGif() {
        val png = encode("png")
        val text = "Source\u0000https://x.com/a".toByteArray()
        val chunk = byteArrayOf(0, 0, 0, text.size.toByte()) + "tEXt".toByteArray() + text + ByteArray(4)
        val cleanPng = assertNotNull(ImageCleaner.clean(png.copyOf(33) + chunk + png.copyOfRange(33, png.size)))
        assertContentEquals(png, cleanPng)

        val gif = encode("gif")
        val table = 13 + (3 shl ((gif[10].toInt() and 7) + 1))
        val comment = byteArrayOf(0x21, 0xFE.toByte(), 6) + "secret".toByteArray() + byteArrayOf(0)
        val cleanGif = assertNotNull(ImageCleaner.clean(gif.copyOf(table) + comment + gif.copyOfRange(table, gif.size)))
        assertContentEquals(gif, cleanGif)
    }

    @Test fun damagedOrUnknownImagesAreRefused() {
        assertNull(ImageCleaner.clean(encode("jpg").copyOf(200)))
        assertNull(ImageCleaner.clean("not an image".toByteArray()))
        assertNull(ImageCleaner.clean(ByteArray(0)))
    }

    // ------------------------------------------------------------------ end to end: real queue + real ffmpeg, fake yt-dlp

    private val ffmpeg: Path? = System.getenv("PATH").split(File.pathSeparator).map { Path.of(it, "ffmpeg") }.firstOrNull { Files.isExecutable(it) }
    private val ffprobe: Path? = System.getenv("PATH").split(File.pathSeparator).map { Path.of(it, "ffprobe") }.firstOrNull { Files.isExecutable(it) }

    private fun exec(vararg a: String): String {
        val p = ProcessBuilder(*a).redirectErrorStream(true).start()
        val text = p.inputStream.readBytes().decodeToString()
        check(p.waitFor() == 0) { text }
        return text
    }

    private fun probe(p: Path) = MediaProbe.parse(exec(*MediaProbe.args(ffprobe.toString(), p.toString()).toTypedArray()))!!
    private fun size(p: Path) = exec(ffprobe.toString(), "-v", "error", "-select_streams", "V:0", "-show_entries", "stream=width,height", "-of", "csv=p=0", p.toString()).trim()
    private fun frames(p: Path) = exec(ffmpeg.toString(), "-v", "error", "-i", p.toString(), "-map", "0:V", "-map", "0:a", "-f", "md5", "-")

    /** Runs [block] with a queue whose engine "downloads" a noisy, heavily tagged portrait clip. Needs ffmpeg; Unix only. */
    private fun withVideo(seconds: Int = 4, bitrate: String = "6M", block: suspend (DownloadManager, HistoryRepo, Path, Path) -> Unit) {
        if (ffmpeg == null || ffprobe == null || File.separatorChar == '\\') return
        val root = Files.createTempDirectory("ll-proc")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val bin = Files.createDirectories(root.resolve("bin"))
            val source = root.resolve("source.mp4")
            val cover = root.resolve("cover.png")
            exec(ffmpeg.toString(), "-v", "error", "-y", "-f", "lavfi", "-i", "color=red:s=64x64", "-frames:v", "1", cover.toString())
            exec(
                ffmpeg.toString(), "-v", "error", "-y",
                "-f", "lavfi", "-i", "testsrc2=s=1080x1920:r=60:d=$seconds,noise=alls=12:allf=t", "-f", "lavfi", "-i", "sine=d=$seconds", "-i", cover.toString(),
                "-map", "0:v", "-map", "1:a", "-map", "2:v", "-c:v:0", "libx264", "-preset", "ultrafast", "-b:v:0", bitrate, "-pix_fmt:v:0", "yuv420p",
                "-c:v:1", "copy", "-disposition:v:1", "attached_pic", "-c:a", "aac", "-b:a", "192k",
                "-metadata", "comment=https://www.tiktok.com/@me/video/1", "-metadata", "description=SECRET-ID",
                "-metadata", "creation_time=2026-01-01T00:00:00Z", "-metadata", "location=+40.7-074.0/", source.toString(),
            )
            Files.createSymbolicLink(bin.resolve("ffmpeg"), ffmpeg)
            Files.createSymbolicLink(bin.resolve("ffprobe"), ffprobe)
            Files.writeString(bin.resolve("deno"), "#!/bin/sh\nexit 0\n")
            Files.writeString(
                bin.resolve("yt-dlp"),
                """
                |#!/usr/bin/env bash
                |for a in "${'$'}@"; do
                |  [ "${'$'}PREV" = "after_move:filepath" ] && LIST="${'$'}a"
                |  [ "${'$'}PREV" = "-P" ] && DIR="${'$'}a"
                |  PREV="${'$'}a"
                |done
                |mkdir -p "${'$'}DIR/Liste é"
                |cp "$source" "${'$'}DIR/Liste é/Vidéo 😀.mp4"
                |echo "${'$'}DIR/Liste é/Vidéo 😀.mp4" >> "${'$'}LIST"
                """.trimMargin(),
            )
            listOf("deno", "yt-dlp").forEach { bin.resolve(it).toFile().setExecutable(true) }
            runBlocking {
                val tools = ToolManager(binDir = bin).also { it.check() }
                val history = HistoryRepo(root.resolve("h.json"))
                block(DownloadManager(tools, XService(), SettingsRepo(root.resolve("s.json")), history, scope), history, root.resolve("out"), source)
            }
        } finally {
            scope.cancel()
            root.toFile().deleteRecursively()
        }
    }

    private fun request(p: Processing) = DownloadRequest.YtDlp(link("https://youtu.be/dQw4w9WgXcQ"), "V", null, MediaOptions(processing = p))

    private suspend fun DownloadManager.finish(id: String): DownloadJob = withTimeout(120_000) {
        var j = jobs.value.first { it.id == id }
        while (j.isActive) { delay(25); j = jobs.value.first { it.id == id } }
        // the work folder is removed right after the state changes
        delay(300)
        j
    }

    private fun tree(dir: Path) = Files.walk(dir).use { s -> s.filter { Files.isRegularFile(it) }.map { dir.relativize(it).toString() }.sorted().toList() }

    @Test fun incognitoIsLosslessAndClean() = withVideo { m, history, out, source ->
        val job = m.finish(m.enqueue(request(Processing(incognito = true)), out))
        assertEquals(JobState.COMPLETED, job.state, job.error.toString())
        assertNull(job.warning)
        assertEquals(listOf("Liste é/Vidéo 😀.mp4"), tree(out), "only the finished file, in its playlist folder")
        val file = job.outputFiles.single()
        assertTrue(probe(source).identifyingTags.containsAll(listOf("comment", "description", "creation_time", "cover art")))
        assertEquals(emptyList(), probe(file).identifyingTags)
        val raw = String(Files.readAllBytes(file), Charsets.ISO_8859_1)
        for (s in listOf("tiktok", "SECRET-ID", "x264", "Lavf")) assertFalse(raw.contains(s), s)
        assertEquals(frames(source), frames(file), "picture and sound are bit-identical")
        assertTrue(history.entries.value.single().formatLabel.endsWith("Incognito"))
    }

    @Test fun balancedKeepsResolutionTagsAndCover() = withVideo { m, _, out, source ->
        val job = m.finish(m.enqueue(request(Processing(shrink = ShrinkLevel.BALANCED)), out))
        val file = job.outputFiles.single()
        assertNull(job.warning)
        // synthetic noise barely compresses, so either outcome is fine as long as it never grows
        assertTrue(Files.size(file) <= Files.size(source))
        assertEquals("1080,1920", size(file))
        assertTrue("comment" in probe(file).identifyingTags && probe(file).coverIndex != null)
    }

    @Test fun fitLandsUnderTheLimit() = withVideo(seconds = 6, bitrate = "20M") { m, history, out, source ->
        for (hevc in listOf(false, true)) {
            val job = m.finish(m.enqueue(request(Processing(shrink = ShrinkLevel.FIT, targetMb = 2, hevc = hevc, incognito = true)), out))
            assertNull(job.warning)
            val file = job.outputFiles.single()
            assertTrue(Files.size(source) > 2_000_000)
            assertTrue(Files.size(file) in 500_000..2_000_000, "hevc=$hevc size=${Files.size(file)}")
            assertEquals(if (hevc) "hevc" else "h264", probe(file).videoCodec)
            assertEquals(emptyList(), probe(file).identifyingTags)
            assertNotNull(job.note)
        }
        assertEquals(2, tree(out).size, "the second download doesn't overwrite the first")
        assertTrue(history.entries.value.first().formatLabel.endsWith("Under 2 MB · Incognito"))
    }

    @Test fun smallLimitsTheShortSide() = withVideo(bitrate = "20M") { m, _, out, _ ->
        val job = m.finish(m.enqueue(request(Processing(shrink = ShrinkLevel.SMALL)), out))
        assertEquals("720,1280", size(job.outputFiles.single()))
    }

    @Test fun cancelWhileShrinkingLeavesNothing() = withVideo(seconds = 10) { m, _, out, _ ->
        val id = m.enqueue(request(Processing(shrink = ShrinkLevel.BALANCED, hevc = true)), out)
        withTimeout(30_000) { while (m.jobs.value.first { it.id == id }.stage != Stage.SHRINKING) delay(10) }
        m.cancel(id)
        assertEquals(JobState.CANCELLED, m.finish(id).state)
        delay(500)
        assertEquals(0, Files.list(out).use { it.count() })
    }

    @Test fun libraryFilesGetACopy() = withVideo { m, _, _, source ->
        val named = Files.copy(source, source.resolveSibling("Clip [abc123XYZ_-].mp4"))
        val before = Files.readAllBytes(named)
        val request = DownloadRequest.LocalFiles(listOf(named), "Clip", null, "https://x.com", Platform.X, Processing(incognito = true))
        val job = m.finish(m.enqueue(request, named.parent))
        assertEquals("Clip (incognito).mp4", job.outputFiles.single().fileName.toString())
        assertContentEquals(before, Files.readAllBytes(named), "the original is untouched")
    }

    @Test fun uncleanableFileIsKeptWithAWarning() = withVideo { m, history, _, source ->
        val heic = Files.write(source.resolveSibling("a.heic"), byteArrayOf(1, 2, 3))
        val request = DownloadRequest.LocalFiles(listOf(source, heic), "Mix", null, "https://x.com", Platform.X, Processing(incognito = true))
        val job = m.finish(m.enqueue(request, heic.parent))
        assertEquals(JobState.COMPLETED, job.state)
        assertNotNull(job.warning)
        assertEquals("", history.entries.value.single().formatLabel, "not listed as Incognito")
    }
}
