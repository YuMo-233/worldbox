import os, sys, zipfile, math
import numpy as np
from PIL import Image
JAR = r"C:/Users/Administrator/.gradle/caches/neoformruntime/artifacts/minecraft_1.21.1_client.jar"
OUT = r"C:/Users/Administrator/orca/workspaces/小游戏mod/sterlet/.tmp_water"
os.makedirs(OUT, exist_ok=True)
z = zipfile.ZipFile(JAR)
def png(name):
    with z.open(name) as f:
        return np.array(Image.open(f).convert("RGBA")).astype(np.float32) / 255.0
still = png("assets/minecraft/textures/block/water_still.png")
splash = [png("assets/minecraft/textures/particle/splash_%d.png" % i) for i in range(4)]
print("still", still.shape, "splash", splash[0].shape, [int((s[:,:,3]>0.5).sum()) for s in splash])
WATER = still[0:16, 0:16, :3]   # 第一帧
def texel(ix, iy):
    return WATER[int(iy) % 16, int(ix) % 16]

def sim(dist, W=1280, H=720, fov=70.0, alpha_curve=True, smooth=False):
    fy = math.tan(math.radians(fov) / 2.0)
    cx, cy = W / 2.0, H / 2.0
    ys, xs = np.mgrid[0:H, 0:W].astype(np.float32)
    # 视线方向 → 幕面 z=dist 上的世界点
    dx = (xs - cx) / cx * fy * (W / H)
    dy = -(ys - cy) / cy * fy
    # 相机在 (0,16,-534)，幕面 z=-524 → dist=10；向下俯视 43.2°
    pitch = math.radians(-43.2)
    # 幕面世界坐标：用屏幕投影近似（俯视时 y 与 z 混合，这里取平面内竖直/水平两轴）
    u = dx * dist * (W / H) / (W / H)
    v = dy * dist + 16.0 - (dist * math.tan(-pitch))
    pxw = max(2.0 * fy * dist / H, 1e-6)
    cell = max(pxw * 6.0, 1.0 / 16.0)
    t = (66.0 - v) / 64.0
    inside = (t >= 0.0) & (t <= 1.0) & (np.abs(u) < 420.0)
    out = np.zeros((H, W, 3), np.float32)
    # 背景：天空 + 海 + 一块绿色地形（测穿模）
    sky = np.clip(0.55 + 0.35 * (1.0 - ys / H), 0, 1)
    out[:, :, 0] = 0.45 * sky + 0.10; out[:, :, 1] = 0.62 * sky + 0.15; out[:, :, 2] = 0.92 * sky + 0.05
    sea = (ys > H * 0.55)
    out[sea] = np.array([0.10, 0.24, 0.52], np.float32)
    terr = (ys > H * 0.72) & (ys < H * 0.86)
    out[terr] = np.array([0.22, 0.48, 0.16], np.float32)
    # 水幕着色
    gi = np.floor(u / cell); gj = np.floor((v * 1.0 + 0.0) / cell)
    tx = np.mod(gi, 16).astype(int); ty = np.mod(gj, 16).astype(int)
    col = WATER[ty, tx]
    if smooth:
        wave = 0.5 + 0.5 * np.sin(u * 0.55 + v * 0.35)
        noise = 0.5 + 0.5 * np.sin(u * 3.1 + np.sin(v * 1.7) * 2.0)
        col = np.stack([0.22 + 0.10 * wave + 0.05 * noise,
                        0.42 + 0.14 * wave + 0.06 * noise,
                        0.78 + 0.16 * wave + 0.04 * noise], -1)
    tint = np.array([0.62, 0.80, 1.0], np.float32)
    col = col * tint
    av = (232.0 + (16.0 - 232.0) * np.clip(t, 0, 1)) / 255.0
    a = np.clip(av * 3.0, 0, 1) if alpha_curve else np.ones_like(av)
    a = np.where(a < 0.34, 0.0, np.floor(a * 4 + 0.5) / 4)
    a = a * inside
    out = col * a[..., None] + out * (1 - a[..., None])
    return np.clip(out, 0, 1), t, u, v, a, cell, pxw

def flat_ratio(img, mask):
    same = np.all(img[:, 1:] == img[:, :-1], axis=2)
    m = mask[:, 1:]
    return float(same[m].mean()) if m.any() else 0.0

def save(img, name):
    Image.fromarray((img * 255).astype(np.uint8)).save(os.path.join(OUT, name))

near, t, u, v, a, cell, pxw = sim(10.0)
mask = a > 0.5
print("near: pxw=%.4f cell=%.4f blocks  covered=%.2f  flat=%.3f" % (pxw, cell, mask.mean(), flat_ratio(near, mask)))
save(near, "near_pixel.png")
hero, t2, u2, v2, a2, cell2, pxw2 = sim(140.0)
mask2 = a2 > 0.5
print("hero: pxw=%.4f cell=%.4f blocks  covered=%.2f  flat=%.3f" % (pxw2, cell2, mask2.mean(), flat_ratio(hero, mask2)))
save(hero, "hero_pixel.png")
sm, _, _, _, asm, _, _ = sim(10.0, smooth=True)
print("smooth control flat=%.3f" % flat_ratio(sm, asm > 0.5))
save(sm, "near_smooth.png")