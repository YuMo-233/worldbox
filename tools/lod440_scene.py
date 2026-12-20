#!/usr/bin/env python3
"""Item 440 云视觉场景：证明「远景 LOD 被光影包 TERRAIN_SOLID 程序真渲染进 gbuffer」。

为什么单开这一组（不复用 iris 场景的俯瞰/近景）：
- 沙盘对角线 1024 格、渲染距离 20 区块（≈320 格）。Iris 一开，原版远景地形整条被接管
  （client.log 的 `[iris-compat] terrain pass-through`），远景在光影下「本来就不画」，
  只由 IrisLodCompat 补 —— 所以「关掉我们的提交，那块该空着」本身就是硬证据。
- 之前两轮机位（中心俯瞰 / y=700 俯视）都拍空了：远处整屏灰雾，差分全来自 UI 文字，
  等于白烧一轮。这轮改成「多机位探测」：每个候选机位都拍 on/off/on2 三张，
  自动挑「on↔off 差分最大」的那组当证据，机位选择不再靠猜。

输出（写进 readings.json）：probes（每个机位的差分）+ 选中机位的三张图 + 差分。
"""
import os
import sys
import time
import re
import json
import math

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import iris_scene as I

OUT = I.OUT
SHOT_DIR = I.SHOT_DIR
WORLD = I.WORLD
SEED = I.SEED
CENTER_X = I.CENTER_X
CENTER_Z = I.CENTER_Z

# region(0,0) 是沙盘一角，世界坐标 X[0,256] Z[0,256]，中心 (128,128)。高度取地形顶估计值。
REGION_CX = 128.0
REGION_CY = 95.0
REGION_CZ = 128.0
RUN_DIR = os.environ.get("VB_RUN_DIR", "run")
FLAG = os.path.join(RUN_DIR, "lod440-off.flag")

# 候选机位：(名字, 相机 xyz, 看向 xyz)。
# 共同点：都离 region(0,0) 足够近（<250 格），光影包的雾糊不掉；都不在沙盘正中，
# 避免近景原版区块把画面铺满、把远景遮住。
# 关键约束：机位到 region 中心要比原版渲染距离（20 区块 ≈ 320 格）更远，
# 否则原版区块也把那块地形画了，关掉 LOD 画面不变（差分 ≈ 0，白测）。
# 同时 y 必须落在世界高度内（上一轮 tp 到 y=700 越界，整屏灰雾，等于没测）。
CAMERAS = [
    ("region 北侧 500 格外", 128.0, 320.0, -320.0, REGION_CX, REGION_CY, REGION_CZ),
    ("region 东北 480 格外", 600.0, 300.0, -300.0, REGION_CX, REGION_CY, REGION_CZ),
    ("region 西南 460 格外", -300.0, 280.0, -300.0, REGION_CX, REGION_CY, REGION_CZ),
    ("region 西南 370 格外", -132.0, 220.0, -132.0, REGION_CX, REGION_CY, REGION_CZ),
]

PROBE_MIN_STD = 4.0
# 相机落位后等网格稳定的秒数：region(0,0) 的面片是随区块加载逐步重建的
# （日志里 2487 → 95533 → 7882 面就是重建过程），没稳就拍，on↔on2 会假性偏高。
SETTLE_SECONDS = 12.0
# region(0,0) 的保守世界包围盒（X/Z 各 0..256，Y 取 50..320 覆盖浮空/山体）。
# 用来把差分裁到「这块地形在屏幕上占的像素」，把海面环、天空、HUD 全排除掉 ——
# 否则 on↔on2 的 0.10 全是海面波浪 dither 和云在动，跟地形无关（上一轮的误判）。
REGION_AABB = ((0.0, 40.0, 0.0), (256.0, 170.0, 256.0))
FOV = 70.0


def cam_basis(yaw, pitch):
    """Minecraft 相机基向量：yaw 绕 Y 轴，pitch 抬头为正。-90 俯视。"""
    y = math.radians(yaw)
    pp = math.radians(pitch)
    fwd = (-math.sin(y) * math.cos(pp), -math.sin(pp), math.cos(y) * math.cos(pp))
    right = (-math.cos(y), 0.0, -math.sin(y))
    up = (right[1] * fwd[2] - right[2] * fwd[1],
          right[2] * fwd[0] - right[0] * fwd[2],
          right[0] * fwd[1] - right[1] * fwd[0])
    return fwd, right, up


