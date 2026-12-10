#!/usr/bin/env bash
# context-source-gate.sh —— worldbox 世界信息源云端判据（item 191 / G191-02..07）
#
# 跑在 visual-shot.yml 的最后一步：客户端已经停了，只读文件，不许再发指令。
# 输入：
#   仓库源码（静态段：旧拍照包删干净没、按钮 id 清干净没、版本钉对不对、单测在不在）
#   $VB_OUT_DIR/stub-requests.log        桩模型每轮的 `context …` 行（系统提示词读数；log_line
#                                        会在这条前面加时间戳，所以只按 `context day_hits=` 捞，别锚行首）
#   $VB_OUT_DIR/scene.txt                场景脚本写的 kv 读数（两轮回复、快门日志、照片字节数）
#   $VB_OUT_DIR/context-source-readings.txt  场景读数全文（排障用，原文也进报告）
#   $VB_RUN_LOG                          客户端日志（世界信息源注册/取景日志）
#   $VB_SHOT_DIR/*.png                   截图（只判存在与非黑比例，不读像素内容）
# 输出：$VB_OUT_DIR/context-source-gate.txt，任何一条 FAIL → 退出码 1。
#
# 口径说明（别改回去）：
#   * 「天数/速度没重复」不能用整份系统提示词里 `第 N 天` 的次数来判——参谋那份还有
#     「[第 N 天] …」事件行，总数本来就可能 >1。判据是**世界信息源自己那一段**里
#     src_day_hits=0 且 src_speed_hits=0，同时整份 day_hits≥1 证明参谋那段还在。
#   * 「回复里有天数/坐标」由桩模型回显系统提示词得到：它把坐标/天数/视角原样念出来，
#     所以这条断言等于「系统提示词里真有这些数，且能被模型看见」。
set -uo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
OUT="${VB_OUT_DIR:-build}"
SHOTS="${VB_SHOT_DIR:-$OUT/shots}"
READING="$OUT/context-source-readings.txt"
SCENE="$OUT/scene.txt"
STUB="$OUT/stub-requests.log"
CLIENT_LOG="${VB_RUN_LOG:-$OUT/client.log}"
ROOT="${GITHUB_WORKSPACE:-$(cd "$HERE/../../../.." && pwd)}"
RESULT="$OUT/context-source-gate.txt"
mkdir -p "$OUT"
: >"$RESULT"

PASSES=0
FAILS=0
note() { echo "$*" | tee -a "$RESULT"; }
ok()   { PASSES=$((PASSES + 1)); echo "  [PASS] $*" | tee -a "$RESULT"; }
bad()  { FAILS=$((FAILS + 1));  echo "  [FAIL] $*" | tee -a "$RESULT"; }
info() { echo "  [INFO] $*" | tee -a "$RESULT"; }

# ---------- 读数解析 ----------
scene_kv() { [ -f "$SCENE" ] && grep -a "^$1=" "$SCENE" | tail -1 | cut -d= -f2-; }

# `context …` 行的字段：值里允许有空格（「沙盘平面格 (495, 512)，地表 y=64」），所以按**已知键名**
# 收尾——通用规则「空格 + 任意 x=」会把「地表 y=64」当成下一个字段。
# 一律用 sed 不用 python：gate 要在客户端停机后读文件，python3 的 stdout 编码跟着控制台走
# （Windows 上 cp936 会把中文读数打印成乱码，比较就假红），sed 是纯字节处理，不挑 locale。
cf() { # <context 行> <键名>
    # 两步走，不能一步 `.*KEY=(.*)( KEY2=|$)`：sed 没有非贪婪量词，`(.*)` 会吃到最后一个键名才收尾。
    printf '%s' "$1" | sed -nE "s/.*[[:space:]]$2=//p" \
        | sed -nE 's/[[:space:]](day_hits|src_day_hits|src_speed_hits|photo_turn|photo_header|chat_header|aim|src_aim|src_cursor|view|sys_coord|grid_hits|sys_bytes)=.*//p'
}

# 把「沙盘平面格 (495, 512)，地表 y=64」这类文字归一成 `495,512`（没有坐标就空串）
ncoord() {
    printf '%s' "$1" | sed -nE 's/.*\((-?[0-9]+),[[:space:]]*(-?[0-9]+).*/\1,\2/p'
}

ctx_lines() { [ -f "$STUB" ] && grep -a 'context day_hits=' "$STUB" 2>/dev/null; }

