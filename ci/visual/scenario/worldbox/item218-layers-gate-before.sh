#!/usr/bin/env bash
# Item 242 对照：把**改前形态**的产物喂给同一套判据，必须判红；同一份判据喂改后形态，必须判绿。
#
# 为什么不「在改前分支上跑一遍云端场景」：改前的代码没有 X 键映射、没有 HUD 常驻行、没有图例，
# 那时场景里 `/worldbox view maplayer` 还能设图层，但按 X 一点反应都没有——跑出来的日志里
# 一行 `key=X` / `hud=` / `legend=` 都不会有。所以对照直接喂「改前形态的日志」：
# 同一份 tools/item218_layers.py、同一套常量（LABEL_OF / 名册对账 / 色块对账），只换输入。
#
# 用例（每条都写了「只该被哪一条判红」，多红或少红都算判据不准）：
#   ⓪ 改后形态（正对照）：X 键按序 alliance→war→kingdom、HUD 行逐档等于 label()、图例带真名与真色
#      —— 必须判绿。少了这一条，下面全是红也证明不了判据分得清好坏。
#   ① 改前产物：只有 `[map-layer] mode=…` 诊断行，没有按键 / HUD 行 / 图例 —— 只该被「按键没抓到」+
#      「三个图层都没有 HUD 行」+「没有联盟图例段」判红。
#   ② 其余全对，只把 kingdom 档的 HUD 行喂成「联盟」（HUD 行不跟图层走）—— 只该被 HUD 逐字相等判红。
#   ③ 其余全对，只把图例名喂成 `?`、色块喂成「没有」—— 只该被「名字不合法」+「没有色块」判红。
#   ④ 其余全对，只把图例色块喂成 #FF00FF（疆域色是 #2A6BFF）—— 只该被色块对账判红。
#   ⑤ 其余全对，只把联盟档的图例整段删掉 —— 只该被「图例没带联盟名」判红。
#   ⑥ 其余全对，只把联盟名换成政体名「甲国」（服务端名册里是「甲乙同盟」）—— 只该被
#      「不是服务端快照里的真名」判红。这条专治「拿政体名冒充联盟名」。
set +e

OUT_DIR="${VB_OUT_DIR:-build}"
WORK="${OUT_DIR}/item218-before"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$HERE/../../../.." && pwd)"
JUDGE="$ROOT/tools/item218_layers.py"
[ -f "$JUDGE" ] || JUDGE="tools/item218_layers.py"
OUT="${OUT_DIR}/item218-layers-gate-before.txt"
mkdir -p "$OUT_DIR"
rm -rf "$WORK"
mkdir -p "$WORK"
: >"$OUT"
code=0
note() { echo "$*" | tee -a "$OUT"; }

if command -v python3 >/dev/null 2>&1; then PY=python3; else PY=python; fi

# 判据工具顶层就 import numpy（--overlay-only 也躲不开），云端镜像不预装，必须先装。
# 主门禁 item218-layers-gate.sh 同一段写法；没这一段的话判据每例都 ModuleNotFoundError，
# 对照会全红成「判据恒红/判据放水」这种假结论。
echo "== 装判据依赖（numpy / pillow） ==" | tee -a "$OUT"
if [ "${VB_SKIP_PIP:-0}" = "1" ]; then
    echo "【跳过】VB_SKIP_PIP=1，不装包" | tee -a "$OUT"
else
    $PY -m pip install --quiet --disable-pip-version-check numpy pillow >>"$OUT" 2>&1 \
        || echo "【警告】pip 装包有失败，继续" | tee -a "$OUT"
fi
# 诊断行（改前改后都有；图层颜色那条判据 0 要靠它，所以对照里保持原样）。
emit_diag() {
    printf '%s\n' \
        '[map-layer] mode=kingdom groups= colors=1:#AAAAAA,2:#BBBBBB wars=2-4' \
        '[map-layer] mode=alliance groups=1,2 colors=1:#2A6BFF,2:#2A6BFF wars=2-4' \
        '[map-layer] mode=war groups= colors=1:#FF0000,2:#00FF00 wars=2-4'
}

# 改后形态的浮层读数：三下按 X（alliance → war → kingdom）、每档一行 HUD、联盟档带图例。
emit_overlay_ok() {
    printf '%s\n' \
        '[map-layer] hud=王国色（默认）' \
        '[map-layer] legend=' \
        '[map-layer] key=X -> mode=alliance' \
        '[map-layer] hud=联盟' \
        '[map-layer] legend=甲乙同盟:#2A6BFF' \
        '[map-layer] legend name=甲乙同盟 id=7 color=#2A6BFF swatch=yes' \
        '[map-layer] key=X -> mode=war' \
        '[map-layer] hud=战争' \
        '[map-layer] legend=' \
        '[map-layer] key=X -> mode=kingdom' \
        '[map-layer] hud=王国色（默认）' \
        '[map-layer] legend='
}

