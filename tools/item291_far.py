#!/usr/bin/env python3
"""Item 291 云端判据：远景基色必须来自方块贴图平均色 + 原版 tint，不能还是手写色表。

读数来自客户端日志里的 [far-color] 行：
  [far-color] <block> avg=(r,g,b) tint=<#RRGGBB|none> -> (r,g,b)
其中 avg 是贴图不透明像素的 alpha 加权平均，-> 是乘完 tint 后装进远景调色板的最终色。

判据（阈值写死在这里，绝不按结果放宽）：
  一、原件读数：7 类（草/叶/沙/石/粘土/雪块/水）的 [far-color] 行都在。
  二、染色方块：草、叶、水的最终色 == 原版参考色（草 #7CBD6B、叶 #48B518、水 #3F76E4），每通道容差 8。
  三、无染色方块：沙/石/粘土/雪块的最终色 == 贴图平均色（差 ≤ 2，即没被 tint 改色）。
  四、贴图平均色：草顶 ≈(147,147,147)、叶 ≈(144,144,144)、水 ≈(177,177,177)，每通道容差 6。
  五、新链路生效：草最终色必须 ≠ 旧手写色表 VoxelBaseColors.GRASS=(48,153,109)（欧氏距离 > 20）。
  六、没退回默认色表：日志里出现 [far-color] 的「退回默认色表」警告即判 FAIL——
      那种情况下 rows 里留着的是上一次成功的旧读数，不能拿它冒充贴图平均色。
"""
import re
import sys

# 原版参考色（1.21.1）：
#   草 = GrassColor.getDefaultColor() = get(0.5, 1.0) = (124, 189, 107)
#   叶 = FoliageColor.getDefaultColor() = (72, 181, 24)
#   水 = OverworldBiomes.NORMAL_WATER_COLOR = 0x3F76E4 = (63, 118, 228)
VANILLA_FINAL = {
    # Item 372：带群系 tint 的方块按原版实际渲染口径 round(avg × tint / 255)（不再按亮度归一）。
    "minecraft:grass_block": (71, 109, 62),
    "minecraft:oak_leaves": (41, 102, 14),
    "WATER": (63, 118, 228),
}
TINTED = set(VANILLA_FINAL.keys())
UNTINTED = ["minecraft:sand", "minecraft:stone", "minecraft:clay", "minecraft:snow_block"]
VANILLA_AVG = {
    "minecraft:grass_block": (147, 147, 147),
    "minecraft:oak_leaves": (144, 144, 144),
    "WATER": (177, 177, 177),
}
OLD_GRASS = (48, 153, 109)
TOL_FINAL = 8
TOL_UNTINTED = 2
TOL_AVG = 6

LINE = re.compile(
    r"\[far-color\]\s+(\S+)\s+avg=\((\d+),(\d+),(\d+)\)\s+tint=(\S+)\s+->\s+\((\d+),(\d+),(\d+)\)"
)


def load(path):
    rows = {}
    fell_back = False
    with open(path, "r", encoding="utf-8", errors="replace") as f:
        for line in f:
            if "[far-color]" in line and "退回默认色表" in line:
                fell_back = True
            m = LINE.search(line)
            if not m:
                continue
            name = m.group(1)
            avg = tuple(int(m.group(i)) for i in (2, 3, 4))
            final = tuple(int(m.group(i)) for i in (6, 7, 8))
            rows[name] = {"avg": avg, "tint": m.group(5), "final": final}
    return rows, fell_back


def dist(a, b):
    return sum((x - y) ** 2 for x, y in zip(a, b)) ** 0.5


def near(a, b, tol):
    return all(abs(x - y) <= tol for x, y in zip(a, b))


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else "far-color.txt"
    rows, fell_back = load(path)
    problems = []
    if fell_back:
        problems.append("日志出现 [far-color] 退回默认色表：贴图平均色链路失败，上面的读数可能是上一次成功的旧值")
    for name in list(VANILLA_FINAL.keys()) + UNTINTED:
        r = rows.get(name)
        if r is None:
            problems.append(f"缺 {name} 的 [far-color] 行")
            continue
        avg, final = r["avg"], r["final"]
        if name in TINTED:
            ref = VANILLA_FINAL[name]
            ok = near(final, ref, TOL_FINAL)
            print(f"{name}: avg={avg} tint={r['tint']} final={final} 参考={ref} 差={dist(final, ref):.1f} verdict={'PASS' if ok else 'FAIL'}")
            if not ok:
                problems.append(f"{name} 最终色 {final} 偏离原版参考 {ref}（容差 {TOL_FINAL}）")
            if name in VANILLA_AVG:
                ref_avg = VANILLA_AVG[name]
                ok_avg = near(avg, ref_avg, TOL_AVG)
                print(f"  {name}: 贴图平均色 {avg} 参考={ref_avg} 差={dist(avg, ref_avg):.1f} verdict={'PASS' if ok_avg else 'FAIL'}")
                if not ok_avg:
                    problems.append(f"{name} 贴图平均色 {avg} 偏离原版参考 {ref_avg}（容差 {TOL_AVG}）")
        else:
            ok = near(final, avg, TOL_UNTINTED)
            print(f"{name}: avg={avg} tint={r['tint']} final={final} == avg 判据 容差={TOL_UNTINTED} verdict={'PASS' if ok else 'FAIL'}")
            if not ok:
                problems.append(f"{name} 无染色方块最终色 {final} 应等于贴图平均色 {avg}（容差 {TOL_UNTINTED}）")
    grass = rows.get("minecraft:grass_block")
    if grass is not None:
        d = dist(grass["final"], OLD_GRASS)
        ok = d > 20.0
        print(f"新链路生效: 草最终色 {grass['final']} vs 旧色表 {OLD_GRASS} 距离={d:.1f} verdict={'PASS' if ok else 'FAIL'}")
        if not ok:
            problems.append(f"草最终色 {grass['final']} 仍接近旧手写色表 {OLD_GRASS}，新链路没生效")
    if problems:
        print("verdict=FAIL")
        for p in problems:
            print("  红: " + p)
        return 1
    print("verdict=PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
