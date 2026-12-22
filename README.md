# YT Subtitle Link

Android app (`com.ytsub.downloader`) that extracts **direct YouTube subtitle download links**, saves caption files in multiple formats, and exports **AI video editing prompts** with clean timestamps for ChatGPT, Gemini, and Claude.

## Download APK

- **Direct download (recommended for Android browsers):** [YTSubtitleLink-1.1.0.apk](https://raw.githubusercontent.com/NexaDroid/YTSubtitleLink/main/releases/YTSubtitleLink-1.1.0.apk)
- **Releases page:** [v1.1.0](https://github.com/NexaDroid/YTSubtitleLink/releases/tag/v1.1.0)
- **Min Android:** 7.0 (API 24)
- **Target Android:** 15 (API 35)
- **Size:** 4.6 MB (APK Signature Scheme v2 verified; signed with debug keystore for sideloading)

## Features

- **AI Video Editing Prompt (New in v1.1.0):**
  - Ready-made presets: **Shorts / Reels**, **Highlights**, **Rough Cut** (fillers/boring parts to cut), **Chapters**, and **Custom** instructions.
  - **Smart-grouping:** Merges fragmented 2-second YouTube captions into clean timestamped blocks (`[MM:SS - MM:SS] ...`) with estimated token count for AI tools.
  - Configure clip count (`3`, `5`, `8`, `10`), clip length (`15–30s`, `30–60s`, `1–2 min`, `Any`), and AI reply language (**Hinglish**, **Hindi**, **English**, **Auto**).
  - One-tap **Copy AI Prompt**, **Share to AI** (opens ChatGPT/Gemini/Claude via Android share sheet), **Preview**, and **Save Prompt TXT**.
- **Any YouTube URL or Share Intent:** Supports `youtube.com/watch`, `youtu.be`, `shorts`, `live`, `embed`, `music.youtube.com`, raw 11-character video IDs, clipboard paste, and Android's **Share** menu.
- **Manual & Auto-Generated Captions:** Fetches available caption tracks via YouTube's InnerTube Android player endpoint with a watch-page `ytInitialPlayerResponse` fallback.
- **Direct Download Link Card:** Generates clean `timedtext` URLs with exact `fmt` and optional `tlang` translation parameters — copy, open in browser, or share in one tap.
- **Format Conversion:** Converts YouTube `json3`, `srv1`, `srv3`, and `VTT` payloads into **SRT**, **VTT**, **TXT** (with optional timestamps), **JSON**, and **XML**.
- **Android 15 Safe-Area Support:** Uses `enableEdgeToEdge()` and `WindowInsetsCompat` padding so UI clears status bars, punch-hole camera cutouts, navigation bars, and the keyboard.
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

Covers URL/ID extraction (`YouTubeUrlParserTest`), direct link & filename generation (`SubtitleLinkBuilderTest`), JSON3/XML/SRT/VTT/TXT conversion + player response parsing (`SubtitleConverterTest`), and AI editing prompt generation & smart cue grouping (`AiEditingPromptBuilderTest`).

## Signing Note

The prebuilt `YTSubtitleLink-1.1.0.apk` is signed with the standard Android debug keystore so it can be sideloaded directly. Sign with your own release keystore if publishing to a store.
