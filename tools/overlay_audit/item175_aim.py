#!/usr/bin/env python3
"""Item 175 取证调机位：把一块名牌的屏幕矩形挪进 #eventlog 面板矩形里。

判据要「面板矩形里压着一块完整的名牌」才算数，而名牌落在哪由相机决定。优先级：

  1. **原机位（PERSP）上若已经有牌整块落在面板矩形内 → 立刻收工，相机一寸都不动。**
     原机位就是 `item175-wide.png` 那一帧的构图，最可比、最不容易把牌转出屏幕；
  2. 否则才小闭环：相机 XYZ 固定不动（保住固定机位可比性），只转 yaw/pitch，按诊断日志里
     **实测的**屏幕增益（每度 yaw/pitch 让牌移多少 GUI 像素）把**选定的一块**牌挪到面板中心。

每次转向都要等诊断行报出**命令的 yaw 和 pitch**（位置也要对）才算数：对不上就重发 tp。
绝不拿上一帧、更不拿几分钟前的旧矩形当结果——item 175 近景取证第一轮就翻在这两处：
诊断行的相机姿态被提前返回冻住、脚本又把最后一条「带矩形」的旧行当成本帧结果，
于是机位一路转到 −82° 朝天，七张图里一块牌都没有，差分高值全是地形台阶边缘。

只依赖标准库；日志编码 UTF-8 / GBK 都认（本机日志是 GBK，云端是 UTF-8）。
产物：调机位结论 JSON（面板矩形、落进面板的那块牌、机位、增益、有没有动相机），供 item175_gate.py 消费。
"""

from __future__ import annotations

import argparse
import json
import math
import re
import sys
import time
import urllib.request

DIAG_MARK = "名牌诊断"
# 只读日志尾部：一轮建局下来客户端日志能有几十 MB，每 2 秒整份重读会把调机位拖到几分钟。
TAIL_BYTES = 512 * 1024
PLATE_RE = re.compile(r"#(\d+) (城|军) ([0-9]+)/([0-9]+) ([0-9]+)x([0-9]+)")
# 俯仰/偏航是 2026-12-09 加进诊断行的；老构建没有偏航字段 → 这里匹配不到偏航，脚本会明确报错。
CAM_RE = re.compile(
    r"相机\s*(-?\d+)/(-?\d+)/(-?\d+)\s*俯仰\s*(-?\d+)°(?:\s*偏航\s*(-?\d+)°)?"
)
DRAWN_RE = re.compile(r"本帧画\s*(\d+)\s*块")
SCALE_RE = re.compile(r"guiScale=(\d+)")
PANEL_RE = re.compile(
    r"RECT doc=(\S+) el=#eventlog x=(-?[0-9.]+) y=(-?[0-9.]+) w=([0-9.]+) h=([0-9.]+)"
)
LABELS_OFF = "名牌开关关着"

# 诊断行里的相机位置是渲染相机（眼睛高 1.62、且带插值），和 /tp 的脚底坐标差几格是正常的。
POSE_POS_TOL = 6.0
# 俯仰/偏航都按四舍五入打整数；命令 8.0 → 诊断 8，命令 −82.6 → 诊断 −83。
POSE_ANGLE_TOL = 2.5
# 单步标定角度：太小则位移淹没在四舍五入里，太大则容易把目标牌顶出屏幕。
STEP_DEG = 6.0
# 追踪时认「同一块牌」的最大位移（GUI 像素）：超过就说明跟丢了，别硬跟。
TRACK_RADIUS = 140.0


def decode(raw: bytes) -> str:
    for enc in ("utf-8", "gbk"):
        try:
            return raw.decode(enc)
        except UnicodeDecodeError:
            continue
    return raw.decode("utf-8", "ignore")


def read_diag(path: str) -> str | None:
    """日志里最后一条名牌诊断（只读文件尾巴）。"""
    try:
        with open(path, "rb") as fh:
            fh.seek(0, 2)
            size = fh.tell()
            fh.seek(max(0, size - TAIL_BYTES))
            text = decode(fh.read())
    except OSError:
        return None
    lines = [ln for ln in text.splitlines() if DIAG_MARK in ln]
    return lines[-1] if lines else None


def plates(text: str | None) -> list[dict]:
    if not text:
        return []
    out = []
    for idx, kind, left, top, width, height in PLATE_RE.findall(text):
        plate = {
            "index": int(idx),
            "kind": kind,
            "left": float(left),
            "top": float(top),
            "w": float(width),
            "h": float(height),
        }
        plate["cx"] = plate["left"] + plate["w"] / 2.0
        plate["cy"] = plate["top"] + plate["h"] / 2.0
        out.append(plate)
    return out


