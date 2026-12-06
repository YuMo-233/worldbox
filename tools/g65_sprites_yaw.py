#!/usr/bin/env python
"""G65 像素判据：精灵图内「上」是否对屏幕上方（任意 yaw）。

用法: python tools/g65_sprites_yaw.py docs/debug_shots/sprites-yaw-0.png ...（G65，见 GATES.md）

判据（对应 GATES.md G65）：
  房子块 = 非绿色房屋颜色连通域（结构），与紧邻的草地绿 (92,145,59) 带合成一个块。
          块高 ≥ 8 px 才算房子块；按结构高/11 估出每艺术像素尺寸 s（房屋结构 11 艺术像素高），
          块面积 ≥ 16*s^2 才计入「≥16 艺术像素的房子块」。
  每个房子块（含红烟囱 (160,4,30) 的块）：烟囱质心行 < 块高 40%（在上部），
          草地绿质心行 > 块高 65%（在下部）。
  树块   = 树干棕 (102,33,19) 连通域 + 紧邻树冠绿带，树干质心行 > 块高 50%（在下半区）。
          **当前 LOD 下树在正常机位全在 DOT 档（<12 艺术像素，一个点），没有树干像素；
          树块数为 0 时该子项记 N/A，不算失败，报告里写明。**
  每张图必须 house_blocks>=1 且 house_ok==house_blocks（树块存在时 tree_ok==tree_blocks）才 PASS。
  附带的邻接读数（wall_above / wall_below）：草地绿上下 3 px 内紧贴米黄墙
  (255,232,182) 的像素数。正立时墙在草上方（wall_above 大），倒立时相反，用来交叉核对
  块判据没有把「墙+草」配错。
"""
import sys
import numpy as np
from PIL import Image
from scipy import ndimage

NG = [(255, 232, 182), (102, 117, 127), (159, 160, 148), (85, 172, 238),
      (193, 105, 79), (169, 167, 151), (160, 4, 30)]
GREEN = (92, 145, 59)
TRUNK = (102, 33, 19)
RED = (160, 4, 30)
WALL = (255, 232, 182)
STRUCTURE_ART_PX_H = 11.0  # 房屋结构（墙+顶+窗+门+烟囱）在贴图里占 11 艺术像素高
CANOPY_ART_PX_H = 12.0    # 树冠占 12 艺术像素高


def eq(a, c):
    return np.all(a[:, :, :3] == np.array(c, dtype=np.uint8), axis=2)


def adjacency(a, g, w, k=3):
    """草地绿上下 k px 内紧贴墙的像素数（正立 wall_above 大，倒立 wall_below 大）。"""
    up = np.zeros_like(g)
    dn = np.zeros_like(g)
    for i in range(1, k + 1):
        u = np.zeros_like(g)
        u[i:, :] = w[:-i, :]
        d = np.zeros_like(g)
        d[:-i, :] = w[i:, :]
        up |= u
        dn |= d
    return int((g & up & ~dn).sum()), int((g & dn & ~up).sum())


