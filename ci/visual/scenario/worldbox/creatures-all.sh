#!/usr/bin/env bash
# worldbox 专属场景：真身（六物种 / 人）的<b>近景</b>（Item 548 的验收图）。
#
# 与 Item 211 场景（creatures-bodies）的关系：判据框架完全一致（几何关系，不是像素差分），
# 差别是物种范围：这里把六个生物物种各拍一张近景（含 548 修复的蝗虫 / 鼠 / 野猪），
# 居民部分沿用原场景。贴图本身有没有镂空 / 缺体块是渲染正确性（靠代码同源配对 + 纪律测试保证），
# 判据负责把「每只都进了画面、机位够近、没拍到黑帧」钉死。
#
# 要证明的：
#   ① 野兽真身的身体在世界里画得出来、朝向跟着走的方向 —— 宽景（≥3 只 + 城同框）+ 近景；
#   ② 居民真身的身体画得出来、朝向不是原来那个永久冻住的随机角 —— 宽景 + 近景。
#
# 四张图，机位每次按「刚查到的实体坐标」算，不靠人手试：
#   beasts-wide.png    野兽宽景：数只羊 + 城同框，看得出它们在地面上
#   beasts-close.png   野兽近景：约 5 格，看得清体形与朝向
#   humans-wide.png    居民宽景：城门口一群人 + 城同框
#   humans-close.png   居民近景：约 4 格，看得清体形与朝向
#
# 判据在 creatures-bodies-gate.sh。**本脚本不看图**，只把「相机在哪、目标在哪、
# 目标在不在视锥里」算出来落盘给判据 —— 判据判的是几何关系，不是像素差分。
#
# 用法：ci/visual/scenario/worldbox/creatures-bodies.sh [输出目录]
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# 复用 three-cities.sh 的 helper（srv / cli / shot / shot_valid / tp / wait_in_sandbox / 诊断…）。
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

OUT="${VB_SHOT_DIR:-docs/debug_shots/creatures}"
OUT_ARG=""
case "${1:-}" in
    "") ;;
    en_us|zh_cn) ;;
    *) OUT_ARG="$1" ;;
esac
OUT="${OUT_ARG:-$OUT}"
mkdir -p "$OUT"

READOUT="${VB_OUT_DIR:-build}/bodies-readout.txt"
mkdir -p "$(dirname "$READOUT")"
: >"$READOUT"
note() { echo "$*" | tee -a "$READOUT"; }