# ---------- 截图：只判「存在 + 非黑」，观感归人眼 ----------
STATS_PY=""
for cand in "$HERE/../../png_stats.py" "ci/visual/png_stats.py" "ci-visual/.github/visual/png_stats.py"; do
    [ -f "$cand" ] && { STATS_PY="$cand"; break; }
done
shot_ok() {
    local name="$1" png="$SHOTS/$1" ratio=""
    if [ ! -f "$png" ]; then bad "$name 没生成"; return 1; fi
    [ -n "$STATS_PY" ] && ratio=$(python3 "$STATS_PY" "$png" 2>/dev/null | sed -nE 's/.*nonblack=([0-9.]+).*/\1/p')
    if [ -z "$ratio" ]; then
        ok "$name 存在（$(wc -c <"$png") 字节，png_stats 不可用，未算非黑）"
        return 0
    fi
    if awk -v r="$ratio" 'BEGIN{exit !(r+0 >= 0.90)}'; then
        ok "$name 存在（$(wc -c <"$png") 字节，nonblack=$ratio）"
    else
        bad "$name nonblack=$ratio < 0.90（画面基本是黑的）"
    fi
}

note "仓库根：$ROOT"
[ -f "$READING" ] && note "读数文件：$READING" || note "【注意】没有读数文件 $READING（场景脚本可能很早就挂了）"
[ -f "$CLIENT_LOG" ] && note "客户端日志：$CLIENT_LOG" || note "【注意】没有客户端日志 $CLIENT_LOG"
[ -f "$STUB" ] && note "桩请求日志：$STUB" || note "【注意】没有桩请求日志 $STUB"
note ""

# ---------------------------------------------------------------- S 静态（G191-02..06）
# 静态段要 grep 的字符串（旧类名 / 旧按钮 id / photo-pin）本脚本自己也得写一遍，所以每个
# 目录扫描都 --exclude 掉自己，否则门禁把自己判红。
note '== S1 旧拍照包 8 个类名在 src/ 零命中（G191-02） =='
S1=$(grep -rlE 'PhotoCapture|PhotoModeMachine|PhotoOverlay|PhotoPinClient|PhotoShot|PhotoView|PinLocator|PinTarget' "$ROOT/src" 2>/dev/null || true)
if [ -z "$S1" ]; then
    ok '8 个类名在 src/ 零命中'
else
    bad "src/ 里还提到旧拍照类：$(printf '%s' "$S1" | tr '\n' ' ')"
fi
S1B=$(grep -rlE --exclude=context-source-gate.sh 'PhotoCapture|PhotoModeMachine|PhotoOverlay|PhotoPinClient|PhotoShot|PhotoView|PinLocator|PinTarget' "$ROOT/ci" "$ROOT/tools" 2>/dev/null || true)
if [ -z "$S1B" ]; then
    ok '8 个类名在 ci/ 与 tools/ 也零命中'
else
    bad "ci/ 或 tools/ 里还提到旧拍照类：$(printf '%s' "$S1B" | tr '\n' ' ')"
fi
note ""

note '== S2 旧按钮 id 清零（G191-03） =='
S2=$(grep -rlE --exclude=context-source-gate.sh 'wb-photo-button|wb-pin-button' "$ROOT/src" "$ROOT/ci" "$ROOT/tools" 2>/dev/null || true)
if [ -z "$S2" ]; then
    ok 'wb-photo-button / wb-pin-button 在 src/、ci/、tools/ 零命中'
else
    bad "旧按钮 id 还有残留：$(printf '%s' "$S2" | tr '\n' ' ')"
fi
note ""

note '== S3 不再用老的 setContextProvider（G191-04） =='
S3=$(grep -rn 'setContextProvider' "$ROOT/src/main/java" 2>/dev/null || true)
if [ -z "$S3" ]; then
    ok 'setContextProvider 在 src/main/java 零命中'
else
    bad "还在用 setContextProvider：$S3"
fi
note ""

note '== S4 旧场景脚本 photo-pin 无残脚 =='
S4=$(grep -rln --exclude=context-source-gate.sh 'photo-pin' "$ROOT/ci" "$ROOT/tools" 2>/dev/null || true)
if [ -z "$S4" ]; then
    ok 'ci/ 与 tools/ 里没有 photo-pin 字样'
else
    bad "photo-pin 还有残留：$(printf '%s' "$S4" | tr '\n' ' ')"
fi
note ""

