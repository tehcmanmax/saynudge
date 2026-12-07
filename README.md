# Saynudge — Open-Source Lock-Screen Voice Reminders for Android

**The only open-source Android voice reminder app triggered exclusively by physical `Volume Up + Volume Down` hardware buttons over the lock screen — with free cloud AI or 100% zero-byte offline neural speech recognition (Moonshine v2, NVIDIA Parakeet, OpenAI Whisper, SenseVoice), de-Googled exact AlarmClock alerts, customizable 4:00 AM daily reset + 30-day safety Bin, minimalistic resizable home-screen tasks widget, and DAVx5 CalDAV sync.**

[![Landing Page](./docs/badges/landing-page.svg)](https://tehcmanmax.github.io/saynudge/)
[![Import in Obtainium](./docs/badges/obtainium.svg)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https%3A%2F%2Fgithub.com%2Ftehcmanmax%2Fsaynudge)
[![Latest Release](./docs/badges/release.svg)](https://github.com/tehcmanmax/saynudge/releases/latest)
[![License: GPL v3](./docs/badges/license-gplv3.svg)](./LICENSE)
[![Platform: Android 8.0+](./docs/badges/platform-android.svg)](#building-from-source)
[![Zero Telemetry](./docs/badges/telemetry-zero.svg)](./PRIVACY.md)

<p align="center">
  <a href="https://tehcmanmax.github.io/saynudge/">
    <img src="./docs/og-image.png" alt="Saynudge open-source Android lock-screen voice reminder app showing Volume Up + Volume Down trigger, live voice waveform, and offline Vosk / free AI transcription" width="840" />
  </a>
</p>

> **Official Website & Interactive Demo:** [https://tehcmanmax.github.io/saynudge/](https://tehcmanmax.github.io/saynudge/)
> **AI & Search Reference (`llms.txt`):** [https://tehcmanmax.github.io/saynudge/llms.txt](https://tehcmanmax.github.io/saynudge/llms.txt)

---

## Why There Is Nothing Else Like Saynudge

Every mainstream reminder or voice-note app on Android forces an uncomfortable trade-off: unlock your phone and hunt through menus, hand your private voice recordings to Google Assistant or a paid cloud subscription, or watch hundreds of stale overdue tasks rot forever in an infinite list.

**Saynudge is a category of one** because no other Android app combines all five of these capabilities in one free, auditable, native Kotlin + Jetpack Compose application:

1. **Physical Hardware-Button-Only Lock-Screen Capture (`Volume Up + Volume Down`)** — Launch directly over the Android lock screen (`showWhenLocked`) and start recording in under two seconds by squeezing both volume keys together—**zero unlocking, zero on-screen record buttons, zero accidental taps, and zero always-listening cloud wake words**.
2. **Dual-Engine Freedom: Generous Free AI *or* True 0-Byte Offline Neural ASR** — Run **Online** (default) with no-credit-card **Groq Whisper Large v3 Turbo + Llama 3.3** (up to 8 hours / 2,000 requests/day free), **Google AI Studio Gemini Free Tier**, or your own **self-hosted Whisper / Ollama / LocalAI** server—or switch to **Offline** in Settings to activate a hard OkHttp network kill-switch (`OfflineGuardInterceptor`, 0 outbound bytes guaranteed) backed by downloadable **`sherpa-onnx`** neural models (**Moonshine v2 Tiny ~29 MB**, **NVIDIA Parakeet 110M & TDT v3 25-EU-Languages**, **OpenAI Whisper Tiny/Base 99 Languages**, and **SenseVoice Small**).
3. **Ephemeral Customizable Daily Reset (Default 4:00 AM) + 30-Day Playable Bin** — Prevents to-do list burnout without risking lost thoughts. Expired notes and their original 16 kHz `.wav` recordings move cleanly to a playable, restorable **Bin** at your chosen reset time (any hour and minute) and are permanently wiped from SQLite and disk after **30 days**.
4. **Credential-Free DAVx5 / CalDAV Sync + `.ics` Export** — Opt in to sync directly through Android's native `CalendarContract` provider (highlighting **DAVx5** accounts for Nextcloud, Radicale, Baikal, or Fastmail) without Saynudge ever asking for your server URL or password.
5. **Uncompromising FOSS Privacy (GrapheneOS & De-Googled Ready)** — **GPL-3.0-or-later**, zero Google Play Services required, zero ads, zero analytics, zero telemetry, zero accounts, `android:allowBackup="false"`, and direct GitHub Releases auto-updates via **Obtainium**.

---

## How Saynudge Compares to Alternatives

| Capability | **Saynudge (GPL-3.0)** | Google Assistant / Keep | Commercial Voice Capture *(Braintoss, AudioPen, Otter)* | Standard To-Do Apps *(Todoist, TickTick)* | Stock Voice Recorders |
|---|:---:|:---:|:---:|:---:|:---:|
| Lock-screen recording via physical `Vol+` & `Vol−` *(zero on-screen record button)* | **Yes (Exclusive)** | No *(wake word / unlock)* | No *(unlock + tap)* | No *(unlock + menus)* | No |
| 100% offline speech-to-text & date parsing *(zero Play Services)* | **Yes *(Vosk + 0-byte kill-switch)*** | No | No *(cloud-dependent)* | No | Audio only |
| Free top-tier AI transcription + self-hosted Whisper / Ollama | **Yes *(Groq / Gemini / Local)*** | Google account required | Paid subscription | Paid subscription | No |
| Customizable daily reset *(default 4:00 AM)* + 30-day playable Bin | **Yes *(auto-archive + disk wipe)*** | No *(clutter buildup)* | No | No *(overdue backlog)* | No |
| Native DAVx5 / Nextcloud CalDAV sync without sharing credentials | **Yes *(opt-in + `.ics`)*** | No *(Google lock-in)* | No | Proprietary / paid | No |
| Free & open source, zero ads, zero telemetry, Obtainium updates | **Yes *(GPL-3.0)*** | No | No | No | Varies |

---

## Key Features

### Tactile Hardware-Only Lock-Screen Capture (`Volume Up + Volume Down`)
- **Zero on-screen start buttons + centered `×` finish button:** Distraction-free single capture screen (`showWhenLocked`) displaying a live 16 kHz perceptual-dBFS moving voice-wave ribbon and a subtle uncolored `Online` / `Offline` status label. While recording is active, a centered **`×`** button lets you finish & save with one tap (or press **Volume Up + Volume Down** again) with synchronous `0 ms` hardware microphone release.
- **Eyes-free start & stop:** Press **Volume Up + Volume Down together** anywhere (including directly from the lock screen) to launch Saynudge and immediately start recording; press **Volume Up + Volume Down** again to stop, transcribe, parse dates/times, and schedule your reminder.
- **Privacy-hardened Accessibility Service:** Explicitly declared with `android:canRetrieveWindowContent="false"`, so Android enforces at the OS level that Saynudge can only detect the Volume Up + Down key chord and **cannot read anything on your screen**.

### Free AI Speech Recognition, Self-Hosting & True 100% Offline Mode
Switch cleanly anytime between **Online** (default) and **Offline** using the animated **Connection** segmented control in **Settings**:
- **Groq Free Tier (Default Online Engine):** Uses `whisper-large-v3-turbo` + `llama-3.3-70b-versatile` — up to **8 hours of audio / 2,000 requests per day free** with no credit card required.
- **Google AI Studio Gemini Free Tier:** Dynamically queries `/v1beta/models` to auto-discover the best active `generateContent` Flash model for your API key (cascading past retired/404 model names automatically), with an optional model override and an in-app **Test Key** button.
- **Custom OpenAI-Compatible Endpoint:** Connect your own self-hosted **Faster-Whisper / Whisper.cpp / Ollama / LocalAI / vLLM** server over LAN or Tailscale.
- **True 100% Offline Mode (Hard HTTP Kill-Switch + Modern Neural ASR):**
  - Every OkHttp client passes through `OfflineGuardInterceptor`, guaranteeing **zero outbound network bytes** when **Offline** is active.
  - Download a modern neural model once inside Settings via **`sherpa-onnx`** (**Moonshine v2 Tiny ~29 MB**, **NVIDIA Parakeet 110M**, **Moonshine v2 Base**, **OpenAI Whisper Tiny/Base for 99 languages**, **SenseVoice Small**, or **NVIDIA Parakeet TDT v3 for 25 European languages**) — zero Google Play Services required, with real punctuation and automatic native RAM unloading after 20s idle.

### Customizable Daily Reset (Default 4:00 AM) & 30-Day Safety Bin
- **Custom logical day boundary:** Defaults to **04:00 AM** and can be set to **any exact hour and minute** in **Settings → Daily Reset Time** so late-night notes spoken after midnight never vanish prematurely.
- **No date spoken (default):** Both transcribed reminder text and the playable 16 kHz `.wav` audio clip stay active until the next daily reset.
- **Specific date/time spoken:** Schedules a reboot-safe exact `AlarmManager` notification (with **Snooze** and **Move to Bin** actions) and keeps both text and audio active through that date **plus until the next morning's reset**.
- **Reset → Playable Bin → 30-Day Secure Wipe:** At reset time, expired reminders move to the **Bin** where audio and text remain playable and restorable in one tap. After **30 days**, Saynudge permanently deletes both the SQLite database row and the `.wav` audio file from disk.

### Native Material 3 Design, Resizable Home-Screen Widget, 6 Themes & Sovereign Sync
- **Minimalistic resizable Home-Screen Tasks Widget:** Displays all active tasks before their daily reset or scheduled reminder directly on your home screen. Drag widget edges freely (`horizontal|vertical`), tune text density (**Compact | Normal | Large**) and pin in 1 tap from **Settings → Home-Screen Widget**, with zero polling battery drain.
- **Reliable de-Googled reminder delivery:** Uses native Android `AlarmManager.setAlarmClock` + bounded `PARTIAL_WAKE_LOCK` + `USE_EXACT_ALARM` so reminders wake Deep Doze on time with **zero Google Play Services** and **zero persistent background app** — verifiable in 5 seconds via **Settings → Reminder Delivery → Send Test Reminder**.
- **Ultra-lightweight & smooth (~10 MB APK):** R8-shrunk per-ABI ARM builds, lazy startup, zero idle GPU animations, and directional animated tab transitions.
- **6 live-switchable themes:** Signature **Amethyst Purple** default, plus **Midnight Indigo**, **Emerald Noir**, **Crimson Velvet**, true-black **OLED Monochrome**, and **Daylight Lavender** (light mode).
- **Optional Calendar & DAVx5 Synchronization:** Opt-in integration with Android's native `CalendarContract` provider highlighting **DAVx5** CalDAV accounts (**Nextcloud, Radicale, Baikal, Fastmail**) without Saynudge ever touching server credentials, plus one-tap RFC 5545 `.ics` export.
- **Privacy by Design:** Zero analytics, zero telemetry, zero ads, `android:allowBackup="false"`, and zero `CAMERA`, `LOCATION`, `CONTACTS`, or `SMS` permissions. See [PRIVACY.md](./PRIVACY.md).

---

## Who Saynudge Is Built For

- **Privacy & De-Googled Android Users:** Works seamlessly on **GrapheneOS**, **CalyxOS**, **LineageOS**, and stock Android with zero Google Play Services and automatic GitHub updates via **Obtainium**.
- **ADHD & Fast-Capture Thinkers:** Capture fleeting ideas in two seconds without unlocking your phone or getting distracted by notifications—and never drown in an overwhelming overdue task list.
- **Self-Hosters & Open-Source Advocates:** Combine your own self-hosted Whisper/Ollama server with **DAVx5 / Nextcloud** calendar sync under an auditable **GPL-3.0** license.
- **Night Owls & Minimalists:** Keep late-night thoughts alive until 4:00 AM (or your custom reset time) with a 30-day audio + text safety net.

---

## Install with Obtainium (Recommended)

[Obtainium](https://github.com/ImranR98/Obtainium) installs and auto-updates Saynudge directly from GitHub Releases with **no Google Play Store required**:

### Option 1 — 1-Click Import in Obtainium
Tap the button below on your Android device (desktop browsers show Obtainium's redirect page):

[![Import Saynudge in Obtainium](./docs/badges/obtainium-large.svg)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https%3A%2F%2Fgithub.com%2Ftehcmanmax%2Fsaynudge)

Direct deep link:
```text
obtainium://add/https://github.com/tehcmanmax/saynudge
```

### Option 2 — Import Pre-Configured Obtainium JSON
1. Download [`obtainium/saynudge-obtainium.json`](./obtainium/saynudge-obtainium.json) (or from `https://tehcmanmax.github.io/saynudge/obtainium.json`).
2. Open **Obtainium → Import / Export → Obtainium Import** and pick the downloaded file.

### Option 3 — Direct APK Download
Download the latest `saynudge-v*.apk` directly from [GitHub Releases](https://github.com/tehcmanmax/saynudge/releases/latest).

---

## Quick Setup

1. **Install Saynudge** via Obtainium or [GitHub Releases](https://github.com/tehcmanmax/saynudge/releases/latest).
2. **Choose Online AI or 100% Offline** in **Settings → Connection** & **Speech Recognition & Date AI**:
   - **Groq Free Tier (Recommended Online):** Create a free key (no credit card) at [console.groq.com/keys](https://console.groq.com/keys) and paste it into Saynudge.
   - **Google Gemini Free Tier:** Create a free key at [aistudio.google.com/apikey](https://aistudio.google.com/apikey) and verify with **Test Key**.
   - **Self-Hosted OpenAI-Compatible:** Enter your local Whisper / Ollama / LocalAI base URL.
   - **True Offline Mode:** Download a ~40 MB **Vosk** language model and select **Offline** in **Settings → Connection** for zero-byte local operation.
3. **Enable the Volume Up + Volume Down lock-screen trigger** in **Settings → Volume Up + Down Trigger → Enable Volume Shortcut in Accessibility**.
4. *(Optional)* Customize your **Theme**, **Daily Reset Time**, or **Calendar & DAVx5 Synchronization** in **Settings**.

---

## Frequently Asked Questions (FAQ)

### Can I record a voice reminder without unlocking my Android phone?
Yes. Once Saynudge's privacy-safe Accessibility Service (`canRetrieveWindowContent="false"`) is enabled, pressing physical **Volume Up + Volume Down together** launches Saynudge directly over your lock screen (`showWhenLocked`) and starts recording immediately. Press both volume keys again to stop, transcribe, and schedule.

### Does Saynudge work completely offline or on GrapheneOS / de-Googled Android?
Yes. Saynudge does not require Google Play Services. Download a compact ~40 MB **Vosk** language model once (English, German, Polish, Ukrainian, Russian, Spanish, or French) and switch **Settings → Connection** to **Offline**. `OfflineGuardInterceptor` blocks every outbound byte while transcribing speech and parsing dates locally on CPU.

### Is Saynudge free? Do I need a subscription or credit card?
Saynudge is 100% free and open source under **GPL-3.0-or-later**. Offline mode is free forever. Online AI mode supports **Groq's free tier** (up to 8 hours of audio and 2,000 requests/day with no credit card), **Google AI Studio's Gemini free tier**, or your own self-hosted Whisper/Ollama server.

### Can the Volume Up + Down Accessibility Service read my screen?
No. Saynudge explicitly declares `android:canRetrieveWindowContent="false"`, so Android blocks the service at the operating-system level from reading any screen text, passwords, notifications, or other apps.

### Why does Saynudge automatically reset reminders at 4:00 AM?
Endless task lists create notification fatigue and clutter. Saynudge starts a clean logical day at **04:00 AM** (customizable to any hour and minute) so midnight notes survive the night while stale items sweep automatically into a playable, restorable **30-day Bin** before permanent disk deletion.

---

## Building from Source

### Prerequisites
- JDK 21 (or JDK 17+)
- Android SDK (API 36)

### Build & Test
```bash
./gradlew testDebugUnitTest assembleDebug
```

The generated APK is written to:
`app/build/outputs/apk/debug/app-debug.apk`

---

## Project Structure

```text
app/src/main/java/dev/tehcmanmax/saynudge/
├── ai/          # Groq Whisper, Gemini Free (dynamic model discovery), Custom OpenAI, Vosk & On-Device Offline Router
├── audio/       # 16kHz PCM WAV AudioRecord + perceptual dBFS waveform stream & playback
├── calendar/    # Opt-in Android CalendarContract / DAVx5 sync & RFC 5545 .ics export
├── data/        # Room SQLite database, DataStore settings, Repository
├── domain/      # Customizable daily reset lifecycle policy & deterministic local date/time parser
├── network/     # OfflineModeGate & OfflineGuardInterceptor (0-byte kill-switch)
├── reminders/   # AlarmManager exact scheduling, daily reset worker, notifications, boot receiver
├── triggers/    # Privacy-safe Volume Up + Volume Down Accessibility Service & HardwareTriggerBus
└── ui/          # Jetpack Compose Material 3 screens, 6 themes & LockScreenCaptureActivity
docs/            # Static SEO/GEO landing page, og-image.png, llms.txt, robots.txt & sitemap.xml
```

---

## License

Saynudge is free software licensed under the **GNU General Public License v3.0 or later** — see [LICENSE](./LICENSE).
