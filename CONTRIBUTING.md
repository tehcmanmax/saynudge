# Contributing to Saynudge

Bug reports, translations, privacy audits and code are all welcome.

## Rules

1. **Privacy first.** Don't add telemetry, analytics, ads or Android permissions the feature doesn't need.
2. **Offline has to keep working.** Any feature that calls a network API must fail gracefully and go through `OfflineModeGate` and `OfflineGuardInterceptor`.
3. **Test the date logic.** Changes to the daily reset (4:00 AM by default), the 30-day Archive purge or the spoken-date parser need unit tests.

## Building

```bash
./gradlew testDebugUnitTest assembleDebug
```

Open pull requests against `main` on [github.com/tehcmanmax/saynudge](https://github.com/tehcmanmax/saynudge).
