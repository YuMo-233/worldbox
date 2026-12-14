#!/usr/bin/env bash
# item 262 的前置：把客户端一次性调成「缩放 1 + 指定语言」，判据要按缩放 1 的逻辑屏量尺寸。
# 用法：prep_script=worldbox/prep-item262.sh，scenario_args 第一项是语言（zh_cn / en_us）。
set -uo pipefail
LANG_CODE="${1:-zh_cn}"
RUN_DIR="${VB_RUN_DIR:-run}"
mkdir -p "$RUN_DIR"
{
  echo "guiScale:1"
  echo "lang:$LANG_CODE"
  echo "graphicsMode:0"
  echo "renderDistance:4"
} >> "$RUN_DIR/options.txt"
# 同一个键只留最后一行（options.txt 是 key:value，重复行会让「到底生效哪行」变玄学）
python3 - "$RUN_DIR/options.txt" <<'PY'
import io, sys
p = sys.argv[1]
seen, order = {}, []
for line in io.open(p, encoding="utf-8"):
    k = line.split(":", 1)[0]
    if k not in seen:
        order.append(k)
    seen[k] = line
io.open(p, "w", encoding="utf-8", newline="\n").write("".join(seen[k] for k in order))
PY
echo "[item262] options.txt 已写：guiScale:1 lang:$LANG_CODE"
