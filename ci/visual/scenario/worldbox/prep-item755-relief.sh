#!/usr/bin/env bash
set -euo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export WB_PREP_W=854 WB_PREP_H=480 WB_PREP_SCALE=3
bash "$HERE/prep-item258-common.sh"
sed -i 's/^fullscreen:.*/fullscreen:false/' "$VB_RUN_DIR/options.txt"
cat >"$VB_RUN_DIR/config/apricityui_config.toml" <<'EOF'
[debug]
remoteDebug = true
EOF
cat >"$VB_RUN_DIR/config/yumoai-client.toml" <<'EOF'
[engine]
autoStart = false
EOF