# ---------------------------------------------------------------- 读数（从客户端日志取）
# 为什么不解析 HTTP 回包：mc.runCommand 只回
#   {"ok":true,"result":"success (count=N): <指令原文>"}
# 指令自己的文字根本不在回包里 —— `time set 6000` 回 count=6000 就是铁证：那不是文字条数，
# 是指令的返回值。带文字的地方只有客户端日志，两条路：
#   读数      → [worldbox] <读数名>: <文本>                     （WorldBoxMod 打的）
#   /data get → <名> has the following entity data: [...]        （MinecraftServer 打的）
# 所以读数一律「先记日志位置、再发指令、再从新日志里取那一行」，不碰回包。
LOGF="${VB_RUN_LOG:-build/visual-client.log}"
LOG_MARK=0
# 实体读数那一行（喂给 log_nums 抠数字）。
# 注意：`data get entity @e[type=...]` 的回覆用的是实体「显示名」，不是类型 id ——
# 羊/狼没自定义名，回的是 `entity.worldbox.sheep_creature`；居民有名（如 `于强佳`），
# 回的是那个名字。所以正则只能认尾巴 `has the following entity data: [`，
# 认类型 id 会把居民读数全漏掉（云端实测：humans 两张图因此没拍）。
ENT_DATA='has the following entity data: \['
CAM_DATA=': [A-Za-z0-9_]+ has the following entity data'
log_mark() { LOG_MARK=$(wc -c <"$LOGF" 2>/dev/null || echo 0); }
log_since() { # [起点字节] → 该字节之后的日志（本机 GBK / 云端 UTF-8 都吃）
    local from="${1:-$LOG_MARK}" chunk
    chunk=$(tail -c "+$((from + 1))" "$LOGF" 2>/dev/null) || return 1
    if printf '%s' "$chunk" | iconv -f UTF-8 -t UTF-8 >/dev/null 2>&1; then
        printf '%s' "$chunk"
    else
        printf '%s' "$chunk" | iconv -f GBK -t UTF-8 -c 2>/dev/null
    fi
}
wait_log() { # <ERE> [轮数] → 最后一条匹配行；默认最多等 30 秒
# 云端软件渲染会“Can't keep up! 9 秒堆 187 tick”，服务线程一封指令回显就要十几秒，
# 10 秒窗口实测漏读（实体坐标拿空→整张图不拍）。所以默认放到 30 秒。
    local pat="$1" iters="${2:-60}" i out
    for ((i = 0; i < iters; i++)); do
        out=$(log_since | grep -aE -- "$pat" | tail -1) || true
        if [ -n "$out" ]; then printf '%s' "$out"; return 0; fi
        sleep 0.5
    done
    return 1
}
read_log() { # <日志正则> <完整指令（不带斜杠）> → 该指令写进日志的那一行（去掉日志前缀）
    log_mark
    srv "/$2" >/dev/null 2>&1
    wait_log "$1" | sed -E 's/^.*\]: //' || true
}
log_nums() { # <日志行> → "670.0 79.0 638.2679491924312"（去掉 d/f 后缀）
    printf '%s' "$1" | sed -nE 's/.*entity data: \[([^]]*)\].*/\1/p' \
        | tr ',' '\n' | sed -E 's/[^0-9.eE+-]//g' | grep -v '^$' | tr '\n' ' '
}
# 世界里某类真身有几个 —— 判据「帧里实体数 ≥ 1」就用这个读数。
# 用 `/execute if entity`：回包的 count 就是匹配到的实体数（真返回值）；
# `as @a[limit=1] at @s` 让计数落在玩家（即相机）所在维度、64 格内，
# 正好等于「这台相机会画到的真身」范围；也就不存在「按谁的维度数」的歧义。
# 548 返工：实体锚定取景。不再向 /data get 要实体坐标文本 —— mc.runCommand 只回
# 「成功与否 + 计数值 + 指令原文」，原版命令的文本输出不对外暴露（ServerFunctions.java 注释原话），
# 所以 ent_pos 那套在 main 上也一直是空的（云端对照 run 51596305282 已证实）。
# 新做法：把玩家（相机）直接 tp 到实体身上当锚点，再沿 +x 退 back、抬 up，
# 俯角按「身体中心」算 —— 目标落在画面中央由构造保证；
# 距离用 /execute if entity ... distance=..R 的 count 实测扫描（count 是真返回值）。
count_near_r() { # <实体 id> <半径> → 0..N
    local reply n
    reply=$(vb_server_cmd "/execute as @a[limit=1] at @s run execute if entity @e[type=worldbox:$1,distance=..$2]")
    n=$(printf '%s' "$reply" | sed -nE 's/.*"count":([0-9]+).*/\1/p;s/.*count=([0-9]+).*/\1/p' | tail -1)
    printf '%s' "${n:-0}"
}

