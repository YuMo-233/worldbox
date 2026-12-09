#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""G269 真机回归：沙盘五页面开关 + 聊天「关闭」「发送」。

判定一律读**游戏状态与 AUI 调试服 DOM**，不看像素：

- 五页面 = `AuiHud` 的 status/selection 两份平面文档、`SelectionPanel` 的 panel、
  `EventLogPanel` 的 eventlog，以及它们随 `/worldbox ui hud|panel`、`/worldbox log`
  命令的增删。
- 聊天：`#ya-close` 点掉后 `Minecraft.screen` 回到 null；`#ya-input` 填字点
  `#ya-send` 后 `#ya-log` 里能看到这句话。

用法（客户端已起、已进沙盘）：

    python tools/g269_regression.py --port 25603

任何一条不成立都会打 FAIL 并以非零码退出，输出可直接抄进门禁读数。
"""
import argparse
import importlib.util
import json
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
_spec = importlib.util.spec_from_file_location("shots", os.path.join(HERE, "g264_photo_shots.py"))
shots = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(shots)

STATUS = "worldbox/hud/status.html"
SELECTION = "worldbox/hud/selection.html"
PANEL = "worldbox/hud/panel.html"
EVENTLOG = "worldbox/hud/eventlog.html"

RESULTS = []


def check(name, ok, detail=""):
    RESULTS.append((name, bool(ok), detail))
    print("%s %s%s" % ("PASS" if ok else "FAIL", name, ("  " + detail) if detail else ""))


def paths():
    try:
        return [t.get("path") for t in shots._targets() if t.get("active")]
    except SystemExit as exc:
        return ["<AUI 掉线：%s>" % exc]


def has(path):
    return path in paths()


def wait_for(fn, timeout=15.0, step=0.5):
    end = time.time() + timeout
    while time.time() < end:
        try:
            if fn():
                return True
        except SystemExit:
            pass
        time.sleep(step)
    try:
        return bool(fn())
    except SystemExit:
        return False


def command(text):
    res = shots.http("/api/clientcommand", {"command": text})
    print("  命令 %s -> %s" % (text, json.dumps(res, ensure_ascii=False)))


def wait_screen(gone=True, timeout=15.0):
    def ok():
        name = (shots.screen_state() or {}).get("name")
        return (not name) if gone else bool(name)
    return wait_for(ok, timeout)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=25603)
    ap.add_argument("--chat-key", default="V")
    args = ap.parse_args()
    shots.PORT = args.port
    shots.ensure_world(args)

    # ---- 五页面：全部打开 ----------------------------------------------------
    command("/worldbox ui hud on")
    command("/worldbox log on")
    check("status 页面在", wait_for(lambda: has(STATUS)), ",".join(paths()))
    check("selection 页面在", wait_for(lambda: has(SELECTION)))

    selected = 0
    for city in (1, 2, 3, 4):
        command("/worldbox ui select city:%d" % city)
        if wait_for(lambda: has(PANEL), timeout=6):
            selected = city
            break
    check("panel 页面在（选中城）", selected > 0, ("city:%d" % selected) if selected else "四座城都没选上")
    check("eventlog 页面在", wait_for(lambda: has(EVENTLOG)))

    # ---- HUD 关掉：四份文档全拆 ----------------------------------------------
    command("/worldbox ui hud off")
    gone = wait_for(lambda: not has(STATUS) and not has(SELECTION)
                    and not has(PANEL) and not has(EVENTLOG), timeout=20)
    check("hud off 后 status/selection/panel/eventlog 全拆", gone, ",".join(paths()))

    # ---- HUD 再打开：回来 ----------------------------------------------------
    command("/worldbox ui hud on")
    back = wait_for(lambda: has(STATUS) and has(SELECTION) and has(EVENTLOG), timeout=20)
    check("hud on 后 status/selection/eventlog 回来", back, ",".join(paths()))
    check("hud on 后 panel 回来", wait_for(lambda: has(PANEL), timeout=20))

    # ---- log 单开关 ----------------------------------------------------------
    command("/worldbox log off")
    check("log off 后 eventlog 拆", wait_for(lambda: not has(EVENTLOG), timeout=20), ",".join(paths()))
    command("/worldbox log on")
    check("log on 后 eventlog 回来", wait_for(lambda: has(EVENTLOG), timeout=20))

    # ---- panel 单开关 --------------------------------------------------------
    command("/worldbox ui panel off")
    check("panel off 后 panel 拆", wait_for(lambda: not has(PANEL), timeout=20), ",".join(paths()))
    command("/worldbox ui panel on")
    check("panel on 后 panel 回来", wait_for(lambda: has(PANEL), timeout=20))

    # ---- 聊天：关闭 ----------------------------------------------------------
    shots.step_open_chat(args)
    if not shots.chat_ready():
        check("聊天屏能打开", False)
        return finish()
    check("聊天屏能打开", True)
    shots.aui_click("#ya-close")
    closed = wait_screen(gone=True, timeout=15)
    check("点「关闭」后回到世界（screen 为空）", closed, json.dumps(shots.screen_state(), ensure_ascii=False)[:160])

    # ---- 聊天：发送 ----------------------------------------------------------
    shots.step_open_chat(args)
    text = "回归测试：文字消息 %d" % int(time.time() % 100000)
    shots.aui_fill("#ya-input", text)
    shots.aui_click("#ya-send")
    ok = wait_for(lambda: (shots.aui_text("#ya-log") or "").find(text) >= 0, timeout=20)
    check("点「发送」后消息进 #ya-log", ok, text)

    return finish()


def finish():
    bad = [r for r in RESULTS if not r[1]]
    print("----")
    print("G269：%d 条断言，%d 条不成立" % (len(RESULTS), len(bad)))
    if bad:
        for name, _ok, detail in bad:
            print("  FAIL %s  %s" % (name, detail))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
