# Saynudge — ADHD-Friendly Lock-Screen & Screen-Off Voice Reminders for Android

> **get a gentle nudge when it's time**

<p align="center">
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https%3A%2F%2Fgithub.com%2Ftehcmanmax%2Fsaynudge"><img src="./docs/badges/get-obtainium.svg" alt="Get it on Obtainium — install and auto-update Saynudge" height="64" /></a>
  &nbsp;
  <a href="https://github.com/tehcmanmax/saynudge/releases/latest"><img src="./docs/badges/download-apk.svg" alt="Download the Saynudge APK file from GitHub Releases" height="64" /></a>
</p>

<p align="center">
  <b>Obtainium (recommended)</b> — one tap to install, then automatic updates. Open this page on your Android phone and tap the purple button.<br/>
  <b>APK file</b> — manual one-time install. On the release page, under <b>Assets</b>, tap <code>saynudge-v…-arm64-v8a.apk</code> (right for almost every modern phone; pick <code>armeabi-v7a</code> only on older 32-bit devices).
</p>

**An open-source, ADHD-friendly Android voice reminder app triggered by physical `Volume Up + Volume Down` hardware buttons—even directly over your lock screen or while the screen is turned off—with free cloud AI or 100% zero-byte offline neural speech recognition (Moonshine v2, NVIDIA Parakeet, OpenAI Whisper, SenseVoice), voice-editable reminders, de-Googled exact alarm alerts, a guilt-free customizable 4:00 AM daily reset + 30-day playable Archive, minimalistic resizable home-screen tasks widget, a one-tap Record widget, and DAVx5 CalDAV sync.**