note '== S5 yumoai 版本钉（G191-06） =='
S5A=$(grep -n 'com.yumo233:yumoai:' "$ROOT/build.gradle" 2>/dev/null | tr -d ' ')
if printf '%s' "$S5A" | grep -q 'com.yumo233:yumoai:1.1.10'; then
    ok "build.gradle 依赖坐标是 1.1.10（$S5A）"
else
    bad "build.gradle 依赖坐标不是 1.1.10：$S5A"
fi
S5B=$(grep -n '^  YUMOAI_REF:' "$ROOT/.github/workflows/build.yml" 2>/dev/null | tr -d ' ')
if printf '%s' "$S5B" | grep -q '248270ed098c36877ae560f670dbfe10f29e9978'; then
    ok "build.yml YUMOAI_REF 已钉到 ContextSource 之后那一版（$S5B）"
else
    bad "build.yml YUMOAI_REF 不对：$S5B"
fi
S5C=$(grep -n '^  YUMOAI_REF:' "$ROOT/.github/workflows/visual-spike.yml" 2>/dev/null | tr -d ' ')
if printf '%s' "$S5C" | grep -q '248270ed098c36877ae560f670dbfe10f29e9978'; then
    ok "visual-spike.yml YUMOAI_REF 同步（$S5C）"
else
    bad "visual-spike.yml YUMOAI_REF 不对：$S5C"
fi
if [ "$(printf '%s' "$S5B" | cut -d: -f3)" = "$(printf '%s' "$S5C" | cut -d: -f3)" ]; then
    ok '两个 workflow 的 YUMOAI_REF 是同一个 SHA'
else
    bad "两个 workflow 的 YUMOAI_REF 不一样：build=$S5B / spike=$S5C"
fi
note ""

note '== S6 世界信息源单测存在且跑得起来（G191-05） =='
TESTF="$ROOT/src/test/java/com/yumo233/worldbox/client/context/WorldInfoTextTest.java"
TEXTF="$ROOT/src/main/java/com/yumo233/worldbox/client/context/WorldInfoText.java"
SRCF="$ROOT/src/main/java/com/yumo233/worldbox/client/context/WorldInfoSource.java"
if [ -f "$TESTF" ]; then
    TC=$(grep -c '@Test' "$TESTF" 2>/dev/null || true)
    if [ "${TC:-0}" -ge 16 ]; then
        ok "WorldInfoTextTest 有 $TC 个 @Test（普通轮 / 拍照轮 / 取景三分支都在）"
    else
        bad "WorldInfoTextTest 只有 ${TC:-0} 个 @Test（要 ≥16）"
    fi
    for probe in 'PhotoAim.block(' 'PhotoAim.flat(' 'PhotoAim.none(' 'text(' 'aim('; do
        if grep -q -- "$probe" "$TESTF"; then ok "单测覆盖了 $probe"; else bad "单测没覆盖 $probe"; fi
    done
else
    bad "找不到单测 $TESTF"
fi
if [ -f "$TEXTF" ]; then
    # 单测跑在纯 JUnit JVM 上（没有 Minecraft 类路径），被测类只要碰 net.minecraft 就会
    # NoClassDefFoundError：纯逻辑与客户端胶水必须分家，这条是那道墙的看门狗。
    # 只认 import 行：javadoc 里写一句「胶水留在 net.minecraft 那边」不算引用。
    if grep -qE '^[[:space:]]*import[[:space:]]+net\.minecraft' "$TEXTF"; then
        bad 'WorldInfoText 引用了 net.minecraft，纯 JUnit 里加载不了（胶水要留在 WorldInfoSource）'
    else
        ok 'WorldInfoText 一条 net.minecraft 都不引用（纯逻辑，单测直接跑）'
    fi
else
    bad "找不到纯逻辑类 $TEXTF"
fi
if [ -f "$SRCF" ] && grep -q 'ID = "worldbox.world";' "$SRCF"; then
    ok '注册 id 常量是 worldbox.world（ID = "worldbox.world";）'
else
    bad 'WorldInfoSource 里的注册 id 常量不见了或改了值'
fi
note ""

# ---------------------------------------------------------------- R1 注册
note '== R1 世界信息源注册上了（id=worldbox.world） =='
REG=$(grep -a '世界信息源已注册' "$CLIENT_LOG" 2>/dev/null | tail -1)
info "注册日志：${REG:-（没读到）}"
if printf '%s' "$REG" | grep -q 'worldbox.world'; then
    ok '客户端日志有「世界信息源已注册：id=worldbox.world」'