# 服务端名册：图例里的名字必须跟这里逐字对上（`diplo alliance list` 的真实输出形态）。
emit_roster() {
    printf '%s\n' \
        '全服联盟（1 个）：' \
        '联盟 #7 甲乙同盟 等级3 成员 #1 甲国、#2 乙国'
}

run_case() { # <说明> <形态> <期望: GREEN|RED> <必须命中的问题关键字>
    local label="$1" kind="$2" want="$3" needle="$4" rc verdict
    : >"$WORK/client.log"
    case "$kind" in
        good)
            emit_diag >"$WORK/client.log"
            emit_overlay_ok >>"$WORK/client.log" ;;
        before)
            emit_diag >"$WORK/client.log" ;;
        wrong-hud)
            emit_diag >"$WORK/client.log"
            emit_overlay_ok | sed 's/^\[map-layer\] hud=王国色（默认）$/[map-layer] hud=联盟/' \
                >>"$WORK/client.log" ;;
        bad-name)
            emit_diag >"$WORK/client.log"
            emit_overlay_ok \
                | sed -e 's/甲乙同盟:#2A6BFF/?:#2A6BFF/' \
                      -e 's/name=甲乙同盟 id=7 color=#2A6BFF swatch=yes/name=? id=7 color=#2A6BFF swatch=no/' \
                >>"$WORK/client.log" ;;
        wrong-color)
            emit_diag >"$WORK/client.log"
            emit_overlay_ok \
                | sed -e 's/甲乙同盟:#2A6BFF/甲乙同盟:#FF00FF/' \
                      -e 's/name=甲乙同盟 id=7 color=#2A6BFF/name=甲乙同盟 id=7 color=#FF00FF/' \
                >>"$WORK/client.log" ;;
        no-legend)
            emit_diag >"$WORK/client.log"
            emit_overlay_ok | grep -v 'legend=甲乙同盟\|legend name=甲乙同盟' \
                >>"$WORK/client.log" ;;
        polity-name)
            emit_diag >"$WORK/client.log"
            emit_overlay_ok \
                | sed -e 's/甲乙同盟:#2A6BFF/甲国:#2A6BFF/' \
                      -e 's/name=甲乙同盟 id=7/name=甲国 id=7/' \
                >>"$WORK/client.log" ;;
    esac
    emit_roster >"$WORK/roster.txt"

    note "--- 对照 $label ---"
    PYTHONIOENCODING=utf-8 "$PY" "$JUDGE" --overlay-only \
        --log "$WORK/client.log" --diplo "$WORK/roster.txt" \
        --json "$WORK/readings.json" >"$WORK/out.txt" 2>&1
    rc=$?
    cat "$WORK/out.txt" >>"$OUT"
    # verdict 从**这一例自己**的输出里取：从累计文件里 tail -1 会把上一例的绿灯顶上来（假绿）。
    verdict=$(grep -a '^verdict=' "$WORK/out.txt" | tail -1 | cut -d= -f2)
    note "  退出码 $rc，verdict=${verdict:-空}"
    if [ "$want" = "GREEN" ]; then
        if [ "$rc" -eq 0 ] && [ "${verdict:-}" = "GREEN" ]; then
            note "  ok 判绿（这份是改后形态，本来就该绿）"
        else
            note "  【红】改后形态居然没判绿 —— 判据恒红，下面的对照全都不算数"
            code=1
        fi
        return 0
    fi
    if [ "$rc" -ne 0 ] && [ "${verdict:-}" = "RED" ]; then
        note "  ok 判红（本来就该红）"
    else
        note "  【红】这份改前产物居然没判红 —— 判据放水了"
        code=1
        return 0
    fi
    # 红得对不对：必须命中这一条该命中的问题，别的判据顺带红不算（那说明判据分不清症状）。
    if grep -aqF -- "$needle" "$OUT"; then
        note "  ok 命中的正是该红的那条：$needle"
    else
        note "  【红】红了，但不是被「$needle」判红的 —— 判据认不出这个症状"
        code=1
    fi
}

note "== Item 242 改前形态对照（同一套判据、同样常量，只换输入） =="
run_case "⓪ 改后形态（正对照，必须绿）" good GREEN ""
run_case "① 改前产物：只有图层诊断行，没有 X 键 / HUD 行 / 图例" before RED "X 键循环不对"
run_case "② HUD 行不跟图层走（kingdom 档打成「联盟」）" wrong-hud RED "HUD 行与图层不符"
run_case "③ 图例名是 `?` 且那一行没有色块" bad-name RED "不合法"
run_case "④ 图例色块与联盟成员疆域填充色不一致" wrong-color RED "与联盟成员疆域的填充色"
run_case "⑤ 联盟档的图例整段没有（legend= 空着）" no-legend RED "图例没带联盟名"
run_case "⑥ 图例名拿政体名「甲国」冒充（名册里是「甲乙同盟」）" polity-name RED "不是服务端快照里的真名"

verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
{
    echo "### Item 242 改前形态对照"
    echo '```'
    cat "$OUT"
    echo '```'
    echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"