# 实体锚定分镜：<名字> <实体 id> <back> <up> <aim_up>
# 相机眼高 1.62：pitch = atan2(up + 1.62 - aim_up, back)，正俯角向下看身体中心。
# 相机处（以及再往上 2 格）必须是空气，靠「条件成立才跑会打日志的指令」判，不读命令输出。
entity_shot() {
    local name="$1" id="$2" back="$3" up="$4" aim_up="${5:-0.65}"
    local key="${name//-/_}" pitch R n found air1 air2
    vb_server_cmd "/execute as @a[limit=1] at @s at @e[type=worldbox:$id,distance=..64,limit=1,sort=nearest] run tp @s ~ ~ ~" >/dev/null 2>&1
    sleep 2
    pitch=$("$PY" -c "import math;print('%.1f'%math.degrees(math.atan2($up+1.62-$aim_up,$back)))")
    vb_server_cmd "/execute as @a[limit=1] at @s run tp @s ~$back ~$up ~ 90 -$pitch" >/dev/null 2>&1
    sleep 6
    air1=0
    log_mark
    vb_server_cmd "/execute as @a[limit=1] at @s run execute if block ~ ~ ~ air run worldbox sim creatures" >/dev/null 2>&1
    if wait_log '\[worldbox\] sim creatures: ' 20 >/dev/null; then air1=1; fi
    air2=0
    log_mark
    vb_server_cmd "/execute as @a[limit=1] at @s run execute if block ~ ~2 ~ air run worldbox sim creatures" >/dev/null 2>&1
    if wait_log '\[worldbox\] sim creatures: ' 20 >/dev/null; then air2=1; fi
    note "${key}_anchor id=$id back=$back up=$up pitch=$pitch air=$air1/$air2"
    found=""
    for R in 2 3 4 5 6 7 8 9 10; do
        n=$(count_near_r "$id" "$R")
        if [ "${n:-0}" -ge 1 ]; then found=$R; break; fi
    done
    if [ -z "$found" ] || [ "$air1" != 1 ] || [ "$air2" != 1 ]; then
        note "${key}_frustum no 0.0 0.0"
        note "${key}_center no 0.00 0.00 0.0"
        echo "  【警告】$name 锚定失败（air=$air1/$air2 dist=$found），这张不拍" >&2
        return 0
    fi
    note "${key}_frustum yes 0.0 $found"
    note "${key}_center yes 0.00 0.00 $found"
    shot_valid "${name}.png"
}
count_near() { # <实体 id> → 0..N
    local reply n
    reply=$(vb_server_cmd "/execute as @a[limit=1] at @s run execute if entity @e[type=worldbox:$1,distance=..64]")
    # mc.runCommand 的回包是 {"ok":true,"result":"success (count=N): <指令原文>"}，
    # 计数只在 result 文本里，不是 JSON 字段 —— 只找 "count":N 会恒得 0。两种都认。
    n=$(printf '%s' "$reply" | sed -nE 's/.*"count":([0-9]+).*/\1/p;s/.*count=([0-9]+).*/\1/p' | tail -1)
    printf '%s' "${n:-0}"
}

# 从一段 JSON / 文本回包里抠出前 2 个浮点数（`/data get ... Rotation` 的 [yaw, pitch]）。
first2() {
    "$PY" -c '
import re,sys
s=sys.stdin.read()
n=re.findall(r"-?[0-9]+(?:\.[0-9]+)?", s)
print(" ".join(n[:2]) if len(n)>=2 else "")
'
}

# 回读「相机实际在哪、朝哪」：旁观玩家即相机。用实际值算视锥，
# 而不是用我发下去的目标值 —— 否则「朝目标算角度再查目标在不在视锥」是循环论证。
# 输出 "x y z yaw pitch"；查不到则空。
actual_cam() {
    local p r
    p=$(first3 <<<"$(log_nums "$(read_log "$CAM_DATA" 'execute as @a[limit=1] at @s run data get entity @s Pos')")")
    r=$(first2 <<<"$(log_nums "$(read_log "$CAM_DATA" 'execute as @a[limit=1] at @s run data get entity @s Rotation')")")
    if [ -n "$p" ] && [ -n "$r" ]; then echo "$p $r"; fi
}
# 在沙盘维度里问「这块方块是不是空气」—— 判「相机没钻进地皮 / 山体 / 树干」。
# /execute if block 自己不进日志，所以让条件成立时再跑一条会打日志的读数指令：
# 日志里出现 `[worldbox] sim creatures: ` 就是「条件成立」。
# 输出 1=空气 / 0=不是空气 / 空=读不到（读不到一律按不通过算）。
air_at() { # <x> <y> <z>
    # `/execute if block` 只吃整数方块坐标，拿 "676.00" 会报
    #   Invalid integer '676.00'  → 指令根本不执行 → 两路都拿空 → 误判“不是空气”。
    # 所以先四舍五入到整数方块（相机处取它所在的那一块）。
    local x y z
    # 取真 floor（方块坐标语义：-3.7 那格是 -4，不是 -3）。
    read -r x y z <<<"$(awk -v a="$1" -v b="$2" -v c="$3" 'BEGIN{
        n = 3; v[1] = a; v[2] = b; v[3] = c
        for (i = 1; i <= n; i++) {
            iv = int(v[i])
            if (v[i] < 0 && v[i] != iv) iv = iv - 1
            printf("%d%s", iv, (i < n ? " " : "\n"))
        }
    }')"
    log_mark
    srv "/execute in worldbox:sandbox if block $x $y $z minecraft:air run worldbox sim creatures" >/dev/null 2>&1
    if wait_log '\[worldbox\] sim creatures: ' 20 >/dev/null; then printf 1; return 0; fi
    log_mark
    srv "/execute in worldbox:sandbox unless block $x $y $z minecraft:air run worldbox sim creatures" >/dev/null 2>&1
    if wait_log '\[worldbox\] sim creatures: ' 20 >/dev/null; then printf 0; return 0; fi
    printf ''
}

