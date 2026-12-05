#!/bin/bash
# G65：同一机位、四个 yaw 各拍一张（俯瞰强制档，pitch=90），存 docs/debug_shots/<prefix>-<yaw>.png。
# 用法: tools/g65_sprites_shoot.sh <x> <y> <z> <outname-prefix> [aiscaffold-port]
set -u
PORT="${5:-25620}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
x=$1; y=$2; z=$3; prefix=$4
api="http://127.0.0.1:$PORT/api"
call() { curl -s --ssl-no-revoke --max-time 10 -X POST -H "Content-Type: application/json" -d "{\"name\":\"$1\",\"args\":$2}" "$api/call" >/dev/null; }
chat() { call client.text "{\"text\":\"$1\"}"; call client.key '{"key":"ENTER"}'; sleep 0.6; }

call client.command '{"command":"/gamemode spectator"}'
chat "/worldbox view force overview"
sleep 1
for yaw in 0 90 180 270; do
  for i in 1 2 3; do call client.command "{\"command\":\"/tp @s $x $y $z $yaw 90\"}"; sleep 0.04; done
  sleep 1.2
  curl -s --ssl-no-revoke "$api/state" | python -c "import sys,json;p=json.load(sys.stdin)['player'];print('cam',p['x'],p['y'],p['z'],'yaw',p['yaw'],'pitch',p['pitch'])"
  curl -s --ssl-no-revoke -o "$ROOT/docs/debug_shots/$prefix-$yaw.png" "$api/screen/shot"
  python -c "from PIL import Image;im=Image.open(r'$ROOT/docs/debug_shots/$prefix-$yaw.png');print('saved $prefix-$yaw',im.size)"
done
chat "/worldbox view force auto"
