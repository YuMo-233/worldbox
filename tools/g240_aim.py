#!/usr/bin/env python3
"""G240 取证辅助：把相机放到给定坐标并瞄准给定世界点（算 yaw/pitch 再 /tp）。

名牌在屏幕上的位置由相机与城的相对几何决定，手写 yaw/pitch 很容易把牌甩到画面外
（实测过：yaw/pitch 差 20 度，牌子就跑到 y<-256，一张图里一块牌都没有）。这里按
MC 的约定算：yaw = atan2(-dx, dz)，pitch = -asin(dy / |d|)（角度制）。

用法：
    python tools/g240_aim.py 560 120 560 540 86 730      # 相机 x y z，目标 x y z
    python tools/g240_aim.py ... --serial Dev            # 默认 Dev
"""

import argparse
import math
import subprocess
import sys

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

MCADB = "D:/app/mc-ai-scaffold/bin/mcadb.cmd"


def angles(cx, cy, cz, tx, ty, tz):
    dx, dy, dz = tx - cx, ty - cy, tz - cz
    yaw = math.degrees(math.atan2(-dx, dz))
    pitch = -math.degrees(math.asin(dy / max(1.0e-6, math.sqrt(dx * dx + dy * dy + dz * dz))))
    return yaw, pitch


def main(argv):
    parser = argparse.ArgumentParser(description="把相机放到指定位置并瞄准目标点")
    parser.add_argument("cx", type=float)
    parser.add_argument("cy", type=float)
    parser.add_argument("cz", type=float)
    parser.add_argument("tx", type=float)
    parser.add_argument("ty", type=float)
    parser.add_argument("tz", type=float)
    parser.add_argument("--serial", default="Dev")
    args = parser.parse_args(argv)
    yaw, pitch = angles(args.cx, args.cy, args.cz, args.tx, args.ty, args.tz)
    command = "/tp @s %s %s %s %.2f %.2f" % (args.cx, args.cy, args.cz, yaw, pitch)
    payload = '{"command":"%s"}' % command
    result = subprocess.run([MCADB, "-s", args.serial, "call", "client.command", payload],
                            capture_output=True, text=True, encoding="utf-8", errors="replace")
    ok = '"ok":  true' in result.stdout or '"ok":true' in result.stdout
    print("tp %s -> yaw=%.2f pitch=%.2f %s" % (command, yaw, pitch, "ok" if ok else "FAILED"))
    if not ok:
        print(result.stdout[-400:])
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
