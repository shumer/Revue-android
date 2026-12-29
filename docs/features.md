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
- The account switcher opens from the avatar of the account at the top right of the queues (the first letter
  of the login until the picture is there): choose an account, add one, or
  remove one. Removing asks for confirmation and deletes the token from the phone. "Settings" is in the same
  sheet.
- With no account, the app opens on "Add account".

## Queues

- The bar at the bottom switches between the two queues and the repositories.
- Two queues: "Waiting for review" (open pull requests where your review is
  requested) and "My pull requests" (open ones you opened), across all repositories, most recently updated
  first. Both come from GitHub search, so a classic token that is not authorized for an organization silently
  misses that organization; the empty "Waiting for review" screen says so.
- A row shows the author's avatar, the title, the repository and number, the author, up to three labels and
  when it last changed ("5m", "3h", "2d",
  "6w", "1y"). Under them, each only when there is something to say: the state as a word for a draft, merged
  or closed pull request (an open one has none), the checks of the last commit (passed, failed, running), the
  review (approved, changes requested, review required), the number of comments, and the number of unresolved
  threads.
- The "Review" tab carries the number of pull requests waiting for your review, as of the look the app takes
  at the queue every 5 minutes while it is open ("30+" when the queue is longer than one page).
- The list loads 30 rows and adds the next 30 when its end scrolls into view.
- Pull down to refresh. The list also keeps itself current: it is read again quietly, rows changing in
  place, when it comes on screen, when the app comes back to the front, and every minute while it stays
  there. The pull requests and the releases of a repository do the same. A list under another screen, or an
  app in the background, asks GitHub for nothing, and a read that fails this way leaves the list as it is.
- A list that could not load says why and has "Try again". A refresh or a next page that failed keeps the rows
  on screen and says so next to them.

## Repositories

- The third tab. An owner picker and the repositories of that owner, most recently pushed first, 30 at a
  time. The picker lists "My repositories" (your own, forks included) and your organizations by name. Until
  you choose, the first organization is shown when there is one, because your own list holds forks named
  like their originals; the choice is remembered per account.
- A row is the same everywhere: the name, a lock for a private one, the description, and a line with the
  owner, the language, when it was last pushed and "fork" for a fork. A long line is cut at the owner's end,
  never at the name.
- **Search** by name runs on GitHub (forks included), so it covers every repository of the owner. Typing
  "owner/name#12" or the address of a pull request page offers to open that pull request instead.
- **Starred**: the star on a row keeps the repository at the top of the tab, whichever owner is chosen, and
  it is not repeated in the list under it. A starred fork says what it was made from ("fork of owner/name").
  Stars are kept in the app per account, not on GitHub.
- A fork says "Fork of owner/name" on its own screen, and a tap there opens the original.

## Repository

Opened by a tap on a row. A branch picker and four tabs. The picker is the same wherever a branch is chosen:
a button with the branch, and a sheet with "Search branches". It shows the first 50 branches and, as you
type, the ones GitHub finds with that text anywhere in the name, so a branch of a repository with thousands
is reached by a part of its name. A long name wraps, "No branches match" and an error are said in words. The star, reload and
"Open on GitHub" are in the bar.

- **Code**: the folders and files of the branch, folders first. "Filter files" turns the list into the files
  whose path has every word typed, names first (the first 200), without asking GitHub. A file opens with
  three views:
  - **Source**: text with line numbers and colours for comments, strings, numbers and reserved words (files
    over 300 000 characters are shown without colours). Long lines wrap under their own code. Images are
    shown as images. A binary file and a file over 1 MB are not shown; a button opens them on GitHub.
  - **Blame** (text files): every line with the commit that last changed it, month, year, author and title,
    written once per run of lines. A tap on it opens the commit.
  - **History**: the commits that changed the file on the branch, newest first, paged.
  "Find in this file" above the source says how many lines match and steps through them.
  The README of the branch is shown under the files of its top folder, as Markdown. A repository too large
  for GitHub to list whole says so.
- **Commits**: the history of the branch, newest first, 30 at a time.
- **Pull requests**: Open, Closed or All, most recently updated first, paged, with the same marks as the
  queues. "New" opens the form for a new pull request.
