# Third-party notices

LinkLoad is built on the following open-source software and free assets.

## Bundled in the app

| Component | License | Source |
|---|---|---|
| Inter font (Regular, Medium, SemiBold, Bold) | SIL Open Font License 1.1 | https://github.com/rsms/inter |
| JetBrains Mono font (Regular) | SIL Open Font License 1.1 | https://github.com/JetBrains/JetBrainsMono |
| Material Icons / Material Symbols path data (in `AppIcons`) | Apache License 2.0 | https://github.com/google/material-design-icons |
| Kotlin, kotlinx.coroutines, kotlinx.serialization | Apache License 2.0 | https://github.com/JetBrains/kotlin |
| Compose Multiplatform, Material 3 | Apache License 2.0 | https://github.com/JetBrains/compose-multiplatform |
| Ktor client | Apache License 2.0 | https://github.com/ktorio/ktor |
| Coil 3 | Apache License 2.0 | https://github.com/coil-kt/coil |
| FileKit | MIT License | https://github.com/vinceglb/FileKit |
| Logback | EPL 2.0 / LGPL 2.1 | https://github.com/qos-ch/logback |
| SLF4J | MIT License | https://github.com/qos-ch/slf4j |

The app icon and the verified-seal and empty-state artwork are original to LinkLoad.
Platform badges use plain colored dots with the platform name, not the platforms' logos.

## Downloaded at first run (not redistributed with the installer)

| Tool | License | Source |
|---|---|---|
| yt-dlp | The Unlicense | https://github.com/yt-dlp/yt-dlp |
| FFmpeg / FFprobe (GPL builds) | GPL v3 (build includes GPL components such as libx264) | Windows/Linux: https://github.com/yt-dlp/FFmpeg-Builds (fallback https://github.com/BtbN/FFmpeg-Builds) · macOS: https://ffmpeg.martin-riedl.de (fallback https://evermeet.cx/ffmpeg/) |
| Deno | MIT License | https://github.com/denoland/deno |
| gallery-dl (photos; optional) | GPL v2 | https://github.com/mikf/gallery-dl (binaries from https://codeberg.org/mikf/gallery-dl) |

FFmpeg is fetched from its publishers at runtime instead of being shipped inside LinkLoad. If you bundle it in an
installer, include its license and a source offer.

## Online services

| Service | Notes |
|---|---|
| FxTwitter API (`api.fxtwitter.com`) | Third-party service for public X post data. It may change or go offline; LinkLoad falls back to vxTwitter and shows a friendly error. https://github.com/FxEmbed/FxEmbed |
| vxTwitter API (`api.vxtwitter.com`) | Fallback for X post data. https://github.com/dylanpdx/BetterTwitFix |
| SponsorBlock (`sponsor.ajay.app`, via yt-dlp) | Community-submitted segment data, CC BY-NC-SA 4.0. https://sponsor.ajay.app |
| Google Drive API | Only when you connect Drive with your own OAuth client; scope `drive.file`. |
| GitHub Releases API | Checks for new LinkLoad versions. |

## Responsible use

Only download content you own or have permission to download. Respect each platform's Terms of Service and copyright.
LinkLoad does not circumvent DRM, paywalls or members-only restrictions.
