# Saynudge privacy policy

Your voice reminders stay on your phone unless you choose an online speech provider. This page lists what the app does and doesn't do with your data.

## What Saynudge never does

- **No telemetry or analytics.** The app contains no analytics SDKs, crash reporters, ad networks or tracking pixels.
- **No extra permissions.** It never asks for Camera, Location, Contacts, SMS, Call Logs or Phone State.
- **No cloud backups.** `android:allowBackup="false"` and strict `data_extraction_rules.xml` keep your recordings and local database out of Android cloud backups.
- **No screen reading.** The volume-key Accessibility Service is off until you turn it on, and it declares `android:canRetrieveWindowContent="false"`. Android doesn't let it read anything on your screen.

## Where your data lives

- Recordings (`.wav`) and transcripts stay in Saynudge's private app storage, in `filesDir/voice_reminders` and a local Room (SQLite) database.
- At the daily reset, which is 4:00 AM unless you change it, reminders whose date has passed move to the local Settled list. Reminders without a date move there at the next reset.
- Saynudge deletes Settled items for good after 30 days, both the database row and the audio file. **Delete forever** and **Empty Settled** delete them right away.

## Network access

- **On-device recognition, with Offline Mode on.** `OfflineGuardInterceptor` blocks every outgoing HTTP request in the app before a socket opens. Transcription and date extraction run on the phone.
- **Online recognition, with Offline Mode off.** Audio goes only to the speech provider you set up, such as Groq's free tier, Gemini from Google AI Studio or your own OpenAI-compatible server. The app sends it with your own API key, which stays on your phone. There's no Saynudge server in between.

## Calendar and DAVx5 sync

- The app asks for calendar permissions (`READ_CALENDAR`, `WRITE_CALENDAR`) only after you turn on calendar sync in Settings.
- With sync on, Saynudge sends the title and transcript to the Android calendar you pick. It checks linked events for deletion and removes them when you settle reminders. Your calendar provider handles remote sync.
