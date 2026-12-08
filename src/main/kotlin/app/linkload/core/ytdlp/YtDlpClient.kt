package app.linkload.core.ytdlp

import app.linkload.core.model.DetectedLink
import app.linkload.core.model.ErrorKind
import app.linkload.core.model.MediaInfo
import app.linkload.core.model.UserError
import app.linkload.core.process.ProcessRunner
import app.linkload.core.process.ProcessTimeoutException
import app.linkload.core.tools.ToolManager

class UserFacingException(val error: UserError) : Exception(error.message)

/** Metadata lookups through yt-dlp. Downloads are driven by the DownloadManager. */
class YtDlpClient(
    private val tools: ToolManager,
    /** Private cookies file for a link's site (from Accounts), or null. */
    private val cookiesFor: (DetectedLink) -> String? = { null },
) {

    suspend fun fetchInfo(link: DetectedLink): MediaInfo {
        val paths = tools.paths
            ?: throw UserFacingException(UserError(ErrorKind.TOOLS_MISSING, ErrorMapper.messageFor(ErrorKind.TOOLS_MISSING)))
        val args = YtDlpCommandBuilder.metadataArgs(link, paths, cookiesFor(link))
        val result = try {
            ProcessRunner.run(args, timeoutMs = 90_000)
        } catch (e: ProcessTimeoutException) {
            throw UserFacingException(UserError(ErrorKind.NETWORK, "The site took too long to answer. Try again.", e.message))
        }
        if (result.exitCode != 0 || result.stdout.isBlank()) {
            val errLines = result.stderr.lines().filter { it.startsWith("ERROR:") }.map { it.removePrefix("ERROR:").trim() }
            throw UserFacingException(ErrorMapper.fromYtDlp(errLines, result.stderr.lines()))
        }
        return try {
            MediaInfoParser.parse(result.stdout)
        } catch (e: Exception) {
            throw UserFacingException(UserError(ErrorKind.UNKNOWN, "Couldn't read the video's details.", e.message))
        }
    }
}
