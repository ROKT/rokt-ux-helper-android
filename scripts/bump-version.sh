#!/bin/sh
# Writes a release version into VERSION. Run from the repository root:
#
#   scripts/bump-version.sh <version> [patch|minor|major]
#
# The release tooling runs it, then updates CHANGELOG.md and opens the release pull request. The bump type is
# accepted for a common interface and not needed here. The version lives only in VERSION: the Gradle build reads it
# as -PVERSION when it publishes.
set -eu

usage() {
	echo "usage: $0 <version> [patch|minor|major], where <version> is like 1.2.3" >&2
	exit 2
}

VERSION="${1:-}"
# Anything but digits and dots (a newline included) is refused before any file is touched.
case "${VERSION}" in
"" | *[!0-9.]*) usage ;;
*) ;;
esac
printf '%s' "${VERSION}" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$' || usage

case "${2:-}" in
"" | patch | minor | major) ;;
*) usage ;;
esac

[ -f VERSION ] || {
	echo "$0: run from the repository root (no VERSION file here)" >&2
	exit 1
}

printf '%s\n' "${VERSION}" >VERSION
