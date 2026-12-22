# YT Subtitle Link

Android app (`com.ytsub.downloader`) that extracts **direct YouTube subtitle download links** and saves caption files in multiple formats.

## Download APK

- **Direct download:** [YTSubtitleLink-1.0.0.apk](https://github.com/HanimeExtensions/YTSubtitleLink/raw/main/releases/YTSubtitleLink-1.0.0.apk)
- **Releases page:** [v1.0.0](https://github.com/HanimeExtensions/YTSubtitleLink/releases/tag/v1.0.0)
- **Min Android:** 7.0 (API 24)
- **Target Android:** 15 (API 35)
- **Size:** 4.5 MB (APK Signature Scheme v2 verified; signed with debug keystore for sideloading)

## Features

- **Any YouTube URL or Share Intent:** Supports `youtube.com/watch`, `youtu.be`, `shorts`, `live`, `embed`, `music.youtube.com`, raw 11-character video IDs, clipboard paste, and Android's **Share** menu.
- **Manual & Auto-Generated Captions:** Fetches available caption tracks via YouTube's InnerTube Android player endpoint with a watch-page `ytInitialPlayerResponse` fallback.
- **Direct Download Link Card:** Generates clean `timedtext` URLs with exact `fmt` and optional `tlang` translation parameters — copy, open in browser, or share in one tap.
- **Format Conversion:** Converts YouTube `json3`, `srv1`, `srv3`, and `VTT` payloads into **SRT**, **VTT**, **TXT** (with optional timestamps), **JSON**, and **XML**.
- **Translation Support:** Optionally generate links or download subtitles translated into any language offered by YouTube for that track.
- **Preview & Scoped-Storage Saving:** Preview formatted subtitles inside the app or download directly to `Downloads/YouTubeSubtitles/` using `MediaStore` (no storage permission needed on Android 10+).
- **Recent History:** Keeps your recent lookups for quick re-fetching.

## Build from Source

Requires JDK 17+, Gradle 8.8+, and Android SDK 35.

```bash
gradle testDebugUnitTest assembleDebug assembleRelease
```

### Unit Tests

```bash
gradle testDebugUnitTest
```

Covers URL/ID extraction (`YouTubeUrlParserTest`), direct link & filename generation (`SubtitleLinkBuilderTest`), and JSON3/XML/SRT/VTT/TXT conversion + player response parsing (`SubtitleConverterTest`).

## Signing Note

The prebuilt `YTSubtitleLink-1.0.0.apk` is signed with the standard Android debug keystore so it can be sideloaded directly. Sign with your own release keystore if publishing to a store.
