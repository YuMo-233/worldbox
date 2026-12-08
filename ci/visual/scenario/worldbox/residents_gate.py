#!/usr/bin/env python3
"""G211-3 判据：居民真实体外观沿用原版模型（云端拍图门禁）。

场景见同目录 residents.sh。本判据拿两类证据，任何一条不成立就判「不成立」：

【结构断言】（读 residents.sh 写的 g211-struct.txt）
  S1 三条 `[worldbox] resident entity:` 日志行，每行按文本解出 residentId/raceKey/cityId/
     duty/坐标 —— 这五个字段就是 /data get 读的那几个 NBT 键（AbstractResident.describe()）；
  S2 `[worldbox] residents list:` 头行的「实体居民 N 人」= 3；
  S3 /data get entity 的 NBT 原文（日志抓不到时看 mc.runCommand 的 JSON 回执里有没有数字，
     两条都没有就按「云端通道不可达」如实记，不当证据用）；
  S4 相机：/data get entity @a[limit=1] Pos 读到的玩家坐标（旁观者相机挂在玩家身上）
     应当就是场景写死的机位 —— 名牌诊断行在近景段不刷新（实测停在 tp 前的坐标），
     不能拿它当证据；选择器必须带 limit=1（裸 @a 在多玩家实体时回
     "Only one entity is allowed"，run 48104984657 实测过）。
  S0 场景搭建完整：台面/背墙的 /fill 必须回 ok，清场允许 0 块（air→air 正常），
     client.log 里不许出现 "That position is not loaded"（/fill 只认已加载区块，
     先 fill 再 tp 会一条都不放，run 48091632789 就是这么翻的车）。

【外观断言】（像素级，同机位「有实体帧 vs 无实体参照帧」做差分）
  P1 单人特写里归成的实体组恰 1 个，剪影 bbox 高度落在区间、水平位置对得上该种族的 x；
     同一实体的连通域会被贴图透明缝隙切成几块（骷髅的躯干/腿之间就是透明的，
     run 48104984657 实测断成 1142 px + 501 px），所以先按几何（1.2 格横向 / 0.6 格竖向
     间隙）并组再数「几个实体」，不是数连通域数；
  P2 三人同框里至少 3 个实体组（= 三个种族都画出来了）；
  P3 僵尸与玩家的剪影有差异，两条都成立才算：
      · P3a 等世界尺度重采样后 XOR/并集 ≥ XOR_MIN；
      · P3b 脚底往上 0.60~0.80 格那一段的**平均剪影宽**比 ≥ HIP_RATIO_MIN（玩家模型手臂
        贴体下垂，这一段含手臂 ≈1.0 格；僵尸模型手臂被 animateZombieArms 抬到前伸，
        这一段只剩躯干+腿 ≈0.5 格。注意**不要**用整段 bbox 宽度：脚底投影的影子
        两种体型一样宽，会把这条判据抹平）；
  P4 骷髅躯干带平均亮度 / 僵尸躯干带平均亮度 ≥ TORSO_LUM_MIN（骷髅贴图偏白）。
  另外把「同一个人跨像素风两组」的 XOR 当阴性对照一起打出来：种族差必须明显大于
  渲染模式差，否则说明 XOR 只是噪声。
  像素尺度（ppb，px/格）必须落在 PPB_RANGE 里：7 格特写、854×480 云端帧的合理量级，
  不在量级里说明机位不对，整套像素读数都作废。

阈值一律取「物理上应该差多少」定，不按实测往回放宽；判不过来就写「不成立」。
只输出数字与结论，不打印图片本体。

用法：
  python3 residents_gate.py --dir <图目录> --out <输出目录> [--struct build/g211-struct.txt]
退出码：结构 + 主组（像素风开）外观全部成立 = 0，否则 1。
"""
from __future__ import annotations

import argparse
import importlib.util
import os
import re
import sys
from pathlib import Path

# ---- 场景常量（与 residents.sh 一一对应，改场景必须同步改这里）----------------
CAMERA = (799, 121, 807, 180, 10)
STAGE_Y = 120
ENT_X = {"human": 798, "zombie": 800, "skeleton": 802}
ENT_Z = 800
RESIDENT_ID = {"human": 11001, "zombie": 11002, "skeleton": 11003}
RACES = ("human", "zombie", "skeleton")
CITY_ID = 7
DUTY = "CITIZEN"

