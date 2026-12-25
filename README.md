# Revue for Android

The phone version of [Revue](https://github.com/shumer/Revue), a GitHub client for reviewing pull requests.
Kotlin Multiplatform with Compose. It talks to the GitHub API directly with your personal access tokens;
there is no server in between.

What the app does is in [docs/features.md](docs/features.md), how it is built in
[docs/architecture.md](docs/architecture.md).

## Building

Needs JDK 21 and the Android SDK (platform 35, build-tools 35.0.0). Android Studio is not needed.

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
echo "sdk.dir=/opt/homebrew/share/android-commandlinetools" > local.properties   # once

./gradlew :shared:jvmTest              # the logic tests, on a bare JDK
./gradlew :ui:compileKotlinJvm         # the screens, compiled for the desktop
./gradlew :androidApp:assembleDebug    # the APK
```

The APK is `androidApp/build/outputs/apk/debug/androidApp-debug.apk`. It is signed with the standard debug
key, so it installs without a release keystore.

## Installing

On a phone connected by cable, with USB debugging on:

```sh
/opt/homebrew/share/android-commandlinetools/platform-tools/adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

Or copy the APK to the phone and open it there; Android asks once to allow installing from that source.

On the emulator:

```sh
/opt/homebrew/share/android-commandlinetools/emulator/emulator -avd ir-test &
/opt/homebrew/share/android-commandlinetools/platform-tools/adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

From version 1.1.0 the app finds a newer release itself and offers to install it (Settings, "Check for
updates automatically").

An update installs over the previous build and keeps the accounts, as long as both are signed with the same
key. Tokens are encrypted with a key in the Android Keystore of the device, so they do not survive a
reinstall after an uninstall, or a move to another phone: add the account again there.

## Fonts

The app carries two fonts for code, both under the SIL Open Font License 1.1: JetBrains Mono
(`licenses/JetBrainsMono-OFL.txt`) and IBM Plex Mono (`licenses/IBMPlexMono-OFL.txt`).

## Version

`VERSION` holds the version name. The version code is the number of commits.

## Releases

A release is the tag `v<VERSION>` with `Revue-<VERSION>.apk` attached.

1. Raise the number in `VERSION`, write what is new into `docs/releases/v<VERSION>.md`, commit and push.
2. Run `scripts/release.sh`. It checks that `main` is pushed and the tag is free, and publishes the release
   with those notes.

Every build that goes onto a phone has to be signed with the same key, or Android refuses to install it over
the copy that is there. That key is the debug key of the Mac the app is built on (`~/.android/debug.keystore`).
So, until GitHub is given that keystore, `release.sh` builds the APK on the Mac and attaches it itself.

To let GitHub build the release instead, put the keystore into the repository once:

```sh
base64 -i ~/.android/debug.keystore | gh secret set DEBUG_KEYSTORE_BASE64 -R shumer/Revue-android
```

From then on `release.sh` only publishes, and the Release workflow (`.github/workflows/release.yml`) runs the
tests, builds, prints the fingerprint of the signature and attaches the APK. The CI workflow
(`.github/workflows/ci.yml`) runs the tests and a build on every push to `main`.