- **Releases**: newest first, 30 at a time: the title, the tag, the marks Latest, Draft and Pre-release, who
  made it and when, how many files are attached, and how the workflows it started ended. "New" opens the form for a new release.

## New pull request

Where the changes come from and where they go, each a repository and a branch, then a title, a description
and "Create as draft". The repositories offered are the original, the repository on screen when it is a fork,
and your own fork of it; opened from a fork, the form starts as "fork into original". The branches of each are searched
on GitHub, as on the repository screen. The form says what is missing. The new pull request opens as soon as GitHub created it;
if GitHub refuses, its reason is shown and the form keeps what was typed.

## Commit

Opens from any commit row (the history of a branch or a file, the commits of a pull request, blame). The
title and the rest of the message, the author, when it was made, the full sha, the added and removed lines,
and a note for a merge commit. Under them the changed files (the first 300 GitHub sends), and a tap opens the
diff of one, the same view as in a pull request but read-only.

## Release

Opened by a tap on a row. The title, the marks, the author, the branch the tag was made from, the notes, the
jobs of the workflows the release started (looked at again every 15 seconds while one runs; a tap opens the
check) and the attached files with their sizes.

- A tap on a file saves it to a place on the phone you choose. Files over 50 MB are left to GitHub.
- The menu: **Edit**, **Publish** for a draft, **Attach a file** (picked on the phone, up to 50 MB),
  **Delete** and "Open on GitHub". Publishing and deleting ask first: publishing notifies everyone watching
  the repository, and a deleted release is gone for good while its tag stays.
- **The form**, for a new release or a change: the tag, typed or picked from the newest 100; for a new tag
  the branch it is made from, searched on GitHub; a title, a description, Draft and Pre-release. "Generate notes" asks GitHub to
  write the description from the pull requests merged since the release before, or since a tag you pick.
  Publishing from the form asks first. If GitHub refuses, its reason is shown and the form keeps what was
  typed.

## Check

Opened by a tap on a check of a pull request or of a release (a commit status is only a link and opens in the
browser). How it ended, the app that ran it, how long it took and when it started, then what it reported: annotations with
their file and line, and its summary. For a GitHub Actions job also:

- the lines the job marked as errors, on top; a tap on one goes to its line in the log and unfolds its group;
- its steps, each with its result and time;
- its log, made to be read on a phone: without the timestamps and the codes that colour a terminal, in the
  font of code at a size of its own (see Settings), a long line
  wrapped with its rest two characters in. The groups of the runner ("Set up job", "Run actions/checkout")
  are folded under their title and a tap unfolds one; the group a failure is in starts unfolded. Lines the
  runner marked are shown without the marker: an error and a warning tinted, a notice in the accent colour,
  a command with "$" in front, debug lines muted. A failed job opens on its first error. "Find in the log"
  searches every line, the folded ones too, and going to a match unfolds its group. A very long log shows
  its end. GitHub deletes old logs and gives none while the job runs; the screen says which.
- **Re-run job** for a finished job: the screen moves to the new attempt. **Cancel run** for a running one
  stops the whole workflow run and asks first.

A running job is looked at again every 15 seconds.

## Pull request

Opened by a tap on a row. One column, read from top to bottom:

- **Header**: the title, the state, the author and when it last changed, the branches ("head into base", with
  the fork named when there is one), how many commits, files and lines changed with the checks counted next
  to them, and the labels.
- **Files changed**: a line with the number of files (and of pending comments, see below) opens the list of
  changed files.
- **Open threads**: when review threads are unresolved, a line above everything else says how many, and "Show
  the first" scrolls to the first of them.
- **Reviewers** (open pull requests): Copilot first, with "Ask" and a choice of effort (Lite, Balanced, Max)
  where GitHub offers Copilot for the repository, then the last verdict of each reviewer and the people whose
  review is awaited. "Request review" opens a list of people who can be asked, filtered by login. A tap on an
  awaited person takes the request back, after a confirmation. The list leaves out the author and the people
  already asked. While a Copilot review is awaited the screen
  checks for it by itself. "Show its last review" in Copilot's menu scrolls the conversation to it.
- **Description** as Markdown, images included (an image of a private repository does not load: GitHub
  serves those to a signed-in browser only). A first heading that only repeats the title is left out.
