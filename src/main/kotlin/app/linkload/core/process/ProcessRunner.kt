package app.linkload.core.process

import app.linkload.core.platform.Os
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

sealed interface ProcessEvent {
    data class Started(val process: Process) : ProcessEvent
    data class Line(val text: String, val stderr: Boolean) : ProcessEvent
    data class Exited(val code: Int) : ProcessEvent
}

data class ProcessResult(val exitCode: Int, val stdout: String, val stderr: String)

/**
 * Runs external tools. Arguments are always a list (never a shell string), so URLs and titles can't inject commands.
 * Cancelling the collecting coroutine kills the process tree.
 */
object ProcessRunner {
    private val log = LoggerFactory.getLogger(ProcessRunner::class.java)

    private fun builder(args: List<String>, workDir: File?): ProcessBuilder =
        ProcessBuilder(args).apply {
            workDir?.let { directory(it) }
            environment()["PYTHONIOENCODING"] = "utf-8"
            environment()["PYTHONUTF8"] = "1"
        }

    /** Streams stdout and stderr lines as they arrive. */
    fun stream(args: List<String>, workDir: File? = null): Flow<ProcessEvent> = callbackFlow {
        log.info("run: {}", args.joinToString(" ") { if (' ' in it) "\"$it\"" else it })
        val process = builder(args, workDir).start()
        process.outputStream.close()
        send(ProcessEvent.Started(process))

        val readers = launch(Dispatchers.IO) {
            coroutineScope {
                launch { readLines(process.inputStream) { trySend(ProcessEvent.Line(it, false)) } }
                launch { readLines(process.errorStream) { trySend(ProcessEvent.Line(it, true)) } }
            }
            val code = process.waitFor()
            send(ProcessEvent.Exited(code))
            channel.close()
        }

        awaitClose {
            readers.cancel()
            if (process.isAlive) destroyTree(process)
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Killing a process (cancel) can close its pipes in the middle of a read. That must not surface as an error:
     * it would replace the cancellation, and the job would show up as failed instead of cancelled.
     */
    private fun readLines(stream: InputStream, onLine: (String) -> Unit) {
        try {
            stream.bufferedReader(StandardCharsets.UTF_8).useLines { seq -> seq.forEach(onLine) }
        } catch (e: IOException) {
            log.debug("output closed: {}", e.message)
        }
    }

    /** Runs to completion and captures output. */
    suspend fun run(args: List<String>, timeoutMs: Long = 120_000, workDir: File? = null): ProcessResult = withContext(Dispatchers.IO) {
        val process = builder(args, workDir).start()
        process.outputStream.close()
        try {
            coroutineScope {
                val out = async(Dispatchers.IO) { process.inputStream.readBytes().toString(StandardCharsets.UTF_8) }
                val err = async(Dispatchers.IO) { process.errorStream.readBytes().toString(StandardCharsets.UTF_8) }
                val finished = withTimeoutOrNull(timeoutMs) {
                    while (process.isAlive) delay(50)
                    true
                }
                if (finished == null) {
                    destroyTree(process)
                    throw ProcessTimeoutException("Timed out after ${timeoutMs / 1000}s: ${args.firstOrNull()}")
                }
                ProcessResult(process.exitValue(), out.await(), err.await())
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { destroyTree(process) }
            throw e
        }
    }

    /**
     * Asks a process to stop politely (SIGINT on Unix so yt-dlp finalizes files), then forcefully.
     */
    fun interrupt(process: Process): Boolean {
        if (!process.isAlive) return true
        if (!Os.isWindows) {
            runCatching {
                ProcessBuilder("kill", "-INT", process.pid().toString()).start().waitFor(2, TimeUnit.SECONDS)
            }
            if (process.waitFor(8, TimeUnit.SECONDS)) return true
        }
        destroyTree(process)
        return false
    }

    fun destroyTree(process: Process) {
        runCatching {
            val children = process.descendants().toList()
            children.forEach { it.destroy() }
            process.destroy()
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                children.forEach { it.destroyForcibly() }
                process.destroyForcibly()
            }
        }
    }
}

class ProcessTimeoutException(message: String) : Exception(message)
