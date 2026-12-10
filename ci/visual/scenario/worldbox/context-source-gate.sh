#!/usr/bin/env bash
# 判据：世界信息上下文来源（gate_script = ci/visual/scenario/worldbox/context-source-gate.sh，Item 191 / G191-07）
#
# 验的是 Item 191 的两条主线在真机上接上了：
#   ① 拍照那一轮：WorldInfoSource.aimForPhoto() 在按下快门时给出的取景坐标，
#      经 ContextSource → 系统提示词，真的飞到了模型那边（桩日志 `photo coord=`）；
#   ② 追问那一轮：照片本身不进聊天历史，只有「最近一次拍照对准」这一行能把坐标带出来
#      （桩日志 `world coord=`，且必须和拍照轮读到的是**同一个**坐标）。
#
# 判据来源：
#   1) 客户端日志：来源注册行 / 拍照链（进模式、取景框、照片已发送）；
#   2) 桩模型日志（stub-requests.log）：模型这一轮真正读到的世界读数与它的回显正文；
#   3) 场景读数（context-source-scene.txt）与截图文件字节数（只量大小，不读像素，看图归人）。
#
# 退出码：0 = 全绿；1 = 至少一条硬判据挂（`conclusion=success` 不能当门禁绿，看 verdict）。
set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${VB_LIB_DIR:?VB_LIB_DIR 未设置：云端由 reusable workflow 注入，本地跑请指向 mc-ai-scaffold 的 .github/visual 目录}"
# shellcheck source=/dev/null
. "$VB_LIB_DIR/lib.sh"

OUT_DIR="${VB_OUT_DIR:-build}"
RESULT="${OUT_DIR}/gate-context-source.txt"
SCENE_TXT="${OUT_DIR}/context-source-scene.txt"
READINGS="${OUT_DIR}/context-source-readings.txt"
STUB_LOG="${OUT_DIR}/stub-requests.log"
LOG="${VB_RUN_LOG:-${OUT_DIR}/client.log}"
if [ ! -f "$LOG" ] && [ -n "${VB_RUN_DIR:-}" ] && [ -f "${VB_RUN_DIR}/logs/latest.log" ]; then
    LOG="${VB_RUN_DIR}/logs/latest.log"
fi
SHOT_DIR="${VB_SHOT_DIR:-${OUT_DIR}/shots}"

mkdir -p "$OUT_DIR"
: >"$RESULT"
VERDICT=0

say() { printf '%s\n' "$*" | tee -a "$RESULT"; }
ok() { say "PASS  ${1}｜实得=${2}｜期望=${3}"; }
bad() { say "FAIL  ${1}｜实得=${2}｜期望=${3}"; VERDICT=1; }
info() { say "INFO  ${1}｜实得=${2}"; }
soft() { say "SOFT  ${1}｜实得=${2}｜（只记录，不判红）"; }
eq() { if [ "$2" = "$3" ]; then ok "$1" "$2" "$3"; else bad "$1" "$2" "$3"; fi; }
num() {
    if [ -n "$2" ] && [ "$2" -gt "$3" ] 2>/dev/null; then
        ok "$1" "$2" "> $3"
    else
        bad "$1" "${2:-（空）}" "> $3"
    fi
}
contains() { case "$2" in *"$3"*) ok "$1" "$2" "含「$3」";; *) bad "$1" "$2" "含「$3」";; esac; }

say "== 世界信息上下文来源门禁（Item 191 / G191-07）=="
say "客户端日志：$LOG"
say "桩模型日志：$STUB_LOG"
say "场景读数：$SCENE_TXT"

if [ ! -f "$LOG" ]; then
    bad "客户端日志存在" "缺失" "$LOG"
    say ""
    say "verdict=$VERDICT"
    [ -n "${GITHUB_STEP_SUMMARY:-}" ] && cat "$RESULT" >>"$GITHUB_STEP_SUMMARY"
    exit "$VERDICT"
fi

