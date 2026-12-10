# Saynudge

> **Get a gentle nudge when it's time.**

Saynudge is a free, open-source Android voice reminder app built for ADHD brains. Squeeze **Volume Up + Volume Down** — even with the phone locked and the screen off — say what you need to remember, and you're done. No unlocking, no typing, no notification rabbit holes.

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

- **Capture in two seconds.** Volume Up + Down works from the lock screen with the screen off. Prefer tapping? Use the one-tap **Record** widget.
- **Hands-free finish.** End with the word **"nudge"** and Saynudge stops recording on its own.
- **Just say when.** *"Call mom in 30 minutes"* becomes the task **Call mom** with a reminder 30 minutes from now.
- **No overdue guilt.** Every morning (4:00 AM by default) old reminders move to a 30-day Archive you can still play and restore.
- **Free AI or fully offline.** Use a free Groq or Gemini key, your own server, or download an on-device model and switch to Offline — then nothing leaves your phone.
- **Private by design.** GPL-3.0, no ads, no accounts, no tracking, no Google Play Services. Works on GrapheneOS.

## Install

- **Obtainium (recommended):** tap the purple button above on your phone. You'll get updates automatically.
- **APK:** open the [latest release](https://github.com/tehcmanmax/saynudge/releases/latest) and download `saynudge-v…-arm64-v8a.apk` (fits almost every phone; `armeabi-v7a` is only for old 32-bit devices).

## Set up in 3 steps

1. **Pick how speech is turned into text** in **Settings → Connection**:
   - Online: paste a free key from [Groq](https://console.groq.com/keys) (no credit card) or [Google AI Studio](https://aistudio.google.com/apikey).
   - Offline: download a model (Moonshine v2 Tiny, ~29 MB, is a good start) and select **Offline**.
   - Already use [Parakeetype](https://github.com/theScrabi/Parakeetype)? Turn on **Use Parakeetype app** (Android 13+) and Saynudge transcribes with the model Parakeetype already has loaded, so no second copy sits in RAM.
2. **Turn on the volume-key shortcut** in **Settings → Lock-Screen Trigger**. It uses an Accessibility Service that Android blocks from reading your screen.
3. **Try it:** squeeze both volume keys and say *"Take the laundry out in 20 minutes, nudge."*

## Saying when

| Say… | You get |
|---|---|
| *"in 20 minutes"*, *"in an hour"*, *"in 3 days"* | a timer from now |
| *"at 3 PM"*, *"at half past four"*, *"at noon"* | that clock time |
| *"tomorrow"*, *"next Tuesday"*, *"December 24"* | that day (9:00 AM unless you add a time) |
| nothing | no alarm — it stays on your list until the daily reset |

Notifications have **Done ✓**, **+15m** and **+1h** buttons. To change a reminder later, tap the pencil icon and type or dictate the new task, date or time.

## FAQ

**Does it work offline / without Google?** Yes. Download an on-device model and switch to Offline; no Google Play Services needed.

**Is it really free?** Yes. The app is GPL-3.0. Offline mode is free forever, and the online providers have free tiers.

**Can the volume-key shortcut read my screen?** No. It's declared with `canRetrieveWindowContent="false"`, so Android won't let it.

**Can I sync to my calendar?** Optional sync works with any calendar on your phone, including DAVx5 / Nextcloud, and you can export `.ics` files.

More details: [landing page](https://tehcmanmax.github.io/saynudge/) · [privacy](./PRIVACY.md) · [contributing](./CONTRIBUTING.md)

## Build from source

Requires JDK 17+ and the Android SDK (API 36).

```bash
./gradlew testDebugUnitTest assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`.

## License

[GPL-3.0-or-later](./LICENSE). The built-in "nudge" keyword model and the [`sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx) engine are by k2-fsa under Apache 2.0 — see [`NOTICE.txt`](./app/src/main/assets/kws/NOTICE.txt). The optional Parakeetype recognizer is the separate [Parakeetype](https://github.com/theScrabi/Parakeetype) app by [Christian Schabesberger (theScrabi)](https://github.com/theScrabi); Saynudge only talks to it when it's installed and you turn it on.
