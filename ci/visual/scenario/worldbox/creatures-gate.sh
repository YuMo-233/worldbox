#!/usr/bin/env bash
# worldbox 专属：野兽层画面判据（Item 211 / ADR 0024 验收第 8 条）。
#
# 判什么（只出数字，阈值写死在这里，不放宽）：
#   ① 野兽在 / 野兽不在 的差分 frac_gt_12 必须明显大于同状态连拍的噪声底（>= 噪声底 × 3）
#      且绝对值 > 0.002（约 0.2% 的像素）—— 否则「画面里多了羊和狼」这件事没被证明；
#   ② 野兽在 / 推 5 天后再拍 的差分同样要压过噪声底 × 3 —— 证明位置在变，不是贴图站桩；
#   ③ 四张图都必须是非黑帧（非黑比例 >= 0.99），否则差分数字是黑帧上的噪声。
#
# 只在 assert 不成立时把「结论」写成 RED，但**退出码仍是 0**：与 g167-gate.sh 同一套口径
# （门禁码不打断整步，结论进 step summary 与文本产物）。
#
# 环境由通用层备好：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR。
set +e
mkdir -p "${VB_OUT_DIR}"
. "$VB_LIB_DIR/lib.sh"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' || echo '【警告】pip 装包有失败，继续'

ON="${VB_SHOT_DIR}/beasts-on.png"
DUP="${VB_SHOT_DIR}/beasts-on-dup.png"
MOVED="${VB_SHOT_DIR}/beasts-on-moved.png"
OFF="${VB_SHOT_DIR}/beasts-off.png"
STATS_PY="${VB_LIB_DIR}/png_stats.py"
DIFF_PY="ci/visual/frame_diff.py"
[ -f "$DIFF_PY" ] || DIFF_PY="${VB_LIB_DIR}/frame_diff.py"

OUT_TXT="${VB_OUT_DIR}/creatures-gate.txt"
: >"$OUT_TXT"

# 缺图就直接把结论写清楚：缺对照组 ≠ 通过。
for f in "$ON" "$DUP" "$MOVED" "$OFF"; do
  if [ ! -f "$f" ]; then
    echo "【RED】缺图：$f —— 场景没拍齐，无法判定" | tee -a "$OUT_TXT"
    {
      echo '### 野兽层画面判据'
      echo '【RED】缺图，无法判定'
    } >>"$GITHUB_STEP_SUMMARY"
    exit 0
  fi
done

# png_stats.py 的 nonblack_ratio（同一口径 as 场景脚本里的 frame_nonblack）
nonblack() {
  python3 "$STATS_PY" "$1" --json 2>/dev/null \
    | python3 -c 'import json,sys; print(json.load(sys.stdin)[0]["nonblack_ratio"])' 2>/dev/null || echo 0
}

# frame_diff.py --json 里的 frac_gt_12（G167 的掩膜口径）
frac() {
  python3 "$DIFF_PY" "$1" "$2" --json 2>/dev/null \
    | python3 -c 'import json,sys; print(json.load(sys.stdin)["frac_gt_12"])' 2>/dev/null || echo 0
}

nb_on=$(nonblack "$ON")
nb_dup=$(nonblack "$DUP")
nb_moved=$(nonblack "$MOVED")
nb_off=$(nonblack "$OFF")

noise=$(frac "$ON" "$DUP")
d_onoff=$(frac "$ON" "$OFF")
d_moved=$(frac "$ON" "$MOVED")

# 同屏真身数：画面差分只有在「真身真的在场上」时才能算野兽的证据。
# 这条是 2026-12-11 实踩出来的：那一轮 `真身 0`（野兽放在棋盘各处、都在活跃半径外），
# 但画面差分仍有 0.0298 —— 那是城建在推进，不是野兽。所以真身 0 直接判 RED，
# 不让「别的像素变化」冒充野兽差分。
READOUT="${VB_OUT_DIR}/creatures-readout.txt"
bodies=-1
if [ -f "$READOUT" ]; then
  bodies=$(sed -nE 's/.*真身 ([0-9]+).*/\1/p' "$READOUT" | tail -1)
  [ -n "$bodies" ] || bodies=-1
fi

{
  echo "== 读数（同屏真身数，必须 >= 1 差分才算野兽的证据） =="
  echo "真身 $bodies"
  echo
  echo "== 非黑比例（>= 0.99 才算有效帧） =="
  echo "beasts-on         $nb_on"
  echo "beasts-on-dup     $nb_dup"
  echo "beasts-on-moved   $nb_moved"
  echo "beasts-off        $nb_off"
  echo
  echo "== frac_gt_12（任一通道差 > 12 的像素占比） =="
  echo "噪声底   on vs on-dup      $noise"
  echo "有/无    on vs off         $d_onoff"
  echo "位移     on vs on-moved    $d_moved"
} | tee -a "$OUT_TXT"

# ---- 判定 ----
verdict="GREEN"
fail() { verdict="RED：$1"; echo "【$verdict】" | tee -a "$OUT_TXT"; }

check_gt() { # 实际 阈值 说明
  python3 -c "import sys; sys.exit(0 if float('$1') > float('$2') else 1)" || fail "$3（$1 未超过 $2）"
}

for pair in "on:$nb_on" "dup:$nb_dup" "moved:$nb_moved" "off:$nb_off"; do
  name="${pair%%:*}"
  value="${pair##*:}"
  check_gt "$value" 0.99 "第 $name 帧不是有效帧（非黑比例 $value < 0.99）"
done

# 真身必须真的在场上，否则下面两条差分证明的不是野兽。
python3 -c "import sys; sys.exit(0 if int('$bodies') >= 1 else 1)" \
  || fail "同屏真身 0（野兽都在活跃半径外）—— 画面差分不能算野兽的证据"

# 影像差分必须压过噪声底 3 倍，且绝对值过 0.2%。
thr_onoff=$(python3 -c "print(max(0.002, $noise * 3))")
thr_moved=$(python3 -c "print(max(0.001, $noise * 3))")
check_gt "$d_onoff" "$thr_onoff" "野兽在/不在的差分为 $d_onoff，未超过阈值 $thr_onoff"
check_gt "$d_moved" "$thr_moved" "推 5 天后的差分为 $d_moved，未超过阈值 $thr_moved"

echo | tee -a "$OUT_TXT"
echo "结论：$verdict" | tee -a "$OUT_TXT"

{
  echo
  echo '### 野兽层画面判据（Item 211 / ADR 0024 验收第 8 条）'
  echo '| 项 | 读数 | 阈值 |'
  echo '|---|---|---|'
  echo "| 非黑 on / dup / moved / off | $nb_on / $nb_dup / $nb_moved / $nb_off | ≥ 0.99 |"
  echo "| 同屏真身 | $bodies | ≥ 1 |"
  echo "| 噪声底（on vs dup） | $noise | — |"
  echo "| 有/无差分（on vs off） | $d_onoff | > $thr_onoff |"
  echo "| 位移差分（on vs moved） | $d_moved | > $thr_moved |"
  echo
  echo "结论：**$verdict**"
} >>"$GITHUB_STEP_SUMMARY"

exit 0
