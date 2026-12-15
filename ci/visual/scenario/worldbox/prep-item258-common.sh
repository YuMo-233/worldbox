#!/usr/bin/env bash
# item 258 云端场景共用的运行时准备：发 yumoai 到 mavenLocal（口径归 prep-yumoai.sh）+ 写窗口/GUI 档位。
#
# 为什么窗口尺寸必须在这里钉死：options.txt 的 overrideWidth/Height 只管 MC 运行期窗口，
# NeoForge 早期显示窗（fml.toml 的 earlyWindow*）不写就会被它盖掉，实测见 wbov-overlay.sh。
# 所以两个口子一起写。
#
# 语言同理只在启动前生效：options.txt 的 lang 由这里写死 zh_cn（主人要看中文界面）。
# 本脚本不碰 prep-yumoai.sh 的版本/ref 口径。
set -euo pipefail

HERE="ci/visual/scenario/worldbox"  # workflow 在仓库根调本脚本
LANG_CODE="zh_cn"
W="${WB_PREP_W:?缺 WB_PREP_W}"
H="${WB_PREP_H:?缺 WB_PREP_H}"
SCALE="${WB_PREP_SCALE:?缺 WB_PREP_SCALE}"

if [ -d yumoai-src ]; then
    echo "[prep-item258] yumoai-src 已在，跳过 prep-yumoai.sh"
else
    bash $HERE/prep-yumoai.sh
fi

mkdir -p "$VB_RUN_DIR/mods"
OPTS="$VB_RUN_DIR/options.txt"
cp ci/visual/scenario/worldbox/options.txt "$OPTS"
sed -i -E "s/^guiScale:.*/guiScale:$SCALE/; s/^lang:.*/lang:$LANG_CODE/; s/^overrideWidth:.*/overrideWidth:$W/; s/^overrideHeight:.*/overrideHeight:$H/" "$OPTS"
grep -qE "^lang:" "$OPTS" || echo "lang:$LANG_CODE" >>"$OPTS"
grep -qE "^guiScale:" "$OPTS" || echo "guiScale:$SCALE" >>"$OPTS"
grep -qE "^overrideWidth:" "$OPTS" || echo "overrideWidth:$W" >>"$OPTS"
grep -qE "^overrideHeight:" "$OPTS" || echo "overrideHeight:$H" >>"$OPTS"

FML_CFG="$VB_RUN_DIR/config/fml.toml"
mkdir -p "$VB_RUN_DIR/config"
if [ -f "$FML_CFG" ]; then
    sed -i -E "s/^earlyWindowWidth[[:space:]]*=.*/earlyWindowWidth = $W/; s/^earlyWindowHeight[[:space:]]*=.*/earlyWindowHeight = $H/" "$FML_CFG"
    grep -q "^earlyWindowWidth" "$FML_CFG" || printf "earlyWindowWidth = %s\n" "$W" >>"$FML_CFG"
    grep -q "^earlyWindowHeight" "$FML_CFG" || printf "earlyWindowHeight = %s\n" "$H" >>"$FML_CFG"
else
    printf "earlyWindowWidth = %s\nearlyWindowHeight = %s\n" "$W" "$H" >"$FML_CFG"
fi

echo "[prep-item258] 窗口 ${W}x${H} / guiScale $SCALE / lang $LANG_CODE"
grep -E "^(guiScale|overrideWidth|overrideHeight|lang):" "$OPTS" | sed "s/^/    /"
grep -E "^earlyWindow(Width|Height)" "$FML_CFG" | sed "s/^/    /"