log_text() {
    if iconv -f UTF-8 -t UTF-8 "$LOG" >/dev/null 2>&1; then
        iconv -f UTF-8 -t UTF-8 "$LOG"
    else
        iconv -f GBK -t UTF-8 "$LOG"
    fi
}
LOG_TEXT="$(log_text)"
log_n() { printf '%s\n' "$LOG_TEXT" | grep -acE -- "$1" 2>/dev/null || true; }

say ""
say "---- 断言 1：上下文来源注册（id 固定 worldbox.world）----"
REG_N="$(log_n '世界信息上下文来源已注册（id=worldbox\.world）')"
num "01 注册日志出现次数" "${REG_N:-0}" 0
if [ "${REG_N:-0}" -gt 0 ]; then
    printf '%s\n' "$LOG_TEXT" | grep -a '世界信息上下文来源已注册' | tail -3 | sed 's/^/    /' | tee -a "$RESULT"
fi

say ""
say "---- 断言 2：拍照链（进模式 → 取景框 → 照片已发送）----"
ENTER_N="$(log_n '\[yumoai-ai\] 进入拍照模式。')"
FRAME_N="$(log_n '\[yumoai-ai\] 取景框已画出：gui=[0-9]+x[0-9]+')"
SENT_N="$(log_n '\[yumoai-ai\] 照片已发送：PNG [0-9]+')"
FAIL_N="$(log_n '\[yumoai-ai\] 拍照失败：')"
num "02a 进入拍照模式" "${ENTER_N:-0}" 0
num "02b 取景框已画出" "${FRAME_N:-0}" 0
num "02c 照片已发送" "${SENT_N:-0}" 0
eq "02d 拍照失败次数" "${FAIL_N:-0}" 0

say ""
say "---- 断言 3：拍照轮的取景坐标真的到了模型（aimForPhoto → ContextSource）----"
if [ ! -f "$STUB_LOG" ]; then
    bad "桩模型日志存在" "缺失" "$STUB_LOG"
    PHOTO_LINE=""
    WORLD_LINE=""
else
    PHOTO_LINE="$(grep -a 'photo coord=' "$STUB_LOG" | tail -1)"
    WORLD_LINE="$(grep -a 'world coord=' "$STUB_LOG" | tail -1)"
    info "桩拍照轮原文" "${PHOTO_LINE:-（空）}"
    if [ -n "$PHOTO_LINE" ]; then
        PHOTO_COORD="$(printf '%s' "$PHOTO_LINE" | sed -nE 's/.* coord=([^ ]+).*/\1/p')"
        PHOTO_DAY="$(printf '%s' "$PHOTO_LINE" | sed -nE 's/.* day=([^ ]+).*/\1/p')"
        PHOTO_SPEED="$(printf '%s' "$PHOTO_LINE" | sed -nE 's/.* speed=([^ ]+).*/\1/p')"
        PHOTO_CITY="$(printf '%s' "$PHOTO_LINE" | sed -nE 's/.* city=(.+)$/\1/p')"
    else
        PHOTO_COORD=""; PHOTO_DAY=""; PHOTO_SPEED=""; PHOTO_CITY=""
    fi
    if [ -n "$PHOTO_COORD" ] && [ "$PHOTO_COORD" != "-" ]; then
        ok "03a 拍照轮取景坐标" "$PHOTO_COORD" "非空（x,z 或 x,y,z）"
    else
        bad "03a 拍照轮取景坐标" "${PHOTO_COORD:-（空）}" "非空（x,z 或 x,y,z）"
    fi
    if [ -n "$PHOTO_DAY" ] && [ "$PHOTO_DAY" != "-" ]; then
        ok "03b 拍照轮天数" "第 $PHOTO_DAY 天" "数字"
    else
        bad "03b 拍照轮天数" "${PHOTO_DAY:-（空）}" "数字"
    fi
    if [ -n "$PHOTO_SPEED" ] && [ "$PHOTO_SPEED" != "-" ]; then
        ok "03c 拍照轮倍速" "$PHOTO_SPEED 倍速" "数字"
    else
        bad "03c 拍照轮倍速" "${PHOTO_SPEED:-（空）}" "数字"
    fi
    [ -n "$PHOTO_CITY" ] && info "03d 拍照轮政体/城名（软判据）" "$PHOTO_CITY" \
        || soft "03d 拍照轮政体/城名" "（空）"
