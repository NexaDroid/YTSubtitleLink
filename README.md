# YT Subtitle Link — YouTube Subtitle Downloader Android APK & AI Video Editing Prompts

![Platform](https://img.shields.io/badge/Platform-Android%207.0%E2%80%9315%2B-3DDC84?logo=android&logoColor=white)
![Version](https://img.shields.io/badge/Release-v1.1.0-C62828)
![Kotlin](https://img.shields.io/badge/Language-Kotlin-7F52FF?logo=kotlin&logoColor=white)

**YT Subtitle Link** (by **NexaDroid**) is a free, lightweight Android APK (`com.ytsub.downloader`) that extracts **direct YouTube subtitle download links** (`SRT`, `VTT`, `TXT`, `JSON`, `XML`) and exports **AI video editing prompts** with clean timestamps for **ChatGPT, Gemini, and Claude** to find the best Shorts, Reels, highlights, and cuts.

- **Website & Landing Page:** https://nexadroid.github.io/YTSubtitleLink/
- **Direct APK Download (v1.1.0, 4.6 MB):** [YTSubtitleLink-1.1.0.apk](https://raw.githubusercontent.com/NexaDroid/YTSubtitleLink/main/releases/YTSubtitleLink-1.1.0.apk)
- **Releases Page:** https://github.com/NexaDroid/YTSubtitleLink/releases/tag/v1.1.0

## Why Creators Use YT Subtitle Link

### 1. AI Video Editing Prompt Generator (New in v1.1.0)
- Ready-made presets: **Shorts / Reels**, **Highlights**, **Rough Cut** (fillers & boring parts to cut), **Chapters**, and **Custom** instructions.
- **Smart-grouping:** Combines short 2-second YouTube auto-captions into clean `[MM:SS - MM:SS]` blocks with estimated token count so AI picks accurate cut points.
- Configure clip count (`3`, `5`, `8`, `10`), clip length (`15–30s`, `30–60s`, `1–2 min`, `Any`), and AI reply language (**Hinglish**, **Hindi**, **English**, **Auto**).
- One-tap **Copy AI Prompt**, **Share to AI** (opens ChatGPT/Gemini/Claude via Android share sheet), **Preview**, and **Save Prompt TXT**.

### 2. YouTube Subtitle Download Links & Formats
- Supports `youtube.com/watch`, `youtu.be`, `shorts`, `live`, `embed`, `music.youtube.com`, raw 11-character video IDs, clipboard paste, and Android's **Share** menu (`ACTION_SEND`).
- Fetches both **manual** and **auto-generated (ASR)** caption tracks via InnerTube with a watch-page `ytInitialPlayerResponse` fallback.
- Generates clean `timedtext` download URLs with exact `fmt` and optional `tlang` translation parameters — **Copy Link**, **Open**, or **Share**.
- Converts YouTube `json3`, `srv1`, `srv3`, and `VTT` payloads into **SRT**, **VTT**, **TXT** (with optional timestamps), **JSON**, and **XML**.

### 3. Modern Android Experience
- **Android 15 Safe-Area Support:** Uses `enableEdgeToEdge()` and `WindowInsetsCompat` padding so UI clears status bars, punch-hole camera cutouts (e.g., Samsung Galaxy A35 / One UI), navigation bars, and the keyboard.
- **Scoped-Storage Downloads:** Saves files directly to `Downloads/YouTubeSubtitles/` using `MediaStore` (no broad storage permission needed on Android 10+).
- **Universal APK:** Works on Android 7.0 (API 24) through Android 15 (API 35)+ across ARM64, ARM32, and x86 phones.

## FAQ

**How do I find the best parts of a YouTube video for editing with AI?**  
Paste the video link into **YT Subtitle Link**, tap **Get Subtitle Links**, choose **Shorts / Reels** or **Highlights** in the **AI Video Editing Prompt** card, and tap **Copy AI Prompt** or **Share to AI** to send it to ChatGPT, Gemini, or Claude.

**Which languages are supported?**  
Any subtitle track available on YouTube (including Hindi, English, Hinglish workflows, Spanish, etc.), plus optional translation via YouTube's caption translation languages.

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
