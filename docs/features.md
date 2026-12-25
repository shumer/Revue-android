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
  remove one. Removing asks for confirmation and deletes the token from the phone.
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
- The list loads 30 rows and adds the next 30 when its end scrolls into view.
- Pull down to refresh. The list is also read again quietly, rows changing in place, when the app comes back
  to the front and when you switch between the queues.
- A list that could not load says why and has "Try again". A refresh or a next page that failed keeps the rows
  on screen and says so next to them.

## Repositories

- The third tab. An owner picker (you or one of your organizations; remembered per account), and the
  repositories of that owner, most recently pushed first, 30 at a time. A row shows the name, a lock for a
  private one, the description, the language and when it was last pushed.
- **Search** by name runs on GitHub (forks included), so it covers every repository of the owner. Typing
  "owner/name#12" or the address of a pull request page offers to open that pull request instead.
- **Starred**: the star on a row keeps the repository at the top of the tab. Stars are kept in the app per
  account, not on GitHub.

## Repository

Opened by a tap on a row. A branch picker (the first 100 branches) and four tabs. The star, reload and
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
  A repository too large for GitHub to list whole says so.
- **Commits**: the history of the branch, newest first, 30 at a time.
- **Pull requests**: Open, Closed or All, most recently updated first, paged, with the same marks as the
  queues. "New" opens the form for a new pull request.
- **Releases**: newest first, 30 at a time: the title, the tag, the marks Latest, Draft and Pre-release, who
  made it and when, and how the workflows it started ended. "New" opens the form for a new release.

## New pull request

Where the changes come from and where they go, each a repository and a branch, then a title, a description
and "Create as draft". The repositories offered are the original, the repository on screen when it is a fork,
and your own fork of it; opened from a fork, the form starts as "fork into original". The first 100 branches
of each are listed. The form says what is missing. The new pull request opens as soon as GitHub created it;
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
  the branch it is made from; a title, a description, Draft and Pre-release. "Generate notes" asks GitHub to
  write the description from the pull requests merged since the release before, or since a tag you pick.
  Publishing from the form asks first. If GitHub refuses, its reason is shown and the form keeps what was
  typed.

## Check

Opened by a tap on a check of a pull request or of a release (a commit status is only a link and opens in the
browser). How it ended, the app that ran it and how long it took, then what it reported: annotations with
their file and line, and its summary. For a GitHub Actions job also:

- the lines the job marked as errors, on top;
- its steps, each with its result and time;
- its log without timestamps, error lines tinted. A very long log shows its end. GitHub deletes old logs and
  gives none while the job runs; the screen says which.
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
  checks for it by itself.
- **Description** as Markdown. A first heading that only repeats the title is left out.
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
  running checks are read again every 15 seconds.
- **Merge**: what stands in the way in words ("Merging is blocked", "This pull request is a draft", ...),
  then "Merge..." with the methods the repository allows (the button names the method, and that tap is the
  confirmation), "Convert to draft" or "Ready for review", "Close pull request" (asks first) or "Reopen pull
  request", and after a merge "Delete branch" (asks first).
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
  the old one for a removed line), added and removed lines tinted. A long line wraps under its own code,
  keeping its indentation, so nothing scrolls sideways. A file GitHub sends no diff for (binary, only renamed,
  too large) says so.
- **Comment on a line**: a tap on a line opens a box under it. "Add to review" keeps the comment as
  **pending**: nothing is sent yet, and it can be deleted. Pending comments live only while the pull request
  is open; leaving it with some asks first.
- **Review** in the bar, with the number of pending comments, opens the same review sheet as on the
  conversation. Sending it sends the summary and every pending comment in one request. If GitHub refuses, its
  reason is shown and nothing is lost.
- **Threads** that exist are shown under their line and can be replied to (sent at once), resolved and
  reopened; resolved ones start folded. Threads whose line is no longer in the diff are listed under the
  file.
- A comment is attached to one line. Comments on several lines and suggestions are not built.

## Appearance

Light and dark, following the phone. English only.

## Not built yet

- In a diff: syntax highlighting, comments on several lines, suggestions, line numbers of both sides at once.
- On the pull request: assignees, editing labels, milestone, projects, participants, subscription and lock;
  mentions with suggestions while typing; Copilot's "show the last
  review"; editing or deleting a comment; reactions; images inside Markdown.
- The count on "Waiting for review".
- In the code: search inside a file, and the README is not opened by itself.
- Notifications, settings.
- The Windows desktop app.
