#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 104 G168–G172 五组真机截图取证：一个世界跑完五组，落图 + 读数。

为什么写成一个脚本：五组门禁共用同一场战争（同一支 AI 军先行军、后破城），
分开拍要么得多打几场战争、要么得手工对齐机位，读数就没法复现。这里是
「造一个确定世界 → 同机位拍 → 差分/几何读数」的全流程，坐标、机位、读数
全写进 docs/debug_shots/war/gates/readings.json，重跑一遍能得到同样的数。

前提：客户端已由 mcadb launch --project <本工区> --port 25622 起好（护栏要求）。
用法：
    python tools/g104_war_gates.py all        # 造世界 + 拍五组 + 读数
    python tools/g104_war_gates.py setup      # 只造世界（写 gates/_state.json）
    python tools/g104_war_gates.py g168       # 单跑某一组（要用 setup 留下的状态）
    python tools/g104_war_gates.py battle     # G169 + G170 + G172 一次拍完（同一场战斗）
    python tools/g104_war_gates.py measure    # 只对已落盘的图做读数

纪律（都是踩过的坑，别改）：
  * 进世界第一步 sim speed 0；每发一次 sim tick / setup * 都补一次 sim speed 0
    （setup go 会把速度改回 1，跑飞就是 27 座城、全盘没地可建）。
  * setup three 之后必须 setup go，否则屏幕上有绿色选框 + 红字，毁掉像素统计。
  * 不用 /worldbox view force（会压横幅）；靠相机高度自然进 OVERVIEW / NEAR。
  * 截图只存盘，脚本自己用 numpy 读，不打印图像。
