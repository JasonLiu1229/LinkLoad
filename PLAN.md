# Grabbit — Media Downloader (Build Plan for Claude Code)

> **How to use this file:** Put it in the root of an empty project folder (as `PLAN.md`, or copy it to `CLAUDE.md` so Claude Code loads it on every session). Then tell Claude Code: *"Read PLAN.md and build the app phase by phase. Stop after each phase so I can test."*
>
> "Grabbit" is a working name. Rename it freely.

---

## 1. What we are building

A **desktop app written in Kotlin** where you paste a link from **YouTube, X/Twitter or Twitch**. The app:

1. **Detects** which platform the link comes from, and what it points to (video, short, playlist, tweet with video, tweet with images, text-only tweet, Twitch VOD, clip or live stream).
2. Shows a **preview card** (thumbnail, title, author, duration) and **only the options that make sense** for that link.
3. **Downloads and converts** the media (MP4, MOV or audio-only), showing live progress.
4. Lets you **choose where it is saved** through the native OS file/folder picker, then shows the result in an in-app file list where you can open, reveal in the file explorer, or delete.

For X/Twitter it can also:
- download the **images** of a post (original quality), and
- render the post as a **clean image card** (avatar, name, @handle, verified badge, text, media, date, likes/reposts), exported as PNG.

### Non-goals (v1)
- No accounts, no cloud, no telemetry.
- No downloading of private/age-gated/members-only content (cookies support may come later, see §12).
- No mobile build in v1 (see §12 for the Android path).

---

## 2. Tech stack (decisions already made)

| Concern | Choice | Why |
|---|---|---|
| Language | **Kotlin** (latest stable 2.x) | Requested. |
| UI | **Compose Multiplatform for Desktop** (latest stable, 1.12.x at time of writing), **Material 3** | Native-feeling desktop UI in Kotlin. Windows, macOS and Linux from one codebase. Hot reload built in. |
| Download engine | **yt-dlp** standalone binary, called as a subprocess | Handles YouTube, X/Twitter video and Twitch (VODs, clips, live). Nothing in Kotlin comes close. The standalone binary has Python bundled inside, so **users do not need Python installed**. |
| Conversion / merging | **ffmpeg** binary | Needed by yt-dlp to merge video+audio, extract audio, remux to MOV. |
| JS runtime for YouTube | **Deno** binary | Since yt-dlp 2025.11.12, YouTube needs an external JavaScript runtime to solve its challenges. Without one, many YouTube formats fail or are missing. Deno is the default yt-dlp looks for. |
| Tweet metadata + images | **FxTwitter public API** (`https://api.fxtwitter.com/2/status/{id}`) | Free JSON for public posts with no API key: text, author, avatar, media URLs, stats. Fallback: `api.vxtwitter.com`. |
| HTTP | **Ktor client** (CIO engine) + **kotlinx.serialization** | Kotlin-first. |
| Async | **kotlinx.coroutines** + `StateFlow` | Responsive UI and cancellable jobs. |
| Image loading | **Coil 3** (compose + ktor network) | Thumbnails and avatars with crossfade. |
| File/folder picker | **FileKit** (`io.github.vinceglb:filekit-dialogs-compose`) | Native OS dialogs from Compose. |
| Settings storage | **multiplatform-settings** or a small JSON file in the app data dir | Theme, default folder, default format. |
| History storage | JSON file (v1). Optionally SQLDelight later. | Keep it simple. |
| DI | Manual constructor injection (one `AppContainer`) | Small app. No framework needed. |
| Logging | `kotlin-logging` + logback, to a rolling file in the app data dir | Debugging subprocess issues. |
| Tests | `kotlin.test`, JUnit 5, `kotlinx-coroutines-test`, Compose UI test | |

**Is Python needed?** No. yt-dlp ships as a self-contained executable. Only fall back to a Python sidecar if a feature truly cannot be done otherwise (none in this plan).

**Before starting, Claude Code must check the current stable versions** of Kotlin, Compose Multiplatform, Ktor, Coil, FileKit and put them in `gradle/libs.versions.toml`. Do not invent version numbers.