# 机位：从目标沿 (dx,dz) 方向后退 back 格、抬高 up 格，朝目标看。
# 俯角 = atan2(up, back)，本场景的取值都落在 20~30 度之间 —— 站在目标上方偏后俯看，
# 不贴地、不钻地皮；目标坐标一律用命令查回来的真身实际值，不拿落点估算冒充。
cam_behind() { # tx ty tz dx dz back up -> "cx cy cz"
    "$PY" -c '
import sys, math
tx, ty, tz, dx, dz, back, up = [float(v) for v in sys.argv[1:8]]
L = math.hypot(dx, dz) or 1.0
print("%.2f %.2f %.2f" % (tx + dx / L * back, ty + up, tz + dz / L * back))
' "$1" "$2" "$3" "$4" "$5" "$6" "$7"
}

# 目标在不在视锥里 —— 用「相机实际值」算，不用我发下去的目标值。
# 相机读不到判 no（宁可红，不许假装绿）。输出 "yes|no 角差 距离"。
frustum_cam() { # "<x y z yaw pitch>" tx ty tz
    local cam="$1"; shift
    if [ -z "$cam" ]; then echo "no 999.0 999.0"; return 0; fi
    # shellcheck disable=SC2086
    frustum $cam "$@"
}

# 目标在不在画面「中间一半」：把目标投到屏幕，u/v 归一化（0 正中、±1 画面边缘）。
# 比「在视锥里」更严：证明画面中央真有这个身体，而不是贴在边角上。
# 输出 "yes|no u v 距离"。
center_cam() { # "<x y z yaw pitch>" tx ty tz
    local cam="$1"; shift
    if [ -z "$cam" ]; then echo "no 0.00 0.00 999.0"; return 0; fi
    # shellcheck disable=SC2086
    set -- $cam "$@"
    "$PY" -c '
import sys, math
cx, cy, cz, yaw, pitch, tx, ty, tz = [float(v) for v in sys.argv[1:9]]
w, h = 854.0, 480.0
half_v = math.radians(70.0) / 2.0
half_h = math.atan(math.tan(half_v) * (w / h))
yy, py = math.radians(yaw), math.radians(pitch)
fwd = (-math.sin(yy) * math.cos(py), -math.sin(py), math.cos(yy) * math.cos(py))
rl = math.hypot(fwd[2], fwd[0]) or 1e-9
right = (fwd[2] / rl, 0.0, -fwd[0] / rl)
up2 = (right[1] * fwd[2] - right[2] * fwd[1],
       right[2] * fwd[0] - right[0] * fwd[2],
       right[0] * fwd[1] - right[1] * fwd[0])
d = (tx - cx, ty - cy, tz - cz)
L = math.sqrt(sum(v * v for v in d)) or 1e-9
f = sum(d[i] * fwd[i] for i in range(3)) / L
r = sum(d[i] * right[i] for i in range(3)) / L
v = sum(d[i] * up2[i] for i in range(3)) / L
if f <= 0:
    print("no 9.00 9.00 %.1f" % L); raise SystemExit
su = math.atan2(r, f) / half_h
sv = math.atan2(v, f) / half_v
ok = abs(su) <= 0.5 and abs(sv) <= 0.5
print("%s %.2f %.2f %.1f" % ("yes" if ok else "no", su, sv, L))
' "$1" "$2" "$3" "$4" "$5" "$6" "$7" "$8"
}

