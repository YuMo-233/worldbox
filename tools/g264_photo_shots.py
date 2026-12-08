#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""G264-G268 真机取证脚本（拍照 / 标点）。

只在**真客户端**上跑：界面用 ApricityUI 自带外部调试服务器点（它按元素 rect 中心
合成 mousemove/mousedown/mouseup，绕开 GLFW 光标），世界里的左右键用**真实系统鼠标**
（PhotoPinClient 只认 NeoForge 的 MouseButton 事件，脚手架 AI 态的世界点击不发事件），
画面一律 `/api/screen/shot` 取真机帧。脚本不回看图片，只报路径、字节数与 PNG 尺寸。

用法（客户端已起、已进沙盘世界）：

    python tools/g264_photo_shots.py --port 25603 --out docs/debug_shots/photo all

分步排查时一截一截来：open-chat / shot 01 / photo-mode / shot 02 / shoot / shot 03 /
pin-mode / pin / shot 04。参数 `--tag` 换文件名后缀。
"""
import argparse
import ctypes
import json
import os
import struct
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from ctypes import wintypes

HERE = os.path.dirname(os.path.abspath(__file__))
PORT = 25603
WS_URL = "ws://127.0.0.1:25321/apricity"

user32 = ctypes.WinDLL("user32", use_last_error=True)
try:
    ctypes.windll.shcore.SetProcessDpiAwarenessContext(-4)
except Exception:
    try:
        user32.SetProcessDPIAware()
    except Exception:
        pass

SW_RESTORE = 4
GWL_STYLE = -16
WS_CAPTION = 0x00C00000
WS_EX_TOOLWINDOW = 0x00000080
MOUSEEVENTF_LEFTDOWN = 0x0002
MOUSEEVENTF_LEFTUP = 0x0004
MOUSEEVENTF_RIGHTDOWN = 0x0008
MOUSEEVENTF_RIGHTUP = 0x0010
MOUSEEVENTF_ABSOLUTE = 0x8000

# 注入用按钮 id（worldbox 注入到 yumoai 聊天输入行里的两个按钮）
PIN_BUTTON_ID = "wb-pin-button"
PHOTO_BUTTON_ID = "wb-photo-button"
CHAT_SEND_ID = "ya-send"
CHAT_INPUT_ID = "ya-input"


class RECT(ctypes.Structure):
    _fields_ = [("left", ctypes.c_long), ("top", ctypes.c_long),
                ("right", ctypes.c_long), ("bottom", ctypes.c_long)]


WNDENUMPROC = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
user32.EnumWindows.argtypes = [WNDENUMPROC, wintypes.LPARAM]
user32.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
user32.GetClientRect.argtypes = [wintypes.HWND, ctypes.POINTER(RECT)]
user32.ClientToScreen.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.POINT)]
user32.GetWindowLongW.argtypes = [wintypes.HWND, ctypes.c_int]
user32.SetCursorPos.argtypes = [ctypes.c_int, ctypes.c_int]
user32.mouse_event.argtypes = [wintypes.DWORD, wintypes.DWORD, wintypes.DWORD,
                               wintypes.DWORD, ctypes.c_void_p]
user32.GetSystemMetrics.argtypes = [ctypes.c_int]


# --------------------------------------------------------------------------- HTTP
def http(path, data=None, timeout=90):
    url = "http://127.0.0.1:%d%s" % (PORT, path)
    req = urllib.request.Request(url, data=json.dumps(data).encode() if data is not None else None)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            raw = r.read()
            try:
                return json.loads(raw.decode())
            except Exception:
                return {"ok": True, "raw": raw}
    except urllib.error.HTTPError as e:
        return {"ok": False, "error": "http_%d" % e.code, "body": e.read().decode(errors="replace")[:400]}
    except Exception as e:
        return {"ok": False, "error": repr(e)}


def health():
    r = http("/api/health", timeout=8)
    return r if r.get("ok") else None


def screen_state():
    return (http("/api/screen/state") or {}).get("result") or {}


def ui_tree():
    return (http("/api/screen/ui") or {}).get("result") or {}


# --------------------------------------------------------------------------- AUI 调试服务器
_ATTACHED = None


def _attach_once():
    """AUI 调试服务器的 DOM 命令要先挂一个 target；没挂就先挂上。"""
    global _ATTACHED
    if _ATTACHED is not None:
        return
    targets = aui_safe("Target.list")
    if not targets:
        raise SystemExit("AUI Target.list 没给任何目标")
    target = targets[0] if isinstance(targets, list) else targets
    _ATTACHED = target
    print("aui attach %s" % json.dumps(target, ensure_ascii=False)[:160])


def aui_safe(method, params=None, timeout=20):
    try:
        return aui(method, params, timeout)
    except SystemExit:
        return None


def aui(method, params=None, timeout=20):
    if method.startswith("DOM."):
        _attach_once()
    import websocket
    token = ""
    for candidate in (os.path.join(HERE, "..", "run", "apricity", "debug.json"),):
        if os.path.exists(candidate):
            with open(candidate, encoding="utf-8") as f:
                token = json.load(f).get("token", "")
    conn = websocket.create_connection(WS_URL + "?token=" + urllib.parse.quote(token), timeout=timeout)
    conn.send(json.dumps({"jsonrpc": "2.0", "id": 1, "method": method, "params": params or {}}))
    reply = json.loads(conn.recv())
    conn.close()
    if "error" in reply:
        raise SystemExit("AUI %s 失败：%s" % (method, json.dumps(reply["error"], ensure_ascii=False)))
    return reply.get("result")


def aui_query(selector):
    """按 id 找元素（AUI 的 DOM.query 用 CSS 选择器）。"""
    return aui("DOM.query", {"selector": selector})


def aui_click(selector):
    aui("DOM.click", {"selector": selector})
    print("aui click %s" % selector)


def aui_text(selector):
    return (aui("DOM.getText", {"selector": selector}) or {}).get("text")


def chat_ready():
    """当前界面是不是 yumoai 聊天屏：有 ya-input / ya-send 就算。"""
    doc = aui("DOM.query", {"selector": "#" + CHAT_SEND_ID})
    return bool(doc)


# --------------------------------------------------------------------------- 真机输入
def mc_window():
    found = []

    def cb(hwnd, _lp):
        buf = ctypes.create_unicode_buffer(512)
        user32.GetWindowTextW(hwnd, buf, 512)
        if "Minecraft" not in buf.value:
            return True
        if not (user32.GetWindowLongW(hwnd, GWL_STYLE) & WS_CAPTION):
            return True
        if user32.GetWindowLongW(hwnd, -20) & WS_EX_TOOLWINDOW:
            return True
        found.append(hwnd)
        return False

    user32.EnumWindows(WNDENUMPROC(cb), 0)
    return found[0] if found else 0


def window_geometry():
    hwnd = mc_window()
    if not hwnd:
        raise SystemExit("找不到 Minecraft 窗口")
    if user32.IsIconic(hwnd):
        user32.ShowWindow(hwnd, SW_RESTORE)
        time.sleep(0.6)
    cr = RECT()
    user32.GetClientRect(hwnd, ctypes.byref(cr))
    pt = wintypes.POINT(0, 0)
    user32.ClientToScreen(hwnd, ctypes.byref(pt))
    return {"hwnd": hwnd, "x": pt.x, "y": pt.y,
            "w": cr.right - cr.left, "h": cr.bottom - cr.top}


def focus_mc():
    hwnd = mc_window()
    for _ in range(15):
        if user32.GetForegroundWindow() == hwnd:
            return True
        user32.SetForegroundWindow(hwnd)
        time.sleep(0.12)
    return user32.GetForegroundWindow() == hwnd


def gui_to_screen(gui_x, gui_y):
    geo = window_geometry()
    state = screen_state()
    gw = state.get("width") or 0
    gh = state.get("height") or 0
    if not gw or not gh:
        raise SystemExit("拿不到 GUI 尺寸")
    return (int(round(geo["x"] + gui_x * geo["w"] / float(gw))),
            int(round(geo["y"] + gui_y * geo["h"] / float(gh))))


def _abs(x, y):
    sw = user32.GetSystemMetrics(0) or 1
    sh = user32.GetSystemMetrics(1) or 1
    return (int(round(x * 65535.0 / max(1, sw - 1))), int(round(y * 65535.0 / max(1, sh - 1))))


def real_click(gui_x, gui_y, right=False):
    """GUI 坐标 → 系统像素，移过去再按一次真键。"""
    if not focus_mc():
        print("warn: MC 没拿到前台，点击可能落到别的窗口")
    px, py = gui_to_screen(gui_x, gui_y)
    user32.SetCursorPos(px, py)
    time.sleep(0.25)
    down, up = ((MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP) if right
                else (MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP))
    ax, ay = _abs(px, py)
    user32.mouse_event(down | MOUSEEVENTF_ABSOLUTE, ax, ay, 0, None)
    time.sleep(0.05)
    user32.mouse_event(up | MOUSEEVENTF_ABSOLUTE, ax, ay, 0, None)
    time.sleep(0.20)
    cur = (http("/api/input/cursor") or {})
    print("%s gui=(%.1f,%.1f) -> screen=(%d,%d) cursor=%s grabbed=%s"
          % ("右键" if right else "左键", gui_x, gui_y, px, py,
             [cur.get("x"), cur.get("y")], cur.get("grabbed")))


def center_gui():
    state = screen_state()
    return (state.get("width", 427) / 2.0, state.get("height", 240) / 2.0)


# --------------------------------------------------------------------------- 截图
def shot(out_dir, name):
    url = "http://127.0.0.1:%d/api/screen/shot" % PORT
    with urllib.request.urlopen(url, timeout=120) as r:
        blob = r.read()
    os.makedirs(out_dir, exist_ok=True)
    path = os.path.join(out_dir, name)
    with open(path, "wb") as f:
        f.write(blob)
    size = (0, 0)
    if blob[:8] == b"\x89PNG\r\n\x1a\n":
        size = struct.unpack(">II", blob[16:24])
    print("shot %s  %d bytes  %dx%d" % (path, len(blob), size[0], size[1]))
    return path, len(blob), size


# --------------------------------------------------------------------------- 步骤
def ensure_world(args):
    h = health()
    if not h:
        raise SystemExit("客户端没起（/api/health 不通）")
    if h.get("world"):
        print("已在世界里")
        return
    http("/api/control", {"state": "ai"})
    print(http("/api/game/enter", {"world": args.world}))
    for _ in range(180):
        h = health()
        if h and h.get("world"):
            print("已进世界")
            return
        time.sleep(2)
    raise SystemExit("进世界超时")


def step_open_chat(args):
    if chat_ready():
        print("聊天屏已开")
        return
    http("/api/control", {"state": "ai"})
    print(http("/api/input/key", {"key": args.chat_key}))
    for _ in range(60):
        if chat_ready():
            print("聊天屏已开（%s）" % args.chat_key)
            return
        time.sleep(0.5)
    raise SystemExit("聊天屏没开：检查 %s 热键是否被改" % args.chat_key)


def check_buttons():
    for bid in (PIN_BUTTON_ID, PHOTO_BUTTON_ID):
        el = aui("DOM.query", {"selector": "#" + bid})
        if not el:
            raise SystemExit("聊天屏里没有 #%s（worldbox 注入失败？看游戏日志）" % bid)
    print("两个按钮都在：%s / %s" % (PIN_BUTTON_ID, PHOTO_BUTTON_ID))


def step_shot01(args):
    step_open_chat(args)
    check_buttons()
    shot(args.out, "01-chat-buttons%s.png" % args.tag)


def step_photo_mode(args):
    step_open_chat(args)
    check_buttons()
    aui_click("#" + PHOTO_BUTTON_ID)
    time.sleep(1.0)
    state = screen_state()
    print("当前界面：%s（应为 null，取景框在世界里）" % state.get("name"))
    shot(args.out, "02-photo-mode%s.png" % args.tag)


def step_shoot(args):
    """拍照模式里左键：真实鼠标，走 NeoForge 事件，worldbox 自己处理。"""
    http("/api/control", {"state": "human"})
    x, y = center_gui()
    real_click(x, y)
    for _ in range(60):
        state = screen_state()
        if state.get("name") and "ApricityScreen" in str(state.get("name")):
            print("拍照后聊天屏已自动打开：%s" % state.get("name"))
            return
        time.sleep(0.5)
    print("warn: 没有自动回聊天屏（当前 %s）" % screen_state().get("name"))


def step_shot03(args):
    shot(args.out, "03-photo-reply%s.png" % args.tag)


def step_pin_mode(args):
    step_open_chat(args)
    check_buttons()
    aui_click("#" + PIN_BUTTON_ID)
    time.sleep(1.0)
    http("/api/control", {"state": "human"})
    x, y = center_gui()
    real_click(x, y)          # 落点
    time.sleep(0.5)
    real_click(x, y, right=True)   # 右键退出，坐标句预填进输入框
    for _ in range(30):
        if chat_ready():
            break
        time.sleep(0.5)
    print("输入框里的预填：%s" % aui_text("#" + CHAT_INPUT_ID))


def step_shot04(args):
    shot(args.out, "04-pin%s.png" % args.tag)


STEPS = {
    "ensure-world": ensure_world,
    "open-chat": step_open_chat,
    "shot01": step_shot01,
    "photo-mode": step_photo_mode,
    "shoot": step_shoot,
    "shot02": lambda a: shot(a.out, "02-photo-mode%s.png" % a.tag),
    "shot03": step_shot03,
    "pin-mode": step_pin_mode,
    "shot04": step_shot04,
}


def main():
    global PORT
    parser = argparse.ArgumentParser()
    parser.add_argument("steps", nargs="+", help="all 或 %s" % " ".join(STEPS))
    parser.add_argument("--port", type=int, default=PORT)
    parser.add_argument("--out", default=os.path.join("docs", "debug_shots", "photo"))
    parser.add_argument("--world", default="scaffold")
    parser.add_argument("--chat-key", default="V")
    parser.add_argument("--tag", default="")
    args = parser.parse_args()
    PORT = args.port

    todo = []
    for name in args.steps:
        if name == "all":
            todo = ["ensure-world", "shot01", "photo-mode", "shoot", "shot03", "pin-mode", "shot04"]
            break
        if name == "shot02":
            todo.append("shot02")
        elif name in STEPS:
            todo.append(name)
        else:
            raise SystemExit("未知步骤 %s（可选：all %s）" % (name, " ".join(STEPS)))
    for name in todo:
        print("\n=== %s ===" % name)
        STEPS[name](args)
    return 0


if __name__ == "__main__":
    sys.exit(main())