# ---- 阈值（定阈值的理由见报告 docs/reports/item110-g211-3-cloud.md）------------
DIFF_CHANNEL = 24        # 背景是纯灰混凝土，三种贴图任一通道与之差都 ≥54，取一半做门限
MIN_BLOB_AREA = 600      # 600 px ≈ 一个人形剪影的 1/6（按 ppb≈20 的最保守情形）
# 同一个实体的碎片下限：原版骷髅贴图躯干与腿之间透明，差分掩膜会断成两块
# （run 48104984657 实测 1142 px 躯干 + 501 px 腿）。碎片不单独认实体，只并入附近的核心块；
# 60 px 是「比躯干小两个数量级、又明显大于单像素噪点」的位置。
MIN_PART_AREA = 60
MAX_BLOB_FRACTION = 0.25  # 单个团不超过整帧 1/4（人是近景特写，不该占满）
MIN_BLOB_HEIGHT = 50     # 1.8 格人形在 7 格外 ppb≈60 → 约 110 px；50 px 是「至少看得出是人」
MAX_BLOB_HEIGHT = 460    # 超过 460 px（≈ 5.4 格）不可能是 1.8 格的人
FOOT_TRIM = 0.06         # bbox 底部 6% 是脚底投影带（正午影子），剪影量测前去
BODY_HEIGHT = 1.87       # 1.8 格人形 + 模型头部余量；脚底 = 剪影顶边 + BODY_HEIGHT*ppb
HIP_BAND = (0.60, 0.80)  # 髋带：脚底往上多少格 —— 玩家含垂臂（≈1.0 格）、僵尸只剩躯干（≈0.5 格）
HIP_RATIO_MIN = 1.50     # 实测 1.97（像素风开）/2.04（关），物理期望 ≈2.0，给 30% 余量
PPB_RANGE = (30.0, 60.0)  # px/格 量级：7 格特写、854×480 云端帧实测 42.4，不在量级则整套读数作废
XOR_MIN = 0.10           # 等尺度剪影 XOR/并集；实测跨种族 0.277、同人跨渲染模式 0.070
TORSO_LUM_MIN = 1.15     # 骷髅贴图 RGB≈0.93 vs 僵尸≈0.25，亮度比期望 ~1.8，实测 2.24
BAND_Y = (0.25, 0.55)    # 躯干带：trim 后 bbox 高度 25%~55%
BAND_X = (0.25, 0.75)    # 躯干带：trim 后 bbox 宽度 25%~75%
XOR_WINDOW = (1.5, 2.2)  # 等尺度窗口：宽 1.5 格 × 高 2.2 格（1.8 格人形+余量）
XOR_GRID = (48, 96)
POS_TOL_BLOCKS = 0.8     # 单人特写里团心允许离该种族 x 多少格
CAMERA_TOL_BLOCKS = 1.0  # /data get entity @a Pos 读到的相机坐标与场景写死的机位差
# 单人特写「归组」用的像素尺度预估：合并同属一个实体的连通域，必须在算出自标定 ppb
# 之前就要一个量级。7 格机位 + 854×480 云端帧实测 42.4~42.7，取 42 即可——
# 归组半径是「1.2 格 × 这个值 ≈ 50 px」，远小于三人相邻间隔 2 格（≈85 px），不会串人。
SINGLE_PPB_HINT = 42.0


# ---------------------------------------------------------------------------
# 读图：优先 PIL，没有就退回通用层 png_stats._decode_png（纯 python）
# ---------------------------------------------------------------------------
def load_decoder(repo_root: Path):
    candidates = []
    if os.environ.get("VB_LIB_DIR"):
        candidates.append(Path(os.environ["VB_LIB_DIR"]) / "png_stats.py")
    candidates.append(repo_root / "ci" / "visual" / "png_stats.py")
    for path in candidates:
        if path.is_file():
            spec = importlib.util.spec_from_file_location("vb_png_stats", path)
            module = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(module)
            return module._decode_png
    return None


def make_loader(repo_root: Path):
    decode = load_decoder(repo_root)

    def load(path: Path):
        try:
            from PIL import Image
            with Image.open(path) as im:
                im = im.convert("RGB")
                w, h = im.size
                # tobytes + zip 而不是 getdata()：后者 Pillow 14 要删（13 起已 DeprecationWarning）
                data = im.tobytes()
                return w, h, list(zip(data[0::3], data[1::3], data[2::3]))
        except Exception as exc:  # PIL 没装 / 图坏了
            if decode is None:
                raise SystemExit(f"读不了 {path}：{exc}，且找不到 png_stats.py") from exc
            return decode(str(path))

    return load


def diff_mask(w1, h1, a, w2, h2, b) -> bytearray | None:
    """两帧逐像素差分：任一通道差 > DIFF_CHANNEL 记 1。"""
    if (w1, h1) != (w2, h2):
        return None
    mask = bytearray(w1 * h1)
    for i in range(w1 * h1):
        pa, pb = a[i], b[i]
        if (abs(pa[0] - pb[0]) > DIFF_CHANNEL or abs(pa[1] - pb[1]) > DIFF_CHANNEL
                or abs(pa[2] - pb[2]) > DIFF_CHANNEL):
            mask[i] = 1
    return mask


def components(mask: bytearray, w: int, h: int) -> list[dict]:
    """8 连通域；只返回 bbox/面积/质心，不返回像素坐标列表本体。"""
    seen = bytearray(len(mask))
    out = []
    for start in range(len(mask)):
        if not mask[start] or seen[start]:
            continue
        seen[start] = 1
        stack = [start]
        area = 0
        x0, y0, x1, y1 = w, h, -1, -1
        sx = sy = 0
        while stack:
            i = stack.pop()
            area += 1
            y, x = divmod(i, w)
            sx += x
            sy += y
            if x < x0:
                x0 = x
            if x > x1:
                x1 = x
            if y < y0:
                y0 = y
            if y > y1:
                y1 = y
            for dy in (-1, 0, 1):
                ny = y + dy
                if ny < 0 or ny >= h:
                    continue
                row = ny * w
                for dx in (-1, 0, 1):
                    nx = x + dx
                    if nx < 0 or nx >= w:
                        continue
                    j = row + nx
                    if mask[j] and not seen[j]:
                        seen[j] = 1
                        stack.append(j)
        out.append({"area": area, "bbox": (x0, y0, x1, y1),
                    "cx": sx / area, "cy": sy / area})
    out.sort(key=lambda c: -c["area"])
    return out


