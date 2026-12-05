#!/bin/bash
# Prints "RUN_ID RUN_SHA" for the newest successful run of WORKFLOW whose commit is COMMIT or an
# earlier commit with the same files under PATHS, so a release needs no new build (hours, for Gecko)
# after a change that only touched tests or docs. Prints nothing if there is none.
# Usage: tested-run.sh WORKFLOW COMMIT PATH...   (in a full clone; needs gh)
set -euo pipefail
workflow=$1 commit=$2
shift 2
runs=$(gh run list --workflow "$workflow" --status success --limit 100 \
         --json databaseId,headSha,event --jq '.[] | select(.event != "pull_request") | "\(.databaseId) \(.headSha)"')
while read -r id sha; do
    [ -n "$id" ] || continue
    git cat-file -e "$sha^{commit}" 2>/dev/null || continue
    # on the tag's own history (not a spike branch), with the same build sources
    git merge-base --is-ancestor "$sha" "$commit" || continue
    git diff --quiet "$sha" "$commit" -- "$@" || continue
    echo "$id $sha"
    exit 0
done <<< "$runs"
