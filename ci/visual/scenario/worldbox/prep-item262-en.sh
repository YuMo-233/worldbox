#!/usr/bin/env bash
# item 262 云端场景的运行时准备：发 yumoai 到 mavenLocal（口径归 prep-yumoai.sh）+ 写 options 基线。
#
# 语言必须在这里定：options.txt 的 lang 只在客户端启动前生效，而 prep_script 跑在「构建调用方项目」
# 之前、且 reusable workflow 不给它传参数（scenario_args 只给场景脚本）。所以每种语言一份薄壳。
set -euo pipefail

HERE="ci/visual/scenario/worldbox"  # workflow 在仓库根调本脚本
LANG_CODE="en_us"

if [ -d yumoai-src ]; then
    echo "[prep-item262] yumoai-src 已在，跳过 prep-yumoai.sh"
else
    bash $HERE/prep-yumoai.sh
fi

mkdir -p $VB_RUN_DIR/mods
cp ci/visual/scenario/worldbox/options.txt $VB_RUN_DIR/options.txt

sed -i -e 's/^guiScale:.*/guiScale:1/' -e "s/^lang:.*/lang:$LANG_CODE/" $VB_RUN_DIR/options.txt
grep -qE '^lang:' $VB_RUN_DIR/options.txt || echo "lang:$LANG_CODE" >> $VB_RUN_DIR/options.txt
grep -qE '^guiScale:' $VB_RUN_DIR/options.txt || echo "guiScale:1" >> $VB_RUN_DIR/options.txt

echo "[prep-item262] VB_RUN_DIR=$VB_RUN_DIR lang=$LANG_CODE"
ls -l $VB_RUN_DIR/mods/ 2>/dev/null || true
grep -E '^(guiScale|renderDistance|particles|lang):' $VB_RUN_DIR/options.txt
