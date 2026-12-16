#!/usr/bin/env python3
"""item297 判据自测夹具：合成读数 + 图，验证判据的红绿翻转。

不占 MC 槽位、不进构建，纯 PIL 合成。跑法与期望见 docs/reports/item297-scale-pixel-consistency.md。

五套夹具各管一条判据的行为：

  red        改前形态：没有 [pixel-far] 读数、盘内海 Bayer 抖动、一个点都没画。期望 FAIL。
  green      改后形态：点画进画面区、海平滑、两拍之间有背景动画。期望 PASS。
  fakegreen  旧假绿形态：只有顶部 HUD 在变、画面区差分为 0。期望 FAIL（②-4）。
  frozen_ok  改后形态但两拍**逐字节相同**（模拟/时间/天气冻住时正确的渲染就该这样）。
             期望 PASS —— 专门守住「不许拿字节相同当冻结凭据」这条。
  bgonly     只有**背景动画**在变、点没落屏（落屏亮白不足）。
             期望 FAIL（②-4）—— 守住「画面区在动不等于点落了屏」这条。
"""
import argparse, os, random
from PIL import Image

W, H = 640, 360
YB = int(0.798 * H)   # 边界自画面顶部量起（自底是 0.202H）
SKY = (135, 206, 235)
SEA = (60, 100, 180)
SEA_HI = (63, 101, 182)   # Bayer 交替：单通道 ±2，三通道绝对差和 ≈12（实测真实 bayer 就是这个量级）
SEA_LO = (61, 99, 180)
LAND = (90, 140, 70)
DOT = (250, 250, 245)
HUD = (20, 24, 32)

SCALE_A_OLD = "[worldbox] [scale] band=NEAR 城=#1 tier=4 房宽=15格 比=8.33 口径=房宽格/人高格（近段透视，像素随距离变）"
SCALE_A_NEW = "[worldbox] [scale] band=NEAR 城=#1 tier=4 房宽=9格 比=5.00 口径=房宽格/人高格（近段透视，像素随距离变）"
SCALE_B_OLD = "[worldbox] [scale] band=MID 城=#1 tier=4 房宽=15格 一格像素=1.12 房宽像素=16.8 人高像素=2.02 比=8.33 口径=房宽格/人高格"
SCALE_B_NEW = "[worldbox] [scale] band=MID 城=#1 tier=4 房宽=9格 一格像素=1.12 房宽像素=10.1 人高像素=2.02 比=5.00 口径=房宽格/人高格"
BAND_B = "像素档位 中远段(MID) vhh=321.3 画布=1024x1024 一格投影=1.120px 平滑采样=关 精灵=画 世界锁死=是"
BAND_C = "像素档位 最远段(FAR) vhh=503.8 画布=1024x1024 一格投影=0.714px 平滑采样=开 精灵=不画 世界锁死=是"
PIXELFAR_OLD = "<MISSING>"
# 真实日志行；末尾 帧= 是客户端 FAR 像素层的累计帧数（跨两拍单调增 = 一直在出帧），
# 落屏亮白= 是精灵层合成后读主画面的亮白像素（点真画到屏幕上的结构证据）。
PIXELFAR_NEW = ("[worldbox] [pixel-far] band=FAR 通道=像素缓冲 居民点=380 城点=3 "
                "画布=1024x1024 一格像素=0.71 点边长=3格 落屏亮白=%d 帧=%d")
# 点确实落屏（亮白像素达标，用于 green / frozen_ok）。
PIXELFAR_LANDED = 620
# 读数在，但落屏亮白不足（点没落到屏幕，用于 ②-4 判红）。
PIXELFAR_NOLAND = 4
# 背景动画的像素网格：全在画面区内（y < 边界行），不受 UI 边距影响。
ANIM_YS = list(range(YB + 6, YB + 30, 7))
ANIM_XS = list(range(3, W - 3, 11))


def base_image(inner_dither):
    img = Image.new("RGB", (W, H))
    px = img.load()
    for y in range(H):
        for x in range(W):
            if y < 10:
                px[x, y] = SKY
            elif y < YB:
                if inner_dither and (x + y) % 2 == 0:
                    px[x, y] = SEA_HI
                else:
                    px[x, y] = SEA_LO if inner_dither else SEA
            else:
                px[x, y] = SEA
    return img


def with_dots(img):
    rnd = random.Random(297)
    px = img.load()
    for _ in range(300):
        x = rnd.randrange(W - 2)
        y = rnd.randrange(120, 349)
        for dx in range(2):
            for dy in range(2):
                px[x + dx, y + dy] = DOT
    return img


def with_hud_change(img):
    """只动顶部 HUD：这正是旧判据被凑绿的形态（画面区一个像素都不变）。"""
    out = img.copy()
    px = out.load()
    for y in range(12, 24):
        for x in range(437, 449):
            px[x, y] = HUD if (x + y) % 2 == 0 else (210, 210, 200)
    return out


