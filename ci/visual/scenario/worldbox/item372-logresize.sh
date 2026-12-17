#!/usr/bin/env bash
# Item 372 e5002 事件日志面板高度可拖 —— 外层薄壳，正本在 item372-logresize/scenario.sh
exec bash "$(cd "$(dirname "$0")" && pwd)/../item372-logresize/scenario.sh" "$@"
