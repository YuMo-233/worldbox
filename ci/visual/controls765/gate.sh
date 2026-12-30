#!/usr/bin/env bash
set -euo pipefail
ROOT="${GITHUB_WORKSPACE:-$(pwd)}"
SHA=$(git rev-parse HEAD)
SCENE_NAME="${VB_SCENE##*/}"
LANG_CODE="${1:-${SCENE_NAME%-*}}"
TIER="${2:-${SCENE_NAME##*-}}"
for mode in setup live; do
    file="$ROOT/docs/debug_shots/765/$SHA/$LANG_CODE/$TIER/$mode/readings.json"
    test -s "$file"
    python3 -B - "$file" "$SHA" "$LANG_CODE" "$TIER" "$mode" <<'PY'
import json, pathlib, sys
data=json.loads(pathlib.Path(sys.argv[1]).read_text(encoding="utf-8"))
assert data["checkout"]==sys.argv[2]
assert data["lang"]==sys.argv[3] and data["tier"]==sys.argv[4]
assert data["frames"]
assert data["result"]
print("真实回执", sys.argv[5], len(data["frames"]), data["checkout"])
PY
done
