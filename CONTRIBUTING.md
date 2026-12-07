# Contributing to Saynudge

Contributions, bug reports, translations, and privacy audits are welcome!

## Principles
1. **Privacy first:** Never add telemetry, analytics, ads, or unnecessary Android permissions.
2. **Offline parity:** Any feature using network APIs must fail gracefully and respect `OfflineModeGate` / `OfflineGuardInterceptor`.
3. **Test lifecycle math:** Changes to the 04:00 AM logical day boundary, 30-day Bin purge, or natural-language date parser must include unit tests.

## Local Workflow
```bash
./gradlew testDebugUnitTest assembleDebug
```

Open a pull request against `main` on [github.com/tehcmanmax/saynudge](https://github.com/tehcmanmax/saynudge).