else
    bad '客户端日志没有世界信息源注册行（id=worldbox.world）'
fi
note ""

# ---------------------------------------------------------------- R2 普通对话轮
note '== R2 普通对话轮：世界信息源那段进了系统提示词（G191-07 上半） =='
PLAIN=$(ctx_lines | grep -a 'photo_turn=0' | grep -a 'chat_header=1' | head -1)
info "context 行：${PLAIN:-（没有）}"
PLAIN_REPLY=$(scene_kv plain_reply)
info "桩回复读数：$(printf '%s' "$PLAIN_REPLY" | cut -c1-240)"
if [ -z "$PLAIN" ]; then
    bad '桩请求日志里没有普通轮的 context 行（普通轮压根没发出去？）'
else
    [ "$(cf "$PLAIN" chat_header)" = "1" ] \
        && ok '普通轮系统提示词里有「当前镜头与选中（worldbox.world）」那一段' \
        || bad "普通轮没有世界信息源那段（chat_header=$(cf "$PLAIN" chat_header)）"
    [ "$(cf "$PLAIN" photo_header)" = "0" ] \
        && ok '普通轮没有「本次取景」段（拍照专用，普通轮不该出现）' \
        || bad "普通轮出现了拍照专用段（photo_header=$(cf "$PLAIN" photo_header)）"
    PCUR=$(cf "$PLAIN" src_cursor)
    if printf '%s' "$PCUR" | grep -qE '^-?[0-9]+,-?[0-9]+$'; then
        ok "普通轮「光标世界点」是真实坐标：$PCUR"
    else
        bad "普通轮「光标世界点」读不出坐标（src_cursor=$PCUR）"
    fi
    [ "$(cf "$PLAIN" src_day_hits)" = "0" ] && [ "$(cf "$PLAIN" src_speed_hits)" = "0" ] \
        && ok '世界信息源那一段没重复天数/速度（src_day_hits=0 src_speed_hits=0）' \
        || bad "世界信息源重复拼了天数/速度：src_day_hits=$(cf "$PLAIN" src_day_hits) src_speed_hits=$(cf "$PLAIN" src_speed_hits)"
    PDAY=$(cf "$PLAIN" day_hits)
    if [ "${PDAY:-0}" -ge 1 ]; then
        ok "整份系统提示词仍有天数（参谋那段没被顶掉，day_hits=$PDAY）"
    else
        bad '整份系统提示词里一个天数都没有（参谋那段没了？）'
    fi
fi
if printf '%s' "$PLAIN_REPLY" | grep -q '镜头这会儿对着'; then
    ok '普通轮模型回复出现了（桩模型固定回话）'
else
    bad '普通轮没等到桩模型的回显回复（读数 plain_reply 为空或不是这一句）'
fi
PCOORD=$(printf '%s' "$PLAIN_REPLY" | grep -oE '坐标 -?[0-9]+,-?[0-9]+' | head -1)
PDAY_REPLY=$(printf '%s' "$PLAIN_REPLY" | grep -oE '第 [0-9]+ 天' | head -1)
if [ -n "$PCOORD" ]; then
    ok "普通轮回复里带坐标：$PCOORD"
else
    bad "普通轮回复里没有坐标（模型没看见光标世界点？）：$(printf '%s' "$PLAIN_REPLY" | cut -c1-160)"
fi
if [ -n "$PDAY_REPLY" ]; then
    ok "普通轮回复里带天数：$PDAY_REPLY"
else
    bad "普通轮回复里没有天数：$(printf '%s' "$PLAIN_REPLY" | cut -c1-160)"
fi
note ""

# ---------------------------------------------------------------- R3 拍照轮
note '== R3 拍照轮：取景坐标与 aimForPhoto() 一致（G191-07 下半） =='
PHOTO=$(ctx_lines | grep -a 'photo_turn=1' | tail -1)
info "context 行：${PHOTO:-（没有）}"
PHOTO_REPLY=$(scene_kv photo_reply)
info "桩回复读数：$(printf '%s' "$PHOTO_REPLY" | cut -c1-240)"
if [ -z "$PHOTO" ]; then
    bad '桩请求日志里没有拍照轮的 context 行（照片没送到模型，或照片被降级成纯文本）'
