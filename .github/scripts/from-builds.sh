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
    echo "downloaded $name ($(stat -c %s "$dir/$name") bytes)"
    [[ $name == SHA256SUMS ]] || got=$((got + 1))
  fi
done <<< "$assets"
if [ "$got" -eq 0 ]; then echo "no file in builds matches $pattern"; exit 1; fi
cd "$dir" && sha256sum -c --ignore-missing SHA256SUMS