- **Conversation**, oldest first: comments, reviews with their verdict, commits in blocks, and events in one
  line each (force-pushed, labelled, review requested, and so on). Copilot is signed "Copilot", not with its
  bot login. The HTML that bots write (Copilot's
  summary, folding sections) is shown as text and sections that fold.
- **Threads** stand under the review they were written in. A thread shows the file and line, the last lines
  of the hunk it was written on (added and removed lines tinted, long lines scroll sideways) and its
  comments. "Reply" answers in the thread; "Resolve thread" and "Unresolve thread" change its state. A
  resolved thread is folded to one line with "Show". Threads whose review is not on screen are listed after
  the conversation under "Other threads".
- **Checks** of the last commit: one line with the verdict and the counts, opening into the list of checks
  with who ran each and how long it took. It opens by itself when something failed or is still running, and
  running checks are read again every 15 seconds. A tap on a check opens it (see Check).
- **Merge**: what stands in the way in words ("Merging is blocked", "This pull request is a draft", ...),
  then "Merge..." with the methods the repository allows (the button names the method, and that tap is the
  confirmation). When merging is blocked the button says "Merge anyway..." and a line under it says that
  GitHub will refuse unless you may bypass the branch rules: someone who may can still merge, and the app
  cannot tell whether that is you. Then "Convert to draft" or "Ready for review", "Close pull request" (asks first) or "Reopen pull
  request", and after a merge "Delete branch" (asks first).
- **Details**, folded under the merge block and read when opened. Every change is sent at once:
  - **Assignees**: who is assigned; "Assign yourself" when nobody is; "Edit" lists the people who can be
    assigned, with a filter, and a login that is not in the list can be typed. A tap on an assigned person
    offers to remove them.
  - **Labels** in their colours; "Edit" lists the first 100 labels of the repository with a filter, and a
    tap sets or clears one while the list stays open.
  - **Projects** the pull request is in, shown only. A classic token reads them only with the
    `read:project` scope; without it the block says so.
  - **Milestone**; "Edit" lists the first 100 open milestones and "No milestone".
  - **Development**: the issues that merging closes. One opens on GitHub, because issues are not part of
    this app.
  - **Notifications**: "Subscribe" or "Unsubscribe".
  - **Participants**, each with the login next to the avatar.
  - For a pull request from a fork, whether maintainers may edit it, which its author can switch.
    "Lock conversation..." (asks first) and "Unlock conversation".
- **Mentions**: typing "@" in a comment field (the conversation, a reply, a comment on a line) lists the
  people it can name right above the field: the author, the reviewers and everyone who wrote in the
  conversation first, then the first 100 people of the repository. You are not in the list yourself. Typing narrows the list, a tap puts the
  login in. Any other login can still be typed by hand.
- **Edit** and **Delete...** stand under the comments you wrote, also on lines and in replies, here and on
  Files changed. Edit turns the text into a field with **Save** and **Cancel**; an empty text cannot be saved,
  a text that did not change is not sent, and if GitHub refuses, its reason is shown and the text stays in the
  field. Delete asks first and cannot be undone. The summary of your own review can be edited too, but not
  deleted: GitHub keeps a submitted review, and editing it leaves its verdict as it is. A review without a
  summary has nothing to edit. The description has **Edit** when you opened the pull request, and the field
  holds it as it was written. Texts of other people have no buttons, also where GitHub would let you change
  them.
- **Comment and review**: a box for a comment at the bottom, and "Review..." for a review with a summary:
  comment, approve or request changes. Requesting changes needs a summary; a comment review needs a summary
  or at least one pending comment on a line. The sheet says what is missing and how many pending comments go
  with the review.
- While a change is being sent a bar runs under the title and the buttons wait. A change GitHub refused is
  shown in a dialog with GitHub's reason, and what was typed stays in its box.
- A part that could not load (the conversation, the threads, the checks) says why in its place and has "Try
  again"; the rest of the screen stays. "Reload" in the bar reads everything again. "Open on GitHub" is in the
  menu.

## Files changed

- **The list**: the changed files, 30 at a time, the next 30 when the end scrolls into view. A row shows the
  name whole with its folder under it, the added and removed lines, "Added", "Removed" or "Renamed from ..."
  when the file was not simply edited, and how many unresolved threads and pending comments it has.