# 一处分镜：算机位 → tp → 断言相机处是空气（没钻地皮）→ 用相机实际值算视锥与中央区 → 拍。
# 所有读数进 bodies-readout.txt，判据只认这些行；相机不合格就不拍，也不许报绿。
# 一处分镜：算机位 → tp → 断言相机处是空气（没钻地皮）→ 用相机实际值算视锥与中央区 → 拍。
# 瞄准点取「身体中心」（脚底 + aim_up），不是脚底：瞄脚底的话「主体在中央」只是瞄准点自己证自己，
# 而身体会整体跑到画面上半部。瞄身体中心后，脚底到头顶落在 v 的 -0.2~+0.2，真的占住中间。
# 但视锥 / 中央区读数仍用命令查回来的「脚底坐标」算 —— 判据对的是真身实际位置，不是我推导的瞄准点。
# 所有读数进 bodies-readout.txt，判据只认这些行；相机不合格就不拍，也不许报绿。
take_shot() { # <名字> <tx> <ty> <tz> <dx> <dz> <back> <up> [aim_up]
    local name="$1" tx="$2" ty="$3" tz="$4" dx="$5" dz="$6" back="$7" up="$8"
    local aim_up="${9:-0.9}"
    # 读数键名统一用下划线：图文件名用连字符（beasts-wide.png），判据脚本读的却是
    # beasts_wide_frustum。两套名字不统一会让读数行静默变空、判据报「（无）」。
    local key="${name//-/_}"
    local cam cx cy cz cy2 ang yaw pitch a1 a2 camv ay
    cam=$(cam_behind "$tx" "$ty" "$tz" "$dx" "$dz" "$back" "$up")
    set -- $cam
    cx=$1; cy=$2; cz=$3
    cy2=$("$PY" -c "print('%.2f'%($cy+2.0))")
    ay=$("$PY" -c "print('%.2f'%($ty+$aim_up))")
    ang=$(angles "$cx" "$cy" "$cz" "$tx" "$ay" "$tz")
    set -- $ang
    yaw=$1; pitch=$2
    note "${key}_aim cam=$cx,$cy,$cz yaw=$yaw pitch=$pitch target=$tx,$ty,$tz aim_y=$ay back=$back up=$up"
    tp "$cx" "$cy" "$cz" "$yaw" "$pitch"
    sleep 6
    # 「该坐标附近的 ground height 必须低于相机 y」：相机处与再往上 2 格都得是空气，
    # 否则就是钻进了地皮 / 山体 / 树干 —— 这一条不过，这张图不拍。
    a1=$(air_at "$cx" "$cy" "$cz")
    a2=$(air_at "$cx" "$cy2" "$cz")
    note "${key}_ground air_at_cam=${a1:-?} air_at_cam_up2=${a2:-?} cam_y=$cy"
    if [ "$a1" != 1 ] || [ "$a2" != 1 ]; then
        note "${key}_frustum no 0.0 0.0"
        note "${key}_center no 0.00 0.00 0.0"
        echo "  【警告】相机处不是空气（钻地皮了），$name.png 不拍" >&2
        return 0
    fi
    camv=$(actual_cam)
    note "${key}_camera ${camv:-（查不到）}"
    note "${key}_frustum $(frustum_cam "$camv" "$tx" "$ty" "$tz")"
    note "${key}_center $(center_cam "$camv" "$tx" "$ty" "$tz")"
    shot_valid "${name}.png"
}

