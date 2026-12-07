# Saynudge

**Instant, privacy-focused lock-screen voice reminders for Android.**

[![Landing Page](https://img.shields.io/badge/Landing%20Page-tehcmanmax.github.io%2Fsaynudge-a855f7?style=flat-square)](https://tehcmanmax.github.io/saynudge/)
[![Import in Obtainium](https://img.shields.io/badge/Import_in-Obtainium-7c3aed?style=flat-square&logo=android&logoColor=white)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https%3A%2F%2Fgithub.com%2Ftehcmanmax%2Fsaynudge)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-10b981?style=flat-square)](./LICENSE)
[![Platform: Android](https://img.shields.io/badge/Platform-Android%208.0%2B-38bdf8?style=flat-square)](#building-from-source)

> **Website / Landing Page:** [https://tehcmanmax.github.io/saynudge/](https://tehcmanmax.github.io/saynudge/)

Saynudge is an open-source, Android-only voice reminder app built with Kotlin, Jetpack Compose, and Material 3. Press **Volume Up + Volume Down together** from your lock screen (or inside the app) to launch a single distraction-free moving waveform screen and start recording immediately—no on-screen record buttons. Press **Volume Up + Volume Down** again to stop, transcribe with free AI models or 100% offline Vosk, schedule notifications, optionally sync via **DAVx5**, and sweep expired reminders cleanly into a 30-day Bin at your chosen daily reset time.

---

## Key Features

- **Hardware-Only Lock-Screen Capture (`Volume Up + Volume Down`)**
  - Distraction-free single screen (`showWhenLocked`) with a real-time 16 kHz dynamic voice waveform visualizer and **zero on-screen record buttons**.
  - Press **Volume Up + Volume Down together** anywhere (including over the lock screen) via the privacy-safe Accessibility Service (`canRetrieveWindowContent="false"`, cannot read screen content) to open Saynudge and immediately start recording; press **Volume Up + Volume Down** again to stop and transcribe.
- **Generous Free AI Speech Recognition + Self-Hosted Support**
  - **Groq Free Tier (Default):** `whisper-large-v3-turbo` + `llama-3.3-70b-versatile` — up to **8 hours of audio / 2,000 requests per day free** with no credit card required.
  - **Google AI Studio Free Tier:** Auto-discovers the best active `generateContent` Flash model for your API key via `/v1beta/models` (automatically cascading past retired/404 aliases) with an in-app **Test Key** button.
  - **Custom OpenAI-Compatible Endpoint:** Connect your own self-hosted Whisper / Ollama / LocalAI server.
- **True 100% Offline Mode (Local Vosk Models + Hard Network Kill-Switch)**
  - One-tap **Offline Mode** switch backed by `OfflineGuardInterceptor` on every OkHttp client — guarantees **zero outbound bytes** leave the device when enabled.
  - Download a compact ~40 MB **Vosk** offline model once in Settings (English, German, Polish, Ukrainian, Russian, Spanish, French) for fast CPU-only offline transcription with zero Play Services dependency, plus a real-time-paced Android on-device recognizer fallback and deterministic local date/time parser.
- **Customizable Daily Reset Time (Default 4:00 AM) & 30-Day Bin**
  - New logical day starts at **04:00 AM** by default—and can be set to **any custom hour and minute** in **Settings → Daily Reset Time**.
  - **No date spoken (default):** Transcribed text + voice audio stay active until the next daily reset.
  - **Specific date spoken:** Notification fires on schedule, and both text + voice audio stay active through that date **plus until the next reset time**.
  - **Reset → Bin → 30-Day Purge:** Expired items move to the **Bin** at your reset time (playable and restorable) and are permanently deleted—database record and `.wav` audio file wiped from disk—after **30 days**.
- **Amethyst Purple Default + 6 User-Selectable Themes**
  - Ships with **Amethyst Purple** as the signature theme, plus **Midnight Indigo**, **Emerald Noir**, **Crimson Velvet**, **OLED Monochrome**, and **Daylight Lavender** (light mode)—all switchable live in Settings, paired with a dynamic moving voice-wave visualizer.
- **Optional Calendar & DAVx5 Synchronization**
  - Opt-in integration with Android's native `CalendarContract` provider, highlighting **DAVx5** (CalDAV) accounts so reminders sync to Nextcloud, Radicale, Baikal, or Fastmail without Saynudge ever touching your server credentials.
  - Also supports one-tap RFC 5545 `.ics` export on any reminder.
- **Privacy by Design**
  - Zero analytics, zero telemetry, zero ads, `android:allowBackup="false"`.
  - No camera, no location, no contacts, no SMS/phone permissions. See [PRIVACY.md](./PRIVACY.md).

---

## Install with Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) installs and auto-updates Saynudge directly from GitHub Releases with no Play Store required:

### Option 1 — 1-Click Import in Obtainium
Tap the button below on your Android phone (desktop browsers show Obtainium's redirect page):

[![Import Saynudge in Obtainium](https://img.shields.io/badge/Import_in-Obtainium-A855F7?style=for-the-badge&logo=android&logoColor=white)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https%3A%2F%2Fgithub.com%2Ftehcmanmax%2Fsaynudge)

Direct deep link:
```text
obtainium://add/https://github.com/tehcmanmax/saynudge
```

### Option 2 — Import Obtainium JSON Config (Pre-Configured APK Filter)
1. Download [`obtainium/saynudge-obtainium.json`](./obtainium/saynudge-obtainium.json) (or from `https://tehcmanmax.github.io/saynudge/obtainium.json`).
2. Open **Obtainium → Import / Export → Obtainium Import** and pick the downloaded JSON file.

### Option 3 — Manual Add
1. Open **Obtainium → Add App**.
2. Paste `https://github.com/tehcmanmax/saynudge` and tap **Add**.

---

## Quick Setup

1. **Install the APK** from [GitHub Releases](https://github.com/tehcmanmax/saynudge/releases) or build from source below.
2. **Choose your AI or Offline engine** in **Settings → Speech Recognition & Date AI**:
   - **Groq Free Tier (Recommended):** Create a free key (no card) at [console.groq.com/keys](https://console.groq.com/keys) and paste it into Saynudge.
   - **Google Gemini Free Tier:** Create a free key at [aistudio.google.com/apikey](https://aistudio.google.com/apikey).
   - **Offline Mode:** Toggle **In-App Offline Mode** ON for 100% local, zero-network operation.
3. **Enable the Volume Up + Volume Down lock-screen trigger** in **Settings → Volume Up + Down Trigger → Enable Volume Shortcut in Accessibility**.
4. *(Optional)* Customize your **Theme**, **Daily Reset Time**, downloadable **Vosk Offline Speech Model**, or **Calendar & DAVx5 Synchronization** in **Settings**.

---

## Building from Source

### Prerequisites
- JDK 21 (or JDK 17+)
- Android SDK (API 36)

### Build & Test
```bash
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is generated at:
`app/build/outputs/apk/debug/app-debug.apk`

---

## Project Structure

```text
app/src/main/java/dev/tehcmanmax/saynudge/
├── ai/          # Groq Whisper, Gemini Free, Custom OpenAI, On-Device Offline & Router
├── audio/       # 16kHz PCM WAV AudioRecord + real-time amplitude stream & playback
├── calendar/    # Opt-in Android CalendarContract / DAVx5 sync & .ics generator
├── data/        # Room database, DataStore settings, Repository
├── domain/      # 04:00 AM lifecycle policy & deterministic local date/time parser
├── network/     # OfflineModeGate & OfflineGuardInterceptor
├── reminders/   # AlarmManager exact scheduling, 04:00 AM worker, notifications, boot receiver
├── triggers/    # Volume Up + Volume Down Accessibility Service & HardwareTriggerBus
└── ui/          # Jetpack Compose Material 3 screens & LockScreenCaptureActivity
docs/            # Static GitHub Pages landing page (https://tehcmanmax.github.io/saynudge/)
```

---

## License

Saynudge is free software licensed under the **GNU General Public License v3.0 or later** — see [LICENSE](./LICENSE).
