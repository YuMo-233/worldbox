#!/usr/bin/env bash
# 通用「断言表判据」：读 $SP_GATE_FILE 这张 TSV，红绿只看 PASS/FAIL，
# 缺 $REQUIRED 里点名的条目也算失败（场景半途崩了不能算绿）。
#
# TSV 五列（场景脚本里 sp_check/sp_note 写）：编号<TAB>期望<TAB>实测<TAB>PASS|FAIL|INFO<TAB>备注
# 退出码 0 = 全绿，1 = 有 FAIL 或条目缺失；2 = 表都没产出。
set -uo pipefail
RESULT="${SP_GATE_FILE:-${VB_OUT_DIR:-build/cloud-sandbox}/assertions.tsv}"
OUT="${SP_GATE_RESULT:-${VB_OUT_DIR:-build/cloud-sandbox}/gate-verdict.txt}"
NAME="${GATE_NAME:-断言判据}"
OLD_IFS=$IFS

if [ ! -f "$RESULT" ]; then
    echo "【失败】场景没有产出断言表 $RESULT（场景脚本崩了/没写完）" >&2
    exit 2
fi

declare -A SEEN=()
P=0; F=0; I=0
{
    echo "# $NAME 判据原文（$RESULT）"
    echo '```tsv'
    cat "$RESULT"
    echo '```'
} >"$OUT"

while IFS=$'\t' read -r id want got verdict note; do
    [ -z "$id" ] && continue
    SEEN["$id"]=$verdict
    case "$verdict" in
        PASS) P=$((P + 1)) ;;
        FAIL) F=$((F + 1)) ;;
        INFO) I=$((I + 1)) ;;
    esac
done <"$RESULT"

MISSING=''
IFS=':'
for r in ${REQUIRED:-}; do
    v=${SEEN["$r"]:-}
    [ -z "$v" ] && MISSING="$MISSING $r"
done
IFS=$OLD_IFS

echo "== $NAME：$((P)) PASS / $F FAIL / $I INFO（表 $RESULT） =="
if [ -n "$MISSING" ]; then
    echo "【缺失（场景没跑到/崩了）：$MISSING" >&2
fi
IFS=':'
for r in ${REQUIRED:-}; do
    v=${SEEN["$r"]:-缺失}
    printf '  %-28s %s\n' "$r" "$v"
done
IFS=$OLD_IFS
cat "$OUT"

if [ "$F" -gt 0 ] || [ -n "$MISSING" ]; then
    echo "== $NAME：未通过 =="
    [ -n "${GITHUB_STEP_SUMMARY:-}" ] && {
        echo "### $NAME：未通过（$F FAIL，缺 ${MISSING# }）"
        echo '```tsv'
        cat "$RESULT"
        echo '```'
    } >>"$GITHUB_STEP_SUMMARY"
    exit 1
fi

echo "== $NAME：通过 =="
[ -n "${GITHUB_STEP_SUMMARY:-}" ] && {
    echo "### $NAME：通过（$P PASS / $F FAIL / $I INFO）"
    echo '```tsv'
    cat "$RESULT"
    echo '```'
} >>"$GITHUB_STEP_SUMMARY"
exit 0
