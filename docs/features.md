# Features

What Revue for Android does today. Updated in the same commit as the feature it describes. The Mac app's
`docs/features.md` is the reference for behaviour; this file lists what the phone has of it.

## Accounts

- Several GitHub accounts, each with its own personal access token (classic or fine-grained) and its own API
  address ("Advanced: another API address", for hosts other than `api.github.com`). The address has to be
  `https`.
- A token is checked before it is saved ("Check token"). The check shows the user, the kind of token, its
  scopes and expiry, and warns about missing scopes (`repo`, `read:org`) and about organizations that still
  need SSO authorization, with a button to authorize when GitHub sent the link. A fine-grained token reports
  no scopes, and the screen says so instead of showing none.
- Tokens are stored encrypted with a key in the Android Keystore, one entry per account. Adding a second token
  for the same user and host replaces the first.
- The account switcher opens from the login at the top right of the queues: choose an account, add one, or
  remove one. Removing asks for confirmation and deletes the token from the phone.
- With no account, the app opens on "Add account".

## Queues

- Two queues, switched in the bar at the bottom: "Waiting for review" (open pull requests where your review is
  requested) and "My pull requests" (open ones you opened), across all repositories, most recently updated
  first. Both come from GitHub search, so a classic token that is not authorized for an organization silently
  misses that organization; the empty "Waiting for review" screen says so.
- A row shows the title, the repository and number, the author and when it last changed ("5m", "3h", "2d",
  "6w", "1y"). Under them, each only when there is something to say: the state as a word for a draft, merged
  or closed pull request (an open one has none), the checks of the last commit (passed, failed, running), the
  review (approved, changes requested, review required), the number of comments, and the number of unresolved
  threads.
- The list loads 30 rows and adds the next 30 when its end scrolls into view.
- Pull down to refresh. The list is also read again quietly, rows changing in place, when the app comes back
  to the front and when you switch between the queues.
- A list that could not load says why and has "Try again". A refresh or a next page that failed keeps the rows
  on screen and says so next to them.

## Pull request

A short screen for now, opened by a tap on a row: the title, the state, the author and when it last changed,
the branches ("head into base", with the fork named when there is one), how many commits, files and lines
changed, and the description as plain text. "Open on GitHub" opens the pull request in the browser.

## Appearance

Light and dark, following the phone. English only.

## Not built yet

- The full pull request screen: conversation, threads with reply and resolve, checks, reviewers and Copilot,
  approve, merge (stage 2).
- The description rendered as Markdown, avatars, labels on rows, the count on "Waiting for review".
- Repositories and files, releases, notifications.
- The Windows desktop app.