### Free UI assets (all free for commercial use)
- **Font:** Inter (SIL Open Font License), Google Fonts. Optional mono font for file sizes: JetBrains Mono (OFL).
- **Icons:** Material Symbols Rounded (Apache 2.0). Use the Compose Material Symbols artifact or copy SVGs into `composeResources/drawable` as vector XML. (Note: `compose.materialIconsExtended` is pinned to an old version and deprecated, so don't use it.)
- **Platform logos:** Simple Icons (CC0) for YouTube, X and Twitch glyphs. Use them only as small source indicators, in their brand color, not as the app's own branding.
- **Empty-state illustrations:** unDraw (free, no attribution) or simple custom vector art. Recolor to the theme primary.
- **Lottie (optional):** a small success checkmark animation from LottieFiles free assets, played with the `compottie` library. Skip if it adds friction; a Compose animation is fine.

Record every third-party asset and its license in `THIRD_PARTY_NOTICES.md`.

---

## 3. User flow (the 5 steps)

```
[1 Paste link] → [2 Detect + preview] → [3 Choose options] → [4 Download + convert] → [5 Save / manage file]
```

1. **Paste link**
   - A big, centered input field ("Paste a YouTube, X or Twitch link") with a **Paste** button.
   - **Clipboard auto-detect:** when the window gains focus and the clipboard holds a supported URL that differs from the last one seen, show a subtle chip above the input: `▶ YouTube link detected — Use it`. One click fills it. Never auto-start a download.
   - Drag-and-drop of a link/text onto the window also works.
   - `Ctrl/Cmd+V` anywhere in the window pastes into the input. `Enter` submits.
2. **Detect + preview**
   - Instant (offline) detection by URL pattern → platform badge appears immediately in the input (brand-colored icon).
   - Then a metadata fetch (yt-dlp `-J` or FxTwitter) → **skeleton card with shimmer** while loading → real preview card (thumbnail, title, channel/author, duration, view count or likes).
   - Invalid / unsupported links → inline error under the field with a hint ("This doesn't look like a YouTube, X or Twitch link").
3. **Options** — contextual, see §4. Sensible defaults preselected so one click on **Download** works.
4. **Download + convert**
   - The job moves into the **Downloads** list with a progress bar, %, speed, ETA, and a stage label: `Fetching info → Downloading video → Downloading audio → Merging → Converting → Done`.
   - Cancel button on each job. Multiple jobs can run (default max 2 in parallel, setting).
5. **Save / manage**
   - Destination: by default the user's chosen default folder (first run asks once, preselects `~/Downloads/Grabbit`). A "Save to…" button next to Download opens the native folder picker for this one job.
   - After completion: toast/snackbar "Saved to …" with **Open** and **Show in folder**.
   - **Library tab:** a file-explorer-style grid/list of downloaded files (thumbnail, name, platform, format, size, date). Select one or many → Open, Show in folder, Copy path, Delete (with confirm), Re-download.

---

## 4. Platform detection & contextual options

### 4.1 URL detection (pure Kotlin, unit-tested)

Normalize first: trim, strip tracking params (`si`, `utm_*`, `feature`, `t` kept as start time), accept with/without `https://`, `www.`, `m.`.

| Platform | Hosts | Kinds |
|---|---|---|
| YouTube | `youtube.com`, `m.youtube.com`, `music.youtube.com`, `youtu.be`, `youtube-nocookie.com` | `watch?v=` → VIDEO; `/shorts/{id}` → SHORT; `/live/{id}` → LIVE/VOD; `playlist?list=` → PLAYLIST; `watch?v=…&list=…` → VIDEO_IN_PLAYLIST (ask: this video / whole playlist) |
| X/Twitter | `x.com`, `twitter.com`, `mobile.twitter.com`, `fxtwitter.com`, `vxtwitter.com`, `fixupx.com` | `/{user}/status/{id}` → POST (kind refined after metadata: VIDEO / IMAGES / GIF / TEXT / MIXED) |
| Twitch | `twitch.tv`, `m.twitch.tv`, `clips.twitch.tv` | `/videos/{id}` → VOD; `/{channel}/clip/{slug}` or `clips.twitch.tv/{slug}` → CLIP; `/{channel}` → LIVE |

Model:
```kotlin
enum class Platform { YOUTUBE, X, TWITCH }
sealed interface LinkKind { /* Video, Short, Playlist, VideoInPlaylist, Post, Vod, Clip, Live */ }
data class DetectedLink(val platform: Platform, val kind: LinkKind, val canonicalUrl: String, val id: String)
```

### 4.2 Options per link type

| Link | Options shown | Default |
|---|---|---|
| YouTube video / short / Twitch VOD / clip | **Format:** MP4 · MOV · Audio only. **Quality:** Best, 2160p, 1440p, 1080p, 720p, 480p (only those actually available, from metadata). **Audio format** (when Audio only): MP3 · M4A · Opus · WAV, with bitrate for MP3 (128/192/320). **Clip** (see §4.3). **Extras (collapsible "More"):** embed thumbnail, embed metadata, download subtitles (YouTube), maximum compatibility. | MP4, Best (capped at 1080p setting), MP3 320 |
| YouTube playlist | Same as video + "Download all (N items)" vs pick items from a checklist. Subfolder named after playlist. | All, MP4 |
| Twitch live | "Record from now" (MP4) with a Stop button; warning that it records until stopped. | — |
| X post with video/GIF | **Video:** MP4 · MOV · Audio only · GIF (for GIF posts). **Post card:** "Save as image card". | MP4 |
| X post with images | **Images:** download all (original quality, `?name=orig`), or select individual images from a thumbnail strip. **Post card.** | All images |
| X text-only post | **Post card** only (plus "Copy text"). | Post card |

### 4.3 Clipping (YouTube + Twitch) — added 2026-12-08
- A **Clip** switch under the options for any single YouTube video/Short/VOD or Twitch VOD/clip with a known duration (not playlists, live streams or GIF output).
- Timeline with a filmstrip background, **two draggable handles** (start/end) and a **draggable selection** (move the whole range); tap the track to move the nearest handle. Minimum length 1 s, values snap to 0.1 s.
- Exact **Start/End fields** (`ss`, `m:ss`, `h:mm:ss`, decimals allowed; commit on Enter/blur), **±1 s nudge** buttons, live length readout, Reset, and **Preview start in browser** (opens the source at the start time).
- **Real frames on the timeline** (not the thumbnail repeated): YouTube uses its storyboard sprite sheets from `yt-dlp -J` (`sb*` formats with `rows`/`columns`/`fragments`; the set with ~120 px tiles is picked, sheets load lazily). Twitch VODs/clips have no storyboards, so ~12 frames are grabbed with ffmpeg from the lowest-quality stream (`-ss T -i <stream> -frames:v 1`). The thumbnail stays underneath until frames arrive, and is the fallback.
- **Frame preview popup** (192×108) above the timeline showing the frame under the mouse, or at the handle being dragged ("≈" marks Twitch's approximate nearest-frame previews).
- Defaults: whole video if ≤ 60 s, otherwise 30 s starting at the link's `t=` (or 0).
- Engine: `--download-sections "*START-END"` (only that part is downloaded) + `--force-keyframes-at-cuts` when **Exact cut points** is on (default). Filename gets ` (clip 1m02s-1m30s)`. Progress comes from ffmpeg's `time=` output relative to the clip length.

---

## 5. Engine: how downloads work

### 5.1 Bundled tools (`ToolManager`)
- On first launch, check the app data dir (`%APPDATA%/Grabbit/bin`, `~/Library/Application Support/Grabbit/bin`, `~/.local/share/grabbit/bin`) for `yt-dlp`, `ffmpeg`, `ffprobe`, `deno`.
- If missing: show a friendly **Setup screen** ("Getting things ready… ~120 MB, one time") with per-tool progress, downloading the correct OS/arch build from official release sources:
  - yt-dlp: GitHub releases `yt-dlp/yt-dlp` (`yt-dlp.exe`, `yt-dlp_macos`, `yt-dlp_linux` / `yt-dlp_linux_aarch64`).
  - ffmpeg: a reputable static build per OS (e.g. BtbN builds for Windows/Linux, evermeet or the official links for macOS). Claude Code should verify current URLs.
  - deno: GitHub releases `denoland/deno` (zip per target triple).
- Verify SHA-256 where checksums are published. `chmod +x` on Unix. Remove macOS quarantine attribute.
- Also allow "Use system binaries" if they're on `PATH` (setting).
- **Auto-update yt-dlp**: platforms change constantly, so on launch (max once per day) run `yt-dlp -U` in the background; show "Updated download engine" in the status bar. Manual "Check for updates" in Settings.
- Alternative for packaging: ship the binaries inside the installer via `compose.desktop.application.nativeDistributions.appResourcesRootDir`. Start with download-on-first-run (smaller installer); keep the code path flexible.

### 5.2 Metadata
```
yt-dlp -J --no-playlist --no-warnings <url>        # single item
yt-dlp -J --flat-playlist <url>                    # playlist listing
```
Parse into a `MediaInfo` data class (title, uploader, duration, thumbnail, available heights, has audio, is_live, entries for playlists). Use `ignoreUnknownKeys = true`.

### 5.3 Download commands (built by a pure, unit-tested `YtDlpCommandBuilder`)

Always add:
```
--newline --no-colors --progress
--progress-template "download:GRABBIT|%(progress.status)s|%(progress.downloaded_bytes)s|%(progress.total_bytes)s|%(progress.total_bytes_estimate)s|%(progress.speed)s|%(progress.eta)s"
--ffmpeg-location <bin dir>
--js-runtimes deno:<path to deno>
-o "<dest>/%(title).150B [%(id)s].%(ext)s"
--windows-filenames   (on Windows)
--print after_move:filepath   # final file path on stdout, prefix a marker
```

| Choice | Flags |
|---|---|
| MP4 (max compatibility) | `-f "bv*[height<=H][vcodec^=avc1]+ba[acodec^=mp4a]/bv*[height<=H]+ba/b[height<=H]" --merge-output-format mp4` (falls back to re-encode via `--recode-video mp4` only if the merge result is not H.264/AAC and the user enabled "max compatibility") |
| MOV | Same selection, then `--remux-video mov` (H.264/AAC in MOV, plays in QuickTime/Final Cut/Premiere). If source codec is VP9/AV1, use `--recode-video mov` and warn it will take longer. |
| Audio only | `-x --audio-format mp3 --audio-quality 320K` (or `m4a`, `opus`, `wav`) |
| Embed extras | `--embed-thumbnail --embed-metadata`, subtitles `--write-subs --sub-langs en.* --embed-subs` |
| Playlist | `--yes-playlist`, `-o "<dest>/%(playlist_title)s/%(playlist_index)03d - %(title)s.%(ext)s"`, `--playlist-items 1,3,5` when a subset is chosen |
| Twitch live | `--live-from-start` off; record from now; stopping = send SIGINT (or `CTRL_BREAK` on Windows) so the file is finalized cleanly |

### 5.4 Process runner (`ProcessRunner`)
- `ProcessBuilder`, read stdout/stderr on `Dispatchers.IO`, line by line, emit a `Flow<DownloadEvent>`.
- Parse `GRABBIT|…` lines into `Progress(percent, speed, eta)`. Detect stages from lines starting with `[download] Destination:`, `[Merger]`, `[ExtractAudio]`, `[VideoRemuxer]`, `[VideoConvertor]`.
- **Cancellation:** coroutine cancellation → `process.destroy()`, then `destroyForcibly()` after 3 s, and delete `.part` files.
- Map common stderr errors to friendly messages: private video, age-restricted, geo-blocked, removed, rate-limited (HTTP 429), "Sign in to confirm you're not a bot" → suggest updating the engine / waiting. Always keep the raw log accessible behind "Show details".
- Unit-test the parser with recorded output fixtures in `src/test/resources/ytdlp/`.

### 5.5 X/Twitter (`XService`)
- `GET https://api.fxtwitter.com/2/status/{id}` (check the current FxTwitter docs for the exact v2 response shape before coding the DTOs; fall back to the v1 path `https://api.fxtwitter.com/{user}/status/{id}` or `https://api.vxtwitter.com/{user}/status/{id}` if needed).
- Extract: author name, handle, avatar URL (request a larger size), verified flag, text (with entities if provided), created_at, likes/reposts/replies/views, media list (photos with width/height, videos, GIFs), quoted post.
- **Images:** download each photo URL with `name=orig` for full resolution, save as `{handle}_{id}_{n}.jpg/png`.
- **Video/GIF:** pass the post URL to yt-dlp (it supports X). For GIF posts, offer GIF output via ffmpeg (`fps=15,scale=…:flags=lanczos,palettegen/paletteuse`) or keep MP4.
- Set a descriptive `User-Agent`. Handle 404 (deleted/private), 429 (rate limit, retry with backoff).

### 5.6 Post card renderer (`PostCardRenderer`)
Render a Compose composable **off-screen** to a PNG:
- Use `ImageComposeScene` (Compose Desktop) to render `PostCard(post, style)` at a fixed width, then `scene.render().encodeToData(EncodedImageFormat.PNG)` and write the bytes. Render at 2× scale for crispness.
- Load the avatar and media images into `ImageBitmap` **before** rendering (the scene renders one frame, so no async loading inside it).
- Card styles (user picks, live preview in a dialog):
  - **Light** (white card, light gray background)
  - **Dim** (#15202B)
  - **Black** (#000)
  - **Gradient** background (a few preset gradients) with the card floating and a soft shadow — the "pretty" export for sharing.
- Toggles: show stats (likes/reposts/views), show date, show media, rounded avatar, padding size, aspect ratio (Auto, 1:1, 4:5, 16:9).
- Include: avatar, display name, verified badge, @handle, text with links/mentions/hashtags colored, up to 4 media in the X-style grid, quoted post as a nested bordered card, timestamp ("3:42 PM · Dec 8, 2026").
- Emoji: bundle **Noto Color Emoji** (OFL) as a fallback font so emoji render the same on all OSes.
- Output filename: `{handle}_{id}_card.png`.

---

## 6. UX & visual design

**Principle:** it should feel like a polished consumer app. Anyone who has used YouTube or a social app should understand it without instructions.

### Layout
- Window min size 900×600, default 1200×780, remembers size/position.
- **Left navigation rail** (Material 3 `NavigationRail`): **Home** (paste + options), **Downloads** (active/queued/finished), **Library** (file explorer of saved files), **Settings**. Badge on Downloads with the active count.
- Home screen: large rounded paste field in the center (pill shape, 56 dp high), platform badge inside on the left, Paste/Clear buttons on the right. Below it: preview card + options panel. Below that: "Recent" strip of last 5 downloads.

### Theme
- **Light, Dark, and System** modes (Settings + a quick toggle icon in the top bar). Animate the switch with a crossfade.
- Material 3 color scheme generated from one seed color (e.g. a violet `#7C5CFF`). Provide explicit `lightColorScheme` / `darkColorScheme` tuned for contrast (WCAG AA for text).
- Platform accent colors used only on badges: YouTube red, X black/white (adapts to theme), Twitch purple.
- Shapes: 16 dp corner radius for cards, 28 dp for the paste field, 12 dp for buttons.
- Typography: Inter. Display 32 sp for the hero prompt, Title 20 sp, Body 14–16 sp.

### Feeling responsive (required)
- Every action gives feedback within **100 ms** (ripple, pressed state, or state change).
- **Skeleton shimmer** for the preview card while metadata loads; never a blank area.
- Buttons that start work show an inline spinner and disable to prevent double clicks.
- Progress bars are **determinate** when total size is known, **indeterminate** otherwise (merging, converting).
- Smooth animations: `AnimatedVisibility` for the options panel, `animateContentSize` for cards, `animateFloatAsState` for progress. Keep them 150–300 ms.
- Never block the UI thread: all IO on `Dispatchers.IO`, UI state via `StateFlow` collected with `collectAsState`.
- Long operations show a stage label in plain words ("Merging video and audio…").
- Snackbars for success/errors with actions (Open, Show in folder, Retry, Details).
- Empty states with an illustration and one-line hint (Library empty: "Your downloads will show up here").

### Keyboard & accessibility
- `Ctrl/Cmd+V` paste, `Enter` download, `Esc` clear/close dialog, `Ctrl/Cmd+,` settings, `Ctrl/Cmd+L` focus input.
- Full keyboard focus order, visible focus rings, content descriptions on icon buttons, tooltips on hover.

### Settings screen
Theme · Default download folder · Ask where to save every time (toggle) · Default format & quality · Max parallel downloads · Filename template (advanced) · Engine: version info, "Update now", "Use system binaries" · Open logs folder · About + third-party licenses.

---

## 7. Architecture

MVVM / unidirectional data flow. One Gradle module is fine for v1; keep packages clean so it can be split later.

```
grabbit/
├── build.gradle.kts
├── settings.gradle.kts
├── gradle/libs.versions.toml
├── THIRD_PARTY_NOTICES.md
├── PLAN.md  (this file)
└── src/
    ├── main/kotlin/app/grabbit/
    │   ├── Main.kt                       # application { Window { App() } }
    │   ├── AppContainer.kt               # manual DI
    │   ├── core/
    │   │   ├── link/LinkDetector.kt      # URL → DetectedLink (pure)
    │   │   ├── model/…                   # Platform, LinkKind, MediaInfo, XPost, DownloadJob, DownloadOptions
    │   │   ├── tools/ToolManager.kt      # locate/install/update yt-dlp, ffmpeg, deno
    │   │   ├── ytdlp/YtDlpCommandBuilder.kt   # options → args (pure)
    │   │   ├── ytdlp/YtDlpOutputParser.kt     # lines → events (pure)
    │   │   ├── ytdlp/YtDlpClient.kt      # metadata + download via ProcessRunner
    │   │   ├── process/ProcessRunner.kt
    │   │   ├── x/XService.kt             # FxTwitter API + image download
    │   │   ├── card/PostCardRenderer.kt  # composable → PNG
    │   │   ├── queue/DownloadManager.kt  # queue, parallelism, cancel, retry
    │   │   ├── storage/SettingsRepo.kt
    │   │   ├── storage/HistoryRepo.kt
    │   │   └── platform/OsIntegration.kt # open file, reveal in folder, clipboard, app dirs
    │   └── ui/
    │       ├── theme/ (Color.kt, Type.kt, Shape.kt, Theme.kt)
    │       ├── components/ (PasteField, PlatformBadge, PreviewCard, SkeletonCard, OptionChips, ProgressRow, EmptyState, PostCard)
    │       ├── home/ (HomeScreen, HomeViewModel)
    │       ├── downloads/ (DownloadsScreen, DownloadsViewModel)
    │       ├── library/ (LibraryScreen, LibraryViewModel)
    │       ├── settings/ (SettingsScreen, SettingsViewModel)
    │       ├── setup/ (SetupScreen — first-run tool install)
    │       └── cardeditor/ (PostCardDialog with live preview)
    ├── main/composeResources/ (fonts, drawables, icons)
    └── test/kotlin/…                     # unit tests + fixtures
```

Key state types:
```kotlin
data class DownloadJob(
    val id: String, val link: DetectedLink, val title: String, val thumbnail: String?,
    val options: DownloadOptions, val destinationDir: Path,
    val state: JobState, val progress: Float?, val speed: String?, val eta: String?,
    val stage: Stage, val outputFiles: List<Path>, val error: UserError?
)
enum class JobState { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }
```

OS integration:
- Open file: `Desktop.getDesktop().open(file)`.
- Reveal in folder: Windows `explorer /select,"path"`, macOS `open -R path`, Linux `xdg-open <parent dir>` (or DBus `org.freedesktop.FileManager1.ShowItems` when available).
- Clipboard: `LocalClipboard` / AWT `Toolkit.getDefaultToolkit().systemClipboard`.

---

## 8. Build phases (do them in order; stop after each for testing)

**Phase 0 — Scaffold**
- Compose Desktop project, version catalog with verified current versions, theme (light/dark/system), navigation rail with 4 empty screens, Inter font, app icon.
- ✅ `./gradlew run` opens a themed window; theme toggle works.

**Phase 1 — Link detection + paste UX**
- `LinkDetector` with exhaustive unit tests (≥ 40 URL cases incl. edge cases and junk).
- Paste field, platform badge, clipboard auto-detect chip, drag-and-drop, keyboard shortcuts, validation errors.
- ✅ Pasting any supported link shows the right badge instantly; tests pass.

**Phase 2 — Tools setup**
- `ToolManager`, Setup screen with progress, system-binary fallback, yt-dlp self-update.
- ✅ Fresh app data dir → setup downloads tools → `yt-dlp --version`, `ffmpeg -version`, `deno --version` succeed.

**Phase 3 — Metadata + preview**
- `YtDlpClient.fetchInfo`, `XService.fetchPost`, skeleton → preview card, available qualities.
- ✅ YouTube video, Short, playlist, Twitch VOD/clip, X post all show correct previews.

**Phase 4 — Downloads (YouTube + Twitch)**
- Command builder (unit-tested), process runner, output parser (fixture-tested), `DownloadManager` with queue/parallel/cancel/retry, Downloads screen with live progress and stages, folder picker, completion snackbar with Open / Show in folder.
- ✅ MP4, MOV, MP3/M4A downloads work for YouTube and Twitch; cancel cleans up partial files.

**Phase 5 — X/Twitter**
- Video/GIF via yt-dlp; images via FxTwitter (orig quality, select subset).
- ✅ Video post, 4-image post, GIF post all download correctly.

**Phase 6 — Post card**
- `PostCard` composable, styles, editor dialog with live preview, off-screen PNG export.
- ✅ Exported PNG looks identical to the preview at 2×, emoji render, long text wraps, quoted post renders.

**Phase 7 — Library + history + settings**
- History persistence, Library grid/list with multi-select actions, file-exists check (mark missing files), all settings wired.
- ✅ Restarting the app keeps history and settings.

**Phase 8 — Polish & package**
- Animations pass, empty states, error copy, accessibility pass, logs.
- Packaging with `nativeDistributions`: MSI (Windows), DMG (macOS), DEB/AppImage (Linux). App icon per OS.
- ✅ Installer builds on the current OS; app runs from the installed location.

---

## 9. Testing checklist (manual)

- [ ] YouTube: normal video, Short, 4K video, playlist (all + subset), video-in-playlist link, `youtu.be` link with `?si=` param, music.youtube.com link, live/premiere (graceful message).
- [ ] Twitch: VOD, clip (both URL forms), live channel record + stop.
- [ ] X: video post, multi-image post, GIF post, text-only post, quoted post, deleted post (error), `x.com` and `twitter.com` and `fxtwitter.com` forms.
- [ ] MOV opens in QuickTime (macOS) / default player; MP4 plays everywhere; MP3 has embedded cover art.
- [ ] Cancel mid-download, retry after failure, two downloads in parallel, app close during download (ask to confirm).
- [ ] Filenames with emoji/slashes/very long titles save correctly on Windows.
- [ ] Dark/light/system switching while a download runs.
- [ ] No network → clear error; engine update failing → app still works.

---

## 10. Error messages (friendly copy)

| Situation | Message |
|---|---|
| Unsupported link | "That link isn't from YouTube, X or Twitch." |
| Private / deleted | "This video is private or was removed." |
| Age-restricted / members-only | "This one needs a signed-in account, which Grabbit doesn't support yet." |
| Geo-blocked | "This video isn't available in your region." |
| Bot check / 403 / 429 | "YouTube is slowing us down. Try again in a few minutes, or update the engine in Settings." + Update button |
| Disk full / no permission | "Couldn't save to this folder. Pick another location." + Choose folder |
| Tools missing | "Download engine missing." + Repair button |

Always offer **Details** (raw log) and **Retry**.

---

## 11. Legal & responsible use (show in About + first run)
- Show a short notice: "Only download content you own or have permission to download. Respect each platform's Terms of Service and copyright."
- Don't implement DRM circumvention. Don't add features to bypass paywalls or members-only content.
- yt-dlp is Unlicense; ffmpeg is LGPL/GPL depending on build (download it at runtime rather than redistributing, or include its license and source offer if bundled); Deno is MIT; FxTwitter is a third-party service that may change or go down — handle failures gracefully.

---

## 12. Later ideas (not v1)
- **Android version:** Compose Multiplatform shares UI code; engine via the `youtubedl-android` library (yt-dlp + ffmpeg on Android) and the share sheet as the main entry point ("Share → Grabbit").
- ~~Trim (start/end) before saving~~ → done as **Clipping** (§4.3).
- Browser cookies (`--cookies-from-browser`) as an opt-in for age-restricted content the user can access.
- More sites: yt-dlp supports hundreds (Instagram, TikTok, Reddit, SoundCloud…) — the detector can fall back to "Other site (try anyway)".
- Global hotkey / tray icon: "download clipboard link".
- Thread-to-image (render a whole X thread as one tall card).

---

## 13. Instructions for Claude Code (read every session)

1. Work **phase by phase** (§8). At the end of each phase: run the tests, run the app, summarize what to test manually, then stop.
2. **Verify current versions and APIs** (Compose Multiplatform, Ktor, Coil, FileKit, yt-dlp flags, FxTwitter response shape) by checking official docs/releases before writing code that depends on them. Don't guess.
3. Keep pure logic (`LinkDetector`, `YtDlpCommandBuilder`, `YtDlpOutputParser`, filename sanitizing) free of IO and fully unit-tested.
4. Never block the UI thread. All subprocess and network work in coroutines on `Dispatchers.IO`, cancellable.
5. Never build shell strings: pass args as a `List<String>` to `ProcessBuilder` (prevents injection from URLs/titles).
6. Every screen must have loading, empty, error, and success states.
7. Keep this file updated: tick off finished phases, note decisions that changed and why, in a "Progress log" section at the bottom.

---

## Progress log

### 2026-12-08 — v1 built (all phases 0–8 written)
Name: the app ships as **LinkLoad** (repo name) instead of the working name "Grabbit"; package `app.linkload`, data dir `LinkLoad`/`linkload`.

- [x] Phase 0 — Scaffold: Gradle wrapper 8.14.4 (bumped from 8.14.3: build required ≥ 8.14.4), version catalog, Inter + JetBrains Mono, app icon (PNG/ICO/ICNS), light/dark/system theme with animated switch, nav rail.
- [x] Phase 1 — `LinkDetector` + tests (50+ cases), paste field, platform badge, clipboard chip, drag-and-drop, shortcuts.
- [x] Phase 2 — `ToolManager` (yt-dlp with SHA-256 check, ffmpeg, deno with SHA-256 check), Setup screen, system-binary mode, daily `yt-dlp -U`, Repair.
- [x] Phase 3 — `yt-dlp -J` metadata (`MediaInfoParser`), FxTwitter v2 → v1 → vxTwitter (`XPostParser`), skeleton → preview.
- [x] Phase 4 — `YtDlpCommandBuilder`, `ProcessRunner`, `YtDlpOutputParser`, `DownloadManager` (queue, parallel limit, cancel + partial cleanup, retry, live stop & remux), Downloads screen, toasts with Open / Show in folder.
- [x] Phase 5 — X video/GIF via yt-dlp (GIF via ffmpeg palette), images at `name=orig` with selection.
- [x] Phase 6 — `PostCard` (Light/Dim/Black/Gradient, toggles, padding, aspect), live editor, off-screen 2× PNG via `ImageComposeScene`.
- [x] Phase 7 — history + settings JSON (atomic writes), Library grid/list, search, platform filter, multi-select, missing-file badges, delete (files or list only), re-download.
- [x] Phase 8 — empty states, error copy, tooltips/content descriptions, logs (logback rolling file), packaging config (MSI/DMG/DEB/AppImage).
- [x] Extra — Clipping for YouTube & Twitch (§4.3), with real frames on the timeline (storyboards / ffmpeg grabs) and a hover/drag frame preview.

**Verified so far:** 104 unit/integration tests pass for all non-UI code (link detection, command builder, output parser, JSON parsers, formatting, and the real `DownloadManager` + `ProcessRunner` against a fake engine). These were compiled and run with the Kotlin compiler only, because the build environment had no access to Maven Central. **The Compose UI has not been compiled yet:** run `./gradlew run` and fix any API drift first.

**Versions** (checked against official release pages on 2026-12-08): Kotlin 2.4.21 · Compose Multiplatform 1.12.2 · Material3 1.12.0-alpha03 · kotlinx.coroutines 1.11.0 · kotlinx.serialization 1.13.0 · Ktor 3.6.1 · Coil 3.6.3 · FileKit 0.17.1 · Logback 1.6.8 · JUnit 6.1.3.

**Decisions that changed vs. this plan (and why)**
- **HTTP**: FxTwitter calls and tool downloads use the JDK's `java.net.http` client (no Ktor API in our code); Ktor CIO is only on the classpath as Coil's network engine. Fewer moving parts, and the engine code is testable without Compose.
- **No kotlin-logging**: plain SLF4J + Logback.
- **Toasts instead of M3 Snackbar**: we need several actions per message (Open + Show in folder, Details + Retry).
- **Final file paths** come from `--print-to-file after_move:filepath <tmp>` instead of `--print` (which implies `--quiet` and would hide the progress/stage lines).
- **Live stop**: Unix sends SIGINT; Windows can't, so the process tree is stopped and the MPEG-TS recording (`--hls-use-mpegts --no-part`) is remuxed to MP4 with ffmpeg. The raw file is kept if remuxing fails.
- **MP4/MOV max-compatibility** merges to MKV first, then `--recode-video` to H.264/AAC, so the converter always runs.
- **Emoji**: no bundled Noto Color Emoji (10 MB). Skia falls back to the system emoji font (Segoe UI Emoji / Apple Color Emoji / Noto on Linux).
- **Platform badges** are brand-colored dots with the platform name rather than the companies' logos.
- **ffmpeg sources**: yt-dlp's own FFmpeg builds for Windows/Linux (BtbN as fallback), martin-riedl.de for macOS (evermeet as fallback).

### 2026-12-08 — Instagram + TikTok
- New platforms `INSTAGRAM` (Reels `/reel/` `/reels/`, posts `/p/` incl. `/{user}/reel|p/`, IGTV `/tv/`, Stories `/stories/{user}/{id}`, hosts instagram.com, instagr.am, ddinstagram.com) and `TIKTOK` (`/@user/video/{id}`, `/@user/photo/{id}` slideshows, `vm.`/`vt.tiktok.com` and `/t/` short links, `m.tiktok.com/v/{id}.html`, `/embed/v2/{id}`). YouTube Shorts were already supported.
- Instagram carousels are fetched with `--yes-playlist` and reuse the playlist picker; clipping now also works for Reels/TikToks.
- **Browser sign-in** (Settings → Sign-in): yt-dlp `--cookies-from-browser <browser>`, used for Instagram/TikTok only unless "also use for YouTube, X and Twitch" is on. Instagram generally requires it. On Windows, Chrome 127+ app-bound cookie encryption makes Chromium browsers fail, so the UI recommends Firefox.
- New friendly errors: `COOKIES` (couldn't read browser sign-in), `ENGINE_OUTDATED` (e.g. impersonation errors → update engine), `NO_VIDEO` (photo-only posts). `NEEDS_ACCOUNT` now points to the sign-in setting; Home and Downloads show a "Sign-in settings" button.
- Known gaps: Instagram photo posts and TikTok slides (images) aren't downloadable through yt-dlp; candidate: add gallery-dl as an optional tool.

### 2026-12-08 — Accounts tab, photos, Drive, updater, SponsorBlock
- **Accounts tab** replaces Settings → Sign-in. "Connect" exports the site's cookies once from a chosen browser (`yt-dlp --cookies-from-browser B --cookies tmp` against a dummy URL), keeps only that site's domains, and checks for its login cookie (e.g. Instagram `sessionid`, X `auth_token`). Stored per site in the data dir (`accounts/{platform}.cookies.txt`, owner-only); downloads pass `--cookies FILE`. Importing a cookies.txt also works.
- **Photos via gallery-dl** (optional tool, auto-installed on Windows/Linux in the background): Instagram photo posts/carousels and TikTok slideshows get a grid picker; `DownloadRequest.Gallery` with `--range`.
- **Separate parallel pools**: `maxParallel` (videos) and `maxParallelPhotos` (photos: X images + gallery jobs, default 6).
- **Google Drive**: OAuth installed-app flow (PKCE + loopback), `drive.file` scope, resumable upload; auto-upload after each download or per item from the Library. Needs the user's own Desktop OAuth client.
- **Updater**: GitHub Releases `latest`; Windows downloads the `.msi` and runs `msiexec /passive`, then quits; other OSes open the download. Version comes from `-PappVersion` → generated `linkload-version.txt`. Release workflow builds all three installers on tags.
- Version bumped to **1.1.0** (default `appVersion` in build.gradle.kts).
- **SponsorBlock**: `--sponsorblock-remove sponsor,selfpromo,interaction` for full YouTube videos (not clips, lives or GIFs).

### 2026-12-27 — Shrinking + Incognito
- `Processing` (shrink level, target MB, H.265, incognito) hangs off every `DownloadRequest`; defaults live in `Settings.processing`.
- **Work folder**: when either is on, a job downloads into a hidden `.linkload-<id>` folder in the destination and only finished files are moved out. This avoids name clashes (Incognito names have no ID), re-shrinking an existing file, and leaving uncleaned files after a cancel.
- **Shrink** re-encodes (metadata is only a few KB, so there is no other way to save much): x264/x265 CRF, or two-pass for a target size. One encode at a time. HDR sources always use 10-bit HEVC. Live recordings aren't shrunk automatically.
- **Incognito** is a stream copy without tags, chapters, cover art, data tracks and H.264 SEI, checked with ffprobe afterwards. Images are filtered block by block with keep-lists. If cleaning fails the file is kept, but the job shows a warning and isn't labelled Incognito.
- `DownloadRequest.LocalFiles` runs the same steps on library files and saves a copy.
- **Fixed**: cancelling could show up as "failed" (about 4% of the time) because a closed pipe's IOException replaced the cancellation in `ProcessRunner.stream`.

### 2026-12-27 — Design pass, step 1: consistency and accessibility
- Spec (Apple HIG as the base; spacing from Fluent, Atlassian and Carbon) lives in `ui/theme/Tokens.kt`: `Space` 4/8/12/16/24/32/48, `Corner` 8/12/16/28 + pill, `PageWidth` 880, `AppColors`. `DesignTokensTest` fails on one-off values.
- Smallest text is 12. Text and status icons aim for 4.5:1 contrast, control outlines for 3:1. Toasts with a button stay at least 6 s.
- Settings and Accounts are centered at the same width as Home; Library and Downloads use the full window.

### 2026-12-27 — Design pass, step 2: Home layout
- From about 1200 dp of window width, a loaded link shows two columns: preview, clip editor, pickers and Recent on the left; choices in a card on the right with Download fixed at its bottom. Below that: one column with a fixed bar (summary, Save to, Download).
- `OptionsPart` decides which options go where, so both layouts share the same code. The paste field keeps its place in the tree so it doesn't lose focus when the layout switches.
- Recent has a Hide button (with Undo) and a switch in Settings → Appearance (`showRecent`).

### 2026-12-27 — Design pass, step 3: review from screenshots (Home, Downloads, Library)
- Windows title bar follows the app theme (`TitleBar`, DwmSetWindowAttribute through JNA, the version FileKit already ships).
- Chips no longer reserve 48 dp of height, so wrapped rows sit 8 dp apart. Library filters use the same chips and wrap in small windows.
- Library cards: hover follows the rounded corners, the format label has a full line, the actions button is three dots.
- The clipboard suggestion goes away once that link is in the field. A failed download only pops up when you aren't on Downloads.
- One column: Clip and pickers directly under the preview, then all choices.
- Second round (Settings, Accounts, Library list): `Modifier.clickableRow` for every switch row (rounded hover, 48 dp), chips without the hover shadow, buttons inside the paste field use the normal cursor, list rows show the full format label, Settings cards have the same border as other cards, post text without X's own media link.
- Still to review: Setup and dialogs.
- Clip editor reviewed: on short clips of long videos the two handles covered each other; now they stay side by side.

### 2026-12-27 — X downloads
- X now and then refuses yt-dlp for a while (403/429), then works again. When that happens the job uses the direct video link from FxTwitter (`runWithFallback`), still through yt-dlp so format, shrinking and Incognito work the same. The quality cap can't be applied to a direct link.
- The log now has the original error line of every failed job, and 403 has its own message.

**To do next**
1. `./gradlew run` on Windows/macOS/Linux and fix compile errors from Compose/FileKit API drift, if any.
2. Work through the manual checklist in §9, especially clipping on a long YouTube video and a Twitch VOD.
3. `./gradlew packageDistributionForCurrentOS` and test the installed app.
