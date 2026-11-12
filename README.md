# Snag

A small Android video and audio downloader built on [yt-dlp](https://github.com/yt-dlp/yt-dlp) through [youtubedl-android](https://github.com/yausername/youtubedl-android).

- **Package ID:** `com.snagapp.downloader`
- **Saves to:** `Download/Snag`

## Features

- **Share-to-download sheet.** Share a link to Snag (or set Snag as the external downloader in a YouTube app's download settings) and a sheet opens over the current app: **Video** or **Audio**, plus **Export size** for video. With *Display over other apps* on, the sheet is drawn as an overlay (no app window opens, so nothing flashes around it); otherwise it opens in its own window.
- **Export sizes:** Original, 10, 20, 50, 100, 500 MB. Original keeps the best download as-is. A size re-encodes to MP4 (H.264 Main, yuv420p, max 30 fps, AAC-LC stereo, `+faststart`) that fits the size. Audio stays at 192 kbps unless that would push the video below 240p, then 128 kbps. Resolution is chosen from bits per pixel, so it drops before the picture turns blocky.
- **Audio downloads** are saved as M4A (AAC, 192 kbps).
- **Original audio track.** yt-dlp's `lang` sort field is always ranked first, so the original language wins over dubbed or AI-translated tracks.
- **Floating download icon** over other apps while downloading. The ring shows the average progress of all active downloads (for exports, downloading is the first half and converting the second, read from ffmpeg's `-progress` output); a badge shows how many are in progress. When downloads finish it turns green with a check mark for a few seconds, then goes back to the download arrow. Any tap opens the downloads panel, which is drawn as an overlay too, so it slides up over the current app with no app window opening (tap outside, press back or swipe it down to close); the icon moves up with the panel and sits on its top edge while it's open, and tapping it then closes the panel. It rests near the bottom-right corner and hides while a video is full screen (Android 11+); drag to move, drag to the very bottom to dismiss. Needs **Display over other apps**; Snag guides you through turning it on.
- **yt-dlp stays current.** Snag checks for a yt-dlp update (nightly) at app start, every time a link is shared (the Download button reads "Updating yt-dlp…" until the check finishes), and before every download. A check in the last 10 minutes counts, so queuing several videos doesn't re-check each.
- **Downloads list.** Tap a finished download to play it in your default video or music player (the share button is on the right); tap a failed one to copy its error. The folder button opens `Download/Snag` in your file manager (or Android's Downloads view if your file manager can't open folders directly).
- **No download notifications.** Android requires one notice for the background download service; without notification permission it only appears in the Task Manager.

## Install notes

The floating icon needs **Display over other apps**. Snag shows a setup guide (on the first download, and as a card on the main screen until it's done) with buttons that open the right Android screens. On Android 13+ the guide has three steps: try the **Display over other apps** switch (Android may block it, which makes the next option appear), **Allow restricted settings** (App info → ⋮), then turn the switch on.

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
