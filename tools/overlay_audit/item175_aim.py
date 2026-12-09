#!/usr/bin/env python3
"""Item 175 取证调机位：把一块城市名牌的屏幕矩形挪进 #eventlog 面板矩形里。

判据要「面板矩形里压着一个完整的名牌」才算数，而名牌落在哪由相机决定，所以这里做小闭环：
相机 XYZ 固定不动（保住固定机位可比性），只转 yaw/pitch，按名牌诊断日志里**实测的**屏幕矩形增益
（每度 yaw/pitch 让牌移多少 GUI 像素）迭代，直到有一块牌整块落进面板矩形。

只依赖标准库；日志编码 UTF-8 / GBK 都认（本机日志是 GBK，云端是 UTF-8）。
产物：调机位结论 JSON（面板矩形、落进面板的那块牌、机位、增益），供 item175_gate.py 消费。
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import time
import urllib.request

DIAG_MARK = "名牌诊断"
# 只读日志尾部：一轮建局下来客户端日志能有几十 MB，每 2 秒整份重读会把调机位拖到几分钟。
TAIL_BYTES = 512 * 1024
PLATE_RE = re.compile(r"#(\d+) (城|军) ([0-9]+)/([0-9]+) ([0-9]+)x([0-9]+)")
CAM_RE = re.compile(r"相机\s*(-?\d+)/(-?\d+)/(-?\d+)\s*俯仰\s*(-?\d+)")
SCALE_RE = re.compile(r"guiScale=(\d+)")
PANEL_RE = re.compile(
    r"RECT doc=(\S+) el=#eventlog x=(-?[0-9.]+) y=(-?[0-9.]+) w=([0-9.]+) h=([0-9.]+)"
)


def decode(raw: bytes) -> str:
    for enc in ("utf-8", "gbk"):
        try:
            return raw.decode(enc)
        except UnicodeDecodeError:
            continue
    return raw.decode("utf-8", "ignore")


def read_log(path: str) -> tuple[str | None, str | None]:
    """最后一条带牌矩形的诊断，和最后一条诊断（带相机坐标）。

    只读文件尾巴：客户端日志跑完一轮建局能有几十 MB，整份重读会把调机位拖慢。
    """
    try:
        with open(path, "rb") as fh:
            fh.seek(0, 2)
            size = fh.tell()
            fh.seek(max(0, size - TAIL_BYTES))
            text = decode(fh.read())
    except OSError:
        return None, None
    lines = [ln for ln in text.splitlines() if DIAG_MARK in ln]
    if not lines:
        return None, None
    with_rects = [ln for ln in lines if PLATE_RE.search(ln)]
    return (with_rects[-1] if with_rects else None), lines[-1]


def plates(line: str | None) -> list[dict]:
    if not line:
        return []
    out = []
    for idx, kind, left, top, width, height in PLATE_RE.findall(line):
        out.append(
            {
                "index": int(idx),
                "kind": kind,
                "left": float(left),
                "top": float(top),
                "w": float(width),
                "h": float(height),
            }
        )
    for p in out:
        p["cx"] = p["left"] + p["w"] / 2.0
        p["cy"] = p["top"] + p["h"] / 2.0
    return out


def panel_of(rect_path: str) -> dict:
    with open(rect_path, "rb") as fh:
        text = decode(fh.read())
    blocks = text.split("RECT-BEGIN")
    block = next((b for b in reversed(blocks) if "#eventlog" in b), blocks[-1] if blocks else "")
    scale = 1
    match = SCALE_RE.search(block)
    if match:
        scale = int(match.group(1))
    for doc, x, y, w, h in PANEL_RE.findall(block):
        if doc.endswith("eventlog.html"):
            return {
                "x": float(x),
                "y": float(y),
                "w": float(w),
                "h": float(h),
                "cx": float(x) + float(w) / 2.0,
                "cy": float(y) + float(h) / 2.0,
                "guiScale": scale,
            }
    raise SystemExit(f"{rect_path} 里没有 #eventlog 面板矩形")


def send_tp(host: str, cam: list[float], yaw: float, pitch: float) -> dict:
    command = "/execute as @a at @s run tp @s {} {} {} {:.3f} {:.3f}".format(*cam, yaw, pitch)
    body = json.dumps({"name": "mc.runCommand", "args": {"command": command}}).encode("utf-8")
    req = urllib.request.Request(
        f"{host}/api/call", data=body, headers={"Content-Type": "application/json"}
    )
    with urllib.request.urlopen(req, timeout=10) as resp:
        return json.loads(resp.read() or b"{}")


def measure(host: str, log: str, cam: list[float], yaw: float, pitch: float, wait: float) -> list[dict]:
    """发 tp，等诊断回来；相机没跟过去就重发（相机锁会吃第一次）。"""
    for attempt in range(4):
        send_tp(host, cam, yaw, pitch)
        deadline = time.time() + wait
        while True:
            time.sleep(2.0)
            plate_line, diag_line = read_log(log)
            if not plate_line:
                if time.time() > deadline:
                    break
                continue
            cam_match = CAM_RE.search(diag_line or "")
            if cam_match:
                got = [float(cam_match.group(i)) for i in (1, 2, 3)]
                if max(abs(a - b) for a, b in zip(got, cam)) > 6.0:
                    break  # 相机还在老位置，本轮重发
            return plates(plate_line)
        if attempt == 3:
            raise SystemExit("tp 之后相机一直没跟过去（相机锁或不在沙盘维度？）")
    return []


def pick(tracked: list[dict], panel: dict, margin: float) -> dict:
    """优先返回整块落进面板的那块（留 margin），否则返回离面板中心最近的。"""
    inside = [
        p
        for p in tracked
        if p["left"] >= panel["x"] + margin
        and p["top"] >= panel["y"] + margin
        and p["left"] + p["w"] <= panel["x"] + panel["w"] - margin
        and p["top"] + p["h"] <= panel["y"] + panel["h"] - margin
    ]
    if inside:
        best = max(
            inside,
            key=lambda p: min(
                p["left"] - panel["x"],
                p["top"] - panel["y"],
                panel["x"] + panel["w"] - p["left"] - p["w"],
                panel["y"] + panel["h"] - p["top"] - p["h"],
            ),
        )
        best["inside"] = True
        return best
    best = min(
        tracked,
        key=lambda p: (p["cx"] - panel["cx"]) ** 2 + (p["cy"] - panel["cy"]) ** 2,
    )
    best["inside"] = False
    return best


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", default="http://127.0.0.1:25599")
    parser.add_argument("--log", required=True, help="客户端日志（带名牌诊断）")
    parser.add_argument("--rects", required=True, help="#eventlog 的 RECT 文本")
    parser.add_argument("--out", required=True, help="调机位结论 JSON")
    parser.add_argument("--cam", nargs=3, type=float, required=True)
    parser.add_argument("--yaw", type=float, required=True)
    parser.add_argument("--pitch", type=float, required=True)
    parser.add_argument("--tol", type=float, default=16.0, help="牌中心离面板中心容差（GUI 像素）")
    parser.add_argument("--iters", type=int, default=10)
    parser.add_argument("--margin", type=float, default=4.0, help="牌整块落进面板所需边距（GUI 像素）")
    parser.add_argument("--diag-out", default="", help="把最后一次诊断日志原文存到文件")
    args = parser.parse_args()

    panel = panel_of(args.rects)
    yaw, pitch = args.yaw, args.pitch
    print(f"[item175] 面板矩形 {panel}", flush=True)

    base = pick(measure(args.host, args.log, args.cam, yaw, pitch, 24), panel, args.margin)
    step = 6.0
    after_yaw = pick(measure(args.host, args.log, args.cam, yaw + step, pitch, 16), panel, args.margin)
    gx = (after_yaw["cx"] - base["cx"]) / step
    after_pitch = pick(measure(args.host, args.log, args.cam, yaw + step, pitch + step, 16), panel, args.margin)
    gy = (after_pitch["cy"] - after_yaw["cy"]) / step
    # 屏上增益可能为负（转向方向与牌位移相反），取符号保留、幅值兜底，别拿 0 去除
    gx = gx if abs(gx) > 0.15 else 3.0
    gy = gy if abs(gy) > 0.15 else 3.0
    print(f"[item175] 实测增益 gx={gx:.3f} gy={gy:.3f} GUI像素/度", flush=True)
    yaw += step
    pitch += step
    current = after_pitch

    for iteration in range(args.iters):
        err_x, err_y = panel["cx"] - current["cx"], panel["cy"] - current["cy"]
        print(
            f"[item175] 第 {iteration} 轮 牌 #{current['index']}{current['kind']} "
            f"中心({current['cx']:.1f},{current['cy']:.1f}) 误差({err_x:.1f},{err_y:.1f})",
            flush=True,
        )
        if abs(err_x) <= args.tol and abs(err_y) <= args.tol:
            break
        yaw += max(-12.0, min(12.0, err_x / gx * 0.9))
        pitch += max(-10.0, min(10.0, err_y / gy * 0.9))
        current = pick(measure(args.host, args.log, args.cam, yaw, pitch, 16), panel, args.margin)

    final_line, _ = read_log(args.log)
    tracked = plates(final_line) or [current]
    target = pick(tracked, panel, args.margin)
    result = {
        "panel": panel,
        "plate": target,
        "plate_inside_panel": bool(target.get("inside")),
        "cam": args.cam,
        "yaw": yaw,
        "pitch": pitch,
        "gain": {"gx": gx, "gy": gy},
        "plates": tracked,
        "diag": final_line or "",
    }
    with open(args.out, "w", encoding="utf-8") as fh:
        json.dump(result, fh, ensure_ascii=False, indent=2)
    if args.diag_out:
        with open(args.diag_out, "w", encoding="utf-8") as fh:
            fh.write((final_line or "") + "\n")
    print(
        f"[item175] 调完：牌 #{target['index']} {target['kind']} "
        f"{target['left']:.0f}/{target['top']:.0f} {target['w']:.0f}x{target['h']:.0f} "
        f"整块在面板内={result['plate_inside_panel']} 机位 yaw={yaw:.2f} pitch={pitch:.2f}",
        flush=True,
    )
    if not result["plate_inside_panel"]:
        print("[item175] 没能把整块牌挪进面板矩形，取证无效", flush=True)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
