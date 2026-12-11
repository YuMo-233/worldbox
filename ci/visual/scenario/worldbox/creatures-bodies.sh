#!/usr/bin/env bash
# worldbox 专属场景：真身（人 / 兽）的<b>体态与朝向</b>（Item 211 的验收图）。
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
    p=$(first3 <<<"$(vb_server_cmd '/data get entity @a[limit=1] Pos')")
    r=$(first2 <<<"$(vb_server_cmd '/data get entity @a[limit=1] Rotation')")
    if [ -n "$p" ] && [ -n "$r" ]; then echo "$p $r"; fi
}

# 用「相机实际值」判目标在不在视锥里，输出 "yes|no 角差 距离"。
# 相机读不到 → 判 no（宁可红，不许假装绿）。
frustum_actual() { # tx ty tz
    local tx="$1" ty="$2" tz="$3" cam
    cam=$(actual_cam)
    if [ -z "$cam" ]; then echo "no 999.0 999.0"; return; fi
    # shellcheck disable=SC2086
    set -- $cam
    frustum "$1" "$2" "$3" "$4" "$5" "$tx" "$ty" "$tz"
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
srv '/worldbox ui panel off'

# ------------------------------------------------------------------ 野兽
echo
echo "== 野兽：宽景 =="
# 先把玩家挪到城#1 那一带的空地上空，让区块与实体流式加载。
tp 700 100 620 55 27
sleep 10
# 在相机前方约 35 格的地面上放 6 只羊、2 只狼（显式坐标，落点确定）。
srv '/worldbox sim creatures spawn sheep 6 671 640'
srv '/worldbox sim creatures spawn wolf 2 671 640'
srv '/worldbox sim tick 1'
srv '/execute in worldbox:sandbox run time set 6000'
sleep 4

# 查一只羊的实际坐标 => 地面 Y 与落点。
BPOS=$(first3 <<<"$(vb_server_cmd '/data get entity @e[type=worldbox:sheep_creature,limit=1,sort=nearest] Pos')")
note "beast_pos ${BPOS:-（查不到）}"
if [ -z "$BPOS" ]; then
    # 兜底：用落点附近的地面高度估算，至少把相机放到能看见地面的地方。
    note "beast_pos_fallback 671 68 640"
    BPOS="671 68 640"
fi
set -- $BPOS
BX=$1; BY=$2; BZ=$3
# 相机后退 45 格、只抬高 10 格：俯仰 ~12.5°，羊群（近、低）和城（远、近地平线）
# 才落在同一张图里。抬太高会变成「俯拍羊群」，城被挤出画面顶部。
CAMY=$("$PY" -c "print('%.1f'%($BY+10.0))")
# 相机站在羊群「后方」：沿 yaw≈56（城#1 方向）反着退。
CAMXZ=$("$PY" -c '
import sys,math
bx,bz=float(sys.argv[1]),float(sys.argv[2])
yaw=math.radians(56.0)
fx,fz=-math.sin(yaw),math.cos(yaw)   # yaw56 的前方（朝城#1）
print("%.1f %.1f"%(bx-fx*45.0, bz-fz*45.0))
' "$BX" "$BZ")
set -- $CAMXZ
CX=$1; CZ=$2
ANG=$(angles "$CX" "$CAMY" "$CZ" "$BX" "$BY" "$BZ")
set -- $ANG
CYAW=$1; CPITCH=$2
note "beasts_wide_aim cam=$CX,$CAMY,$CZ yaw=$CYAW pitch=$CPITCH target=$BX,$BY,$BZ"
tp "$CX" "$CAMY" "$CZ" "$CYAW" "$CPITCH"
sleep 8
FR=$(frustum_actual "$BX" "$BY" "$BZ")
note "beasts_wide_frustum $FR"
note "beasts_wide_count $(vb_server_cmd '/worldbox sim creatures')"
shot_valid beasts-wide.png

echo
echo "== 野兽：近景 =="
# 贴着最近一只羊看：相机站在它一旁 5 格、抬高 2 格。
BPOS2=$(first3 <<<"$(vb_server_cmd '/data get entity @e[type=worldbox:sheep_creature,limit=1,sort=nearest] Pos')")
[ -n "$BPOS2" ] || BPOS2="$BX $BY $BZ"
set -- $BPOS2
BX2=$1; BY2=$2; BZ2=$3
NCAM=$("$PY" -c '
import sys,math
bx,by,bz=[float(v) for v in sys.argv[1:4]]
# 站在羊的 +X 侧 5 格、抬高 2 格，朝 -X 看
print("%.1f %.1f %.1f"%(bx+5.0, by+2.0, bz))
' "$BX2" "$BY2" "$BZ2")
set -- $NCAM
NX=$1; NY=$2; NZ=$3
NANG=$(angles "$NX" "$NY" "$NZ" "$BX2" "$("$PY" -c "print('%.1f'%($BY2+0.9))")" "$BZ2")
set -- $NANG
NYAW=$1; NPITCH=$2
note "beasts_close_aim cam=$NX,$NY,$NZ yaw=$NYAW pitch=$NPITCH target=$BX2,$BY2,$BZ2"
tp "$NX" "$NY" "$NZ" "$NYAW" "$NPITCH"
sleep 6
FR2=$(frustum_actual "$BX2" "$BY2" "$BZ2")
note "beasts_close_frustum $FR2"
note "beasts_close_aim_cam $(actual_cam)"
shot_valid beasts-close.png

# ------------------------------------------------------------------ 居民
echo
echo "== 居民：先在城#1 门口站定让真身生成 =="
# 城#1 的坐标从游戏里查（/worldbox sim city list 每行形如「#1 名 国1 @x,z 人口…」），
# 比翻日志稳：日志编码/格式随平台变，游戏回包是结构化的。
CITYLIST=$(vb_server_cmd '/worldbox sim city list')
note "city_list_raw $CITYLIST"
# 从回包里抠 #1 那行的 @x,z。
CITY=$("$PY" -c '
import re,sys
s=sys.stdin.read()
m=re.search(r"#1\b[^@]*@(-?[0-9]+),(-?[0-9]+)", s)
print("%s %s"%(m.group(1),m.group(2)) if m else "")
' <<<"$CITYLIST")
if [ -z "$CITY" ]; then
    echo "  【警告】查不到城#1 坐标，退到城#1 附近固定点" >&2
    CITY="480 769"
fi
set -- $CITY
CTX=$1; CTZ=$2
note "city1_xz $CTX $CTZ"
# 站到城中心上方一点，居民（半径 64 内）就会实体化。等两轮扫描（>20 tick）。
tp "$CTX" 100 "$CTZ" 0 30
sleep 12
note "humans_count_raw $(vb_server_cmd '/worldbox residents count')"
HPOS=$(first3 <<<"$(vb_server_cmd '/data get entity @e[type=worldbox:human_resident,limit=1,sort=nearest] Pos')")
note "human_pos ${HPOS:-（查不到）}"
if [ -z "$HPOS" ]; then
    note "humans_wide_frustum no 0.0 0.0"
    note "humans_close_frustum no 0.0 0.0"
else
    set -- $HPOS
    HX=$1; HY=$2; HZ=$3
    # 宽景：退到居民后方 26 格、抬高 14 格，朝居民看（城在他们身后自然同框）。
    WCAM=$("$PY" -c '
import sys,math
hx,hy,hz=[float(v) for v in sys.argv[1:4]]
# 相机放在城中心那一侧的反方向：从居民朝远离城中心的方向退
cx,cz=float(sys.argv[4]),float(sys.argv[5])
dx,dz=hx-cx,hz-cz
L=math.hypot(dx,dz) or 1.0
dx,dz=dx/L,dz/L
print("%.1f %.1f %.1f"%(hx+dx*26.0, hy+14.0, hz+dz*26.0))
' "$HX" "$HY" "$HZ" "$CTX" "$CTZ")
    set -- $WCAM
    WX=$1; WY=$2; WZ=$3
    WANG=$(angles "$WX" "$WY" "$WZ" "$HX" "$HY" "$HZ")
    set -- $WANG
    WYAW=$1; WPITCH=$2
    note "humans_wide_aim cam=$WX,$WY,$WZ yaw=$WYAW pitch=$WPITCH target=$HX,$HY,$HZ"
    tp "$WX" "$WY" "$WZ" "$WYAW" "$WPITCH"
    sleep 8
    note "humans_wide_frustum $(frustum_actual "$HX" "$HY" "$HZ")"
    note "humans_wide_count $(vb_server_cmd '/worldbox residents count')"
    shot_valid humans-wide.png

    # 近景：站到这个人 +X 侧 4 格、抬高 1.6 格。
    set -- $HPOS
    HX=$1; HY=$2; HZ=$3
    HCAM=$("$PY" -c 'import sys; hx,hy,hz=[float(v) for v in sys.argv[1:4]]; print("%.1f %.1f %.1f"%(hx+4.0,hy+1.6,hz))' "$HX" "$HY" "$HZ")
    set -- $HCAM
    HNX=$1; HNY=$2; HNZ=$3
    HANG=$(angles "$HNX" "$HNY" "$HNZ" "$HX" "$("$PY" -c "print('%.1f'%($HY+1.0))")" "$HZ")
    set -- $HANG
    HYAW=$1; HPITCH=$2
    note "humans_close_aim cam=$HNX,$HNY,$HNZ yaw=$HYAW pitch=$HPITCH target=$HX,$HY,$HZ"
    tp "$HNX" "$HNY" "$HNZ" "$HYAW" "$HPITCH"
    sleep 6
    note "humans_close_frustum $(frustum_actual "$HX" "$HY" "$HZ")"
    shot_valid humans-close.png
fi

echo "== 场景结束，产物 =="
ls -l "$OUT"
echo "== 几何读数 =="
cat "$READOUT"

if [ -f "$RESAMPLE_FILE" ]; then
    echo "== 有效帧重拍记录 =="
    cat "$RESAMPLE_FILE"
fi