def with_anim(img, delta):
    """背景动画：在固定网格上把亮度抬 delta。两拍用不同 delta，动的是同一批像素。

    delta 必须大于判据的 DIFF_CH 阈值，否则「背景差分」恒为 0，扣背景那条就成了空测。"""
    out = img.copy()
    px = out.load()
    for y in ANIM_YS:
        for x in ANIM_XS:
            r, g, b = px[x, y]
            px[x, y] = (min(255, r + delta), min(255, g + delta), min(255, b + delta))
    return out


def write_set(out_root, name, scale_a, scale_b, pixelfar, dither, dots,
              hud_change=False, anim=None, bright=None):
    """anim=None 表示两拍完全相同；否则 anim=(on 的 delta, on2 的 delta)。

    bright=None 表示读数里不带落屏亮白（视为没打这行），否则填进读数。"""
    d = os.path.join(out_root, name)
    os.makedirs(d, exist_ok=True)
    base = base_image(dither)
    base.save(os.path.join(d, "far-off.png"))
    on = with_dots(base.copy()) if dots else base.copy()
    if hud_change:
        on = with_hud_change(on)
    if anim:
        on = with_anim(on, anim[0])
    on.save(os.path.join(d, "far-on.png"))
    on2 = with_dots(base.copy()) if dots else base.copy()
    if anim:
        on2 = with_anim(on2, anim[1])
    on2.save(os.path.join(d, "far-on2.png"))
    plain = Image.new("RGB", (W, H), LAND)
    plain.save(os.path.join(d, "near.png"))
    plain.save(os.path.join(d, "mid.png"))
    rows = [
        ("SCALE-A", scale_a),
        ("SCALE-B", scale_b),
        ("BAND-B", BAND_B),
        ("BAND-C", BAND_C),
        ("PIXELFAR-C", pixelfar % (bright or 132, 132) if "%d" in pixelfar else pixelfar),
        ("PIXELFAR-OFF", pixelfar % (bright or 120, 120) if "%d" in pixelfar else pixelfar),
        ("PIXELFAR-C2", pixelfar % (bright or 145, 145) if "%d" in pixelfar else pixelfar),
        ("ROSTER", "名册 373"),
        ("CAMERA-A", "位置 x=512.0, y=110.0, z=812.0"),
        ("CAMERA-B", "位置 x=480.0, y=470.0, z=768.0"),
        # 真实日志是服务端 /data get entity 的输出，数值带 double 后缀 d。
        ("CAMERA-C", "Dev has the following entity data: [512.5d, 700.0d, 300.5d]"),
        # Rotation 也是同一形态、**不带 Rotation: 前缀**，yaw 在前、pitch 在后。
        ("ROT-C", "Dev has the following entity data: [0.0f, 90.0f]"),
    ]
    with open(os.path.join(d, "struct.txt"), "w", encoding="utf-8") as fh:
        for k, v in rows:
            fh.write(k + "\t" + v + "\n")
    # 采样成功的一次命中（判据靠它确认这帧不是黑带重拍失败的那张）。
    with open(os.path.join(d, "resample.tsv"), "w", encoding="utf-8") as fh:
        for shot in ("near.png", "mid.png", "far-off.png", "far-on.png", "far-on2.png"):
            fh.write("%s\t1\t0.998\n" % shot)
    print("夹具 %s 已生成：%s" % (name, d))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=os.path.join("build", "item297-fixtures"))
    args = ap.parse_args()
    # 改前：没有 [pixel-far] 读数、盘内 Bayer 抖动、一个点都没画。
    write_set(args.out, "red", SCALE_A_OLD, SCALE_B_OLD, PIXELFAR_OLD, True, False)
    # 改后：点落屏（落屏亮白达标）、海平滑、两拍之间背景动画（同一批像素、不同亮度）。
    write_set(args.out, "green", SCALE_A_NEW, SCALE_B_NEW, PIXELFAR_NEW, False, True,
              anim=(14, 30), bright=PIXELFAR_LANDED)
    # 旧假绿：只有顶部 HUD 变、画面区一个像素都没变。比例读数用改后值，
    # 让这条夹具**只**在 ②-4 上红 —— 否则分不清是比例红了还是落屏判据抓到假绿。
    write_set(args.out, "fakegreen", SCALE_A_NEW, SCALE_B_NEW, PIXELFAR_NEW, False, False,
              hud_change=True, bright=PIXELFAR_NOLAND)
    # 改后但两拍逐字节相同：判据必须仍然 PASS（不许拿字节相同当冻结凭据）。
    write_set(args.out, "frozen_ok", SCALE_A_NEW, SCALE_B_NEW, PIXELFAR_NEW, False, True,
              bright=PIXELFAR_LANDED)
    # 只有背景动画在变、点没落屏（落屏亮白不足）：判据必须在 ②-4 上判红，
    # 不能拿画面区在动（背景）当「点画出来了」。
    write_set(args.out, "bgonly", SCALE_A_NEW, SCALE_B_NEW, PIXELFAR_NEW, False, False,
              anim=(14, 30), bright=PIXELFAR_NOLAND)


if __name__ == "__main__":
    main()
