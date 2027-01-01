#!/usr/bin/env bash
# 在独立测试世界拍摄。VB_REUSE_WORLD=1 仅用于已经进入沙盘的临时存档。
set -euo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
VB_SCENE_LIB_ONLY=1
source "$HERE/three-cities.sh"
source "$HERE/fx-common.sh"
if [[ ${VB_REUSE_WORLD:-0} != 1 ]]; then
    fx_enter_world "$WORLD" "$SEED"
    srv "/worldbox setup three $SEED"
    wait_server_idle
fi
vb_get /api/state | "$PY" -c 'import json,sys; assert json.load(sys.stdin)["player"]["dimension"] == "worldbox:sandbox"'
srv '/worldbox speed 0'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run weather clear'
fx_ui_hide
tp 512 155 512 180 90
set_surface() {
    local pos="$1 120 478" block="minecraft:$2" reply
    reply=$(vb_server_cmd "/execute in worldbox:sandbox if block $pos $block")
    if [[ $reply != *'"ok":true'* ]]; then
        reply=$(vb_server_cmd "/execute in worldbox:sandbox run setblock $pos $block")
    fi
    echo "$pos $block $reply"
    [[ $reply == *'"ok":true'* ]]
}
ores=(coal iron diamond copper gold lapis redstone emerald)
for i in "${!ores[@]}"; do
    set_surface "$((491 + i * 6))" "${ores[$i]}_ore"
done
animals=(sheep wolf boar rat locust bandit)
for i in "${!animals[@]}"; do
    srv "/worldbox sim creatures spawn ${animals[$i]} 1 $((496 + i * 6)) 492"
done
sleep 3
cli '/worldbox view residents on'
sleep 1
for frame in 1 2 3 4 5; do shot_valid "residents-$frame.png"; done
cli '/worldbox view residents off'
sleep 1
shot_valid without-residents.png
cli '/worldbox view residents on'
set_surface 503 air
sleep 2
shot_valid mined.png
set_surface 503 diamond_ore
sleep 2
shot_valid restored.png
