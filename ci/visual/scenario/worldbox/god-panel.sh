#!/usr/bin/env bash
# Item 200 云端场景：上帝面板（Item 249 起拆两档——显示设置栏对所有人开，上帝段收权限）。
#
# 判据不读像素，只读游戏状态与日志（UI 交互逻辑档）：
#   - 面板显隐读 `/worldbox godpanel` 的日志读数（来源=AUI / 无）与 god-hitbox 命中框日志；
#   - 「点下去真放出灾」读产品自己打的 `[worldbox] god panel disaster.fire → ok=true …`
#     那一行（GodActionService 每条动作都打一行，消息里带「点着 N 格」）。
#
# 为什么要专用服务端 + 第二台客户端（而不是用 reusable workflow 起的那台单人客户端）：
#   单机单人机的房主**永远**有 op（`IntegratedServer` 的 owner 判定），而且集成服上
#   `/op` / `/deop` 根本没注册（云端实测回「Unknown or incomplete command」）——
#   于是「没权限」这个状态在单人客户端上**造不出来**。专用服务端（runServerMp）上
#   `/op Alex` 是注册好的，控制台（权限 4）能把它摘掉，A 端（单人 Dev）只当路人留在标题屏。
#
# 谁在哪：
#   服务端 = runServerMp，控制台 HTTP 25601，目录 run-server/
#   客户端 = runClient2，用户名 Alex，HTTP 25600，目录 run-client2/（quickPlay 直连）
#   A 端   = reusable workflow 起的那台（Dev，25599），不用
#
# 坐标：/api/input/tap 吃 GUI 缩放坐标（脚手架 CursorControl 那套才是物理像素），
#       god-hitbox 日志的 cx=/cy= 就是 GUI 坐标，中心直接喂 tap。
#
# 语言：workflow 把 `lang` 输入当**第一个场景参数**传进来（同 eventlog-i18n.sh 的约定），
#   本场景把这个词当语言接住，并且**在起客户端 B 之前**写进 run-client2/options.txt 的 lang 行
#   —— MC 只在启动时读一次语言，所以「改 options.txt + 重启客户端」这件事在专用服场景里
#   等价于「改完再起」（客户端由本场景自己起，见下面起 B 那一段；不像 eventlog-i18n 那样
#   客户端已经被 workflow 起好了、必须杀一次再起）。默认 zh_cn：主人看图要中文。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

# 第一个场景参数 = 语言，只认 en_us / zh_cn（非法值直接报错退出，不做「猜一个默认」）。
LANG_CODE="${1:-zh_cn}"
case "$LANG_CODE" in
  en_us | zh_cn) ;;
  *)
    echo "【不支持的语言】$LANG_CODE（只认 en_us / zh_cn）" >&2
    exit 2
    ;;
esac

REPO="$(cd "$HERE/../../../.." && pwd)"
cd "$REPO"

# 期望译文：从**语言文件**里读（独立于产品日志的第二个来源），键 = worldbox.god.action.<能力 id>。
# 判据不能拿「名字里没有英文字母」当「本地化成功」：en_us 下 Fire / Raise 本来就全是字母，
# 那条规则会把英文跑判红、把「回落到 id」判绿（review #0）。这里直接比语言文件里的原文。
# 入参可以是页面 id 后缀（sculpt-raise）或协议 id（sculpt.raise）：都归一成枚举名小写（sculpt_raise）。
lang_name() { # <能力 id> → 当前语言的译文；读不到返回非零
  local norm key f
  norm=$(printf '%s' "$1" | tr '.-' '__')
  key="worldbox.god.action.$norm"
  f="$REPO/src/main/resources/assets/worldbox/lang/$LANG_CODE.json"
  [ -f "$f" ] || return 1
  sed -n "s/^ *\"$key\": *\"\(.*\)\",*$/\1/p" "$f" | head -1
}

SEED="${VB_WORLD_SEED:-20261206}"
A_PORT="${VB_PORT:-25599}"
B_PORT=25600
SRV_PORT=25601
OUT="${VB_SHOT_DIR:-docs/debug_shots/god-panel}"
ROOT="${VB_OUT_DIR:-build}"
RESULT="$ROOT/god-panel-readings.txt"
LOGDIR="$ROOT/god-panel-logs"
SRV_LOG="$LOGDIR/server.log"
B_LOG="$LOGDIR/client-b.log"
SERVER_LEVEL_LOG="$REPO/run-server/logs/latest.log"
STATS_PY="$HERE/../../png_stats.py"
CROP_PY="$HERE/../../crop_png.py"
GRADLE_EXTRA=(--console=plain --no-daemon -Dorg.gradle.jvmargs=-Xmx1024m)
mkdir -p "$OUT" "$ROOT" "$LOGDIR"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT" >/dev/null; }

# ───────────────────────────── 语言
# 客户端 B 的运行目录（build.gradle 的 gameDirectory 就是 run-client2）。
B_RUN_DIR="${VB_RUN_DIR_B:-run-client2}"

# 认语言：只接受 en_us / zh_cn，别的直接退出（同 eventlog-i18n.sh 的口径）。
parse_lang() { # <值> → 打印认下的语言，非法返回 2
  case "${1:-}" in
    en_us | zh_cn) printf '%s' "$1" ;;
    *)
      echo "【不支持的语言】${1:-（空）}（只认 en_us / zh_cn）" >&2
      return 2
      ;;
  esac
}

# 把 <目录>/options.txt 的 lang 行改成 $1（有就替换、没有就追加）。MC 只在启动时读一次语言。
set_options_lang() { # <lang> <运行目录>
  local lang="$1" dir="$2" opt="$2/options.txt"
  mkdir -p "$dir"
  [ -f "$opt" ] || cp "$HERE/options.txt" "$opt"
  if grep -q '^lang:' "$opt"; then
    sed -i -E "s/^lang:.*/lang:$lang/" "$opt"
  else
    printf 'lang:%s\n' "$lang" >>"$opt"
  fi
  note "  $dir/options.txt lang 行：$(grep '^lang:' "$opt")"
}

# 参数自检：同一段认语法的函数跑三遍（中文 / 英文 / 非法），读数落盘给门禁看。
lang_selftest() {
  local v out rc
  for v in en_us zh_cn xx_yy; do
    out=$(parse_lang "$v" 2>/dev/null); rc=$?
    if [ "$rc" -eq 0 ]; then
      note "  语言参数自检：$v → 接受（认成 $out）"
    else
      note "  语言参数自检：$v → 拒绝（退出码 $rc）"
    fi
  done
}

# ───────────────────────────── HTTP
h_get() { curl -sS --max-time "$VB_HTTP_TIMEOUT" "http://127.0.0.1:$1$2"; }
h_post() { curl -sS --max-time "$VB_HTTP_TIMEOUT" -H 'Content-Type: application/json' -X POST --data "$3" "http://127.0.0.1:$1$2"; }
# 客户端侧只读探针（/worldbox godpanel 是客户端命令，只能从客户端命令表走）
cli() { local r; r=$(h_post "$B_PORT" /api/clientcommand "{\"command\":\"$(vb_json_str "$1")\"}"); note "> [B] $1 => $r"; }
# 指令一律走专用服务端控制台（权限 4）
srv() { local r; r=$(h_post "$SRV_PORT" /api/call "{\"name\":\"mc.runCommand\",\"args\":{\"command\":\"$(vb_json_str "$1")\"}}"); note "> [S] $1 => $r"; }
# 同 srv，但**判成功**：mc.runCommand 成功回 {"ok":true,…}，失败是 ok:false / 空 / 错误体。
# 冻结这种「判据前提」必须用这条 —— 光打日志不看 ok，会把「/tick freeze 没生效」当成冻住了。
srv_ok() {
  local r
  r=$(h_post "$SRV_PORT" /api/call "{\"name\":\"mc.runCommand\",\"args\":{\"command\":\"$(vb_json_str "$1")\"}}")
  note "> [S] $1 => $r"
  case "$r" in *'"ok":true'*) return 0 ;; esac
  return 1
}

