# Saynudge Privacy Policy

Saynudge is designed from the ground up to keep your voice reminders private and under your control.

## What Saynudge Never Does
- **Zero telemetry or analytics:** Saynudge contains no analytics SDKs, crash reporters, ad networks, or tracking pixels.
- **No unnecessary permissions:** Saynudge never requests Camera, Location, Contacts, SMS, Call Logs, or Phone State permissions.
- **No cloud backups:** `android:allowBackup="false"` and strict `data_extraction_rules.xml` keep your voice recordings and local database out of third-party Android cloud backups.
- **No screen reading:** The strictly opt-in hardware Volume-Key Accessibility Service is configured with `android:canRetrieveWindowContent="false"`, meaning Android prevents it from reading anything on your screen.

## Data Storage & Lifecycle
- All voice recordings (`.wav`) and transcripts are stored locally inside Saynudge's private app storage (`filesDir/voice_reminders` and local Room SQLite database).
- Reminders reset at **04:00 AM** (or your custom Daily Reset Time) after their scheduled date (or default 1-day logical day) into the local **Archive**.
- Items in the Archive—both database records and audio files on disk—are permanently deleted after **30 days** (or immediately when you tap **Delete Forever** / **Empty Archive**).

## Network Access & In-App Offline Mode
- **When Offline Mode is ON:** `OfflineGuardInterceptor` blocks **100%** of outbound HTTP requests inside the app before any socket is opened. Transcription and date extraction run strictly on-device.
- **When Offline Mode is OFF:** Audio is sent **only** to the AI speech provider you explicitly configure (e.g., Groq Free Tier, Google AI Studio Gemini, or your own self-hosted OpenAI-compatible server) using your own API key stored locally on your device. No Saynudge developer server exists in between.

## Calendar / DAVx5 Sync (Opt-In)
- Calendar permissions (`READ_CALENDAR`, `WRITE_CALENDAR`) are never requested unless you explicitly enable Calendar & DAVx5 synchronization in Settings.
- When enabled, Saynudge writes events only to the specific Android calendar you select (such as your DAVx5 CalDAV calendar).
