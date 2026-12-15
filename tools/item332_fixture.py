#!/usr/bin/env python3
"""Item 332 门禁自测数据：复刻旧客户端「按调色板 + 哈希撒树」的读数。

只用于本地判红（不需要 JVM / 游戏）：
  legacy 模式 = 旧 FarSpriteRenderer.updateTrees 的判定链（TerrainPalette.colorIndex +
               SpriteMath.treeAt 的 TREE_SALT / TREE_CHANCE=1/6），配一份合成高度场；
  fixed  模式 = 服务端真实树干列（合成世界里按原版平原树密度 1/5000 格确定性生成）。

真实树位置与旧精灵树点来自两套互不相干的算法，所以 legacy 的 sprites 与 trunks 对不上；
fixed 的 sprites 直接取 trunks（客户端只画服务端给的表），门禁应转绿。
"""

import argparse

SIZE = 1024
SEA = 66
PATCH = 16
FOREST = 3
GRASS = 2
ROCK = 5
TREE_CHANCE = 1.0 / 6.0
TREE_SALT = 0x77E3_5EED_1A2B_3C4D

MASK64 = (1 << 64) - 1


def _s64(v):
    v &= MASK64
    return v - (1 << 64) if v >= (1 << 63) else v


def _u64(v):
    return v & MASK64


def mix64(value):
    z = _s64(value + 0x9E3779B97F4A7C15)
    z = _s64((z ^ (_u64(z) >> 30)) * 0xBF58476D1CE4E5B9)
    z = _s64((z ^ (_u64(z) >> 27)) * 0x94D049BB133111EB)
    return _s64(z ^ (_u64(z) >> 31))


def sprite_hash2(seed, x, z):
    h = _s64(seed ^ _s64(x * 0x9E3779B97F4A7C15) ^ _s64(z * 0xC2B2AE3D27D4EB4F))
    return mix64(h)


def sprite_hash01(seed, x, z):
    return (_u64(sprite_hash2(seed, x, z)) >> 11) * (2.0 ** -53)


def palette_hash01(x, z):
    h = _s64(_s64(x * 0x9E3779B97F4A7C15) ^ _s64(z * 0xC2B2AE3D27D4EB4F))
    h = _s64(h ^ (_u64(h) >> 33))
    h = _s64(h * 0xFF51AFD7ED558CCD)
    h = _s64(h ^ (_u64(h) >> 33))
    h = _s64(h * 0xC4CEB9FE1A85EC53)
    h = _s64(h ^ (_u64(h) >> 33))
    return (_u64(h) >> 11) * (2.0 ** -53)


def patch_noise(x, z):
    px, pz = x // PATCH, z // PATCH
    fx = (x % PATCH) / PATCH
    fz = (z % PATCH) / PATCH
    n00 = palette_hash01(px, pz)
    n10 = palette_hash01(px + 1, pz)
    n01 = palette_hash01(px, pz + 1)
    n11 = palette_hash01(px + 1, pz + 1)
    top = n00 + (n10 - n00) * fx
    bottom = n01 + (n11 - n01) * fx
    return top + (bottom - top) * fz


def color_at(x, z):
    # 合成高度场：地表统一在 sea+10（aboves <=17 段），色号全由 patchNoise 决定
    noise = patch_noise(x, z)
    if noise < 0.55:
        return FOREST
    return GRASS if noise < 0.78 else ROCK


def build_palette():
    return [[color_at(x, z) for x in range(SIZE)] for z in range(SIZE)]