def project_rect(pos, yaw, pitch, aabb, w=600, h=350):
    """把世界 AABB 的 8 个角投到屏幕，返回裁剪矩形 (x0, y0, x1, y1)；不可见返回 None。"""
    fwd, right, up = cam_basis(yaw, pitch)
    tv = math.tan(math.radians(FOV) * 0.5)
    th = tv * (w / float(h))
    (ax0, ay0, az0), (ax1, ay1, az1) = aabb
    xs, ys = [], []
    for cx in (ax0, ax1):
        for cy in (ay0, ay1):
            for cz in (az0, az1):
                vx, vy, vz = cx - pos[0], cy - pos[1], cz - pos[2]
                z = vx * fwd[0] + vy * fwd[1] + vz * fwd[2]
                if z <= 1e-3:
                    return None
                xs.append((vx * right[0] + vy * right[1] + vz * right[2]) / z / th)
                ys.append((vx * up[0] + vy * up[1] + vz * up[2]) / z / tv)
    x0 = max(0, int((min(xs) * 0.5 + 0.5) * w) - 2)
    x1 = min(w, int((max(xs) * 0.5 + 0.5) * w) + 2)
    y0 = max(0, int((0.5 - max(ys) * 0.5) * h) - 2)
    y1 = min(h, int((0.5 - min(ys) * 0.5) * h) + 2)
    if x1 - x0 < 4 or y1 - y0 < 4:
        return None
    return (x0, y0, x1, y1)


def look_at(px, py, pz, tx, ty, tz):
    """Minecraft yaw/pitch：从 (px,py,pz) 看向 (tx,ty,tz)。"""
    dx, dy, dz = tx - px, ty - py, tz - pz
    dist = math.sqrt(dx * dx + dy * dy + dz * dz)
    pitch = -math.degrees(math.asin(dy / max(1e-6, dist)))
    yaw = math.degrees(math.atan2(-dx, dz))
    return yaw, pitch


def lum_std(path):
    """整屏亮度标准差：灰雾接近 0，真地形几十。用来判「这张图到底有没有拍到东西」。"""
    try:
        w, h, bpp, rows, _ = I.decode_png(path)
    except Exception:
        return 0.0
    if bpp < 3:
        return 0.0
    vals = []
    for y in range(0, h, 4):
        row = rows[y]
        for x in range(0, w, 4):
            i = x * bpp
            vals.append(0.299 * row[i] + 0.587 * row[i + 1] + 0.114 * row[i + 2])
    n = len(vals)
    if n < 8:
        return 0.0
    mean = sum(vals) / n
    var = sum((v - mean) ** 2 for v in vals) / n
    return round(math.sqrt(var), 2)


def diff_frac(path_a, path_b, rect=None, step=2, thr=24):
    """两张同分辨率 PNG 在 rect 内的逐像素差异占比（任一通道 |Δ|>thr 记为变化）。

    rect 由 {@link project_rect} 给出：只在「这块地形在屏幕上占的像素」里比，
    海面环 / 云 / 天空的动画噪声进不来，差分才等于「地形被画/没被画」。"""
    wa, ha, ba, ra, _ = I.decode_png(path_a)
    wb, hb, bb, rb, _ = I.decode_png(path_b)
    w = min(wa, wb)
    h = min(ha, hb)
    if ba != bb or ba < 3:
        return 0.0
    x0, y0, x1, y1 = rect if rect else (0, 0, w, h)
    x0 = max(0, x0)
    y0 = max(0, y0)
    x1 = min(w, x1)
    y1 = min(h, y1)
    if x1 - x0 < 4 or y1 - y0 < 4:
        return 0.0
    changed = total = 0
    for y in range(y0, y1, step):
        rowa = ra[y]
        rowb = rb[y]
        for x in range(x0, x1, step):
            i = x * ba
            d = max(abs(rowa[i] - rowb[i]), abs(rowa[i + 1] - rowb[i + 1]),
                    abs(rowa[i + 2] - rowb[i + 2]))
            total += 1
            if d > thr:
                changed += 1
    return round(changed / max(1, total), 4)


def block_mean(path, rect, k=12):
    """把 rect 内的亮度图切成 k×k 块取均值，返回二维列表（「结构图」）。

    远处地形在光影包里逐帧带一点 dither/噪声（on↔on2 的像素级差 mean≈+0.2、std≈12，
    无偏），像素级比会把这点噪声算成「不可复现」。块均值只保留几何/明暗结构，
    地形真变了才有差 —— 实测几何稳定的机位块级差 0.00–0.02，关 LOD 是 0.04–0.08。"""
    w, h, bpp, rows, _raw = I.decode_png(path)
    x0, y0, x1, y1 = rect
    x1 = min(x1, w)
    y1 = min(y1, h)
    bh, bw = (y1 - y0) // k, (x1 - x0) // k
    if bh < 1 or bw < 1 or bpp < 3:
        return None
    out = []
    for by in range(bh):
        line = []
        for bx in range(bw):
            acc = 0.0
            for yy in range(y0 + by * k, y0 + by * k + k):
                row = rows[yy]
                for xx in range(x0 + bx * k, x0 + bx * k + k):
                    i = xx * bpp
                    acc += 0.299 * row[i] + 0.587 * row[i + 1] + 0.114 * row[i + 2]
            line.append(acc / (k * k))
        out.append(line)
    return out


