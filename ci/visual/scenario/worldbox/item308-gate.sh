#!/usr/bin/env bash
# Item 308 云端判据：色盲辅助线型（不靠色相、只靠线型分辨相邻疆域）。
#
# 五条判据全部落在 tools/item308_colorblind.py，阈值写死在工具里，本脚本不放宽：
#   1. 相邻疆域灰度上仍有图案差异（同机位开 / 关两张的差分 + 灰度近白 / 近黑占比）
#   2. 同联盟同线型 / 不同联盟线型不同 / 独立王国 = 双线（读 `[colorblind]` 探针）
#   3. 图例每行带线型字段与名字、预览块真的画了，且与探针一致
#   4. 关掉后线型回到「无」（探针 line=none + 图例 line=none）
#   5. 三种色盲模拟（protan / deutan / tritan）与全色盲（灰度）下判据 1 仍成立
#
# 工具出厂自检（判红对照）：
#   python3 tools/item308_colorblind.py --selftest
#   —— 合成「只改色相不加纹理」的两块，判据必须判红；带线型的同色相两块必须判绿。
# 本门禁每次也把这一段跑一遍并贴进读数，证明判据不是恒红、也不是恒绿。
#
# 环境：VB_OUT_DIR（本次输出根）、VB_SHOT_DIR（截图落地目录，场景脚本的 $OUT）、VB_RUN_LOG。
# 注意：截图基准目录是 VB_SHOT_DIR，不是 VB_OUT_DIR（跟 item218 门禁同一个坑）。
set +e

mkdir -p "${VB_OUT_DIR}"

OUT="${VB_OUT_DIR}/item308-gate.txt"
: >"$OUT"
code=0
SHOTS="${VB_SHOT_DIR:-${VB_OUT_DIR}/shots}"
LOG_FILE="${VB_RUN_LOG:-build/visual-client.log}"

echo "== 装判据依赖（numpy / pillow） ==" | tee -a "$OUT"
# 云端是 python3；本机 Git Bash 上 python3 可能是 Store 的空壳（能 command -v 到但跑不了），
# 所以挨个试，取第一个真能跑起来的。
PY=""
for cand in python3 python; do
    if command -v "$cand" >/dev/null 2>&1 && "$cand" -c 'import sys' >/dev/null 2>&1; then
        PY="$cand"
        break
    fi
done
if [ -z "$PY" ]; then
    echo '【红】找不到 python（判据跑不了，缺读数不算通过）' | tee -a "$OUT"
    echo "verdict=FAIL"
    exit 1
fi
if [ "${VB_SKIP_PIP:-0}" = "1" ]; then
    echo "【跳过】VB_SKIP_PIP=1，不装包" >>"$OUT"
else
    "$PY" -m pip install --quiet --disable-pip-version-check numpy pillow >>"$OUT" 2>&1 \
        || echo '【警告】pip 装包有失败，继续' | tee -a "$OUT"
fi

echo >>"$OUT"
echo "== 输入检查 ==" | tee -a "$OUT"
for file in 01-north-aid-on.png 02-north-aid-off.png 03-south-aid-on.png 04-south-aid-off.png; do
    if [ ! -f "$SHOTS/$file" ]; then
        echo "【红】缺 $SHOTS/$file" | tee -a "$OUT"
        code=1
    fi
done
if [ ! -f "$LOG_FILE" ]; then
    echo '【红】没有客户端日志（[colorblind] / legend-line 读数读不到，缺读数不算通过）' | tee -a "$OUT"
    code=1
fi

echo >>"$OUT"
echo "== 判据出厂自检（判红对照：只改色相不加纹理必须判红） ==" | tee -a "$OUT"
"$PY" tools/item308_colorblind.py --selftest 2>&1 | tee -a "$OUT"
rc_self=${PIPESTATUS[0]}
echo "  自检退出码 $rc_self" >>"$OUT"
if [ "$rc_self" -ne 0 ]; then
    echo "【红】判据自检没过：判据函数本身不可信，线上读数一律不算数" | tee -a "$OUT"
    code=1
fi

echo >>"$OUT"
echo "== 判据：像素图案 + 线型探针 + 图例读数 ==" | tee -a "$OUT"
"$PY" tools/item308_colorblind.py \
    --shots "$SHOTS" \
    --log "$LOG_FILE" \
    --json "${VB_OUT_DIR}/item308-readings.json" \
    | tee -a "$OUT"
rc=${PIPESTATUS[0]}
echo >>"$OUT"
echo "  工具退出码 $rc" >>"$OUT"
if [ "$rc" -ne 0 ]; then
    code=1
fi

verdict=FAIL
[ "$code" -eq 0 ] && verdict=PASS
{
    echo "### Item 308 色盲辅助线型判据"
    echo '```'
    cat "$OUT"
    echo '```'
    echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"
