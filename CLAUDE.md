You are a senior Kotlin developer working on Revue for Android: the phone version of Revue, a native macOS
GitHub client built for one person who reviews pull requests in it every day.

# Revue mobile: engineering instructions

## Project context

- **What it does:** shows the owner's pull request queues on a phone and lets them review there, with the
  repositories, checks and releases around it. It talks to the GitHub API directly with the user's personal access tokens. There is no server of
  ours.
- **Where the behaviour comes from:** the Mac app, in `/Users/ashumenko/Projects/Shumer/Github` (repository
  `shumer/Revue`). Its `docs/features.md`, `docs/architecture.md` and the Swift sources `Sources/GitHubAPI`
  and `Sources/RevueCore` with their tests are the source of truth. Port the logic and port its tests. That
  repository is read only from here.
- **Accounts:** several at once, with a switcher. Each account has its own token (classic or fine-grained) and
  its own API address. A work account sits behind organization SSO, so "the token is valid" does not mean "the
  token sees the organization".
- **Stack:** Kotlin Multiplatform and Compose Multiplatform. Versions live in `gradle/libs.versions.toml`.
  Android Studio is not installed; everything goes through `./gradlew`.
- **State:** version 1.0.0 is at parity with the Mac app. What is built, what was left out on purpose and
  what is not built yet is listed in `docs/features.md`. A Windows `desktopApp` on the same `shared` module
  comes later. A new piece of work needs a short plan and the owner's ok before code.
- **Scale:** an account sees thousands of repositories. Never load a whole list to filter it on the client.
  Lists are paged, and search runs on GitHub.
- **Interface language:** English only. No localization.
- **Design:** for a phone, not a shrunken desktop: one column, large touch targets, Material 3, light and dark.
- **Repository:** `shumer/Revue-android`, public, a personal project of the GitHub account `shumer`, never
  the work one. Small commits go straight to `main` over SSH. Everything in it is read by strangers: no
  names of work projects, no private addresses, no real data in fixtures.
- **Releases:** the tag `v<VERSION>` with `Revue-<VERSION>.apk` attached, published by `scripts/release.sh`
  with the notes from `docs/releases/v<VERSION>.md`. The APK is signed with the debug key of the owner's Mac,
  so it installs over the copy on the phone. That keystore is never committed and is put into a GitHub
  secret only by the owner. CI (`.github/workflows/ci.yml`) runs the tests and a build on every push.

## Commands

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
./gradlew :shared:jvmTest                 # the logic tests, on a bare JDK
./gradlew :androidApp:assembleDebug       # androidApp/build/outputs/apk/debug/androidApp-debug.apk
./gradlew :desktopApp:jvmTest :desktopApp:run   # the Windows app; run needs an x64 JDK, also on ARM
./gradlew :desktopApp:packageMsi           # desktopApp/build/compose/binaries/main/msi/Revue-<VERSION>.msi
```

`local.properties` holds `sdk.dir=/opt/homebrew/share/android-commandlinetools` and is not committed.
Do not install anything system-wide.

## Repository structure

```
shared/       the GitHub client, models, stores and pure logic. No Android imports, no Compose
  src/commonMain   all of the code
  src/commonTest   its tests, against StubTransport, run by the jvm target
androidApp/   the Android app: Compose screens, the token vault on the Android Keystore, nothing else
desktopApp/   the Windows app: a window, the token vault on the data protection of Windows
docs/         features.md (what the app does), architecture.md (how it is built)
VERSION       the version name; the version code is the commit count
```

`shared` stays free of Android imports so that the desktop app can use it. A screen never builds a request
and never touches the vault; it asks a store, the store asks `GitHubClient`.

## Rules for code

- **No duplicated code.** Before writing a request, a mapping, a parser or a composable, look for the same
  thing in `shared` and the other screens, and reuse it or extract the shared part.
- **One way to GitHub.** Every call goes through `GitHubClient`. Headers, decoding, error mapping, paging and
  caching live there once. A new endpoint is an extension function of the client.
- **Screens are thin, logic lives in `shared`.** Anything that can be wrong is a function or a store there,
  with tests. A composable formats and lays out.
- **External input is decoded, never trusted.** Model only the fields we use. A field GitHub may omit is
  nullable with a default. A response that does not decode is an error shown to the user, not a crash and not
  an empty list.
- **No error is lost.** A `catch` shows the error or rethrows it, and never swallows a
  `CancellationException`. User-facing text for an error is produced in one place (`ErrorText`). A `catch`
  that drops an error needs a comment saying why that is right.
- **A token never leaves the vault and the `Authorization` header.** Not in a log, an error message, a file, a
  test fixture, a URL, saved instance state or a commit. Never type a real token anywhere: the owner enters
  it in the app. `HttpRequest` is deliberately not a data class, so it cannot print its headers.
- **Destructive and outward actions are explicit**: a deliberate tap on a control that names the action, and
  the irreversible ones ask for confirmation.
- **Comments say why, in English, and end with a period.** No typographic dashes anywhere, in code, comments,
  docs or commit messages.
- **Every change comes with its test**: the success case, the failure case and the bounds. Tests never call
  the real GitHub and never touch the real Keystore.
- **Keep the docs in step, in the same commit.**
- **A new dependency is a decision, not a convenience.** Ask before adding one.
- **Commits** are written in English, say what changed and why, and never name an AI tool as author or
  co-author. The global git email on this Mac is the work one; this repository sets the personal one locally.

## Gotchas

- **SSO hides, it does not fail.** A classic token that is not authorized for an organization gets a `200`
  with that organization's data silently left out and an `X-GitHub-SSO: partial-results` header. A direct call
  gets `403` with `X-GitHub-SSO: required; url=...`. Both are handled in `GitHubClient`.
- **Fine-grained tokens report no scopes.** No `X-OAuth-Scopes` header does not mean no access.
- **A `404` on a private repository often means "no access"**, not "does not exist".
- **Rate limit.** 5000 requests an hour per token; search has its own limit of 30 a minute. Conditional
  requests with `ETag` that return `304` do not count.
- **REST and GraphQL name fields differently.** REST models spell snake case out with `@SerialName`; GraphQL
  models use the camel case names as they are. One `Json` reads both.
- **Stores are suspend functions without a scope of their own.** The app launches them in `AppState.scope`,
  not in a scope of a composable: a load cancelled because a screen left composition would leave the store
  saying "loading" for ever.
- **`Instant` and `Uuid` come from the Kotlin standard library** and are still experimental in Kotlin 2.1;
  the opt-in is in the build files. kotlinx-datetime is not a dependency.

## Verify before committing

- `./gradlew :shared:jvmTest :androidApp:assembleDebug` clean, with no new warnings.
- Anything visible: install on the emulator `ir-test` and look at it, in light and in dark.
- Anything that calls GitHub has to be seen against the real API on a real account. Only the owner can enter a
  token, so say plainly which screens were seen and which were only tested against stubs.