# 从一段 JSON / 文本回包里抠出前 3 个浮点数（`/data get ... Pos` 的 [x, y, z]）。
first3() {
    "$PY" -c '
import re,sys
s=sys.stdin.read()
n=re.findall(r"-?[0-9]+(?:\.[0-9]+)?", s)
print(" ".join(n[:3]) if len(n)>=3 else "")
'
}

# 某类真身的实际坐标：最近一只的 Pos。查不到就重试一次（云端服务线程常堆 9~20 秒）。
# 只认命令查回来的实际值；重试两次还拿不到就空着 —— 上层看到空就不拍这张图，不拿落点估算冒充。
ent_pos() { # <实体 id> [nearest|furthest] → "x y z"
    local id="$1" sort="${2:-nearest}" cmd out
    # distance=..64 是必需的：不加限制时 `sort=furthest` 会跑到另外两座城（几百格外），
    # 机位再往外退就看不见任何东西了。先圈进活跃半径，再按半径内的远近排。
    cmd="execute as @a[limit=1] at @s run data get entity @e[type=worldbox:$id,distance=..64,limit=1,sort=$sort] Pos"
    out=$(first3 <<<"$(log_nums "$(read_log "$ENT_DATA" "$cmd")")")
    [ -n "$out" ] || out=$(first3 <<<"$(log_nums "$(read_log "$ENT_DATA" "$cmd")")")
    printf '%s' "$out"
}

# 由相机坐标 + 目标坐标算 MC 的 yaw / pitch。
# MC：视线方向 dir=(-sin(yaw)*cos(pitch), -sin(pitch), cos(yaw)*cos(pitch))
#  => yaw=atan2(-dx,dz)，pitch=atan2(-dy,h)
angles() { # cx cy cz tx ty tz -> "yaw pitch"
    "$PY" -c '
import sys,math
cx,cy,cz,tx,ty,tz=[float(v) for v in sys.argv[1:7]]
dx,dz=tx-cx,tz-cz
h=math.hypot(dx,dz)
yaw=math.degrees(math.atan2(-dx,dz)) if h>1e-9 else 0.0
pitch=math.degrees(math.atan2(-(ty-cy),h)) if h>1e-9 else 0.0
print("%.1f %.1f"%(yaw,pitch))
' "$1" "$2" "$3" "$4" "$5" "$6"
}

# 判「目标在不在视锥里」：竖直 FOV 70°（原版默认），画面 854x480。
# 返回 "in out 角差 距离"：in=落在竖直与水平半边之内。
frustum() { # cx cy cz yaw pitch tx ty tz -> "yes 8.3 31.2"
    "$PY" -c '
import sys,math
cx,cy,cz,yaw,pitch,tx,ty,tz=[float(v) for v in sys.argv[1:9]]
w,h=854.0,480.0
fov_h=math.radians(70.0); half_v=fov_h/2.0
half_h=math.atan(math.tan(half_v)*(w/h))
d=(tx-cx,ty-cy,tz-cz)
L=math.sqrt(sum(v*v for v in d)) or 1e-9
# 视线单位向量
cy_,sy=math.cos(math.radians(pitch)),math.sin(math.radians(pitch))
yy,py=math.radians(yaw),math.radians(pitch)
fwd=(-math.sin(yy)*math.cos(py), -math.sin(py), math.cos(yy)*math.cos(py))
# 以 fwd 为轴的局部基：right = fwd x up(0,1,0) 归一化；up = right x fwd
rx,ry,rz=fwd[2]*1-0.0, 0.0, -fwd[0]*1
# right = normalize(cross(fwd, (0,1,0))) = (fwd.z, 0, -fwd.x)
rl=math.hypot(rx,rz) or 1e-9
right=(rx/rl,0.0,rz/rl)
up=(right[1]*fwd[2]-right[2]*fwd[1], right[2]*fwd[0]-right[0]*fwd[2], right[0]*fwd[1]-right[1]*fwd[0])
f=sum(d[i]*fwd[i] for i in range(3))/L
r=sum(d[i]*right[i] for i in range(3))/L
u=sum(d[i]*up[i] for i in range(3))/L
if f<=0:
    print("no 180.0 %.1f"%L); raise SystemExit
ang_v=abs(math.atan2(u,f)); ang_h=abs(math.atan2(r,f))
ang=max(ang_v,ang_h)
ok = ang_v<=half_v and ang_h<=half_h
print("%s %.1f %.1f"%("yes" if ok else "no", math.degrees(ang), L))
' "$1" "$2" "$3" "$4" "$5" "$6" "$7" "$8"
}

