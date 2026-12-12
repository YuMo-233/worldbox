#!/usr/bin/env bash
# worldbox 专属：A3 居民行为层判据（ADR 0023 验收口径第 1 条）。
# 被 visual.yml 的薄壳通过 mc-ai-scaffold reusable workflow（gate_script 输入）调用；
# 环境由通用层备好：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR。
# 只出数字与结论，不判红绿（spike 期靠 exit 0 避免门禁码打断整步）。
mkdir -p "${VB_OUT_DIR}"
set +e
: >"${VB_OUT_DIR}/a3-gate.txt"
{
    echo '### A3 居民行为层判据（位置/朝向/求职轨迹，真实命令回执）'
    echo '```'
    python3 "$(dirname "${BASH_SOURCE[0]}")/a3_behaviour_gate.py" \
        --dir "$VB_SHOT_DIR" \
        --struct "${VB_OUT_DIR}/a3-behaviour-struct.txt"
    echo '```'
} | tee "${VB_OUT_DIR}/a3-gate.txt"
cat "${VB_OUT_DIR}/a3-gate.txt" >>"$GITHUB_STEP_SUMMARY"
exit 0
