#!/usr/bin/env bash
# worldbox 专属判据入口：G211-4~10 俯瞰段居民纸片 —— Item 526 起手搓纸片人形层已彻底删除，
# 本判据改判「快照层不再画人形」：俯瞰读数必须 纸片=0，且名册 / 实体仍在（人由真身渲染器 +
# FAR 像素点层负责，见 residents-near 场景的特写档）。
# 由 .github/workflows/visual.yml 的 gate_script 输入调用；环境 VB_OUT_DIR 由通用层备好。
set -euo pipefail
STRUCT="${VB_OUT_DIR:-build}/g211-struct.txt"

if [ ! -s "$STRUCT" ]; then
    echo "[526] ✗ 找不到读数：$STRUCT" >&2
    exit 1
fi
echo "[526] 读数：$STRUCT"

fail=0
RESSTAT=$(grep -a '居民 活跃=' "$STRUCT" | head -1 || true)
if ! printf '%s' "$RESSTAT" | grep -qaE '居民 活跃=[0-9]+ 近景=[0-9]+ 纸片=0 跳过=[0-9]+'; then
    echo "[526] ✗ 俯瞰统计行不是预期口径（纸片必须为 0）：${RESSTAT:-<MISSING>}" >&2
    fail=1
else
    echo "[526] ✓ 俯瞰统计行纸片=0（本层不画人形）"
fi

ACTIVE=$(printf '%s' "$RESSTAT" | grep -oaE '活跃=[0-9]+' | head -1 | cut -d= -f2 || true)
if [ -z "${ACTIVE:-}" ] || [ "${ACTIVE:-0}" -le 0 ] 2>/dev/null; then
    echo "[526] ✗ 俯瞰活跃人数为 0：名册没铺开，读数不能说明问题" >&2
    fail=1
else
    echo "[526] ✓ 俯瞰活跃人数=$ACTIVE"
fi

if ! grep -qa 'resident entity' "$STRUCT"; then
    echo "[526] ✗ 读数里没有居民实体行：画面里的人没有真实体来源" >&2
    fail=1
else
    echo "[526] ✓ 读数里有居民实体行（人由真实体渲染器画）"
fi

# 人形 quad 已删之后，人必须落在像素点层的图标点上（中 / 远 / 俯瞰各档「图标」位 >0）。
ICON=$(printf '%s' "$RESSTAT" | grep -oaE '图标=[0-9]+' | head -1 | cut -d= -f2 || true)
if [ -z "${ICON:-}" ]; then
    echo "[526] ✗ 俯瞰读数里没有图标数：中远段的人形 / 图标都没画，读数不能说明问题" >&2
    fail=1
elif [ "$ICON" -le 0 ] 2>/dev/null; then
    echo "[526] ✗ 俯瞰图标=0：人形 quad 删了却没接住，中远段画面没人" >&2
    fail=1
else
    echo "[526] ✓ 俯瞰图标点=$ICON（人形 quad 已删，图标点接棒）"
fi

if [ "$fail" -ne 0 ]; then
    echo "[526] 判据未通过" >&2
    exit 1
fi
echo "[526] 判据通过（像素层面的人工验收见 PR 描述）"