# ───────────────────────────── 日志
# 客户端 B 的 stdout 落在 B_LOG；AUI / 面板这些**客户端侧**日志在这里。
client_log() {
  if iconv -f UTF-8 -t UTF-8 "$B_LOG" >/dev/null 2>&1; then cat "$B_LOG"
  else iconv -f GBK -t UTF-8 "$B_LOG" 2>/dev/null || cat "$B_LOG"; fi
}
# 服务端日志：GodActionService / DisasterService 这些**服务端侧**日志，还有城市坐标行。
# （单人服上服务端与客户端日志是同一个文件，专用服上分开，所以这里显式分开读。）
server_log() {
  if iconv -f UTF-8 -t UTF-8 "$SERVER_LEVEL_LOG" >/dev/null 2>&1; then cat "$SERVER_LEVEL_LOG"
  else iconv -f GBK -t UTF-8 "$SERVER_LEVEL_LOG" 2>/dev/null || cat "$SERVER_LEVEL_LOG"; fi
}
# 两边合并：判据里一半读客户端（面板），一半读服务端（动作与放灾），不要漏一边
any_log() { server_log; echo; client_log; }
# 读某一份日志，按需定 GBK/UTF-8
log_of() { # file
  if iconv -f UTF-8 -t UTF-8 "$1" >/dev/null 2>&1; then cat "$1"
  else iconv -f GBK -t UTF-8 "$1" 2>/dev/null || cat "$1"; fi
}
wait_log() { # pattern timeout秒 [file]
  local src="${3:-$B_LOG}" i=0 limit=$(( ${2:-60} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    log_of "$src" | grep -aq "$1" && return 0
    sleep 0.5; i=$((i + 1))
  done
  return 1
}
# 等「两边任一份日志」出现某行（专用服上客户端与服务端日志分开放）
wait_any() { # pattern timeout秒
  local i=0 limit=$(( ${2:-60} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    any_log | grep -aq "$1" && return 0
    sleep 0.5; i=$((i + 1))
  done
  return 1
}

# ───────────────────────────── 面板读数与命中框
god_info() {
  cli '/worldbox godpanel' >/dev/null
  sleep 0.8
  GOD_LATEST=$(client_log | grep -a "上帝面板 来源=" | tail -1 | sed 's/^.*\[worldbox\] //')
  printf '%s\n' "$GOD_LATEST"
}
# 面板自报就绪才取数（n=9 slots=9 且 ids 非空）：不等就取，读到的是还没填的 0 格，后面全判红。
wait_panel_ready() { # <段名> [strict|lenient]，上限 60 秒；超时打最后一次读数，判据那边自然判红
  # strict（默认）：等面板自报 9 格快捷栏就绪（n=9 slots=9 ids 非空）。C/D 段用它，探针要读整套命中框。
  # lenient：只等面板真的在场且自报完整（来源=AUI + slots=9 + 分类非空）。A 段是刚起客户端的首次渲染，
  #   那一刻面板自报 `快捷栏格=n=0 slots=9 ids=-`——9 格的 id 列表要等面板被（重）挂载后才填，
  #   strict 会把一个正常状态判成「等就绪超时」，而判据根本不用这条读数（G509 读的是面板在场与几何）。
  local lbl="$1" mode="${2:-strict}" out i
  for i in $(seq 1 60); do
    out=$(god_info)
    if [ "$mode" = "lenient" ]; then
      # 三个字段**各自**判，别赌它们在一条读数里的先后顺序：面板先打「快捷栏格=n=0 slots=9 ids=-」
      # 再打分类，粘成一条正则的话，字段顺序一变（或中间多一截）就永远匹配不上，
      # 一个正常状态会被当成「等就绪超时」白等 60 秒。
      # 还要等排版落定：刚挂载那几帧根矩形是「整屏宽」的瞬态值（w=视口宽），
      # 门禁 G509e 读根矩形宽度 ≤ 200，放行瞬态帧就会把正常面板判成宽度没收住。
      local rtxt rw
      rtxt=$(printf '%s' "$out" | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
      rw=$(printf '%s' "$rtxt" | awk -F, '{print $3}')
      if printf '%s' "$out" | grep -q '来源=AUI' \
         && printf '%s' "$out" | grep -q 'slots=9' \
         && printf '%s' "$out" | grep -qE '分类=[A-Z]' \
         && awk -v w="${rw:-0}" 'BEGIN { exit !(w > 0 && w <= 200) }'; then
        note "  [$lbl] 面板在场（lenient）：$(printf '%s' "$out" | grep -oE '快捷栏格=[^ ]+ slots=[0-9]+ ids=[^ ]+' | head -1)"
        return 0
      fi
    else
      if printf '%s' "$out" | grep -qE '快捷栏格=n=9 slots=9 ids=[^ ]' \
         && ! printf '%s' "$out" | grep -qE 'ids=-$'; then
        note "  [$lbl] 面板就绪：$(printf '%s' "$out" | sed -n 's/.*快捷栏格=\([^ ]* [^ ]* [^ ]*\).*/\1/p')"
        return 0
      fi
    fi
    sleep 1
  done
  note "  【失败】[$lbl] 等面板自报 9 格就绪超时（mode=$mode，最后一次读数：${out:-空}）"
  return 1
}
# 点完分类 tab 只回 ok 不算数：产品那一下可能没落到 tab 上，面板分类会一直停在旧分类，
# 灾害格压根不渲染（RECT 探针当然读不到）。等面板自报的分类真的切过去，再往下取格。
wait_god_category() { # <目标分类> [秒上限]
  local want="$1" lim="${2:-12}" out i
  for i in $(seq 1 "$lim"); do
    out=$(god_info)
    if printf '%s' "$out" | grep -q "分类=${want}"; then
      note "  分类已切到 ${want}（第 ${i} 次轮询）"
      return 0
    fi
    sleep 1
  done
  note "  【失败】${lim} 秒后分类仍是 $(printf '%s' "$out" | grep -oE '分类=[^ ]+' | head -1 | cut -d= -f2)，没切到 ${want}"
  return 1
}
# RECT 探针里某类元素的屏幕矩形个数（真屏幕坐标；god-hitbox 那套是网页内部排版坐标，不能当屏幕点）
rect_count() { # <el 前缀>
  rect_lines \
    | grep -aoE "el=$1[^ ]*" | sort -u | wc -l | tr -d ' '
}
# 坐标一律取**屏幕**中心：分类 tab / 能力格 / 快捷栏格都读 RECT 探针里那一格的真实矩形。
god_hitbox() { # id -> "cx cy"（屏幕坐标）
  case "$1" in
    god-slot-*)
      # 快捷栏格不走算术切分：`快捷栏=(…)` 是原版固定的快捷栏带（GodPanelLayout.hotbar），
      # 面板为避开聊天 HUD 挪位置时，那条带子跟面板实际落点不是一回事，除以 9 会点偏或点空。
      # 这里读 RECT 探针里 `el=#god-slot-N` 的真实屏幕矩形：DOM id 与协议口同一个号、都从 0 起，
      # 第 N 格就是 god-slot-(N-1)，跟分类 tab / 能力格走同一条取坐标的路。
      local n r
      n=$(printf '%s' "$1" | sed 's/^god-slot-//')
      printf '%s' "$n" | grep -qE '^[0-9]+$' || return 1
      r=$(rect_of "#god-slot-$((n - 1))") || return 1
      set -- $r
      awk -v x="$1" -v y="$2" -v w="$3" -v h="$4" \
        'BEGIN { printf "%d %d\n", int(x + w/2 + 0.5), int(y + h/2 + 0.5) }'
      ;;
    god-layer-*|god-toggle-*)
      # Item 249：显示设置栏按钮（图层三选一 / 名牌 / HUD 开关）也是面板里的普通元素，
      # 探针白名单已把它们的 id 放进去，这里直接读真实屏幕矩形喂 tap。
      local r
      r=$(rect_of "#$1") || return 1
      set -- $r
      awk -v x="$1" -v y="$2" -v w="$3" -v h="$4" \
        'BEGIN { printf "%d %d\n", int(x + w/2 + 0.5), int(y + h/2 + 0.5) }'
      ;;
    god-cell-*|god-cat-*|god-slot-*)
      local pre r
      case "$1" in
        god-cat-*) pre="wb-god-cat:$1" ;;
        cat-*) pre="wb-god-cat:$1" ;;
        *) pre="wb-god-cell:$1" ;;
      esac
      r=$(rect_of "$pre") || return 1
      set -- $r
      awk -v x="$1" -v y="$2" -v w="$3" -v h="$4" \
        'BEGIN { printf "%d %d\n", int(x + w/2 + 0.5), int(y + h/2 + 0.5) }'
      ;;
    god-brush-*|god-settings-toggle|god-collapse|god-pin|god-btn-*)
      # Item 684：元素按钮 / 设置开关都是 wb-god-btn，探针里 el=wb-god-btn:<id>，跟能力格同一套路。
      local r
      r=$(rect_of "wb-god-btn:$1") || return 1
      set -- $r
      awk -v x="$1" -v y="$2" -v w="$3" -v h="$4" \
        'BEGIN { printf "%d %d\n", int(x + w/2 + 0.5), int(y + h/2 + 0.5) }'
      ;;
    *) return 1 ;;
  esac
}
tap_at() { # x y label
  local resp
  if [ -z "${1:-}" ] || [ -z "${2:-}" ]; then
    note "  【失败】tap $3 没有坐标（面板自报矩形 / RECT 探针里读不到）"; return 1
  fi
  # 上一跑（run 49425288435）的假绿：读不到坐标时 god_hitbox 的 `read -r` 把空串落成 0 0，
  # tap 于是点到屏幕左上角还回 ok=true，判据却以为「面板被点了」。罕有元素真在 (0,0)，
  # 一律当「没有坐标」直接失败，让判据红在真原因上。
  case "${1}:${2}" in
    0:0) note "  【失败】tap $3 读到的是 (0,0)，当没有坐标处理（不复用上一段的旧矩形）"; return 1 ;;
  esac
  resp=$(h_post "$B_PORT" /api/input/tap "{\"x\":$1,\"y\":$2}")
  case "$resp" in
    *'"ok":false'*)
      note "  【重试】tap $3 回执不是 ok=true（$resp）：解冻 tick 后重试一次"
      srv '/tick unfreeze' >/dev/null 2>&1
      sleep 1
      resp=$(h_post "$B_PORT" /api/input/tap "{\"x\":$1,\"y\":$2}")
      ;;
  esac
  note "  [B] tap $3 @($1,$2) 返回=$resp"
  # 两次都没回 ok=true 就是点空了：note 永远返回 0，别让它把失败洗成成功。
  case "$resp" in
    *'"ok":true'*) return 0 ;;
    *) note "  【失败】tap $3 @($1,$2) 两次都没回 ok=true，按点击失败算"; return 1 ;;
  esac
}
# AUI 自绘界面点的正路是进程内 DOM.click（docs/reports/photo-pin.md）：
# /api/input/tap 走的是真光标那条道，云端注入的坐标到不了 AUI 的监听器上（回 ok 但状态不变）。
AUI_DOM_PY="$REPO/ci/visual/aui_dom.py"
aui_click() { # selector label
  local out rc cand cands id n dom last_out
  if [ ! -f "$AUI_DOM_PY" ]; then
    note "  【失败】DOM.click $1（$2）：找不到 $AUI_DOM_PY"; return 1
  fi
  # 同一个元素允许几种写法：AUI 的 DOM.query 对 #id / [id=] / .class:nth-of-type 支持不一定一致，
  # 一种写法找不到就换下一种，别把选择器写法问题判成「产品没反应」。
  id=$(printf '%s' "$1" | cut -c2-)
  case "$id" in
    god-slot-[0-9]*)
      # 槽号从 1 起、DOM id 从 0 起（god-slot-N 指第 N 格，页面上是 god-slot-(N-1)）。
      # 选择器里的 .wb-god-slot:nth-of-type 也是 1 起，所以两个都要减一；不减就永远点到第 10 格。
      n=$(printf '%s' "$id" | sed 's/^god-slot-//')
      printf '%s' "$n" | grep -qE '^[0-9]+$' || { note "  【失败】DOM.click $1：槽号解析不出来"; return 1; }
      dom=$((n - 1))
      cands="#god-slot-$dom [id='god-slot-$dom'] .wb-god-slot:nth-of-type($n)"
      ;;
    *)
      cands="$1 [id='$id']"
      ;;
  esac
  last_out=""
  for cand in $cands; do
    out=$(python3 "$AUI_DOM_PY" click "$cand" 2>&1); rc=$?
    if [ "$rc" -eq 0 ]; then
      note "  [DOM] click $cand（$2）→ $(printf '%s' "$out" | tail -1)"
      return 0
    fi
    last_out="$out"
  done
  note "  【失败】DOM.click $1（$2）没点成（rc=$rc，试过：$cands）：$(printf '%s' "$last_out" | tail -2 | tr '\n' ' ')"
  note "  【失败】DOM.click 当时活着的文档：$(python3 "$AUI_DOM_PY" targets 2>&1 | tr '\n' ' ' | cut -c1-200)"
  return 1
}
# 冻天气 + 冻世界时间 + 冻 tick：云和水都吃 tick，不冻住两帧永远不一样。
freeze_world() { # 成功返回 0；每一条都确认回包 ok，别把「指令没生效」当成冻住了
  local ok=1
  srv_ok '/worldbox speed 0' || { note '  【失败】冻结：/worldbox speed 0 没回 ok'; ok=0; }
  srv_ok '/gamerule doDaylightCycle false' || { note '  【失败】冻结：doDaylightCycle 没设成'; ok=0; }
  srv_ok '/gamerule doWeatherCycle false' || { note '  【失败】冻结：doWeatherCycle 没设成'; ok=0; }
  srv_ok '/weather clear' || { note '  【失败】冻结：/weather clear 没生效'; ok=0; }
  srv_ok '/time set 6000' || { note '  【失败】冻结：/time set 6000 没生效'; ok=0; }
  srv_ok '/tick freeze' || { note '  【失败】冻结：/tick freeze 没回 ok（这一条没生效，两帧不可能一样）'; ok=0; }
  sleep 2
  if [ "$ok" -eq 1 ]; then
    C_FREEZE_TXT="天气=clear(doWeatherCycle=false) 时间=6000(doDaylightCycle=false) tick=frozen"
    note "  冻结世界：${C_FREEZE_TXT}"
    return 0
  fi
  # 没确认冻上就别写 tick=frozen：判据会拿这串当「前提达成」的证据
  C_FREEZE_TXT=""
  note "  【失败】世界冻结没确认（上面几条里有没回 ok 的），这一段不许判过"
  return 1
}
thaw_world() { # 解冻并**确认**真解冻：/tick unfreeze 回 ok=true 才算，没回就重试三次
  local i=0
  while [ "$i" -lt 3 ]; do
    if srv_ok '/tick unfreeze'; then
      sleep 1
      note "  解冻世界：tick=unfrozen"
      return 0
    fi
    i=$((i + 1))
    sleep 1
  done
  # 解冻没确认 = 世界可能还冻着：后面那些「重进后要 tick 才发生」的检查全部不成立。
  # 记 THAW_BAD，C1/C2/C3 的判过条件都带上它，别让「世界冻着」冒充产品结论。
  THAW_BAD=1
  note "  【失败】解冻世界没确认（/tick unfreeze 三次都没回 ok）：世界可能还冻着"
  return 1
}
dbg_rect_dump() { # tag mark
  local tot hit
  tot=$(client_log | tail -n +$(( ${2:-0} + 1 )) | grep -ac 'RECT doc=' || true)
  hit=$(client_log | tail -n +$(( ${2:-0} + 1 )) | grep -a 'RECT doc=' | grep -ac 'el=wb-god' || true)
  note "  【DBG-RECT-DISASTER】$1 原始 RECT doc= 共 ${tot:-0} 条，其中 el=wb-god ${hit:-0} 条"
  if [ "${hit:-0}" -gt 0 ] 2>/dev/null; then
    client_log | tail -n +$(( ${2:-0} + 1 )) | grep -a 'RECT doc=' | grep -a 'el=wb-god' | head -20 | while IFS= read -r dl; do
      note "  【DBG-RECT-DISASTER】$1 $(printf '%s' "$dl" | sed 's/^.*\[worldbox\] RECT/RECT/')"
    done
  else
    client_log | tail -n +$(( ${2:-0} + 1 )) | grep -a 'RECT doc=' | head -20 | while IFS= read -r dl; do
      note "  【DBG-RECT-DISASTER】$1 原样 $(printf '%s' "$dl" | sed 's/^.*\[worldbox\] RECT/RECT/')"
    done
  fi
  note "  【DBG-RECT-DISASTER】$1 快捷栏格原文=$(god_info | grep -oE '快捷栏格=[^ ]+ slots=[0-9]+ ids=[^ ]*' | head -1)"
}
# Item 299：选中即进入瞄准态，点能力格不再立刻执行，要再在世界里左键落点。
# 旧断言一个字不放宽：点完能力格后补一次「瞄准 → 左键落点」，收据照旧拿到。
aim_land_if_armed() { # <id> <mark 之前的日志行数>（必须在 tap_at 之后调：arm 是那一下点出来的）
  local line i st state gw gh wx wy resp landed ty
  for i in $(seq 1 20); do
    # 「瞄准 进入 能力=」是首次进瞄准，「重复选中，重进瞄准」是点已选中的同一格重进——都算武装证据
    line=$(client_log | tail -n +$(( $2 + 1 )) | grep -aE '瞄准 进入|重复选中，重进瞄准' | tail -1)
    [ -n "${line:-}" ] && break
    sleep 0.05
  done
  [ -z "${line:-}" ] && return 0
  note "  [B] 选中即瞄准：$(printf '%s' "$line" | sed 's/^.*\[worldbox\] //')"
  # 选中只是进了瞄准态，还要在世界里左键落点才执行（Item 299）。落点取光标射线，所以这一点既要
  # 避开贴底的上帝面板，又得让射线真打到地面：俯瞰段是正交，屏幕上哪一点都打得到地，取上 1/6；
  # 近景段是透视，屏幕上方看出去可能打到天上（ScreenRay.pick 返回 null → 未发），改取屏幕正中。
  st=$(client_log | grep -a '操控 视角段=' | tail -1)
  case "$st" in
    *NEAR*) ty="center" ;;
    *) ty="top" ;;
  esac
  state=$(h_get "$B_PORT" /api/screen/state 2>/dev/null | grep -oE '"(width|height)":[0-9]+' | tr '\n' ' ')
  gw=$(printf '%s' "$state" | sed -n 's/.*"width":\([0-9]*\).*/\1/p')
  gh=$(printf '%s' "$state" | sed -n 's/.*"height":\([0-9]*\).*/\1/p')
  gw=${gw:-427}
  gh=${gh:-240}
  if [ "$ty" = "center" ]; then
    wx=$(( gw / 2 )); wy=$(( gh / 2 ))
  else
    # 俯瞰段的完整面板贴左/居中，落点改取右上角空地，避免点进面板或盖住世界中心
    wx=$(( gw - 24 )); wy=$(( gh / 6 ))
  fi
  resp=$(h_post "$B_PORT" /api/input/tap "{\"x\":$wx,\"y\":$wy}")
  landed=""
  for i in $(seq 1 30); do
    landed=$(client_log | tail -n +$(( $2 + 1 )) | grep -a '瞄准 落点=.*已发' | tail -1)
    [ -n "${landed:-}" ] && break
    sleep 0.1
  done
  # 破坏类（Item 261）：落点后只挂确认条、不发包，要点「确认」才执行。确认键版面在日志里
  # （确认rect=(x,y,w,h)），点它的中心即可；点完 send() 仍打同一行「瞄准 落点=… 已发」。
  local confirm okrect ocx ocy
  if [ -z "${landed:-}" ]; then
    confirm=$(client_log | tail -n +$(( $2 + 1 )) | grep -a '确认 待确认' | tail -1)
    if [ -n "${confirm:-}" ]; then
      okrect=$(printf '%s' "$confirm" | grep -oE '确认rect=\([0-9.,]+\)' | head -1 | tr -dc '0-9.,')
      if [ -n "$okrect" ]; then
        ocx=$(printf '%s' "$okrect" | awk -F, '{print $1 + $3/2}')
        ocy=$(printf '%s' "$okrect" | awk -F, '{print $2 + $4/2}')
        note "  [B] 确认条待确认：$(printf '%s' "$confirm" | sed 's/^.*\[worldbox\] //') → 点确认 ($ocx,$ocy)"
        h_post "$B_PORT" /api/input/tap "{\"x\":$ocx,\"y\":$ocy}" >/dev/null
        for i in $(seq 1 30); do
          landed=$(client_log | tail -n +$(( $2 + 1 )) | grep -a '瞄准 落点=.*已发' | tail -1)
          [ -n "${landed:-}" ] && break
          sleep 0.1
        done
      fi
    fi
  fi
  if [ -n "${landed:-}" ]; then
    note "  [B] 左键落点：$(printf '%s' "$landed" | sed 's/^.*\[worldbox\] //')"
  else
    note "  【失败】瞄准态左键未发出（点 ($wx,$wy) 档=$ty 回包=$resp 视角=$st）"
  fi
  return 0
}
tap_elem() { # id label [noaim]
  local cx cy
  # 云端 AUI 调试服只挂 devtools/toast.html 一个 active 文档，god 面板文档不在 Target.list 里，
  # DOM.click 在云端永远 rc=2。上帝面板本来就留了坐标口（PlacementInjectHook → GodPanel.tap），
  # 所以先读命中框坐标打 /api/input/tap，读不到才退回 DOM。
  # `read` 对空输入会把变量落成空串、但**返回非零**；这里显式再判一次非空，
  # 别让 read 的返回码被当成「读到了」（旧写法就是这么点到 (0,0) 的）。
  local box
  local aim_mark
  box=$(god_hitbox "$1")
  aim_mark=$(client_log | wc -l)
  # 注意：read 不能放进 ( ) 子 shell —— 子 shell 里赋的值回不到父 shell，
  # cx/cy 恒为空，这段就永远退到 DOM.click（云端恒失败）。
  if [ -n "${box:-}" ] && read -r cx cy <<<"$box" && [ -n "${cx:-}" ] && [ -n "${cy:-}" ]; then
    tap_at "$cx" "$cy" "$2" || return 1
    # noaim：点了只选中不立刻落点（背包面板挡着世界时，要等关掉背包后再点世界）
    [ "${3:-}" = "noaim" ] || aim_land_if_armed "$1" "$aim_mark" || true
    return 0
  fi
  case "$1" in
    god-cell-*|god-cat-*|god-slot-*) aui_click "#$1" "$2" && return 0 ;;
  esac
  note "  [诊断] 命中框读不到 $1：快照=${RECT_SNAP:-（未设）} 文件=$([ -f "${RECT_SNAP:-/nonexistent}" ] && echo 在 || echo 缺) 行数=$(rect_lines | grep -c . || true) 含该 id 的行=$(rect_lines | grep -acF "el=$1 " || true) 面板自报=$([ -n "${GOD_LATEST:-}" ] && echo 有 || echo 空)"
  note "  【失败】日志里读不到 $1 的命中框（$2）"; return 1
}
gui_scale() {
  h_get "$B_PORT" /api/screen/state 2>/dev/null | grep -oE '"scale":[0-9.]+' | head -1 | cut -d: -f2
}
# 裁切放大一块：GUI 矩形 → 设备像素 → 特写 PNG（纯标准库，不引 PIL）
crop_closeup() { # tag png gui_x gui_y gui_w gui_h
  local tag="$1" png="$2" scale="${3:-2}"
  local x="$4" y="$5" w="$6" h="$7"
  if [ ! -f "$png" ]; then
    note "  【失败】$tag 原图缺（$png）"; return 1
  fi
  [ -f "$CROP_PY" ] || { note "  【跳过】$tag 特写：找不到裁切脚本 $CROP_PY"; return 0; }
  local out="$OUT/closeup-$tag.png"
  local dx dy dw dh
  read -r dx dy dw dh <<<"$(awk -v x="$x" -v y="$y" -v w="$w" -v h="$h" -v s="$scale" \
    'BEGIN { printf "%d %d %d %d", x*s, y*s, w*s, h*s }')"
  note "  $tag 特写：GUI ($x,$y,$w,$h) × guiScale=$scale → 设备 ($dx,$dy,$dw,$dh) ×3"
  if python3 "$CROP_PY" --in "$png" --out "$out" --rect "$dx,$dy,$dw,$dh" --scale 3 >>"$RESULT" 2>&1; then
    note "  $tag 特写 -> $out"
  else
    note "  【失败】$tag 特写裁切失败"
  fi
}
shot() { # 名字；成功返回 0（真 PNG 且能解出统计），失败返回 1（不把 HTTP 错误体当图）
  local png="$OUT/$1.png" nb
  if ! curl -sS --max-time 120 -o "$png" "http://127.0.0.1:$B_PORT/api/screen/shot" || [ ! -s "$png" ]; then
    note "  【失败】拍图 $1（B 端接口没应答）"
    return 1
  fi
  nb=$(python3 "$STATS_PY" "$png" 2>/dev/null | sed -n 's/.*nonblack=\([0-9.]*\).*/\1/p')
  # 解不出统计 = 不是一张完整 PNG（HTTP 错误体也可能非空、大小 > 0）。这种不能当图交给后面做差分。
  if [ -z "${nb:-}" ]; then
    note "  【失败】拍图 $1：PNG 解不开（HTTP 错误体？文件 $(wc -c <"$png")B）"
    return 1
  fi
  note "  拍图 $1 → $png ($(wc -c <"$png")B, nonblack=$nb)"
  return 0
}

shot_settled() { # 名字；连拍两张，两帧差 <=0.01 才算画面落定，落定那张存成 <名字>.png
  # 世界冻住只冻服务端 tick，挡不住客户端自己这一路（远景网格重建 / 网格上传 / 视角渐变）。
  # 重进后的第一帧就是在网格收尾途中拍的：海面块少约 9600 像素、陆地整片对不上，
  # 逐像素差 30%，看着像「覆盖色没抄回来」，其实只是还没画完。判据只认落定帧。
  local i=0 d
  shot "$1-try0" >/dev/null || return 1
  while [ "$i" -lt 20 ]; do
    sleep 1
    shot "$1-try1" >/dev/null || return 1
    if d=$(diff_mean "$OUT/$1-try0.png" "$OUT/$1-try1.png" 2>/dev/null) && \
       awk -v x="$d" 'BEGIN{exit !(x+0 <= 0.01)}'; then
      mv -f "$OUT/$1-try1.png" "$OUT/$1.png"
      rm -f "$OUT/$1-try0.png"
      note "  落定 $1（连拍差 $d，第 $((i + 1)) 轮）"
      return 0
    fi
    mv -f "$OUT/$1-try1.png" "$OUT/$1-try0.png"
    i=$((i + 1))
  done
  # 20 轮都稳不下来 = 这段画面本来就不可比（网格一直在重建 / 视角一直在动），别拿这种帧判过。
  note "  【失败】$1 连拍 20 轮都没落定（最后一轮差 ${d:-测不出}），画面不可比"
  rm -f "$OUT/$1-try0.png" "$OUT/$1-try1.png"
  return 1
}

