#!/usr/bin/env bash
# Item 188 v4「头像积木块」云端判据（薄壳）：判据本体全在 tools/item188_ally_block.py，
# 这里只负责「文件齐不齐 + 装 pillow + 跑判据 + 写报告」。
#
# 判据要的东西（三对帧，各三张 PNG + 一行诊断）：
#   01-dev-solo / 03-dev-ally     Dev 的城：结盟前 0 盟友 → 结盟后 1 盟友（块 2 格 = 城主 + 盟友，1×2）
#   02-alex-solo / 04-alex-ally   Alex 的城：结盟前 0 盟友 → 结盟后 3 盟友（块 4 格，2×2）
#   05-ai-kingdom                 AI 王国自己的城：第 0 格是纹章格，且铺的就是该王国的王国色（--ai-frame）
#
# 每对同机位、同世界时间，所以「结盟前 vs 结盟后」的差就是盟友块本身。
# 为什么纹章格要单独一帧：现机制下 AI 王国进不了玩家的盟友表（diplo respond 的应答方由执行者
# 玩家推出，op 没法代 AI 应答；SandboxSim.updateAiDiplomacy 对涉及玩家政体的对子直接 continue，
# 且只推进 PEACE→TENSION→WAR，没有产出 ALLIANCE 的分支），所以「AI 盟友出现在别人的盟友格里」
# 这张帧造不出来 —— 那一条本轮未验证，等机制侧让 AI 王国能结盟后再补验。
# 每一对覆盖哪一档（写清楚，免得后来人以为漏了）：
#   03-dev-ally  城主格 / 盟友块几何 / 格类型 / 凸出定位 / 差分 / **附庸档四条**（只在这一对断）
#   04-alex-ally 城主格 / 4 格盟友块几何 / 格类型 / 凸出定位 / 差分（**本对不覆盖附庸档**：
#                Alex 在 4 个政体下拿不到附庸——一个政体只有一个 vassalOf，且附庸与盟友互斥，
#                Bo 已是 Dev 的附庸、Cy 是 Alex 的盟友；在 04 上再验一遍是重复不是加严）
#   05-ai-kingdom 纹章格（**本轮未验证**，见下）
#
# 旧产物（没有 05 帧）上跑就设 VB_AI_FRAME="" 关掉 AI 那一档，VB_VASSAL_FRAME="" 恢复
# 「每对都断附庸档」的老口径，其余断言照旧。
#
# 同一个脚本也要能吃**旧产物**（PR #86 那版右对齐小格带的图与诊断行）：把帧名换掉即可，
# 例（旧 run 48570179686 的 artifact 解包目录）：
#   VB_SHOT_DIR=<解包目录>/shots VB_DIAG_TSV=<解包目录>/shots/item188-ally-diag.tsv \
#   VB_PAIRS="01-solo:02-ally 01-solo:02-ally" VB_EXPECT="1,3" \
#   VB_AI_FRAME="" VB_VASSAL_FRAME="" \
#   bash ci/visual/scenario/worldbox/item188-ally-gate.sh
# 旧产物上必须判红（没有块几何/逐格读数、块起点还是 24 不是 4、牌宽增量只有一格 11、块没凸出飘带），
# 这是「格子是不是真画成了新块」唯一说得清的对照。
set +e

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
cd "$REPO" || exit 1

OUT="${VB_OUT_DIR:-build/item188-ally}"
SHOTS="${VB_SHOT_DIR:-$OUT/shots}"
DIAG_TSV="${VB_DIAG_TSV:-$SHOTS/item188-ally-diag.tsv}"
REPORT="$OUT/item188-ally-gate.txt"
JSON_OUT="$OUT/item188-ally-block.json"

: >"$REPORT"
say() { printf '%s\n' "$*" | tee -a "$REPORT"; }

say "== Item 188 盟友头像块判据 == （shots=$SHOTS，tsv=$DIAG_TSV）"

# 必查的帧 = 判据实际要吃的那些对，从 VB_PAIRS 推出来；不给就用正式场景的四帧。
# 为什么不能硬编码：旧产物（PR #86）的帧名是 01-solo / 02-ally，硬编码新帧名会让
# 「缺截图」先短路掉，旧产物对照根本跑不到判据本体 —— 那正是「缺一帧遮住全部」的老毛病。
FRAMES=()
if [ -n "${VB_PAIRS:-}" ]; then
    for p in ${VB_PAIRS}; do
        FRAMES+=("${p%%:*}")
        FRAMES+=("${p##*:}")
    done
