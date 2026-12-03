#!/bin/bash
# Fast checks that need no packages beyond git, python3, node and shellcheck. CI runs this on every
# push (.github/workflows/ci.yml); it runs the same way locally:  bash tests/lint.sh
#
#   1. no CRLF line endings (a Windows edit breaks shell scripts on Linux and macOS)
#   2. shellcheck on every shell script
#   3. every Python file compiles; every JSON file parses; every JS file parses
#   4. no trace of Chromium or DuckDuckGo, no Firefox name in visible text (tests/no_traces.py)
#   5. the add-on's logic (node --test)
set -uo pipefail
cd "$(dirname "$0")/.." || exit 1
fail=0
step() { printf '\n== %s\n' "$1"; }
bad() { echo "FAIL: $*"; fail=1; }
# outside CI a missing tool is skipped with a note; in CI (CI=true) it is an error
need() {
    command -v "$1" >/dev/null && return 0
    if [ "${CI:-}" = true ]; then bad "$1 is not installed"; else echo "skipped: $1 is not installed"; fi
    return 1
}

mapfile -t files < <(git ls-files)
[ "${#files[@]}" -gt 0 ] || { echo "FAIL: git ls-files lists no files"; exit 1; }
echo "${#files[@]} tracked files"

step "line endings"
for f in "${files[@]}"; do
    [ -f "$f" ] || continue
    case "$f" in *.png|*.jpg|*.ico|*.icns|*.xpi|*.jar|*.zip|*.bmp|*.webp|*.bat) continue ;; esac
    if grep -q $'\r' "$f"; then bad "$f has CRLF line endings"; fi
done

step "shellcheck"
mapfile -t shells < <(for f in "${files[@]}"; do
    case "$f" in *.sh) echo "$f" ;; *) [ -f "$f" ] && head -c 40 "$f" | grep -qE '^#!.*\b(ba)?sh\b' && echo "$f" ;; esac
done | sort -u)
if need shellcheck; then shellcheck -x "${shells[@]}" || bad "shellcheck"; fi

step "Python, JSON and JS parse"
has_node=0; need node && has_node=1
for f in "${files[@]}"; do
    case "$f" in
        *.py) python3 -m py_compile "$f" 2>/dev/null || bad "$f does not compile" ;;
        *.json) python3 -c 'import json,sys; json.load(open(sys.argv[1], encoding="utf-8"))' "$f" || bad "$f is not valid JSON" ;;
        *.js|*.mjs) [ "$has_node" = 1 ] || continue; node --check "$f" 2>/dev/null || bad "$f does not parse" ;;
    esac
done
find . -name __pycache__ -not -path './build/*' -prune -exec rm -rf {} +

step "no traces"
python3 tests/no_traces.py || fail=1

step "add-on logic"
if [ "$has_node" = 1 ]; then node --test tests/unit/*.test.js || fail=1; fi

echo
if [ "$fail" -ne 0 ]; then echo "lint: FAILED"; exit 1; fi
echo "lint: all passed"