# ───────────────────────────── RECT 探针（读 yumoai 聊天 HUD 面板的真矩形）
# `/worldbox ui rects` 一次打一整套 RECT 行：本仓 6 页 + yumoai 的聊天 HUD（只在探针白名单里，
# 不改它的样式）。判据要的是 `el=#ya-hud-panel` 那一行 —— 面板落位「不压 LLM 面板」靠它算。
RECT_MARK=0
# RECT 探针是「一次命令打一整套」的快照，只对**当时那一刻**的 DOM 成立。
# 上一跑的坑：C 段切回俯瞰段后没重新探，rect_of 读到的是 A 段那套旧行 —— 灾害格直接读不到，
# 而 tab 那一下点到的是旧坐标（回执 ok 但状态没变，假绿）。所以每次要坐标前都重新探。
RECT_SNAP=""
# RECT 探针每跑一次就把这一批 RECT 行**落到快照文件**里，后面所有读坐标的地方（rect_of / 各段取格列表）
# 一律读这份快照，不再拿「日志行号差」去 cut 日志：差一行的算术/并发写日志都会让某一段静默读空，
# 读空又会被 tap 当成「没有坐标」，最后红成「产品没反应」，把探针的错算到产品头上。
probe_rects() {
  local i found=0
  RECT_MARK=$(client_log | wc -l)
  RECT_SNAP="${OUT}/rect-snap.txt"
  mkdir -p "$(dirname "$RECT_SNAP")" 2>/dev/null
  : > "$RECT_SNAP"
  cli '/worldbox ui rects' >/dev/null
  for i in $(seq 1 15); do
    sleep 1
    if client_log | tail -n +$((RECT_MARK + 1)) | grep -a 'RECT-END' >/dev/null; then
      found=1
      break
    fi
  done
  if [ "$found" -ne 1 ]; then
    note "  【失败】RECT 探针 15 秒内没等到 RECT-END（这一段坐标读不到，不许复用上一段的旧行）"
    : > "$RECT_SNAP"
    RECT_MARK=$(client_log | wc -l)
    return 1
  fi
  client_log | tail -n +$((RECT_MARK + 1)) | grep -a 'RECT doc=' > "$RECT_SNAP"
  note "  RECT 探针：快照 $(wc -l < "$RECT_SNAP" | tr -d ' ') 行（起始行 $RECT_MARK，RECT-END=$found）"
  return 0
}
# 当前这批 RECT 行（快照）；没探过就返回空
rect_lines() { [ -s "${RECT_SNAP:-}" ] && cat "$RECT_SNAP" || true; }
# 命中框计数口径（与 D 段一致，见 G516c）：探针会给 CSS 隐藏（wb-hidden）的子元素也发矩形，
# 那些 w=0 / h=0，不能算命中框。count_rects_nz 返回零面积过滤后的条数，count_rects_pre 返回过滤前的条数
# （判据里两个都写出来，免得「隐藏了」和「根本没排」看起来一样）。
count_rects_nz() { # <grep 正则>
  printf '%s\n' "$(rect_lines)" | grep -aE "$1" | grep -avE 'w=0(\.[0-9]+)? |h=0(\.[0-9]+)? ' | wc -l | tr -d ' '
}
count_rects_pre() { # <grep 正则>
  printf '%s\n' "$(rect_lines)" | grep -acE "$1" || true
}
# 取一块元素的矩形（GUI 坐标）→ "x y w h"，取不到返回非零
rect_of() { # <el 标签（含 #）>
  local line x y w h
  line=$(rect_lines | grep -aF "el=$1 " | tail -1)
  [ -z "$line" ] && return 1
  x=$(printf '%s' "$line" | grep -oE ' x=[0-9.-]+' | head -1 | cut -d= -f2)
  y=$(printf '%s' "$line" | grep -oE ' y=[0-9.-]+' | head -1 | cut -d= -f2)
  w=$(printf '%s' "$line" | grep -oE ' w=[0-9.-]+' | head -1 | cut -d= -f2)
  h=$(printf '%s' "$line" | grep -oE ' h=[0-9.-]+' | head -1 | cut -d= -f2)
  [ -z "$x" ] && return 1
  printf '%s %s %s %s\n' "$x" "$y" "$w" "$h"
}
# 两块矩形是否相交（严格几何，不含缝）；交了就顺带把交集打印出来
rect_intersect() { # x1 y1 w1 h1 x2 y2 w2 h2
  awk -v ax="$1" -v ay="$2" -v aw="$3" -v ah="$4" -v bx="$5" -v by="$6" -v bw="$7" -v bh="$8" 'BEGIN {
    x = (ax > bx) ? ax : bx; y = (ay > by) ? ay : by;
    r = ((ax + aw) < (bx + bw)) ? (ax + aw) : (bx + bw);
    b = ((ay + ah) < (by + bh)) ? (ay + ah) : (by + bh);
    if (r - x > 0 && b - y > 0) printf "相交=1 交集=(%.1f,%.1f,%.1f,%.1f)\n", x, y, r - x, b - y;
    else printf "相交=0 交集=空\n";
  }'
}

# ───────────────────────────── 起进程 / 收尾
BEFORE="$REPO/build/java-before.txt"
kill_new_java() {
  for pid in $(pgrep -x java || true); do
    grep -qx "$pid" "$BEFORE" 2>/dev/null && continue
    kill -KILL "$pid" 2>/dev/null || true
  done
}
cleanup() {
  kill_new_java
  echo "[god-panel] 收尾：本场景起的 JVM 已清"
}
trap cleanup EXIT