else
    FRAMES=(01-dev-solo 03-dev-ally 02-alex-solo 04-alex-ally)
fi
FRAMES_UNIQ=()
for f in "${FRAMES[@]}"; do
    [ -n "$f" ] || continue
    case " ${FRAMES_UNIQ[*]-} " in *" $f "*) continue ;; esac
    FRAMES_UNIQ+=("$f")
done

MISS=0
for f in "${FRAMES_UNIQ[@]}"; do
    for suf in on dup off; do
        [ -f "$SHOTS/$f-$suf.png" ] || { MISS=1; say "【不达标】缺截图 $SHOTS/$f-$suf.png"; }
    done
done
[ -f "$DIAG_TSV" ] || { MISS=1; say "【不达标】缺诊断行 $DIAG_TSV"; }
# 05（AI 王国自己的牌）**不许短路**：现机制下 AI 王国进不了任何人的盟友表（Item 224），
# 这一帧本来就拿不到。缺了只记一条【未验证】，判据本体照常跑，03/04 的读数、差分、图照常产出。
# 旧设计在这里 exit 1，等于让缺一帧把其余 ①~⑪ 全遮住 —— 那是判据的错，不是结论。
if [ -n "${VB_AI_FRAME-05-ai-kingdom}" ] && [ ! -f "$SHOTS/${VB_AI_FRAME-05-ai-kingdom}-on.png" ]; then
    say "【未验证】AI 纹章格：现机制下 AI 王国无法结盟，本轮未验证（Item 224）——05 帧没有截图，其余读数照常产出"
fi
if [ "$MISS" = 1 ]; then
    say "verdict=RED"
    exit 1
fi

if [ "${VB_SKIP_PIP:-0}" != 1 ]; then
    python3 -m pip install --quiet --disable-pip-version-check 'pillow==13.0.0' 2>/dev/null \
        || say "【警】装 pillow 没成功，判据量不了像素"
fi

export PYTHONUTF8=1 PYTHONIOENCODING=utf-8

PAIR_ARGS=()
for p in ${VB_PAIRS:-}; do
    PAIR_ARGS+=(--pair "$p")
done
EXPECT="${VB_EXPECT:-2,4}"
# 附庸档只挂在 03-dev-ally 那一对上（那五条读数就是附庸档的全部证据）。
# 旧产物对照要「每对都断」的老口径，就把 VB_VASSAL_FRAME 设成空串。
VASSAL_ARGS=()
if [ -n "${VB_VASSAL_FRAME-03-dev-ally}" ]; then
    VASSAL_ARGS+=(--vassal-frame "${VB_VASSAL_FRAME-03-dev-ally}")
fi

PY_OUT=$(python3 tools/item188_ally_block.py --tsv "$DIAG_TSV" --shots "$SHOTS" \
    --expect "$EXPECT" "${PAIR_ARGS[@]}" "${VASSAL_ARGS[@]}" \
    --ai-frame "${VB_AI_FRAME-05-ai-kingdom}" --json --require 2>&1)
PY_RC=$?

printf '%s\n' "$PY_OUT" | tee -a "$REPORT"

# 报告里的 JSON 段单独存一份，方便脚本取数（--json 打在 stdout 末尾）
printf '%s\n' "$PY_OUT" | python3 - "$JSON_OUT" <<'PY' 2>/dev/null
import json, sys
from pathlib import Path
text = sys.stdin.read()
start = text.find('{\n  "pairs"')
if start < 0:
    sys.exit(0)
try:
    data = json.loads(text[start:])
except Exception:
    sys.exit(0)
Path(sys.argv[1]).write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
PY

echo "" | tee -a "$REPORT"
if [ "$PY_RC" = 0 ]; then
    say "verdict=GREEN（判据脚本退出码 $PY_RC）"
    rc=0
else
    say "verdict=RED（判据脚本退出码 $PY_RC：1 = 有红，2 = 输入不全）"
    rc=1
fi

if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    { echo "### Item 188 盟友头像块判据"; echo '```'; cat "$REPORT"; echo '```'; } >>"$GITHUB_STEP_SUMMARY"
fi
exit "$rc"
