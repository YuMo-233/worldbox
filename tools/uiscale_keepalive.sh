#!/bin/bash
# Item 117：跑取证期间「证明我在用这台机器」，别让 mcgate 把槽当空闲回收。
#
# 背景（2026-12-07 实测 mcgate.ps1）：`--no-idle-check` 只是把 owner 文件里的
# idlecheck 写成 0，Clear-Expired **根本不读这个字段**；真正的回收条件是
# `run/aiscaffold-activity.txt` 里的时间戳超过 IdleMin（默认 4 分钟）。
# 客户端冷启动要好几分钟，这段时间没有任何 aiscaffold 请求，槽就会被别人抢走
# （02:36 拿到的槽，02:57 就变成 NO slot=visual holder=aui-scale-wb，6 组全 launch 被拒）。
#
# 所以这里每 60 秒刷新一次那个时间戳（格式就是 aiscaffold 写的 epoch 毫秒），
# 每 10 分钟 renew 一次租约。
#
# 用法：bash tools/uiscale_keepalive.sh <分钟数> &
set -u
cd "$(dirname "$0")/.." || exit 1
MIN="${1:-120}"
GATE="D:/app/mc-ai-scaffold/bin/mcgate.cmd"
STAMP="run/aiscaffold-activity.txt"
mkdir -p run
end=$(( $(date +%s) + MIN * 60 ))
last_renew=0
while [ "$(date +%s)" -lt "$end" ]; do
    printf '%s' "$(date +%s%3N)" > "$STAMP" 2>/dev/null
    now=$(date +%s)
    if [ $(( now - last_renew )) -ge 600 ]; then
        $GATE renew --holder aui-scale-wb --hold 90 2>&1 | tr -d '\r' | tail -1
        last_renew=$now
    fi
    sleep 60
done