def trim_bottom(bbox, w, h):
    """去掉 bbox 底部 FOOT_TRIM 的投影带，返回新的 bbox（含端点）。"""
    x0, y0, x1, y1 = bbox
    cut = int(round((y1 - y0 + 1) * FOOT_TRIM))
    return (x0, y0, x1, max(y0, y1 - cut))


def union_bbox(boxes):
    xs0, ys0, xs1, ys1 = zip(*boxes)
    return (min(xs0), min(ys0), max(xs1), max(ys1))


def cluster_parts(comps: list[dict], ppb: float) -> list[list[dict]]:
    """把同属一个实体的连通域并成一组，只返回「含核心块」的组。

    原版骷髅贴图躯干与四肢之间是透明的，差分掩膜会在身体中间断开（run 48104984657
    实测断成 1142 px 的躯干 + 501 px 的腿），单看一个连通域拿不到完整剪影，而腿那半
    还低于 MIN_BLOB_AREA 会被当噪声滤掉。所以分两层：面积够 MIN_BLOB_AREA 的算「核心块」
    用来认实体，面积 ≥MIN_PART_AREA 的小块只要落在这个实体的几何范围内就并入它。
    并组条件是几何定死的（横向 1.2 格、竖向间隙 0.6 格），不改面积/高度门限；
    三种族在世界 x 上间隔 2 格，1.2 格不会把两个人串成一个。
    """
    pool = [c for c in comps if c["area"] >= MIN_PART_AREA]
    used = [False] * len(pool)
    groups: list[list[dict]] = []
    for i in sorted(range(len(pool)), key=lambda i: -pool[i]["area"]):
        if used[i] or pool[i]["area"] < MIN_BLOB_AREA:
            continue                     # 小块的组没有核心块，不认作实体
        used[i] = True
        members = [pool[i]]
        head = pool[i]
        changed = True
        while changed:
            changed = False
            box = union_bbox([m["bbox"] for m in members])
            for j in range(len(pool)):
                if used[j]:
                    continue
                c = pool[j]
                near_x = abs(c["cx"] - head["cx"]) <= 1.2 * ppb
                gap_y = max(0, max(box[1] - c["bbox"][3], c["bbox"][1] - box[3]))
                if near_x and gap_y <= 0.6 * ppb:
                    used[j] = True
                    members.append(c)
                    changed = True
        groups.append(members)
    return groups


def group_center(members: list[dict]) -> tuple[float, float]:
    """一组连通域的面积加权质心。"""
    a = sum(m["area"] for m in members)
    return (sum(m["cx"] * m["area"] for m in members) / a,
            sum(m["cy"] * m["area"] for m in members) / a)



def mask_stats(mask, w, bbox):
    """bbox 内的实心量：宽/高（trim 后）、掩膜像素数。"""
    x0, y0, x1, y1 = bbox
    return {"w": x1 - x0 + 1, "h": y1 - y0 + 1,
            "filled": sum(mask[y * w + x] for y in range(y0, y1 + 1) for x in range(x0, x1 + 1))}


def hip_band_width(w, mask, bbox, ppb):
    """脚底往上 HIP_BAND 那一段的平均行宽（px）。

    脚底不取 bbox 底边（那里是脚底投影带，影子把宽度抹平到两种体型一样宽），
    而是取「剪影顶边 + BODY_HEIGHT 格」——人形模型顶边是头，头到脚是固定的 1.87 格。
    这一段正是上臂所在的高度：玩家模型手臂贴体下垂（肩宽 ≈1.0 格），僵尸模型
    animateZombieArms 把两只手臂都抬到正前方（这一高度只剩躯干 ≈0.5 格）。
    返回 (平均行宽 px, 取样行区间, 有效行数)。
    """
    x0, y0, x1, y1 = bbox
    feet = y0 + BODY_HEIGHT * ppb
    ry0 = int(round(feet - HIP_BAND[1] * ppb))
    ry1 = int(round(feet - HIP_BAND[0] * ppb))
    widths = []
    for y in range(ry0, ry1 + 1):
        if y < y0 or y > y1:
            continue
        cols = [x for x in range(x0, x1 + 1) if mask[y * w + x]]
        if len(cols) >= 3:
            widths.append(max(cols) - min(cols) + 1)
    avg = sum(widths) / len(widths) if widths else 0.0
    return avg, (ry0, ry1), len(widths)