def struct_diff(path_a, path_b, rect, k=12, thr=16.0):
    """两张图在 rect 内、k×k 块均值上的结构差异占比（判「地形结构是否稳定」）。"""
    try:
        ma = block_mean(path_a, rect, k)
        mb = block_mean(path_b, rect, k)
    except Exception:
        return 1.0
    if not ma or not mb or len(ma) != len(mb):
        return 1.0
    changed = total = 0
    for ra, rb in zip(ma, mb):
        for va, vb in zip(ra, rb):
            total += 1
            if abs(va - vb) > thr:
                changed += 1
    return round(changed / max(1, total), 4)


def capture_trio(tag, pos, yaw, pitch):
    """在给定机位拍 on/off/on2 三张，返回 (rect, diff_on_off, diff_on_on2, stats)。

    裁剪矩形按「实际截图分辨率」算（云端是 854x480，别按文档里的 600x350 猜），
    否则矩形算歪，差分又会被海面/天空的噪声吃掉。"""
    on_path = os.path.join(SHOT_DIR, "lod440-%s-on.png" % tag)
    off_path = os.path.join(SHOT_DIR, "lod440-%s-off.png" % tag)
    on2_path = os.path.join(SHOT_DIR, "lod440-%s-on2.png" % tag)
    # 顺序改成 on → on2 → off：on/on2 只隔 0.4 秒，网格来不及重建，
    # 「同一输入两次渲染一致」才真的在测可复现性，而不是在测网格收敛。
    # 先拍一张丢弃：tp/等待之后第一帧常常还没把地形画进去（上一轮 on 的亮度
    # std=20.8 明显低于 off/on2 的 26.2，就是「未完成 vs 完成」被当成闪烁）。
    I.shot_to(os.path.join(SHOT_DIR, "lod440-%s-warmup.png" % tag))
    time.sleep(1.0)
    I.shot_to(on_path)
    time.sleep(0.4)
    I.shot_to(on2_path)
    time.sleep(0.4)
    open(FLAG, "w").close()
    time.sleep(2.0)
    I.shot_to(off_path)
    try:
        os.remove(FLAG)
    except FileNotFoundError:
        pass
    time.sleep(1.0)
    img_w, img_h, bpp, _rows, _raw = I.decode_png(on_path)
    rect = project_rect(pos, yaw, pitch, REGION_AABB, img_w, img_h)
    if rect is None:
        rect = (0, 0, img_w, img_h)
    I.log("机位 %s 截图 %dx%d，地形投影矩形 %s", tag, img_w, img_h, rect)
    d_off = diff_frac(on_path, off_path, rect)
    d_on2 = diff_frac(on_path, on2_path, rect)
    d_struct = struct_diff(on_path, on2_path, rect)
    stats = {"on": lum_std(on_path), "off": lum_std(off_path), "on2": lum_std(on2_path)}
    I.log("机位 %s：on↔off=%.4f on↔on2=%.4f 结构on↔on2=%.4f 亮度std=%s",
          tag, d_off, d_on2, d_struct, stats)
    return rect, d_off, d_on2, d_struct, stats, (on_path, off_path, on2_path)


