#!/bin/bash
set -euo pipefail
old=$(realpath "$1")
candidate=$(realpath "$2")
cd "$(dirname "$0")/../.."
before=$(python3 -B qa/button/native.py "$old" --baseline)
after=$(python3 -B qa/button/native.py "$candidate")
printf '%s\n%s\n' "$before" "$after"
diff -u <(grep -E '^All metadata|^Fixture pixels' <<<"$before") <(grep -E '^All metadata|^Fixture pixels' <<<"$after")
sha256sum "$old" "$candidate" | cut -d' ' -f1
echo 'PASS aggregate metadata + pixels matched baseline across all pairs'
