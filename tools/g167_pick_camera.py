"""给 G167 挑机位：算每块名牌在屏幕上的位置，挑「城+军两块分得开、别的不挡」的机位。

牌面屏幕尺寸与距离无关（NameplateLayout: 距离 32 格处 1 牌面像素 = 1.25 屏幕像素，
之后按 distance/32 放大，超过 256 格封顶），所以屏幕大小只跟 plate 宽度有关：
城 148×1.25=185，军 162×1.25=202.5；超过 256 格按 256/d 缩。
"""
import math

W, H = 854.0, 480.0
FOV_Y = 70.0
TAN_HALF = math.tan(math.radians(FOV_Y / 2))
ASPECT = W / H
K_HORIZ = 301.0
CITY = (148 * 1.25, 40 * 1.25)
ARMY = (162 * 1.25, 44 * 1.25)

def plate_px(kind, d):
    w, h = CITY if kind == 'city' else ARMY
    k = 1.0 if d <= 256 else 256.0 / d
    return w * k, h * k

def project(cam, target, yaw_deg, pitch_deg):
    # MC: yaw 0=+z(南), 90=-x(西); 视线 forward = (-sin yaw cos pitch, -sin pitch, cos yaw cos pitch)
    yaw = math.radians(yaw_deg); pitch = math.radians(pitch_deg)
    fwd = (-math.sin(yaw) * math.cos(pitch), -math.sin(pitch), math.cos(yaw) * math.cos(pitch))
    right = (-math.cos(yaw), 0.0, -math.sin(yaw))
    # 世界 up 投影：up = right × fwd? 用标准：up = fwd 与 right 的叉积 (right-handed)
    up = (right[1]*fwd[2]-right[2]*fwd[1], right[2]*fwd[0]-right[0]*fwd[2], right[0]*fwd[1]-right[1]*fwd[0])
    d = (target[0]-cam[0], target[1]-cam[1], target[2]-cam[2])
    zc = d[0]*fwd[0]+d[1]*fwd[1]+d[2]*fwd[2]
    if zc <= 0.5: return None
    xc = d[0]*right[0]+d[1]*right[1]+d[2]*right[2]
    yc = d[0]*up[0]+d[1]*up[1]+d[2]*up[2]
    sx = W/2 + (xc/zc)*K_HORIZ   # K 按实测标定：427/(tan35*aspect)=343 偏大，实测 301（截图与渲染像素非等比）
    sy = H/2 - (yc/zc)/TAN_HALF*(H/2)
    return sx, sy, zc

def yaw_to(cam, tgt):
    return math.degrees(math.atan2(-(tgt[0]-cam[0]), tgt[2]-cam[2]))

# 世界清单（当天第 60 天：18 城 + 军1，军按每天 x/z 各 4 格从 480,768 走向 1001,25 推得）
CITIES = [(1,480,85,769),(2,1001,83,25),(3,25,79,25),(4,125,76,25),(5,1001,79,125),(6,581,83,769),
          (7,66,75,125),(8,901,82,25),(9,481,87,869),(10,681,82,769),(11,225,80,25),(12,895,80,129),
          (13,381,82,769),(14,1001,79,224),(15,581,84,869),(16,581,84,668),(17,165,80,124),(18,109,79,231)]
ARMY = (1, 720, 82, 528)

def evaluate(cam, yaw, pitch, margin=115.0, sep_min=260.0, others_min=240.0):
    army = project(cam, (720, 82, 528), yaw, pitch)
    if not army: return None
    best = None
    for cid, x, y, z in CITIES:
        c = project(cam, (x, y, z), yaw, pitch)
        if not c: continue
        pts = [(army[0], army[1], 'army'), (c[0], c[1], f'city{cid}')]
        if any(not (margin <= px <= W-margin and margin <= py <= H-margin) for px, py, _ in pts):
            continue
        sep = math.hypot(army[0]-c[0], army[1]-c[1])
        if sep < sep_min: continue
        worst = 1e9
        for oid, ox, oy, oz in CITIES:
            if oid == cid: continue
            o = project(cam, (ox, oy, oz), yaw, pitch)
            if not o: continue
            ox_, oy_ = o[0], o[1]
            if not (0 <= ox_ <= W and 0 <= oy_ <= H): continue   # 屏外不算
            for px, py, _ in pts:
                worst = min(worst, math.hypot(px-ox_, py-oy_))
        if worst < others_min: continue
        score = (worst, sep)
        if best is None or score > best[0]:
            best = (score, cid, army, c, worst, sep)
    return best

def search():
    out = []
    for r in range(25, 320, 5):
        for adeg in range(0, 360, 3):
            cam = (720 + r*math.cos(math.radians(adeg)), 100.0, 528 + r*math.sin(math.radians(adeg)))
            # 先瞄准军队与最近城的中点，再从军队方向微调 yaw
            for tgt in [ARMY]:
                yaw = yaw_to(cam, (tgt[1], tgt[2], tgt[3]))
                for dyaw in range(-45, 46, 5):
                    y = yaw + dyaw
                    for pitch in (5, 10, 15, 20, 25, 30):
                        b = evaluate(cam, y, pitch)
                        if b: out.append((b[0][0], b[0][1], round(cam[0],1), round(cam[2],1), round(y,1), pitch, b[1]))
    out.sort(reverse=True)
    return out[:10]

if __name__ == '__main__':
    for row in search():
        print(row)
