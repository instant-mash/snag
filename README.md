<p align="center">
  <img src="docs/images/icon.png" width="112" alt="Snag icon">
</p>

<h1 align="center">Snag</h1>

<p align="center">
  A simple Android downloader for YouTube videos and audio, made to work alongside YouTube ReVanced.
</p>

<p align="center">
  <img src="docs/images/share-sheet.png" width="240" alt="Download sheet over a video app">
  <img src="docs/images/bubble.png" width="240" alt="Floating download bubble showing progress">
  <img src="docs/images/downloads.png" width="240" alt="Downloads panel">
</p>
<p align="center"><sub>Mockups of Snag's screens over a video app.</sub></p>

## Features

- **Download from the app you're in.** Share a video to Snag, or set Snag as YouTube ReVanced's external downloader, and a small sheet slides up over YouTube. Pick **Video** or **Audio** and tap **Download**.
- **Videos that fit where you're sending them.** Choose a size (10, 20, 50, 100 or 500 MB) and Snag shrinks the video to fit, lowering the resolution before the picture gets blocky. Exports are MP4 files that play nearly everywhere, including messaging apps and Discord. Choose **Original** to keep the full-quality download instead.
- **Audio comes first.** Exports never drop the audio below 128 kbps, because bad audio is worse than bad video. Audio-only downloads are saved as M4A.
- **The original language.** Snag picks a video's original audio track over dubbed or AI-translated ones.
- **A floating progress bubble.** While downloads run, a small bubble over YouTube shows their progress, then a check mark when they're done. Tap it to see your downloads without leaving YouTube. It gets out of the way when you leave YouTube or watch full screen.
- **Keeps working.** Snag keeps its download engine ([yt-dlp](https://github.com/yt-dlp/yt-dlp)) up to date in the background, so YouTube changes don't break it for long.
- **Your downloads in one place.** Files are saved to `Download/Snag`. Tap one to play it, share it from the list, or open the folder.

## Install

Download the latest APK from [Releases](https://github.com/instant-mash/snag/releases):

- **arm64-v8a:** smaller; for nearly all modern phones.
- **universal:** works on any device; use this if the other one won't install.

## Setting up the bubble

The bubble needs Android's **Display over other apps** permission. Snag walks you through it the first time you download. On Android 13 and newer, Android blocks this permission for apps installed outside the Play Store until you allow restricted settings; the guide shows you how.

An optional second step, **Usage access**, lets the bubble show only over YouTube instead of every app.

## License

GPL-3.0 (see [LICENSE](LICENSE)). Built on [youtubedl-android](https://github.com/yausername/youtubedl-android) and [yt-dlp](https://github.com/yt-dlp/yt-dlp).
