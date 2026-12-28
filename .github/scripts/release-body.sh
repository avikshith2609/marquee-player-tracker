#!/bin/sh
# Text of a release on the Releases page: what changed since the last one, and how to install.
# Usage: release-body.sh VERSION PREVIOUS_TAG (e.g. release-body.sh 1.0.192 v1.0.191, with that tag fetched)
#
# RELEASE_NOTES.md has the changes of the version being made. Lines the last release had already are left out,
# so what's forgotten there isn't told twice. With nothing new in it, the commits' titles are used.
set -e
VERSION="$1"
PREVIOUS="$2"
REPOSITORY="${GITHUB_REPOSITORY:-avikshith2609/marquee-player-tracker}"
TOLD="$(mktemp)"
{ [ -n "$PREVIOUS" ] && git show "$PREVIOUS:RELEASE_NOTES.md" 2>/dev/null; } > "$TOLD" || true
# (a line that isn't there whole; an empty list of them would match nothing with -f)
CHANGES="$(grep -v '^#\|^[[:space:]]*$\|^<!--' RELEASE_NOTES.md 2>/dev/null | { if [ -s "$TOLD" ]; then grep -vxF -f "$TOLD"; else cat; fi; } || true)"
rm -f "$TOLD"
if [ -z "$CHANGES" ]; then
  CHANGES="$(git log -5 --format='- %s' ${PREVIOUS:+"$PREVIOUS..HEAD"} 2>/dev/null || true)"
fi
[ -n "$CHANGES" ] || CHANGES="- $(git log -1 --format=%s)"
printf "### What's changed\n%s\n" "$CHANGES"
printf '\n---\n\n**To install or update,** open `Marquee-%s.apk` below: the same file for phones, tablets and TV ([how to](https://github.com/%s#installation)).\n' "$VERSION" "$REPOSITORY"
if [ -n "$PREVIOUS" ]; then
  printf '\n[The changes in the code](https://github.com/%s/compare/%s...v%s)\n' "$REPOSITORY" "$PREVIOUS" "$VERSION"
fi