def parse(text: str | None) -> dict | None:
    """一条诊断行 → 相机姿态 + 本帧真正画出来的牌面矩形（两者同帧，不许拆开用）。"""
    if not text:
        return None
    match = CAM_RE.search(text)
    if not match:
        return None
    drawn = DRAWN_RE.search(text)
    return {
        "line": text,
        "cam": [float(match.group(i)) for i in (1, 2, 3)],
        "pitch": float(match.group(4)),
        "yaw": float(match.group(5)) if match.group(5) is not None else None,
        "drawn": int(drawn.group(1)) if drawn else 0,
        "plates": plates(text),
    }


def normalize(deg: float) -> float:
    """角度归一到 (−180, 180]：/tp 的 yaw 可以是 190，相机反解出来是 −170。"""
    return (deg + 180.0) % 360.0 - 180.0


def pose_matches(state: dict, cam: list[float], yaw: float, pitch: float) -> bool:
    if state["yaw"] is None:
        raise SystemExit(
            "诊断行里没有「偏航」字段 —— 客户端 jar 太旧（需要带 item 175 偏航诊断的构建），"
            "没有偏航就没法核对相机转没转过去"
        )
    if max(abs(a - b) for a, b in zip(state["cam"], cam)) > POSE_POS_TOL:
        return False
    if abs(normalize(state["yaw"] - yaw)) > POSE_ANGLE_TOL:
        return False
    return abs(state["pitch"] - pitch) <= POSE_ANGLE_TOL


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


def measure(host: str, log: str, cam: list[float], yaw: float, pitch: float, wait: float) -> dict:
    """发 tp，等一条**当前帧**的诊断回来；姿态对不上就继续等，等不到就重发。

    关键：位置、俯仰、偏航三样都要对上才算数。第一轮翻车就是因为只比了位置，
    而位置在整段调机位里根本没变过（相机 XYZ 是钉死的），于是任何一行旧诊断都能过。
    """
    last: dict | None = None
    for attempt in range(4):
        send_tp(host, cam, yaw, pitch)
        deadline = time.time() + wait
        while time.time() < deadline:
            time.sleep(2.0)
            state = parse(read_diag(log))
            if not state:
                continue
            if not pose_matches(state, cam, yaw, pitch):
                last = state
                continue
            if LABELS_OFF in state["line"]:
                raise SystemExit(f"名牌开关关着 —— 调机位前先 /worldbox ui labels on（{state['line'][:160]}）")
            return state
        last = last or parse(read_diag(log))
    print(
        "[item175] 警告：tp 之后诊断行没跟上命令机位，最后一条："
        + ((last or {}).get("line", "（日志里没有诊断行）")[:220]),
        file=sys.stderr,
        flush=True,
    )
    raise SystemExit(
        "相机没转到命令的 yaw={:.1f} / pitch={:.1f}（等了 {:.0f}s×4）".format(yaw, pitch, wait)
    )


def fits(plate: dict, panel: dict, margin: float = 0.0) -> bool:
    return (
        plate["left"] >= panel["x"] + margin
        and plate["top"] >= panel["y"] + margin
        and plate["left"] + plate["w"] <= panel["x"] + panel["w"] - margin
        and plate["top"] + plate["h"] <= panel["y"] + panel["h"] - margin
    )


def inset(plate: dict, panel: dict) -> float:
    """牌离面板四边最近的那条边还有多少 GUI 像素（负 = 出界）。"""
    return min(
        plate["left"] - panel["x"],
        plate["top"] - panel["y"],
        panel["x"] + panel["w"] - plate["left"] - plate["w"],
        panel["y"] + panel["h"] - plate["top"] - plate["h"],
    )


def best_inside(tracked: list[dict], panel: dict, margin: float) -> dict | None:
    inside = [p for p in tracked if fits(p, panel, margin)]
    if not inside:
        return None
    return max(inside, key=lambda p: inset(p, panel))


def nearest(tracked: list[dict], cx: float, cy: float) -> dict | None:
    if not tracked:
        return None
    plate = min(tracked, key=lambda p: (p["cx"] - cx) ** 2 + (p["cy"] - cy) ** 2)
    if math.hypot(plate["cx"] - cx, plate["cy"] - cy) > TRACK_RADIUS:
        return None
    return plate


def clamp(value: float, limit: float) -> float:
    return max(-limit, min(limit, value))