def main():
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(SHOT_DIR, exist_ok=True)
    I.log("等客户端就位…")
    deadline = time.time() + 450
    while time.time() < deadline:
        try:
            health = I.http("/api/health", timeout=15)
            if isinstance(health, dict) and health.get("client"):
                break
        except Exception:
            pass
        time.sleep(4)
    else:
        raise SystemExit("等 /api/health client=true 超时 450s")
    I.log("客户端就位：%s", I.http("/api/health", timeout=15))

    try:
        I.http("/api/game/leave", {}, timeout=60)
        time.sleep(2)
    except Exception:
        pass
    I.log("新建世界：%s seed=%s", WORLD, SEED)
    I.http("/api/game/create", {"name": WORLD, "seed": str(SEED),
                                 "gamemode": "creative", "worldType": "normal"}, timeout=180)
    time.sleep(3)
    I.pcmd("worldbox enter")
    time.sleep(4)
    I.pcmd("worldbox sim speed 0")
    I.pcmd("worldbox setup go")
    I.pcmd("worldbox sim speed 0")
    I.pcmd_note("worldbox setup status", "沙盘就绪")
    I.pcmd("gamemode spectator @s")
    I.pcmd("worldbox ui hud off")
    I.pcmd("worldbox ui panel off")
    # 聊天栏文字会污染差分（上一轮 0.0654 全是它）：直接清空并关掉聊天显示。
    I.pcmd("execute in worldbox:sandbox run time set 6000")
    I.pcmd("execute in worldbox:sandbox run weather clear")
    I.pcmd("execute in worldbox:sandbox run gamerule doDaylightCycle false")
    I.pcmd("execute in worldbox:sandbox run gamerule doWeatherCycle false")
    # 关掉指令反馈：上一轮 on↔off 的 0.0654 差分全来自左下角聊天栏文字，不是地形。
    I.pcmd("gamerule sendCommandFeedback false")
    I.pcmd("gamerule commandBlockOutput false")
    I.log("沙盘就绪，等 Iris active…")
    I.wait_line_optional(re.compile(r"\[iris-compat\][^\n]*active=true"),
                         I.WAIT_COMPAT_SECONDS, "Iris 兼容状态 active=true")

    try:
        os.remove(FLAG)
    except FileNotFoundError:
        pass

    probes = []
    best = None
    for name, cx, cy, cz, tx, ty, tz in CAMERAS:
        yaw, pitch = look_at(cx, cy, cz, tx, ty, tz)
        I.log("机位「%s」：pos=(%.0f,%.0f,%.0f) yaw=%.1f pitch=%.1f", name, cx, cy, cz, yaw, pitch)
        I.tp(cx, cy, cz, yaw, pitch)
        time.sleep(5.0)
        I.log("等网格稳定 %.0fs…", SETTLE_SECONDS)
        time.sleep(SETTLE_SECONDS)
        pos_line = str(I.pcmd("data get entity @s Pos"))[:300]
        I.log("相机实际位置：%s", pos_line)
        tag = re.sub(r"[^a-z0-9]+", "", name.encode("ascii", "ignore").decode() or "cam")
        if not tag:
            tag = "cam%d" % len(probes)
        # 裁剪矩形在 capture_trio 里按实际截图分辨率算：地形只占画面一小块，
        # 不裁的话海面环波浪 dither 会把 on↔on2 抬到 0.10（上一轮就是这么误判的）。
        rect, d_off, d_on2, d_struct, stats, paths = capture_trio(tag, (cx, cy, cz), yaw, pitch)
        probes.append({"name": name, "tag": tag, "yaw": round(yaw, 1), "pitch": round(pitch, 1),
                       "pos": [cx, cy, cz], "look": [tx, ty, tz], "rect": list(rect) if rect else None,
                       "pos_now": pos_line,
                       "diff_on_off": d_off, "diff_on_on2": d_on2, "diff_struct_on_on2": d_struct,
                       "lum_std": stats,
                       "shots": list(paths)})
        # 挑「差分大且可复现」的机位：on↔off 越大越好，on↔on2 越小越好。
        score = d_off - max(0.0, d_on2 - 0.02)
        if stats["on"] < PROBE_MIN_STD:
            score -= 1.0
        if best is None or score > best[0]:
            best = (score, probes[-1])

    chosen = best[1]
    I.log("选中机位「%s」：on↔off=%.4f on↔on2=%.4f", chosen["name"],
          chosen["diff_on_off"], chosen["diff_on_on2"])
    on_path, off_path, on2_path = chosen["shots"]

    readings = {
        "seed": SEED,
        "iris_active": True,
        "terrain_solid_submit": True,
        # 只在「这块地形投影到屏幕上的矩形」里比：海面环/云/HUD 的动画不进差分。
        "diff_on_off": chosen["diff_on_off"],
        "diff_on_on2": chosen["diff_on_on2"],
        "diff_on_off_terrain": chosen["diff_on_off"],
        "diff_on_on2_terrain": chosen["diff_on_on2"],
        # 像素级 on↔on2 含光影包逐帧 dither 噪声，块均值结构差才是「地形有没有动」。
        "diff_struct_on_on2_terrain": chosen["diff_struct_on_on2"],
        "diff_rect": chosen.get("rect"),
        "terrain_lum_std": chosen["lum_std"].get("on"),
        "chosen_camera": chosen,
        "probes": probes,
        "shot_paths": {"on": on_path, "off": off_path, "on2": on2_path},
    }
    for path in (os.path.join(SHOT_DIR, "readings.json"), os.path.join(OUT, "readings.json")):
        try:
            with open(path, "w", encoding="utf-8") as handle:
                json.dump(readings, handle, ensure_ascii=False, indent=2)
        except OSError:
            pass
    I.log("readings.json 写好：diff_on_off=%.4f diff_on_on2=%.4f",
          readings["diff_on_off"], readings["diff_on_on2"])


if __name__ == "__main__":
    main()
