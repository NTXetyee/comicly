#!/usr/bin/env bash
# Publishes the draft the iOS workflow made, together with the README and website that name it, and offers it in AltStore.
#
#   ios/scripts/publish.sh <tag> <worktree of main with one commit ready to push>
set -euo pipefail
tag="$1" main="$2" here="$(cd "$(dirname "$0")/../.." && pwd)"
# Windows has a python3 that only opens the Store.
py=python3; python3 -c '' 2> /dev/null || py=python
work="$(mktemp -d)"
gh release view "$tag" --json isDraft --jq .isDraft | grep -q true || { echo "$tag is no draft"; exit 1; }
sha="$(gh release view "$tag" --json targetCommitish --jq .targetCommitish)"
gh release download "$tag" --dir "$work"
(cd "$work" && sha256sum -c SHA256SUMS.txt)
gh release download altstore --pattern source.json --dir "$work"
GITHUB_SHA="$sha" "$py" "$here/ios/scripts/altstore-source.py" "$work/source.json" "$tag" "$work/Comicly.ipa" "$here/docs/releases/$tag.md" > /dev/null
git -C "$main" fetch -q origin main
[ "$(git -C "$main" rev-parse HEAD~1)" = "$(git -C "$main" rev-parse origin/main)" ] || { echo "main has moved on: rebase first"; exit 1; }
git -C "$main" push origin HEAD:main
gh release edit "$tag" --draft=false --latest=false
gh release upload altstore "$work/source.json" --clobber
curl -fsSIL "https://github.com/NTXetyee/comicly/releases/download/$tag/Comicly.ipa" | grep -iE '^HTTP|content-length' | tail -2
