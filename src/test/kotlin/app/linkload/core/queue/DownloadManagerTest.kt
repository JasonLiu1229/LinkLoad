package app.linkload.core.queue

import app.linkload.core.link.DetectionResult
import app.linkload.core.link.LinkDetector
import app.linkload.core.model.ClipRange
import app.linkload.core.model.DownloadRequest
import app.linkload.core.model.ErrorKind
import app.linkload.core.model.JobState
import app.linkload.core.model.MediaOptions
import app.linkload.core.storage.HistoryRepo
import app.linkload.core.storage.SettingsRepo
import app.linkload.core.tools.ToolManager
import app.linkload.core.tools.ToolsState
import app.linkload.core.x.XService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Runs the real DownloadManager + ProcessRunner against a fake `yt-dlp` shell script.
 * Unix only (the fake engine is a bash script); skipped on Windows.
 */
class DownloadManagerTest {

    private val isWindows = System.getProperty("os.name").lowercase().contains("win")

    private fun fakeEngine(bin: Path, body: String) {
        Files.createDirectories(bin)
        val script = bin.resolve("yt-dlp")
        Files.writeString(
            script,
            """
            |#!/usr/bin/env bash
            |LIST=""; DIR="."; PREV=""
            |for a in "${'$'}@"; do
            |  if [ "${'$'}PREV" = "after_move:filepath" ]; then LIST="${'$'}a"; fi
            |  if [ "${'$'}PREV" = "-P" ]; then DIR="${'$'}a"; fi
            |  PREV="${'$'}a"
            |done
            |$body
            """.trimMargin(),
        )
        script.toFile().setExecutable(true)
        for (n in listOf("ffmpeg", "ffprobe", "deno")) {
            val f = bin.resolve(n); Files.writeString(f, "#!/bin/sh\nexit 0\n"); f.toFile().setExecutable(true)
        }
    }

    private fun link(url: String) = (LinkDetector.detect(url) as DetectionResult.Success).link

    private fun <T> withManager(engine: String, post: app.linkload.core.model.XPost? = null, block: suspend (DownloadManager, Path) -> T): T? {
        if (isWindows) return null
        val root = Files.createTempDirectory("ll-test")
        val bin = root.resolve("bin")
        fakeEngine(bin, engine)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        return try {
            runBlocking {
                val tools = ToolManager(binDir = bin)
                assertIs<ToolsState.Ready>(tools.check())
                val m = DownloadManager(tools, XService(), SettingsRepo(root.resolve("s.json")), HistoryRepo(root.resolve("h.json")), scope,
                    fetchXPost = { post ?: error("offline") })
                block(m, root.resolve("out"))
            }
        } finally {
            scope.cancel()
            root.toFile().deleteRecursively()
        }
    }

