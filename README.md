# LinkLoad

A desktop app (Kotlin + Compose Multiplatform) for saving media from **YouTube, X/Twitter, Twitch, Instagram and TikTok**.
Paste a link, see a preview, pick a format, and LinkLoad downloads and converts it.

- **YouTube**: videos, Shorts, live/VOD, playlists (all or picked items), as MP4, MOV or audio (MP3, M4A, Opus, WAV)
- **Twitch**: VODs, clips, and live channels (record from now, then stop and save)
- **X**: video and GIF posts, original-quality images (all or selected), and **post cards** (a clean PNG of the post in Light, Dim, Black or Gradient styles)
- **Instagram**: Reels, video and photo posts (carousels: all or picked items), IGTV, Stories. Needs a connected account (Accounts tab; Firefox works best on Windows)
- **TikTok**: videos (full and short `vm.`/`vt.` links) and photo slideshows (pictures + sound)
- **Accounts tab**: connect Instagram, TikTok, X, YouTube and Twitch from a browser you're signed in to (or import a cookies.txt), and connect **Google Drive** to upload finished downloads automatically or from the Library
- **Photos** go through gallery-dl (downloaded automatically on Windows/Linux, `brew install gallery-dl` on macOS) and have their **own parallel limit** (Settings → Downloads), separate from videos
- **SponsorBlock**: YouTube sponsor, self-promo and "subscribe" segments are cut out automatically (toggle in Settings or per download)
- **Self-updater**: checks GitHub Releases at startup; on Windows it downloads and runs the new installer
- **Clipping** for YouTube, Twitch, Instagram and TikTok videos: drag two handles on a timeline (or drag the whole selection), type exact times, or nudge by ±1 s. Only the chosen part is downloaded.
- **Make files smaller**: Balanced (same resolution), Smallest (up to 720p/30 fps) or Fit a size (e.g. under 10 MB), optionally with H.265. A result that isn't clearly smaller is thrown away and the original kept.
- **Incognito**: removes metadata, source links, dates, location, cover art and the ID in the file name, without re-encoding, then reads the file back to check. Works on videos, audio and photos (JPEG, PNG, WebP, GIF). It can't remove visible watermarks or anything hidden in the picture itself.
- Both can be set per download, as a default in Settings, or used on files already in the Library (saves a copy)
- Live progress, cancel and retry, parallel downloads, a library of everything you saved, light/dark/system themes

## Run it

Requirements: a JDK 17+ to run Gradle (JDK 21 is downloaded automatically for the build if missing).

```bash
./gradlew run          # macOS / Linux
gradlew.bat run        # Windows
```

On first launch LinkLoad downloads its engine (yt-dlp, ffmpeg, deno, ~250 MB, one time) into:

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

### Releasing an update
Push a tag like `v1.1.0`. The workflow in `.github/workflows/release.yml` builds the MSI/DMG/DEB with that version
and publishes a GitHub Release, which the app's updater picks up. Locally: `./gradlew packageReleaseMsi -PappVersion=1.1.0`.

### Google Drive setup
Drive needs your own free OAuth client: Google Cloud Console → enable the Drive API → OAuth consent screen (add yourself
as a test user) → Credentials → *Create OAuth client ID* → **Desktop app**. Paste the client ID and secret into the
Accounts tab. LinkLoad only asks for the `drive.file` scope, so it can only see files it uploaded.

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
  core/media       shrinking and Incognito (ffmpeg arguments, probe, image cleaner, processor)
  core/storage     settings + history (JSON files in the app data folder)
  ui/              theme, components (incl. ClipEditor), home, downloads, library, settings, setup, card
```

See `PLAN.md` for the full design and the progress log.

## Responsible use

Only download content you own or have permission to download. Respect each platform's Terms of Service and copyright.