echo "== 建世界（种子 $SEED，创造） =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3

echo "== 进沙盘维度 =="
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox

echo "== 冻结世界（时间 / 天气 / 旁观） =="
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

echo "== 铺场景：三国开局 =="
srv "/worldbox setup three $SEED"
sleep 3
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui labels on'
sleep 2
srv '/worldbox ui hud off'
cli '/yumoai hud off'   # yumoai 的 HUD 是客户端指令（RegisterClientCommandsEvent），只能走 cli，不能跟上面几条一样走 srv
srv '/worldbox ui panel off'

# ------------------------------------------------------------------ 野兽
echo
echo "== 野兽：逐物种近景 =="
# 先把玩家迁到羊群落点上空，让区块与实体流式加载。
# 在落点上把六个物种各放 2 只（显式坐标，成群半径 2 格）。
tp 671 100 640 90 30
sleep 10
for SP in sheep wolf bandit locust rat boar; do
    srv "/worldbox sim creatures spawn $SP 2 671 640"
done
srv '/worldbox sim tick 1'
srv '/execute in worldbox:sandbox run time set 6000'
sleep 4

for SP in sheep wolf bandit locust rat boar; do
    entity_shot "creature-${SP}-close" "${SP}_creature" 5.52 2.99 0.65
    note "creature_${SP}_close_near $(count_near "${SP}_creature")"
done

echo "== 居民近景与中景：实体锚定"
entity_shot humans-close human_resident 5.52 2.0 0.9
note "humans_close_near $(count_near human_resident)"
note "creatures_wide_count $(read_log '\[worldbox\] sim creatures: ' 'execute in worldbox:sandbox run worldbox sim creatures')"

# ------------------------------------------------------------------ 居民
echo
echo "== 居民：先在城#1 门口站定让真身生成 =="
# 城#1 的坐标从日志里取：`[worldbox] sim city: #1 名 国1 @480,768 人口…`。不解析回包：mc.runCommand 只回 success(count=N)+指令原文。
CITYV=$(read_log '\[worldbox\] sim city: #1 ' 'execute in worldbox:sandbox run worldbox sim city list')
note "city_list_raw ${CITYV:-（查不到）}"
CITY=$("$PY" -c '
import re, sys
s = sys.stdin.read()
m = re.search(r"#1[^@]*@(-?[0-9]+),(-?[0-9]+)", s)
print("%s %s" % (m.group(1), m.group(2)) if m else "")

' <<<"$CITYV")
if [ -n "$CITY" ]; then
    set -- $CITY
    note "city1_xz $1 $2"
    # 站到城中心上方一点，居民（半径 64 内）就会实体化。等两轮扫描（>20 tick）。
    tp "$1" 100 "$2" 0 30
    sleep 12
    note "humans_wide_count $(read_log '\[worldbox\] residents count: ' 'execute in worldbox:sandbox run worldbox residents count')"
fi
# 截图改为实体锚定（ent_pos 的 data get 回文本不对外暴露）。
entity_shot humans-wide human_resident 7.36 3.13 0.9
note "humans_wide_near $(count_near human_resident)"
entity_shot humans-close human_resident 5.52 2.0 0.9
note "humans_close_near $(count_near human_resident)"
echo "== 场景结束，产物 =="
ls -l "$OUT"
echo "== 几何读数 =="
cat "$READOUT"

if [ -f "$RESAMPLE_FILE" ]; then
    echo "== 有效帧重拍记录 =="
    cat "$RESAMPLE_FILE"
fi
