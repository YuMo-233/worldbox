#!/usr/bin/env python3
"""Item 397 读数：顶栏 .wb-status 与 6 枚 .wb-chip 的边框盒 + 计算样式。

只 attach status 页（路径含 status），按 DOM 顺序输出 chip1..chipN；另用 #cities / #armies
包围盒反查「城市」「军队」chip 在序列里的位置（不靠硬编码下标）。
stdout 每行 key=value，由 scenario.sh 落盘成读数文件。
"""
import importlib.util
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
AUI = os.path.join(HERE, "..", "..", "..", "aui_dom.py")
spec = importlib.util.spec_from_file_location("aui_dom", AUI)
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)

FIELDS = {
    "bg_color": "background-color",
    "bg_image": "background-image",
    "bg_size": "background-size",
    "bg_repeat": "background-repeat",
}


def css_map(ws, session, node):
    raw = ws.call("DOM.getComputedStyle", {"sessionId": session, "nodeId": node}).get("cssText", "")
    out = {}
    for part in raw.split(";"):
        if ":" in part:
            k, v = part.split(":", 1)
            out[k.strip()] = v.strip()
    return out


def border_box(ws, session, node):
    b = ws.call("DOM.getBoxModel", {"sessionId": session, "nodeId": node})["border"]
    return b["x"], b["y"], b["width"], b["height"]


def main():
    ws = mod.WS.connect()
    targets = ws.call("Target.list").get("targets") or []
    target = None
    for t in targets:
        if t.get("active") and "status" in (t.get("path") or ""):
            target = t
            break
    if target is None:
        print("ERROR no-active-status-document", file=sys.stderr)
        return 2
    session = ws.call("Target.attach", {"targetId": target["targetId"]})["sessionId"]

    def query_all(sel):
        return ws.call("DOM.queryAll", {"sessionId": session, "selector": sel}).get("nodeIds") or []

    def first(sel):
        ids = query_all(sel)
        return ids[0] if ids else None

    status = first(".wb-status")
    if status is None:
        print("ERROR no-wb-status", file=sys.stderr)
        return 2
    sx, sy, sw, sh = border_box(ws, session, status)
    scss = css_map(ws, session, status)
    print("status.box=%d %d %d %d" % (sx, sy, sw, sh))
    for key, prop in FIELDS.items():
        print("status.%s=%s" % (key, scss.get(prop, "")))

    chips = query_all(".wb-chip")
    print("chips.count=%d" % len(chips))
    boxes = {}
    for i, node in enumerate(chips, 1):
        x, y, w, h = border_box(ws, session, node)
        boxes[i] = (x, y, w, h)
        attrs = ws.call("DOM.getAttributes", {"sessionId": session, "nodeId": node}).get("attributes") or {}
        css = css_map(ws, session, node)
        txt = ws.call("DOM.getText", {"sessionId": session, "nodeId": node}).get("text", "")
        print("chip%d.id=%s" % (i, attrs.get("id", "")))
        print("chip%d.box=%d %d %d %d" % ((i,) + boxes[i]))
        for key, prop in FIELDS.items():
            print("chip%d.%s=%s" % (i, key, css.get(prop, "")))
        print("chip%d.text=%s" % (i, txt.strip().replace("\n", " ")))

    for label, sel in (("city", "#cities"), ("army", "#armies")):
        node = first(sel)
        if node is None:
            print("%s_chip=0" % label)
            continue
        x, y, w, h = border_box(ws, session, node)
        cx, cy = x + w / 2.0, y + h / 2.0
        hit = 0
        for i, (bx, by, bw, bh) in boxes.items():
            if bx <= cx <= bx + bw and by <= cy <= by + bh:
                hit = i
                break
        print("%s_chip=%d" % (label, hit))
    print("target.path=%s" % (target.get("path") or ""))
    return 0


if __name__ == "__main__":
    sys.exit(main())
