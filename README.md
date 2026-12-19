# kagami

Kagami is a local-first Android app for reviewing screen time, activity and media playback. It runs on Android 12 and newer. Data stays in a Room database and local archives unless you choose to export or sync it.

## What it records

- App usage comes from Android usage events. WorkManager schedules short collection jobs.
- Step counts and device snapshots depend on hardware, permissions and background execution.
- Optional media tracking uses active Android media sessions. Android requires notification access for this feature. Kagami ignores the contents of ordinary notifications. Players decide which track information they share. Queue discoveries are separate from played sessions.
- Optional features include mood tags, a Vespian sleep bridge and local network sync.

## Listening library

Open **Музыка** to browse the history already on this device. Enable recording there to capture new sessions. Search by track, artist or player. Tap a track for its history. Choose a player in the header or exclude known video apps. This filter uses the player package, so songs in a video app follow that app. Queue entries never count as plays.

- Switch between track and artist rankings. Matching artist names are combined across players. Track rows keep their original player. Tap an artist for the matching tracks, then a track for its sessions.
- Tap an hour on the listening chart to inspect the time played during that hour across the selected period. The chart and total follow the date and source. Search and favorites narrow the rankings.

- Rank by time, starts or most recent playback. Unknown titles contribute only to total time.
- Pauses shorter than 30 seconds keep the same session. Only playing time counts. Legacy sessions without interval data use an estimated start time.
- Playback crossing midnight contributes time to both days and one start to the first day.
- The library also reads verified monthly archives. A warning indicates incomplete history. The separate media_tracks.jsonl export summarizes the active database only.

## Network and privacy

Kagami requests Internet permission for paired LAN sync and manual GitHub update checks and downloads. No GitHub account or token is needed. The optional main channel follows the rolling prerelease. Signed debug builds are intended for testing.

Backups can contain sensitive activity and listening history. Keep exports private.

## Storage compatibility

Kagami keeps Room schema v1. The [project rules](AGENTS.md) cover storage compatibility. Both workflows compare the generated schema to the [0.7.0 reference](contracts/room-v1.json) before signing the APK.

## Build and test

Use JDK 17, Gradle 8.13, Android SDK 36 and Build Tools 36.0.0.

```sh
gradle testDebugUnitTest assembleDebug
```

Local builds use the Android debug key. They cannot update official builds signed with a different certificate. Back up your data before switching builds.

Repository signing keys are excluded from Git. The publishing workflows sign the APK with GitHub Actions secrets and check its certificate before upload. Pull requests run without the distribution key.

Geologica and IBM Plex Mono are distributed under the SIL Open Font License. See [font notices](app/src/main/assets/licenses).
