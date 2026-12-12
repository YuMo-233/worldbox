#!/usr/bin/env bash
# Item 224 云端判据：AI 盟国的纹章格画的是它自己的王国色。
#
# 只读日志，不读像素（读法见 tools/item224_crest.py 顶部）。三道门：
#   门 1 画面：`[nameplate] ally-cell polity=… crest=#… kingdom=#… match=true` 存在，且
#         crest==kingdom、crest 是本局出现过的王国色、crest 不是本牌自己的色
#         —— 「只判有没有 ally-cell」不算过。
#   门 2 关系：`[alliance] formed a=… b=… via=respond day=…` 存在，且这一对政体就是
#         画面上那块牌和格子上的政体 —— 关系来自世界模型，不是场景硬塞的。
#   门 3 红的能力：同一份日志截到结盟之前，门 1/门 2 必须全红（工具内自检）；
#         另外要在改前基线上跑同一个场景，两条都 0 命中（见报告）。
#
# 环境：VB_OUT_DIR（本次输出根）、VB_SHOT_DIR（截图落地目录，场景脚本的 $OUT）、VB_RUN_LOG。
# 注意：图在 **VB_SHOT_DIR** 下，不是 VB_OUT_DIR（跟 item188/item218 门禁同一个坑）。
set +e

mkdir -p "${VB_OUT_DIR}"

OUT="${VB_OUT_DIR}/item224-gate.txt"
: >"$OUT"
code=0
SHOTS="${VB_SHOT_DIR:-${VB_OUT_DIR}/shots}"
LOG_FILE="${VB_RUN_LOG:-build/visual-client.log}"

echo "== 输入检查 ==" | tee -a "$OUT"
for file in 01-overview.png 02-closeup.png 03-noalliance.png; do
    if [ ! -f "$SHOTS/$file" ]; then
        echo "【红】缺 $SHOTS/$file" | tee -a "$OUT"
        code=1
    fi
done
if [ ! -f "$LOG_FILE" ]; then
    echo "【红】没有客户端日志 $LOG_FILE —— 两行诊断都读不到（缺读数不算通过）" | tee -a "$OUT"
    code=1
fi

echo >>"$OUT"
echo "== 判据：日志对账 + 自检 ==" | tee -a "$OUT"
python3 tools/item224_crest.py \
    --log "$LOG_FILE" \
    --shots "$SHOTS" \
    --json "${VB_OUT_DIR}/item224-readings.json" \
    | tee -a "$OUT"
rc=${PIPESTATUS[0]}
echo >>"$OUT"
echo "  工具退出码 $rc" >>"$OUT"
if [ "$rc" -ne 0 ]; then
    code=1
fi

verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
{
    echo "### Item 224 AI 盟国纹章格判据"
    echo '```'
    cat "$OUT"
    echo '```'
    echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"