# ───────────────────────────── 主流程
#
# ───────────────────────────── 工具层 jar 分发（HTTP 通道的前提）
# 专用服务端（runServerMp → run-server/）与第二台客户端（runClient2 → run-client2/）用的是各自独立的
# gameDirectory，而 reusable workflow 只把 aiscaffold jar 铺进 $VB_RUN_DIR/mods（= run/mods）。
# 那两个目录的 mods 里没有 jar ⇒ 25601 / 25600 的 HTTP 接口不会起来，/api/health 恒空，
# 后面所有 `> [S]` / `> [B]` 调用全空（上一跑就是这么产出 72 条空读数的）。
# 所以起进程之前必须自己把 jar 复制过去 —— 照 prep-two-player.sh 的写法，带「源目录没有 jar 就 exit 1」的硬检查。
# $RUN_DIR 就是 workflow 当 A 端目录用的那份：只读，不覆盖、不删除。
RUN_DIR="${VB_RUN_DIR:-run}"
SERVER_RUN_DIR="run-server"
distribute_scaffold_jars() {
  mkdir -p "$RUN_DIR/mods" "$SERVER_RUN_DIR/mods" "$B_RUN_DIR/mods"
  local j n=0
  for j in "$RUN_DIR"/mods/*.jar; do
    [ -e "$j" ] || {
      echo "god-panel: $RUN_DIR/mods 里没有 jar，工具层没拷进来（reusable workflow 没铺 aiscaffold jar？）" >&2
      exit 1
    }
    cp -f "$j" "$SERVER_RUN_DIR/mods/" || {
      echo "god-panel: 复制 $j 到 $SERVER_RUN_DIR/mods/ 失败" >&2
      exit 1
    }
    cp -f "$j" "$B_RUN_DIR/mods/" || {
      echo "god-panel: 复制 $j 到 $B_RUN_DIR/mods/ 失败" >&2
      exit 1
    }
    n=$((n + 1))
  done
  note "  分发 $RUN_DIR/mods 的 $n 个 jar → $SERVER_RUN_DIR/mods/ 与 $B_RUN_DIR/mods/"
  echo "== $SERVER_RUN_DIR/mods/ 与 $B_RUN_DIR/mods/ 清单 ==" | tee -a "$RESULT"
  ls -l "$SERVER_RUN_DIR/mods/" "$B_RUN_DIR/mods/" | tee -a "$RESULT"
  # 自检：两个目录都必须至少有一个 jar。将来 workflow 改了铺 jar 的方式，这里立刻失败并指名道姓。
  local s b
  s=$(ls "$SERVER_RUN_DIR"/mods/*.jar 2>/dev/null | wc -l | tr -d ' ')
  b=$(ls "$B_RUN_DIR"/mods/*.jar 2>/dev/null | wc -l | tr -d ' ')
  note "  自检：$SERVER_RUN_DIR/mods 里 jar=$s 个，$B_RUN_DIR/mods 里 jar=$b 个"
  if [ "$s" -lt 1 ] || [ "$b" -lt 1 ]; then
    {
      echo "god-panel: 自检失败 —— 两个目录里有目录没有 jar（$SERVER_RUN_DIR/mods=$s 个，$B_RUN_DIR/mods=$b 个）"
      echo "---- $RUN_DIR/mods/ 清单（分发的源头）----"
      ls -l "$RUN_DIR/mods/" 2>&1
      echo "---- $SERVER_RUN_DIR/mods/ 清单 ----"
      ls -l "$SERVER_RUN_DIR/mods/" 2>&1
      echo "---- $B_RUN_DIR/mods/ 清单 ----"
      ls -l "$B_RUN_DIR/mods/" 2>&1
    } | tee -a "$RESULT" >&2
    exit 1
  fi
}
distribute_scaffold_jars

# 服务端配置文件：run-server/ 是新建目录，MDG 不会替它铺 server.properties / eula.txt。
# 缺了就用默认值起（level-type=normal、view-distance / simulation-distance=10、allow-flight=false），
# 跑起来之前那一轮 server.log 里就有 java.nio.file.NoSuchFileException: server.properties。
# 照 prep-two-player.sh 铺平世界模板；已存在就不动，重跑不覆盖。
# 实测（run 49105387017）：铺上之后 Done 从 10.062s 降到 1.994s，但「进沙盘卡 60 秒」没变，
# 看门狗照样强杀，栈仍停在 SetupService.gridOf → SandboxHeightmapSender.decorate。两边是两回事。
[ -f "$SERVER_RUN_DIR/eula.txt" ] || cp "$HERE/two-player/eula.txt" "$SERVER_RUN_DIR/eula.txt"
[ -f "$SERVER_RUN_DIR/server.properties" ] || cp "$HERE/two-player/server.properties" "$SERVER_RUN_DIR/server.properties"
echo "== $SERVER_RUN_DIR 配置文件清单 ==" | tee -a "$RESULT"
ls -l "$SERVER_RUN_DIR/eula.txt" "$SERVER_RUN_DIR/server.properties" | tee -a "$RESULT"

echo "== 起专用服务端（runServerMp） =="
: >"$SRV_LOG"
nohup ./gradlew runServerMp "${GRADLE_EXTRA[@]}" --project-cache-dir=build/.gpc-server >>"$SRV_LOG" 2>&1 &
SRV_GRADLE=$!
note "  服务端 gradle 包装 pid=$SRV_GRADLE"
SRV_OK=0
for i in $(seq 1 90); do h_get "$SRV_PORT" /api/health | grep -q '"world":true' && SRV_OK=1 && break; sleep 2; done
note "  服务端 /api/health：$(h_get "$SRV_PORT" /api/health | head -c 200)"
if [ "$SRV_OK" -ne 1 ]; then
  {
    echo "god-panel: 【失败】$SRV_PORT 的 /api/health 在 90×2 秒内没等到 \"world\":true，服务端 HTTP 通道没起来（不做空读数、不继续往下跑）。"
    # 诊断（只加观测，不放宽判据）：主线程疑似卡在「世界初始化完成 → 正式就绪」之间。
    # 对服务端 JVM 发 kill -3，让 JVM 把全线程栈打到 stdout（已重定向进 $SRV_LOG）。
    # gradle 启动器（$SRV_GRADLE）与被 fork 的 server JVM 都打，避免只拿到启动器。
    echo "---- kill -3 线程 dump（服务端 JVM）----"
    for p in "$SRV_GRADLE" $(pgrep -f 'run-server|neoforge|devlaunch' 2>/dev/null); do
      [ -n "$p" ] && { kill -3 "$p" 2>/dev/null || true; echo "  kill -3 -> $p"; }
    done
    sleep 5
    echo "---- $SRV_LOG 尾部（最后 400 行，含线程 dump）----"
    tail -n 400 "$SRV_LOG" 2>/dev/null
    echo "---- $SERVER_RUN_DIR/mods/ 清单 ----"
    ls -l "$SERVER_RUN_DIR/mods/" 2>&1
    echo "---- 下一步 ----"
    echo "  先看上面的分发清单：$SERVER_RUN_DIR/mods 里没有 jar 就先补分发；jar 在但日志里有异常就按日志查。"
  } | tee -a "$RESULT" >&2
  exit 1
fi

echo "== 起客户端 B（runClient2，quickPlay 直连） =="
# 语言在写盘之后才生效：先把 options.txt 的 lang 行改掉，再让 gradle 起客户端（见文件头注释）。
note "  （语言参数 $LANG_CODE：先写 run-client2/options.txt，再起客户端 B）"
set_options_lang "$LANG_CODE" "$B_RUN_DIR"
lang_selftest
: >"$B_LOG"
nohup ./gradlew runClient2 "${GRADLE_EXTRA[@]}" --project-cache-dir=build/.gpc-client2 >>"$B_LOG" 2>&1 &
B_GRADLE=$!
note "  客户端 B gradle 包装 pid=$B_GRADLE"
B_OK=0
for i in $(seq 1 120); do h_get "$B_PORT" /api/health | grep -q '"client":true' && B_OK=1 && break; sleep 2; done
note "  B 端 /api/health：$(h_get "$B_PORT" /api/health | head -c 200)"
if [ "$B_OK" -ne 1 ]; then
  {
    echo "god-panel: 【失败】$B_PORT 的 /api/health 在 120×2 秒内没等到 \"client\":true，客户端 B 的 HTTP 通道没起来（不做空读数、不继续往下跑）。"
    echo "---- $B_LOG 尾部（最后 120 行）----"
    tail -n 120 "$B_LOG" 2>/dev/null
    echo "---- $B_RUN_DIR/mods/ 清单 ----"
    ls -l "$B_RUN_DIR/mods/" 2>&1
    echo "---- 下一步 ----"
    echo "  先看上面的分发清单：$B_RUN_DIR/mods 里没有 jar 就先补分发；jar 在但日志里有异常就按日志查。"
  } | tee -a "$RESULT" >&2
  exit 1
fi
if ! wait_log 'joined the game' 240 "$SERVER_LEVEL_LOG"; then
  note "  【警告】240 秒内没等到「Alex joined the game」，后面的画面/坐标可能不对"
fi
note "  B 端 Setting user：$(client_log | grep -a 'Setting user:' | tail -1)"

echo "== 进沙盘、造城、冻时间 =="
srv '/gamerule fallDamage false'
srv '/execute as @a at @s run worldbox enter'
sleep 12   # 相机过渡，不能省
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox setup go'
sleep 8
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

# 找一座城的位置：专门服的服务端日志里会有 `sim city: #N … @x,z`
echo "== 找一座城的位置 =="
srv '/worldbox sim city list' >/dev/null
sleep 2
CITY_LINE=$(server_log | grep -a "sim city: #" | tail -1)
note "  城行：$CITY_LINE"
CITY_X=$(echo "$CITY_LINE" | grep -oE '@[0-9-]+,[0-9-]+' | head -1 | tr -d '@' | cut -d, -f1)
CITY_Z=$(echo "$CITY_LINE" | grep -oE '@[0-9-]+,[0-9-]+' | head -1 | tr -d '@' | cut -d, -f2)
if [ -z "${CITY_X:-}" ] || [ -z "${CITY_Z:-}" ]; then
  note "  【失败】没读到城坐标，后面放火的落点不可控（先看上面的「城行」）"
else
  # A/B 对照的机位：站到城上方 130、俯角 55°、偏航 20° —— 画面里有地形 / 树 / 城 / 水，
  # 不是「垂直看一片草地」那种一片平色（实测垂直俯视时 unique 只有 494，被有效帧判据拦下）。
  srv "/execute as @a at @s run tp @s $CITY_X 130 $CITY_Z 20 55"
  sleep 3
  note "  B 端站到 ($CITY_X,130,$CITY_Z) 俯角 55°、偏航 20°（A/B 对照机位）"
fi

echo "== 断言 A：有权限时面板常驻显示（分类 + 能力按钮都在） =="
# 面板画什么按视角段分（主人定的口径）：俯瞰段才画分类 tab + 全部按钮，近景（3D）段只画 9 格快捷栏。
# 所以「完整面板」这一组必须先**强制回俯瞰段** —— 前面把玩家 tp 到城上方 130 高，那是近景段。
# 口子是客户端的 `/worldbox view force overview`（`view overview` 那个简写不存在，走 clientcommand 会回 unknown_command）。
# C 段要走「面板上的分类 → 放火按钮」这条俯瞰段路径，所以再切回俯瞰段
cli '/worldbox view force overview' >/dev/null
# Item 409：旧场景默认假设面板摊开；显式钉住，断言不放宽。
cli '/worldbox view godpin on' >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq '视角段=OVERVIEW' && break
  sleep 1
done

echo "== 断言 C：从面板点一下真的放出了灾 =="
# 放火要点在有料的地方：先站到城正上方垂直下看，pick 一定落在这座城上（城是干的实心方块）
note "  A 段前视角段：$(god_info | grep -oE '视角段=[A-Z]+' | head -1)"
srv '/worldbox game rule godToolsEnabled false'
# C 段要走「面板上的分类 → 放火按钮」这条俯瞰段路径，所以再切回俯瞰段
cli '/worldbox view force overview' >/dev/null
# Item 409：旧场景默认假设面板摊开；显式钉住，断言不放宽。
cli '/worldbox view godpin on' >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq '视角段=OVERVIEW' && break
  sleep 1
done
sleep 1
srv '/op Alex'
sleep 1
wait_panel_ready A lenient
RECT_MARK=$(client_log | wc -l)
GOD_A=$(god_info)
note "  A 段面板读数：$GOD_A"
note "  语言参数=$LANG_CODE"
# 完整面板的根矩形（俯瞰段这一档就是 184×57）：G509d/e 判「排出来了 / 宽度收住」读它。
# 近景段的根矩形是快捷栏那条（9 格 200×28），两者不是一块东西，分开记，别混用。
A_RECT_FULL=$(printf '%s' "$GOD_A" | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
note "  A 段完整面板根矩形：$A_RECT_FULL"

# ── 落位 / 语言取证（G514 中文可读、G515 快捷栏位置且不压 LLM 面板）──
# 两条都要**原文读数**：面板根矩形、视口、快捷栏带、yumoai 聊天 HUD 面板矩形、两者相交判定。
echo "== A 段取证：RECT 探针（面板 + yumoai 聊天 HUD 面板） =="
# 探针超时要显式红：它的返回值以前没人看，超时后快照被清空 → 计数得 0 → 门禁把「0 个命中框」
# 当成「面板没画东西」的证据（review #4）。这里探针没成就不打计数行，让门禁判红在真原因上。
if probe_rects; then
  CATN=$(rect_count 'wb-god-cat:')
  CELLN=$(rect_count 'wb-god-cell:')
  note "  A 段命中框：分类 tab $CATN 个、能力按钮 $CELLN 条"
else
  CATN=""; CELLN=""
  note "FAIL A 段 RECT 探针 15 秒内没等到 RECT-END：命中框个数测不出（不是 0）"
fi
dbg_rect_dump "A" "$RECT_MARK"
RECT_BEGIN=$(client_log | tail -n +$((RECT_MARK + 1)) | grep -a 'RECT-BEGIN' | tail -1)
note "  客户端 RECT-BEGIN：$RECT_BEGIN"
LLM_RECT=$(rect_of '#ya-hud-panel' || true)
if [ -n "${LLM_RECT:-}" ]; then
  LLM_RECT_TXT="($(printf '%s' "$LLM_RECT" | tr ' ' ','))"
else
  LLM_RECT_TXT="(读不到)"
fi
note "  A 段 LLM 面板矩形（探针 el=#ya-hud-panel）：$LLM_RECT_TXT"
LABELS_TXT=$(printf '%s' "$GOD_A" | sed -n 's/.*文案=\[\(.*\)\]$/\1/p')
note "  A 段面板文案：文案=[${LABELS_TXT:-读不到}]"
note "  A 段面板读数自带：$(printf '%s' "$GOD_A" | sed -n 's/.*\(视口=[^ ]* .*\)/\1/p')"
# 脚本自己再算一遍相交（不信客户端自报的那一位）：面板根矩形 vs 探针读到的聊天面板矩形
P_RECT=$(printf '%s' "$GOD_A" | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
if [ -n "${P_RECT:-}" ]; then
  read -r PX PY PW PH <<<"$(printf '%s' "$P_RECT" | tr ',' ' ')"
  if [ -n "${LLM_RECT:-}" ]; then
    read -r LX LY LW LH <<<"$LLM_RECT"
    note "  A 段相交判定：面板根rect=($PX,$PY,$PW,$PH) ∩ LLM面板=($LX,$LY,$LW,$LH) → $(rect_intersect "$PX" "$PY" "$PW" "$PH" "$LX" "$LY" "$LW" "$LH")"
  else
    note "  A 段相交判定：面板根rect=($PX,$PY,$PW,$PH) ∩ LLM面板=读不到 → 相交=0 交集=空（聊天面板不在场，无从重叠）"
  fi
else
  note "  A 段相交判定：面板根矩形读不到，无法判相交"
fi
if printf '%s' "$GOD_A" | grep -q "来源=AUI"; then
  note "PASS A 有权限时面板在场（来源=AUI）"
else
  note "FAIL A 有权限时面板不在场（读数为 $GOD_A）"
fi
if [ "$CATN" -ge 4 ] 2>/dev/null; then
  note "PASS A 四个分类 tab 都有命中框（$CATN ≥ 4）"
else
  note "FAIL A 分类 tab 命中框不足（实得 $CATN，期望 ≥ 4）"
fi
if [ "$CELLN" -ge 1 ] 2>/dev/null; then
  note "PASS A 当前分类的能力按钮有命中框（$CELLN ≥ 1）"
else
  note "FAIL A 能力按钮命中框不足（实得 $CELLN，期望 ≥ 1）"
fi
# ① 图画在**近景段**拍：完整面板的断言在俯瞰段跑（上面那几行），但俯瞰段画面是正交平色
# （上一跑 unique=612 被判「像黑帧」），拍不出可看的证据。近景段有透视细节，且这才是主人要看的
# 3D 快捷栏形态；B 段对照（deop）紧接着在同一机位拍，两张仍然是同机位一对。
cli '/worldbox view force near' >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq '视角段=NEAR' && break
  sleep 1
done
shot "god-panel-allowed"
# 近景段的根矩形（快捷栏那条）：特写就按它裁（图是在近景段拍的）
A_RECT=$(client_log | grep -a "上帝面板 来源=AUI" | tail -1 | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
note "  A 段近景根矩形（快捷栏那条，特写按它裁）：$A_RECT"
if [ -n "$A_RECT" ]; then
  read -r RX RY RW RH <<<"$(echo "$A_RECT" | tr ',' ' ')"
  crop_closeup god-panel-allowed "$OUT/god-panel-allowed.png" "$(gui_scale)" "$RX" "$RY" "$RW" "$RH"
fi

echo "== 断言 B：没权限时只留显示设置栏（面板不拆、上帝段全藏） =="
A_MARK=$(client_log | wc -l)
srv '/deop Alex'
sleep 1
GOD_B=$(god_info)
note "  B 段面板读数：$GOD_B"
if printf '%s' "$GOD_B" | grep -q "来源=AUI"; then
  note "PASS B 没权限时面板不拆（读数仍是来源=AUI，显示设置栏对所有人开）"
else
  note "FAIL B 没权限时面板被拆掉了（读数为 $GOD_B，期望来源=AUI）"
fi
# 探针一次数命中框：上帝段（分类 tab / 能力格 / 快捷栏格）应一条都没有，
# 显示设置栏（图层三选一 + 两个开关）应五条都在。两套元素名不同，分开数才不会互相顶替。
if probe_rects; then
  GODB_PRE=$(count_rects_pre 'el=(wb-god-cell|wb-god-cat|#god-slot-)')
  GODB=$(count_rects_nz 'el=(wb-god-cell|wb-god-cat|#god-slot-)')
  SETB=$(count_rects_nz 'el=#god-layer-(kingdom|alliance|war)|el=#god-toggle-(hud|labels)')
  note "  B 段上帝段命中框条数 = ${GODB:-0}（应为 0；过滤前 ${GODB_PRE:-0} 条都是 w=0/h=0 的隐藏元素，不算命中框）"
  note "  B 段显示设置栏命中框条数 = ${SETB:-0}（应为 5）"
else
  GODB=""
  SETB=""
  note "  【失败】B 段 RECT 探针超时：命中框条数测不出（不是 0）"
fi
# mode=display 这行是**按指纹去重**的（档位/图层/开关没变就不重打）：deop 前后档位一致，B 段不会再打一行。
# 所以搜全量客户端日志取最后一条，而不是限在 A_MARK 之后的窗口（那会把这条更早的真实读数排掉）。
DISP_MODE=$(client_log | grep -aF '[worldbox] [godpanel] mode=display' | tail -1)
note "  B 段显示设置读数：$DISP_MODE"
shot "god-panel-settings-only"

echo "== 断言 E：非 god 玩家在暂停菜单里照样看得到设置栏并点得动 =="
# 面板文档不是 persistent，AUI 只在「无界面」时自画；暂停时由 GodPanelPauseOverlay 在
# ScreenEvent.Render.Post 里补画同一块文档，这条断言读的就是那一行 pause=shown。
PAUSE_MARK=$(client_log | wc -l)
note "  投 ESCAPE 开暂停菜单 => $(h_post "$B_PORT" /api/input/key '{"key":"ESCAPE"}' 2>&1 | tr -d '\n')"
sleep 2
if client_log | tail -n +"$PAUSE_MARK" | grep -aqF '[worldbox] [godpanel] pause=shown'; then
  note "PASS E 暂停菜单里面板被补画出来（[godpanel] pause=shown 日志）"
else
  note "FAIL E 暂停菜单里没看到面板补画（[godpanel] pause=shown 日志缺失）"
fi
shot "god-panel-pause"
if probe_rects; then
  PAUSE_SET=$(count_rects_nz 'el=#god-layer-(kingdom|alliance|war)|el=#god-toggle-(hud|labels)')
  PAUSE_GOD_PRE=$(count_rects_pre 'el=(wb-god-cell|wb-god-cat|#god-slot-)')
  PAUSE_GOD=$(count_rects_nz 'el=(wb-god-cell|wb-god-cat|#god-slot-)')
  note "  E 段暂停里设置栏命中框条数 = ${PAUSE_SET:-0}（应为 5）"
  note "  E 段暂停里上帝段命中框条数 = ${PAUSE_GOD:-0}（应为 0；过滤前 ${PAUSE_GOD_PRE:-0} 条都是 w=0/h=0 的隐藏元素，不算命中框）"
else
  PAUSE_SET=""
  PAUSE_GOD=""
  note "  【失败】E 段暂停时 RECT 探针超时：命中框条数测不出"
fi
LAYER_MARK=$(client_log | wc -l)
tap_elem "god-layer-alliance" "图层 同盟" || note "  【提示】点图层按钮没回 ok，下面只按日志判断"
sleep 1
LAYER_LINE=$(client_log | tail -n +"$LAYER_MARK" | grep -aF '[worldbox] [maplayer] layer=' | tail -1)
note "  E 段点「同盟」后的图层读数：$LAYER_LINE"
note "  投 ESCAPE 关暂停菜单 => $(h_post "$B_PORT" /api/input/key '{"key":"ESCAPE"}' 2>&1 | tr -d '\n')"
sleep 1

srv "/execute as @a at @s run tp @s $CITY_X 120 $CITY_Z 0 90"
sleep 2
srv '/op Alex'
sleep 1

cli '/worldbox view force overview' >/dev/null
# Item 409：旧场景默认假设面板摊开；显式钉住，断言不放宽。
cli '/worldbox view godpin on' >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq '视角段=OVERVIEW' && break
  sleep 1
done
echo "== 断言 C：从面板点一下真的放出了灾 =="
# 放火要点在有料的地方：先站到城正上方垂直下看，pick 一定落在这座城上（城是干的实心方块）
wait_panel_ready C
GOD_C=$(god_info)
note "  C 段面板读数：$GOD_C"
note "  C 段分类（点 tab 前）：$(printf '%s' "$GOD_C" | grep -oE '分类=[^ ]+' | head -1)"
C_MARK=$(client_log | wc -l)
dbg_rect_dump "C-前" "$C_MARK"
probe_rects
tap_elem "god-cat-disaster" "灾害 tab"
# 点完只回 ok 不算数：等面板自报的分类真切到 DISASTER，否则灾害格根本不渲染、探针读空。
wait_god_category DISASTER 12 || true
C_PROBED=0
if probe_rects; then C_PROBED=1; fi
dbg_rect_dump "C-后" "$C_MARK"
GOD_C2=$(god_info)
note "  C 段分类（点 tab 后）：$(printf '%s' "$GOD_C2" | grep -oE '分类=[^ ]+' | head -1)"
# 云端 docdump 恒空（AUI 调试服只挂 toast 文档），改成读点 tab 后那一轮 RECT 探针里的灾害格。
if [ "$C_PROBED" -eq 1 ]; then
  C_RECTS=$(rect_lines | grep -aoE 'el=wb-god-cell:god-cell-disaster-[a-zA-Z0-9_-]+ ' | sed 's/^el=wb-god-cell://;s/ $//' | awk '!seen[$0]++' | tr '\n' ' ')
  note "  C 段切换后探针里的灾害格：${C_RECTS:-（一个都没有）}"
else
  C_RECTS=""
  note "  【失败】C 段 RECT 探针超时：灾害格测不出（不是 0 个）"
fi
C_IDS=$(printf '%s' "$GOD_C2" | sed -n 's/.*快捷栏格=n=[0-9]* slots=[0-9]* ids=\([^ ]*\).*/\1/p')
# 灾害能力 id 从面板自报的快捷栏里挑；优先 fire —— G511b 要「点着 N 格」，别的灾害回执里没这个数。
C_ABILITY=$(printf '%s' "$C_IDS" | tr ',' '\n' | grep -m1 '^disaster\.fire$')
# 快捷栏里没有 fire 时（LRU 只有 9 格，轮几轮就把它挤掉了），直接点灾害分类里的放火格：
# 分类切到 DISASTER 后 12 个能力格全在 DOM 里，fire 一定有一格，不必等它排队进快捷栏。
if [ -z "${C_ABILITY:-}" ] && [ -n "$(rect_of "wb-god-cell:god-cell-disaster-fire" 2>/dev/null)" ]; then
  C_ABILITY="disaster.fire"
fi
[ -z "${C_ABILITY:-}" ] && C_ABILITY=$(printf '%s' "$C_IDS" | tr ',' '\n' | grep -m1 '^disaster\.')
# 能力格的 DOM id 带 god-cell- 前缀（god-hitbox / RECT 探针都按这套 id 认），探针 el = wb-god-cell:<该 id>。
# 旧写法只把 disaster.fire 换成 disaster-fire，探针去找 wb-god-cell:disaster-fire，永远读不到（上一跑就红在这）。
C_CELL="god-cell-$(printf '%s' "${C_ABILITY}" | tr '.' '-')"
note "  C 段用到的灾害能力：${C_ABILITY:-（快捷栏里没有 disaster.* 项）}（栏内 ids=$C_IDS）"
if [ -n "${C_ABILITY:-}" ]; then
  note "  C 段灾害格屏幕矩形（探针 el=wb-god-cell:${C_CELL}）：$(rect_of "wb-god-cell:${C_CELL}" 2>/dev/null || echo '（读不到）')"
  tap_elem "${C_CELL}" "灾害按钮 ${C_ABILITY}"
else
  note "  【失败】快捷栏里读不到任何 disaster.* 能力，C 段无从点"
fi
wait_any "god panel ${C_ABILITY}" 60 || note "  【提示】60 秒内没等到面板灾害回执（下面直接读回执，读到就算）"
FIRE_LINE=$(any_log | grep -a "god panel ${C_ABILITY}" | grep -a '→ ok=' | tail -1 | sed 's/^.*\[worldbox\] //')
note "  面板放火回执：$FIRE_LINE"
note "  服务端放火日志：$(server_log | grep -a 'disaster fire:' | tail -1 | sed 's/^.*\[worldbox\] //')"
FIRE_N=$(echo "$FIRE_LINE" | grep -oE '点着 [0-9]+ 格' | grep -oE '[0-9]+' | head -1)
if printf '%s' "$FIRE_LINE" | grep -q 'ok=true'; then
  note "PASS C 面板点一下回执 ok=true（消息：$FIRE_LINE）"
else
  note "FAIL C 面板点一下没放出火（回执：$FIRE_LINE）"
fi
if [ "${FIRE_N:-0}" -gt 0 ] 2>/dev/null; then
  note "PASS C 这次真的点着了 $FIRE_N 格（> 0）"
else
  note "FAIL C 点着的格数不是正数（实得 ${FIRE_N:-空}）"
fi
shot "god-panel-fire"

echo "== 断言 E：上帝面板补的元素画笔入口（Item 684） =="
# 这一段只探针/拍照，不落块：证据来自 RECT 命中框、面板 [god-brush] 读数与元素画笔回执行，
# 不再比像素。元素画笔入口分三层，逐层验收：
#   1) 分类 tab「元素」→ 分组日志自报 分类=ELEMENT（wait_god_category 只认大写）；
#   2) 能力格 god-cell-element-paint → 探针 el=wb-god-cell:god-cell-element-paint 有命中框；
#   3) 次级层里的五个元素按钮 → 点设置开关翻开次级层（GodPanel 里 settingsShown 闸），
#      探针里 el=wb-god-btn:god-brush-e-<元素> 五条全在（水/岩浆/沙/冰/毒，DEFAULT == WATER）。
E_MARK=$(client_log | wc -l)
cli "/worldbox view force overview" >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq "视角段=OVERVIEW" && break
  sleep 1
done
wait_panel_ready E
tap_elem "god-cat-element" "元素 tab"
wait_god_category ELEMENT 20 || note "  【提示】分类没等到 ELEMENT（下面只按探针与回执行判断）"
if probe_rects; then
  note "  画笔段元素 tab 命中框：$(rect_lines | grep -aoE "el=wb-god-cat:god-cat-element[^ ]*" | sort -u | tr "\n" " ")"
fi
E_CELL_RECT=$(rect_of "wb-god-cell:god-cell-element-paint" 2>/dev/null || true)
if [ -n "${E_CELL_RECT:-}" ]; then
  note "PASS E 元素画笔能力格有命中框（$E_CELL_RECT）"
else
  note "FAIL E 元素画笔能力格没读到命中框（探针里查不到 wb-god-cell:god-cell-element-paint）"
fi
# 次级层合上时元素行不收命中框（GodPanel.cacheBoxes 的 settingsShown 闸），先翻开放框再拍特写。
tap_elem "god-settings-toggle" "设置开关（翻开笔刷次级层）"
sleep 2
probe_rects || note "  【提示】画笔段翻次级层后探针没拿到快照"
E_ELEMENTS=$(rect_lines | grep -aoE "el=wb-god-btn:god-brush-e-[a-z]+" | sed "s/^el=wb-god-btn://;s/^god-brush-e-//" | sort -u | tr "\n" " " | sed "s/ $//")
E_ELEMENT_N=$(printf "%s" "${E_ELEMENTS:-}" | grep -aoE "[a-z]+" | wc -l | tr -d " ")
note "  画笔段元素按钮命中框条数=$E_ELEMENT_N（元素=$E_ELEMENTS）"
if [ "$E_ELEMENT_N" = "5" ]; then
  note "PASS E 五个元素按钮命中框齐全（$E_ELEMENTS）"
else
  note "FAIL E 元素按钮命中框不是 5 条（实得 ${E_ELEMENT_N:-0} 条：$E_ELEMENTS）"
fi
shot "god-panel-element"
# 特写：按五个元素按钮的外接框裁，证明元素行就在面板里且不被别的 UI 压住。
E_RECTS=$(for e in water lava sand ice poison; do rect_of "wb-god-btn:god-brush-e-$e" 2>/dev/null || true; done)
E_BBOX=$(echo "$E_RECTS" | awk 'NF>=4 && $3+0>0 && $4+0>0 {x=$1+0;y=$2+0;w=$3+0;h=$4+0;x2=x+w;y2=y+h;if(n++==0){min_x=x;min_y=y;max_x=x2;max_y=y2}else{if(x<min_x)min_x=x;if(y<min_y)min_y=y;if(x2>max_x)max_x=x2;if(y2>max_y)max_y=y2}}END{if(n==0)exit 1;print min_x, min_y, max_x-min_x, max_y-min_y}')
if [ -n "${E_BBOX:-}" ]; then
  crop_closeup god-panel-element-brush-row "$OUT/god-panel-element.png" "$(gui_scale)" $E_BBOX || note "  【提示】元素行特写没裁出来（上面整图仍然在）"
fi
# 点一下元素按钮，面板自报 [god-brush] 读数与选中高亮（不落块）。
E_BRUSH_MARK=$(client_log | wc -l)
# 水本来就是默认选中项，指纹没变 GodPanel 就不会再打 [god-brush] 读数（它只在指纹变化时打）。
# 所以先点岩浆把指纹改掉，再点回水，这样最后一行必然是 element=water。
tap_elem "god-brush-e-lava" "岩浆元素按钮（先把指纹改掉）"
sleep 1
tap_elem "god-brush-e-water" "水元素按钮"
E_BRUSH_LINE=$(client_log | tail -n +$((E_BRUSH_MARK + 1)) | grep -a "\[god-brush\]" | tail -1 | sed "s/^.*\[worldbox\] //")
note "  画笔段笔刷读数：${E_BRUSH_LINE:-（没打新行）}"
if printf "%s" "${E_BRUSH_LINE:-}" | grep -q "element=water"; then
  note "PASS E 元素按钮点得动，面板自报 element=water"
else
  note "FAIL E 元素按钮点了没报 element=water（实得：$E_BRUSH_LINE）"
fi
# 元素画笔落点：点能力格武装瞄准 → 点世界 → 服务端 [worldbox] god panel 元素 … 回执（只在要确认时出现，ELEMENT_PAINT 非 confirm，应直接有 ok=）。
E_ARM_MARK=$(client_log | wc -l)
# tap_elem 点完能力格会自动按 aim_land_if_armed 在世界里左键落点（ELEMENT_PAINT 非 confirm，不需要点确认条）。
tap_elem "god-cell-element-paint" "元素画笔能力格（武装瞄准 + 世界落点）"
sleep 2
E_OK=$(any_log | grep -a "god panel element.paint" | tail -5)
note "  画笔段元素画笔回执：${E_OK:-（没有 ok=true 的回执）}"
if printf "%s" "$E_OK" | grep -aq "ok=true"; then
  note "PASS E 元素画笔在世界上落了块（服务端回执 ok=true）"
else
  note "FAIL E 元素画笔没拿到 ok=true 回执"
fi
shot "god-panel-element-after"
# 判据汇总：由 gate 从下面这些 note 行里读数（只加判据，不改既有判据）。

echo "== 断言 D：3D（近景）段的 9 格快捷栏 =="
# 近景段：只该画 9 格快捷栏（分类 tab 与全部按钮都不画），数字键 1~9 只选中、左键点同一格才执行。
NEAR_MARK=$(client_log | wc -l)
cli '/worldbox view force near' >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq '视角段=NEAR' && break
  sleep 1
done
wait_panel_ready D
probe_rects
GOD_D=$(god_info)
note "  D 段面板读数：$GOD_D"
note "  D 段视角段：$(printf '%s' "$GOD_D" | grep -oE '视角段=[A-Z]+' | head -1)"
note "  D 段快捷栏格：$(printf '%s' "$GOD_D" | sed -n 's/.*快捷栏格=\([^ ]* [^ ]* [^ ]*\).*/\1/p')"
# 初填/顺序的**服务端**原文（确定性初填是服务端在组包时做的，日志在服务端那份）
note "  D 段服务端快捷栏初填：$(server_log | grep -a '3D 快捷栏初填' | tail -1 | sed 's/^.*\[worldbox\] //')"
note "  D 段服务端顺序更新：$(server_log | grep -a '快捷栏顺序更新' | tail -1 | sed 's/^.*\[worldbox\] //')"
note "  D 段选中格：$(printf '%s' "$GOD_D" | grep -oE '选中格=[0-9]+' | head -1)"
# 近景段当前的命中框：取本段 probe_rects 那轮（RECT_MARK 起点）之后的 RECT 行。产品并不打
# `上帝面板 可见=` 那行，用它当分界会把 LAST_MARK 算空、D_RECTS 退化成整份日志，把 A/C 段的 RECT
# 行也算进来（上一跑「过滤零面积后 8/8」就是这么来的：A 段 4 tab + 4 能力格混进了近景段）。
D_RECTS=$(rect_lines)
NEW_CAT=$(printf '%s' "$D_RECTS" | grep -ac 'el=wb-god-cat:' || true)
NEW_CELL=$(printf '%s' "$D_RECTS" | grep -ac 'el=wb-god-cell:' || true)
NEW_SLOT=$(printf '%s' "$GOD_D" | grep -oE 'slots=[0-9]+' | head -1 | cut -d= -f2)
note "  D 段命中框（日志最后一组）：分类 tab $NEW_CAT 条、能力按钮 $NEW_CELL 条、快捷栏格 $NEW_SLOT 个"
D_CAT_PRE=$(printf '%s' "$D_RECTS" | grep -ac 'el=wb-god-cat:' || true)
D_CELL_PRE=$(printf '%s' "$D_RECTS" | grep -ac 'el=wb-god-cell:' || true)
D_CAT_NZ=$(printf '%s' "$D_RECTS" | grep -a 'el=wb-god-cat:' | grep -avE 'w=0(\.[0-9]+)? |h=0(\.[0-9]+)? ' | wc -l | tr -d ' ')
D_CELL_NZ=$(printf '%s' "$D_RECTS" | grep -a 'el=wb-god-cell:' | grep -avE 'w=0(\.[0-9]+)? |h=0(\.[0-9]+)? ' | wc -l | tr -d ' ')
note "  D 段命中框（过滤零面积后）：分类 tab ${D_CAT_NZ:-0} 条、能力按钮 ${D_CELL_NZ:-0} 条（过滤前 ${D_CAT_PRE:-0} / ${D_CELL_PRE:-0}）"
printf '%s\n' "$D_RECTS" | grep -a 'el=wb-god-' | grep -avE 'w=0(\.[0-9]+)? |h=0(\.[0-9]+)? ' | head -8 | while IFS= read -r dr; do
  note "  D 段零面积过滤后原文：$(printf '%s' "$dr" | sed 's/^.*\[worldbox\] RECT/RECT/')"
done
RECENTS=$(printf '%s' "$GOD_D" | sed -n 's/.*快捷栏格=n=[0-9]* slots=[0-9]* ids=\([^ ]*\).*/\1/p')
# 挑哪一格去点：从用过的能力里挑一个**当前分类下真有命中框**的；快捷栏会跨分类，
# 盲挑第一个 disaster.* 可能压根不在当前分类里，命不中就成了假红。
D_ABILITY=""
for _cand in $(printf '%s' "$RECENTS" | tr ',' '\n' | grep '^disaster\.' | awk '$0=="disaster.fire"{print;next}{rest[++n]=$0}END{for(i=1;i<=n;i++)print rest[i]}'); do
  if [ -n "$(rect_of "wb-god-cell:$_cand" 2>/dev/null)" ]; then D_ABILITY="$_cand"; break; fi
done
if [ -z "$D_ABILITY" ]; then
  D_CELLS_NOW=$(printf '%s' "$D_RECTS" | grep -a 'el=wb-god-cell:' | grep -avE 'w=0(\.[0-9]+)? |h=0(\.[0-9]+)? ' | sed -n 's/.*el=wb-god-cell:\([^ ]*\).*/\1/p' | head -12 | tr '\n' ' ')
  note "  D 段当前分类有命中框的能力格：${D_CELLS_NOW:-（一个都没有）}"
  for _cand in $D_CELLS_NOW; do
    if printf '%s' "$RECENTS" | tr ',' '\n' | grep -qxF -- "$_cand"; then D_ABILITY="$_cand"; break; fi
  done
fi
if [ -z "$D_ABILITY" ]; then
  D_ABILITY=$(printf '%s' "$RECENTS" | tr ',' '\n' | grep -m1 '^disaster\.')
fi
note "  D 段挑中的能力：${D_ABILITY:-（挑不到）}（格名 god-cell-$(printf '%s' "$D_ABILITY" | tr '.' '-')）"
FIRE_SLOT=$(printf '%s' "$RECENTS" | tr ',' '\n' | grep -n "^${D_ABILITY}$" | head -1 | cut -d: -f1)
note "  D 段 LRU 顺序：$RECENTS（用过的灾害 ${D_ABILITY:-（没有）} 在第 ${FIRE_SLOT:-?} 格）"
if [ -n "${FIRE_SLOT:-}" ]; then
  key_press() { note "  [B] key $1 返回=$(h_post "$B_PORT" /api/input/key "{\"key\":\"$1\"}")"; }
  # 先敲一个**别的**格子，把选中挪开：放火可能本来就在第 1 格、默认选中也是 1，直接敲 1 不会产生变化，
  # 也就没有「选中第 N 格」那行日志可读（上一跑就是这么红的）。
  CUR_SLOT=$(god_info | grep -oE '选中格=[0-9]+' | head -1 | cut -d= -f2)
  note "  D 段敲键前当前选中格：${CUR_SLOT:-空}（准备敲 $FIRE_SLOT）"
  if [ "${CUR_SLOT:-}" = "$FIRE_SLOT" ]; then
    ALT_SLOT=""
    for _s in $(seq 1 9); do
      [ "$_s" = "$CUR_SLOT" ] && continue
      _id=$(printf '%s' "$RECENTS" | tr ',' '\n' | sed -n "${_s}p")
      if [ -n "$_id" ] && [ "$_id" != "-" ]; then ALT_SLOT=$_s; break; fi
    done
    note "  D 段要敲的正是已选中的第 $FIRE_SLOT 格（同格不产生选中变化），先改敲第 ${ALT_SLOT:-（找不到别的格）} 格"
    if [ -n "${ALT_SLOT:-}" ]; then
      key_press "$ALT_SLOT"
      sleep 1
      note "  D 段先敲 $ALT_SLOT 之后的选中格：$(god_info | grep -oE '选中格=[0-9]+' | head -1)"
    fi
  fi
  # G517 要的三个证据：敲目标键**前一刻**的选中格（必须不是目标格，证明是这一下挪过去的）、
  # 敲完的选中格（要等于目标格）、敲完**没有**新落的能力回执（数字键只选中、不执行）。
  D_SEL_PRE=$(god_info | grep -oE '选中格=[0-9]+' | head -1 | cut -d= -f2)
  note "  D 段敲目标键前一刻选中格：${D_SEL_PRE:-空}（目标第 $FIRE_SLOT 格）"
  D_KEY_SRV=$(server_log | wc -l)
  D_KEY_CLI=$(client_log | wc -l)
  key_press "$FIRE_SLOT"
  sleep 1
  D_KEY_RCPT=$({ server_log | tail -n +$((D_KEY_SRV + 1)); client_log | tail -n +$((D_KEY_CLI + 1)); } | grep -ac 'god panel ' || true)
  note "  D 段敲数字键之后新落的回执条数：${D_KEY_RCPT:-0}（数字键只选中、不执行，应为 0）"
  GOD_D2=$(god_info)
  note "  D 段敲数字键 $FIRE_SLOT 之后的面板读数：$GOD_D2"
  note "  D 段选中格（敲键后）：$(printf '%s' "$GOD_D2" | grep -oE '选中格=[0-9]+' | head -1)"
  note "  D 段选中日志：$(client_log | grep -a '\[god-toast\] slot=' | tail -1 | sed 's/^.*\[worldbox\] //')"
 # 左键点这一格 → 真的再放一次火
 FIRE_MARK=$(client_log | wc -l)
  # FIRE_SLOT 是 LRU 顺序里的 1 基位置；god_hitbox 的 god-slot-* 分支吃的也正是 1 基列号
  # （按 x+(i-0.5)*cw 算第 i 列中心）。这里直接用它，不再减 1 —— 上一跑写 FIRE_SLOT-1
  # 让第 1 格变成 god-slot-0 → 命中框读空 → 整段快捷栏回验红。
  tap_elem "god-slot-$FIRE_SLOT" "快捷栏第 $FIRE_SLOT 格（${D_ABILITY}）"
  wait_any "god panel ${D_ABILITY}" 60 || note "  【提示】60 秒内没等到快捷栏灾害回执（下面直接读回执）"
  HOT_FIRE=$(any_log | grep -a "god panel ${D_ABILITY}" | grep -a '→ ok=' | tail -1 | sed 's/^.*\[worldbox\] //')
  note "  快捷栏放火回执：$HOT_FIRE"
  HOT_N=$(printf '%s' "$HOT_FIRE" | grep -oE '点着 [0-9]+ 格' | grep -oE '[0-9]+' | head -1)
  note "  快捷栏放火条数：$(printf '%s' "$HOT_FIRE" | grep -oE '点着 [0-9]+ 格' | head -1)"
  note "  D 段快捷栏放火后的命中框：$(client_log | grep -a 'god-hitbox ' | tail -20 | grep -ac 'god-hitbox god-slot-') 条（去抖日志，尾部即当前）"
  # 放火之后再读一次顺序：LRU 把它挪到第一位才算「新用挤旧」
  sleep 2
  GOD_D3=$(god_info)
  HOT_RECENTS=$(printf '%s' "$GOD_D3" | sed -n 's/.*快捷栏格=n=[0-9]* slots=[0-9]* ids=\([^ ]*\).*/\1/p')
  note "  D 段放火后 LRU 顺序：$HOT_RECENTS"
  # Item 261 起快捷栏槽位固定（下标就是格号，用完不挪位）：用完一次后顺序应当原样不变，
  # 且用过的能力仍留在它原来的格。G519 按这条口径判，不再按旧的「最近用的挤到第一位」。
  note "  D 段期望顺序不变：${RECENTS:-空}（用过的 ${D_ABILITY:-空} 应在第 ${FIRE_SLOT:-?} 格）"
else
  note "  【失败】快捷栏里找不到任何 disaster.* 能力，后面的「数字键 + 左键」无从验"
  HOT_FIRE=""
  HOT_N=""
fi
shot "god-panel-hotbar"

# ══════════════════ Item 245：图案格 / 悬停名 / 数字键名字条 / E 详情面板
# 这一段全部只读「产品自己打的日志行」，不读像素；四组读数与 GATES 里那四条一一对应：
#   [god-cells] count=12 icons=12 / [god-hover] id=… name=… / [god-toast] slot=… name=… + gone after=…ms
#   [god-panel] open source=inventory screen=true paused=false / mouse=graboff grabbed=false / close / mouse=regrab
echo "== 断言 E：俯瞰段悬停能力格，报出它的名字 =="
# 悬停靠 `/worldbox view godhover <x> <y>` 注入：Xvfb 里真鼠标是冻的，靠它永远悬停不上。
# 坐标用命中框日志里的 cx=/cy=（GUI 逻辑像素），走的是产品同一条 SetupHitTest.hit 判定。
cli '/worldbox view force overview' >/dev/null
# Item 409：旧场景默认假设面板摊开；显式钉住，断言不放宽。
cli '/worldbox view godpin on' >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq '视角段=OVERVIEW' && break
  sleep 1
done
sleep 1
# 当前分类下的能力格：读 **RECT 探针**这一轮的读数（产品并不打 god-hitbox 行，上一跑按
# 「上帝面板 可见=」分界 + god-hitbox 取格，两条都取不到，整段悬停全空）。
if probe_rects; then
  E_CELLS=$(rect_lines \
    | grep -aoE 'el=wb-god-cell:[a-zA-Z0-9_-]+ ' | sed 's/^el=wb-god-cell://;s/ $//' | awk '!seen[$0]++')
  E_N=$(printf '%s\n' "$E_CELLS" | grep -c . || true)
  note "  E 段当前分类下的能力格：$E_N 个，悬停取第 3 个"
else
  E_CELLS=""
  note "  【失败】E 段 RECT 探针超时：能力格测不出（不是 0 个），悬停取不到目标"
fi
HOVER_ID=$(printf '%s\n' "$E_CELLS" | sed -n '3p')
if [ -z "${HOVER_ID:-}" ]; then
  HOVER_ID=$(printf '%s\n' "$E_CELLS" | sed -n '1p')
  note "  【提示】当前分类不足 3 格，退而取第 1 格（$HOVER_ID）"
fi
# read 对空输入会把两个变量落成空串却仍返回非零 —— 必须显式判空，否则 (,) / (0,0) 也能"读到了"。
HOVER_BOX=""
[ -n "${HOVER_ID:-}" ] && HOVER_BOX=$(god_hitbox "$HOVER_ID")
HX=""; HY=""
# 同 tap_elem：read 不能套 ( ) 子 shell，否则 HX/HY 回不到父 shell，悬停坐标恒空、注入全落空。
if [ -n "$HOVER_BOX" ] && read -r HX HY <<<"$HOVER_BOX" && [ -n "${HX:-}" ] && [ -n "${HY:-}" ]; then
  # 期望名从语言文件读（不是从产品日志读），判据拿它跟产品报的名字逐字比。
  HOVER_EXPECT=$(lang_name "${HOVER_ID#god-cell-}" || true)
  note "  E 段悬停目标：$HOVER_ID @($HX,$HY) 期望名=${HOVER_EXPECT:-（语言文件里没有这个键）}"
  E_MARK=$(client_log | wc -l)
  cli "/worldbox view godhover $HX $HY" >/dev/null
  for i in $(seq 1 20); do
    client_log | tail -n +$((E_MARK + 1)) | grep -aq '\[god-hover\]' && break
    sleep 0.5
  done
  HOVER_LINE=$(client_log | tail -n +$((E_MARK + 1)) | grep -a '\[god-hover\]' | tail -1 | sed 's/^.*\[god-hover\] //')
  note "  E 段悬停日志：${HOVER_LINE:-（没打出来）}"
  HOVER_GOT=$(printf '%s' "$HOVER_LINE" | sed -n 's/^id=\([^ ]*\) name=.*/\1/p')
  HOVER_NAME=$(printf '%s' "$HOVER_LINE" | sed -n 's/^id=[^ ]* name=\(.*\)$/\1/p')
  if [ "${HOVER_GOT:-}" = "$HOVER_ID" ]; then
    note "PASS E 悬停命中的就是那一个格子（id=$HOVER_GOT）"
  else
    note "FAIL E 悬停 id 不对（期望 $HOVER_ID，实得 ${HOVER_GOT:-空}）"
  fi
  if [ -n "${HOVER_NAME:-}" ] && [ -n "${HOVER_EXPECT:-}" ] && [ "$HOVER_NAME" = "$HOVER_EXPECT" ]; then
    note "PASS E 悬停名就是语言文件里的译文（name=$HOVER_NAME = 期望 $HOVER_EXPECT）"
  else
    note "FAIL E 悬停名不对（name=${HOVER_NAME:-空}，期望=${HOVER_EXPECT:-空}，id=$HOVER_ID）"
  fi
  # 拍图要在注入口的存活窗口（3 秒）内：重新注一次再拍，别拿快要过期的悬停去拍
  cli "/worldbox view godhover $HX $HY" >/dev/null
  sleep 0.4
  shot "god-hover-name"
  # 特写按**面板根矩形**裁（跟名字条那张同一套）：悬停名是贴在格子上方的一行小字，
  # 只框 140x54 的小窗里几乎全是平涂底色，判据会把它当黑帧（unique 570 < 800）。
  E_RECT=$(client_log | grep -a "上帝面板 来源=AUI" | tail -1 | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
  if [ -n "${E_RECT:-}" ]; then
    read -r FX FY FW FH <<<"$(printf '%s' "$E_RECT" | tr ',' ' ')"
    read -r EX EY EW EH <<<"$(awk -v x="$FX" -v y="$FY" -v w="$FW" -v h="$FH" 'BEGIN {
      cx = x - 20; if (cx < 0) cx = 0; cy = y - 26; if (cy < 0) cy = 0;
      printf "%d %d %d %d", cx, cy, w + 40, h + 34 }')"
    crop_closeup god-hover-name "$OUT/god-hover-name.png" "$(gui_scale)" "$EX" "$EY" "$EW" "$EH"
  fi
  cli '/worldbox view godhover off' >/dev/null
else
  note "  【失败】读不到能力格的命中框，悬停这一段无从验（先看上面的命中框日志）"
  note "FAIL E 悬停名没验到"
fi

echo "== 断言 F：近景段按数字键换能力，名字条 2 秒淡出 =="
cli '/worldbox view force near' >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq '视角段=NEAR' && break
  sleep 1
done
sleep 1
F_INFO=$(god_info)
F_CUR=$(printf '%s' "$F_INFO" | grep -oE '选中格=[0-9]+' | head -1 | cut -d= -f2)
F_IDS=$(printf '%s' "$F_INFO" | sed -n 's/.*快捷栏格=n=[0-9]* slots=[0-9]* ids=\([^ ]*\).*/\1/p')
# 挑一个「有东西、又不是当前选中」的格子：同格不会产生选中变化，也就没有名字条
F_SLOT=$(printf '%s' "$F_IDS" | tr ',' '\n' | awk -v cur="${F_CUR:-0}" 'NR != cur && $0 != "" && $0 != "-" { print NR; exit }')
[ -z "${F_SLOT:-}" ] && F_SLOT=1
note "  F 段要敲第 $F_SLOT 格（敲前选中第 ${F_CUR:-?} 格，快捷栏 ids=$F_IDS）"
F_MARK=$(client_log | wc -l)
note "  [B] key $F_SLOT 返回=$(h_post "$B_PORT" /api/input/key "{\"key\":\"$F_SLOT\"}")"
# 名字条的计时基准是产品自己按下的那一刻。脚本侧墙钟只能从**看到 [god-toast] slot= 那行**起算
# （HTTP 往返 + 轮询粒度都在前面），否则量出来比产品自报的 after= 多出近 1 秒，读数根本对不上。
for i in $(seq 1 30); do
  client_log | tail -n +$((F_MARK + 1)) | grep -aq '\[god-toast\] slot=' && break
  sleep 0.05
done
F_T0=$(date +%s%N)
# 名字条全不透明窗口是 1500ms，拍图必须挤在里面
sleep 0.25
shot "god-toast-name"
F_BAR_RECT=$(client_log | grep -a "上帝面板 来源=AUI" | tail -1 | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
if [ -n "${F_BAR_RECT:-}" ]; then
  read -r FX FY FW FH <<<"$(printf '%s' "$F_BAR_RECT" | tr ',' ' ')"
  read -r BX BY BW BH <<<"$(awk -v x="$FX" -v y="$FY" -v w="$FW" -v h="$FH" 'BEGIN {
    cx = x - 20; if (cx < 0) cx = 0; cy = y - 26; if (cy < 0) cy = 0;
    printf "%d %d %d %d", cx, cy, w + 40, h + 34 }')"
  crop_closeup god-toast-name "$OUT/god-toast-name.png" "$(gui_scale)" "$BX" "$BY" "$BW" "$BH"
fi
for i in $(seq 1 40); do
  client_log | tail -n +$((F_MARK + 1)) | grep -aq '\[god-toast\] gone' && break
  sleep 0.1
done
F_T1=$(date +%s%N)
F_TOAST=$(client_log | tail -n +$((F_MARK + 1)) | grep -a '\[god-toast\] slot=' | tail -1 | sed 's/^.*\[god-toast\] //')
F_GONE=$(client_log | tail -n +$((F_MARK + 1)) | grep -a '\[god-toast\] gone' | tail -1 | sed 's/^.*\[god-toast\] //')
F_AFTER=$(printf '%s' "$F_GONE" | grep -oE 'after=[0-9]+' | head -1 | cut -d= -f2)
F_WALL=$(( (F_T1 - F_T0) / 1000000 ))
note "  F 段名字条日志：${F_TOAST:-（没打出来）}"
note "  F 段淡出日志：${F_GONE:-（没打出来）}（脚本侧墙钟测到 ${F_WALL}ms）"
F_TOAST_SLOT=$(printf '%s' "$F_TOAST" | sed -n 's/^slot=\([0-9]*\) name=.*/\1/p')
F_TOAST_NAME=$(printf '%s' "$F_TOAST" | sed -n 's/^slot=[0-9]* name=\(.*\)$/\1/p')
# 判据 G523 拿「F 段当前选中第 N 格」里的 N 去比名字条报的 slot —— 两者都必须是**敲完之后**的选中格。
# 所以这一行在敲键之后打（敲前那行前缀故意用「F 段要敲第…」，不跟这行的前缀撞车）。
F_SEL_AFTER=$(god_info | grep -oE '选中格=[0-9]+' | head -1 | cut -d= -f2)
note "  F 段当前选中第 ${F_SEL_AFTER:-$F_SLOT} 格（敲第 $F_SLOT 格之后）"
# 期望名：取面板自报的快捷栏 ids 里第 F_SLOT 格的能力，再去语言文件查当前语言的译文（独立来源）
F_IDS=$(god_info | grep -oE 'ids=[^ ]*' | head -1 | cut -d= -f2)
F_ABILITY=$(printf '%s' "${F_IDS:-}" | tr ',' '\n' | sed -n "${F_SLOT}p")
F_EXPECT=$(lang_name "${F_ABILITY:-}" || true)
note "  F 段名字条期望名：${F_EXPECT:-（读不到：第 $F_SLOT 格能力 id=${F_ABILITY:-空}）}"
if [ "${F_TOAST_SLOT:-}" = "$F_SLOT" ] && [ -n "${F_TOAST_NAME:-}" ] && [ -n "${F_EXPECT:-}" ] && [ "$F_TOAST_NAME" = "$F_EXPECT" ]; then
  note "PASS F 敲第 $F_SLOT 格报出了语言文件里的能力名（name=$F_TOAST_NAME = 期望 $F_EXPECT）"
else
  note "FAIL F 数字键没报出期望的能力名（日志：${F_TOAST:-空}，期望 slot=$F_SLOT name=${F_EXPECT:-空}）"
fi
if [ -n "${F_AFTER:-}" ] && [ "$F_AFTER" -ge 1500 ] 2>/dev/null && [ "$F_AFTER" -le 2600 ] 2>/dev/null; then
  note "PASS F 名字条活了 ${F_AFTER}ms（2 秒档，窗口 1500~2600）"
else
  note "FAIL F 名字条存活时长不在 1500~2600ms 窗口（实得 ${F_AFTER:-空}）"
fi
if [ "$F_WALL" -ge 1500 ] 2>/dev/null && [ "$F_WALL" -le 2600 ] 2>/dev/null; then
  note "PASS F 脚本侧墙钟也对得上（${F_WALL}ms，含 0.1s 轮询粒度）"
else
  note "NOTE F 脚本侧墙钟 ${F_WALL}ms 落在窗口外（含 HTTP 与轮询开销，判据以产品自报的 after= 为准）"
fi
# 淡完之后名字条必须真的收掉了（看不见了才叫「淡出」，不是一直挂着）
if [ -n "${F_GONE:-}" ]; then
  note "PASS F 淡完打了 [god-toast] gone（收干净了）"
else
  note "FAIL F 名字条一直没淡完（没有 gone 行）"
fi

echo "== 断言 G：近景段按 E 开原版背包，背包上挂同一块详细面板（Item 363） =="
srv '/op Alex' >/dev/null
sleep 1
G_MARK=$(client_log | wc -l)
note "  [B] key E 返回=$(h_post "$B_PORT" /api/input/key '{"key":"E"}')"
for i in $(seq 1 40); do
  client_log | tail -n +$((G_MARK + 1)) | grep -aq '\[god-panel\] open' && break
  sleep 0.5
done
G_OPEN=$(client_log | tail -n +$((G_MARK + 1)) | grep -a '\[god-panel\] open' | tail -1 | sed 's/^.*\[god-panel\] //')
G_MOUSE=$(client_log | tail -n +$((G_MARK + 1)) | grep -a '\[god-panel\] mouse=graboff' | tail -1 | sed 's/^.*\[god-panel\] //')
note "  G 段开面板日志：${G_OPEN:-（没打出来）}"
note "  G 段鼠标日志：${G_MOUSE:-（没打出来）}"
# Item 363：E 不再吞键，原版背包（InventoryScreen）自己开；上帝详细面板补画在背包界面上（放背包旁边）。
# 面板换了落点（贴背包摆），命中框也跟着变，所以等一帧再重新探 RECT，别用上一段的旧行。
sleep 1
probe_rects
if printf '%s' "$G_OPEN" | grep -q 'source=inventory' && printf '%s' "$G_OPEN" | grep -q 'screen=true'; then
  note "PASS G E 键开出了原版背包，详细面板挂在背包界面上（source=inventory screen=true）"
else
  note "FAIL G E 键没开背包上的详细面板（日志：${G_OPEN:-空}）"
fi
if printf '%s' "$G_OPEN" | grep -q 'paused=false'; then
  note "PASS G 开着面板时 game 没被暂停（paused=false）"
else
  note "FAIL G 开着面板时游戏被暂停了（日志：${G_OPEN:-空}）"
fi
if printf '%s' "$G_MOUSE" | grep -q 'grabbed=false'; then
  note "PASS G 鼠标交回给玩家（graboff 且 grabbed=false）"
else
  note "FAIL G 鼠标没交回来（日志：${G_MOUSE:-空}）"
fi
G_INFO=$(god_info)
note "  G 段面板读数：$G_INFO"
if printf '%s' "$G_INFO" | grep -q '背包面板=开'; then
  note "PASS G 面板读数里背包面板=开"
else
  note "FAIL G 面板读数里背包面板不是开（$G_INFO）"
fi
G_SEL0=$(printf '%s' "$G_INFO" | grep -oE '选中能力=[^ ]+' | head -1 | cut -d= -f2)
note "  G 段背包面板初始选中能力：${G_SEL0:-（空）}"
G_CELLS=$(client_log | grep -a '\[god-cells\]' | tail -1 | sed 's/^.*\[god-cells\] //')
note "  G 段图标加载读数：${G_CELLS:-（没打出来）}"
# Item 363：背包上的详细面板跟俯瞰段一模一样 —— 只露当前分类一组格 + 有分类 tab。
# 要点放火格（判据 G525 认 disaster.fire 的回执），先点「灾害」tab 把那一组格亮出来，再重探 RECT。
tap_elem "god-cat-disaster" "背包面板里的灾害 tab"
sleep 1
shot "god-detail-panel"
G_RECT=$(printf '%s' "$G_INFO" | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
if [ -n "${G_RECT:-}" ]; then
  read -r GX GY GW GH <<<"$(printf '%s' "$G_RECT" | tr ',' ' ')"
  crop_closeup god-detail-panel "$OUT/god-detail-panel.png" "$(gui_scale)" "$GX" "$GY" "$GW" "$GH"
fi
if probe_rects; then
  G_CELLS_RECT=$(rect_lines \
    | grep -aoE "el=wb-god-cell:[a-zA-Z0-9_-]+ " | sed "s/^el=wb-god-cell://;s/ $//" | awk '!seen[$0]++')
  note "  G 段背包面板里的能力格：$(printf "%s" "$G_CELLS_RECT" | tr "\n" " " | cut -c1-300)"
else
  G_CELLS_RECT=""
  note "  【失败】G 段 RECT 探针超时：背包面板能力格测不出（不是 0 个）"
fi
G_FIRE_ID="god-cell-disaster-fire"
if ! printf "%s\n" "$G_CELLS_RECT" | grep -qxF -- "$G_FIRE_ID"; then
  G_FIRE_ID=$(printf "%s\n" "$G_CELLS_RECT" | grep -m1 . || true)
  note "  【提示】探针里没找到放火格，改用第一个能力格：${G_FIRE_ID:-（一个都没有）}"
fi
G_FIRE_BEFORE=$(any_log | grep -ac 'god panel ')
note "  G 段点选前放火回执条数：$G_FIRE_BEFORE"
G_SEL_MARK=$(client_log | wc -l)
G_FIRE_SRV=$(server_log | wc -l)
G_FIRE_CLI=$(client_log | wc -l)
if [ -n "${G_FIRE_ID:-}" ]; then
  if probe_rects; then
    note "  G 段放火格屏幕矩形（探针 el=wb-god-cell:$G_FIRE_ID）：$(rect_of "wb-god-cell:$G_FIRE_ID" 2>/dev/null || echo '（读不到）')"
    # Item 363：背包开着时左键点面板里的能力格只选能力（并进入瞄准态），世界落点要等关掉背包后再点
    tap_elem "$G_FIRE_ID" "背包面板里的能力格 ${G_FIRE_ID#god-cell-}" noaim
  else
    note "  【失败】G 段 RECT 探针超时，拿不到背包面板能力格矩形，点不了"
  fi
else
  note "  【失败】背包面板里一个能力格都没读到，点不了"
fi
sleep 1
# 三处共用的选中态（Item 363）：点能力格后打一行 [god-select] 读数（id / group / source=panel / changed）
G_SEL_LINE=$(client_log | tail -n +$((G_SEL_MARK + 1)) | grep -a '\[god-select\]' | grep -a 'source=panel' | tail -1 | sed 's/^.*\[god-select\] //')
note "  G 段同步读数（点格之后 [god-select]）：${G_SEL_LINE:-（没打出来）}"
if printf '%s' "$G_SEL_LINE" | grep -q 'id=disaster\.fire' && printf '%s' "$G_SEL_LINE" | grep -q 'source=panel'; then
  note "PASS G 点能力格改了唯一选中态并打同步读数（${G_SEL_LINE}）"
else
  note "FAIL G 点能力格没有同步读数（${G_SEL_LINE:-空}）"
fi
if printf '%s' "$G_INFO" | grep -q '背包面板=开'; then
  G_STILL=$(god_info)
  if printf '%s' "$G_STILL" | grep -q '背包面板=开' && printf '%s' "$G_STILL" | grep -q '选中能力=disaster\.fire'; then
    note "PASS G 点选之后面板还开着（不用每点一次就重按 E），且选中能力同步成 disaster.fire"
  else
    note "FAIL G 点选之后面板关了 / 选中能力没同步（$G_STILL）"
  fi
fi
# 再按一次 E：关掉原版背包，上帝面板跟着撤下，鼠标回到原版手里
G_CLOSE_MARK=$(client_log | wc -l)
note "  [B] key E（第二次）返回=$(h_post "$B_PORT" /api/input/key '{"key":"E"}')"
for i in $(seq 1 40); do
  if client_log | tail -n +$((G_CLOSE_MARK + 1)) | grep -aq '\[god-panel\] close' \
     && client_log | tail -n +$((G_CLOSE_MARK + 1)) | grep -aq '\[god-panel\] mouse=regrab'; then
    break
  fi
  sleep 0.5
done
G_CLOSE=$(client_log | tail -n +$((G_CLOSE_MARK + 1)) | grep -a '\[god-panel\] close' | tail -1 | sed 's/^.*\[god-panel\] //')
G_REGRAB=$(client_log | tail -n +$((G_CLOSE_MARK + 1)) | grep -a '\[god-panel\] mouse=regrab' | tail -1 | sed 's/^.*\[god-panel\] //')
note "  G 段关面板日志：${G_CLOSE:-（没打出来）} / ${G_REGRAB:-（没打出来）}"
if [ -n "${G_CLOSE:-}" ]; then
  note "PASS G 再按一次 E 关掉了背包上的详细面板（[god-panel] close）"
else
  note "FAIL G 再按一次 E 没关掉背包上的详细面板"
fi
if printf '%s' "$G_REGRAB" | grep -q 'grabbed=true'; then
  note "PASS G 关掉之后鼠标回到原版手里（3D 段又能转视角了）"
else
  note "NOTE G 关掉之后鼠标没被抓回（${G_REGRAB:-无日志}；俯瞰段属正常）"
fi
G_CLOSED=$(god_info)
if printf '%s' "$G_CLOSED" | grep -q '背包面板=关'; then
  note "PASS G 面板读数里背包面板=关"
else
  note "FAIL G 面板读数里背包面板还是开（$G_CLOSED）"
fi
# 背包关掉、回到近景 3D：面板点能力格时进过瞄准态，此时在世界中心左键落点才真的执行
if [ -n "${G_FIRE_ID:-}" ]; then
  aim_land_if_armed "$G_FIRE_ID" "$G_SEL_MARK" || true
  wait_any 'god panel ' 60 || true
  sleep 1
fi
G_FIRE_LINE=$({ server_log | tail -n +$((G_FIRE_SRV + 1)); client_log | tail -n +$((G_FIRE_CLI + 1)); } | grep -a 'god panel ' | grep -a '→ ok=' | tail -1 | sed 's/^.*\[worldbox\] //')
note "  G 段点选回执（本次点选之后新落的那一行）：${G_FIRE_LINE:-（没有新回执）}"
G_FIRE_OK=$(printf '%s' "$G_FIRE_LINE" | grep -c 'ok=true' || true)
G_FIRE_MATCH=1
if [ "${G_FIRE_ID:-}" = "god-cell-disaster-fire" ]; then
  printf '%s' "$G_FIRE_LINE" | grep -q 'disaster\.fire' || G_FIRE_MATCH=0
fi
if [ -n "${G_FIRE_LINE:-}" ] && [ "${G_FIRE_OK:-0}" -ge 1 ] && [ "$G_FIRE_MATCH" -eq 1 ]; then
  note "PASS G 背包面板里点一下真的执行了（新回执 ok=true：$G_FIRE_LINE）"
else
  note "FAIL G 背包面板点击没产生 ok=true 的新回执（新回执=${G_FIRE_LINE:-空}；ok=true 条数=${G_FIRE_OK:-0}；点的是 $G_FIRE_ID）"
fi
# 关掉背包回到近景快捷栏：选中能力还是刚才那把火，快捷栏高亮跟着它（三处同步）
note "  G 段关背包后的选中能力：$(printf '%s' "$G_CLOSED" | grep -oE '选中能力=[^ ]+' | head -1)"
shot "god-detail-closed"
# ═══════════════════════════════════════════════════════════════════════════════
# C1 / C2 / C3（Item 247 重跑）：远景装饰层「进世界静止 / 灾窗排净 / 同会话重进保覆盖色」
# 252 把 /worldbox enter 改成异步重发后，「人站进沙盘」不再等于「装饰层已刷完」。
# 读数只认两处，不猜：
#   1) /worldbox far status 的 JSON —— 服务端会打一行 "[worldbox] far status: {…}"。
#      脚手架的 mc.runCommand 不回传命令文本，所以「判断是否静止」就认这一行日志。
#   2) frame_diff.py 对两张同机位 PNG 的逐像素差（只取 mean_abs_diff，不回看图）。
# 静止口径固定：pending==0 且 busy==false 才允许拍「应当一模一样」的两帧；
# 任一处时间证据拿不到就记「测不出」，绝不判过（门禁也照这个口径）。
far_status_line() { server_log | grep -a '\[worldbox\] far status: ' | tail -1; }
far_status_field() { # <key>
  server_log | grep -a '\[worldbox\] far status: ' | tail -1 \
    | grep -o "\"$1\":[^,}]*" | head -1 | cut -d: -f2- | tr -d ' "'
}
# 每轮**重新请求一次 status** 再取数：只读「最后一条匹配行」会让旧一轮的 fire=0 / idle 行冒充
# 这一轮。这里先记日志行号，只允许取请求之后新落的那一行（FAR_ROW）。
# 超时一律用**一个截止时刻**，不是「每轮重新给满额」：否则外层循环每转一圈都把内层的完整
# 超时再领一遍，整体等待时间 = 轮数 × 超时（判据以为 150 秒，实际能磨到几十分钟）。
far_deadline() { echo $(( $(date +%s) + $1 )); }
far_sample() { # <超时秒>：取一条「本轮新产生」的 far status；成功返回 0，内容进 FAR_ROW
  local deadline before
  deadline=$(far_deadline "$1")
  while [ "$(date +%s)" -lt "$deadline" ]; do
    before=$(server_log | wc -l)
    srv '/worldbox far status' >/dev/null 2>&1
    sleep 1
    FAR_ROW=$(server_log | tail -n +$((before + 1)) | grep -a '\[worldbox\] far status: ' | tail -1)
    [ -n "${FAR_ROW:-}" ] && return 0
  done
  return 1
}
far_row_field() { # <key> —— 从本轮那一条 far status 里抠字段
  printf '%s' "${FAR_ROW:-}" | grep -o "\"$1\":[^,}]*" | head -1 | cut -d: -f2- | tr -d ' "'
}
far_idle() { # <超时秒>：等 far status 里 pending=0 busy=false（总预算 $1 秒，内层不再各给一遍）
  local deadline
  deadline=$(far_deadline "$1")
  while [ "$(date +%s)" -lt "$deadline" ]; do
    if far_sample 10; then
      if [ "$(far_row_field pending)" = "0" ] && [ "$(far_row_field busy)" = "false" ]; then
        return 0
      fi
    fi
  done
  return 1
}
# 灾窗排净还差一步：火没烧完时，客户端火焰/烟雾粒子在冻结 tick 后仍会自己飘，
# 两张「应当一样」的帧会因此差出几个百分点。必须等 fire=0（火格清空、粒子散尽）再冻结拍帧。
# 火格数靠 /worldbox disaster status 打的服务端日志读，不猜。
disaster_field() { # <key> —— 读最近一行 [worldbox] disaster status: fire=… plague=…
  server_log | grep -a '\[worldbox\] disaster status: ' | tail -1     | grep -o "$1=[^ ]*" | head -1 | cut -d= -f2
}
# 同上：只读最后一条 disaster status 会让旧一轮的 fire=0 冒充这一轮，所以取请求之后的新行。
disaster_sample() { # <超时秒>：取一条本轮新产生的 disaster status；内容进 DIS_ROW
  local deadline before
  deadline=$(far_deadline "$1")
  while [ "$(date +%s)" -lt "$deadline" ]; do
    before=$(server_log | wc -l)
    srv '/worldbox disaster status' >/dev/null 2>&1
    sleep 1
    DIS_ROW=$(server_log | tail -n +$((before + 1)) | grep -a '\[worldbox\] disaster status: ' | tail -1)
    [ -n "${DIS_ROW:-}" ] && return 0
  done
  return 1
}
disaster_row_field() { # <key> —— 从本轮那一条 disaster status 里抠字段
  printf '%s' "${DIS_ROW:-}" | grep -o "$1=[^ ]*" | head -1 | cut -d= -f2
}
fire_idle() { # <超时秒>：轮询 disaster status，等到 fire=0（总预算 $1 秒）
  local deadline
  deadline=$(far_deadline "$1")
  while [ "$(date +%s)" -lt "$deadline" ]; do
    if disaster_sample 10; then
      if [ "$(disaster_row_field fire)" = "0" ]; then
        return 0
      fi
    fi
  done
  return 1
}
# 放火并确认**这一次命令之后新落的**放火回执：只等地一条 disaster fire: 行，上一轮的回执
# 会冒充这一轮（火其实没点着，后面照样能测出「排净」）。先记行号，只认之后新落的那一行。
ignite_fire() { # <x> <z> <半径> <超时秒>
  local mark deadline
  mark=$(server_log | wc -l)
  srv "/worldbox disaster at $1 $2 fire $3" >/dev/null 2>&1
  deadline=$(far_deadline "$4")
  while [ "$(date +%s)" -lt "$deadline" ]; do
    if server_log | tail -n +$((mark + 1)) | grep -aq '\[worldbox\] disaster fire:'; then
      return 0
    fi
    sleep 1
  done
  return 1
}
diff_mean() { # <a.png> <b.png> → stdout 只打数字；算不出来**返回非零**（原因走 stderr，不混进读数）
  # 旧写法算不出来时在 stdout 打 ERR:… 还 return 0，调用方拿 "ERR:…" 当 diff 去比大小，
  # awk 把 ERR 当 0 → 假绿（review #7）。现在读数只能是一个纯数字，否则这一段判不了。
  # 走 png_stats.py 的 --diff（纯标准库）。别用 frame_diff.py：它依赖 numpy，
  # 云端 runner 的 Python 没装 numpy，ImportError 被 2>/dev/null 吃掉后读数就永远是「测不出」。
  local out val
  if ! out=$(python3 "$STATS_PY" --diff "$1" "$2" 2>&1); then
    printf 'diff_mean 算不出（%s vs %s）：%s\n' "$1" "$2" "$(printf '%s' "$out" | head -1)" >&2
    return 1
  fi
  val=$(printf '%s' "$out" | sed -n 's/^mean_abs_diff=\([^ ]*\).*/\1/p')
  case "$val" in
    ''|*[!0-9.]*) printf 'diff_mean 读数不可解析（%s）：%s\n' "$1 vs $2" "$out" >&2; return 1 ;;
  esac
  printf '%s\n' "$val"
}
# 差分 + 记读数：成功返回 0 并把数字写进 _DM（失败时 _DM 为空，调用方必须判 _DM）。
diff_into() { # <变量名> <a.png> <b.png>
  local __v
  if __v=$(diff_mean "$2" "$3"); then printf -v "$1" '%s' "$__v"; return 0; fi
  printf -v "$1" '%s' ''
  return 1
}
overview_ready() { # 等客户端真的切到俯瞰段，并等切完的 300 ms 渐变落定
  # 别用「视角段=OVERVIEW」等：那行是面板读数被打印时才落盘的，命令生效后不一定再打。
  # 实测 run 49177980850：23:30:06 视角状态机已强制 overview、23:30:07 相机已俯瞰段钉死，
  # 但之后 client.log 再没有新的「视角段=」行，靠它等会白等 30 秒被误判成「没切到俯瞰段」。
  # 可靠信号是状态机自己的回话「视角状态机：强制 overview」——命令被接受就必打一条。
  local before after i=0
  before=$(client_log | grep -ac '视角状态机：强制 overview' || true)
  [ -n "$before" ] || before=0
  cli '/worldbox view force overview' >/dev/null
  # Item 409：旧场景默认假设面板摊开；显式钉住，断言不放宽。
  cli '/worldbox view godpin on' >/dev/null
  while [ "$i" -lt 30 ]; do
    after=$(client_log | grep -ac '视角状态机：强制 overview' || true)
    [ -n "$after" ] || after=0
    if [ "$after" -gt "$before" ]; then
      sleep 1   # 300 ms 渐变 + 一帧落定
      return 0
    fi
    sleep 1
    i=$((i + 1))
  done
  return 1
}
# 先把世界时间冻住，免得两帧之间 t 在走让天上颜色跟着变（像素差就不是「装饰层静止」了）
srv '/worldbox speed 0' >/dev/null 2>&1

echo "== C1 进入世界后两帧像素差 0 =="
if overview_ready; then
  # 时间证据①：本轮**新请求**到的 far status 行（不是上一轮残留的那一行）。
  C1_FAR_A=""
  if far_sample 30; then C1_FAR_A="$FAR_ROW"; note "  C1 时间证据① far status：$C1_FAR_A"; else note "  【失败】C1 请求 far status 没等到新行"; fi
  # G 段（E 详情面板）刚点过一把火：火焰是**客户端动画贴图**，/tick freeze 冻不住它，
  # 两帧差就是 0.68 而不是 0。跟 C2 同一口径：先等 fire=0、烟雾散完再冻。
  # 排净没确认就**不取帧、不判过**（review #3）：火焰没灭时那两帧不可能一样，测了也是废数。
  C1_DRAINED=0
  if fire_idle 150; then
    C1_DRAINED=1
    note "  C1 火已烧尽（fire=0），可以冻帧"
  else
    note "  【失败】C1 火 150 秒内没烧到 0（fire=$(disaster_field fire)），不拍帧"
  fi
  sleep 2
  C1_DIFF=""
  if [ "$C1_DRAINED" -eq 1 ] && [ -n "$C1_FAR_A" ] && far_idle 150; then
    if freeze_world; then
      if shot "c1-frame-a" && sleep 3 && shot "c1-frame-b"; then
        diff_into C1_DIFF "$OUT/c1-frame-a.png" "$OUT/c1-frame-b.png" || true
      fi
      thaw_world
      C1_FAR_B=""
      if far_sample 10; then C1_FAR_B="$FAR_ROW"; fi
      note "  C1 时间证据② far status：${C1_FAR_B:-（没有新 far status 行）}"
      note "  C1 冻结证据：${C_FREEZE_TXT:-没冻上}"
      note "  C1 两帧像素差 mean_abs_diff=${C1_DIFF:-测不出}"
      # 时间证据两条都得在：只有 diff=0 而 refreshes 读不到，就没法排除「世界一直冻着没动」。
      if [ -z "${C1_FAR_A:-}" ] || [ -z "${C1_FAR_B:-}" ]; then
        note "FAIL C1 时间证据不全（farA=${C1_FAR_A:-空}；farB=${C1_FAR_B:-空}），diff=${C1_DIFF:-测不出} 不能判过"
      elif [ -n "${C1_DIFF:-}" ] && [ "${THAW_BAD:-0}" -eq 0 ] && awk -v d="$C1_DIFF" 'BEGIN{exit !(d+0 < 0.01)}'; then
        note "PASS C1 冻住天气/时间后两帧像素差 0（冻结=${C_FREEZE_TXT:-没冻上}；diff=$C1_DIFF；farB refresh 已取到）"
      elif [ "${THAW_BAD:-0}" -ne 0 ]; then
        note "FAIL C1 解冻没确认（世界可能还冻着），diff=${C1_DIFF:-测不出} 不能判过"
      else
        note "FAIL C1 冻结后两帧像素差不成立（diff=${C1_DIFF:-测不出}；冻结=${C_FREEZE_TXT:-没冻上}；farA=${C1_FAR_A:-空}；farB=${C1_FAR_B:-空}）"
      fi
    else
      note "FAIL C1 世界冻结没确认（/tick freeze 等没回 ok），不能按『冻住了两帧一样』判过"
      thaw_world
    fi
  else
    note "FAIL C1 前提没达成（火排净=${C1_DRAINED}；farA=${C1_FAR_A:-空}；far_idle 未空闲），不拍静止帧、不判过"
  fi
else
  note "FAIL C1 没切到俯瞰段，不拍静止帧"
fi

echo "== C2 灾窗后排净、两帧像素差 0 =="
if overview_ready && [ -n "${CITY_X:-}" ] && [ -n "${CITY_Z:-}" ]; then
  C2_IGNITED=1
  if ignite_fire "$CITY_X" "$CITY_Z" 30 90; then
    note "  C2 放火回执已到（这次命令之后新落的那一行 [worldbox] disaster fire:）"
  else
    C2_IGNITED=0
    note "  【失败】C2 放火没拿到这次的回执（90 秒内没有新落 disaster fire: 行）：火可能根本没点着"
  fi
  # 等火烧完：火没灭就冻结，火焰/烟雾粒子在冻结 tick 后仍会自己飘，两帧必不一致。
  # 冻死 tick 前必须 fire=0，否则 C2 永远差着那几个百分点。排净没确认就不取帧、不判过。
  C2_DRAINED=0
  if fire_idle 150; then
    C2_DRAINED=1
    note "  C2 火已烧尽（fire=0），灾窗排净"
  else
    note "  【失败】C2 火 150 秒内没烧到 0（fire=$(disaster_field fire)），不拍帧"
  fi
  # 火格清空后烟雾粒子还会飘一两秒，多等一下再冻结，别让残余粒子算进两帧差。
  sleep 2
  # 灾窗内装饰层在重算，MIN_FLUSH_GAP_NANOS=1s 是最小重发间隔；
  # 必须等到 pending=0 busy=false 再拍「应当一样」的两帧，窗口内的差值一律不算数。
  C2_REF_A=""; C2_REF_B=""; C2_DIFF=""
  if [ "$C2_DRAINED" -eq 1 ] && far_idle 150; then
    # 冻结前的 refreshes：本轮新请求到的那一行（不是上一轮残留）
    if far_sample 10; then C2_REF_A=$(far_row_field refreshes); else note "  【失败】C2 冻结前 far status 没等到新行，refreshes 测不出"; fi
    if freeze_world; then
      if shot "c2-frame-a" && sleep 3 && shot "c2-frame-b"; then
        diff_into C2_DIFF "$OUT/c2-frame-a.png" "$OUT/c2-frame-b.png" || true
      fi
      thaw_world
      # 帧后**重新请求**一次 far status 取 refreshes（review #6：不许复用冻结前那条、也不读旧行）
      if far_sample 10; then C2_REF_B=$(far_row_field refreshes); else note "  【失败】C2 帧后 far status 没等到新行，refreshes 无法对比"; fi
      note "  C2 冻结证据：${C_FREEZE_TXT:-没冻上}"
      note "  C2 时间证据：refreshes ${C2_REF_A:-测不出}→${C2_REF_B:-测不出}；两帧像素差 mean_abs_diff=${C2_DIFF:-测不出}"
      if [ -z "${C2_DIFF:-}" ]; then
        note "FAIL C2 两帧像素差测不出（拍图或差分失败），不判过"
      elif [ "${C2_IGNITED:-0}" -ne 1 ]; then
        note "FAIL C2 放火回执没确认（火可能没点着），两帧差 diff=$C2_DIFF 不能当「灾窗排净」的证据"
      elif [ -z "${C2_REF_A:-}" ] || [ -z "${C2_REF_B:-}" ]; then
        note "FAIL C2 时间证据不全（refreshes ${C2_REF_A:-测不出}→${C2_REF_B:-测不出}），diff=$C2_DIFF 不能判过"
      elif [ "$C2_REF_A" != "$C2_REF_B" ]; then
        note "NOTE C2 两帧跨了装饰层重算窗口（refreshes $C2_REF_A→$C2_REF_B，diff=$C2_DIFF），按约定不判失败、记测不出"
      elif [ "${THAW_BAD:-0}" -ne 0 ]; then
        note "FAIL C2 解冻没确认（世界可能还冻着），diff=$C2_DIFF 不能判过"
      elif awk -v d="$C2_DIFF" 'BEGIN{exit !(d+0 < 0.01)}'; then
        note "PASS C2 灾窗排净并冻住后两帧像素差 0（diff=$C2_DIFF；refreshes=$C2_REF_A→$C2_REF_B）"
      else
        note "FAIL C2 灾窗排净后两帧仍不重合（refreshes ${C2_REF_A:-?}→${C2_REF_B:-?} 未变而 diff=$C2_DIFF）"
      fi
    else
      note "FAIL C2 世界冻结没确认（/tick freeze 等没回 ok），不能按『冻住了两帧一样』判过"
      thaw_world
    fi
  else
    note "FAIL C2 灾后等不到 far status 空闲（火排净=${C2_DRAINED}；pending=0 busy=false，超 150 秒），不判过"
  fi
else
  note "FAIL C2 没切到俯瞰段或没城市坐标，跳过灾窗静止判定"
fi

# 俯瞰相机的朝向锁在「进俯瞰那一刻玩家的 yaw」上（SandboxCameraController.enterOverview）。
# 一拍前不钉死这个 yaw，三张图就用不同的朝向：run 49469977208 里烧前/烧后是 yaw=0（前面某段锁的），
# 重进后玩家被 tp 设成 yaw=20 → 整块地形转了一点，逐像素差 30%（跟烧痕无关，kept-diff 被判红）。
# 所以每次拍之前都「先进近景 → tp 带朝向 → 再强制俯瞰」，让锁下来的 yaw 恒等于 20。
c3_cam_yaw() { # 读最近一次俯瞰锁定的 yaw（形如 yaw=20.0），读不到打空
  client_log | grep -a '沙盒相机锁定 yaw=' | tail -1 | sed -n 's/.*沙盒相机锁定 \(yaw=[0-9.-]*\).*/\1/p'
}
c3_pin_camera() { # 钉机位：进近景 → tp 带朝向 → 强制俯瞰。俯瞰没切回来就返回 1：机位不一样，三张图不可比。
  cli '/worldbox view force near' >/dev/null
  sleep 3
  srv "/execute as @a at @s run tp @s $CITY_X 130 $CITY_Z 20 55" >/dev/null 2>&1
  sleep 2
  if overview_ready; then
    return 0
  fi
  note "  【失败】C3 机位没钉住：强制俯瞰没生效（这一帧不是俯瞰画面，跟别的不一样，不能比）"
  return 1
}

echo "== C3 同会话重进首帧仍带烧痕覆盖色（reenterKeepsOverlay） =="
if [ -n "${CITY_X:-}" ] && [ -n "${CITY_Z:-}" ]; then
  # 烧点机位：相机摆在城市上方，保证烧痕落在画面里（同 A 段机位口径）
  C3_CAM1=""; C3_CAM2=""
  # 机位/段没钉住就整段作废：不能「记一条 note 照样拍」，那样拍出来的可能是近景画面，
  # 而 c3_cam_yaw 读的是**最近一条**锁朝向行，钉失败了也会读到上一次的 yaw=20.0 → 假绿。
  C3_SHOT=1
  C3_IGNITED=1
  overview_ready || { note "  【失败】C3 烧前没切到俯瞰段"; C3_SHOT=0; }
  c3_pin_camera || C3_SHOT=0
  C3_CAM1=$(c3_cam_yaw || true)
  note "  C3 烧前机位朝向锁定：${C3_CAM1:-（没读到锁朝向那行）}"
  # 三张图必须同机位、同世界时间才可比：每张都在「冻住 tick + 固定时间/天气」下拍，
  # 拍完立刻解冻（重进要 tick 才能重建远景网格）。
  C3_DRAINED=0
  if fire_idle 150; then C3_DRAINED=1; else note "  【失败】C3 烧前火没排净（fire=$(disaster_field fire)）"; fi
  if [ "$C3_DRAINED" -eq 1 ] && freeze_world; then
    shot_settled "c3-before" || C3_SHOT=0
    thaw_world
  else
    C3_SHOT=0
    note "  【失败】C3 烧前冻结没确认，三张图不可比"
    thaw_world
  fi
  if ignite_fire "$CITY_X" "$CITY_Z" 30 90; then
    note "  C3 放火回执已到（这次命令之后新落的那一行；烧痕覆盖色已进缓存）"
  else
    C3_IGNITED=0
    note "  【失败】C3 放火没拿到这次的回执（90 秒内没有新落 disaster fire: 行）：火可能根本没点着"
  fi
  C3_DRAINED=0
  if fire_idle 150; then C3_DRAINED=1; else note "  【失败】C3 烧后火没排净（fire=$(disaster_field fire)）"; fi
  # 火把地表换成 coal_block 之后，远景覆盖色缓存是「先作废、下一次重发才真读一格补回来」
  # （SandboxHeightmapSender.invalidateSurfaceOverrides + cachedOverrideId）。重进走
  # mapWithoutWorldReads 只抄缓存，所以**必须等缓存补完再冻结**：冻结会停 tick，
  # 补缓存的重发就再也不会发生，重进后那一片焦黑直接变回草地（run 49481149526 实测）。
  # 重发最小间隔 1s，这里给 10s 让作废后的那几轮重发跑完（run 49493966860 只给 5s 时
  # kept/absent 是 0.46，贴近判据 0.5 的边；缓存补得越完整这个比值越小），再等 far 空闲。
  C3_SETTLE_T0=""
  if far_sample 10; then C3_SETTLE_T0=$(far_row_field refreshes); fi
  sleep 10
  far_idle 150 || { note "  【失败】C3 烧后 far 一直没空闲：远景还在重算，这张图不算数"; C3_SHOT=0; }
  if far_sample 10; then
    note "  C3 烧后覆盖色缓存已补（far refreshes=${C3_SETTLE_T0:-?}→$(far_row_field refreshes) pending=$(far_row_field pending) busy=$(far_row_field busy)）"
  else
    note "  【失败】C3 烧后 far status 没等到新行，覆盖色缓存补没补测不出"
  fi
  if [ "$C3_DRAINED" -eq 1 ] && freeze_world; then
    shot_settled "c3-burned" || C3_SHOT=0
    thaw_world
  else
    C3_SHOT=0
    note "  【失败】C3 烧后冻结没确认，三张图不可比"
    thaw_world
  fi
  # 同会话重进：不重启服务端，覆盖色只从缓存抄（enter 走 mapWithoutWorldReads）。
  # leave / enter 都必须**玩家执行**：控制台跑时 getPlayer()==null，直接回「这条指令要玩家来执行」，
  # 什么也没发生（review #8）。所以两条都包 execute as @a，并各自确认真的生效。
  C3_LEAVED=0
  C3_LEAVE_R=$(h_post "$SRV_PORT" /api/call "{\"name\":\"mc.runCommand\",\"args\":{\"command\":\"$(vb_json_str '/execute as @a run worldbox leave')\"}}")
  note "  C3 离开沙盘回包：$C3_LEAVE_R"
  case "$C3_LEAVE_R" in *'"ok":true'*'count=1'*) C3_LEAVED=1 ;; esac
  [ "$C3_LEAVED" -eq 1 ] || note "  【失败】C3 leave 没确认（回包不是 ok:true + count=1，Alex 可能还在沙盘里）"
  sleep 3
  # 重进：要求 enter 之后客户端**新**打一条「远景网格建好」（历史里的旧行不算）。
  GRID_BEFORE=$(client_log | wc -l)
  C3_ENTER_R=$(h_post "$SRV_PORT" /api/call "{\"name\":\"mc.runCommand\",\"args\":{\"command\":\"$(vb_json_str '/execute as @a run worldbox enter')\"}}")
  note "  C3 进沙盘回包：$C3_ENTER_R"
  C3_ENTERED=0
  case "$C3_ENTER_R" in
    *'你已经在沙盘里了'*) note "  【失败】C3 enter 回的是「你已经在沙盘里了」：人没真离开，重进不成立" ;;
    *'"ok":true'*) C3_ENTERED=1 ;;
    *) note "  【失败】C3 enter 没回 ok:true" ;;
  esac
  C3_GRID_NEW=0
  if [ "$C3_ENTERED" -eq 1 ]; then
    for i in $(seq 1 90); do
      if client_log | tail -n +$((GRID_BEFORE + 1)) | grep -qa '远景网格建好'; then C3_GRID_NEW=1; break; fi
      sleep 1
    done
  fi
  if [ "$C3_GRID_NEW" -eq 1 ]; then
    note "  C3 重进后远景网格已重建（enter 之后新打的那一行）"
  else
    note "  【失败】C3 重进后没等到新的「远景网格建好」行（历史旧行不算）"
  fi
  far_idle 150 || { note "  【失败】C3 重进后 far 一直没空闲：远景还在重算，这张图不算数"; C3_SHOT=0; }
  c3_pin_camera || C3_SHOT=0
  C3_CAM2=$(c3_cam_yaw || true)
  note "  C3 重进后机位朝向锁定：${C3_CAM2:-（没读到锁朝向那行）}"
  if freeze_world; then
    shot_settled "c3-reenter-first" || C3_SHOT=0
    thaw_world
  else
    C3_SHOT=0
    note "  【失败】C3 重进后冻结没确认，三张图不可比"
    thaw_world
  fi
  C3_BURN_CHANGED=""; C3_DIFF_ABSENT=""; C3_DIFF_KEPT=""
  C3_MASK_PX=""; C3_MASK_SIGNAL=""; C3_MASK_KEPT=""; C3_MASK_ABSENT=""
  if [ "$C3_SHOT" -eq 1 ]; then
    diff_into C3_BURN_CHANGED "$OUT/c3-before.png" "$OUT/c3-burned.png" || true
    diff_into C3_DIFF_ABSENT "$OUT/c3-before.png" "$OUT/c3-reenter-first.png" || true
    diff_into C3_DIFF_KEPT "$OUT/c3-burned.png" "$OUT/c3-reenter-first.png" || true
    # 整图差分判不了「覆盖色抄没抄回来」：像素风着色器（调色板 + bayer 抖动 + 量化）会把
    # 很小的色差吸到不同档上，重进一次远景网格重建后整图就多出 4~5% 的杂乱差（事件日志面板、
    # 名牌、树梢），把火那点信号（整图 2%）盖掉。所以再算一份「只在火改过的像素上」的差分。
    C3_MASK_OUT=$(python3 "$HERE/fire_mask_diff.py" "$OUT/c3-before.png" "$OUT/c3-burned.png" "$OUT/c3-reenter-first.png" 2>&1) || C3_MASK_OUT=""
    C3_MASK_PX=$(printf '%s' "$C3_MASK_OUT" | sed -n 's/^mask_px=//p')
    C3_MASK_SIGNAL=$(printf '%s' "$C3_MASK_OUT" | sed -n 's/^on_mask_before_burned=//p')
    C3_MASK_KEPT=$(printf '%s' "$C3_MASK_OUT" | sed -n 's/^on_mask_burned_reenter=//p')
    C3_MASK_ABSENT=$(printf '%s' "$C3_MASK_OUT" | sed -n 's/^on_mask_before_reenter=//p')
  fi
  note "  C3 烧前 vs 烧后 mean_abs_diff=${C3_BURN_CHANGED:-测不出}（>0 表示这把火真改了画面）"
  note "  C3 烧前 vs 重进首帧 mean_abs_diff=${C3_DIFF_ABSENT:-测不出}（整图，只作参考：含抖动噪声）"
  note "  C3 烧后 vs 重进首帧 mean_abs_diff=${C3_DIFF_KEPT:-测不出}（整图，只作参考：含抖动噪声）"
  note "  C3 火痕像素数=${C3_MASK_PX:-测不出}（火改过的像素，阈值 20；判据要求 >=500 才说明火真落下印子）"
  note "  C3 火痕像素上 烧前 vs 烧后 mean_abs_diff=${C3_MASK_SIGNAL:-测不出}（火信号，越大越说明这一点真被火改了）"
  note "  C3 火痕像素上 烧后 vs 重进 mean_abs_diff=${C3_MASK_KEPT:-测不出}（覆盖色抄回来 → 应远小于下一行）"
  note "  C3 火痕像素上 烧前 vs 重进 mean_abs_diff=${C3_MASK_ABSENT:-测不出}（覆盖色丢了 → 会和上一行一样大）"
  # 判过要四条同时成立（review #9 的「三条」+ 只在火改过的像素上比，见 fire_mask_diff.py）。
  #   ① 火痕像素足够多，说明这把火真的在画面上落了印子，不是在测噪声；
  #   ② 火痕像素上的火信号够大，说明选出来的这批像素确实是被火改的；
  #   ③ 烧后 vs 重进 远小于 烧前 vs 重进 —— 覆盖色被抄回来了，而不是重进后跟烧前一模一样。
  # 不用再兜整图那条：三张图如果长得一样，火痕像素数会≈0，① 直接判不过，掩不住。
  # 只比「烧前 vs 重进」>0.01 的话，任何渲染抖动都能冒充「覆盖色保住了」。
  if [ -n "${C3_MASK_PX:-}" ] && [ -n "${C3_MASK_SIGNAL:-}" ] && [ -n "${C3_MASK_KEPT:-}" ] && [ -n "${C3_MASK_ABSENT:-}" ] \
     && awk -v n="$C3_MASK_PX" 'BEGIN{exit !(n+0 >= 500)}' \
     && awk -v s="$C3_MASK_SIGNAL" 'BEGIN{exit !(s+0 >= 30)}' \
     && awk -v k="$C3_MASK_KEPT" -v a="$C3_MASK_ABSENT" 'BEGIN{exit !(a+0 > 5 && k+0 <= a*0.5)}' \
     && [ "$C3_LEAVED" -eq 1 ] && [ "$C3_ENTERED" -eq 1 ] && [ "$C3_GRID_NEW" -eq 1 ] \
     && [ "${C3_CAM1:-}" = "yaw=20.0" ] && [ "${C3_CAM2:-}" = "yaw=20.0" ] \
     && [ "${C3_IGNITED:-0}" -eq 1 ] && [ "${THAW_BAD:-0}" -eq 0 ]; then
    note "PASS C3 同会话重进首帧仍带烧痕覆盖色（火痕像素=$C3_MASK_PX；火信号=$C3_MASK_SIGNAL；火痕上 烧后vs重进=$C3_MASK_KEPT 远小于 烧前vs重进=$C3_MASK_ABSENT；整图 kept-diff=$C3_DIFF_KEPT absent-diff=$C3_DIFF_ABSENT；烧前锁=${C3_CAM1}；重进锁=${C3_CAM2}）"
  else
    note "FAIL C3 重进覆盖色判定不成立（火痕像素=${C3_MASK_PX:-测不出}；火信号=${C3_MASK_SIGNAL:-测不出}；火痕上 烧后vs重进=${C3_MASK_KEPT:-测不出} 烧前vs重进=${C3_MASK_ABSENT:-测不出}；整图 kept-diff=${C3_DIFF_KEPT:-测不出} absent-diff=${C3_DIFF_ABSENT:-测不出}；burn-changed=${C3_BURN_CHANGED:-测不出}；离开=${C3_LEAVED:-0}；进入=${C3_ENTERED:-0}；新网格=${C3_GRID_NEW:-0}；烧前锁=${C3_CAM1:-没读到}；重进锁=${C3_CAM2:-没读到}；放火回执=${C3_IGNITED:-0}；解冻异常=${THAW_BAD:-0}）"
  fi
else
  note "FAIL C3 没切到俯瞰段或没城市坐标，跳过重进覆盖色判定"
fi


echo "== 读数汇总 =="
cat "$RESULT"
exit 0
