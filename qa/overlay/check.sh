#!/bin/bash
set -euo pipefail
old=$(realpath "$1")
new=$(realpath "$2")
cd "$(dirname "$0")"
before=$(python3 -B native.py "$old" --baseline)
after=$(python3 -B native.py "$new")
printf '%s\n%s\n' "$before" "$after"
diff -u <(grep '^Frame sequence digest' <<<"$before") <(grep '^Frame sequence digest' <<<"$after")
echo 'PASS exact frame digests across baseline and candidate'
