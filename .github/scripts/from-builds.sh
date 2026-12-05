#!/bin/bash
# Downloads the files of the hidden draft release "builds" whose names match a pattern, then checks
# them against the release's SHA256SUMS. Usage: from-builds.sh DIR NAME-REGEX
set -euo pipefail
dir=$1 pattern=$2
mkdir -p "$dir"
id=$(gh api "repos/$GITHUB_REPOSITORY/releases" --paginate \
       --jq '.[] | select(.draft and .name == "builds") | .id' | head -n1)
if [ -z "$id" ]; then echo "no draft release named builds"; exit 1; fi
assets=$(gh api "repos/$GITHUB_REPOSITORY/releases/$id/assets" --paginate --jq '.[] | "\(.id) \(.name)"')
got=0
while read -r aid name; do
  if [[ $name =~ $pattern || $name == SHA256SUMS ]]; then
    gh api -H "Accept: application/octet-stream" "repos/$GITHUB_REPOSITORY/releases/assets/$aid" > "$dir/$name"
    echo "downloaded $name ($(wc -c < "$dir/$name" | tr -d ' ') bytes)"
    [[ $name == SHA256SUMS ]] || got=$((got + 1))
  fi
done <<< "$assets"
if [ "$got" -eq 0 ]; then echo "no file in builds matches $pattern"; exit 1; fi
# check the files downloaded here against SHA256SUMS (sha256sum on Linux and Windows, shasum on macOS)
cd "$dir"
names=()
for f in *; do [ "$f" = SHA256SUMS ] || names+=("${f//./[.]}"); done
sums=$(grep -E "[ *]($(IFS='|'; echo "${names[*]}"))\$" SHA256SUMS)
if [ -z "$sums" ]; then echo "SHA256SUMS lists none of the downloaded files"; exit 1; fi
if command -v sha256sum >/dev/null; then sha256sum -c <<< "$sums"; else shasum -a 256 -c <<< "$sums"; fi
