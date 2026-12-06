#!/usr/bin/env bash
# PreToolUse(Bash) hook: 命令像是在操作 Minecraft 实例（mcadb / mcgate / mcadb 的 HTTP 接口 / 客户端输入）时，
# 提醒 AI 先读调试地图索引，避免凭记忆重复踩已知坑。
#
# 分级节流（既防刷屏、又防长对话里被淹没）：
#   - 首次命中：完整提醒
#   - 之后：距上次提醒 >= 15 分钟才给一行超短提醒，否则静默
#   - 压缩后由 reset.sh 清标记，下次重新走「首次完整提醒」
# 标记文件只存「上次提醒时间戳（epoch 秒）」。
# 输入：stdin JSON，如 {"session_id":"...","tool_name":"Bash","tool_input":{"command":"mcadb devices"}}

input=$(cat)

# 只对操作实例的命令触发（-i 忽略大小写）；构建/测试命令刻意不在其中
if ! printf '%s' "$input" | grep -qiE '\bmcadb\b|\bmcgate\b|/api/(call|clientcommand|instances|state)|client\.(tap|key|text|swipe|createWorld|enterWorld|leaveWorld)'; then
  exit 0
fi

# 取出 session_id（无 jq，用 grep/sed）；取不到则退化为全局单一标记
sid=$(printf '%s' "$input" | grep -oE '"session_id"[[:space:]]*:[[:space:]]*"[^"]*"' | head -1 | sed -E 's/.*"([^"]*)"$/\1/')
[ -z "$sid" ] && sid="nosession"

flag="${TMPDIR:-/tmp}/worldbox-debug-hint-${sid}"
now=$(date +%s)
WINDOW=900   # 15 分钟

if [ -e "$flag" ]; then
  last=$(cat "$flag" 2>/dev/null)
  case "$last" in ''|*[!0-9]*) last=0 ;; esac
  if [ $((now - last)) -lt $WINDOW ]; then
    exit 0   # 15 分钟内已提醒过，静默
  fi
  # 距上次 >= 15 分钟：更新标记，给一行超短提醒
  printf '%s' "$now" > "$flag" 2>/dev/null || true
  cat <<'JSON'
{"hookSpecificOutput":{"hookEventName":"PreToolUse","additionalContext":"📖 调试前先读 docs/debug_md/INDEX.md（已知坑 + 无人调试 SOP）。"}}
JSON
  exit 0
fi

# 首次：完整提醒
printf '%s' "$now" > "$flag" 2>/dev/null || true
cat <<'JSON'
{"hookSpecificOutput":{"hookEventName":"PreToolUse","additionalContext":"⚠ 这看起来是要操作 Minecraft 实例。动手前先读 `docs/debug_md/INDEX.md`（入口、受控边界、已知坑），再打开 `common_debug.md` / `sandbox_debug.md`；起客户端或 GameTest 前先取机器槽位（mcgate），完事释放。"}}
JSON
