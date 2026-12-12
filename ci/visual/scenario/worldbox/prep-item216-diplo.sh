#!/usr/bin/env bash
# item 216 外交面板：云端跑视觉场景之前的一次性准备。
#
# 只做一件事：把 worldbox 的下游依赖（com.yumo233:yumoai）发布进 mavenLocal ——
# build.gradle 拿它当 implementation，没发布就编译不过，场景根本起不来。
#
# 为什么单独一份而不是直接用 prep-yumoai.sh：本场景只用界面，不需要桩模型 / AI 引擎。
# 直接复用 prep-yumoai.sh，保证「yumoai 版本从 build.gradle 抠、ref 从 build.yml 取」
# 这条防回归口径只有一处实现（见 prep-yumoai.sh 头注释）。
#
# 环境变量（由 mc-ai-scaffold reusable workflow 传入）：VB_RUN_DIR / VB_OUT_DIR / VB_SHOT_DIR。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

echo "== item 216 准备：发布 yumoai（复用 prep-yumoai.sh 的版本口径） =="
bash "$HERE/prep-yumoai.sh"
echo "== item 216 准备完成 =="