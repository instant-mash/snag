# Snag

A small Android video and audio downloader built on [yt-dlp](https://github.com/yt-dlp/yt-dlp) through [youtubedl-android](https://github.com/yausername/youtubedl-android).

- **Package ID:** `com.snagapp.downloader`
- **Saves to:** `Download/Snag`

## Features

- **Share-to-download sheet.** Share a link to Snag (or set Snag as the external downloader in a YouTube app's download settings) and a sheet opens over the current app: **Video** or **Audio**, plus **Export size** for video.
- **Export sizes:** Original, 10, 20, 50, 100, 500 MB. Original keeps the best download as-is. A size re-encodes to MP4 (H.264 Main, yuv420p, max 30 fps, AAC-LC stereo, `+faststart`) that fits the size. Audio stays at 192 kbps unless that would push the video below 240p, then 128 kbps. Resolution is chosen from bits per pixel, so it drops before the picture turns blocky.
- **Audio downloads** are saved as M4A (AAC, 192 kbps).
- **Original audio track.** yt-dlp's `lang` sort field is always ranked first, so the original language wins over dubbed or AI-translated tracks.
- **Floating download icon** over other apps while downloading. The ring shows the average progress of all active downloads (for exports, downloading is the first half and converting the second, read from ffmpeg's `-progress` output); a badge shows how many are in progress. Tap it to see the downloads sheet; when done, tap to share the file. Drag to move, drag to the bottom to dismiss. Needs **Display over other apps**; Snag guides you through turning it on.
- **yt-dlp stays current.** Snag updates yt-dlp (nightly) as soon as it's installed and then daily: at app start, in the download sheet (with toasts), and before every download, which never runs until a due update has finished. The main screen shows the installed version and an **Update now** button.
- **No download notifications.** Android requires one notice for the background download service; without notification permission it only appears in the Task Manager.

## Install notes

The floating icon needs **Display over other apps**. Snag shows a setup guide (on the first download, and as a card on the main screen until it's done) with buttons that open the right Android screens. On Android 13+, the guide's first step is **Allow restricted settings** (App info → ⋮), which Android requires for some installed APKs; the second turns on **Display over other apps**.

## Building

GitHub Actions builds signed APKs when a `v*` tag is pushed and publishes them as a release. You can also start a test build from **Actions → Build Snag → Run workflow**.

Add these repository secrets (**Settings → Secrets and variables → Actions**):

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | Your `release.jks`, base64-encoded |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias |
| `KEY_PASSWORD` | Key password |

Releases: run `release.ps1` from the repo folder. It applies the newest `snag-files*.zip` from Downloads, bumps the version from your GitHub tags, commits, tags and pushes.

```
powershell -ExecutionPolicy Bypass -File .\release.ps1 -Message "What changed"
```

Options: `-Bump minor|major`, `-NoZip`, `-Force` (release even if nothing changed), `-Overwrite` (rebuild the latest version).

Locally: open the folder in Android Studio and build the `release` or `debug` variant (JDK 17+).

## License

GPL-3.0 (see `LICENSE`). youtubedl-android, which Snag builds on, is GPL-3.0.
