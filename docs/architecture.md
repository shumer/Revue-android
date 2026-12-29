# Architecture

How Revue for Android is built. Updated in the same commit as the code it describes.

## Modules

- `shared`: the GitHub client, models, stores and pure logic. Kotlin common code only: no Android imports and
  no Compose, so the Windows desktop app can sit on it later. Its tests run on a bare JDK through the `jvm`
  target (`./gradlew :shared:jvmTest`).
- `ui`: the screens, in Compose Multiplatform, for Android and for the JVM (`com.shumer.revue.ui`). All of
  it is common code: there is no `expect`/`actual` and nothing written for one platform. It formats and
  lays out; anything that can be wrong lives in `shared`. CI compiles it for the JVM
  (`./gradlew :ui:compileKotlinJvm`), which is what the desktop app builds on.
- `desktopApp`: the app for Windows, see "The desktop app for Windows" below.
- `androidApp`: what is Android and nothing else. `MainActivity`, `AndroidPlatform.kt` (the implementations
  of the interfaces below and the one `AppState` of the process), `KeystoreTokenVault.kt` (with
  `PrivateFile`), `Notifications.kt` (with the background job) and `Updater.kt` (the package installer).

## What a platform provides

The screens and the logic never ask which platform they run on. A host app (Android now, the desktop app
next) hands them these, and that is the whole contract between the two sides.

Outside the screen, in `shared` (`Platform.kt`), given to `AppState(platform)`:

- **`Platform`**: `version` (as `VERSION` states it), `vault: TokenVault`, `installer: UpdateInstaller`,
  `notifier: ReviewRequestNotifier`, `file(name): TextFile` (a private file of the app by name:
  `accounts.json`, `settings.json`, `preferences.json`, `review-requests.json`) and `formatDate(instant)`
  (a day as the device writes dates). `formatDate` has its implementation in the interface, on `java.time`:
  both targets of `shared` are JVMs, so common code may use the JDK, and a platform does not repeat it. A
  target that is not a JVM would have to take that out of common code first.
- **`TokenVault`**: `token(accountId)`, `store(token, accountId)`, `removeToken(accountId)`. Android keeps
  tokens sealed with a key in the Keystore.
- **`TextFile`**: `read(): String?` (null when nothing was written yet) and `write(text)`.
- **`UpdateInstaller`**: `isBuild(assetName)` says which file of a release is this platform's build, and
  `install(update, bytes)` puts it in front of the person. A release holds a build for each platform
  (`Revue-<version>.apk` for Android), and a release without this platform's build is not an update here.
- **`ReviewRequestNotifier`**: `isAllowed`, `post(messages)`, `schedule(enabled)` for the look that
  runs while the app is not on screen, and `cadence`, the sentence the settings show about how often the
  queues are looked at, which depends on what the system allows in the background.

A screen of a phone is its content inside a bar. A wide window lays the same content out in columns, so
the content can be taken without the phone's part, and there is one function for both:

- `RevueApp` takes the root as a slot, `root`, with the phone's `AppRoot` by default. The theme and the
  settings that reach every screen are set once, around whatever root the host gives.
- `ScreenStack(app, account, stack, onStack)` draws the screens opened on top of a list, a list of
  `Screen`, the last one shown and the others kept composed. `AppRoot` draws it over the queues; a wide
  window draws it in a column. Which screen opens which is written there once.
- `BackgroundWork(app)` is what the app does by itself while it is open: the look at the review queues,
  the look for a newer release, the background schedule and the question about notifications. Every root
  calls it once.
- `QueueList` is one queue (with `selected`, the pull request open next to it, which a phone never has)
  and `RepositoriesList` the repositories, without the bar and the tabs of
  `QueuesScreen`. `UpdateNotice` and the count in `app.reviewRequests.waiting` are what the bar adds.
- `AccountList` is the accounts, without the sheet `AccountSheet` puts them in.
- `SettingsContent` is the settings, without the bar of `SettingsScreen`.
- The screens whose bar carries their own actions (a pull request, a check, a commit, a repository, a
  release and the forms) keep the bar: it is their title and their reload, menu and "Review". What a phone
  adds to it is the arrow that leaves the screen, drawn by `BackButton`. A host that shows such a screen in
  a column provides `LocalLeavesByArrow` as false, and the arrow is drawn only for a step inside the screen
  (a file of a pull request, a folder of a repository). `onBack` is still called when the screen ends
  itself: a release was deleted, a form was sent, a leave was confirmed.

The words on the screens name no platform: "this device", "select", "choose". What is true of one platform
only (how often the background look runs) is a text the platform gives.