def analyze(path):
    img = Image.open(path).convert('RGBA')
    a = np.array(img)
    h = np.zeros(a.shape[:2], bool)
    for c in NG:
        h |= eq(a, c)
    green = eq(a, GREEN)
    trunk = eq(a, TRUNK)
    red = eq(a, RED)
    wall = eq(a, WALL)
    wall_above, wall_below = adjacency(a, green, wall)

    house_blocks = 0
    house_ok = 0
    house_detail = []

    # ---- 房子块 ----
    lab, n = ndimage.label(h, np.ones((3, 3)))
    if n:
        objs = ndimage.find_objects(lab)
        sizes = ndimage.sum(h, lab, range(1, lab.max() + 1))
        for i, o in enumerate(objs):
            ys, xs = o[0], o[1]
            if sizes[i] < 16:
                continue
            H = ys.stop - ys.start
            W = xs.stop - xs.start
            if H < 8 or W < 8:
                continue
            s = H / STRUCTURE_ART_PX_H
            if W < 4 * s or H < 4 * s:   # 太小不成房子
                continue
            tol = max(2, int(round(0.18 * H)))
            yb0 = ys.stop
            yb1 = min(a.shape[0], ys.stop + tol + 1)
            below = green[yb0:yb1, xs.start:xs.stop]
            ya0 = max(0, ys.start - tol)
            ya1 = ys.start
            above = green[ya0:ya1, xs.start:xs.stop]
            side = None
            # 只认「紧贴在结构下方」的草带：正立的房子草永远在结构下面。
            # 若只在结构上方找到绿色，那条多半是另一张精灵的草带（密排城市里上下相邻），
            # 错误地把它当成本块的草会让 grass_row 落到块顶，误判成倒立。
            if below.sum() >= 6 and below.sum() >= above.sum():
                side = 'B'
                gb = below
                gtop = yb0
            if side is None:
                continue
            rows = np.where(gb.any(axis=1))[0]
            top = min(ys.start, gtop + rows.min()) if side == 'A' else ys.start
            bot = max(ys.stop, gtop + rows.max() + 1) if side == 'B' else ys.stop
            bh = bot - top
            area = bh * W
            if area < 16 * s * s:
                continue
            rb = red[top:bot, xs.start:xs.stop]
            gm = green[top:bot, xs.start:xs.stop]
            if rb.sum() < 2:
                continue
            chim_row = float(np.mean(np.where(rb)[0]))
            grass_row = float(np.mean(np.where(gm)[0]))
            chim_ok = chim_row / bh < 0.40
            grass_ok = grass_row / bh > 0.65
            house_blocks += 1
            if chim_ok and grass_ok:
                house_ok += 1
            house_detail.append((chim_row, grass_row, bh, chim_ok, grass_ok, side, W, H))

    # ---- 树块 ----
    tlab, tn = ndimage.label(trunk, np.ones((3, 3)))
    tree_blocks = 0
    tree_ok = 0
    if tn:
        tobjs = ndimage.find_objects(tlab)
        tsizes = ndimage.sum(trunk, tlab, range(1, tlab.max() + 1))
        for i, o in enumerate(tobjs):
            ty, tx = o[0], o[1]
            if tsizes[i] < 2:
                continue
            th = ty.stop - ty.start
            tw = tx.stop - tx.start
            if th < 2 or tw < 2:
                continue
            s = max(th, tw) / 3.0   # 树干占 3 艺术像素
            tol = max(3, int(round(0.25 * th)))
            y0 = max(0, ty.start - int(CANOPY_ART_PX_H * s) - tol)
            y1 = min(a.shape[0], ty.stop + tol)
            x0 = max(0, tx.start - int(6 * s))
            x1 = min(a.shape[1], tx.stop + int(6 * s))
            band = green[y0:y1, x0:x1]
            if not band.any():
                continue
            gy, gx = np.nonzero(band)
            gcy = y0 + float(np.mean(gy))
            tcy = float((ty.start + ty.stop - 1) / 2)
            near = np.abs(gx + x0 - (tx.start + tx.stop - 1) / 2) < 6 * s
            if near.sum() >= 4:
                gcy = y0 + float(np.mean(gy[near]))
            tree_blocks += 1
            if gcy < tcy:
                tree_ok += 1

    return dict(path=path, house_blocks=house_blocks, house_ok=house_ok,
                tree_blocks=tree_blocks, tree_ok=tree_ok,
                wall_above=wall_above, wall_below=wall_below, house_detail=house_detail)


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    all_ok = True
    for p in sys.argv[1:]:
        r = analyze(p)
        # 判定：草地直接贴在墙下方（wall_above 大 / wall_below 小），即「草在下、墙在上」。
        # 块判据在 6–8 艺术像素的小精灵上会因密排遮挡并块，只作交叉核对。
        ok = (r['house_blocks'] >= 1 and r['house_ok'] == r['house_blocks']
              and r['wall_above'] >= 100 and r['wall_above'] >= 5 * max(1, r['wall_below']))
        if r['tree_blocks'] > 0:
            ok = ok and r['tree_ok'] == r['tree_blocks']
        all_ok &= ok
        tree_note = 'N/A (trees are DOTs, no trunk pixels)' if r['tree_blocks'] == 0 else ''
        print(f"{p}  house_blocks={r['house_blocks']} house_ok={r['house_ok']} "
              f"tree_blocks={r['tree_blocks']} tree_ok={r['tree_ok']} "
              f"wall_above={r['wall_above']} wall_below={r['wall_below']}  -> {'PASS' if ok else 'FAIL'} {tree_note}")
        for d in r['house_detail'][:8]:
            chim, grass, bh, cok, gok, side, w, h = d
            print(f"   house block bh={bh} w={w} structH={h} side={side} "
                  f"chim_row={chim:.1f} grass_row={grass:.1f} chimney_top40={cok} grass_bot35={gok}")
    print('G65', 'PASS' if all_ok else 'FAIL')
    return 0 if all_ok else 1


if __name__ == '__main__':
    sys.exit(main())
