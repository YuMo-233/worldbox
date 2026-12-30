#!/usr/bin/env bash
set -euo pipefail
[[ ${VB_SCENE:?} == worldbox/descent758 && ${GITHUB_ACTIONS:-} == true ]]
[[ $(git rev-parse HEAD) == "$GITHUB_SHA" ]]
# 仅本场景后续步骤生效。原始日志和进程记录留在临时目录。
{
    echo "VB_RUN_LOG=$RUNNER_TEMP/descent758.log"
    echo "VB_PIDFILE=$RUNNER_TEMP/descent758.pid"
    echo "VB_JAVA_BEFORE=$RUNNER_TEMP/descent758.before"
} >> "$GITHUB_ENV"
bash ci/visual/scenario/worldbox/prep-yumoai.sh
./gradlew -I ci/visual/scenario/worldbox/descent758/probe.gradle descent758Jar --console=plain
test ! -e "$VB_RUN_DIR/mods/descent758.jar"
cp build/descent758/descent758.jar "$VB_RUN_DIR/mods/"
