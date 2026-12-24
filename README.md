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

An update installs over the previous build and keeps the accounts, as long as both are signed with the same
key. Tokens are encrypted with a key in the Android Keystore of the device, so they do not survive a
reinstall after an uninstall, or a move to another phone: add the account again there.

## Version

`VERSION` holds the version name. The version code is the number of commits.