def rects_text(tracked: list[dict]) -> str:
    if not tracked:
        return "（没有牌面矩形）"
    return " ".join(
        f"#{p['index']}{p['kind']} {p['left']:.0f}/{p['top']:.0f} {p['w']:.0f}x{p['h']:.0f}"
        for p in tracked
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", default="http://127.0.0.1:25599")
    parser.add_argument("--log", required=True, help="客户端日志（带名牌诊断）")
    parser.add_argument("--rects", required=True, help="#eventlog 的 RECT 文本")
    parser.add_argument("--out", required=True, help="调机位结论 JSON")
    parser.add_argument("--cam", nargs=3, type=float, required=True)
    parser.add_argument("--yaw", type=float, required=True)
    parser.add_argument("--pitch", type=float, required=True)
    parser.add_argument("--tol", type=float, default=12.0, help="牌中心离面板中心容差（GUI 像素）")
    parser.add_argument("--margin", type=float, default=0.0, help="判定「整块在面板内」要求的边距（GUI 像素）")
    parser.add_argument("--iters", type=int, default=8)
    parser.add_argument("--step", type=float, default=STEP_DEG, help="标定增益用的单步角度（度）")
    parser.add_argument("--wait", type=float, default=24.0, help="每步等诊断多久（秒）")
    parser.add_argument("--max-dyaw", type=float, default=25.0, help="yaw 最多偏离原机位多少度")
    parser.add_argument("--max-dpitch", type=float, default=20.0, help="pitch 最多偏离原机位多少度")
    parser.add_argument("--diag-out", default="", help="把最后一次诊断日志原文存到文件")
    args = parser.parse_args()

    panel = panel_of(args.rects)
    print(f"[item175] 面板矩形 {panel}", flush=True)

    base = measure(args.host, args.log, args.cam, args.yaw, args.pitch, args.wait)
    print(
        f"[item175] 原机位 yaw={args.yaw:.2f} pitch={args.pitch:.2f}："
        f"画 {base['drawn']} 块 {rects_text(base['plates'])}",
        flush=True,
    )
    target = best_inside(base["plates"], panel, args.margin)
    if target:
        print(
            f"[item175] 原机位就有整块牌落在面板矩形内（#{target['index']}{target['kind']} "
            f"{target['left']:.0f}/{target['top']:.0f} {target['w']:.0f}x{target['h']:.0f}，"
            f"最近边距 {inset(target, panel):.0f} GUI 像素），不动相机",
            flush=True,
        )
        return finish(args, panel, base, target, args.yaw, args.pitch, None, None, False)

    start = nearest(base["plates"], panel["cx"], panel["cy"])
    if start is None:
        raise SystemExit("原机位一块牌都没有（诊断里没有牌面矩形）—— 先把名牌画出来再调机位")
    print(
        f"[item175] 原机位没有整块在面板内的牌，拿 #{start['index']}{start['kind']} "
        f"（中心 {start['cx']:.0f}/{start['cy']:.0f}）当目标开始转视角",
        flush=True,
    )

    def probe(dyaw: float, dpitch: float, anchor: dict) -> tuple[dict, dict]:
        state = measure(
            args.host, args.log, args.cam, args.yaw + dyaw, args.pitch + dpitch, args.wait
        )
        plate = nearest(state["plates"], anchor["cx"], anchor["cy"])
        if plate is None:
            raise SystemExit(
                f"转 {dyaw:+.1f}°/{dpitch:+.1f}° 后找不到刚才那块牌（画 {state['drawn']} 块）"
                "—— 牌被转出屏幕了，放弃调机位"
            )
        return state, plate

    step = args.step
    _, yaw_probe = probe(step, 0.0, start)
    gx = (yaw_probe["cx"] - start["cx"]) / step
    if abs(gx) < 0.2:
        _, yaw_probe = probe(-step, 0.0, start)
        gx = (start["cx"] - yaw_probe["cx"]) / step
    if abs(gx) < 0.2:
        raise SystemExit(f"yaw 增益测不出来（gx={gx:.3f} GUI 像素/度），不敢瞎转")

    pitch_state, pitch_probe = probe(step, step, yaw_probe)
    gy = (pitch_probe["cy"] - yaw_probe["cy"]) / step
    if abs(gy) < 0.2:
        pitch_state, pitch_probe = probe(step, -step, yaw_probe)
        gy = (yaw_probe["cy"] - pitch_probe["cy"]) / step
    if abs(gy) < 0.2:
        raise SystemExit(f"pitch 增益测不出来（gy={gy:.3f} GUI 像素/度），不敢瞎转")
    print(f"[item175] 实测增益 gx={gx:.3f} gy={gy:.3f} GUI像素/度", flush=True)

    yaw = args.yaw + step
    pitch = args.pitch + step
    state, current = pitch_state, pitch_probe
    moved = True
    best = {"state": state, "plate": best_inside(state["plates"], panel, args.margin),
            "yaw": yaw, "pitch": pitch}

    for iteration in range(args.iters):
        inside = best_inside(state["plates"], panel, args.margin)
        if inside:
            print(f"[item175] 第 {iteration} 轮：#{inside['index']}{inside['kind']} 已整块在面板内", flush=True)
            best = {"state": state, "plate": inside, "yaw": yaw, "pitch": pitch}
            break
        err_x = panel["cx"] - current["cx"]
        err_y = panel["cy"] - current["cy"]
        print(
            f"[item175] 第 {iteration} 轮 牌 #{current['index']}{current['kind']} "
            f"中心({current['cx']:.1f},{current['cy']:.1f}) 误差({err_x:.1f},{err_y:.1f})",
            flush=True,
        )
        if abs(err_x) <= args.tol and abs(err_y) <= args.tol:
            print("[item175] 中心对上了但整块还压线，停下（不再硬推）", flush=True)
            break
        next_yaw = args.yaw + clamp(yaw - args.yaw + err_x / gx * 0.9, args.max_dyaw)
        next_pitch = args.pitch + clamp(pitch - args.pitch + err_y / gy * 0.9, args.max_dpitch)
        if abs(next_yaw - yaw) < 1e-6 and abs(next_pitch - pitch) < 1e-6:
            print("[item175] 已经到偏离上限，停下", flush=True)
            break
        yaw, pitch = next_yaw, next_pitch
        state = measure(args.host, args.log, args.cam, yaw, pitch, args.wait)
        plate = nearest(state["plates"], current["cx"], current["cy"])
        if plate is None:
            print(f"[item175] 跟丢了目标牌（画 {state['drawn']} 块），退回已量到的最好机位", flush=True)
            break
        current = plate
        inside = best_inside(state["plates"], panel, args.margin)
        if inside and (best["plate"] is None or inset(inside, panel) > inset(best["plate"], panel)):
            best = {"state": state, "plate": inside, "yaw": yaw, "pitch": pitch}

    if best["plate"] is None:
        print("[item175] 没把整块牌挪进面板矩形 —— 还原成原机位，取证无效", flush=True)
        yaw, pitch = args.yaw, args.pitch
        _ = measure(args.host, args.log, args.cam, yaw, pitch, args.wait)
        return finish(args, panel, base, start, yaw, pitch, gx, gy, moved, ok=False)

    # 最后一步：保证相机**就停在**最好那次的机位上（中途可能又转过），并重新量一次牌面。
    if abs(best["yaw"] - yaw) > 1e-6 or abs(best["pitch"] - pitch) > 1e-6:
        yaw, pitch = best["yaw"], best["pitch"]
        state = measure(args.host, args.log, args.cam, yaw, pitch, args.wait)
    plate = best_inside(state["plates"], panel, args.margin)
    if plate is None:
        plate = best["plate"]
    return finish(args, panel, state, plate, yaw, pitch, gx, gy, moved)


def finish(args, panel, state, plate, yaw, pitch, gx, gy, moved, ok=True) -> int:
    target = dict(plate)
    target["inside"] = bool(ok and best_inside(state["plates"], panel, args.margin))
    result = {
        "panel": panel,
        "plate": target,
        "plate_inside_panel": bool(target["inside"]),
        "cam": args.cam,
        "yaw": yaw,
        "pitch": pitch,
        "moved": moved,
        "gain": {"gx": gx, "gy": gy},
        "plates": state["plates"],
        "diag": state["line"],
    }
    with open(args.out, "w", encoding="utf-8") as fh:
        json.dump(result, fh, ensure_ascii=False, indent=2)
    if args.diag_out:
        with open(args.diag_out, "w", encoding="utf-8") as fh:
            fh.write(state["line"] + "\n")
    print(
        f"[item175] 调完：牌 #{target['index']}{target['kind']} "
        f"{target['left']:.0f}/{target['top']:.0f} {target['w']:.0f}x{target['h']:.0f} "
        f"整块在面板内={result['plate_inside_panel']} 动相机={moved} "
        f"机位 yaw={yaw:.2f} pitch={pitch:.2f}",
        flush=True,
    )
    if not result["plate_inside_panel"]:
        print("[item175] 没能把整块牌挪进面板矩形，取证无效", flush=True)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
