# Architecture

How Revue for Android is built. Updated in the same commit as the code it describes.

## Modules

- `shared`: the GitHub client, models, stores and pure logic. Kotlin common code only: no Android imports and
  no Compose, so the Windows desktop app can sit on it later. Its tests run on a bare JDK through the `jvm`
  target (`./gradlew :shared:jvmTest`).
- `androidApp`: Compose screens, the token vault on the Android Keystore, the accounts file. It formats and
  lays out; anything that can be wrong lives in `shared`.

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
- **GraphQL** is used only where REST has nothing: the signals of list rows. On GitHub Enterprise Server REST
  lives under `/api/v3` and GraphQL under `/api/graphql`, so the `v3` segment is dropped for it.

### Endpoints in use

| What | Call |
|---|---|
| Who the token belongs to, its scopes and expiry | `GET /user` (headers `X-OAuth-Scopes`, `GitHub-Authentication-Token-Expiration`) |
| Whether SSO hides organizations | `GET /user/orgs?per_page=1` (header `X-GitHub-SSO`) |
| Waiting for review | `GET /search/issues?q=is:pr is:open review-requested:@me archived:false&sort=updated` |
| My pull requests | `GET /search/issues?q=is:pr is:open author:@me archived:false&sort=updated` |
| Checks, review, comments and open threads of the rows | GraphQL `nodes(ids:)` on `PullRequest`, one request per page |
| One pull request | `GET /repos/{owner}/{name}/pulls/{number}` |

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

## The Android app

- `AppState` holds what outlives a screen: the `AccountStore`, one `PagedStore` per account and queue (so
  coming back to a list shows its rows at once), and the coroutine scope loads run in. A load is launched in
  that scope, not in the scope of a composable: a load cancelled because its screen left composition would
  leave the store saying "loading" for ever. The pull request screen is the exception, its state is its own.
- Navigation is a small stack in `MainActivity.kt` (queues, then "Add account" or a pull request on top), with
  the system Back popping it. The scroll positions of the queues are kept above the screens.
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
