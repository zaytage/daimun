#!/bin/bash
# Release a new Da’imun version. Everything is built and published on GitHub (.github/workflows/release.yml):
# the Mac, Windows, Linux and Android apps, the website and the update feed. No laptop is needed for that;
# this script just presses the same button as Actions → Release → Run workflow on github.com.
#
#   tools/release-github.sh 1.6.0 "What changed, in one short sentence"
set -euo pipefail
VERSION="${1:?usage: tools/release-github.sh <version> \"<what changed>\"}"
NOTES="${2:-Improvements and fixes.}"
GH="${GH:-$(command -v gh || echo "$HOME/.local/bin/gh")}"
"$GH" workflow run release.yml --repo zaytage/daimun -f version="$VERSION" -f notes="$NOTES" -f publish=true
echo "Started the release of $VERSION on GitHub: https://github.com/zaytage/daimun/actions/workflows/release.yml"
echo "Mac, Windows and the website are out in about 10 minutes; Linux and Android about 15 minutes after that."