    private suspend fun DownloadManager.awaitState(id: String, vararg states: JobState) = withTimeout(15_000) {
        while (true) {
            val j = jobs.value.first { it.id == id }
            if (j.state in states) return@withTimeout j
            delay(25)
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    @Test fun successfulDownload() {
        withManager(
            """
            |echo "[download] Destination: ${'$'}DIR/Video [abc].mp4"
            |echo "LLPROG|downloading|50|100|NA|1000.0|1"
            |echo "LLPROG|finished|100|100|NA|NA|NA"
            |mkdir -p "${'$'}DIR"; echo data > "${'$'}DIR/Video [abc].mp4"
            |echo "${'$'}DIR/Video [abc].mp4" >> "${'$'}LIST"
            |exit 0
            """.trimMargin(),
        ) { m, out ->
            val req = DownloadRequest.YtDlp(link("https://youtu.be/dQw4w9WgXcQ"), "Video", null, MediaOptions(clip = ClipRange(1.0, 3.0)))
            val id = m.enqueue(req, out)
            val done = m.awaitState(id, JobState.COMPLETED, JobState.FAILED)
            assertEquals(JobState.COMPLETED, done.state, done.error?.toString())
            assertEquals(listOf(out.resolve("Video [abc].mp4")), done.outputFiles)
            assertEquals(1f, done.progress)
        }
    }

    @Test fun failureIsMapped() {
        withManager(
            """
            |echo "ERROR: [youtube] xyz: Private video. Sign in if you've been granted access" >&2
            |exit 1
            """.trimMargin(),
        ) { m, out ->
            val id = m.enqueue(DownloadRequest.YtDlp(link("https://youtu.be/dQw4w9WgXcQ"), "V", null, MediaOptions()), out)
            val j = m.awaitState(id, JobState.FAILED, JobState.COMPLETED)
            assertEquals(JobState.FAILED, j.state)
            assertEquals(ErrorKind.PRIVATE_OR_REMOVED, j.error?.kind)
            assertTrue(j.error?.details?.contains("Private video") == true)
        }
    }

    private val xPost = app.linkload.core.model.XPost("99", "https://x.com/a/status/99", "100% real https://t.co/abc", "Ann", "a", null, false, null, null, null, null, null,
        listOf(app.linkload.core.model.XMedia(app.linkload.core.model.XMediaType.VIDEO, "https://video.twimg.com/v/a.mp4", null, null, null)))

    /** Refuses x.com links; "downloads" direct ones, named by the output template. */
    private val xRefuses = """
        |case "${'$'}{@: -1}" in *twimg*) ;; *) echo "ERROR: [twitter] 99: HTTP Error 403: Forbidden" >&2; exit 1;; esac
        |for a in "${'$'}@"; do [ "${'$'}P2" = "-o" ] && NAME="${'$'}a"; P2="${'$'}a"; done
        |NAME="${'$'}{NAME//%%/%}"; NAME="${'$'}{NAME/\%(ext)s/mp4}"
        |mkdir -p "${'$'}DIR"; echo data > "${'$'}DIR/${'$'}NAME"; echo "${'$'}DIR/${'$'}NAME" >> "${'$'}LIST"
        """.trimMargin()

    @Test fun xFallsBackToTheDirectVideoLink() {
        withManager(xRefuses, xPost) { m, out ->
            val j = m.awaitState(m.enqueue(DownloadRequest.YtDlp(link("https://x.com/a/status/99"), "V", null, MediaOptions()), out), JobState.COMPLETED, JobState.FAILED)
            assertEquals(JobState.COMPLETED, j.state, j.error?.toString())
            assertEquals("Ann - 100% real [99].mp4", j.outputFiles.single().fileName.toString())
        }
    }

    @Test fun xKeepsTheFirstErrorWhenTheFallbackFailsToo() {
        withManager(xRefuses, post = null) { m, out ->
            val j = m.awaitState(m.enqueue(DownloadRequest.YtDlp(link("https://x.com/a/status/99"), "V", null, MediaOptions()), out), JobState.COMPLETED, JobState.FAILED)
            assertEquals(ErrorKind.RATE_LIMITED, j.error?.kind)
            assertTrue("refused" in j.error!!.message)
        }
    }

    @Test fun otherSitesHaveNoFallback() {
        withManager(xRefuses, xPost) { m, out ->
            val j = m.awaitState(m.enqueue(DownloadRequest.YtDlp(link("https://youtu.be/dQw4w9WgXcQ"), "V", null, MediaOptions()), out), JobState.COMPLETED, JobState.FAILED)
            assertEquals(JobState.FAILED, j.state)
        }
    }

    @Test fun incognitoFallbackNamesHaveNoId() {
        assertEquals("Ann - 100%% real.%(ext)s", DownloadManager.directFileName(xPost, incognito = true, number = null))
        assertEquals("Ann - 100%% real #2 [99].%(ext)s", DownloadManager.directFileName(xPost, incognito = false, number = 2))
    }

    @Test fun cancelKillsProcessAndCleansUp() {
        withManager(
            """
            |mkdir -p "${'$'}DIR"
            |echo "[download] Destination: ${'$'}DIR/Long [abc].mp4"
            |echo partial > "${'$'}DIR/Long [abc].mp4.part"
            |for i in ${'$'}(seq 1 200); do echo "LLPROG|downloading|${'$'}i|1000|NA|10.0|99"; sleep 0.05; done
            |exit 0
            """.trimMargin(),
        ) { m, out ->
            val id = m.enqueue(DownloadRequest.YtDlp(link("https://youtu.be/dQw4w9WgXcQ"), "Long", null, MediaOptions()), out)
            withTimeout(10_000) { while (m.jobs.value.first { it.id == id }.progress == null) delay(20) }
            m.cancel(id)
            val j = m.awaitState(id, JobState.CANCELLED)
            assertEquals(JobState.CANCELLED, j.state)
            delay(200)
            assertTrue(Files.notExists(out.resolve("Long [abc].mp4.part")), "partial file should be removed")
            // retry puts it back in the queue
            m.retry(id)
            m.awaitState(id, JobState.RUNNING, JobState.COMPLETED, JobState.FAILED)
            m.cancel(id)
        }
    }

    @Test fun photosHaveTheirOwnPool() {
        withManager(
            """
            |sleep 2
            |exit 1
            """.trimMargin(),
        ) { m, out ->
            val videos = (1..3).map { m.enqueue(DownloadRequest.YtDlp(link("https://youtu.be/dQw4w9WgXcQ"), "V$it", null, MediaOptions()), out) }
            val post = app.linkload.core.model.XPost("1", "https://x.com/a/status/1", "", "A", "a", null, false, null, null, null, null, null,
                listOf(app.linkload.core.model.XMedia(app.linkload.core.model.XMediaType.PHOTO, "http://127.0.0.1:9/a.jpg", null, null, null)))
            val photos = (1..3).map { m.enqueue(DownloadRequest.XImages(post, post.photos), out) }
            delay(150)
            val states = m.jobs.value.associate { it.id to it.state }
            assertEquals(2, videos.count { states[it] == JobState.RUNNING })          // video pool: 2
            assertEquals(1, videos.count { states[it] == JobState.QUEUED })
            assertTrue(photos.none { states[it] == JobState.QUEUED })                  // photo pool: 6, not blocked by videos
            (videos + photos).forEach { m.cancel(it) }
        }
    }

    @Test fun respectsMaxParallel() {
        withManager(
            """
            |sleep 1
            |exit 1
            """.trimMargin(),
        ) { m, out ->
            val ids = (1..4).map { m.enqueue(DownloadRequest.YtDlp(link("https://youtu.be/dQw4w9WgXcQ"), "V$it", null, MediaOptions()), out) }
            delay(300)
            val running = m.jobs.value.count { it.state == JobState.RUNNING }
            assertEquals(2, running) // default maxParallel = 2
            ids.forEach { m.cancel(it) }
        }
    }
}
