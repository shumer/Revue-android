#!/bin/zsh
# Publish the pushed commit as the GitHub release v<VERSION>, with the APK attached as Revue-<VERSION>.apk.
# What is in the release is read from docs/releases/v<VERSION>.md.
#
# Who attaches the APK depends on whether the repository holds the signing keystore (the secret
# DEBUG_KEYSTORE_BASE64): with it the Release workflow builds and attaches; without it this script builds
# here, with the debug key of this Mac, and attaches the build itself. Either way the APK is signed with the
# same key as the copy already on the phone, so it installs over it.
set -euo pipefail
cd "${0:A:h:h}"
repository="shumer/Revue-android"
fail() { print -u2 -- "$1"; exit 1 }

version="$(tr -d '[:space:]' < VERSION)"
tag="v$version"
[[ -z "$(git status --porcelain)" ]] || fail "Commit the changes first: a release is built from a commit."
git fetch --quiet --tags origin main
[[ "$(git rev-parse HEAD)" == "$(git rev-parse origin/main)" ]] || fail "Push main first: the tag must point at a pushed commit."
[[ -z "$(git tag --list "$tag")" ]] || fail "$tag exists already. Raise the number in VERSION."
notes="docs/releases/$tag.md"
[[ -s "$notes" ]] || fail "Write what is in this release into $notes first, and commit it."
[[ "$(gh api user --jq .login)" == "shumer" ]] || fail "gh is not on the personal account. Run: gh auth switch --hostname github.com --user shumer"

if gh secret list -R "$repository" | grep -q '^DEBUG_KEYSTORE_BASE64'; then
  gh release create "$tag" -R "$repository" --target "$(git rev-parse HEAD)" --title "Revue $version" --notes-file "$notes"
  print "Published $tag. The APK is attached by the Release workflow: gh run watch -R $repository"
  exit 0
fi

# No keystore on GitHub: build here. The suite runs first, as the workflow would.
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}"
./gradlew :shared:jvmTest :androidApp:assembleDebug
apk="build/Revue-$version.apk"
cp androidApp/build/outputs/apk/debug/androidApp-debug.apk "$apk"
gh release create "$tag" "$apk" -R "$repository" --target "$(git rev-parse HEAD)" --title "Revue $version" --notes-file "$notes"
print "Published $tag with $apk attached."
