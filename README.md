# kagami

Kagami is a local-first Android app for reviewing screen time, activity and media playback. It runs on Android 12 and newer. Data stays in a Room database and local archives unless you choose to export or sync it.

## What it records

- App usage comes from Android usage events. WorkManager schedules short collection jobs.
- Step counts and device snapshots depend on hardware, permissions and background execution.
- Optional media tracking uses active Android media sessions. Android requires notification access for this feature. Kagami ignores the contents of ordinary notifications. Players decide which track information they share. Queue discoveries are separate from played sessions.
- Optional features include mood tags, a Vespian sleep bridge and local network sync.

## Network and privacy

Kagami requests Internet permission for paired LAN sync and manual GitHub update checks and downloads. No GitHub account or token is needed. The optional main channel follows the rolling prerelease. Signed debug builds are intended for testing.

Backups can contain sensitive activity and listening history. Keep exports private.

## Build and test

Use JDK 17, Gradle 8.13, Android SDK 36 and Build Tools 36.0.0.

```sh
gradle testDebugUnitTest assembleDebug
```

Local builds use the Android debug key. They cannot update official builds signed with a different certificate. Back up your data before switching builds.

Repository signing keys are excluded from Git. The publishing workflows sign the APK with GitHub Actions secrets and check its certificate before upload. Pull requests run without the distribution key.

Geologica and IBM Plex Mono are distributed under the SIL Open Font License. See [font notices](app/src/main/assets/licenses).
