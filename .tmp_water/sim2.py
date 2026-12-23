import os, zipfile, math
import numpy as np
from PIL import Image
JAR = r"C:/Users/Administrator/.gradle/caches/neoformruntime/artifacts/minecraft_1.21.1_client.jar"
OUT = r"C:/Users/Administrator/orca/workspaces/小游戏mod/sterlet/.tmp_water"
z = zipfile.ZipFile(JAR)
def png(n):
    with z.open(n) as f: return np.array(Image.open(f).convert("RGBA")).astype(np.float32)/255.0
still = png("assets/minecraft/textures/block/water_still.png")
splash = [png("assets/minecraft/textures/particle/splash_%d.png" % i) for i in range(4)]
WATER = still[0:16,0:16,:3]
TINT = np.array([0.62,0.80,1.0], np.float32)

def curtain_view(view_h, view_w, W=1280, H=720, smooth=False, alpha_mul=3.0, cut=0.34):
    ys, xs = np.mgrid[0:H,0:W].astype(np.float32)
    pxw = view_h/H
    u = (xs/W-0.5)*view_w
    v = 66.0 - ys/H*view_h
    cell = max(pxw*6.0, 1.0/16.0)
    t = np.clip((66.0-v)/64.0, 0, 1)
    gi = np.floor(u/cell); gj = np.floor((v+8.0)/cell)
    col = WATER[np.mod(gj,16).astype(int), np.mod(gi,16).astype(int)]
    if smooth:
        wave = 0.5+0.5*np.sin(u*0.55+v*0.35); noise = 0.5+0.5*np.sin(u*3.1+np.sin(v*1.7)*2.0)
        col = np.stack([0.22+0.10*wave+0.05*noise, 0.42+0.14*wave+0.06*noise, 0.78+0.16*wave+0.04*noise], -1)
    col = col*TINT
    sky = np.clip(0.60+0.30*(1-ys/H),0,1)
    bg = np.stack([0.45*sky+0.10, 0.62*sky+0.15, 0.92*sky+0.05], -1)
    bg[(ys > H*0.55)] = np.array([0.10,0.24,0.52], np.float32)
    bg[(ys > H*0.74)&(ys < H*0.88)] = np.array([0.22,0.48,0.16], np.float32)   # 幕后的地形（测穿模）
    av = (232.0+(16.0-232.0)*t)/255.0
    a = np.clip(av*alpha_mul, 0, 1)
    a = np.where(a < cut, 0.0, np.floor(a*4+0.5)/4)
    img = col*a[...,None] + bg*(1-a[...,None])
    return np.clip(img,0,1), a

def flat_ratio(img, mask):
    same = np.all(img[:,1:] == img[:,:-1], axis=2); m = mask[:,1:]
    return float(same[m].mean()) if m.any() else 0.0
def save(img, name): Image.fromarray((img*255).astype(np.uint8)).save(os.path.join(OUT,name))

near, an = curtain_view(64.0, 64.0*1280/720)
hero, ah = curtain_view(900.0, 900.0*1280/720)
sm, asm = curtain_view(64.0, 64.0*1280/720, smooth=True)
print("near flat=%.3f cover=%.2f" % (flat_ratio(near, an>0.5), (an>0.5).mean()))
print("hero flat=%.3f cover=%.2f" % (flat_ratio(hero, ah>0.5), (ah>0.5).mean()))
print("smooth flat=%.3f" % flat_ratio(sm, asm>0.5))
save(near,"near_pixel.png"); save(hero,"hero_pixel.png"); save(sm,"near_smooth.png")

# 粒子特写：原版 splash 精灵按 8x8 像素格放大铺到方块大小的四边形上
H2,W2 = 480,720
ys,xs = np.mgrid[0:H2,0:W2].astype(np.float32)
bg = np.zeros((H2,W2,3),np.float32); bg[:] = np.array([0.12,0.30,0.55],np.float32)
parts = [(0.30,0.55,3.0,0),(0.55,0.45,2.2,1),(0.72,0.62,1.6,2),(0.42,0.75,1.2,3),(0.62,0.28,4.0,0)]
for (fx,fy,sz,si) in parts:
    cx, cy = fx*W2, fy*H2; half = sz*26.0
    m = (np.abs(xs-cx) <= half) & (np.abs(ys-cy) <= half)
    uvx = np.clip((xs-cx+half)/(2*half), 0, 0.9999); uvy = np.clip((ys-cy+half)/(2*half), 0, 0.9999)
    sx = np.floor(uvx*8).astype(int); sy = np.floor(uvy*8).astype(int)
    sp = splash[si]
    rgb = sp[sy, sx, :3]; al = sp[sy, sx, 3]
    al = np.where(al < 0.30, 0.0, al)
    a3 = (al*m)[...,None]
    bg = rgb*a3 + bg*(1-a3)
save(np.clip(bg,0,1), "particles_closeup.png")
print("particle sheet saved")