On the screen, in `ui` (`PlatformUi.kt`), given to `RevueApp(app, ui, ...)` and read by the screens through
`LocalPlatformUi`:

- **`PlatformUi`**: `BackHandler(enabled, onBack)` (a composable: the platform's way of going back),
  `pickFile(): PickedFile?`, `saveFile(name): FileSink?` and `askForNotifications(): Boolean`. The three
  suspend until the person answered the platform's own dialog. `PickedFile` carries the name, the size
  when known, the content type and `read`, which loads the bytes only when asked. `FileSink.write(bytes)`
  writes to the place that was chosen.
- `Sheet(onDismiss, content)`: something to choose or fill in over the screen (a review, a merge,
  reviewers, labels, a milestone, the accounts). It has an implementation: the sheet a phone slides up from
  the bottom. A platform with a wide window overrides it with a dialog. Every sheet of the app goes through
  `Sheet` in `Common.kt`, which calls it; no screen names `ModalBottomSheet`.
- `selectsText`, false unless a platform says otherwise: whether text is selected by dragging a pointer
  over it. Where it is, a line of a diff starts a comment from its number and its text is selectable, and
  the screen of a check is one `SelectionArea`, so a mouse takes several lines of a log at once. A text
  that is selectable by itself is wrapped in `Selectable`, which adds nothing inside such an area.
  A drag starts a selection only where the press lands on a text, not on the space around one. So with a
  pointer the texts of the log cover their rows: the space left of a line is part of the text (`inset` of
  `CodeText`), and the title of a group is as wide as its row, which is no taller than the title. The
  search field stands in `DisableSelection`: its label is not text of the log.

A keyboard reaches the screens in two ways, and neither asks which platform it is:

- `Shortcuts` (in `shared`, with tests) is where a screen offers an action: reload, open on GitHub, go to
  the search field, a tab. A screen calls `OnShortcut(shortcut) { ... }` next to the button that does the
  same; a screen kept under another is passed over, so the screen in front answers. The registry is
  `app.shortcuts`. A host maps its keys to `Shortcut` and calls `app.shortcuts.run(shortcut)`, which says
  whether a screen took it. Android calls nothing, so nothing happens there.
- Sending what is being written is `Modifier.sendsOnCtrlEnter(enabled, onSend)` on the field, or on the
  form around it: a screen can show several fields, and the one with the cursor is the one meant. It does
  what the button does and nothing while the button is disabled. A merge has no such key: it stays a
  deliberate press.

What a host does: make a `Platform`, make one `AppState` from it, and call `RevueApp` inside its window
or activity. `RevueApp` applies the theme and the settings and shows `AppRoot`, the stack of screens of a
phone. Its `chrome(dark)` parameter lets the host colour what is around the screens. Every screen is a
function of its own with a `Modifier`, its data and callbacks, and none of them knows `AppRoot`: a host
with a wide window can lay the same screens out side by side under a root of its own. `OpenTarget` is how
a host asks for a pull request to be opened (a tapped notification on Android).

Three things a host has to know: `AppState.scope` runs on `Dispatchers.Main`, which a desktop JVM gets from
`kotlinx-coroutines-swing`; opening a link goes through Compose's `LocalUriHandler`, which every target
has; and the fonts of code are Compose resources of `ui` (`com.shumer.revue.ui.resources.Res`), so they
come with the screens.

## Calling GitHub

Every call goes through `GitHubClient` (`shared/.../GitHubClient.kt`), a port of the Mac app's client.

- **Transport.** The client hands an `HttpRequest` (method, URL, query pairs, headers, body) to an
  `HttpTransport`. The real one is `KtorTransport` on the OkHttp engine, with nothing installed: no cookies,
  no cache, no logging. Tests use `StubTransport`, a table of replies keyed by URL path. Whatever the engine
  throws becomes `GitHubError.Network`.
- **Headers.** `Authorization: Bearer <token>`, `Accept`, `X-GitHub-Api-Version: 2022-11-28`,
  `User-Agent: Revue`. The token is nowhere else: `HttpRequest` is not a data class, so it has no generated
  `toString` that could print it.
- **Decoding.** kotlinx.serialization with `ignoreUnknownKeys`. Only the fields the app uses are modelled; a
  field GitHub may omit is nullable with a default. REST models spell snake case out with `@SerialName`;
  GraphQL models use camel case as it comes. A body that does not decode throws, and the person sees it.
- **Errors** (`GitHubError`): `401` is `Unauthorized`; `403` with `X-GitHub-SSO: required` is `SsoRequired`
  with the authorization link; `403` or `429` with `X-RateLimit-Remaining: 0` is `RateLimited` with the reset
  time; anything else is `Http(status, message)` with the `message` field of the body when there is one.
  GraphQL answers `200` and reports a failure in the body, which becomes `GraphQL(message)`.
  `ErrorText.describe` is the only place that words an error for the person.
- **Paging.** `list` reads one page and takes "is there more" and the page count from the `Link` header.
  `search` takes the count from `total_count`, capped at the 1000 results GitHub search can reach.
- **Conditional requests.** A `GET` whose answer carried an `ETag` is kept in memory, per client and so per
  account (300 entries, bodies up to 2 MB). The next identical `GET` sends `If-None-Match`, and a `304`,
  which does not count against the rate limit, returns the kept body.
- **Changes.** `send` sends a `POST`, `PATCH`, `PUT` or `DELETE` with a JSON body built by hand, in the snake
  case GitHub wants. A change is never conditional, never cached and never repeated.
- **Long lists.** `listAll` reads a list page after page, up to five pages of 100, and says when GitHub has
  more. A page that fails fails the whole list: half a conversation is not shown as all of it.
- **GraphQL** is used only where REST has nothing: the signals of list rows, review threads, draft and ready,
  Copilot as a reviewer. On GitHub Enterprise Server REST
  lives under `/api/v3` and GraphQL under `/api/graphql`, so the `v3` segment is dropped for it.

### Endpoints in use

| What | Call |
|---|---|
| Who the token belongs to, its scopes and expiry | `GET /user` (headers `X-OAuth-Scopes`, `GitHub-Authentication-Token-Expiration`) |
| Whether SSO hides organizations | `GET /user/orgs?per_page=1` (header `X-GitHub-SSO`) |
| Waiting for review | `GET /search/issues?q=is:pr is:open review-requested:@me archived:false&sort=updated` |
| My pull requests | `GET /search/issues?q=is:pr is:open author:@me archived:false&sort=updated` |
| Checks, review, comments and open threads of the rows | GraphQL `nodes(ids:)` on `PullRequest`, one request per page |
| Organizations of the user | `GET /user/orgs`, up to 5 pages |
| Repositories of an owner | `GET /user/repos?affiliation=owner&sort=pushed`, `GET /orgs/{org}/repos?sort=pushed`, 30 a page |
| Repositories by name | `GET /search/repositories?q={name} in:name fork:true user:{login}` |
| One repository, with its parent when it is a fork | `GET /repos/{owner}/{name}` |
| Branches, by a part of the name | GraphQL `repository.refs(refPrefix: "refs/heads/", query:, first: 50)`; REST cannot search |
| Files of a branch | `GET .../git/trees/{ref}?recursive=1`, one call, GitHub says when it is cut |
| A file | `GET .../contents/{path}?ref=`, Base64, at most 1 MB |
| Blame | GraphQL `object(expression:) { ... on Commit { blame(path:) } }` |
| History of a branch or a file | `GET .../commits?sha=&path=`, 30 a page |
| One commit with its files | `GET .../commits/{sha}` |
| Pull requests of a repository | `GET .../pulls?state=&sort=updated&direction=desc`, 30 a page, plus the marks |
| Create a pull request | `POST .../pulls` |
| One check run, its annotations | `GET .../check-runs/{id}`, `.../check-runs/{id}/annotations`, the first 100 |
| An Actions job, its log | `GET .../actions/jobs/{id}`, `.../actions/jobs/{id}/logs` (text) |
| Jobs of the newest attempt of a run | `GET .../actions/runs/{id}/jobs?filter=latest` |
| Re-run a job, cancel a run | `POST .../actions/jobs/{id}/rerun`, `POST .../actions/runs/{id}/cancel` |
| Workflow runs a release started | `GET .../actions/runs?event=release&branch={tag}` |
| Releases, the latest one, one release | `GET .../releases`, `.../releases/latest`, `.../releases/{id}` |
| Tags | `GET .../tags`, the newest 100 |
| Notes for a release | `POST .../releases/generate-notes` |
| Create, change, delete a release | `POST .../releases`, `PATCH`/`DELETE .../releases/{id}` |
| Attach a file | `POST {upload_url}?name=`, on the upload host |
| Download a file | `GET .../releases/assets/{id}` with `Accept: application/octet-stream` |
| Details of a pull request | GraphQL `pullRequest { assignees labels milestone participants closingIssuesReferences ... }` |
| Projects of a pull request | GraphQL `projectItems`, asked apart: a classic token needs `read:project` |
| Labels, milestones of a repository | `GET .../labels`, `.../milestones`, the first 100 |
| Assign, label, milestone, lock | `POST`/`DELETE .../issues/{n}/assignees`, `PUT .../issues/{n}/labels`, `PATCH .../issues/{n}`, `PUT`/`DELETE .../issues/{n}/lock` |
| Maintainers may edit | `PATCH .../pulls/{n}` with `maintainer_can_modify` |
| Subscribe, unsubscribe | GraphQL `updateSubscription` |
| One pull request | `GET /repos/{owner}/{name}/pulls/{number}` |
| Conversation | `GET .../issues/{number}/comments`, `.../pulls/{number}/reviews`, `.../pulls/{number}/commits`, `.../issues/{number}/events`, each up to 500 |
| Review threads | GraphQL `repository.pullRequest.reviewThreads`, 50 a page, every page |
| Changed files | `GET .../pulls/{number}/files`, 30 a page, a page when it is scrolled to |
| Checks of the head commit | `GET .../commits/{sha}/check-runs` and `.../commits/{sha}/status`, 100 of each |
| Where Copilot stands | GraphQL `repositoryCopilotCodeReviewSettings` and `reviewRequests` |
| Merge methods of the repository | `GET /repos/{owner}/{name}` |
| People to ask for a review | `GET .../assignees`, the first 100 |
| Comment | `POST .../issues/{number}/comments` |
| Review (comment, approve, request changes) | `POST .../pulls/{number}/reviews` with the commit on screen and the pending comments on lines |
| Reply in a thread | `POST .../pulls/{number}/comments/{id}/replies` |
| Edit, delete an own comment | `PATCH`/`DELETE .../issues/comments/{id}` and `.../pulls/comments/{id}`, `PUT .../pulls/{number}/reviews/{id}` for the summary of a review, which is never deleted. `CommentId` names which of the three |
| Edit the description | `PATCH .../pulls/{number}` with `body` |
| Resolve, unresolve a thread | GraphQL `resolveReviewThread`, `unresolveReviewThread` |
| Close, reopen | `PATCH .../pulls/{number}` |
| Draft, ready for review | GraphQL `convertPullRequestToDraft`, `markPullRequestReadyForReview` |
| Merge | `PUT .../pulls/{number}/merge` with the method and the commit on screen |
| Delete the branch | `DELETE .../git/refs/heads/{branch}` |
| Ask for a review, take it back | `POST`, `DELETE .../pulls/{number}/requested_reviewers` |
| Ask Copilot for a review | GraphQL `requestCopilotCodeReview` |

Both queues go through search, so a classic token that is not authorized for an organization silently misses
that organization. A failure of the signals request only leaves the marks out; the list is still shown.

## Tokens and accounts

- `TokenInspector` checks a token before it is saved: the user, the kind by prefix (`ghp_` classic,
  `github_pat_` fine-grained, `gho_` OAuth), the scopes (none are reported for fine-grained tokens), the
  missing ones among `repo` and `read:org`, the expiry, and the SSO standing.
- `AccountStore` keeps the list of accounts and the selected one, and one `GitHubClient` per account so its
  response cache survives between screens. A second token for the same user and host replaces the first.
- The API address must be `https` (`ApiAddress.parse`): the token travels in a header.

## State

Stores are plain classes with a `StateFlow` and suspend functions. They have no coroutine scope of their own
and are used from the main thread only.

- `PagedStore` is every paged list: it grows a page at a time (`loadMore`), starts over (`reload`, which is
  the first load, a retry and a pull to refresh) and re-reads the pages on screen in place (`refresh`, quiet:
  it shows nothing while it runs and drops its own failure). A generation counter drops the answer to a load
  that was overtaken by a newer one. Rows are de-duplicated by key, because a search can return a row again
  on the next page.
- `Loadable` is the state of one fetched thing: idle, loading, loaded, failed.
- `PullRequestStore` is the pull request screen: one `PullRequestState` with the pull request, the
  conversation, the threads, the checks and Copilot, each a `Loadable` of its own, so a token that may not
  read the checks still gets the rest. The conversation is kept as GitHub sent it and the timeline is worked
  out from it together with the threads: a review without a summary is shown only when it started a thread
  (the link is `pullRequestReview.databaseId` of the first comment of a thread). Threads that belong to no
  review on screen are listed after the conversation. The changed files are a `PagedStore` of the store
  (`files`), read only when the list is opened; a `ReviewFile` parses its patch once. Comments on lines are
  kept in the state as `pending` and leave it when the review that carried them is accepted; a refused review
  keeps them. The state finds the threads and pending comments of a line by its `DiffAnchor` (line and side),
  and the threads of a file whose line is not in the diff any more. Every change goes through one `send`, which lets one
  change run at a time and keeps the last refusal for the screen to show; after a change the part it touched
  is read again.
- `RepositoryListStore` is the repositories tab of one account: the owners, the selected one, the stars and
  a `PagedStore` whose loader follows the owner and the search text. Stars and the last owner are kept in
  `PreferencesFile`, one JSON file for every account.
- `RepositoryBrowser` is one repository: the branch on screen, its tree (`FileTree` turns GitHub's flat list
  into folders), the open file (`FileContent`: text, image, binary, too large) and its blame. A load that was
  overtaken by a change of branch or file is dropped. `CommitStore` is one commit, `NewPullRequestStore` the
  form for a new pull request.
- `BranchSearch` is what a branch picker offers: the first branches, or the ones GitHub finds for the typed
  text. `update` is called for every change of the text in a coroutine that the next change cancels, and
  that is the wait of 350 ms between key presses. It is the one store launched by a composable: it lives
  only while the picker is open. `BranchPicker` in `ui` is the only way to choose a branch, on the
  repository screen, in the form of a release and on both sides of a new pull request.
- `CheckStore` is one check: the run, its annotations, and for an Actions job the steps and the log, each
  loading and failing on its own. `JobLog.clean` strips the timestamps and the terminal codes and `errors` finds the error lines.
  `JobLog.parse` turns the cleaned log into lines with a mark (error, warning, notice, command, debug, the
  heading of a group) and the group each is folded with; `visible` and `openAtStart` say what is on screen,
  `firstError` and `lineOf` where to go. `listIndex` says where a line stands in the list, and null until
  the list holds the log: the screen waits for that before it scrolls to the first error. `LocalLogFontSize` carries the size of the log to `logStyle()`.
  It is pure and has no Compose in it, so the Mac app can port it as it is.
- `ReleaseStore` is one release with the jobs it started; `ReleaseFormStore` sends the form. The list is a
  `PagedStore` over `releasePage`, which marks the latest release and the builds.
- A store that changes something sends it through `MutableStateFlow.send` (`PagedStore.kt`): one change at
  a time, and a refusal kept in the state for the screen to show.
- **Files.** `GitHubClient.getBytes` and `upload` are the only calls that carry bytes, and `HttpRequest`
  says so (`wantsBytes`, `bytes`). An upload goes to another host with the token, so `upload` first checks
  that the address GitHub gave is the upload host of this account over https, and refuses anything else.
  Files are held in memory, so the app handles them up to 50 MB (`ReleaseRules.ASSET_LIMIT`). The Android
  side only picks the place: the system file picker gives a `Uri` to read from or write to, so the app asks
  for no storage permission.
- The details of a pull request live in `PullRequestStore` (`details`, `projects`, the labels and milestones
  of the repository), read when the block is opened and again after every change. `Mention` finds the login
  being typed before the caret and who fits it.
- `ReviewRequestWatcher` reads the first page of the review queue of every account, without the marks of
  the rows, and returns what is new since the last look; what it saw is kept in `review-requests.json`, so
  a request that came while the app was closed is still news, and the first look at an account announces
  nothing. It also holds how many wait, for the count on the tab. `ReviewRequests.messages` turns the news
  into notifications. `SettingsStore` keeps `AppSettings` in `settings.json`.
- `CodeHighlight` colours code without a grammar per language: comments, strings, numbers and common
  reserved words, by the extension of the file. Small on purpose, and it never changes the text.
- Pure logic next to it, all with tests: `Timeline` (order, blocks of commits, wording and joining of events,
  the last verdict of each reviewer), `CheckSummary` and `Check.current` (a run that was run again does not
  count), `MergeStanding`, `ReviewRules`, `DiffParser` (the last lines of the hunk a thread was written on),
  `MarkdownContent` (the HTML bots write turned into Markdown and folding sections).

## The screens and the Android app

- `AppState` holds what outlives a screen: the `AccountStore`, one `PagedStore` per account and queue (so
  coming back to a list shows its rows at once), and the coroutine scope loads run in. A load is launched in
  that scope, not in the scope of a composable: a load cancelled because its screen left composition would
  leave the store saying "loading" for ever.
- The pull request screen makes its own `PullRequestStore` (nothing else needs it) but still launches every
  load and change in `AppState.scope`. It is split by part: `PullRequestScreen.kt` (the list and the comment
  box), `Conversation.kt` (entries, events, threads with the hunk), `PullRequestCards.kt` (reviewers, checks,
  merge, the sheets), `FilesScreen.kt` (the list of files and the diff of one) and `MarkdownText.kt`.
- The files and a diff are not screens of the navigation stack: they are shown by `PullRequestScreen` in
  place of the conversation, with its own Back. That keeps one store, and with it the threads and the
  pending comments, for the conversation and the diffs alike. While it is on screen it asks the store every 15 seconds
  (`Polling.CHECKS_INTERVAL`) to read running checks and an awaited Copilot review again; the store does
  nothing when neither is the case.
- Markdown is drawn by `MarkdownText`: `MarkdownContent` in `shared` first turns bot HTML into Markdown and
  folding sections, then the renderer draws each block. Images are loaded by Coil through the renderer's own
  bridge, without the token.
- Avatars go through `Avatar` in `Common.kt`: a letter until the picture is there, and only `https` addresses
  are loaded.
- Navigation is a small stack in `MainActivity.kt` (the first screen, then "Add account", a pull request, a
  repository, a commit, a check, a release or a form on top), with the system Back popping it. Every screen
  of the stack stays composed and only the one on top is placed (`Layer`), so going back finds a screen as it
  was left: its scroll position, its data, a review being written. A screen takes Back through
  `ScreenBackHandler`, which only answers on the screen on top. The scroll positions of the queues are kept
  above the screens.
- `AppState` is one for the whole process (`RevueProcess.app` on Android), because the screen and the
  background look share the accounts and the record of what was seen. `checkReviewRequests` runs one look at a time.
- **Notifications** (`Notifications.kt`). While the app is on screen the look runs every 5 minutes from
  `AppRoot`. In the background the system runs `ReviewRequestJob` through `JobScheduler`, a platform API,
  about every 15 minutes while there is a network; no library is needed for it. A notification carries the
  account and the pull request in its intent; `MainActivity` is `singleTop`, reads them in `onCreate` and
  `onNewIntent`, and `AppRoot` switches the account and opens the pull request. The token is never part of
  an intent or a notification.
- **Repositories tab.** `RepositoryListStore.open` reads the owners and the first page; until an owner was
  chosen the organizations are read first and the first of them becomes the choice. `listed` leaves the
  starred repositories out of the list under them, and `completeStars` asks GitHub what a starred fork was
  made from, because a list of repositories does not say.
- **Updates.** `UpdateCheck` in `shared` decides which release counts and `SemanticVersion` compares
  versions; `UpdateStore` reads `releases/latest` of `shumer/Revue-android` with a client that has no token,
  and gives the bytes of the build to the `UpdateInstaller` of the platform. On Android that is `Updater`: it
  writes the file into `cache/updates`, checks the package name and the version in it, and opens the system
  installer through a `FileProvider` that exposes that one folder. `AppRoot` runs the look 30 seconds after
  launch and every six hours. `UpdateNotice` is the one row shown in the queues and in the settings.
- `KeepCurrent` reads a list when its screen is shown, when the app comes back to the front and every
  minute while it stays there; it stops for a screen under another one and for an app in the background.
- `LocalCodeFont` carries the font the same way, and everything that shows code or a name from code reads
  it there: `codeStyle()`, the code of Markdown, file paths, branch names. The two fonts that are not the
  system's are Compose resources of `ui` (`composeResources/font`), with their licences in `licenses/`. `LocalBothLineNumbers` tells a
  line of a diff whether to draw the old number too.
- `LocalCodeFontSize` carries the size chosen in the settings to `codeStyle()`, which every file, diff,
  blame and log is drawn with. `LocalMentions` gives every comment field under a pull request the people
  it can name; `CommentField` shows them above the field, where the keyboard does not cover them.
- `OnShown` runs a load when a screen appears and again when it comes back on top, so a list shows what the
  screen above it changed.
- Every paged list is drawn by `pagedItems` in `Common.kt`: the first load, its failure, the empty list, the
  rows and the next page behave the same everywhere.
- The activity handles rotation and the light and dark switch itself (`configChanges`), so Compose redraws
  and nothing is rebuilt from nothing.
- A link that came from GitHub (the pull request page, the SSO authorization page) is opened only when it is
  an `https` address.

## Storage

- **Tokens**: `KeystoreTokenVault`. Each token is sealed with AES/GCM under a key in the Android Keystore
  (alias `revue.tokens`) and kept, with its IV, in the private preferences file `tokens`, one entry per
  account id. The key cannot be exported, so the ciphertext is useless off the device. A token that cannot be
  decrypted is an error that tells the person to add the account again.
- **Accounts**: `accounts.json` in the app's private files: ids, logins, API addresses, token kinds. Never a
  token.
- A token being typed lives in memory only (`remember`, not `rememberSaveable`), so it is not written into
  saved instance state.
- Backup is off (`allowBackup="false"`): the tokens could not be opened on another device anyway.
- Nothing else is cached on disk.

## Build

Gradle 8.11.1 through the wrapper, Kotlin 2.1.20, AGP 8.7.3, Compose Multiplatform 1.7.3, Ktor 3.0.3. All
versions are in `gradle/libs.versions.toml`. minSdk 26, target and compile SDK 35.

The lifecycle library is the one JetBrains publishes for every Compose target
(`org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose` 2.8.4); on Android it resolves to the androidx
artifact. `compose.components.resources` of Compose Multiplatform carries the fonts.

Two libraries beyond the platform ones, both Apache 2.0 and both pinned to the last release built for Compose
Multiplatform 1.7 and Kotlin 2.1: Coil 3.1.0 (`coil-compose`, `coil-network-okhttp`) loads avatars, and
`com.mikepenz:multiplatform-markdown-renderer-m3` 0.31.0 draws Markdown. Both are multiplatform, so the desktop
app can use them too. Moving either forward means moving Compose and Kotlin with it.

## The icon

The app icon is the one of the Mac and the iPhone app: three lines of a diff and a tick of approval on a
dark blue plate. It is three vector drawables in `androidApp/src/androidMain/res/drawable`, with the
coordinates of `scripts/make-icon.swift` in `shumer/Revue`: the plate the Mac draws at 824 of 1024 is the
72dp an adaptive icon keeps after its mask, so the motif stays inside the 66dp safe zone under a round and
a square mask alike. `ic_launcher_monochrome` is the same drawing in one colour for a themed icon, and
`ic_stat_review` is it again for the status bar. When the Mac drawing changes, these follow by hand.

## The desktop app for Windows

`desktopApp` is the app for Windows on Compose Multiplatform Desktop, on the `jvm` target of `shared`. It is
started with `./gradlew :desktopApp:run`.

- **The window** (`DesktopRoot.kt`) is laid out for a wide screen, in three parts: a side panel (the
  account, the two queues with the count of what waits, the repositories, the settings), the list chosen
  there, and to the right of it what was opened from the list. The screens are the ones of `ui`. The list
  stays on show whatever is opened, and a mouse has no pull gesture, so reading a list again is a button.
- **`Navigation`** is where the person is: the list chosen in the side panel and the screens of the right
  part, the last one on top. What is opened from a list starts the right part over; what is opened from a
  screen goes on top of it. Another account starts with nothing open.
- **What comes from `ui`.** `DesktopRoot` is the `root` given to `RevueApp`, so the theme and the settings
  are provided once. `BackgroundWork` runs the looks, `QueueList` is a queue and marks the pull request
  that is open next to it, `ScreenStack` draws the right part, and `AccountList` is the accounts, shown in
  a menu under the account. The first screen of the right part has no arrow to leave by
  (`LocalLeavesByArrow`): the list it came from is still on show. A screen opened on top of it has one.
- **Density.** Everything is drawn at 0.88 of the size of a phone (`DESKTOP_SCALE`, through `LocalDensity`):
  the sizes of `ui` are for a finger, and a mouse is finer.
- **`WindowsPlatform`** is the `Platform` of Windows. The version comes in as the system property
  `revue.version`, which the build sets from `VERSION`.
- **Keys** (`Shortcuts.kt`). `command` turns a key press into what it asks for: the keys of the Mac app
  with Control in place of Command, and the ones Windows is used to. Escape, Alt and Left or Control and
  `[` go back through `BackHandlers`. Control and comma open the settings. The rest name a `Shortcut` of
  `shared` and are offered to the screen in front first (`app.shortcuts.run`): Control and R or F5 to
  read it again, Control, Shift and O to open it on GitHub, Control and F to find in a file or a log,
  Control and 1 to 4 for its tabs. A reload no screen takes reads the list of the middle column again.
  Control and Enter is not here: the fields of `ui` send themselves.
- **Sheets and selection** (`WindowsPlatformUi`). `Sheet` draws a dialog in the middle of the window, closed
  by Escape or a click beside it, where a phone slides a sheet up. `selectsText` is true, so the text of
  a diff is selected with the mouse and a comment starts from the number of the line.
- **One copy** (`SingleInstance`). The first copy listens on a port of this machine only and writes its
  number to `instance.port` in the folder of the app. A later start, by the shortcut while the window is
  hidden, knocks there: the first copy answers with a greeting and shows its window, and the later one
  ends. A number nobody answers at, or a stranger answers at, counts as no copy.
- **Updates** (`WindowsUpdater`). The build of a release for Windows is `Revue-<VERSION>-windows.msi`.
  The download is written to `updates` in the folder of the app, in place of earlier ones, and
  `msiexec /i` is started on it: the installer of Windows shows its own window, where the person may
  still say no, and asks for the running app to be closed. Before that the download has to be of the
  size the release states and begin as an installer package does. The installer is not signed, so
  nothing tells who built it beyond its coming over HTTPS from the repository of the app.
- **Notifications** (`WindowsNotifier`). Windows shows a notification through an icon next to the clock,
  so the app keeps one there while it runs (`TrayIcon` of AWT, no library; the `Tray` of Compose
  answers a double click only). The window gives the notifier
  what it cannot have at its creation: the way to show a notification, the look at the queues and
  whether the window has the focus. Without the icon notifications count as not allowed. The screens
  look at the queues only while the person is in the window, so `schedule` starts a look of its own
  every 5 minutes that runs only while the window is behind others, minimized or hidden. The cross of the
  window hides it and leaves the app next to the clock: a click on the icon or "Open Revue" in its
  menu brings the window back, "Quit" there ends the app.
  A click on a notification brings the window back and opens its pull request next to the
  review queue (`Navigation.open`). Windows does not say which of several notifications was clicked, so
  after several the click leads to the review queue. Windows asks nothing before a notification and
  does not tell the app when the person switched them off in its settings.
- **`WindowsPlatformUi`** is the `PlatformUi`. A file is chosen and saved through the file dialog of
  Windows (`java.awt.FileDialog`). The way back is Escape: every `BackHandler` on show registers in
  `BackHandlers`, and the window hands the key to the one registered last among the enabled. A field or a
  dialog that wants the key gets it first.
- **Tokens**: `DpapiTokenVault`. Each token is sealed by the data protection of Windows (DPAPI, through
  `Crypt32Util` of JNA) and kept as one file per account, `tokens/<account id>.token`. The key belongs to
  the Windows user and never reaches the app, so the file is useless for another user or on another machine.
  A token that cannot be opened is an error that tells the person to add the account again. The account id
  becomes a file name, so an id with anything but letters, digits and hyphens is refused.
- **Files**: `%LOCALAPPDATA%\Revue`, with `accounts.json` as on Android: never a token.
- **The installer.** `./gradlew :desktopApp:packageMsi` writes `Revue-<VERSION>.msi` through `jpackage`
  (`nativeDistributions` in the build file). It carries its own Java, the one of the JDK that built it,
  with the modules `suggestRuntimeModules` found, so the JDK has to be an x64 one. It installs for the
  person, not the machine, so no administrator is asked for, into `%LOCALAPPDATA%\RevueApp` (not `Revue`,
  the default, which is the folder of the accounts and the tokens), and puts Revue into the Start menu and on
  the desktop. `upgradeUuid` never changes: it is how Windows knows that a newer installer replaces an
  older one. The installer is not signed, so Windows warns before it runs. The workflow
  `.github/workflows/windows.yml` runs the tests of the module and builds the installer on
  `windows-latest`, and keeps it as the artifact `Revue-<VERSION>-windows.msi`. When a release is
  published, its job `attach` adds the installer built from the tag to that release, since the Mac that
  makes the release cannot build one. Only that job may write, and it makes no release itself.
- **The icon.** The one of the Mac app. `desktopApp/icon.ico` (the installer, the shortcut, the installed
  app) and `src/jvmMain/resources/icon.png` (the window, the taskbar) are made from
  `Resources/AppIcon/Revue.iconset/icon_512x512@2x.png` of `shumer/Revue`: the transparent margin the Mac
  keeps for a shadow is cut, and the plate is scaled to 16, 24, 32, 48, 64, 128 and 256 pixels.
- **Windows on ARM.** Compose Multiplatform 1.7 has no desktop build for Windows on ARM, so the module names
  the x64 one (`compose.desktop.windows_x64`). The tests run on any JDK. Running the window needs an x64 JDK,
  also on an ARM machine, where Windows emulates it. The owner decided that emulation is enough, so Compose
  is not moved to 1.8, the first version with a build for Windows on ARM, for this alone.
- **Libraries**: JNA 5.17.0 (`jna-platform`, Apache 2.0) for the call into Windows, and
  `kotlinx-coroutines-swing`, which gives coroutines the main thread of a desktop app.