fi

say ""
say "---- 断言 4：追问轮的「最近一次拍照对准」把坐标带出来了 ----"
info "桩聊天轮原文" "${WORLD_LINE:-（空）}"
if [ -n "$WORLD_LINE" ]; then
    WORLD_COORD="$(printf '%s' "$WORLD_LINE" | sed -nE 's/.* coord=([^ ]+).*/\1/p')"
    WORLD_DAY="$(printf '%s' "$WORLD_LINE" | sed -nE 's/.* day=([^ ]+).*/\1/p')"
else
    WORLD_COORD=""; WORLD_DAY=""
fi
if [ -n "$WORLD_COORD" ] && [ "$WORLD_COORD" != "-" ]; then
    ok "04a 追问轮坐标" "$WORLD_COORD" "非空"
else
    bad "04a 追问轮坐标" "${WORLD_COORD:-（空）}" "非空（照片不进历史，只能靠这一行带出）"
fi
eq "04b 追问轮坐标 == 拍照轮取景坐标" "${WORLD_COORD:-（空）}" "${PHOTO_COORD:-（空）}"

say ""
say "---- 断言 5：模型的回复里能读到天数与坐标（桩按系统提示词回显）----"
REPLY="$(sed -n 's/^reply=//p' "$SCENE_TXT" 2>/dev/null | tail -1)"
info "本轮回复（场景读数）" "${REPLY:-（空）}"
if [ -n "$REPLY" ]; then
    ok "05a 回复非空" "${#REPLY} 字" "> 0 字"
else
    bad "05a 回复非空" "（空）" "> 0 字"
fi
contains "05b 回复里有拍照小结" "$REPLY" "刚拍的是这一块"
if printf '%s' "$REPLY" | grep -qE '第 [0-9]+ 天'; then
    ok "05c 回复里有天数" "$(printf '%s' "$REPLY" | grep -oE '第 [0-9]+ 天' | head -1)" "第 N 天"
else
    bad "05c 回复里有天数" "$REPLY" "第 N 天"
fi
if printf '%s' "$REPLY" | grep -qE '坐标 -?[0-9]+,-?[0-9]+'; then
    ok "05d 回复里有坐标" "$(printf '%s' "$REPLY" | grep -oE '坐标 -?[0-9]+,-?[0-9]+(,-?[0-9]+)?' | head -1)" "坐标 x,z"
else
    bad "05d 回复里有坐标" "$REPLY" "坐标 x,z"
fi

say ""
say "---- 断言 6：场景自检与截图落盘（只量大小，不读像素）----"
SCENE="$(sed -n 's/^scene=//p' "$SCENE_TXT" 2>/dev/null | tail -1)"
eq "06a 场景自检" "${SCENE:-（缺）}" "ok"
FLAGS="$(sed -n 's/^flags=//p' "$SCENE_TXT" 2>/dev/null | tail -1)"
info "06b 场景 flags" "${FLAGS:-（空）}"
for name in 01-viewfinder 02-after-photo 03-after-ask; do
    f="$SHOT_DIR/$name.png"
    if [ -f "$f" ]; then
        num "06c 截图 $name.png 字节数" "$(wc -c <"$f" | tr -d ' ')" 1000
    else
        bad "06c 截图 $name.png" "缺失" "$f"
    fi
done

say ""
VERDICT_TXT="verdict=$VERDICT"
say "$VERDICT_TXT"
[ -n "${GITHUB_STEP_SUMMARY:-}" ] && cat "$RESULT" >>"$GITHUB_STEP_SUMMARY"
exit "$VERDICT"
