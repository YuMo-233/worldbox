#!/bin/bash
# Item 117：3 次客户端启动跑完 6 组「档位 × 窗口」取证（同档位合并进一个窗口列表，省重启）。
#   bash tools/uiscale_run_all.sh
# 门禁：G176 视口 / G177 不越界不互压 / G178 截图 / G180 日志视口。
# 跑完后可用 mcadb stop --project . 结束客户端。
set -u
cd "$(dirname "$0")/.." || exit 1

bash tools/uiscale_matrix.sh 1 1536x864 || echo "WARN s1 组失败"
bash tools/uiscale_matrix.sh 2 1536x864 854x480 1024x768 1280x548 || echo "WARN s2 组失败"
bash tools/uiscale_matrix.sh 3 1536x864 || echo "WARN s3 组失败"

echo "===== 6 组取证跑完 $(date +%H:%M:%S)"
PYTHONIOENCODING=utf-8 python tools/uiscale_summary.py