else
    [ "$(cf "$PHOTO" photo_header)" = "1" ] \
        && ok '拍照轮系统提示词里有「本次取景（worldbox.world）」段' \
        || bad "拍照轮没有世界信息源的取景段（photo_header=$(cf "$PHOTO" photo_header)）"
    PAIM=$(cf "$PHOTO" aim)
    PSRC=$(cf "$PHOTO" src_aim)
    info "快门时 aimForPhoto()：$PAIM；世界信息源段落里的取景坐标：$PSRC"
    if printf '%s' "$PAIM" | grep -qE '平面格|方块坐标'; then
        ok "取景打到了地面（$PAIM）"
    else
        bad "取景没打到地面（aim=$PAIM）——机位在城正上方、光标居中，本该命中沙盘"
    fi
    PNC=$(ncoord "$PAIM")
    if [ -n "$PNC" ] && [ "$PNC" = "$(printf '%s' "$PSRC" | tr -d ' ')" ]; then
        ok "aimForPhoto() 与世界信息源段落是同一个点（$PNC）"
    else
        bad "两处坐标对不上：快门 aim=[$PNC] 段落=[$PSRC]"
    fi
    [ "$(cf "$PHOTO" src_day_hits)" = "0" ] && [ "$(cf "$PHOTO" src_speed_hits)" = "0" ] \
        && ok '拍照轮世界信息源也没重复天数/速度' \
        || bad "拍照轮重复拼了天数/速度：src_day_hits=$(cf "$PHOTO" src_day_hits) src_speed_hits=$(cf "$PHOTO" src_speed_hits)"
    PVIEW=$(cf "$PHOTO" view)
    if printf '%s' "$PVIEW" | grep -qE '^(沙盘视角|正交视角|3D 视角)$'; then
        ok "拍照轮报出了镜头视角：$PVIEW"
    else
        bad "拍照轮没有镜头视角（view=$PVIEW）"
    fi
fi
if printf '%s' "$PHOTO_REPLY" | grep -q '你给的是'; then
    ok '拍照轮模型回话出现了（带图那一轮的固定回话）'
else
    bad '拍照轮没等到带图回话（照片没送到模型？）'
fi
if printf '%s' "$PHOTO_REPLY" | grep -qE '坐标 -?[0-9]+,-?[0-9]+'; then
    ok "拍照轮回复里带坐标：$(printf '%s' "$PHOTO_REPLY" | grep -oE '坐标 -?[0-9]+,-?[0-9]+' | head -1)"
else
    bad "拍照轮回复里没有坐标：$(printf '%s' "$PHOTO_REPLY" | cut -c1-160)"
fi
PHDAY_REPLY=$(printf '%s' "$PHOTO_REPLY" | grep -oE '第 [0-9]+ 天' | head -1)
if [ -n "$PHDAY_REPLY" ]; then
    ok "拍照轮回复里带天数：$PHDAY_REPLY"
else
    bad "拍照轮回复里没有天数（照片那轮模型不知道第几天）：$(printf '%s' "$PHOTO_REPLY" | cut -c1-160)"
fi
note ""

# ---------------------------------------------------------------- R3B 拍照之后再问一句
note '== R3B 拍照之后再问「我在看哪」：普通轮照样带天数/坐标（G191-07 收尾） =='
LOOK=$(ctx_lines | grep -a 'photo_turn=0' | grep -a 'chat_header=1' | tail -1)
info "context 行：${LOOK:-（没有）}"
LOOK_REPLY_TXT=$(scene_kv look_reply_after)
info "桩回复读数：$(printf '%s' "$LOOK_REPLY_TXT" | cut -c1-240)"
if printf '%s' "$LOOK_REPLY_TXT" | grep -q '照片拍完了'; then
    ok '拍照之后那一轮模型回话了（开场白「照片拍完了」）'
else
    bad "拍照之后那一轮没等到回话：$(printf '%s' "$LOOK_REPLY_TXT" | cut -c1-160)"
fi
if printf '%s' "$LOOK_REPLY_TXT" | grep -qE '坐标 -?[0-9]+,-?[0-9]+'; then
    ok "拍照之后那轮回复仍带坐标：$(printf '%s' "$LOOK_REPLY_TXT" | grep -oE '坐标 -?[0-9]+,-?[0-9]+' | tail -1)"
else
    bad "拍照之后那轮回复没有坐标：$(printf '%s' "$LOOK_REPLY_TXT" | cut -c1-160)"
fi
if printf '%s' "$LOOK_REPLY_TXT" | grep -qE '第 [0-9]+ 天'; then
    ok "拍照之后那轮回复仍带天数：$(printf '%s' "$LOOK_REPLY_TXT" | grep -oE '第 [0-9]+ 天' | tail -1)"