"""
from __future__ import annotations

import argparse
import glob
import json
import math
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request

import numpy as np
from PIL import Image

for _stream in (sys.stdout, sys.stderr):
    try:
        _stream.reconfigure(encoding="utf-8", errors="replace")
    except Exception:  # noqa: BLE001 - 老控制台不支持就算了
        pass

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# G104_SHOT_DIR 只改「图/读数落在哪」：云端跑时指向 CI 输出目录好进 artifact，
# 判据常量（SEA_LEVEL / OVERVIEW_Y / 机位 / 阈值）一个都不动。
SHOT_DIR = os.environ.get("G104_SHOT_DIR") or os.path.join(ROOT, "docs", "debug_shots", "war", "gates")
# G104_LOG 同理只改「日志读哪」：云端 runClient 把 stdout 重定向进 client.log，
# run/logs/latest.log 不一定在；本机不设就走老路径。
LOG_PATH = os.environ.get("G104_LOG") or os.path.join(ROOT, "run", "logs", "latest.log")
STATE_PATH = os.path.join(SHOT_DIR, "_state.json")
READINGS_PATH = os.path.join(SHOT_DIR, "readings.json")
STATS_TOOL = os.path.join(ROOT, "tools", "war_shot_stats.py")

# ---- 世界与机位常量（改任何一个，读数都要重标定） -------------------------
SEA_LEVEL = 66            # SandboxParams.SEA_LEVEL；相对高度都在它上面算
OVERVIEW_Y = 200          # 比海平面高 134 > ViewState.overviewAbove(120) ⇒ OVERVIEW
NEAR_UP = 30              # 近景：机位离**远景地形** 30 格。门禁只要求「近景同机位、透视」，
                          # 25~35 是取景经验值（再低城会顶出画面、再高血迹只占几个像素），不是 GATES.md 的硬阈值
NEAR_BACK = 55            # 近景：退 55 格。离地 30 格时城在视线下方 atan(30/55)=28.6°，落在画面下三分之一
                          #（退 40 格就是 atan(30/40)=36.9° > 半视角 35°，城会被切出画面）
# MC 的朝向约定：pitch 正=低头、负=抬头（主相机看矢量反算 pitch = asin(-look.y)，
# 垂直向下 = +90；SandboxCameraController.LOCKED_PITCH 也写的是 +90）。
# 这两个常量早先都写反了号：NEAR_PITCH=-20 是抬头 20°，PITCH_DOWN=-90 是垂直朝上。
# 后者还会被 SandboxCameraController.releaseRotation() 在回近景那一帧原样写回玩家朝向，
# 于是近景四帧全变成天空+云，G169/G172 的血迹像素恒为 0（Item 104 的真凶）。
NEAR_PITCH = 20           # 近景：低头 20°
PITCH_DOWN = 90           # 俯瞰：垂直向下
MARCH_SPEED = 12          # 每天走几格（默认 4 太慢，9 天路要拖 26 天）
WARMUP_DAYS = 60          # renown 每天 +1，宣战要 >= 50；顺便让城长到 tier2/3
RING_R_MIN, RING_R_MAX, RING_R_STEP = 100, 118, 3   # 前线城落点半径（>= settle 最小间距 100）
RING_DEG_STEP = 5
FRONT_NAME = "前线城"
MAX_SETTLE_TRIES = 240
# 近景相位要求 cameraY - 海平面 < ViewState.nearBelow(80)，所以近景机位上限是 SEA_LEVEL+80
NEAR_PROBE_YS = (145, 135, 125, 115, 105, 95, 85)   # 从高往低探，取「刚好看得见地形」的最低一档 + NEAR_UP
NEAR_PROBE_NDC_Y = (0.5, 0.0, -0.4, -0.7, -0.95)    # 探位时竖中线打的五档视线（ndc_y 正=上，0=正中）

# ---- 像素判据常量 ---------------------------------------------------------
FRONTLINE_RGB = (0xD3, 0x2F, 0x2F)   # WarArtGeometry.FRONTLINE_COLOR_ARGB，alpha 255
FRONTLINE_TOL = 12
BLOOD_MAX_AGE_S = 10.0               # WarTraceBook 的血迹寿命（System.nanoTime 计，不受 sim speed 影响）


def log(msg: str, *args) -> None:
    text = msg % args if args else msg
    print("[%s] %s" % (time.strftime("%H:%M:%S"), text), flush=True)


def shot_path(name: str) -> str:
    return os.path.join(SHOT_DIR, name)


# ---------------------------------------------------------------- 日志尾巴
def _decode_line(raw: bytes) -> str:
    """日志里的中文按 GBK 写，偶有 UTF-8 片段；两种都试一遍。"""
    for enc in ("utf-8", "gb18030"):
        try:
            return raw.decode(enc)
        except UnicodeDecodeError:
            continue
    return raw.decode("utf-8", "replace")


class LogTail:
    """按字节偏移只读增量行——60 天快进会刷出几十万行，全量扫太慢。"""

    def __init__(self, path: str):
        self.path = path

    def mark(self) -> int:
        return os.path.getsize(self.path) if os.path.exists(self.path) else 0

    def since(self, mark: int) -> tuple[list[str], int]:
        if not os.path.exists(self.path):
            return [], mark
        with open(self.path, "rb") as fh:
            size = os.fstat(fh.fileno()).st_size
            if size < mark:  # 日志被截断/轮转
                mark = 0
            fh.seek(mark)
            data = fh.read()
            end = fh.tell()
        lines = [_decode_line(raw).rstrip("\r\n") for raw in data.split(b"\n")]
        return [ln for ln in lines if ln.strip()], end

    def wait(self, needle: str, mark: int, timeout: float = 30.0) -> list[str]:
        deadline = time.time() + timeout
        while time.time() < deadline:
            lines, _ = self.since(mark)
            hits = [ln for ln in lines if needle in ln]
            if hits:
                return hits
            time.sleep(0.15)
        return []

    def last(self, needle: str, limit_bytes: int = 8_000_000) -> str | None:
        if not os.path.exists(self.path):
            return None
        with open(self.path, "rb") as fh:
            size = os.fstat(fh.fileno()).st_size
            chunk = min(size, limit_bytes)
            fh.seek(size - chunk)
            data = fh.read()
        hits = [ln.rstrip("\r\n") for ln in (_decode_line(raw) for raw in data.split(b"\n")) if needle in ln]
        return hits[-1] if hits else None


# ---------------------------------------------------------------- HTTP 桥
class Bridge:
    """直连 aiscaffold 的调试 HTTP（与 docs/debug_shots/war/capture.py 同一套接口）。"""

    #: mcgate 会把「连续 240 秒没有 HTTP 活动」的槽位连客户端一起强杀（Clear-Expired），
    #: 而脚本跑长阶段（快进 60 天、等血迹 13 秒淡出）时自己是不发请求的 —— 所以自带心跳。
    HEARTBEAT_SEC = 20.0

    def __init__(self, port: int, heartbeat: bool = True):
        self.base = "http://127.0.0.1:%d" % port
        self.log = LogTail(LOG_PATH)
        self._hb_stop = threading.Event()
        if heartbeat:
            self._hb = threading.Thread(target=self._heartbeat, name="hb", daemon=True)
            self._hb.start()

    def _heartbeat(self) -> None:
        while not self._hb_stop.wait(self.HEARTBEAT_SEC):
            try:
                self._req("/api/state", timeout=15)
            except Exception:
                pass  # 客户端还没起来/正在退，别把心跳线程搞崩

    def close(self) -> None:
        self._hb_stop.set()

    def _req(self, path: str, body: dict | None = None, raw: bool = False, timeout: float = 180.0):
        data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
        req = urllib.request.Request(self.base + path, data=data,
                                     headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            payload = resp.read()
        return payload if raw else json.loads(payload.decode("utf-8", "replace"))

    # -- 基础
    def state(self) -> dict:
        return self._req("/api/state", timeout=30)

    def create_world(self, name: str, seed: int) -> dict:
        return self._req("/api/game/create", {"name": name, "seed": str(seed),
                                              "gamemode": "creative", "worldType": "normal"})

    def shot_to(self, path: str) -> str:
        """截一张存到指定路径（探针用的临时帧走这里，正式图走 shot）。"""
        parent = os.path.dirname(path)
        if parent:
            os.makedirs(parent, exist_ok=True)
        payload = self._req("/api/screen/shot", raw=True, timeout=60)
        with open(path, "wb") as fh:
            fh.write(payload)
        return path

    def shot(self, name: str) -> str:
        path = self.shot_to(shot_path(name))
        log("图 %s (%d 字节)", os.path.basename(path), os.path.getsize(path))
        return path

    # -- 指令：view/camera 类在客户端树，sim/settle/diplo/tp 走服务端控制台身份
    def cmd(self, text: str) -> dict:
        return self._req("/api/clientcommand", {"command": text}, timeout=60)

    def pcmd(self, text: str) -> dict:
        return self._req("/api/call", {"name": "mc.runCommand",
                                       "args": {"command": "execute as Dev at Dev run " + text.strip()}},
                         timeout=600)

    # -- 语义指令
    def speed0(self) -> None:
        self.pcmd("worldbox sim speed 0")

    def tick(self, days: int) -> dict:
        res = self.pcmd("worldbox sim tick %d" % days)
        self.speed0()
        return res

    def tp(self, x: float, y: float, z: float, yaw: float, pitch: float) -> dict:
        return self.pcmd("tp @s %.2f %.2f %.2f %.1f %.1f" % (x, y, z, yaw, pitch))

    def key(self, name: str) -> dict:
        """注入一次按键（client.key）。拍图前按 F1 关 HUD：HUD 红字会落进血迹/战线色带里当噪声。"""
        return self._req("/api/call", {"name": "client.key", "args": {"key": name}}, timeout=60)

    def view_war(self) -> tuple[str | None, dict]:
        mark = self.log.mark()
        self.cmd("/worldbox view war")
        hits = self.log.wait("[worldbox] war ", mark, timeout=15)
        line = hits[-1] if hits else None
        return line, parse_war_line(line)

    def view_info(self) -> tuple[str | None, dict]:
        mark = self.log.mark()
        self.cmd("/worldbox view info")
        hits = self.log.wait("[worldbox] 投影 ", mark, timeout=15)
        line = hits[-1] if hits else None
        return line, parse_proj_line(line)


def parse_war_line(line: str | None) -> dict:
    if not line:
        return {}
    m = re.search(r"wars=(\d+)\s+battles_live=(\d+)\s+stains=(\d+)\s+line=(\d+)\s+phase=(\w+)", line)
    if not m:
        return {"raw": line}
    rec = {"wars": int(m.group(1)), "battles_live": int(m.group(2)),
           "stains": int(m.group(3)), "line": int(m.group(4)), "phase": m.group(5), "raw": line}
    # 取证明细（WarArtLayer 追加的字段）：art RT / 主帧缓冲两条血迹路径的四边形数、虚线四边形数、
    # 破城痕迹数、首条虚线两端。nearq 是 Item 104 加的，旧日志没有，所以做成可选组。
    d = re.search(r"bloodq=(\d+)\s+(?:nearq=(\d+)\s+)?(?:flameq=(\d+)\s+)?marchq=(\d+)\s+captured=(\d+)\s+march0=(\S+)", line)
    if d:
        rec.update({"bloodq": int(d.group(1)),
                    "nearq": int(d.group(2)) if d.group(2) is not None else None,
                    "flameq": int(d.group(3)) if d.group(3) is not None else None,
                    "marchq": int(d.group(4)), "captured": int(d.group(5))})
        tip = re.fullmatch(r"(-?[\d.]+),(-?[\d.]+)->(-?\d+),(-?\d+)", d.group(6))
        rec["march0"] = ({"from": (float(tip.group(1)), float(tip.group(2))),
                           "to": (int(tip.group(3)), int(tip.group(4)))} if tip else None)
    # 衰减时钟取证开关（Item 104 z-fight 用；旧日志没有这一项）
    fz = re.search(r"\bfreeze=(on|off)\b", line)
    if fz:
        rec["freeze"] = fz.group(1) == "on"
    return rec


def parse_proj_line(line: str | None) -> dict:
    if not line:
        return {}
    m = re.search(r"投影\s+(\w+)\s+weight=([\d.]+)\s+halfHeight=(-?[\d.]+)\s+pitch=(-?[\d.]+)\s+yaw=(-?[\d.]+)", line)
    if not m:
        return {"raw": line}
    return {"kind": m.group(1), "weight": float(m.group(2)), "halfHeight": float(m.group(3)),
            "pitch": float(m.group(4)), "yaw": float(m.group(5)), "raw": line}


# ---------------------------------------------------------------- 通用等待
def wait_for(fn, timeout: float, desc: str, interval: float = 0.5):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        try:
            last = fn()
            if last:
                return last
        except Exception as exc:  # noqa: BLE001 - 轮询期间容忍临时错误
            last = "error: %s" % exc
        time.sleep(interval)
    raise SystemExit("等待超时（%s），最后状态：%s" % (desc, last))


def wait_phase(br: Bridge, want: str, timeout: float = 20.0) -> dict:
    def check():
        _, rec = br.view_war()
        return rec if rec.get("phase") == want else None
    rec = wait_for(check, timeout, "视角相位变 %s" % want, interval=0.2)
    return rec


# ---------------------------------------------------------------- 读图
def img_size_of(path: str) -> tuple[int, int]:
    """图片的（宽, 高）设备像素。"""
    with Image.open(path) as im:
        return im.size


def load_rgb(path: str) -> np.ndarray:
    return np.asarray(Image.open(path).convert("RGB"), dtype=np.int16)


def near_count(img: np.ndarray, target: tuple[int, int, int], tol: int) -> int:
    return int(((np.abs(img[:, :, 0] - target[0]) <= tol)
                & (np.abs(img[:, :, 1] - target[1]) <= tol)
                & (np.abs(img[:, :, 2] - target[2]) <= tol)).sum())


def band_masks(img: np.ndarray) -> dict[str, np.ndarray]:
    """色带。火焰两档按「220×life 的 alpha 混合地形之后」的真实渲染色标定（2026-12-08 实测），
    不是按 FLAME_COLOR_ARGB 纯色值写 —— 纯色值在屏幕上混完 b 通道会被抬到 ~90，旧阈值 b<80 全漏，
    导致 flame_px=0 但 flameq=10（画了却数不到）。火焰还须落在 flame_bbox() 里，见下。"""
    r, g, b = img[:, :, 0], img[:, :, 1], img[:, :, 2]
    return {
        "blood": (r - g > 55) & (r > 90) & (b < 75) & (g < 85),
        # 实测火焰竖条 [196,151,90]、横条 [176,134,19]：r 高、r-b 大、b 不过 120、g 不低。
        "flame": (r >= 150) & ((r - b) >= 95) & (b < 120) & (g >= 95),
        # 热心档更亮更黄；13 秒帧上它会留 3px 静止杂色，所以只作参考读数，不进 G170 判据。
        "flame_hot": (r >= 185) & (g >= 130) & ((r - b) >= 80) & (b < 130),
    }


def bbox_of(mask: np.ndarray) -> list[int] | None:
    rows = np.flatnonzero(mask.any(axis=1))
    cols = np.flatnonzero(mask.any(axis=0))
    if rows.size == 0 or cols.size == 0:
        return None
    return [int(cols[0]), int(rows[0]), int(cols[-1]), int(rows[-1])]


def diff_report(before_path: str, after_path: str, thr: int = 12) -> dict:
    """同机位两帧差分：差异像素数 + 差异里的血迹/火焰色带（与 war_shot_stats 同口径）。"""
    a = load_rgb(before_path)
    b = load_rgb(after_path)
    if a.shape != b.shape:
        raise SystemExit("两帧尺寸不一致：%s vs %s" % (before_path, after_path))
    delta = np.abs(b - a).max(axis=2)
    diff = delta > thr
    bands = band_masks(b)
    out = {"size": [int(b.shape[1]), int(b.shape[0])], "diff": int(diff.sum()),
           "diff_bbox": bbox_of(diff)}
    for name, mask in bands.items():
        hit = mask & diff
        out[name] = {"count": int(hit.sum()), "bbox": bbox_of(hit)}
    return out


def pair_band_diff(before_path: str, after_path: str, thr: int = 8, band: str = "blood") -> tuple[int, int]:
    """同机位两帧：色带取两帧并集（防止「血点闪没了」只在后帧取掩膜时漏数），返回（差异像素, 色带像素）。"""
    a = load_rgb(before_path)
    b = load_rgb(after_path)
    diff = np.abs(b - a).max(axis=2) > thr
    mask = band_masks(a)[band] | band_masks(b)[band]
    return int((mask & diff).sum()), int(mask.sum())


# ---------------------------------------------------------------- 世界点 → 屏幕
# view info 里实测 fov=77.00（竖直角，窗口 854x480）
NEAR_FOV_Y = 77.0
# 血迹该出现的水平半径（格）：WarArtGeometry.splatter 中央 3 块 + 外围 32 块最远 11 格
BLOOD_FOOTPRINT_BLOCKS = 14.0
# 火焰屏幕包围盒（格）：城中心 ±6 格、地面到 +20 格（火焰本身 2 格高，盒子留足余量抗机位微动）
FLAME_BLOCKS = 6.0
FLAME_TOP_BLOCKS = 20.0


def project_point(cam: dict, px: float, py: float, pz: float, width: int, height: int,
                  fov_y_deg: float = NEAR_FOV_Y) -> tuple[float, float] | None:
    """世界点 → 设备像素坐标（MC 约定：yaw 0 朝 +Z、90 朝 -X；pitch 正=低头）。点在相机背后返回 None。"""
    yaw = math.radians(cam["yaw"])
    pitch = math.radians(cam["pitch"])
    fx, fy, fz = -math.sin(yaw) * math.cos(pitch), -math.sin(pitch), math.cos(yaw) * math.cos(pitch)
    # right=(rx,0,rz)：yaw=0 朝 +Z(south) 时右手是 -X(west)，yaw=180 朝北时右手是 +X(east)
    rx, rz = -math.cos(yaw), math.sin(yaw)
    # up = right × forward（right.y=0，展开就是这三行）
    ux = 0.0 * fz - rz * fy
    uy = rz * fx - rx * fz
    uz = rx * fy - 0.0 * fx
    vx, vy, vz = px - cam["x"], py - cam["y"], pz - cam["z"]
    zv = vx * fx + vy * fy + vz * fz
    if zv <= 0.05:
        return None
    xv = vx * rx + vz * rz
    yv = vx * ux + vy * uy + vz * uz
    tan_y = math.tan(math.radians(fov_y_deg) * 0.5)
    tan_x = tan_y * (width / float(height))
    sx = (xv / (tan_x * zv) + 1.0) * 0.5 * width
    sy = (1.0 - yv / (tan_y * zv)) * 0.5 * height
    return sx, sy


def footprint_bbox(cam: dict, width: int, height: int, cx: float, cz: float, gy: float,
                   half: float = BLOOD_FOOTPRINT_BLOCKS) -> dict | None:
    """战场方框（城中心 ±half 格，地面高度 gy）投影到屏幕上的包围盒；整个跑到相机背后就返回 None。"""
    pts = []
    for dx in (-half, half):
        for dz in (-half, half):
            p = project_point(cam, cx + dx, gy, cz + dz, width, height)
            if p is not None:
                pts.append(p)
    if len(pts) < 2:
        return None
    xs = [p[0] for p in pts]
    ys = [p[1] for p in pts]
    x0, x1 = max(0, int(min(xs))), min(width - 1, int(max(xs)))
    y0, y1 = max(0, int(min(ys))), min(height - 1, int(max(ys)))
    if x1 - x0 < 4 or y1 - y0 < 4:
        return None
    return {"x0": x0, "y0": y0, "x1": x1, "y1": y1, "w": x1 - x0 + 1, "h": y1 - y0 + 1}


def flame_bbox(cam: dict, width: int, height: int, cx: float, cz: float, gy: float,
               half: float = FLAME_BLOCKS, top_blocks: float = FLAME_TOP_BLOCKS) -> dict | None:
    """火焰屏幕包围盒：城中心 ±half 格、地面 gy 到 gy+top_blocks 格的立方体投影。

    为什么要这个盒子：放宽后的火焰色带在全帧会把地形/建筑上的暖色（x341-363 y178-191 等 5 个
    稳定杂色簇）一起算进来，13 秒帧立刻从 0 变成 23px，G169「13s≈0」就废了。
    盒子尺寸不敏感（half=3..12、顶=16..32 各档下 fire/2s 恒 28px、13s 恒 0px），取 6 格 / 20 格。
    """
    pts = []
    for dx in (-half, half):
        for dz in (-half, half):
            for dy in (0.0, top_blocks):
                p = project_point(cam, cx + dx, gy + dy, cz + dz, width, height)
                if p is not None:
                    pts.append(p)
    if len(pts) < 2:
        return None
    xs = [p[0] for p in pts]
    ys = [p[1] for p in pts]
    x0, x1 = max(0, int(min(xs))), min(width - 1, int(max(xs)))
    y0, y1 = max(0, int(min(ys))), min(height - 1, int(max(ys)))
    if x1 - x0 < 4 or y1 - y0 < 4:
        return None
    return {"x0": x0, "y0": y0, "x1": x1, "y1": y1, "w": x1 - x0 + 1, "h": y1 - y0 + 1}


def band_in_bbox(before_path: str, after_path: str, bbox: dict, band: str = "blood",
                 thr: int = 12) -> int:
    """差分里落进战场方框的血迹色带像素数（「看起来有血」的量化口径）。"""
    a = load_rgb(before_path)
    b = load_rgb(after_path)
    diff = np.abs(b - a).max(axis=2) > thr
    mask = band_masks(b)[band] | band_masks(a)[band]
    region = np.zeros(diff.shape, dtype=bool)
    region[bbox["y0"]:bbox["y1"] + 1, bbox["x0"]:bbox["x1"] + 1] = True
    return int((mask & diff & region).sum())


def band_in_bbox_after(before_path: str, after_path: str, bbox: dict, band: str = "flame",
                       thr: int = 12) -> int:
    """差分 ∩ 盒内 ∩ **后帧**色带。测的是「后加/该消失的东西在这一帧里还在不在」。

    火焰是后加上去的东西，不能像血迹那样取两帧并集 —— 盒子里本来就有暖色地形/建筑，并集会把它
    算成「火焰」，13 秒帧就压不下去了。
    实测（854×480，盒 [389,142,464,262]）：clean 0 / fire 28 / 2s 28 / 13s 0 / near 5。

    遮挡组的血迹同理（2026-12-08 协调者定）：问的是「墙立起来之后画面里还有没有血」，
    并集会把干净帧本来就有的血算进来（墙把血盖成灰，色带还从 clean 命中，历史读数 3px）。
    期望仍是 0，不放宽。"""
    a = load_rgb(before_path)
    b = load_rgb(after_path)
    diff = np.abs(b - a).max(axis=2) > thr
    mask = band_masks(b)[band]
    region = np.zeros(diff.shape, dtype=bool)
    region[bbox["y0"]:bbox["y1"] + 1, bbox["x0"]:bbox["x1"] + 1] = True
    return int((mask & diff & region).sum())


def changed_in_bbox(before_path: str, after_path: str, bbox: dict, thr: int = 12) -> float:
    """战场方框内发生变化的像素占比（遮挡组用：墙必须真把这块挡住）。"""
    a = load_rgb(before_path)
    b = load_rgb(after_path)
    diff = np.abs(b - a).max(axis=2) > thr
    region = diff[bbox["y0"]:bbox["y1"] + 1, bbox["x0"]:bbox["x1"] + 1]
    return float(region.mean()) if region.size else 0.0


# HUD 指纹：面板/热键栏/物品名一开就是十万量级近黑像素，关掉只剩地形阴影的千把个
# （实测 HUD 开 107039，HUD 关 0~2399）
HUD_DARK_RGB = 45
HUD_DARK_LIMIT = 20000


def hud_fingerprint(path: str) -> int:
    """整幅近黑像素数（r,g,b 全 < 45）。"""
    arr = np.asarray(Image.open(path).convert("RGB"), dtype=np.uint8)
    dark = (arr[:, :, 0] < HUD_DARK_RGB) & (arr[:, :, 1] < HUD_DARK_RGB) & (arr[:, :, 2] < HUD_DARK_RGB)
    return int(dark.sum())


def ensure_hud_off(br: "Bridge") -> dict:
    """把 HUD 关掉并**验证**（F1 是翻转键，实测同样的按法一会儿开一会儿关，盲按不算数）。"""
    path = os.path.join(SHOT_DIR, "probe", "hud-check.png")
    reads: list[int] = []
    for _ in range(4):
        br.shot_to(path)
        reads.append(hud_fingerprint(path))
        if reads[-1] <= HUD_DARK_LIMIT:
            break
        br.key("F1")
        time.sleep(0.6)
    ok = bool(reads) and reads[-1] <= HUD_DARK_LIMIT
    log("HUD 校验 near-black=%s → %s", reads, "已关" if ok else "按了 F1 仍开着（拍图会带 HUD 噪声）")
    return {"dark_px": reads, "ok": ok}


def run_shot_stats(before: str, after: str, colors: list[str] | None = None) -> dict:
    """调 tools/war_shot_stats.py 拿一份「门禁口径」读数（--json）。"""
    cmd = [sys.executable, STATS_TOOL, "--before", before, "--after", after, "--json"]
    if colors:
        cmd += ["--color"] + colors
    proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if proc.returncode != 0:
        return {"error": (proc.stderr or proc.stdout or "").strip()[-400:]}
    try:
        return json.loads(proc.stdout)
    except json.JSONDecodeError:
        return {"error": proc.stdout[:400]}


# ---------------------------------------------------------------- 城/相机 解析
CITY_LINE = re.compile(r"\[worldbox\] sim city: #(\d+) (.+?) 国(\d+) @(-?\d+),(-?\d+) 人口(\d+) 等级(\d+).*兵(\d+) 墙(\d+)")
THREE_LINE = re.compile(r"setup three：王国 #(\d+)「(.+?)」城 #(\d+)「(.+?)」@(-?\d+),(-?\d+) 人口 (\d+) tier (\d+)")
# 实测日志是「人口20」（口和数字之间没空格），别按 setup three 的「人口 192」写
SETTLE_OK = re.compile(r"settle 成功：城 #(\d+)「(.+?)」建好了 @(-?\d+),(-?\d+) 人口(\d+)")
# 实测：`[worldbox] travel city 4 → #4 前线城 (124.5, 110.0, 24.5)`——带查询参数、坐标是小数
TRAVEL_LINE = re.compile(r"travel city .*?→ #(\d+) .*?\((-?[\d.]+), (-?[\d.]+), (-?[\d.]+)\)")
# `/worldbox view picktest`：ground 是该像素视线打到远景地形的格，null = 打到天上
PICK_GROUND = re.compile(r"点选测试 screen=\((-?\d+),(-?\d+)\) hit=(\S+) ground=\((-?\d+),(-?\d+)\)")
# `/worldbox ui rects` 的首行：gui= 是 GUI 缩放后的尺寸（picktest 用的就是这套坐标）
RECT_GUI = re.compile(r"RECT-BEGIN guiScale=(\d+) window=(\d+)x(\d+) gui=(\d+)x(\d+)")


def parse_cities(lines: list[str]) -> list[dict]:
    out = []
    for line in lines:
        m = CITY_LINE.search(line)
        if m:
            out.append({"cid": int(m.group(1)), "name": m.group(2), "pid": int(m.group(3)),
                        "x": int(m.group(4)), "z": int(m.group(5)), "pop": int(m.group(6)),
                        "tier": int(m.group(7)), "troops": int(m.group(8)), "walls": int(m.group(9))})
    return out


def city_by_id(cities: list[dict], cid: int) -> dict | None:
    for c in cities:
        if c["cid"] == cid:
            return c
    return None


def read_city_list(br: Bridge) -> tuple[list[dict], str]:
    mark = br.log.mark()
    br.pcmd("worldbox sim city list")
    lines, _ = br.log.since(mark)
    # 日志是异步写的，等一下增量
    for _ in range(20):
        lines, _ = br.log.since(mark)
        if any("[worldbox] sim city: " in ln for ln in lines):
            break
        time.sleep(0.2)
    return parse_cities(lines), "\n".join(ln for ln in lines if "[worldbox] sim city" in ln)


# ---------------------------------------------------------------- 阶段：造世界
def stage_setup(br: Bridge, args, state: dict) -> dict:
    log("== setup：建世界 + 三国开局 + 落前线城 + 快进 %d 天", WARMUP_DAYS)
    st = br.state()
    log("客户端状态键：%s", ", ".join(sorted(st.keys())))
    if args.reuse and state.get("world"):
        # 断点续跑：世界早就备好了（state 里有锚城/前线城/机位），只把客户端重新塞回去
        log("--reuse：回到存档 %s，跳过开局与快进", state["world"])
        if not st.get("world"):
            log("enter → %s", json.dumps(br._req("/api/game/enter", {"world": state["world"]}),
                                         ensure_ascii=False)[:200])
        wait_for(lambda: br.state().get("player"), 300, "世界载入（player 非空）")
        time.sleep(3.0)
        br.pcmd("worldbox enter")
        time.sleep(3.0)
        br.speed0()
        state["hud"] = ensure_hud_off(br)   # 关 HUD 并验证：HUD 红字会污染血迹/战线色带
        return state
    if st.get("world"):
        # 客户端还赖在上一个世界里时 /api/game/create 会回 already_in_world，先退出去
        log("客户端还在世界 %s 里，先退出", st.get("world"))
        log("leave → %s", json.dumps(br._req("/api/game/leave", {}), ensure_ascii=False)[:200])
        wait_for(lambda: not br.state().get("world"), 180, "退回标题界面")
        time.sleep(2.0)
    log("建世界 %s seed=%s", args.world, args.seed)
    res = br.create_world(args.world, args.seed)
    log("create → %s", json.dumps(res, ensure_ascii=False)[:300])
    if not res.get("ok"):
        raise SystemExit("建世界失败：%s" % json.dumps(res, ensure_ascii=False)[:300])
    wait_for(lambda: br.state().get("player"), 300, "世界载入（player 非空）")
    time.sleep(3.0)

    br.pcmd("worldbox enter")
    time.sleep(4.0)
    br.speed0()
    state["hud"] = ensure_hud_off(br)   # 关 HUD 并验证：HUD 红字会污染血迹/战线色带

    # 三国开局
    mark = br.log.mark()
    br.pcmd("worldbox setup three %d" % args.seed)
    if not br.log.wait("setup three 完成", mark, timeout=600):
        lines, _ = br.log.since(mark)
        raise SystemExit("setup three 没完成，日志尾部：\n%s" % "\n".join(lines[-25:]))
    lines, _ = br.log.since(mark)
    ai_cities = []
    for line in lines:
        m = THREE_LINE.search(line)
        if m:
            ai_cities.append({"pid": int(m.group(1)), "pname": m.group(2), "cid": int(m.group(3)),
                              "name": m.group(4), "x": int(m.group(5)), "z": int(m.group(6)),
                              "pop": int(m.group(7)), "tier": int(m.group(8))})
    if len(ai_cities) != 3:
        raise SystemExit("没解析到 3 座开局城，只有 %d 座" % len(ai_cities))
    for c in ai_cities:
        log("开局城 #%d「%s」国%d @%d,%d 人口%d tier%d", c["cid"], c["name"], c["pid"], c["x"], c["z"],
            c["pop"], c["tier"])

    br.pcmd("worldbox setup go")
    time.sleep(1.0)
    br.speed0()

    # 进攻方：绿国（pid 2，THREE_COLORS[1]=0xFF59C36A）。绿填充混草色 ≈ (94,170,94)，
    # 落在血迹/火焰两个色带之外；破城后整块领土换主也不会污染色带。
    anchor = next((c for c in ai_cities if c["pid"] == 2), None)
    if anchor is None:
        anchor = max(ai_cities, key=lambda c: c["pop"])
        log("警告：没有 pid=2 的城，改用人口最多的 #%d", anchor["cid"])
    log("进攻方锚城 #%d「%s」@%d,%d 人口%d", anchor["cid"], anchor["name"], anchor["x"], anchor["z"],
        anchor["pop"])

    front = place_front_city(br, anchor)
    log("前线城 #%d @%d,%d（离锚城 %.1f 格）", front["cid"], front["x"], front["z"], front["dist"])

    # 玩家国 renown 要 >= 50 才能宣战；顺手让两座城长到 tier2/3 才够领土重叠
    log("快进 %d 天…", WARMUP_DAYS)
    t0 = time.time()
    br.tick(WARMUP_DAYS)
    log("快进完，用时 %.1fs", time.time() - t0)
    time.sleep(1.5)

    cities, raw = read_city_list(br)
    log("城列表：\n%s", raw or "(空)")
    front_now = city_by_id(cities, front["cid"])
    anchor_now = city_by_id(cities, anchor["cid"])
    if front_now is None:
        raise SystemExit("前线城在快进后不见了（被谁破了？）")
    if front_now["pid"] in {c["pid"] for c in ai_cities}:
        raise SystemExit("前线城被 AI 夺走了（现在国%d），换个种子重来" % front_now["pid"])
    if anchor_now is None:
        raise SystemExit("锚城不见了")
    if anchor_now["troops"] < 5:
        raise SystemExit("锚城兵只有 %d < 5，出不了兵（换种子重来）" % anchor_now["troops"])
    log("快进后：前线城 人口%d tier%d 兵%d 国%d ／ 锚城 人口%d tier%d 兵%d",
        front_now["pop"], front_now["tier"], front_now["troops"], front_now["pid"],
        anchor_now["pop"], anchor_now["tier"], anchor_now["troops"])

    # 机位
    mid_x = (anchor["x"] + front["x"]) / 2.0
    mid_z = (anchor["z"] + front["z"]) / 2.0
    ground = ground_top_of(br, front["cid"])
    near_cam = probe_near_camera(br, front)
    state.update({
        "world": args.world, "seed": args.seed,
        "cities": ai_cities, "anchor": anchor, "front": front,
        "front_after_warmup": front_now, "anchor_after_warmup": anchor_now,
        "player_pid": front_now["pid"],
        "camera": {
            "overview": {"x": round(mid_x), "y": OVERVIEW_Y, "z": round(mid_z),
                         "yaw": 0, "pitch": PITCH_DOWN},
            # 近景高度由 probe_near_camera 试拍定（travel city 报的 y 是方块世界地面，不是艺术地形）
            "near": near_cam,
        },
        "block_ground_top": ground,
        "warmup_day": WARMUP_DAYS,
    })
    log("俯瞰机位 (%s,%s,%s) 近景机位 (%s,%s,%s)（地面顶 y=%s）",
        state["camera"]["overview"]["x"], state["camera"]["overview"]["y"], state["camera"]["overview"]["z"],
        state["camera"]["near"]["x"], state["camera"]["near"]["y"], state["camera"]["near"]["z"], ground)
    return state


def ground_top_of(br: Bridge, cid: int) -> int:
    """借用 /worldbox travel city 的日志（旁观者落到 topY+30）反推 MC 方块地面顶。

    注意：这只是**方块世界**的地面，不是近景画的远景网格地形（海平面 66）。近景机位别用它。
    """
    mark = br.log.mark()
    br.pcmd("worldbox travel city %d" % cid)
    hits = br.log.wait("travel city", mark, timeout=20)
    if not hits:
        raise SystemExit("travel city 没回日志，拿不到地面高度")
    m = TRAVEL_LINE.search(hits[-1])
    if not m:
        raise SystemExit("travel city 日志解析不了：%s" % hits[-1])
    y = float(m.group(4))
    log("travel city → 落点 y=%.1f（旁观者 topY+30）", y)
    return int(round(y - 30))


def gui_size(br: Bridge) -> tuple[int, int]:
    """当前 GUI 缩放后的屏幕尺寸 —— picktest 的像素用的就是这套坐标。

    `/worldbox view picktest <x> <y>` 走 `SandboxInputHandler.camera()` →
    `Window.getGuiScaledWidth/Height` 归一化，和截图那 854x480 的帧缓冲不是一回事
    （GUI 缩放 2 档时只有 427x240，直接拿帧缓冲坐标去点会把射线甩到画面外）。
    档位别自己猜，问客户端要 `RECT-BEGIN` 那行。
    """
    mark = br.log.mark()
    br.cmd("/worldbox ui rects")
    hits = br.log.wait("RECT-BEGIN", mark, timeout=20)
    m = RECT_GUI.search(hits[-1]) if hits else None
    if not m:
        raise SystemExit("拿不到 GUI 缩放尺寸（/worldbox ui rects 没回 RECT-BEGIN）：%s"
                         % (hits[-1] if hits else "无日志"))
    log("GUI 尺寸 %sx%s（窗口 %sx%s，缩放 %s 档）", m.group(4), m.group(5), m.group(2), m.group(3), m.group(1))
    return int(m.group(4)), int(m.group(5))


def pick_ground(br: Bridge, gw: int, gh: int, ndc_x: float, ndc_y: float) -> dict:
    """问客户端：屏幕 (ndc_x,ndc_y) 这条视线打到远景地形的哪一格；null = 打到天上。

    ndc 取 [-1,1]，(-1,-1) 是左下角、(0,0) 是正中。走的是和左键点选、和渲染同一条射线
    （`ViewCommands.pickTest` → `ScreenRay.pick` + `FarTerrainClient.surfaceYAt`），
    所以这是**几何判据**：天上再像地形、地形再像天，都骗不过它（像素判据做不到）。
    """
    sx = int(round((ndc_x + 1.0) * 0.5 * (gw - 1)))
    sy = int(round((1.0 - (ndc_y + 1.0) * 0.5) * (gh - 1)))
    mark = br.log.mark()
    br.cmd("/worldbox view picktest %d %d" % (sx, sy))
    hits = br.log.wait("点选测试", mark, timeout=20)
    line = hits[-1] if hits else ""
    m = PICK_GROUND.search(line)
    ground = None
    if m and m.group(4) != "null":
        ground = (int(m.group(4)), int(m.group(5)))
    return {"ndc": [round(ndc_x, 2), round(ndc_y, 2)], "screen": [sx, sy], "ground": ground, "raw": line}


def probe_ground_y(br: Bridge, x: float, z: float, yaw: float, gw: int, gh: int,
                   probe_y: int = SEA_LEVEL + 79, pitch: float = 70.0) -> dict:
    """站高低头打一枪，反解**远景地形**的高度（`FarTerrainClient.surfaceYAt` 的 y）。

    相机在 (x, probe_y, z)、pitch=70° 时中线射线水平前进 h 格落地，落差 = h·tan(70°)
    ⇒ 地表 y = probe_y - h·tan(70°)。h 用落点格中心算（格宽 1 → 高度误差 ±2 格，够摆机位）。
    `travel city` 报的是 MC 方块地面（这世界只有 y≈-6），和远景网格不是一套，别混。
    """
    cam = {"x": x, "y": float(probe_y), "z": z, "yaw": yaw, "pitch": float(pitch)}
    place_camera(br, cam, "NEAR")
    p = pick_ground(br, gw, gh, 0.0, 0.0)
    g = p["ground"]
    if g is None:
        return {"ok": False, "probe_y": probe_y, "pitch": pitch, "pick": p}
    h = math.hypot(g[0] + 0.5 - x, g[1] + 0.5 - z)
    return {"ok": True, "probe_y": probe_y, "pitch": pitch, "ground": list(g),
            "h": round(h, 2), "ground_y": round(probe_y - h * math.tan(math.radians(pitch)), 1),
            "pick": p}


def place_camera(br: Bridge, cam: dict, want: str) -> dict:
    """摆机位并**复核真实朝向**，对上了才返回。

    坑 1：`SandboxCameraController.enterOverview()` 进俯瞰段时把玩家朝向存档，
    回近景那一帧 `releaseRotation()` 再原样写回（`OverviewOrientation.exit()` 之后清空）。
    所以「先 tp 俯瞰、再 tp 近景」这种写法里，近景那次 tp 设的角度会在相位翻转的瞬间被存档
    盖掉——存档若是抬头就是整幅天空（Item 104 的 G169/G172 就是这么废的）。
    存档 exit 后清空，等相位真的翻过去再补一次 tp 就能钉住；这里再用 `view info` 的相机
    pitch/yaw 验一遍（这一行是主相机看矢量反算的，不是抄玩家字段）。

    坑 2：`ViewState.phase` 只看相机高度（相对海平面 > overviewAbove=120 → OVERVIEW，
    < nearBelow=80 → NEAR，中间带保持原相位），且要 400ms 停留 + 渐变才翻。
    **必须先 tp 到目标高度再等相位**，顺序反了永远等不到（相机不动相位不会自己变）。
    """
    expect_pitch = 90.0 if want == "OVERVIEW" else float(cam["pitch"])
    for attempt in range(1, 5):
        br.tp(cam["x"], cam["y"], cam["z"], cam["yaw"], cam["pitch"])   # 先挪高度，相位才会翻
        wait_phase(br, want, timeout=20.0)
        time.sleep(0.4)          # 渐变收尾那一帧才会 releaseRotation，等它写完
        br.tp(cam["x"], cam["y"], cam["z"], cam["yaw"], cam["pitch"])   # 补盖存档朝向
        time.sleep(0.35)
        _, proj = br.view_info()
        pitch, yaw = proj.get("pitch"), proj.get("yaw")
        # 读不到朝向 ≠ 朝向对了：解析失败必须当失败再试（否则「核对」形同虚设，
        # 而近景拍的就是抬头/低头反了的方向，判据照样过、画面照样没有血迹）。
        if pitch is None or yaw is None:
            log("机位复核（%s 第%d次）读不到朝向（%s）→ 当失败重试", want, attempt,
                (proj.get("raw") or "").strip())
            continue
        dpitch = abs(pitch - expect_pitch)
        dyaw = abs(yaw - cam["yaw"]) % 360.0
        dyaw = min(dyaw, 360.0 - dyaw)
        log("机位复核（%s 第%d次）pitch=%.1f/要%.1f yaw=%.1f/要%.1f", want, attempt, pitch,
            expect_pitch, yaw, cam["yaw"])
        if dpitch <= 3.0 and dyaw <= 3.0:
            return proj
    raise SystemExit("机位朝向复核 4 次都没对上（读不到或角度差太多），不拍了：%s"
                     % json.dumps(cam, ensure_ascii=False))


def terrain_seen(br: Bridge, cam: dict, gw: int, gh: int) -> list[dict]:
    """竖中线打五档视线，看落到远景地形的哪几格（顺带量落点离相机多远）。

    离相机 < 8 格的落点一律作废：相机埋在地里时射线第一步就撞到自己那格，
    那也是「非 null」，不算「看得见地形」。
    """
    out = []
    for ndc_y in NEAR_PROBE_NDC_Y:
        p = pick_ground(br, gw, gh, 0.0, ndc_y)
        g = p["ground"]
        if g is not None:
            p["dist"] = round(math.hypot(g[0] - cam["x"], g[1] - cam["z"]), 1)
            if p["dist"] < 8.0:
                p["ground"] = None      # 相机自己那格：埋在地下也会「命中」，不算看见地形
                p["buried"] = True
        out.append(p)
    return out


def aim_at_target(br: Bridge, cam: dict, target: dict, gw: int, gh: int,
                  lo: float = 1.0, hi: float = 70.0, tol: float = 10.0, tries: int = 9) -> dict:
    """二分 pitch，把目标城那格摆到画面正中。

    「离地 30、退 55 ⇒ 城在视线下方 28.6°」只在相机脚下和目标地表等高时成立；远景地形
    五六十格内差十几格就能把城顶出画面。这里直接问客户端中心射线落在哪一格，
    按落点 z 和目标 z 的差二分 —— 和渲染共用同一条射线，地形再野也不会算偏。
    """
    toward = -1.0 if (cam["yaw"] % 360.0) > 90.0 else 1.0   # 视线前进方向在 z 上的符号（yaw=180 朝 -z）
    best = {"center_ground": None, "dz": None, "pitch": cam["pitch"], "ok": False}
    lo_p, hi_p = lo, hi
    for i in range(tries):
        p = (lo_p + hi_p) / 2.0
        cam["pitch"] = round(p, 2)
        place_camera(br, cam, "NEAR")
        g = pick_ground(br, gw, gh, 0.0, 0.0)["ground"]
        if g is None:
            log("瞄准 pitch=%.1f 中线打到天上 → 需要更低头的角度", p)
            lo_p = p
            continue
        past = (g[1] - target["z"]) * toward        # >0 = 落点已越过目标城（视线太平）
        dz = g[1] - target["z"]
        log("瞄准 pitch=%.1f 中线落点 (%d,%d) 目标 (%d,%d) dz=%+d", p, g[0], g[1], target["x"], target["z"], dz)
        if best["center_ground"] is None or abs(dz) < abs(best["dz"]):
            best = {"center_ground": list(g), "dz": dz, "pitch": cam["pitch"], "ok": abs(dz) <= tol}
        if abs(dz) <= tol and abs(g[0] - target["x"]) <= tol:
            break
        if past > 0:
            lo_p = p                # 越过目标 = 角度太小，往陡里走
        else:
            hi_p = p
    cam["pitch"] = best["pitch"]
    place_camera(br, cam, "NEAR")
    if abs(best["dz"] or 0) > 25:
        raise SystemExit("近景瞄准失败：中线落点离前线城 %+d 格，城多半不在画面里（%s）"
                         % (best["dz"] or 0, json.dumps(best, ensure_ascii=False)))
    if not best["ok"]:
        log("警告：近景瞄准只收敛到 dz=%+d 格（容差 %.0f），城可能偏出画面中线", best["dz"] or 0, tol)
    return best


def probe_near_camera(br: Bridge, front: dict) -> dict:
    """近景机位：高度按远景地形量出来、朝向必须复核、俯仰按目标城二分。

    高度不能信 travel city 给的 y：那报的是沙盘里 **MC 方块** 的地面（这世界只有 y≈-6），
    而近景画的是远景网格那层地形（海平面 66、地表 66~100）——按 -6+30 摆相机会埋进地里。
    先站在 y=145（海平面 +79，仍在 NEAR 段）低头 70° 打一枪，用落点反解地表高度，
    再按「地表 + NEAR_UP」摆机位；量不出来才退回从高往低逐档试拍（取最低可见档 + NEAR_UP）。

    「看得见地形」的判据以前是像素（下半屏亮度>30、色数>500），天空+云也能过，七档全过、
    lowest 恒等于最后一档，等于没判据。现在改成 picktest 的几何读数（同渲染同一条射线）。
    """
    z_sign = -1.0 if front["z"] - NEAR_BACK >= 8 else 1.0
    z = front["z"] + z_sign * NEAR_BACK
    yaw = 0.0 if z_sign < 0 else 180.0
    gw, gh = gui_size(br)
    samples: list[dict] = []

    def sample(y: int) -> bool:
        cam = {"x": front["x"], "y": float(y), "z": z, "yaw": yaw, "pitch": float(NEAR_PITCH)}
        place_camera(br, cam, "NEAR")
        seen = terrain_seen(br, cam, gw, gh)
        ok = any(s["ground"] is not None for s in seen)
        samples.append({"y": y, "terrain_seen": ok, "picks": seen})
        log("近景探位 y=%d 地形可见=%s 落点=%s", y, ok,
            [(s["ndc"][1], s["ground"], s.get("dist")) for s in seen])
        return ok

    meas = probe_ground_y(br, front["x"], z, yaw, gw, gh)
    y = None
    lowest = None
    if meas.get("ok"):
        cand = int(round(meas["ground_y"] + NEAR_UP))
        cand = max(SEA_LEVEL + 20, min(cand, SEA_LEVEL + 78))
        log("近景地表量测：y=%d 低头 %.0f° 落点 %s 水平 %.1f 格 → 地表 y≈%.1f，机位 y=%d（离地 %d 格）",
            meas["probe_y"], meas["pitch"], meas["ground"], meas["h"], meas["ground_y"],
            cand, cand - int(round(meas["ground_y"])))
        if sample(cand):
            y = cand
        else:
            log("警告：量测高度 y=%d 看不到地形（地表 y≈%.1f），退回逐档试拍", cand, meas["ground_y"])
    else:
        log("近景地表量测打空（y=%d 低头 %.0f° 落点 null），退回逐档试拍",
            meas["probe_y"], meas["pitch"])
    if y is None:
        for yy in NEAR_PROBE_YS:
            if sample(yy):
                lowest = yy
        if lowest is None:
            raise SystemExit("近景探位 %s 全打不到地形（picktest ground 全 null），机位朝向/高度不对：%s"
                             % (list(NEAR_PROBE_YS), json.dumps(samples, ensure_ascii=False)))
        y = min(lowest + NEAR_UP, SEA_LEVEL + 75)
    cam = {"x": front["x"], "y": float(y), "z": z, "yaw": yaw, "pitch": float(NEAR_PITCH)}
    aim = aim_at_target(br, cam, front, gw, gh)
    log("近景机位 (%s,%s,%s) yaw=%.0f pitch=%.1f（%s；中线落点 %s）",
        front["x"], y, z, yaw, cam["pitch"],
        "地表量测 + %d" % NEAR_UP if lowest is None else "逐档最低可见 %d + %d" % (lowest, NEAR_UP),
        aim.get("center_ground"))
    return {"x": front["x"], "y": y, "z": z, "yaw": yaw, "pitch": cam["pitch"],
            "gui_size": [gw, gh], "ground_probe": meas, "probe_lowest_visible": lowest,
            "probe": samples, "aim": aim}


def place_front_city(br: Bridge, anchor: dict) -> dict:
    """在锚城周围 100~118 格的一圈候选点上试建城，第一个成功的留下。"""
    tried = 0
    fails: dict[str, int] = {}
    last_reason = ""
    for radius in range(RING_R_MIN, RING_R_MAX + 1, RING_R_STEP):
        for deg in range(0, 360, RING_DEG_STEP):
            if tried >= MAX_SETTLE_TRIES:
                raise SystemExit("试了 %d 个落点都建不了城，最后原因：%s" % (tried, last_reason))
            rad = math.radians(deg)
            x = int(round(anchor["x"] + radius * math.cos(rad)))
            z = int(round(anchor["z"] + radius * math.sin(rad)))
            if x < 8 or z < 8:          # 锚城贴着地图角时，一半的环会伸到界外
                continue
            tried += 1
            # 站高一点：settle 用的是 player.pick(REACH=256) 的射线落点，
            # 从 y=150 垂直往下一定够得着地面（地形 60~100），y=100 会打空在山坡上。
            br.tp(x, 150, z, 0, PITCH_DOWN)
            mark = br.log.mark()
            br.pcmd("worldbox settle " + FRONT_NAME)
            hits = br.log.wait("settle ", mark, timeout=15)
            joined = "\n".join(hits)
            m = SETTLE_OK.search(joined)
            if m:
                cid = int(m.group(1))
                fx, fz = int(m.group(3)), int(m.group(4))
                dist = math.hypot(fx - anchor["x"], fz - anchor["z"])
                br.speed0()
                if dist >= 120.0:
                    raise SystemExit("前线城 #%d 离锚城 %.1f 格 ≥ 120，两城领土不重叠 → 画不出战线" % (cid, dist))
                return {"cid": cid, "name": m.group(2), "x": fx, "z": fz, "dist": dist,
                        "pid": 0, "tries": tried}
            reason = ""
            for line in hits:
                if "settle 失败" in line:
                    reason = line.split("——")[-1].strip()
            key = reason[:40] or "(没日志)"
            fails[key] = fails.get(key, 0) + 1
            last_reason = key
            if tried % 20 == 0:
                log("落点试了 %d 个，失败原因分布：%s", tried, fails)
    raise SystemExit("试了 %d 个落点都建不了城，最后原因：%s" % (tried, last_reason))


# ---------------------------------------------------------------- 阶段：G168
def stage_g168(br: Bridge, args, state: dict) -> dict:
    log("== G168：宣战前后同机位，数纯 #D32F2F 战线红")
    ov = state["camera"]["overview"]
    proj = place_camera(br, ov, "OVERVIEW")
    time.sleep(1.5)
    log("投影：%s", proj.get("raw", proj))
    war_before, rec_before = br.view_war()
    log("宣战前 view war：%s", war_before)
    br.shot("g168-before.png")
    if rec_before.get("wars", 0) != 0:
        log("警告：宣战前 wars=%s（本来应该是 0，AI 可能自己先打起来了）", rec_before.get("wars"))

    anchor = state["anchor"]
    res = br.pcmd("worldbox diplo send DECLARE_WAR %d" % anchor["pid"])
    log("宣战回执：%s", json.dumps(res, ensure_ascii=False)[:300])
    br.speed0()
    # 战备期 5 天，进 WAR 才算；必要时多补两天
    killed = 0
    for extra in (6, 1, 1, 1):
        br.tick(extra)
        _, rec = br.view_war()
        log("宣战 +%d 天后 wars=%s phase=%s", extra, rec.get("wars"), rec.get("phase"))
        if rec.get("wars", 0) >= 1:
            break
    else:
        raise SystemExit("宣战后补了好几天 wars 还是 0，宣战没成")
    time.sleep(11.0)          # 让聊天栏的宣战回执淡出，别糊在截图上
    wait_phase(br, "OVERVIEW", timeout=20)
    war_after, rec_after = br.view_war()
    log("宣战后 view war：%s", war_after)
    br.shot("g168-after.png")
    return {"overview": proj, "war_before_line": war_before, "war_before": rec_before,
            "war_after_line": war_after, "war_after": rec_after,
            "shots": {"before": shot_path("g168-before.png"), "after": shot_path("g168-after.png")}}


# ---------------------------------------------------------------- 阶段：G171
def stage_g171(br: Bridge, args, state: dict) -> dict:
    log("== G171：同一支行军军队隔一天两帧，量虚线端点位移与线长")
    ov = state["camera"]["overview"]
    place_camera(br, ov, "OVERVIEW")
    time.sleep(1.0)
    br.pcmd("worldbox sim march %d" % MARCH_SPEED)
    br.speed0()

    front = state["front"]
    anchor = state["anchor"]
    order = [anchor["cid"]] + [c["cid"] for c in state["cities"] if c["cid"] != anchor["cid"]]
    started = False
    for cid in order:
        mark = br.log.mark()
        res = br.pcmd("worldbox sim attack %d %d" % (cid, front["cid"]))
        log("sim attack %d → %d：%s", cid, front["cid"], json.dumps(res, ensure_ascii=False)[:200])
        time.sleep(0.6)
        war_line, rec = br.view_war()
        if rec.get("line", 0) >= 1:
            started = True
            state["attacker_cid"] = cid
            log("军队出发（进攻城 #%d）：%s", cid, war_line)
            break
    if not started:
        raise SystemExit("sim attack 起不来军队（所有候选城都没成），最后回执：%s" % res)

    # 开拍前的军队起点：量线长要用它当基准。G168 宣战后战备期军队已经在走（默认速度 4 格/天），
    # 这时它离锚城中心已经不是 0 格了——按「城中心→前线城 = 100 格」算期望会把这段算丢。
    time.sleep(0.8)
    _, rec_pre = br.view_war()
    state["g171_pre"] = rec_pre
    log("开拍前军队起点：line=%s marchq=%s march0=%s", rec_pre.get("line"), rec_pre.get("marchq"),
        rec_pre.get("march0"))
    if rec_pre.get("line") != 1:
        log("警告：开拍前 line=%s（不是 1），后面 march0 可能串到别的军队", rec_pre.get("line"))

    # 先让军队走 3 天，离开锚城的名牌/横幅区：虚线靠外那一端要落在走廊中段，
    # 否则它和城的界面像素在差分里糊成一团，量出来的「端点」其实是横幅。
    br.tick(3)
    time.sleep(1.0)
    wait_phase(br, "OVERVIEW", timeout=20)
    _, rec_t0 = br.view_war()
    br.shot("g171-t0.png")
    br.shot("g171-t0-check.png")   # 同状态再拍一帧：验证机位稳、差分噪声底
    br.tick(1)
    time.sleep(1.0)
    wait_phase(br, "OVERVIEW", timeout=20)
    _, rec_t1 = br.view_war()
    br.shot("g171-t1.png")
    log("t0 %s ／ t1 %s", rec_t0.get("raw"), rec_t1.get("raw"))
    state["g171_days"] = {"t0": 3, "t1": 4}
    state["march_speed"] = MARCH_SPEED
    return {"march_speed": MARCH_SPEED, "attacker_cid": state.get("attacker_cid"),
            "days_marched": {"t0": 3, "t1": 4},
            "t0": rec_t0.get("raw"), "t1": rec_t1.get("raw"),
            "war": {"t0": rec_t0, "t1": rec_t1},
            "shots": {k: shot_path("g171-%s.png" % k) for k in ("t0", "t1")}
            | {"t0_check": shot_path("g171-t0-check.png")}}


def wait_stains_gone(br: Bridge, timeout: float = 20.0) -> dict:
    """等血迹过期（寿命 10s，墙钟计时，不受 sim speed 影响）——拍差分基准帧之前必须干净。"""
    rec: dict = {}
    deadline = time.time() + timeout
    while time.time() < deadline:
        _, rec = br.view_war()
        if rec.get("stains", 0) == 0:
            return rec
        time.sleep(0.4)
    return rec


def poll_battle(br: Bridge, seconds: float) -> dict | None:
    """轮询到 stains>0：返回那一刻的 view war 读数（含 captured / bloodq / marchq）。"""
    deadline = time.time() + seconds
    while time.time() < deadline:
        _, rec = br.view_war()
        if rec.get("stains", 0) > 0:
            return rec
        time.sleep(0.05)
    return None


def wait_until(t0: float, seconds: float) -> None:
    while time.time() - t0 < seconds:
        time.sleep(0.05)


def build_wall(br: Bridge, cam: dict, target: dict, ground_y: float,
               watch: list | None = None) -> dict:
    """相机与战场之间立一堵石墙（遮挡组取证用），返回 fill 的返回串；清墙也在这里做。

    墙是竖直面：法线在水平面上，位于相机到城中心连线的 35% 处，厚 1 格、宽 17 格。
    墙顶**不能再按固定 16 格高**：近景相机在 y=99 俯视，视线越过 z=61 那个平面时仍有 ~91 格高，
    固定 83 格顶的墙只盖住方框下缘（历史读数 footprint_changed_frac=0.1、残留 9 个血点）。
    现在按「相机到观察点（战场方框四角 + 火焰窗口上沿）的视线在墙平面上的最高交点 + 3 格」算顶。
    之后必须 `fill ... air` 清掉，别把墙留给后面的帧。
    """
    dx, dz = target["x"] - cam["x"], target["z"] - cam["z"]
    length = math.hypot(dx, dz) or 1.0
    ux, uz = dx / length, dz / length
    px, pz = -uz, ux                     # 水平视线方向转 90°
    dist = min(18.0, length * 0.35)
    cx, cz = cam["x"] + ux * dist, cam["z"] + uz * dist
    base = int(round(ground_y)) - 2
    width = 8
    # 墙平面近似取 z=cz（墙厚 1 格），逐条视线求交点高度，取最高再抬 3 格
    pts = watch or [(target["x"] + ox, ground_y, target["z"] + oz)
                    for ox in (-BLOOD_FOOTPRINT_BLOCKS, BLOOD_FOOTPRINT_BLOCKS)
                    for oz in (-BLOOD_FOOTPRINT_BLOCKS, BLOOD_FOOTPRINT_BLOCKS)]
    hits = []
    for (wx, wy, wz) in pts:
        denom = cam["z"] - wz
        if abs(denom) < 1e-6:
            continue
        t = (cam["z"] - cz) / denom
        if not (0.0 < t < 1.0):
            continue
        hits.append(cam["y"] + t * (wy - cam["y"]))
    top = int(math.ceil(max(hits) + 3.0)) if hits else int(round(cam["y"])) + 6
    corners = [(cx + px * s, cz + pz * s) for s in (-width, width)]
    xs = [int(round(c[0])) for c in corners] + [int(round(cx))]
    zs = [int(round(c[1])) for c in corners] + [int(round(cz))]
    box = [min(xs), base, min(zs), max(xs), top, max(zs)]
    stone = "fill %d %d %d %d %d %d minecraft:stone" % tuple(box)
    air = "fill %d %d %d %d %d %d minecraft:air" % tuple(box)
    res_stone = br.pcmd(stone)
    built = "error" not in res_stone
    time.sleep(0.6)
    return {"built": built, "box": box, "wall_command": stone, "clear_command": air,
            "wall_result": str(res_stone)[:200], "cam_to_target_blocks": round(length, 1),
            "ray_max_y": round(max(hits), 2) if hits else None, "wall_plane_z": round(cz, 2)}


def clear_wall(br: Bridge, wall: dict) -> dict:
    """把 build_wall 立的墙填回空气（失败只记日志，不阻断读数）。"""
    if not wall.get("built"):
        return {"ok": False, "note": "墙没建成，无需清"}
    res = br.pcmd(wall["clear_command"])
    time.sleep(0.5)
    return {"ok": "error" not in res, "result": str(res)[:200]}


def stage_battle(br: Bridge, args, state: dict) -> dict:
    """G169 / G170 / G172：一场战斗，全部在**近景同一机位**连拍。

    为什么改到近景（上一轮三条全挂的原因）：俯瞰分支里血迹/火焰带深度测试画（WarArtLayer.render
    传 overview=true），而它们画在城中心、正是房子最密的地方 ⇒ 实测 stains=35 而屏幕上一个血点
    都没有。近景分支是 depthTest=false（画在最上层），只要相机在就看得见。
    """
    log("== G169/G170/G172：一场战斗，近景同机位连拍")
    ov, near = state["camera"]["overview"], state["camera"]["near"]
    front = state["front"]
    ai_pids = {c["pid"] for c in state["cities"]}

    # 0) 近景战前干净帧：三组图共用的差分基准
    place_camera(br, near, "NEAR")
    time.sleep(1.0)      # 相位翻转在 progress>=0.5，投影还在 blend（dwell 400ms + fade 300ms）
    war_clean, rec_clean = br.view_war()
    br.shot("g172-clean.png")
    log("近景战前干净帧：%s", war_clean)
    if rec_clean.get("stains", 0):
        log("警告：进 battle 时近景就有血迹（%s），差分基准不干净", rec_clean.get("raw"))

        # 1) 回俯瞰，把上一场留下的血迹等干净
    place_camera(br, ov, "OVERVIEW")
    rec_gone = wait_stains_gone(br, 20.0)
    if rec_gone.get("stains", 0):
        log("警告：等 20s 血迹还没散（%s），照常往下走", rec_gone.get("raw"))

    # 2) 点一支攻城的军队：守军弱，攻方兵力越大越可能破城（captured>0 才是 G170 要的那一帧）
    br.pcmd("worldbox sim march 32")          # 攻方要远，行军速度拉满
    br.speed0()
    cities_now, _ = read_city_list(br)
    pool = [c for c in cities_now if c["pid"] in ai_pids] or cities_now
    attacker = None
    for c in sorted(pool, key=lambda c: -c.get("troops", 0)):
        if c["cid"] == front["cid"] or c.get("troops", 0) < 5:
            continue
        br.pcmd("worldbox sim attack %d %d" % (c["cid"], front["cid"]))
        br.speed0()
        time.sleep(0.6)
        _, rec = br.view_war()
        if rec.get("line", 0) >= 1:
            attacker = c
            break
        log("城 #%d（人口%d 兵%d）出不了兵：%s", c["cid"], c["pop"], c.get("troops", 0),
            rec.get("raw"))
    if attacker is None:
        raise SystemExit("所有 AI 城都出不了兵（前线城守军太弱），拍不了战斗")
    log("攻方：城 #%d「%s」人口%d 兵%d → 前线城 #%d", attacker["cid"], attacker["name"],
        attacker["pop"], attacker.get("troops", 0), front["cid"])

    # 3) 一天一天推进，抓到破城那一场（captured>0 才画火焰）
    first_battle = None
    captured = None
    captured_at = None
    days = 0
    for step in range(80):
        rec_gone = wait_stains_gone(br, 20.0)
        if rec_gone.get("stains", 0):
            log("第 %d 步：上一场血迹还没散，跳过", step)
            continue
        br.shot("g169-pre.png")
        br.tick(1)
        days += 1
        hit = poll_battle(br, 4.0)
        if hit is None:
            if (rec_gone.get("line") or 0) == 0:
                log("第 %d 步：line=0（军队没了）且没留血迹", step)
                break
            log("第 %d 步推进完，没打仗（%s）", step, rec_gone.get("raw"))
            continue
        log("第 %d 步开打：%s", step, hit.get("raw"))
        if first_battle is None:
            first_battle = hit
        if hit.get("captured", 0) > 0:
            captured = hit
            captured_at = time.time()
            break
        log("……这场没破城（captured=0，stains=%s），继续推进", hit.get("stains"))
    if captured is None:
        log("警告：推进 %d 天没等到破城（captured>0）⇒ G170 记未通过；G169/G172 用第一场战斗的帧",
            days)
    battle = captured or first_battle
    if battle is None:
        raise SystemExit("推进 %d 天一场仗都没打起来" % days)
    log("破城：%s（第 %d 天）", "是" if captured else "否", days)

    # 4) 近景连拍：破城/战斗帧 → 2s → 13s（同一机位，差别只有血迹寿命）
    t0 = time.time()
    place_camera(br, near, "NEAR")
    time.sleep(1.2)      # 相位翻转在 progress>=0.5，投影还在 blend（dwell 400ms + fade 300ms）；
                         # 不等就拍，g169-2s 与干净帧的差分里会全是投影渐变
    war_fire, rec_fire = br.view_war()
    br.shot("g170-fire.png")
    t_fire = time.time() - t0
    log("t=%.2fs 战斗帧（近景）：%s", t_fire, war_fire)

    wait_until(t0, 3.0)
    # z-fight 取证开关（协调者 2026-12-08 定）：血迹 alpha 按墙钟衰减（WarArtGeometry.bloodArt 的
    # age = nowNanos - bornNanos），是产品行为；而两次 HTTP 截图之间真实会隔 1~1.5 秒，期间 alpha
    # 还在走 —— 不钉住时钟，两帧比的就是这段时间的衰减，不是空间抖动。只在这一对帧上开，
    # 拍完立刻关：后面的 5.5s / 13s 读数必须照真实时间衰减。
    freeze_on = br.cmd("/worldbox view war freeze on")
    war_2s, rec_2s = br.view_war()
    br.shot("g169-2s.png")
    t_2s = time.time() - t0
    # 防 z-fight 对照帧：机位/世界都不动，紧接着再拍一张。血迹几何是静态的，
    # 两帧在血迹色带里的像素差应该只剩渲染噪声；有差异说明覆盖层在跟地面打架。
    war_2s_b, rec_2s_b = br.view_war()
    br.shot("g169-2s-b.png")
    freeze_off = br.cmd("/worldbox view war freeze off")
    war_unfrozen, rec_unfrozen = br.view_war()
    log("t=%.2fs 血迹帧（近景）：%s；对照帧 bloodq=%s nearq=%s；衰减时钟 %s→%s→关后 %s",
        t_2s, war_2s, rec_2s_b.get("bloodq"), rec_2s_b.get("nearq"),
        rec_2s.get("freeze"), rec_2s_b.get("freeze"), rec_unfrozen.get("freeze"))

    # 2.5) 遮挡组：在相机与战场之间立一堵墙，血迹必须被墙挡住（深度测试有效的证明）；
    #     立墙前后机位世界都不动，所以这张图必须跟干净帧比。墙拍完立刻清掉。
    ground_y = float((near.get("ground_probe") or {}).get("ground_y") or SEA_LEVEL + 3)
    # 墙顶按「视线最高交点」算：取战场方框四角（地面）与火焰窗口四角（含 +20 格高）两组观察点，
    # 墙必须同时挡住血点和火焰，否则只是把方框下缘盖住（历史读数 frac=0.1）。
    wall_watch = [(front["x"] + ox, ground_y, front["z"] + oz)
                  for ox in (-BLOOD_FOOTPRINT_BLOCKS, BLOOD_FOOTPRINT_BLOCKS)
                  for oz in (-BLOOD_FOOTPRINT_BLOCKS, BLOOD_FOOTPRINT_BLOCKS)]
    wall_watch += [(front["x"] + ox, ground_y + FLAME_TOP_BLOCKS, front["z"] + oz)
                   for ox in (-FLAME_BLOCKS, FLAME_BLOCKS)
                   for oz in (-FLAME_BLOCKS, FLAME_BLOCKS)]
    wall = build_wall(br, near, front, ground_y, watch=wall_watch)
    war_occl, rec_occl = br.view_war()
    br.shot("g-occl.png")
    wall_clear = clear_wall(br, wall)
    log("遮挡组：墙=%s（箱 %s）血迹帧 war=%s；清墙 %s", wall["built"], wall["box"], war_occl,
        wall_clear["ok"])

    wait_until(t0, 5.5)
    war_near, rec_near = br.view_war()
    br.shot("g172-near.png")

    wait_until(t0, 13.0)
    war_13s, rec_13s = br.view_war()
    br.shot("g169-13s.png")
    t_13s = time.time() - t0
    # 13 秒帧的噪声基线：同机位、同状态、世界不动，紧接着再拍一张。
    # G169 的「13 秒 ≈ 0」要用这条基线判 1px 是噪声还是真血迹（协调者 2026-12-08 定的口径）。
    war_13s_b, rec_13s_b = br.view_war()
    br.shot("g169-13s-b.png")
    log("t=%.2fs 消失帧（近景）：%s；基线帧 nearq=%s", t_13s, war_13s, rec_13s_b.get("nearq"))

    # 战场方框：把城中心 ±14 格（血迹覆盖半径）投到近景屏幕上，血迹读数就只在这个框里算，
    # 免得 HUD 名牌/卡片里的红色文字混进来
    width, height = img_size_of(shot_path("g169-2s.png"))
    gy = float((near.get("ground_probe") or {}).get("ground_y") or ground_y)
    footprint = footprint_bbox(near, width, height, front["x"], front["z"], gy)
    log("战场方框：地面 y=%.1f 城 (%.1f,%.1f) → %s", gy, front["x"], front["z"], footprint)
    # 火焰窗口：火焰画在城建顶上（surface+BLOOD_LIFT），比地面方框高得多，单独算一个盒子
    flame_box = flame_bbox(near, width, height, front["x"], front["z"], gy)
    log("火焰窗口：地面 y=%.1f → %s", gy, flame_box)

    # 5) 回俯瞰补一张破城帧（俯瞰里火焰大概率被房子挡住，只作旁证）
    place_camera(br, ov, "OVERVIEW")
    br.shot("g170-fire-overview.png")

    return {
        "attacker": {"cid": attacker["cid"], "name": attacker["name"], "pop": attacker["pop"],
                     "troops": attacker.get("troops", 0)},
        "front": front,
        "days_to_battle": days,
        "captured": bool(captured),
        "first_battle_view": first_battle.get("raw"),
        "fire": {"war": war_fire, "t": round(t_fire, 2), "rec": rec_fire,
                 "captured_age_s": round(time.time() - captured_at, 2) if captured_at else None},
        "s2": {"war": war_2s, "t": round(t_2s, 2), "rec": rec_2s},
        "s2b": {"war": war_2s_b, "rec": rec_2s_b},
        # z-fight 取证开关的状态（两帧都必须是 on，否则这对帧的 alpha 还在衰减、判据不成立）
        "zfight_freeze": {"frozen_at_s2": rec_2s.get("freeze"),
                          "frozen_at_s2b": rec_2s_b.get("freeze"),
                          "after_off": rec_unfrozen.get("freeze"),
                          "cmd_on_ok": (freeze_on or {}).get("ok"),
                          "cmd_off_ok": (freeze_off or {}).get("ok")},
        "s13": {"war": war_13s, "t": round(t_13s, 2), "rec": rec_13s},
        "s13b": {"war": war_13s_b, "rec": rec_13s_b},
        "near_clean": {"war": war_clean, "rec": rec_clean},
        "near": {"war": war_near, "rec": rec_near},
        "occl": {"war": war_occl, "rec": rec_occl},
        "wall": {"built": wall["built"], "box": wall["box"],
                 "cam_to_target_blocks": wall["cam_to_target_blocks"],
                 "cleared": wall_clear.get("ok"),
                 "clear_note": "" if wall_clear.get("ok") else wall_clear.get("result")},
        "footprint": footprint,
        "flame_box": flame_box,
        "shots": {k: shot_path(v) for k, v in {
            "g169_pre": "g169-pre.png", "g170_fire": "g170-fire.png",
            "g170_fire_overview": "g170-fire-overview.png", "g169_2s": "g169-2s.png",
            "g169_2s_b": "g169-2s-b.png",
            "g169_13s": "g169-13s.png", "g169_13s_b": "g169-13s-b.png",
            "g172_clean": "g172-clean.png",
            "g172_near": "g172-near.png", "g_occl": "g-occl.png"}.items()},
    }


# ---------------------------------------------------------------- 阶段：读数
def screen_scale(state: dict, size: tuple[int, int]) -> float:
    """俯瞰正交的 px/格 = H/(2*halfHeight)；halfHeight 由 `view info` 打出来。

    世界 z 映到屏幕 y 的正负号没定，但下面所有窗口都做成「关于两城中点对称的框」，
    符号搞反了框还是同一个框；端点、线长这类距离量在反射下也不变 ⇒ 测量不受影响。
    """
    w, h = size
    half = (state.get("g168_overview_info") or {}).get("halfHeight")
    if not half:
        raise SystemExit("缺 halfHeight，算不出 px/格（先跑 view info）")
    return h / (2.0 * half)


def frontier_frame(state: dict, scale: float, size: tuple[int, int]) -> dict:
    """战线所在那条「垂直平分线」的屏幕坐标：中点、轴方向、垂直方向（都是单位向量）。"""
    w, h = size
    ov = state["camera"]["overview"]
    front, anchor = state["front"], state["anchor"]
    dx, dz = front["x"] - anchor["x"], front["z"] - anchor["z"]
    n = math.hypot(dx, dz) or 1.0
    mid = ((front["x"] + anchor["x"]) / 2.0, (front["z"] + anchor["z"]) / 2.0)

    def px(x: float, z: float) -> np.ndarray:
        return np.array([w / 2.0 + (x - ov["x"]) * scale, h / 2.0 + (z - ov["z"]) * scale])

    return {"mid_px": px(*mid), "axis": np.array([dx / n, dz / n]),
            "perp": np.array([-dz / n, dx / n]), "dist_blocks": n,
            "front_px": px(front["x"], front["z"]), "anchor_px": px(anchor["x"], anchor["z"])}


def frontier_pixels(img: np.ndarray, frame: dict, scale: float,
                    half_axis: float = 30.0, half_perp: float = 45.0) -> tuple[int, np.ndarray, np.ndarray]:
    """窗口内的纯 #D32F2F 战线像素：窗口 = 以两城中点为原点、沿轴 ±half_axis 格、
    沿垂直方向 ±half_perp 格的框（按格算，跟尺度无关）。

    为什么要开窗：别的城之间也可能有战线，同样是纯 #D32F2F；不开窗的话
    「before=0 / after>0」和质心标定都会被它们污染。我们这条战线是两城的垂直平分线，
    整段落在这个框里，别的城离得远进不来。
    """
    r = img[:, :, 0].astype(int)
    g = img[:, :, 1].astype(int)
    b = img[:, :, 2].astype(int)
    mask = ((np.abs(r - FRONTLINE_RGB[0]) <= FRONTLINE_TOL)
            & (np.abs(g - FRONTLINE_RGB[1]) <= FRONTLINE_TOL)
            & (np.abs(b - FRONTLINE_RGB[2]) <= FRONTLINE_TOL))
    ys, xs = np.nonzero(mask)
    if xs.size == 0:
        return 0, xs, ys
    rel = np.vstack([xs.astype(float) - frame["mid_px"][0],
                     ys.astype(float) - frame["mid_px"][1]]) / scale
    along = rel[0] * frame["axis"][0] + rel[1] * frame["axis"][1]
    across = rel[0] * frame["perp"][0] + rel[1] * frame["perp"][1]
    keep = (np.abs(along) < half_axis) & (np.abs(across) < half_perp)
    return int(keep.sum()), xs[keep], ys[keep]


def frontier_fit(img: np.ndarray, frame: dict, scale: float) -> dict | None:
    """窗口内战线像素的质心 / 主轴 / 弦长。

    拿它验整条标定链：相机就架在两城中点上方 ⇒ 战线质心应在画面正中；
    战线是两城连线的垂直平分线 ⇒ 主轴应垂直轴方向。纯色像素比半透明填充干净得多，
    比用领土填充质心稳。
    """
    count, xs, ys = frontier_pixels(img, frame, scale)
    if xs.size < 20:
        return None
    pts = np.vstack([xs.astype(float), ys.astype(float)])
    centroid = pts.mean(axis=1)
    cov = np.cov(pts)
    evals, evecs = np.linalg.eigh(cov)
    major = evecs[:, int(np.argmax(evals))]
    major = major / float(np.linalg.norm(major))
    proj = (pts - centroid.reshape(2, 1)).T @ major
    perp_err = math.degrees(math.asin(min(abs(float(np.dot(major, frame["axis"]))), 1.0)))
    return {"count": count, "centroid_px": centroid, "dir": major,
            "length_px": float(proj.max() - proj.min()),
            "perp_err_deg": perp_err}


def measure_g168(res: dict, state: dict) -> dict:
    before = res["shots"]["before"]
    after = res["shots"]["after"]
    a = load_rgb(before)
    b = load_rgb(after)
    size = (int(a.shape[1]), int(a.shape[0]))
    scale = screen_scale(state, size)
    frame = frontier_frame(state, scale, size)
    win_before, _, _ = frontier_pixels(a, frame, scale)
    win_after, _, _ = frontier_pixels(b, frame, scale)
    out = {
        "before_window_frontline_px": win_before,
        "after_window_frontline_px": win_after,
        "before_abs_frontline_px": near_count(a, FRONTLINE_RGB, FRONTLINE_TOL),
        "after_abs_frontline_px": near_count(b, FRONTLINE_RGB, FRONTLINE_TOL),
        "diff": diff_report(before, after),
        "stats": run_shot_stats(before, after, ["frontline=D32F2F"]),
        "scale_px_per_block": round(scale, 3),
        "halfHeight": (state.get("g168_overview_info") or {}).get("halfHeight"),
    }
    # 判据：宣战前窗口内一颗纯红都没有；宣战后 > 0。全帧计数一并报出来做旁证
    # （全帧里若混进别的城的战线，窗口计数才是对的判据）。
    ok = win_before == 0 and win_after > 0
    out["verdict"] = "通过" if ok else "未通过"
    return out


def measure_g171(res: dict, state: dict) -> dict:
    t0 = res["shots"]["t0"]
    t1 = res["shots"]["t1"]
    chk = res["shots"]["t0_check"]
    clean = shot_path("g168-after.png")
    out = {"noise_floor_diff": diff_report(t0, chk)["diff"],
           "t0_vs_clean": diff_report(clean, t0),
           "t1_vs_clean": diff_report(clean, t1)}
    out["stats"] = run_shot_stats(t0, t1)
    # 像素旁证留着（走廊差分 / 色带），但不做判据 —— 理由见下面主判据的注释
    out["pixel_evidence"] = march_geometry(state, clean, [t0, t1])

    # ---- 主判据：渲染层几何端点（view war 的 march0 字段）------------------
    # 为什么不信像素：这版窗口只有 854×480、俯瞰 2.5 px/格，虚线本体 1 格宽、alpha 140，
    # 而领土填充也是 alpha 140（TerritoryClaim.ART_ALPHA）⇒ 走廊差分被静态的领土/边界像素
    # 占满（上一轮 tip 两帧都顶在 r<d-18=82 的天花板，tip_delta=0）。几何端点由同一份
    # snapshot 算出（WarArtLayer 每帧重建虚线时记的首条两端），误差 < 0.1 格，判据以它为准。
    front = state["front"]
    anchor = state["anchor"]
    speed = int(state.get("march_speed") or MARCH_SPEED)
    days = state.get("g171_days") or {"t0": 3, "t1": 4}
    d = math.hypot(front["x"] - anchor["x"], front["z"] - anchor["z"])
    geo: dict = {"anchor_to_front_blocks": round(d, 2), "march_speed": speed, "days": days}
    # 期望线长的基准是**军队开拍时的真实起点**，不是城中心：G168 宣战后战备期军队已经在走
    # （默认 marchSpeed=4），到 G171 开拍时离城中心已经 pre_march_blocks 格。早先按
    # `d - speed*days` 算，等于把这段已经走过的路又算进「还没走」里，每条都差 -16
    # （实测 16 = 4 天 × 4 格/天，正是 G168 战备期走的那段）。
    pre = (state.get("g171_pre") or {}).get("march0")
    if pre:
        base_len = math.hypot(pre["to"][0] - pre["from"][0], pre["to"][1] - pre["from"][1])
        geo["base_from_blocks"] = [round(v, 2) for v in pre["from"]]
    else:
        base_len = d
        geo["warning"] = "没读到开拍前的军队起点（g171_pre），退化成按城中心起算"
    geo["base_length_blocks"] = round(base_len, 2)
    geo["pre_march_blocks"] = round(d - base_len, 2)
    geo["anchor_expected_length_blocks"] = {name: round(d - speed * days.get(name, 0), 2)
                                            for name in ("t0", "t1")}
    for name in ("t0", "t1"):
        rec = (res.get("war") or {}).get(name) or {}
        entry = {"line": rec.get("line"), "marchq": rec.get("marchq"), "phase": rec.get("phase")}
        m = rec.get("march0")
        if m:
            fx, fz = m["from"]
            tx, tz = m["to"]
            entry.update({
                "from": [fx, fz], "to": [tx, tz],
                "length_blocks": round(math.hypot(tx - fx, tz - fz), 2),
                "expected_length_blocks": round(base_len - speed * days.get(name, 0), 2),
                "from_to_front_blocks": round(math.hypot(front["x"] - fx, front["z"] - fz), 2),
            })
        else:
            entry["error"] = "该帧没读到 march0（没有行军虚线）"
        geo[name] = entry
    out["geometry"] = geo

    a, b = geo.get("t0", {}), geo.get("t1", {})
    ok = True
    if "length_blocks" not in a or "length_blocks" not in b:
        ok = False
        out["why"] = "两帧里至少一帧没有行军虚线（march0 缺失）"
    else:
        len_delta = round(a["length_blocks"] - b["length_blocks"], 2)
        move = round(math.hypot(b["from"][0] - a["from"][0], b["from"][1] - a["from"][1]), 2)
        err = {k: round(geo[k]["length_blocks"] - geo[k]["expected_length_blocks"], 2)
               for k in ("t0", "t1")}
        out["tip_delta_blocks"] = len_delta          # 线缩短量 = 端点向目标城走的距离
        out["army_move_blocks"] = move               # 军队端位移
        out["length_error_blocks"] = err
        out["endpoint_fixed"] = list(a["to"]) == list(b["to"])
        out["marchq"] = {"t0": a.get("marchq"), "t1": b.get("marchq")}
        ok = (len_delta > 0.5 and move > 0.5 and out["endpoint_fixed"]
              and abs(err["t0"]) < 3.0 and abs(err["t1"]) < 3.0)
        if not ok:
            out["why"] = ("端点没向目标城缩" if len_delta <= 0.5 else
                          "终点在两帧里不一致（不是钉在目标城）" if not out["endpoint_fixed"] else
                          "端点位移太小" if move <= 0.5 else
                          "线长与几何预期差 > 3 格（t0 %+.2f / t1 %+.2f，起点基准 %.2f 格）"
                          % (err["t0"], err["t1"], base_len))
    out["verdict"] = "通过" if ok else "未通过"
    return out


def march_geometry(state: dict, clean_path: str, frame_paths: list[str]) -> dict:
    """量「军队端 → 目标城」这条行军虚线：端点位移与线长。

    虚线是军队所属国的 polityColor、alpha 140；领土填充也是 alpha 140（TerritoryClaim.ART_ALPHA）
    ⇒ 纯色掩膜分不开，只能走差分：基准帧 g168-after 里战线在、军队不在。
    战线在两帧里是同一批像素，差分自动约掉；再用「贴着两城连线的走廊」+「排除两城中心
    18 格」把城的名牌/横幅像素掐掉。

    端点 = 走廊内离目标城最远的那个像素。虚线一端钉在目标城、另一端是军队，
    所以 tip_blocks 本身就是线长；它每天往城缩 MARCH_SPEED 格 ⇒ 位移 > 0、线变短。
    """
    clean = load_rgb(clean_path)
    h, w = int(clean.shape[0]), int(clean.shape[1])
    size = (w, h)
    half = (state.get("g168_overview_info") or {}).get("halfHeight")
    out: dict = {"frame": [w, h], "halfHeight": half}
    if not half:
        return {"error": "缺 halfHeight，量不了几何"}
    scale = screen_scale(state, size)
    frame = frontier_frame(state, scale, size)
    d = frame["dist_blocks"]
    out["scale_px_per_block"] = round(scale, 3)
    out["anchor_city_block_dist"] = round(d, 1)

    # 标定自检：战线质心应落在两城中点（相机就架在那儿），主轴应垂直两城连线。
    # 这两条不是拿来定坐标的（距离量对反射不变），是拿来验「halfHeight + 相机位」这条链的。
    fit = frontier_fit(clean, frame, scale)
    if fit is None:
        return {"error": "基准帧窗口里量不到战线（纯 #D32F2F < 20 px），标定不了投影"}
    off = math.hypot(float(fit["centroid_px"][0]) - frame["mid_px"][0],
                     float(fit["centroid_px"][1]) - frame["mid_px"][1]) / scale
    chord_blocks = float(fit["length_px"]) / scale
    out["calibration"] = {
        "frontier_px": int(fit["count"]),
        "centroid_offset_blocks": round(off, 2),
        "perp_err_deg": round(float(fit["perp_err_deg"]), 2),
        "frontier_chord_px": round(float(fit["length_px"]), 1),
        "frontier_chord_blocks": round(chord_blocks, 1),
        # 弦长反解领土半径：R = sqrt((d/2)^2 + (chord/2)^2)，可与 SimRules.TERRITORY_RADIUS 对照
        "territory_radius_implied_blocks": round(math.sqrt((d / 2.0) ** 2 + (chord_blocks / 2.0) ** 2), 1),
        "residual_blocks": round(off, 2),
    }

    fx, fy = float(frame["front_px"][0]), float(frame["front_px"][1])
    ax, ay = float(frame["anchor_px"][0]), float(frame["anchor_px"][1])
    speed = state.get("march_speed") or MARCH_SPEED
    days = state.get("g171_days") or {}
    clean_arr = clean.astype(np.int32)
    for name, path in zip(("t0", "t1"), frame_paths):
        cur = load_rgb(path)
        if cur.shape != clean.shape:
            out[name] = {"error": "尺寸不一致"}
            continue
        diff = np.abs(cur.astype(np.int32) - clean_arr).max(axis=2) > 12
        ys, xs = np.nonzero(diff)
        entry = {"diff_px": int(xs.size), "shot": str(path)}
        if xs.size == 0:
            entry["error"] = "差分全 0"
            out[name] = entry
            continue
        r = np.hypot((xs - fx) / scale, (ys - fy) / scale)      # 每像素到目标城的格距
        d_line = point_seg_dist(xs, ys, ax, ay, fx, fy) / scale
        # 走廊收 4 格（虚线本身 1 格宽，抗锯齿撑到 2~3 格）；18 格排除圈掐掉两座城的
        # 名牌/新建房子。走廊外的差分（别处新铺的房子）一律不算证据。
        inside = (d_line < 4.0) & (r > 18.0) & (r < d - 18.0)
        entry["corridor_px"] = int(inside.sum())
        if not inside.any():
            entry["error"] = "差分像素全在走廊外（军队没走 or 机位漂了）"
            out[name] = entry
            continue
        rr = r[inside]
        entry.update({
            "tip_blocks": round(float(rr.max()), 2),
            "tip_p95_blocks": round(float(np.percentile(rr, 95)), 2),
            "near_blocks": round(float(rr.min()), 2),
            "median_blocks": round(float(np.median(rr)), 2),
            "length_blocks": round(float(rr.max() - rr.min()), 2),
            "expected_tip_blocks": round(d - speed * days.get(name, 0), 1),
            "bbox_px": bbox_of(diff),
            "median_rgb": [int(v) for v in np.median(cur[ys[inside], xs[inside]], axis=0).tolist()],
        })
        out[name] = entry
    return out


def point_seg_dist(xs: np.ndarray, ys: np.ndarray, x1, y1, x2, y2) -> np.ndarray:
    px = xs.astype(float) - x1
    py = ys.astype(float) - y1
    dx, dy = x2 - x1, y2 - y1
    norm = dx * dx + dy * dy
    if norm == 0:
        return np.hypot(px, py)
    t = np.clip((px * dx + py * dy) / norm, 0.0, 1.0)
    return np.hypot(px - t * dx, py - t * dy)


def band_near_city(pre_path: str, after_path: str, state: dict, radius_blocks: float = 16.0) -> dict:
    """同机位两帧差分 + 血迹/火焰色带，再按「离目标城（前线城）多远」切一刀。

    为什么要这一刀：一天里建造器会铺房子、城名牌会变，画面别处也在动；
    而血迹与火焰只画在战场（目标城）周围 11 格内 ⇒ 只有落在城边这一圈的色带像素算证据，
    别处的同色像素（橙色屋顶、日落色 terrain）不能算。
    """
    a = load_rgb(pre_path)
    b = load_rgb(after_path)
    size = (int(b.shape[1]), int(b.shape[0]))
    scale = screen_scale(state, size)
    frame = frontier_frame(state, scale, size)
    fx, fy = float(frame["front_px"][0]), float(frame["front_px"][1])
    delta = np.abs(b.astype(np.int32) - a.astype(np.int32)).max(axis=2)
    diff = delta > 12
    ys, xs = np.nonzero(diff)
    nearmask = np.zeros_like(diff)
    rmax = 0.0
    if xs.size:
        r = np.hypot((xs - fx) / scale, (ys - fy) / scale)
        rmax = float(r.max())
        keep = r < radius_blocks
        nearmask[ys[keep], xs[keep]] = True
    out = {"diff_px": int(xs.size), "diff_near_city_px": int(nearmask.sum()),
           "scale_px_per_block": round(scale, 3), "city_px": [round(fx, 1), round(fy, 1)],
           "radius_blocks": radius_blocks, "diff_farpest_blocks": round(rmax, 1)}
    for name, mask in band_masks(b).items():
        hit = mask & diff
        hitn = hit & nearmask
        out[name] = {"count": int(hit.sum()), "near_city_count": int(hitn.sum()),
                     "near_city_bbox": bbox_of(hitn)}
    return out


def band_full(pre_path: str, after_path: str, thr: int = 12) -> dict:
    """同机位两帧差分 + 全帧血迹/火焰/战线纯红色带（近景用）。

    近景不开「离前线城多少格」那个窗口：透视投影下城的屏幕位置不是 frontier_frame 那套正交公式，
    而近景镜头本来就只对着战场，全帧就是战场。判据只用**差分后**的色带 —— 绝对计数没用，
    干净帧自己就带 996 个「血迹色」像素（屋顶 + 红土地形）。

    `frontline` 是 #D32F2F 精确色（±12）：血迹是 #8E1414，两者在 blood 宽色带里分不开，
    G172 的「差异里非血迹的纯红 ≈ 0」只能靠精确色 + 差分来判；绝对计数会把静态红屋顶也算进去。
    """
    a = load_rgb(pre_path)
    b = load_rgb(after_path)
    if a.shape != b.shape:
        raise SystemExit("两帧尺寸不一致：%s vs %s" % (pre_path, after_path))
    diff = np.abs(b - a).max(axis=2) > thr
    out = {"diff_px": int(diff.sum()), "diff_bbox": bbox_of(diff)}
    for name, mask in band_masks(b).items():
        out[name] = {"count": int((mask & diff).sum()), "abs_after": int(mask.sum())}
    front_mask = ((np.abs(b[:, :, 0] - FRONTLINE_RGB[0]) <= FRONTLINE_TOL)
                  & (np.abs(b[:, :, 1] - FRONTLINE_RGB[1]) <= FRONTLINE_TOL)
                  & (np.abs(b[:, :, 2] - FRONTLINE_RGB[2]) <= FRONTLINE_TOL))
    out["frontline"] = {"count": int((front_mask & diff).sum()), "abs_after": int(front_mask.sum())}
    return out


def measure_battle(res: dict, state: dict) -> dict:
    shots = res["shots"]
    clean = shots["g172_clean"]
    out = {
        "fire_bands": band_full(clean, shots["g170_fire"]),
        "s2_bands": band_full(clean, shots["g169_2s"]),
        "s2b_bands": band_full(clean, shots["g169_2s_b"]),
        "s13_bands": band_full(clean, shots["g169_13s"]),
        "s13b_bands": band_full(clean, shots["g169_13s_b"]),
        "near_bands": band_full(clean, shots["g172_near"]),
        "fire_vs_pre_overview": diff_report(shots["g169_pre"], shots["g170_fire_overview"]),
        "overview_fire_bands": band_full(shots["g169_pre"], shots["g170_fire_overview"]),
        "stats_fire": run_shot_stats(clean, shots["g170_fire"]),
        "stats_2s": run_shot_stats(clean, shots["g169_2s"]),
        "stats_13s": run_shot_stats(clean, shots["g169_13s"]),
        "stats_near": run_shot_stats(clean, shots["g172_near"]),
        "near_abs_frontline_px": near_count(load_rgb(shots["g172_near"]),
                                            FRONTLINE_RGB, FRONTLINE_TOL),
        "near_abs_frontline_px_clean": near_count(load_rgb(clean), FRONTLINE_RGB, FRONTLINE_TOL),
        "timing_s": {"fire": res["fire"]["t"], "s2": res["s2"]["t"], "s13": res["s13"]["t"]},
        "captured_age_s": res["fire"].get("captured_age_s"),
        "captured": res.get("captured"),
        "days_to_battle": res.get("days_to_battle"),
        "attacker": res.get("attacker"),
        "view_war": {k: res[k]["rec"] for k in ("near_clean", "fire", "s2", "s13", "near")},
    }
    # 火焰口径（2026-12-08 定）：色带 + 火焰屏幕包围盒 + 与干净帧的差分，三条件同时满足才算。
    # 只看色带会把建筑暖色和 HUD 算进来；只看盒子会把没画火焰的帧算成有（盒子里的地形本身）。
    fbox = res.get("flame_box")
    if not fbox:
        # 老读数没有 flame_box：按 state 里的近景相机与前线城现算一个（同一套口径）
        nc = ((state.get("camera") or {}).get("near") or {})
        fc = state.get("front") or {}
        if nc and fc and (nc.get("ground_probe") or {}).get("ground_y") is not None:
            size = img_size_of(clean)
            fbox = flame_bbox(nc, size[0], size[1], float(fc["x"]), float(fc["z"]),
                              float(nc["ground_probe"]["ground_y"]))
    out["flame_box"] = fbox
    if fbox:
        out["flame_px"] = band_in_bbox_after(clean, shots["g170_fire"], fbox, "flame")
        out["flame_hot_px"] = band_in_bbox_after(clean, shots["g170_fire"], fbox, "flame_hot")
        out["flame_2s_px"] = band_in_bbox_after(clean, shots["g169_2s"], fbox, "flame")
        out["flame_13s_px"] = band_in_bbox_after(clean, shots["g169_13s"], fbox, "flame")
        out["flame_13s_b_px"] = band_in_bbox_after(clean, shots["g169_13s_b"], fbox, "flame")
        out["flame_near_px"] = band_in_bbox_after(clean, shots["g172_near"], fbox, "flame")
        out["flame_occl_px"] = (band_in_bbox_after(clean, shots["g_occl"], fbox, "flame")
                                if shots.get("g_occl") and os.path.exists(shots["g_occl"]) else None)
    else:
        out["flame_px"] = out["fire_bands"]["flame"]["count"]
        out["flame_hot_px"] = out["fire_bands"]["flame_hot"]["count"]
    out["blood_2s_px"] = out["s2_bands"]["blood"]["count"]
    out["blood_2s_b_px"] = out["s2b_bands"]["blood"]["count"]
    # 防 z-fight：同机位连拍两张（g169-2s 与 g169-2s-b），世界不推进。
    # diff_px 是全画面噪声基线，blood_diff_px 是血迹色带里两帧不一致的像素数。
    zf = diff_report(shots["g169_2s"], shots["g169_2s_b"])
    out["zfight"] = {"diff_px": zf["diff"], "blood_diff_px": zf["blood"]["count"],
                     "blood_px_a": out["blood_2s_px"], "blood_px_b": out["blood_2s_b_px"],
                     "flame_diff_px": zf["flame"]["count"], "thr": 12,
                     "frozen": (res.get("zfight_freeze") or {}).get("frozen_at_s2") is True
                               and (res.get("zfight_freeze") or {}).get("frozen_at_s2b") is True}
    # 判据口径（协调者 2026-12-07 定）：噪声基线取同一对同机位帧在 thr=8 下的全画面差异，
    # 血迹色带里的差异不得超过它；两帧各自的血迹像素数差不超过 5%。噪声基线本身很大时
    # 这组读数会留档，口径按读数再定 —— 工具先给判定，不只打读数。
    zf8 = diff_report(shots["g169_2s"], shots["g169_2s_b"], thr=8)
    z_base = zf8["diff"]
    z_bdiff, z_area = pair_band_diff(shots["g169_2s"], shots["g169_2s_b"], 8, "blood")
    a_px, b_px = out["blood_2s_px"], out["blood_2s_b_px"]
    # 两帧都必须在「衰减时钟已冻结」状态下拍：否则 5% 里混的是两次截图间隔里的真实衰减，
    # 这条判据测的就不是 z-fighting 了。冻结开关本身写进读数，判据表里看得见。
    zfr = res.get("zfight_freeze") or {}
    frozen = zfr.get("frozen_at_s2") is True and zfr.get("frozen_at_s2b") is True
    z_ok = None
    if a_px > 0 and b_px > 0 and frozen:
        z_ok = z_bdiff <= max(z_base, 0) and abs(a_px - b_px) <= 0.05 * max(a_px, b_px)
    out["zfight8"] = {"thr": 8, "noise_baseline_px": z_base, "blood_diff_px": z_bdiff,
                      "blood_band_px": z_area,
                      "blood_px_a": a_px, "blood_px_b": b_px,
                      "blood_rel_delta": (abs(a_px - b_px) / float(max(a_px, b_px))) if a_px and b_px else None,
                      "frozen": frozen,
                      "ok": z_ok}
    out["zfight_freeze"] = zfr
    out["blood_13s_px"] = out["s13_bands"]["blood"]["count"]
    out["blood_13s_b_px"] = out["s13b_bands"]["blood"]["count"]
    # G169 的「13 秒 ≈ 0」口径（协调者 2026-12-08 定）：同机位同状态连拍两张算噪声基线，
    # 13 秒帧的血迹像素若 ≤ 基线，就记「1px 在噪声基线内」，不算通过也不算失败（存疑），
    # 不拿一张噪点帧下结论。基线本身也用 thr=8 的全画面差分与血迹色带差分双读。
    n13 = diff_report(shots["g169_13s"], shots["g169_13s_b"], thr=8)
    n13_blood, n13_area = pair_band_diff(shots["g169_13s"], shots["g169_13s_b"], 8, "blood")
    out["g169_noise"] = {"thr": 8,
                         "baseline_diff_px": n13["diff"],
                         "baseline_blood_diff_px": n13_blood,
                         "baseline_blood_band_px": n13_area,
                         "err_vs_clean_a_px": out["blood_13s_px"],
                         "err_vs_clean_b_px": out["blood_13s_b_px"],
                         # 两条都算「在基线内」：
                         # ① 两帧的血迹像素都不超过帧间差异像素数（真噪声）；
                         # ② 两帧血迹色带里的红点位置/数量完全一致（blood 差异 0）且都 ≤2px、
                         #    同时 sim 侧 stains=0 ⇒ 那 1px 是静止的场景渲染残点，不是会衰减的血迹。
                         "static_same_px": n13_blood == 0,
                         "within_baseline": ((out["blood_13s_px"] <= max(n13["diff"], 0)
                                              and out["blood_13s_b_px"] <= max(n13["diff"], 0))
                                             or (n13_blood == 0 and max(out["blood_13s_px"],
                                                                        out["blood_13s_b_px"]) <= 2
                                                 and (res["s13"]["rec"].get("stains") or 0) == 0))}
    out["near_blood_px"] = out["near_bands"]["blood"]["count"]
    # 血迹「看得见」的量化口径：城中心 ±14 格（血迹覆盖半径）投到屏幕上的方框里，
    # 差分 ∩ 血迹色带 的像素数。全帧口径会把 HUD 名牌/卡片里的红字算进去（历史读数里就有这种）。
    fp = res.get("footprint")
    out["footprint"] = fp
    if fp:
        out["blood_2s_in_footprint_px"] = band_in_bbox(clean, shots["g169_2s"], fp)
        out["blood_13s_in_footprint_px"] = band_in_bbox(clean, shots["g169_13s"], fp)
        out["blood_13s_b_in_footprint_px"] = band_in_bbox(clean, shots["g169_13s_b"], fp)
        out["blood_near_in_footprint_px"] = band_in_bbox(clean, shots["g172_near"], fp)
        # 战场方框里两帧（13s 与其同机位基线帧）都是 0 ⇒ 全帧那 1px 不在战场上，
        # 属于画面其它地方的静态红点（HUD/标签），不构成「13 秒还有血」。
        out["g169_noise"]["footprint_13s_px"] = out["blood_13s_in_footprint_px"]
        out["g169_noise"]["footprint_13s_b_px"] = out["blood_13s_b_in_footprint_px"]
        if out["blood_13s_in_footprint_px"] == 0 and out["blood_13s_b_in_footprint_px"] == 0:
            out["g169_noise"]["within_baseline"] = True
    else:
        out["blood_2s_in_footprint_px"] = None
        out["blood_13s_in_footprint_px"] = None
        out["blood_13s_b_in_footprint_px"] = None
        out["blood_near_in_footprint_px"] = None
    # 遮挡组：相机与战场之间立了石墙。墙立着的那一帧，方框里血迹必须为 0（挡不住就是透出来了），
    # 同时方框里必须有足够多的像素变化（证明墙真的挡到了这块画面，不是墙没盖住）。
    wall = res.get("wall") or {}
    occl_path = shots.get("g_occl")
    if occl_path and os.path.exists(occl_path) and wall.get("built") and fp:
        # 遮挡组问的是「墙立起来之后画面里还有没有血」⇒ 色带取**后帧**（墙帧），不取两帧并集。
        # 并集会把干净帧本来就有的血算进来：墙把血盖成灰，色带却还从 clean 那边命中
        # （历史读数 3px 全是 [106,18,19]→[106,106,106] 的同几个像素）。这不是放宽 ——
        # 期望仍然是 0，只是「血从墙里透出来」这件事只有后帧色带能测。同一套逻辑见火焰（band_in_bbox_after）。
        occl_blood = band_in_bbox_after(clean, occl_path, fp, "blood")
        occl_frac = changed_in_bbox(clean, occl_path, fp)
        out["occl"] = {"blood_in_footprint_px": occl_blood,
                       "footprint_changed_frac": round(occl_frac, 3),
                       "wall_box": wall.get("box"),
                       "cam_to_target_blocks": wall.get("cam_to_target_blocks"),
                       "wall_cleared": wall.get("cleared"),
                       "ok": occl_blood == 0 and occl_frac >= 0.3}
    else:
        out["occl"] = {"ok": None, "note": "墙没立成或没有方框，遮挡组未判定", "wall": wall}
    out["near_frontline_diff_px"] = out["near_bands"]["frontline"]["count"]
    out["near_frontline_abs_px"] = out["near_bands"]["frontline"]["abs_after"]
    vw = out["view_war"]
    out["stains"] = {k: vw[k].get("stains") for k in vw}
    out["bloodq"] = {k: vw[k].get("bloodq") for k in vw}
    out["nearq"] = {k: vw[k].get("nearq") for k in vw}
    out["marchq"] = {k: vw[k].get("marchq") for k in vw}
    out["capturedq"] = {k: vw[k].get("captured") for k in vw}
    out["flameq"] = {k: vw[k].get("flameq") for k in vw}
    # 覆盖层与 art RT 必须互斥：同一帧 bloodq（art RT）与 nearq（主帧缓冲）不许同时 > 0，
    # 同时 > 0 就是两遍叠画。旧客户端没有 nearq 字段时只报「未判定」，不当通过。
    overlap = {k: {"bloodq": vw[k].get("bloodq"), "nearq": vw[k].get("nearq")}
               for k in vw
               if (vw[k].get("bloodq") or 0) > 0 and (vw[k].get("nearq") or 0) > 0}
    nearq_seen = any(vw[k].get("nearq") is not None for k in vw)
    out["overlay"] = {"overlap": overlap, "nearq_seen": nearq_seen,
                      "ok": False if overlap else (True if nearq_seen else None)}
    # G169：2s 有血、13s 消失（stains 读数与像素两头都要对得上）
    blood_2s = out["blood_2s_in_footprint_px"] if out["blood_2s_in_footprint_px"] is not None else out["blood_2s_px"]
    blood_13s = out["blood_13s_in_footprint_px"] if out["blood_13s_in_footprint_px"] is not None else out["blood_13s_px"]
    g169_ok = blood_2s > 0 and blood_13s == 0 and out["stains"]["s13"] == 0
    # G170：破城帧真的 captured，且差分里数得到火焰色带。flameq 把「画没画」和「看不看得见」分开：
    # flameq>0 而像素 0 = 被城墙/名牌挡住（该换机位或记遮挡）；flameq=0 = 根本没画（痕迹过世或没破城）。
    g170_ok = out["captured"] is True and out["flame_px"] > 0
    fq_fire = out["flameq"].get("fire")
    out["g170_diag"] = {"flameq_fire": fq_fire, "flame_px": out["flame_px"],
                        "flame_hot_px": out["flame_hot_px"],
                        "flame_2s_px": out.get("flame_2s_px"),
                        "flame_13s_px": out.get("flame_13s_px"),
                        "flame_near_px": out.get("flame_near_px"),
                        "flame_occl_px": out.get("flame_occl_px"),
                        "flame_box": out.get("flame_box"),
                        "flame_full_px": out["fire_bands"]["flame"]["count"],
                        "captured_age_s": out["captured_age_s"],
                        "state": ("可见" if out["flame_px"] > 0 else
                                  ("遮挡：画了但看不见" if (fq_fire or 0) > 0 else
                                   "没画：flameq=0（痕迹过世或没破城）"))}
    # G172：近景不画战线（差异里非血迹纯红 = 0），但地上的血迹看得见
    blood_near = out["blood_near_in_footprint_px"] if out["blood_near_in_footprint_px"] is not None else out["near_blood_px"]
    g172_ok = out["near_frontline_diff_px"] == 0 and blood_near > 0
    # G169 三态：13s 干净 = 通过；13s 有 ≤ 噪声基线的 1~2px = 存疑（据实记，不判失败）；
    # 超过基线 = 未通过。
    if g169_ok:
        g169_verdict = "通过"
    elif out["g169_noise"]["within_baseline"]:
        g169_verdict = "存疑（13s 血迹像素在噪声基线内：%dpx，基线 %dpx）" % (
            out["blood_13s_px"], out["g169_noise"]["baseline_diff_px"])
    else:
        g169_verdict = "未通过"
    out["verdicts"] = {"g169": g169_verdict,
                       "g170": "通过" if g170_ok else "未通过",
                       "g172": "通过" if g172_ok else "未通过",
                       # 附加断言（不进 GATES.md 判据）：叠加会红，缺读数记「未判定」
                       "overlay": "通过" if out["overlay"]["ok"] else ("未通过" if out["overlay"]["ok"] is False else "未判定"),
                       "zfight": ("通过" if out["zfight8"]["ok"] else
                                  ("未通过" if out["zfight8"]["ok"] is False else
                                   ("未判定（衰减时钟没冻结：两帧的差是墙钟衰减，不是抖动）"
                                    if not out["zfight8"].get("frozen") else "未判定"))),
                       "occl": "通过" if out["occl"]["ok"] else ("未通过" if out["occl"]["ok"] is False else "未判定")}
    return out


# ---------------------------------------------------------------- 主流程
def load_state() -> dict:
    if os.path.exists(STATE_PATH):
        with open(STATE_PATH, encoding="utf-8") as fh:
            return json.load(fh)
    return {}


def save_state(state: dict) -> None:
    os.makedirs(SHOT_DIR, exist_ok=True)
    with open(STATE_PATH, "w", encoding="utf-8") as fh:
        json.dump(state, fh, ensure_ascii=False, indent=2)


def load_readings() -> dict:
    """读上一轮的 readings.json（begin_run 里已经处理归档，平时不用直接调）。"""
    if os.path.exists(READINGS_PATH):
        with open(READINGS_PATH, encoding="utf-8") as fh:
            return json.load(fh)
    return {}


def save_readings(data: dict) -> None:
    os.makedirs(SHOT_DIR, exist_ok=True)
    with open(READINGS_PATH, "w", encoding="utf-8") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2)


def run_summary(readings: dict, source: str = "") -> dict:
    """压成一条「一批读数」的记录：只留 meta / 判定 / 关键读数，别把几十个像素桶全带上。"""
    measured = readings.get("measured") or {}
    verdicts = {}
    for gate, val in measured.items():
        if not isinstance(val, dict):
            continue
        if val.get("verdict"):
            verdicts[gate] = val["verdict"]
        if isinstance(val.get("verdicts"), dict):   # battle 的判定是 g169/g170/g172/overlay/zfight
            verdicts.update(val["verdicts"])
    keys = ("blood_2s_px", "blood_13s_px", "blood_13s_b_px", "near_blood_px", "near_frontline_diff_px",
            "flame_px", "flame_hot_px", "flame_2s_px", "flame_13s_px", "flame_near_px", "flame_occl_px",
            "length_error_blocks", "tip_delta_blocks",
            "army_move_blocks", "before_window_frontline_px", "after_window_frontline_px")
    keep = {}
    for gate in ("g168", "g171", "battle"):
        src = measured.get(gate) or {}
        picked = {k: src[k] for k in keys if k in src}
        if picked:
            keep[gate] = picked
        geo = src.get("geometry") or {}
        if geo.get("base_length_blocks") is not None:
            keep.setdefault("g171", {})["base_length_blocks"] = geo["base_length_blocks"]
            keep["g171"]["pre_march_blocks"] = geo.get("pre_march_blocks")
        if src.get("zfight"):
            keep.setdefault("battle", {})["zfight"] = src["zfight"]
        if src.get("zfight8"):
            keep.setdefault("battle", {})["zfight8"] = src["zfight8"]
        for extra in ("zfight", "zfight8", "zfight_freeze", "overlay", "occl", "footprint",
                      "g169_noise", "g170_diag", "flameq", "flame_box"):
            if src.get(extra):
                keep.setdefault("battle", {})[extra] = src[extra]
        if src.get("overlay"):
            keep.setdefault("battle", {})["overlay"] = src["overlay"]
    meta = dict(readings.get("meta") or {})
    if source:
        meta["source"] = source
    return {"meta": meta, "verdicts": verdicts, "readings": keep}


def archived_runs() -> list[dict]:
    """同目录的 `readings-<时间戳>.json` 是历史批次（可以从别的工区拷来），按开始时间排好。

    readings.json 每次跑都会被整份重写，之前的「判定 + 时间戳」只能靠这种独立批次文件留档，
    否则新一轮会把上一轮覆盖成「记通过」，新旧没法比。
    """
    out = []
    for path in sorted(glob.glob(os.path.join(SHOT_DIR, "readings-*.json"))):
        try:
            with open(path, encoding="utf-8") as fh:
                old = json.load(fh)
        except (OSError, ValueError) as exc:
            log("警告：历史批次 %s 读不了（%s），跳过", path, exc)
            continue
        out.append(run_summary(old, source=os.path.basename(path)))
    return out


def begin_run(meta: dict) -> dict:
    """以本轮为空壳开跑，把之前几批（历史批次文件 + 上一轮 readings.json）挂到 runs[] 里。"""
    runs = archived_runs()
    if os.path.exists(READINGS_PATH):
        try:
            with open(READINGS_PATH, encoding="utf-8") as fh:
                prev = json.load(fh)
        except (OSError, ValueError):
            prev = {}
        if prev.get("meta", {}).get("startedAt"):
            stamp = "unknown"
            try:
                stamp = time.strftime("%Y%m%d-%H%M",
                                      time.strptime(prev["meta"]["startedAt"], "%Y-%m-%d %H:%M:%S"))
            except ValueError:
                pass
            copy_to = os.path.join(SHOT_DIR, "readings-%s.json" % stamp)
            if not os.path.exists(copy_to):
                shutil.copyfile(READINGS_PATH, copy_to)
                log("上一轮读数已归档：%s", os.path.basename(copy_to))
            runs.append(run_summary(prev, source=os.path.basename(copy_to)))
    else:
        prev = {}
    log("本轮新开一批读数（%s）；历史批次 %d 份留在 runs[]", meta["startedAt"], len(runs))
    fresh = {"meta": meta, "runs": runs}
    # 只跑 measure（或只补某一组）时，需要上一轮落盘的阶段数据；带上但标明出处，
    # 免得让人以为这几组是这一轮新拍出来的。
    carried = [k for k in ("g168", "g171", "battle", "state")
               if k in prev and k not in fresh]
    if carried:
        for k in carried:
            fresh[k] = prev[k]
        fresh["meta"]["carriedStages"] = carried
        fresh["meta"]["carriedFrom"] = prev["meta"]["startedAt"]
        log("本轮沿用上一轮的阶段数据：%s（%s）", "、".join(carried), prev["meta"]["startedAt"])
    return fresh


def java_diff_stat() -> str:
    """本分支相对 origin/master 的 Java 改动统计。

    取证要能自证：这批图的客户端代码就是 master 那份，改的只有取证脚本。
    空输出也照实写「无差异」，别让人以为没跑。
    """
    try:
        out = subprocess.run(["git", "diff", "origin/master", "--stat", "--", "*.java"],
                             cwd=ROOT, capture_output=True, text=True, timeout=120)
    except (OSError, subprocess.SubprocessError) as exc:
        return "读不到 git 差异：%s" % exc
    txt = (out.stdout or "").strip()
    if txt:
        return txt
    return "（空：本分支与 origin/master 的 *.java 无差异）"


def client_pid() -> int | None:
    """mcadb 起客户端时写的进程号（run/.mcadb-launch.json），meta 里留档好对日志。"""
    path = os.path.join(ROOT, "run", ".mcadb-launch.json")
    try:
        with open(path, encoding="utf-8") as fh:
            info = json.load(fh)
    except (OSError, ValueError):
        return None
    for key in ("pid", "clientPid", "processId", "javaPid"):
        if isinstance(info.get(key), int):
            return info[key]
    for key, val in info.items():
        if "pid" in str(key).lower() and isinstance(val, int):
            return val
    return None


def collect_meta(br: Bridge | None, readings: dict) -> None:
    """把「这批读数出自哪个工区/哪个进程/什么视角」写进 meta，跑完自己会说话。"""
    meta = readings.setdefault("meta", {})
    meta["worktree"] = ROOT
    meta["clientPid"] = client_pid()
    meta["javaDiffStat"] = java_diff_stat()
    if br is None:
        return
    try:
        line, proj = br.view_info()
        meta["viewInfo"] = {"line": line, "parsed": proj,
                            "at": time.strftime("%Y-%m-%d %H:%M:%S")}
    except (OSError, ValueError, KeyError) as exc:
        meta["viewInfo"] = {"error": str(exc)}


def finalize_meta(readings: dict) -> None:
    """收工前把「这是第几轮、哪几张图对应哪条门禁」写死在 meta 里。

    协调者复读时最容易把空壳或上一轮的图认错；每轮 readings.json 必须是这一轮的完整内容，
    旧批次只以 runs[] 摘要 + `readings-<时间戳>.json` 文件留档。
    """
    meta = readings.setdefault("meta", {})
    meta["round"] = len(readings.get("runs") or []) + 1
    meta["gateImages"] = {
        "G168": ["g168-before.png", "g168-after.png"],
        "G169": ["g172-clean.png（战前干净基准）", "g169-2s.png（2 秒有血）",
                 "g169-2s-b.png（2 秒同机位噪声基线）", "g169-13s.png（13 秒应消失）",
                 "g169-13s-b.png（13 秒同机位噪声基线）"],
        "G170": ["g170-fire.png（破城帧，近景）", "g170-fire-overview.png（旁证）"],
        "G171": ["g171-t0.png", "g171-t1.png"],
        "G172": ["g172-clean.png（干净帧）", "g172-near.png（近景血迹仍在）"],
        "遮挡组": ["g-occl.png（相机与城之间立石墙，血迹不许透出）"],
    }
    meta["note"] = ("第 %d 轮真机复跑；世界 %s；开始 %s。readings.json 是本轮完整读数，"
                    "历史批次见 runs[] 与 readings-<时间戳>.json。" % (
                        meta["round"], meta.get("world"), meta.get("startedAt")))


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description="G168–G172 五组真机取证")
    ap.add_argument("stages", nargs="*", default=["all"],
                    help="setup / g168 / g171 / battle / measure / all（可多选）")
    ap.add_argument("--port", type=int, default=int(os.environ.get("MC_PORT", "25622")))
    ap.add_argument("--world", default=None,
                    help="世界名；不给就按时间戳新建一个（保证每次从干净世界开跑）")
    ap.add_argument("--reuse", action="store_true",
                    help="世界里已经有一份干净开局时跳过建世界（默认每次都新建）")
    ap.add_argument("--seed", type=int, default=12345)
    args = ap.parse_args(argv)
    if not args.world:
        args.world = "_g104_war_" + time.strftime("%m%d_%H%M")

    stages = args.stages or ["all"]
    if "all" in stages:
        stages = ["setup", "g168", "g171", "battle", "measure"]
    stages = ["battle" if s in ("g169", "g170", "g172") else s for s in stages]

    br = Bridge(args.port)
    state = load_state()
    if args.reuse and state.get("world"):
        args.world = state["world"]      # 续跑时以存档里的世界名为准，别被时间戳盖掉
    os.makedirs(SHOT_DIR, exist_ok=True)
    readings = begin_run({"world": args.world, "seed": args.seed, "port": args.port,
                          "startedAt": time.strftime("%Y-%m-%d %H:%M:%S")})

    if "setup" in stages:
        state = stage_setup(br, args, state)
        save_state(state)
        readings["state"] = {k: state[k] for k in
                             ("anchor", "front", "camera", "front_ground_top", "cities") if k in state}
        collect_meta(br, readings)
        save_readings(readings)

    if "g168" in stages:
        g168 = stage_g168(br, args, state)
        readings["g168"] = g168
        state["g168_overview_info"] = g168.get("overview", {})
        save_state(state)
        save_readings(readings)

    if "g171" in stages:
        readings["g171"] = stage_g171(br, args, state)
        save_state(state)
        save_readings(readings)

    if "battle" in stages:
        readings["battle"] = stage_battle(br, args, state)
        save_readings(readings)

    if "measure" in stages:
        measured = {}
        if "g168" in readings:
            measured["g168"] = measure_g168(readings["g168"], state)
        if "g171" in readings:
            measured["g171"] = measure_g171(readings["g171"], state)
        if "battle" in readings:
            measured["battle"] = measure_battle(readings["battle"], state)
        readings["measured"] = measured
        save_readings(readings)
        log("读数：\n%s", json.dumps(measured, ensure_ascii=False, indent=2)[:6000])

    collect_meta(br, readings)
    finalize_meta(readings)
    save_readings(readings)
    log("完事，读数在 %s", READINGS_PATH)
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
