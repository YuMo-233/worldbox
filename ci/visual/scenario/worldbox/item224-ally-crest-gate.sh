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
# 三种结局必须分得开：0=绿，1=有判据挂，2=脚本自己崩了。
# 以前全归成 RED，判据一条没挂也报红，人就会把红当噪声看。
case "$rc" in
    0) : ;;
    1) echo "  【红】判据挂（工具退 1）" >>"$OUT"; code=1 ;;
    *) echo "  【错误】工具自己崩了（退出码 $rc）—— 这不等于判据挂，看上面 traceback" >>"$OUT"; code=2 ;;
esac

# JSON 产物是交付物；工具内已回读一遍，这里再从门禁侧验一次，防止工具没走到那一步就退出。
JSON_FILE="${VB_OUT_DIR}/item224-readings.json"
if [ ! -s "$JSON_FILE" ]; then
    echo "  【红】读数 JSON 不存在或 0 字节：$JSON_FILE" >>"$OUT"
    [ "$code" -eq 0 ] && code=1
elif ! python3 -c 'import json,sys;d=json.load(open(sys.argv[1],encoding="utf-8"));assert isinstance(d,dict) and d.get("rows")' "$JSON_FILE" 2>/dev/null; then
    echo "  【红】读数 JSON 解不开或没有 rows：$JSON_FILE" >>"$OUT"
    [ "$code" -eq 0 ] && code=1
else
    echo "  √ 读数 JSON 可解析：$(wc -c <"$JSON_FILE") 字节" >>"$OUT"
fi

verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
[ "$code" -eq 2 ] && verdict=ERROR
# 把结论也写进产物文件：item224-gate.txt 是下载后能看的官方原文，
# 它里面如果没有 verdict=，读者就只能去猜日志里哪一行算数。
echo "verdict=${verdict}" >>"$OUT"
{
    echo "### Item 224 AI 盟国纹章格判据"
    echo '```'
    cat "$OUT"
    echo '```'
    echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

# 正文已经逐行 tee 到 stdout 了，末尾不要再 cat 一遍：
# 原来两边都印，一份 43 行的产能在日志里出现两遍，verdict= 也跟着出现两次。
# 现在**日志里恰好一行 verdict=**，产物 item224-gate.txt 里也恰好一行。
echo "verdict=${verdict}"
exit "$code"
