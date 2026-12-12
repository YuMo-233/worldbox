#!/usr/bin/env bash
# Item 225 云端场景的运行时准备：发 yumoai 到 mavenLocal + 抄 options 基线。
#
# 跟 prep-item217-disaster.sh 完全同一套路（不碰版本/ref 口径，那些归 prep-yumoai.sh，
# 只管运行目录）。visual.yml 的 prep_script 在起客户端之前跑，这里没有世界可造 —— 造局在场景脚本里。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if [ -d yumoai-src ]; then
    echo "[prep-item225] yumoai-src 已在，跳过 prep-yumoai.sh"
else
    bash "$HERE/prep-yumoai.sh"
fi

mkdir -p "$VB_RUN_DIR/mods"
cp ci/visual/scenario/worldbox/options.txt "$VB_RUN_DIR/options.txt"
echo "[prep-item225] 运行目录："
echo "  VB_RUN_DIR=$VB_RUN_DIR"
ls -l "$VB_RUN_DIR/mods/" 2>/dev/null || true
grep -E '^(guiScale|renderDistance|particles|lang):' "$VB_RUN_DIR/options.txt"
