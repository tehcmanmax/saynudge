# Saynudge

> **Get a gentle nudge when it's time.**

Saynudge is a free, open-source Android voice reminder app built for people with ADHD. People with ADHD often forget a thought in the seconds it takes to unlock a phone. Squeeze **Volume Up** and **Volume Down** together, even with the phone locked and the screen off, say what you need to remember, and you're done. You don't unlock the phone, type anything or see your notifications.

<p align="center">
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https%3A%2F%2Fgithub.com%2Ftehcmanmax%2Fsaynudge"><img src="./docs/badges/get-obtainium.svg" alt="Get it on Obtainium" height="64" /></a>
  &nbsp;
  <a href="https://github.com/tehcmanmax/saynudge/releases/latest"><img src="./docs/badges/download-apk.svg" alt="Download the APK from GitHub Releases" height="64" /></a>
</p>

[![Landing Page](./docs/badges/landing-page.svg)](https://tehcmanmax.github.io/saynudge/)
[![Latest Release](./docs/badges/release.svg)](https://github.com/tehcmanmax/saynudge/releases/latest)
[![License: GPL v3](./docs/badges/license-gplv3.svg)](./LICENSE)
[![Platform: Android 8.0+](./docs/badges/platform-android.svg)](#build-from-source)
[![Zero Telemetry](./docs/badges/telemetry-zero.svg)](./PRIVACY.md)

<p align="center">
  <a href="https://tehcmanmax.github.io/saynudge/"><img src="./docs/og-image.png" alt="Saynudge capture screen with live voice waveform" width="840" /></a>
</p>

## Why Saynudge

- **Capture in two seconds.** Volume Up and Volume Down works from the lock screen with the screen off. If you'd rather tap, put the one-tap Record widget on your home screen.
- **Finish without touching the phone.** End with the word "nudge" and Saynudge stops recording.
- **Say when.** *"Call mom in 30 minutes"* becomes the task "Call mom" with a reminder 30 minutes from now.
- **No pile of overdue tasks.** Every morning at 4:00 AM, or a time you choose, old reminders move to a 30-day Settled list, where you can still play and restore them.
- **On your phone or with a free key.** Speech recognition runs on the phone by default, so nothing leaves it. You can also use a free Groq or Gemini key, or your own server.
- **Private.** GPL-3.0, no ads, no accounts, no tracking, no Google Play Services. It runs on GrapheneOS.

## Install

- **Obtainium (recommended).** Tap the purple button above on your phone. Obtainium installs updates for you.
- **APK.** Open the [latest release](https://github.com/tehcmanmax/saynudge/releases/latest) and download `saynudge-v…-arm64-v8a.apk`. It fits almost every phone. Pick `armeabi-v7a` only for old 32-bit devices.

## Set up in 3 steps

1. **Choose how speech becomes text.** Open **Speech Recognition** in Settings.
   - To transcribe on the phone, download a model under **Offline Models**. Moonshine v2 Tiny (about 29 MB) is a good first pick for English. Whisper or Parakeet v3 handle other languages.
   - To transcribe online, paste a free key from [Groq](https://console.groq.com/keys) (no credit card) or [Google AI Studio](https://aistudio.google.com/apikey).
   - If you already use [Parakeetype](https://github.com/theScrabi/Parakeetype), turn on **Use Parakeetype app** (Android 13+). Saynudge then uses the model Parakeetype already has loaded, so your phone doesn't hold a second copy in RAM.
2. **Turn on the volume-key shortcut.** Open **Lock-Screen Trigger** in Settings. It's an Accessibility Service, and Android blocks it from reading your screen.
3. **Try it.** Squeeze both volume keys and say *"Take the laundry out in 20 minutes, nudge."*

## Saying when

| Say… | You get |
|---|---|
| *"in 20 minutes"*, *"in an hour"*, *"in 3 days"* | a timer from now |
| *"at 3 PM"*, *"at half past four"*, *"at noon"* | that clock time |
| *"tomorrow"*, *"next Tuesday"*, *"December 24"* | that day, at 9:00 AM unless you add a time |
| nothing | no alarm, and the task stays on your list until the daily reset |

Notifications have **Done ✓**, **+15m** and **+1h** buttons. To change a reminder later, tap the pencil icon and type or dictate the new task, date or time.

## FAQ

**Does it work offline, without Google?** Yes. Download a model and the app transcribes on the phone. It doesn't need Google Play Services.

**Is it free?** Yes. The app is GPL-3.0, on-device recognition costs nothing, and the online providers have free tiers.

**Can the volume-key shortcut read my screen?** No. The service declares `canRetrieveWindowContent="false"`, and Android enforces that.

**Can I sync to my calendar?** Yes, if you turn it on. Choose a writable Android calendar, including Google Calendar or DAVx5. Saynudge creates all-day events and keeps timed alerts in the app. Settling a reminder removes its event. Deleting the event settles the reminder once Android syncs and Saynudge runs. If an event disappeared before the upgrade and Android has no record of it, Saynudge keeps the reminder active. Exported `.ics` files are independent copies.

More: [landing page](https://tehcmanmax.github.io/saynudge/) · [privacy](./PRIVACY.md) · [contributing](./CONTRIBUTING.md)

## Build from source

You need JDK 17 or later and the Android SDK for API 36.

```bash
./gradlew testDebugUnitTest assembleDebug
```

The APK ends up in `app/build/outputs/apk/debug/`.

## License

[GPL-3.0-or-later](./LICENSE). The built-in "nudge" keyword model and the [`sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx) engine come from k2-fsa under Apache 2.0. See [`NOTICE.txt`](./app/src/main/assets/kws/NOTICE.txt). The optional Parakeetype recognizer is the separate [Parakeetype](https://github.com/theScrabi/Parakeetype) app by [Christian Schabesberger (theScrabi)](https://github.com/theScrabi). Saynudge talks to it only when it's installed and you turn the option on.
