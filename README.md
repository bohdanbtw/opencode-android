# OpenCode for Android

> **This is a personal fork** of [anomalyco/opencode-android](https://github.com/anomalyco/opencode-android),
> backported to run on **Android 9 (API 28) and newer**. Upstream targets API 33+. This fork is
> maintained by [bohdanbtw](https://github.com/bohdanbtw) and is not affiliated with Anomaly.
> For the official app and support, use the upstream repository.

The OpenCode app for Android, in Kotlin with Jetpack Compose and Material 3
Expressive. The iOS app is the spec: same features, flows, copy and server contract, with
Android-native visuals. Contributor and agent rules are in [AGENTS.md](AGENTS.md); parity with
iOS is tracked file by file in [docs/parity](docs/parity/README.md).

## Contributing

We don't accept pull requests from outside contributors. Open an
[issue](https://github.com/anomalyco/opencode-android/issues) instead: our agent triages every
issue automatically and the team picks up the work.

## Try it on Android

**From Google Play (Anomaly team):** open
https://play.google.com/apps/internaltest/4698009188042349382 with your @anoma.ly Google
account, tap **Become a tester**, then install OpenCode from Play. Every release (a `v*` GitHub
Release) arrives as a Play update. Details in [docs/releasing.md](docs/releasing.md).

**Sideload this fork:** download the debug APK from the
[`v0.1.0-api28-backport` release](https://github.com/bohdanbtw/opencode-android/releases/tag/v0.1.0-api28-backport).
It runs on **Android 9 (API 28) or newer** — all post-API-28 platform calls are guarded at
runtime so older devices fall back gracefully. Upstream's rolling
[`dev-latest` pre-release](https://github.com/anomalyco/opencode-android/releases/tag/dev-latest)
is API 33+ only.

1. On your phone, open
   [opencode-android-api28.apk](https://github.com/bohdanbtw/opencode-android/releases/download/v0.1.0-api28-backport/opencode-android-api28.apk).
2. Open the downloaded file. Android asks to allow installing apps from your browser: tap
   **Settings**, turn on **Allow from this source**, then go back and tap **Install**.
3. Open **OpenCode** and pair with your computer: run `opencode pair --remote` there (works from
   any network) or type `/pair` in OpenCode, then scan the code. **Enter a Server Manually**
   works too.

The version (Settings, at the bottom) ends with the commit it was built from (for example `0.1.0-6be3053`).
Builds are debug-signed for now, so if Android says the app isn't installed when updating,
uninstall the previous build first.

To install from a computer instead: `adb install -r opencode-android.apk`.

## Build

```sh
scripts/check.sh                 # assemble, lint and unit tests for every module (what CI runs)
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17 and the Android SDK with platform 37.