def band_luminance(w, img, mask, bbox):
    """躯干带里**被掩膜覆盖的像素**的平均亮度（Y=0.299R+0.587G+0.114B）。"""
    x0, y0, x1, y1 = bbox
    bw, bh = x1 - x0 + 1, y1 - y0 + 1
    bx0 = x0 + int(bw * BAND_X[0]); bx1 = x0 + int(bw * BAND_X[1])
    by0 = y0 + int(bh * BAND_Y[0]); by1 = y0 + int(bh * BAND_Y[1])
    total = 0.0
    count = 0
    for y in range(by0, by1 + 1):
        for x in range(bx0, bx1 + 1):
            i = y * w + x
            if mask[i]:
                r, g, b = img[i]
                total += 0.299 * r + 0.587 * g + 0.114 * b
                count += 1
    return (total / count if count else -1.0), count


def resample(w, mask, bbox, ppb, grid):
    """把剪影按**同一世界尺度**（ppb 像素/格）重采样成 grid 网格的覆盖率掩膜。

    锚点：bbox 水平中心 + 底边（脚底）。不按各自 bbox 归一化——那会把僵尸
    被手臂收窄的宽度又拉回来，正好抹掉要验的差异。
    """
    gx, gy = grid
    x0, y0, x1, y1 = bbox
    win_w, win_h = XOR_WINDOW[0] * ppb, XOR_WINDOW[1] * ppb
    origin_x = (x0 + x1 + 1) / 2.0 - win_w / 2.0
    origin_y = (y1 + 1) - win_h
    cells = bytearray(gx * gy)
    for j in range(gy):
        sy0 = origin_y + j * win_h / gy
        sy1 = origin_y + (j + 1) * win_h / gy
        for i in range(gx):
            sx0 = origin_x + i * win_w / gx
            sx1 = origin_x + (i + 1) * win_w / gx
            ix0 = max(0, int(sx0)); ix1 = min(w - 1, int(sx1 - 1e-9))
            iy0 = max(0, int(sy0)); iy1 = min((len(mask) // w) - 1, int(sy1 - 1e-9))
            if ix1 < ix0 or iy1 < iy0:
                continue
            hit = 0
            tot = 0
            for py in range(iy0, iy1 + 1):
                row = py * w
                for px in range(ix0, ix1 + 1):
                    tot += 1
                    hit += mask[row + px]
            if tot and hit / tot >= 0.5:
                cells[j * gx + i] = 1
    return cells


def xor_ratio(a: bytearray, b: bytearray) -> float:
    union = sum(1 for x, y in zip(a, b) if x or y)
    if not union:
        return -1.0
    return sum(1 for x, y in zip(a, b) if bool(x) != bool(y)) / union


# ---------------------------------------------------------------------------
# 结构断言：解析 residents.sh 写的读数文件
# ---------------------------------------------------------------------------
ENTITY_RE = re.compile(
    r"\[worldbox\] resident entity: #(\d+) (\w+) 城(\d+) (\w+) @(-?[\d.]+),(-?[\d.]+),(-?[\d.]+)")
HEAD_RE = re.compile(r"\[worldbox\] residents list: 实体居民 (\d+) 人")
# /data get entity @a Pos 的日志原文形如 `Dev has the following entity data: [799.0d, 121.0d, 807.0d]`
CAM_RE = re.compile(
    r"has the following entity data: \[(-?[\d.]+)d?,\s*(-?[\d.]+)d?,\s*(-?[\d.]+)d?\]")


def parse_struct(path: Path) -> dict:
    rows: dict[str, list[str]] = {}
    if not path.is_file():
        return rows
    text = path.read_text(encoding="utf-8", errors="replace")
    for line in text.splitlines():
        if "\t" not in line:
            continue
        key, val = line.split("\t", 1)
        rows.setdefault(key.strip(), []).append(val)
    return rows


def check_structure(rows: dict, log: list[str], client_log: list[str]) -> bool:
    ok = True

    def fail(msg):
        nonlocal ok
        ok = False
        log.append(f"【不成立】{msg}")

    def good(msg):
        log.append(f"【成立】{msg}")

    # S0 搭台完整性：/fill 只认已加载区块，先 fill 再 tp 会回 "That position is not loaded"
    # 且一块都不放（run 48091632789 就是这么翻的：没墙 → 天空差分团把人形淹了）。
    # FILL-CLEAR 是 air→air 清场：目标区本来就是空气时 count=0，指令照样「成功」但
    # 回执是 result=0 / ok=false（run 48104984657 实测）。0 块空气是正常结果、不是失败，
    # 所以它只要求「回执里是 count=0 或 ok:true」，其余两条必须是真 ok。
    fill_bad = []
    for key in ("FILL-FLOOR", "FILL-WALL"):
        val = " ".join(rows.get(key, []))
        if not val:
            fill_bad.append(f"{key} 缺回执")
        elif '"ok":true' not in val.replace(" ", ""):
            fill_bad.append(f"{key} 回执不是 ok：{val[:160]}")
    clear = " ".join(rows.get("FILL-CLEAR", []))
    clear_flat = clear.replace(" ", "")
    if not clear:
        fill_bad.append("FILL-CLEAR 缺回执")
    elif '"ok":true' not in clear_flat and "count=0" not in clear_flat \
            and "result=0)" not in clear_flat:
        fill_bad.append(f"FILL-CLEAR 既不是 ok 也不是 0 块：{clear[:160]}")
    not_loaded = [ln for ln in client_log if "That position is not loaded" in ln]
    if not_loaded:
        fail(f"S0 /fill 有 {len(not_loaded)} 条「That position is not loaded」——区块没加载就填，"
             f"台子没搭出来，整组像素读数作废")
    elif fill_bad:
        fail("S0 搭台回执异常：" + "；".join(fill_bad))
    elif not client_log:
        good("S0 台面/背墙 /fill 都回 ok，清场回执不是失败（没有 client.log 可复核，按回执算）")
    else:
        good("S0 台面/背墙 /fill 都回 ok，清场回执不是失败，client.log 里没有「That position is not loaded」")

    # S4 相机：读 /data get entity @a[limit=1] Pos（旁观者相机挂在玩家身上）——
    # 「名牌诊断」行在近景段不刷新（run1 停在 tp 前的 513/42/513），不能当证据；
    # 选择器必须带 limit（裸 @a 回 "Only one entity is allowed"，run 48104984657 实测）。
    cam = " ".join(rows.get("CAMERA-POS", []))
    m = CAM_RE.search(cam)
    if not m:
        fail(f"S4 读不到相机实测坐标（CAMERA-POS={cam[:200]!r}）")
    else:
        got = (float(m.group(1)), float(m.group(2)), float(m.group(3)))
        diff = max(abs(got[i] - CAMERA[i]) for i in range(3))
        log.append(f"  S4 相机实测 {got[0]:.1f}/{got[1]:.1f}/{got[2]:.1f}，"
                   f"场景要求 {CAMERA[0]}/{CAMERA[1]}/{CAMERA[2]}，最大差 {diff:.2f} 格")
        if diff > CAMERA_TOL_BLOCKS:
            fail(f"S4 相机不在机位：实测 {got} 与要求 {CAMERA[:3]} 差 {diff:.2f} 格 > {CAMERA_TOL_BLOCKS}")
        else:
            good(f"S4 相机实测坐标 {got[0]:.1f}/{got[1]:.1f}/{got[2]:.1f} 与场景机位一致（±{CAMERA_TOL_BLOCKS} 格）")

    # S1 + S2 真实体三条日志行
    raw = (rows.get("RESIDENTS") or ["<MISSING>"])[-1]
    found = {}
    for line in raw.split(" ‖ "):
        m = ENTITY_RE.search(line)
        if m:
            found[m.group(2)] = {
                "residentId": int(m.group(1)),
                "raceKey": m.group(2),
                "cityId": int(m.group(3)),
                "duty": m.group(4),
                "pos": (float(m.group(5)), float(m.group(6)), float(m.group(7))),
            }
    if len(found) == 3:
        good(f"S1 真实体日志行 3 条齐全：{', '.join(sorted(found))}")
    else:
        fail(f"S1 真实体日志行只有 {len(found)} 条（{sorted(found)}），要求 3 条；原始行：{raw[:300]}")
    for race in RACES:
        info = found.get(race)
        if not info:
            continue
        bad = []
        if info["residentId"] != RESIDENT_ID[race]:
            bad.append(f"residentId={info['residentId']}≠{RESIDENT_ID[race]}")
        if info["cityId"] != CITY_ID:
            bad.append(f"cityId={info['cityId']}≠{CITY_ID}")
        if info["duty"] != DUTY:
            bad.append(f"duty={info['duty']}≠{DUTY}")
        if abs(info["pos"][0] - ENT_X[race]) > 0.6 or abs(info["pos"][1] - STAGE_Y) > 0.6 \
                or abs(info["pos"][2] - ENT_Z) > 0.6:
            bad.append(f"pos={info['pos']} 与台位 ({ENT_X[race]},{STAGE_Y},{ENT_Z}) 不符")
        if bad:
            fail(f"S1 {race} 字段不符：{'; '.join(bad)}")
        else:
            log.append(f"  {race}: #{info['residentId']} raceKey={info['raceKey']} "
                       f"city={info['cityId']} duty={info['duty']} @{info['pos']}")

    head = (rows.get("LIST-HEAD") or ["<MISSING>"])[-1]
    hm = HEAD_RE.search(head)
    if hm and int(hm.group(1)) == 3:
        good(f"S2 `/worldbox residents list` 头行计数 = {hm.group(1)}")
    else:
        fail(f"S2 头行计数读不出来或不是 3：{head[:200]!r}")

    # S3 /data get：有原文就核四键，没有就如实记通道不可达（不当证据）
    data_ok = 0
    for race in RACES:
        text = " ".join(rows.get(f"DATA-{race}", []))
        if "<MISSING>" in text or not text:
            continue
        missing = [k for k in ("residentId", "cityId", "duty", "raceKey") if k not in text]
        if missing:
            fail(f"S3 {race} 的 /data get 原文缺键 {missing}")
        else:
            data_ok += 1
    if data_ok == 3:
        good("S3 三条 /data get entity 原文都含 residentId/cityId/duty/raceKey")
    else:
        nums = {r: [rows.get(f"DATAJ{k}-{r}", [""])[-1] for k in ("", "C", "R", "D")]
                for r in RACES}
        log.append(f"[通道] S3 日志里只抓到 {data_ok}/3 条 /data get 原文；"
                   f"mc.runCommand 回执样本（human）：{nums['human']}")
        log.append("[通道] 云端指令文本走 sendSuccess、不进客户端日志时，四字段由 S1 的 "
                   "describe() 日志行承担证据（读的是同一批 NBT 字段）")
    return ok


# ---------------------------------------------------------------------------
# 外观断言（一组：像素风开 / 关各跑一遍）
# ---------------------------------------------------------------------------
def analyze_group(load, directory: Path, suffix: str, log: list[str]) -> dict:
    """返回 {facts, problems}；problems 非空即本组不成立。"""
    tag = "像素风开" if suffix == "" else "像素风关"
    facts = {"tag": tag, "problems": []}

    def fail(msg):
        facts["problems"].append(msg)
        log.append(f"【不成立】{msg}")

    bg_path = directory / f"g211-bg{suffix}.png"
    if not bg_path.is_file():
        fail(f"缺参照帧 {bg_path.name}")
        return facts
    bw, bh, bimg = load(bg_path)
    facts["size"] = (bw, bh)

    masks = {}
    for race in RACES:
        path = directory / f"g211-{race}{suffix}.png"
        if not path.is_file():
            fail(f"缺图 {path.name}")
            continue
        w, h, img = load(path)
        mask = diff_mask(bw, bh, bimg, w, h, img)
        if mask is None:
            fail(f"{path.name} 与参照帧尺寸不同 {(w, h)} vs {(bw, bh)}")
            continue
        comps = components(mask, w, h)
        big = [c for c in comps if c["area"] >= MIN_BLOB_AREA
               and c["area"] <= MAX_BLOB_FRACTION * w * h]
        log.append(f"  [{tag}] {race}: 连通域 {len(comps)} 个，成规模 {len(big)} 个 "
                   f"(面积门限 {MIN_BLOB_AREA}~{int(MAX_BLOB_FRACTION * w * h)}，"
                   f"碎片下限 {MIN_PART_AREA})")
        for c in comps[:4]:
            log.append(f"    · 面积 {c['area']} px bbox={c['bbox']} 质心=({c['cx']:.1f},{c['cy']:.1f})")
        # 同一个实体的连通域可能被贴图透明处切成几块（骷髅就是这样），先归组再判「几个实体」。
        # 归组半径按几何定死（1.2 格横向 / 0.6 格竖向间隙），不吃实测值。
        ppb_hint = SINGLE_PPB_HINT
        clusters = cluster_parts(comps, ppb_hint) if comps else []
        if len(clusters) > 1:
            log.append(f"    · 成规模团归成 {len(clusters)} 组：" +
                       "；".join(f"{len(g)} 块 / 面积 {sum(m['area'] for m in g)} px / "
                                f"并集 bbox {union_bbox([m['bbox'] for m in g])}"
                                for g in clusters))
        if len(clusters) != 1:
            fail(f"{race} 特写里成规模像素团归成 {len(clusters)} 组，要求恰 1 组（一个实体）")
            if not clusters:
                continue
        members = clusters[0]
        ubox = union_bbox([m["bbox"] for m in members])
        cx, _ = group_center(members)
        if len(members) > 1:
            log.append(f"    · {race} 按 {len(members)} 块并成一体，并集 bbox {ubox}（贴图透明缝隙导致）")
        tbox = trim_bottom(ubox, w, h)
        st = mask_stats(mask, w, tbox)
        lum, lcount = band_luminance(w, img, mask, tbox)
        masks[race] = {"mask": mask, "bbox": tbox, "w": st["w"], "h": st["h"],
                       "lum": lum, "lum_n": lcount, "cx": cx, "parts": len(members)}
        facts[race] = {k: masks[race][k] for k in ("w", "h", "lum", "lum_n", "cx", "parts")}
        log.append(f"    {race}: 剪影 宽 {st['w']} px 高 {st['h']} px 实心 {st['filled']} px，"
                   f"躯干带平均亮度 {lum:.1f}（{lcount} px）")
        if st["h"] < MIN_BLOB_HEIGHT or st["h"] > MAX_BLOB_HEIGHT:
            fail(f"{race} 剪影高 {st['h']} px 不在 {MIN_BLOB_HEIGHT}~{MAX_BLOB_HEIGHT}")
        x0, _, x1, _ = ubox
        if x0 <= 1 or x1 >= w - 2:
            fail(f"{race} 剪影贴到画面左右边缘 ({x0},{x1})，可能被截断")

    # 同框图：三个团
    wide_path = directory / f"g211-three{suffix}.png"
    wide_cx = []
    facts["wide_count"] = 0
    if wide_path.is_file():
        w, h, img = load(wide_path)
        mask = diff_mask(bw, bh, bimg, w, h, img)
        if mask is None:
            fail("g211-three 与参照帧尺寸不同")
        else:
            comps = components(mask, w, h)
            groups = cluster_parts(comps, SINGLE_PPB_HINT) if comps else []
            facts["wide_count"] = len(groups)
            log.append(f"  [{tag}] 同框图: 成规模像素团 {len(comps)} 个 → 归成 {len(groups)} 个实体"
                       f"（要求 ≥3）")
            for c in comps[:6]:
                log.append(f"    · 面积 {c['area']} px bbox={c['bbox']} 质心 x={c['cx']:.1f}")
            if len(groups) < 3:
                fail(f"同框图只有 {len(groups)} 个实体（{len(comps)} 个团），三个种族没有全画出来")
            # 每个实体的面积加权中心 x：ppb 自标定与同框位置都用它，避免某个种族被贴图
            # 透明缝隙切成两块时「最左/最右团心」落到同一具实体的两半上。
            wide_cx = sorted(group_center(g)[0] for g in groups)
    else:
        fail("缺同框图 g211-three")

    # 像素尺度 ppb：优先用同框三人「相邻间隔 2 格」自标定；否则用人形高 1.87 格反推
    ppb = 0.0
    if len(wide_cx) >= 3:
        ppb = (wide_cx[-1] - wide_cx[0]) / 4.0
        log.append(f"  [{tag}] 像素尺度自标定：三人同框最左到最右 {wide_cx[-1] - wide_cx[0]:.1f} px "
                   f"/ 4 格 = {ppb:.2f} px/格")
    if ppb <= 0 and "human" in masks:
        ppb = masks["human"]["h"] / 1.87
        log.append(f"  [{tag}] 像素尺度退回用人形高反推：{masks['human']['h']} px / 1.87 格 "
                   f"= {ppb:.2f} px/格")
    facts["ppb"] = ppb
    if ppb <= 0:
        fail("算不出像素尺度，位置/剪影判据都没法做")
        return facts
    if not (PPB_RANGE[0] <= ppb <= PPB_RANGE[1]):
        fail(f"像素尺度 {ppb:.2f} px/格 不在量级 {PPB_RANGE[0]}~{PPB_RANGE[1]}："
             f"机位不对，整套像素读数作废")

    # P1 位置：单人特写里团心应当落在该种族的 x 上
    for race, m in masks.items():
        expected = (ENT_X[race] - CAMERA[0]) * ppb + bw / 2.0
        delta_blocks = (m["cx"] - expected) / ppb
        log.append(f"  [{tag}] {race} 团心 x={m['cx']:.1f}，期望 {expected:.1f}"
                   f"（世界 x={ENT_X[race]}），差 {delta_blocks:+.2f} 格")
        if abs(delta_blocks) > POS_TOL_BLOCKS:
            fail(f"{race} 团心离自己的召唤位 {delta_blocks:+.2f} 格，超过 {POS_TOL_BLOCKS} 格")

    # P3 剪影差异：P3b 髋带宽比 + P3a 等尺度 XOR
    if "human" in masks and "zombie" in masks:
        # P3b 髋带宽度 —— 脚底影子两种体型一样宽，整段 bbox 宽会被影子抹平（run1 实测 0.96~1.00），
        # 所以只把整段宽当读数打印，断言用「脚底往上 0.60~0.80 格」的平均行宽。
        hw, hband, hn = hip_band_width(bw, masks["human"]["mask"], masks["human"]["bbox"], ppb)
        zw, zband, zn = hip_band_width(bw, masks["zombie"]["mask"], masks["zombie"]["bbox"], ppb)
        facts["hip_widths"] = (hw, zw)
        facts["width_ratio"] = masks["human"]["w"] / masks["zombie"]["w"]  # 只作读数，不作断言
        log.append(f"  [{tag}] 整段剪影宽（含影子，只作读数）= {masks['human']['w']}/{masks['zombie']['w']}"
                   f" = {facts['width_ratio']:.3f}")
        if hw > 0 and zw > 0:
            hip_ratio = hw / zw
            facts["hip_ratio"] = hip_ratio
            log.append(f"  [{tag}] P3b 髋带平均行宽（脚底上 {HIP_BAND[0]}~{HIP_BAND[1]} 格，"
                       f"取样 y {hband[0]}~{hband[1]} / {zband[0]}~{zband[1]}）= "
                       f"{hw:.1f}/{zw:.1f} px = {hw / ppb:.2f}/{zw / ppb:.2f} 格，"
                       f"比值 {hip_ratio:.3f}（门限 {HIP_RATIO_MIN}，物理期望 2.0）")
            if hip_ratio < HIP_RATIO_MIN:
                fail(f"玩家/僵尸髋带宽比 {hip_ratio:.3f} < {HIP_RATIO_MIN}："
                     f"僵尸手臂没前伸（或玩家不是玩家模型）")
        else:
            fail(f"髋带取不到有效行（玩家 {hn} 行 / 僵尸 {zn} 行）")
        # P3a 等尺度 XOR（同一世界尺度重采样，不按各自 bbox 归一化）
        ch = resample(bw, masks["human"]["mask"], masks["human"]["bbox"], ppb, XOR_GRID)
        cz = resample(bw, masks["zombie"]["mask"], masks["zombie"]["bbox"], ppb, XOR_GRID)
        xor = xor_ratio(ch, cz)
        facts["xor"] = xor
        log.append(f"  [{tag}] P3a 等尺度剪影 XOR/并集 = {xor:.4f}（门限 {XOR_MIN}）")
        if xor < XOR_MIN:
            fail(f"玩家/僵尸剪影 XOR {xor:.4f} < {XOR_MIN}：两张图分不出是两种模型")
        facts["_grid_h"] = ch
        facts["_grid_z"] = cz

    # P4 骷髅 vs 僵尸躯干亮度
    if "skeleton" in masks and "zombie" in masks:
        ls, lz = masks["skeleton"]["lum"], masks["zombie"]["lum"]
        if lz > 0 and ls > 0:
            lum_ratio = ls / lz
            facts["lum_ratio"] = lum_ratio
            log.append(f"  [{tag}] P4 骷髅/僵尸躯干平均亮度 = {ls:.1f}/{lz:.1f} = {lum_ratio:.3f}"
                       f"（门限 {TORSO_LUM_MIN}）")
            if lum_ratio < TORSO_LUM_MIN:
                fail(f"骷髅/僵尸亮度比 {lum_ratio:.3f} < {TORSO_LUM_MIN}：骷髅贴图没比僵尸白")
        else:
            fail(f"躯干带没取到被掩膜覆盖的像素（骷髅 {ls:.1f} / 僵尸 {lz:.1f}）")
    return facts


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--struct", default="")
    ap.add_argument("--repo-root", default=".")
    args = ap.parse_args()
    repo_root = Path(args.repo_root).resolve()
    directory = Path(args.dir)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    struct_path = Path(args.struct) if args.struct else \
        Path(os.environ.get("VB_OUT_DIR", "build")) / "g211-struct.txt"

    load = make_loader(repo_root)

    client_log: list[str] = []
    log_cands = []
    if os.environ.get("VB_RUN_LOG"):
        log_cands.append(Path(os.environ["VB_RUN_LOG"]))
    log_cands += [directory.parent / "client.log", directory / "client.log"]
    for cand in log_cands:
        if cand.is_file():
            client_log = cand.read_text(encoding="utf-8", errors="replace").splitlines()
            break

    log: list[str] = []
    struct_ok = check_structure(parse_struct(struct_path), log, client_log)
    log.append("")

    groups = []
    for suffix in ("", "-pixoff"):
        log.append(f"---- 外观组：{'像素风开（主判据）' if suffix == '' else '像素风关（诊断对照）'} ----")
        facts = analyze_group(load, directory, suffix, log)
        facts["pass"] = not facts["problems"]
        groups.append(facts)
        log.append("")

    primary, diag = groups[0], groups[1]

    # 阴性对照：同一个人跨两组（渲染模式变了、模型没变）的 XOR 必须比种族差小
    if primary.get("_grid_h") and diag.get("_grid_h"):
        ctrl = xor_ratio(primary["_grid_h"], diag["_grid_h"])
        log.append(f"---- 阴性对照 ----\n  同一个人（human）像素风开 vs 关 的剪影 XOR = {ctrl:.4f}"
                   + (f"；玩家/僵尸 XOR = {primary.get('xor'):.4f}（种族差应当更大）"
                      if primary.get("xor") is not None else ""))

    lines = ["# G211-3 居民真实体外观判据", ""] + log
    verdict_ok = struct_ok and primary["pass"]
    if verdict_ok:
        verdict = "PASS：结构 + 外观（像素风开）全部成立"
    elif struct_ok and not primary["pass"] and diag["pass"]:
        verdict = "不成立：像素风关时成立、像素风开时不成立（像素风合成 pass 遮住实体）"
    else:
        verdict = "不成立"
    lines.append(f"总结论：{verdict}"
                 + ("" if verdict_ok else "（判据阈值一个都没放宽，读数见上）"))
    report = "\n".join(lines)
    (out_dir / "g211-residents-report.txt").write_text(report, encoding="utf-8")
    print(report)

    def cell(g, key, fmt="{:.3f}"):
        val = g.get(key)
        return fmt.format(val) if isinstance(val, (int, float)) else "—"

    summary = ["## G211-3 居民外观（云端）", "",
               f"总结论：**{verdict}**", "",
               "| 读数 | 像素风开（主判据） | 像素风关（诊断） |", "| --- | --- | --- |",
               f"| 同框成规模像素团 | {primary.get('wide_count', 0)} | {diag.get('wide_count', 0)} |",
               f"| 像素尺度 px/格 | {cell(primary, 'ppb', '{:.1f}')} | {cell(diag, 'ppb', '{:.1f}')} |",
               f"| 髋带宽比 玩家/僵尸 | {cell(primary, 'hip_ratio')} | {cell(diag, 'hip_ratio')} |",
               f"| 整段剪影宽比（读数） | {cell(primary, 'width_ratio')} | {cell(diag, 'width_ratio')} |",
               f"| 剪影 XOR/并集 | {cell(primary, 'xor', '{:.4f}')} | {cell(diag, 'xor', '{:.4f}')} |",
               f"| 躯干亮度 骷髅/僵尸 | {cell(primary, 'lum_ratio')} | {cell(diag, 'lum_ratio')} |",
               f"| 结构断言 S0~S4 | {'成立' if struct_ok else '不成立'} | — |"]
    for g in groups:
        if g["problems"]:
            summary += ["", f"**{g['tag']} 不成立项**："] + [f"- {p}" for p in g["problems"]]
    (out_dir / "g211-residents-summary.md").write_text("\n".join(summary), encoding="utf-8")
    print("\n".join(summary))
    return 0 if verdict_ok else 1


if __name__ == "__main__":
    sys.exit(main())