else
    bad "拍照之后那轮回复没有天数：$(printf '%s' "$LOOK_REPLY_TXT" | cut -c1-160)"
fi
if [ -n "$LOOK" ]; then
    [ "$(cf "$LOOK" src_day_hits)" = "0" ] && [ "$(cf "$LOOK" src_speed_hits)" = "0" ] \
        && ok '拍照之后那轮世界信息源也没重复天数/速度（仍是参谋那份在写）' \
        || bad "拍照之后那轮重复拼了天数/速度：src_day_hits=$(cf "$LOOK" src_day_hits) src_speed_hits=$(cf "$LOOK" src_speed_hits)"
fi
note ""

# ---------------------------------------------------------------- R4 快门与照片
note '== R4 快门：取景框 → 照片已发送 → 照片落盘 =='
AIMLOG=$(grep -a '世界信息源取景' "$CLIENT_LOG" 2>/dev/null | tail -1)
info "取景日志：${AIMLOG:-（没读到）}"
if [ -n "$AIMLOG" ]; then
    ok 'WorldInfoSource.aimForPhoto() 真跑过（客户端日志有「世界信息源取景：…」）'
else
    bad '客户端日志没有「世界信息源取景：」（aimForPhoto 没被调用，取景来源不是 worldbox）'
fi
for mark in '\[yumoai-ai\] 进入拍照模式。' '\[yumoai-ai\] 取景框已画出'; do
    if grep -aq "$mark" "$CLIENT_LOG" 2>/dev/null; then
        ok "客户端日志有 $mark"
    else
        bad "客户端日志没有 $mark（yumoai 的拍照模式没走到这一步）"
    fi
done
SENT=$(grep -a '照片已发送：PNG' "$CLIENT_LOG" 2>/dev/null | tail -1)
info "快门日志：${SENT:-（没读到）}"
PNGBYTES=$(printf '%s' "$SENT" | grep -oE 'PNG [0-9]+ 字节' | grep -oE '[0-9]+' | head -1)
if [ -n "$PNGBYTES" ] && [ "$PNGBYTES" -gt 0 ]; then
    ok "照片已发送：PNG $PNGBYTES 字节"
else
    bad '客户端日志没有「照片已发送：PNG N 字节」'
fi
PFILE=$(scene_kv photo_file)
PBYTES=$(scene_kv photo_bytes)
if [ -n "$PBYTES" ] && [ "$PBYTES" -gt 0 ]; then
    ok "实拍照片落盘：$PFILE（$PBYTES 字节）"
else
    bad "读数里没有照片文件/字节数（photo_file=$PFILE photo_bytes=$PBYTES）"
fi
PRECT=$(scene_kv photo_rect)
info "拍照按钮矩形：${PRECT:-（没读到）}"
if printf '%s' "$PRECT" | grep -qE 'sel=#ya-photo'; then
    ok 'yumoai 自己的「拍照」按钮（#ya-photo）有矩形（worldbox 不再注自己的按钮）'
else
    bad 'uirects 探针没读到 #ya-photo 矩形'
fi
note ""

# ---------------------------------------------------------------- R5 旧注入确已消失
note '== R5 worldbox 自己的拍照/标点注入已经没了 =='
for mark in '聊天面板已注入' 'wb-photo-button' 'wb-pin-button'; do
    CNT=$(grep -ac -- "$mark" "$CLIENT_LOG" 2>/dev/null || true)
    if [ "${CNT:-0}" -eq 0 ]; then
        ok "客户端日志里没有「$mark」（旧注入零命中）"
    else
        bad "客户端日志还出现「$mark」$CNT 次（旧注入还在跑）"
    fi
done
note ""

# ---------------------------------------------------------------- R6 截图
note '== R6 截图（存在 + 非黑，不读像素内容） =='
for shot in 01-chat-panel.png 02-plain-turn.png 03-viewfinder.png 04-photo-reply.png 05-look-after-photo.png; do
    shot_ok "$shot" || true
done
note ""

note '== 桩模型每轮的系统提示词读数（原文） =='
ctx_lines | sed 's/^/  /' | tee -a "$RESULT"
note ""
note "== 汇总：PASS $PASSES / FAIL $FAILS =="
if [ "$FAILS" -gt 0 ]; then
    note '结论：门禁没过（见上面 [FAIL]）'
    exit 1
fi
note '结论：worldbox 世界信息源云端判据全过'
exit 0