def pick_regions(palette):
    win = 160
    margin = 8
    step = 32
    # 二维前缀和：O(1) 数每个窗里的 FOREST / GRASS
    pf = [[0] * (SIZE + 1) for _ in range(SIZE + 1)]
    pg = [[0] * (SIZE + 1) for _ in range(SIZE + 1)]
    for z in range(SIZE):
        row = palette[z]
        rf = pf[z + 1]
        rg = pg[z + 1]
        pfz = pf[z]
        pgz = pg[z]
        cf = cg = 0
        for x in range(SIZE):
            c = row[x]
            if c == FOREST:
                cf += 1
            elif c == GRASS:
                cg += 1
            rf[x + 1] = pfz[x + 1] + cf
            rg[x + 1] = pgz[x + 1] + cg

    def rect(prefix, x0, z0, x1, z1):
        return (prefix[z1 + 1][x1 + 1] - prefix[z0][x1 + 1]
                - prefix[z1 + 1][x0] + prefix[z0][x0])

    best_forest = None
    best_open = None
    best_f = -1
    best_o = None
    for z0 in range(margin, SIZE - margin - win + 1, step):
        for x0 in range(margin, SIZE - margin - win + 1, step):
            x1, z1 = x0 + win - 1, z0 + win - 1
            f = rect(pf, x0, z0, x1, z1)
            g = rect(pg, x0, z0, x1, z1)
            if f > best_f:
                best_f = f
                best_forest = (x0, z0, x1, z1)
            score = (-f, g)
            if best_o is None or score > best_o[0]:
                best_o = (score, (x0, z0, x1, z1))
    best_open = best_o[1]
    city = (512, 512, 160)  # 合成世界的城圈：避开它，取城东侧一块
    cx, cz, cr = city
    cwin = 160
    c_x0 = max(margin, min(SIZE - margin - cwin, cx + cr + 12))
    c_z0 = max(margin, min(SIZE - margin - cwin, cz - cwin // 2))
    city_rect = (c_x0, c_z0, c_x0 + cwin - 1, c_z0 + cwin - 1)
    return {"forest": best_forest, "open": best_open, "city": city_rect}


def real_trees(palette, region):
    """合成世界的真实树：每 5000 格约一棵（1024² 约 205 棵，贴原版平原树密度）。"""
    x0, z0, x1, z1 = region
    n = 0
    for z in range(z0, z1 + 1):
        for x in range(x0, x1 + 1):
            if palette[z][x] != FOREST:
                continue
            # 独立于旧树盐的「世界生成」哈希
            h = _u64(mix64(_s64(x * 0x9E3779B97F4A7C15 ^ z * 0xBF58476D1CE4E5B9 ^ 0x1234_5678)))
            if h % 5000 == 0:
                n += 1
    return n


def legacy_sprites(palette, region):
    """旧客户端 updateTrees 的树四边形数：FOREST 且 hash01(TREE_SALT,x,z) < 1/6。"""
    x0, z0, x1, z1 = region
    n = 0
    for z in range(z0, z1 + 1):
        for x in range(x0, x1 + 1):
            if palette[z][x] == FOREST and sprite_hash01(TREE_SALT, x, z) < TREE_CHANCE:
                n += 1
    return n


def render(mode):
    palette = build_palette()
    regions = pick_regions(palette)
    lines = []
    for kind in ("forest", "open", "city"):
        x0, z0, x1, z1 = regions[kind]
        lines.append(f"[worldbox] [trees-region] kind={kind} x0={x0} z0={z0} x1={x1} z1={z1} window=160")
    for kind in ("forest", "open", "city"):
        x0, z0, x1, z1 = regions[kind]
        real = real_trees(palette, regions[kind])
        sprites = legacy_sprites(palette, regions[kind]) if mode == "legacy" else real
        lines.append(f"[worldbox] [trees-real] tag={kind} x0={x0} z0={z0} x1={x1} z1={z1} "
                     f"trunks={real} logs={real * 4} leaves={real * 20}")
        lines.append(f"[worldbox] [trees-sprite] tag={kind} x0={x0} z0={z0} x1={x1} z1={z1} "
                     f"sprites={sprites} sites={sprites} mesh_ready=1 version=1")
    return "\n".join(lines) + "\n"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("mode", choices=("legacy", "fixed"))
    args = ap.parse_args()
    print(render(args.mode), end="")


if __name__ == "__main__":
    main()
