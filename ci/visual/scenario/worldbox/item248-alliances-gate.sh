#!/usr/bin/env bash
# Item 248 云端判据：一局里两个联盟各自一种颜色（联盟色板独立于王国色）。
#
# 判据只有一条腿，但这条腿是硬读数：
#   tools/item248_alliances.py 读客户端日志里的
#     `[map-layer] mode=… groups=… colors=… wars=…`（渲染器**重建并上传完**疆域几何之后才打）
#     `[map-layer] legend=…` / `legend name=… id=… color=… swatch=…`（写完 DOM 后从 DOM 回读）
#   以及服务端 `diplo alliance list` 的 `联盟 #` 回显，判：
#     同联盟同色、**异盟异色**、盟色不借王国色、图例颜色与诊断行逐值一致、图例名对上服务端名册。
#
# 为什么这条判据不采样像素：它要判的是「两个盟的取色不同」，这件事的表就在日志里，
# 而且是渲染器自己算完、传完几何之后打的；采样像素只会在软件渲染 + 像素艺术层偏移上
# 引入一堆与被判特性无关的噪声（item218 那套掩膜采样是为「同一块地在两个图层下颜色变了没」做的）。
#
# 环境：VB_OUT_DIR（本次输出根）、VB_SHOT_DIR（截图落地目录，场景脚本的 $OUT）。
# 注意：截图的基准目录是 **VB_SHOT_DIR**，不是 VB_OUT_DIR（跟 item188 门禁同一个坑）。
set +e

mkdir -p "${VB_OUT_DIR}"

OUT="${VB_OUT_DIR}/item248-gate.txt"
: >"$OUT"
code=0
SHOTS="${VB_SHOT_DIR:-${VB_OUT_DIR}/shots}"
LOG_FILE="${VB_RUN_LOG:-build/visual-client.log}"

echo "== 输入检查 ==" | tee -a "$OUT"
for file in 01-alliance-kingdom.png 02-alliance-layer.png 03-alliance-legend.png; do
    if [ ! -f "$SHOTS/$file" ]; then
        echo "【红】缺 $SHOTS/$file" | tee -a "$OUT"
        code=1
    fi
done
if [ ! -f "$LOG_FILE" ]; then
    echo "【红】没有客户端日志 $LOG_FILE —— 诊断行读不到（缺读数不算通过）" | tee -a "$OUT"
    code=1
fi
# 联盟名册：图例里的名字要跟服务端 `diplo alliance list` 逐字对上。
# 名册没落盘就不交白卷 —— 不交这一份就等于「名字随便写也算过」，那不是判据。
ROSTER="$SHOTS/diplo-roster.txt"
if [ ! -f "$ROSTER" ] || ! grep -aq '联盟 #' "$ROSTER" 2>/dev/null; then
    echo "【红】服务端联盟名册没落盘或里面没有联盟行：$ROSTER —— 图例名没法与服务端对账" | tee -a "$OUT"
    code=1
fi

echo >>"$OUT"
echo "== 判据：日志对账（诊断行 + 图例行 + 服务端名册） ==" | tee -a "$OUT"
if [ "$code" -eq 0 ]; then
    python3 tools/item248_alliances.py \
        --log "$LOG_FILE" \
        --roster "$ROSTER" \
        --json "${VB_OUT_DIR}/item248-readings.json" \
        | tee -a "$OUT"
    rc=${PIPESTATUS[0]}
    echo >>"$OUT"
    echo "  工具退出码 $rc" >>"$OUT"
    if [ "$rc" -ne 0 ]; then
        code=1
    fi
else
    echo "【跳过】输入不全，先补齐再判" | tee -a "$OUT"
fi

verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
{
    echo "### Item 248 联盟色板判据"
    echo '```'
    cat "$OUT"
    echo '```'
    echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"
