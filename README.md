# LinkLoad

A desktop app (Kotlin + Compose Multiplatform) for saving media from **YouTube, X/Twitter and Twitch**.
Paste a link, see a preview, pick a format, and LinkLoad downloads and converts it.

- **YouTube**: videos, Shorts, live/VOD, playlists (all or picked items), as MP4, MOV or audio (MP3, M4A, Opus, WAV)
- **Twitch**: VODs, clips, and live channels (record from now, then stop and save)
- **X**: video and GIF posts, original-quality images (all or selected), and **post cards** (a clean PNG of the post in Light, Dim, Black or Gradient styles)
- **Clipping** for YouTube and Twitch: drag two handles on a timeline (or drag the whole selection), type exact times, or nudge by ±1 s. Only the chosen part is downloaded.
- Live progress, cancel and retry, parallel downloads, a library of everything you saved, light/dark/system themes

## Run it

Requirements: a JDK 17+ to run Gradle (JDK 21 is downloaded automatically for the build if missing).

```bash
./gradlew run          # macOS / Linux
gradlew.bat run        # Windows
```

On first launch LinkLoad downloads its engine (yt-dlp, ffmpeg, deno, ~150 MB, one time) into:

- Windows `%APPDATA%\LinkLoad\bin`
- macOS `~/Library/Application Support/LinkLoad/bin`
- Linux `~/.local/share/linkload/bin`

You can also choose **Use tools from my PATH** if you already have yt-dlp and ffmpeg installed.

## Tests

```bash
./gradlew test
```

Unit tests cover link detection (50+ URL cases), yt-dlp command building (including clips), output parsing
(fixtures in `src/test/resources/ytdlp`), yt-dlp/FxTwitter JSON parsing, formatting, and an end-to-end run of the
download queue against a fake engine (cancel, cleanup, retry, parallel limit; Unix only).

## Installers

```bash
./gradlew packageDistributionForCurrentOS   # MSI on Windows, DMG on macOS, DEB on Linux
./gradlew packageAppImage                   # Linux AppImage-style folder
```

Output goes to `build/compose/binaries/main/`.

## Keyboard shortcuts

| Keys | Action |
|---|---|
| Ctrl/Cmd + V (anywhere) | Paste a link |
| Enter | Download |
| Esc | Clear the link / close a dialog |
| Ctrl/Cmd + L | Focus the link field |
| Ctrl/Cmd + , | Settings |

## Project layout

```
src/main/kotlin/app/linkload/
  Main.kt, App.kt, AppContainer.kt      window, navigation, wiring
  core/link        LinkDetector (pure, tested)
  core/ytdlp       command builder, output parser, metadata parser, error mapping (pure, tested)
  core/x           FxTwitter/vxTwitter client and parser
  core/tools       ToolManager: install/update yt-dlp, ffmpeg, deno
  core/process     ProcessRunner (args as a list, never a shell string)
  core/queue       DownloadManager (queue, parallelism, cancel, retry, live stop)
  core/storage     settings + history (JSON files in the app data folder)
  ui/              theme, components (incl. ClipEditor), home, downloads, library, settings, setup, card
```

See `PLAN.md` for the full design and the progress log.

## Responsible use

Only download content you own or have permission to download. Respect each platform's Terms of Service and copyright.