- **The diff** of a file, opened by a tap: the hunks with one line number (the line in the new file, or in
  the old one for a removed line; both with the setting for it), added and removed lines tinted, and the code in the same colours as in
  a file. A long line wraps under its own code,
  keeping its indentation, so nothing scrolls sideways. A file GitHub sends no diff for (binary, only renamed,
  too large) says so.
- **Ctrl+Enter** on a hardware keyboard sends what is being written (a comment, a reply, a comment on a
  line, a review, a new pull request, a release), as the button under the field does.
- **Comment on a line**: a tap on a line opens a box under it ("Select a line to comment on it"). "Add to review" keeps the comment as
  **pending**: nothing is sent yet, and it can be deleted. Pending comments live only while the pull request
  is open; leaving it with some asks first.
- **Review** in the bar, with the number of pending comments, opens the same review sheet as on the
  conversation. Sending it sends the summary and every pending comment in one request. If GitHub refuses, its
  reason is shown and nothing is lost.
- **Threads** that exist are shown under their line and can be replied to (sent at once), resolved and
  reopened; resolved ones start folded. Threads whose line is no longer in the diff are listed under the
  file.
- A comment is attached to one line. Comments on several lines and suggestions are not built.

## Settings

Opened from the account sheet.

- **Theme**: System, Light or Dark.
- **Code font**: the monospaced font of the phone, JetBrains Mono or IBM Plex Mono, and its size, 9 to 24.
  Files, diffs, blame, code inside comments and the names of files and branches are shown in it.
  Characters are never joined into ligatures: "!=" stays two characters.
- **Log font size**, 7 to 24, for the log of a job. Until it is chosen the log is a fifth smaller than code
  (10 for a code size of 12, about 60 characters a line on a phone); at 7 a line holds close to 90.
- **Show both line numbers in a diff**, off by default: the line of the old file next to the line of the new
  one. It takes the width of about six characters of code; long lines wrap as before.
- **Review requests**: a notification when a pull request starts waiting for your review. Every account is
  looked at every 5 minutes while the app is open, and about every 15 minutes in the background (the
  shortest period Android allows; the system may stretch it to save the battery). What was already seen is
  remembered between launches. Requests already waiting when an account is first looked at are not
  announced. Up to three new requests get a notification each, more get one for all of them. A tap opens
  the pull request (or the review queue), switching the account when needed. Only the first page of each
  queue is watched. Android asks once whether Revue may send notifications; when they are switched off for
  it in the system settings, this screen says so.

## Updates

Revue updates itself from the releases of `shumer/Revue-android`.

- It looks for a newer release 30 seconds after it starts and every six hours while it runs, unless "Check
  for updates automatically" in the settings is off. "Check now" there looks at once. The look needs no
  account and no token.
- A release counts when it is published, not a pre-release, has `Revue-<version>.apk` attached and a
  version above the running one, compared by number (0.10 is newer than 0.9).
- A newer release shows as "Version X is available" above the bar at the bottom of the queues and in the
  settings, with "What's new" (the release page) and "Install". Nothing is downloaded before that tap.
- "Install" downloads the APK, checks that it is Revue at the promised version, and hands it to the
  installer of the system, which asks before it updates. The first time Android asks to allow installs
  from Revue. Android refuses a build signed with another key than the installed copy. The accounts stay.
- A check or a download that failed says why, in the settings and next to "Install".

## Appearance

Light and dark, following the phone unless the settings say otherwise. English only.

## Not on the phone

Parts of the Mac app that were left out on purpose:

- **Review with Claude**: it works on a local clone with the Claude command line tool, and a phone has
  neither.
- **Keyboard shortcuts and the side column of a wide window**: there is no keyboard and one column.
- **Quick open** as a panel of its own: the search field of the Repositories tab does the same job (stars
  on top, search on GitHub, "owner/name#12" and the address of a pull request).

## Not built yet

As on the Mac: issues, the GitHub notification inbox, starting a workflow that is not a re-run, editing
files, comments on several lines and suggestions, editing the title of a pull request, teams as reviewers.

Only here:

- A file attached to a release, or saved from one, is held in memory, so it is limited to 50 MB.
- The Windows desktop app.
