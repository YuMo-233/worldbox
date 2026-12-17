#!/usr/bin/env bash
# 场景语言（i18n）统一入口。
#
# visual.yml 把 lang 输入当**第一个场景参数**传给场景脚本（en_us|zh_cn，默认 zh_cn）。
# Minecraft 只在启动时读一次 run/options.txt 的 lang 行，所以：
#   - 客户端还没起（或由后面的场景自己起）：启动前把 lang 行写好；
#   - 客户端已经在跑且语言变了：写完 options.txt 后重启客户端。
# 不认的裸参数（输出目录等）照旧由场景脚本自己处理；这里只认 en_us|zh_cn，缺省按 zh_cn。
#
# 用法：
#   . "$HERE/lang.sh"          # 或按脚本自身路径 source
#   vb_apply_scene_lang "${1:-}"  # 解析 + 写 options.txt；语言变了且客户端在跑就重启
#   LANG_CODE="$(vb_lang_code "${1:-}")"  # 只要解析结果（场景自己做 options 切换时用）

VB_DEFAULT_LANG="${VB_DEFAULT_LANG:-zh_cn}"

vb_lang_code() {
    case "${1:-}" in
        en_us|zh_cn) printf '%s' "$1" ;;
        *) printf '%s' "$VB_DEFAULT_LANG" ;;
    esac
}

vb_read_options_lang() {
    local opt="${1:-${VB_RUN_DIR:-run}}/options.txt"
    [ -f "$opt" ] && sed -n 's/^lang:[[:space:]]*//p' "$opt" | head -1 | tr -d '\r'
    return 0
}

# vb_set_options_lang <lang> [run_dir]：只改 options.txt 的 lang 行；文件不存在则以仓库基线 options.txt 打底。
vb_set_options_lang() {
    local lang="$1" dir="${2:-${VB_RUN_DIR:-run}}" opt base here
    here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
    opt="$dir/options.txt"
    base="${VB_OPTIONS_BASELINE:-$here/options.txt}"
    mkdir -p "$dir"
    [ -f "$opt" ] || cp "$base" "$opt" 2>/dev/null || true
    if grep -q '^lang:' "$opt" 2>/dev/null; then
        sed -i -E "s/^lang:.*/lang:$lang/" "$opt"
    else
        printf 'lang:%s\n' "$lang" >>"$opt"
    fi
    return 0
}

# 客户端在跑时重启它让新的 lang 生效；没在跑（本机或场景自己起客户端）就只写 options.txt。
vb_restart_client_for_lang() {
    local lang="${1:-$VB_DEFAULT_LANG}" lib="${VB_LIB_DIR:-}" port="${VB_PORT:-25599}" i
    if [ -z "$lib" ] || [ ! -f "$lib/client.sh" ]; then
        echo "  [lang] 没有 VB_LIB_DIR/client.sh：options.txt 已写 lang=$lang，下次启动客户端生效"
        return 0
    fi
    if ! curl -fsS --max-time 3 "http://127.0.0.1:${port}/api/health" 2>/dev/null | grep -q '"client":true'; then
        echo "  [lang] 客户端未在跑：options.txt 已写 lang=$lang，启动时生效"
        return 0
    fi
    echo "  [lang] 客户端已在跑，重启让 lang=$lang 生效（MC 只在启动时读 options.txt）"
    # client.sh stop 在 VB_XVFB_PID 非空时会把 Xvfb 一起杀掉，重启必须先在当前 shell unset。
    unset VB_XVFB_PID
    bash "$lib/client.sh" stop >/dev/null 2>&1 || true
    sleep 2
    bash "$lib/client.sh" start || { echo "【警告】语言切换重启客户端失败（lang=$lang），见 client.log" >&2; return 0; }
    for i in $(seq 1 180); do
        if curl -fsS --max-time 3 "http://127.0.0.1:${port}/api/health" 2>/dev/null | grep -q '"client":true'; then
            echo "  [lang] 客户端已就绪（lang=$lang）"
            return 0
        fi
        sleep 1
    done
    echo "【警告】重启后 180 秒内客户端未就绪（lang=$lang）" >&2
    return 0
}

# vb_apply_scene_lang <arg> [run_dir]：场景入口调用。
# - arg 只认 en_us|zh_cn，其它（空、输出目录等裸参数）一律按默认 zh_cn；
# - 把 lang 写进 <run_dir>/options.txt；
# - 原来就有 lang 行且与目标不同、客户端又在跑时才重启（没起客户端的场景只写不重启）。
vb_apply_scene_lang() {
    local arg="${1:-}" dir="${2:-${VB_RUN_DIR:-run}}" lang old
    lang="$(vb_lang_code "$arg")"
    old="$(vb_read_options_lang "$dir")"
    echo "== 场景语言：$lang（$dir/options.txt 原 lang=${old:-无}） =="
    vb_set_options_lang "$lang" "$dir"
    if [ -n "$old" ] && [ "$old" != "$lang" ]; then
        vb_restart_client_for_lang "$lang"
    fi
    return 0
}