[![Landing Page](./docs/badges/landing-page.svg)](https://tehcmanmax.github.io/saynudge/)
[![Latest Release](./docs/badges/release.svg)](https://github.com/tehcmanmax/saynudge/releases/latest)
[![License: GPL v3](./docs/badges/license-gplv3.svg)](./LICENSE)
[![Platform: Android 8.0+](./docs/badges/platform-android.svg)](#building-from-source)
[![Zero Telemetry](./docs/badges/telemetry-zero.svg)](./PRIVACY.md)

<p align="center">
  <a href="https://tehcmanmax.github.io/saynudge/">
    <img src="./docs/og-image.png" alt="Saynudge ADHD-friendly open-source Android lock-screen voice reminder app showing Volume Up + Volume Down trigger, live voice waveform, and offline Sherpa-ONNX / free AI transcription" width="840" />
  </a>
</p>

> **Official Website & Interactive Demo:** [https://tehcmanmax.github.io/saynudge/](https://tehcmanmax.github.io/saynudge/)
> **AI & Search Reference (`llms.txt`):** [https://tehcmanmax.github.io/saynudge/llms.txt](https://tehcmanmax.github.io/saynudge/llms.txt)

---

## Built for ADHD & Distraction-Free Capture

When a fleeting thought hits—walking, lying in bed, mid-chore, or switching tasks—unlocking your phone, staring at notification badges, finding an app, and typing a due date is often enough for working memory to drop the thought completely. Saynudge removes every step of that friction so you can **get a gentle nudge when it's time**:

- **Screen-off & lock-screen capture (`Volume Up + Volume Down`)**: Squeeze both physical volume keys together even while your phone is locked with the screen turned off. Saynudge wakes the display immediately over the lock screen and starts recording—zero unlocking, zero home-screen distraction traps, and automatic yielding while music or podcasts are playing.
- **Voice-editable reminders**: Need to tweak a task, date, or time later? Tap a field's microphone icon (or **Dictate all**) right inside the Edit Reminder dialog to update it by voice instead of typing.
- **Clutter-free daily reset + 30-day Archive**: No growing wall of overdue red tasks. Expired reminders sweep gently into a playable, restorable **30-day Archive** at your chosen reset time (default 4:00 AM), so every morning starts calm and manageable.

---

## Why There Is Nothing Else Like Saynudge

Every mainstream reminder or voice-note app on Android forces an uncomfortable trade-off: unlock your phone and hunt through menus, hand your private voice recordings to Google Assistant or a paid cloud subscription, or watch hundreds of stale overdue tasks rot forever in an infinite list.

**Saynudge is a category of one** because no other Android app combines all five of these capabilities in one free, auditable, native Kotlin + Jetpack Compose application:

1. **Physical Hardware-Button Lock-Screen & Screen-Off Capture (`Volume Up + Volume Down`)** — Wake the screen when locked and turned off (or launch directly over the lock screen via `showWhenLocked`) and start recording in under two seconds by squeezing both volume keys together—**zero unlocking, zero accidental taps, and zero always-listening cloud wake words**. Then just say **"nudge"** to finish hands-free (100% on-device keyword spotting, active only while recording).
2. **Dual-Engine Freedom: Generous Free AI *or* True 0-Byte Offline Neural ASR** — Run **Online** (default) with no-credit-card **Groq Whisper Large v3 Turbo + Llama 3.3** (up to 8 hours / 2,000 requests/day free), **Google AI Studio Gemini Free Tier**, or your own **self-hosted Whisper / Ollama / LocalAI** server—or switch to **Offline** in Settings to activate a hard OkHttp network kill-switch (`OfflineGuardInterceptor`, 0 outbound bytes guaranteed) backed by downloadable **`sherpa-onnx`** neural models (**Moonshine v2 Tiny ~29 MB**, **NVIDIA Parakeet 110M & TDT v3 25-EU-Languages**, **OpenAI Whisper Tiny/Base 99 Languages**, and **SenseVoice Small**).
3. **Ephemeral Customizable Daily Reset (Default 4:00 AM) + 30-Day Playable Archive** — Prevents to-do list burnout without risking lost thoughts. Expired notes and their original 16 kHz `.wav` recordings move cleanly to a playable, restorable **Archive** at your chosen reset time (any hour and minute) and are permanently wiped from SQLite and disk after **30 days**.
4. **Credential-Free DAVx5 / CalDAV Sync + `.ics` Export** — Opt in to sync directly through Android's native `CalendarContract` provider (highlighting **DAVx5** accounts for Nextcloud, Radicale, Baikal, or Fastmail) without Saynudge ever asking for your server URL or password.
5. **Uncompromising FOSS Privacy (GrapheneOS & De-Googled Ready)** — **GPL-3.0-or-later**, zero Google Play Services required, zero ads, zero analytics, zero telemetry, zero accounts, `android:allowBackup="false"`, and direct GitHub Releases auto-updates via **Obtainium**.

---

## How Saynudge Compares to Alternatives

| Capability | **Saynudge (GPL-3.0)** | Google Assistant / Keep | Commercial Voice Capture *(Braintoss, AudioPen, Otter)* | Standard To-Do Apps *(Todoist, TickTick)* | Stock Voice Recorders |
|---|:---:|:---:|:---:|:---:|:---:|
| Screen-off & lock-screen capture via physical `Vol+` & `Vol−` + hands-free "nudge" finish | **Yes (Exclusive)** | No *(wake word / unlock)* | No *(unlock + tap)* | No *(unlock + menus)* | No |
| 100% offline neural speech-to-text & date parsing *(zero Play Services)* | **Yes *(Sherpa-ONNX + 0-byte kill-switch)*** | No | No *(cloud-dependent)* | No | Audio only |
| Free top-tier AI transcription + self-hosted Whisper / Ollama | **Yes *(Groq / Gemini / Local)*** | Google account required | Paid subscription | Paid subscription | No |
| ADHD-friendly daily reset *(default 4:00 AM)* + 30-day playable Archive | **Yes *(auto-archive + disk wipe)*** | No *(clutter buildup)* | No | No *(overdue backlog)* | No |
| Native DAVx5 / Nextcloud CalDAV sync without sharing credentials | **Yes *(opt-in + `.ics`)*** | No *(Google lock-in)* | No | Proprietary / paid | No |
| Free & open source, zero ads, zero telemetry, Obtainium updates | **Yes *(GPL-3.0)*** | No | No | No | Varies |

---

## Key Features

### Tactile Lock-Screen & Screen-Off Capture (`Volume Up + Volume Down`) with Hands-Free "Nudge" Finish
- **Works even with the screen off:** When your phone is locked and the display is turned off (and no music/media is playing), squeezing **Volume Up + Volume Down together** wakes the screen immediately, opens the distraction-free capture screen over the lock screen (`showWhenLocked`), and begins recording right away. Whenever music or podcasts are playing, Saynudge yields automatically so volume keys stay normal.
- **One-tap Record widget (no accessibility setup needed):** Place the icon-sized **Saynudge Record** widget on your home screen (**Settings → Home-Screen Widget → Add Record Button**, or long-press home → Widgets). One tap opens the same full-screen capture screen as **Volume Up + Volume Down**, starts recording right away, and closes itself 3 s after your reminder is saved. Handy on GrapheneOS and other phones where you would rather not enable the accessibility service.
- **Mic button + centered `×` finish button:** Distraction-free single capture screen displaying a live 16 kHz perceptual-dBFS moving voice-wave ribbon and a subtle `Online` / `Offline` status label. Start with **Volume Up + Volume Down** or tap the on-screen **mic** button; while recording, tap the centered **`×`** button (or press **Volume Up + Volume Down** again) to finish & save with synchronous `0 ms` hardware microphone release.
- **Say "nudge" to finish (touchless):** End your thought with the word **"nudge"** and Saynudge stops recording by itself. On the lock screen the display turns off right away while transcription and scheduling finish in the background; unlocked, you stay on Capture with the "Saved ✓" card. Detection uses a small on-device `sherpa-onnx` keyword model that is built into the app (no download, works offline from the first launch; turn it off in **Settings → Hands-Free Finish**), runs only while recording, and ignores "nudge" mid-sentence when you keep talking.
- **Import audio & Share → Saynudge:** Turn existing voice memos into reminders—tap **Import audio** on Capture or share an audio file (M4A/AAC, MP3, WAV, OGG/Opus, AMR, FLAC, WebM) from any recorder or messenger app. No storage permissions required.
- **Voice-editable reminders:** Edit any reminder's **Task**, **Date**, or **Time** by tapping its per-field microphone button—or tap **Dictate all**—without overwriting the saved original voice clip and while strictly honoring Offline Mode.
- **Privacy-hardened Accessibility Service:** Explicitly declared with `android:canRetrieveWindowContent="false"`, so Android enforces at the OS level that Saynudge can only detect the Volume Up + Down key chord and **cannot read anything on your screen**.

### Free AI Speech Recognition, Self-Hosting & True 100% Offline Mode
Switch cleanly anytime between **Online** (default) and **Offline** using the animated **Connection** segmented control in **Settings**:
- **Groq Free Tier (Default Online Engine):** Uses `whisper-large-v3-turbo` + `llama-3.3-70b-versatile` — up to **8 hours of audio / 2,000 requests per day free** with no credit card required.
- **Google AI Studio Gemini Free Tier:** Dynamically queries `/v1beta/models` to auto-discover the best active `generateContent` Flash model for your API key (cascading past retired/404 model names automatically), with an optional model override and an in-app **Test Key** button.
- **Custom OpenAI-Compatible Endpoint:** Connect your own self-hosted **Faster-Whisper / Whisper.cpp / Ollama / LocalAI / vLLM** server over LAN or Tailscale.
- **True 100% Offline Mode (Hard HTTP Kill-Switch + Modern Neural ASR):**
  - Every OkHttp client passes through `OfflineGuardInterceptor`, guaranteeing **zero outbound network bytes** when **Offline** is active.
  - Download a modern neural model once inside Settings via **`sherpa-onnx`** (**Moonshine v2 Tiny ~29 MB**, **NVIDIA Parakeet 110M**, **Moonshine v2 Base**, **OpenAI Whisper Tiny/Base for 99 languages**, **SenseVoice Small**, or **NVIDIA Parakeet TDT v3 for 25 European languages**) — zero Google Play Services required, with punctuation, exact local 12h/24h spoken-time parsing, and automatic native RAM unloading after 20s idle.

### Customizable Daily Reset (Default 4:00 AM) & 30-Day Playable Archive
- **Custom logical day boundary:** Defaults to **04:00 AM** and can be set to **any exact hour and minute** in **Settings → Daily Reset Time** so late-night notes spoken after midnight never vanish prematurely.
- **No date spoken (default):** Both transcribed reminder text and the playable 16 kHz `.wav` audio clip stay active until the next daily reset.
- **Specific date/time spoken:** Schedules a reboot-safe exact `AlarmManager` notification (with **Done ✓**, **+15m**, and **+1h** actions) and keeps both text and audio active through that date **plus until the next morning's reset**.
- **Reset → Playable Archive → 30-Day Secure Wipe:** At reset time, expired reminders move to the **Archive** where audio and text remain playable and restorable in one tap. After **30 days**, Saynudge permanently deletes both the SQLite database row and the `.wav` audio file from disk.

### Native Material 3 Design, Resizable Home-Screen Widget, 6 Themes & Sovereign Sync
- **Minimalistic resizable Home-Screen Tasks Widget:** Displays active tasks directly on your home screen. Drag widget edges freely (`horizontal|vertical`), tune text density (**Compact | Normal | Large**) and pin in 1 tap from **Settings → Home-Screen Widget**, with zero polling battery drain.
- **Reliable de-Googled reminder delivery:** Uses native Android `AlarmManager.setExactAndAllowWhileIdle` + bounded `PARTIAL_WAKE_LOCK` + `USE_EXACT_ALARM` so reminders wake Deep Doze on time with **zero Google Play Services** and **zero persistent background app** — verifiable in 5 seconds via **Settings → Reminder Delivery → Send Test Reminder**.
- **Ultra-lightweight & smooth (~10 MB APK):** R8-shrunk per-ABI ARM builds, lazy startup, zero idle GPU animations, high-contrast theme-accent navigation badges, and directional animated tab transitions.
- **6 live-switchable themes:** Signature **Amethyst Purple** default, plus **Midnight Indigo**, **Emerald Noir**, **Crimson Velvet**, true-black **OLED Monochrome**, and **Daylight Lavender** (light mode).
- **Optional Calendar & DAVx5 Synchronization:** Opt-in integration with Android's native `CalendarContract` provider highlighting **DAVx5** CalDAV accounts (**Nextcloud, Radicale, Baikal, Fastmail**) without Saynudge ever touching server credentials, plus one-tap RFC 5545 `.ics` export.
- **Privacy by Design:** Zero analytics, zero telemetry, zero ads, `android:allowBackup="false"`, and zero `CAMERA`, `LOCATION`, `CONTACTS`, or `SMS` permissions. See [PRIVACY.md](./PRIVACY.md).

---

## Who Saynudge Is Built For

- **ADHD & Fast-Capture Thinkers:** Catch fleeting ideas with the screen off in two seconds before unlocking your phone pulls you into notifications, edit details by voice, and let the automatic daily reset clear yesterday's clutter—get a gentle nudge when it's time.
- **Privacy & De-Googled Android Users:** Works seamlessly on **GrapheneOS**, **CalyxOS**, **LineageOS**, and stock Android with zero Google Play Services and automatic GitHub updates via **Obtainium**.
- **Self-Hosters & Open-Source Advocates:** Combine your own self-hosted Whisper/Ollama server with **DAVx5 / Nextcloud** calendar sync under an auditable **GPL-3.0** license.
- **Night Owls & Minimalists:** Keep late-night thoughts alive until 4:00 AM (or your custom reset time) with a 30-day playable Archive safety net.

---

## Install with Obtainium (Recommended)

[Obtainium](https://github.com/ImranR98/Obtainium) installs and auto-updates Saynudge directly from GitHub Releases with **no Google Play Store required**:

### Option 1 — 1-Click Import in Obtainium
Tap the button below on your Android device (desktop browsers show Obtainium's redirect page):

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https%3A%2F%2Fgithub.com%2Ftehcmanmax%2Fsaynudge"><img src="./docs/badges/get-obtainium.svg" alt="Get it on Obtainium" height="56" /></a>

Direct deep link:
```text
obtainium://add/https://github.com/tehcmanmax/saynudge
```

### Option 2 — Import Pre-Configured Obtainium JSON
1. Download [`obtainium/saynudge-obtainium.json`](./obtainium/saynudge-obtainium.json) (or from `https://tehcmanmax.github.io/saynudge/obtainium.json`).
2. Open **Obtainium → Import / Export → Obtainium Import** and pick the downloaded file.

### Option 3 — Direct APK Download (no auto-updates)

<a href="https://github.com/tehcmanmax/saynudge/releases/latest"><img src="./docs/badges/download-apk.svg" alt="Download APK file" height="56" /></a>

1. Open the [latest release](https://github.com/tehcmanmax/saynudge/releases/latest) and scroll to **Assets**.
2. Download the file that matches your phone:
   - **`saynudge-v…-arm64-v8a.apk`** — pick this one if you're not sure (virtually all modern Android phones).
   - **`saynudge-v…-armeabi-v7a.apk`** — only for older 32-bit devices.
3. Open the downloaded file and allow **Install unknown apps** for your browser or file manager when Android asks.

You'll need to repeat this for every new version — use Obtainium if you want updates delivered automatically.

---

## Quick Setup

1. **Install Saynudge** via Obtainium or [GitHub Releases](https://github.com/tehcmanmax/saynudge/releases/latest).
2. **Choose Online AI or 100% Offline** in **Settings → Connection** & **Speech AI Provider**:
   - **Groq Free Tier (Recommended Online):** Create a free key (no credit card) at [console.groq.com/keys](https://console.groq.com/keys) and paste it into Saynudge.
   - **Google Gemini Free Tier:** Create a free key at [aistudio.google.com/apikey](https://aistudio.google.com/apikey) and verify with **Test Key**.
   - **Self-Hosted OpenAI-Compatible:** Enter your local Whisper / Ollama / LocalAI base URL.
   - **True Offline Mode:** Download a **Sherpa-ONNX** neural model (start with Moonshine v2 Tiny ~29 MB or Parakeet TDT v3 / Whisper) and select **Offline** in **Settings → Connection** for zero-byte local operation.
3. **Enable the Volume Up + Volume Down lock-screen & screen-off trigger** in **Settings → Lock-Screen Trigger → Enable Volume Shortcut in Accessibility**.
4. *(Optional)* Customize your **Theme**, **Daily Reset Time**, or **Calendar & DAVx5 Synchronization** in **Settings**.

---

## How to Use Saynudge

Saynudge has four tabs at the bottom: **Capture**, **Reminders**, **Archive**, and **Settings**.

### 1. Capture a thought in two seconds
1. **Squeeze Volume Up + Volume Down together** — even when the phone is locked and the screen is off. *(Or open the app and use the **Capture** tab.)*
2. **Speak naturally**, for example: *"Take the laundry out in 20 minutes."*
3. **Finish** by saying **"nudge"**, tapping the centered **`×`** button, or squeezing both volume keys again. *(You can also start by tapping the mic button on the Capture tab, or import an existing recording with **Import audio**.)*

Saynudge transcribes what you said, pulls out the date/time, and saves the reminder together with your original voice clip.

### 2. Schedule it just by saying when
Put the time anywhere in your sentence. Saynudge removes it from the task title automatically, so *"Call mom in 30 minutes"* becomes the task **Call mom** with a reminder 30 minutes from now.

**Timers — "in X minutes / hours"** *(counted from the moment you record)*

| Say… | You get a reminder… |
|---|---|
| *"…in 15 minutes"* | 15 minutes from now |
| *"…in 20 minutes"* | 20 minutes from now |
| *"…in 30 minutes"* or *"…in half an hour"* | 30 minutes from now |
| *"…in 45 minutes"* | 45 minutes from now |
| *"…in an hour"* / *"…in one hour"* | 1 hour from now |
| *"…in 2 hours"* / *"…in three hours"* | 2 / 3 hours from now |
| *"…in 3 days"* / *"…in 1 week"* | on that day (9:00 AM unless you also say a time) |

Both digits and spoken numbers work (*one–twelve, fifteen, twenty, twenty-five, thirty, forty, forty-five, fifty, sixty*).

**A specific hour or clock time**

| Say… | Reminder time |
|---|---|
| *"…at 3 PM"* / *"…at 3 in the afternoon"* | 3:00 PM |
| *"…at 3"* / *"…at three o'clock"* | the next 3:00 coming up (3 PM if it's already past 3 AM) |
| *"…at 15:30"* / *"…at 7:45 AM"* | that exact time |
| *"…at half past four"* / *"…at quarter past nine"* / *"…at quarter to six"* | 4:30 / 9:15 / 5:45 |
| *"…at noon"* / *"…at midnight"* | 12:00 PM / 12:00 AM |
| *"…in the morning"* / *"…afternoon"* / *"…evening"* / *"…tonight"* | 9:00 AM / 2:00 PM / 6:00 PM / 8:00 PM |

**A day (combine it with any time above)**

| Say… | Example |
|---|---|
| *"today"*, *"tonight"*, *"tomorrow"*, *"day after tomorrow"* | *"Pay rent tomorrow at 10"* |
| *"Friday"*, *"on Monday"*, *"next Tuesday"* | *"Dentist next Tuesday at 2 PM"* |
| *"December 24"*, *"24 December"*, *"12/24"*, *"2026-12-24"* | *"Buy gifts December 20 in the evening"* |

**What happens when you say…**
- **A time** (with or without a day) → an exact alarm-style notification fires at that moment.
- **A day but no time** → the reminder fires at **9:00 AM** that day (or about an hour from now if 9:00 AM today has already passed).
- **No time at all** → no alarm; the task simply stays on your **Reminders** list until the next daily reset (default 4:00 AM).

### 3. When the reminder fires
The notification has three buttons:
- **Done ✓** — marks the task finished.
- **+15m** — snooze for 15 minutes.
- **+1h** — snooze for 1 hour.

### 4. Change the time later (by voice or by typing)
On the **Reminders** tab, tap the **edit (pencil)** icon on any reminder to open **Edit Reminder**:
- **Time** field — type it in 24-hour `HH:mm` (e.g. `14:30`), or tap the field's **microphone** and say *"in 20 minutes"*, *"at half past four"*, or *"3 PM"*.
- **Date** field — type `YYYY-MM-DD` (blank = today), or tap its microphone and say *"tomorrow"* or *"next Friday"*.
- **Task** field — type or dictate new wording.
- **Dictate all** — say everything in one go, e.g. *"Call the bank tomorrow at 9."*

Your original voice recording is never overwritten when you edit.

### 5. Manage your list
- **Swipe a reminder to the left** to mark it done.
- **Play** the original voice clip, **Share** the audio + text, or export it as an **`.ics`** calendar file.
- **Clear All** moves every active reminder out of the way at once (with Undo).
- Each day at your **reset time** (default 4:00 AM, change it in **Settings → Daily Reset Time**), expired reminders move to the **Archive** tab, where you can play and **Restore** them for 30 days before they are deleted for good.

---

## Frequently Asked Questions (FAQ)

### Is Saynudge good for ADHD and distraction-free capture?
Yes. Saynudge is built around practical, low-friction capture: squeeze physical **Volume Up + Volume Down** even while the screen is off to capture a thought in two seconds before unlocking your phone pulls you into apps or notifications, edit reminders by voice anytime, and start each day fresh without a guilt-inducing overdue backlog—with everything safely restorable for 30 days in **Archive**.

### Can I record a voice reminder without unlocking my Android phone—even with the screen off?
Yes. Once Saynudge's privacy-safe Accessibility Service (`canRetrieveWindowContent="false"`) is enabled, pressing physical **Volume Up + Volume Down together** wakes the screen even when locked and turned off (yielding automatically while music or media is playing), launches Saynudge over the lock screen (`showWhenLocked`), and starts recording immediately. Press both volume keys again—or tap the centered **`×`** button—to stop, transcribe, and schedule.

### Does Saynudge work completely offline or on GrapheneOS / de-Googled Android?
Yes. Saynudge does not require Google Play Services. Download a modern **Sherpa-ONNX** offline neural model once inside Settings (Moonshine v2, NVIDIA Parakeet 110M / TDT v3, OpenAI Whisper Tiny/Base, or SenseVoice Small) and switch **Settings → Connection** to **Offline**. `OfflineGuardInterceptor` blocks every outbound byte while transcribing speech, voice-editing fields, and parsing dates locally on-device.

### Is Saynudge free? Do I need a subscription or credit card?
Saynudge is 100% free and open source under **GPL-3.0-or-later**. Offline mode is free forever. Online AI mode supports **Groq's free tier** (up to 8 hours of audio and 2,000 requests/day with no credit card), **Google AI Studio's Gemini free tier**, or your own self-hosted Whisper/Ollama server.

### Can the Volume Up + Down Accessibility Service read my screen?
No. Saynudge explicitly declares `android:canRetrieveWindowContent="false"`, so Android blocks the service at the operating-system level from reading any screen text, passwords, notifications, or other apps.

### Why does Saynudge automatically reset reminders at 4:00 AM?
Endless task lists create notification fatigue and clutter. Saynudge starts a clean logical day at **04:00 AM** (customizable to any hour and minute) so midnight notes survive the night while expired items sweep automatically into a playable, restorable **30-day Archive** before permanent disk deletion.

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
├── ai/          # Groq Whisper, Gemini Free (dynamic model discovery), Custom OpenAI, Sherpa-ONNX & On-Device Offline Router
├── audio/       # 16kHz PCM WAV AudioRecord + perceptual dBFS waveform stream & playback
├── calendar/    # Opt-in Android CalendarContract / DAVx5 sync & RFC 5545 .ics export
├── data/        # Room SQLite database, DataStore settings, Repository
├── domain/      # Customizable daily reset lifecycle policy, local date/time parser & voice-edit field parser
├── network/     # OfflineModeGate & OfflineGuardInterceptor (0-byte kill-switch)
├── reminders/   # AlarmManager exact scheduling, daily reset worker, notifications, boot receiver
├── triggers/    # Privacy-safe Volume Up + Volume Down Accessibility Service, screen-off trigger policy & HardwareTriggerBus
└── ui/          # Jetpack Compose Material 3 screens, 6 themes, voice-edit coordinator & LockScreenCaptureActivity
docs/            # Static SEO/GEO landing page, og-image.png, llms.txt, robots.txt & sitemap.xml
```

---

## License

Saynudge is free software licensed under the **GNU General Public License v3.0 or later** — see [LICENSE](./LICENSE).

**Credits:** the built-in "nudge" keyword-spotting model ([`sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01`](https://github.com/k2-fsa/sherpa-onnx/releases/tag/kws-models)) and the [`sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx) speech engine are by k2-fsa (Next-gen Kaldi), licensed under the [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0); see [`app/src/main/assets/kws/NOTICE.txt`](./app/src/main/assets/kws/NOTICE.txt).
