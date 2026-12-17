# Item 372：城墙随路网自适应 + 生活区/农田按城市规模规划

## 结论

- 新落城（tier1 人口 40 / tier4 人口 900）在云端能一次跑完：铺满判据 tier1 985/985、tier4 88752/88752，路网/围墙/房屋显示率都 ≥0.99。
- 视觉门禁 `city-plan-gate.py`（分支头 c7048ef9）**0 条失败**：两张俯瞰图都能从「建城前同机位底图」差分认出人工方块，tier4 面积是 tier1 的 6.14 倍、包围盒宽 2.97 倍，轮廓填满率 0.697（不是方框）。
- 场景把机位从「估算透视落城心」改成**正上方 pitch 90 落城心**（y=190 在云层 y=192 之下），俯角 90 让城心恒在帧中心，不再依赖地面高度估偏移。
- `Build & GameTest`（头 c7048ef9）build 已过；game-test 512/1024 两档在跑（run 50121837548）。

## 改动（相对 master）

```
ci/visual/scenario/worldbox/city-plan-gate.py      | 78 +
src/.../build/CityLayout.java                      | 460 +++++
src/.../build/CityMaterial.java                   | +14
src/.../build/CityPlots.java                      |  +2
src/.../gametest/CityBuildGameTest.java           |  +41
src/.../gametest/CityPlanGameTest.java            | +101
src/.../gametest/M5GameTest.java                  | +27
src/.../gametest/M6GameTest.java                  | +50
src/.../plan/CityPlan.java                        | +85
src/.../plan/CityPlanner.java                     | +291
tools/city_plan_scene.py                          | 393 +++++
```

## 验收读数（visual.yml run 50121947577，头 c7048ef9，seed 20261218）

```
[18:10:29] sim city found: 建城成功：#4 霜谷堡5 国1 @590,688 人口40 等级1 粮200 幸福50 科技0 兵4 墙0 策扩张
[18:11:05] sim city found: 建城成功：#5 绿野港6 国1 @320,958 人口900 等级4 粮4500 幸福50 科技0 兵90 墙3 策扩张
[18:11:53] PASS tier1 建城铺满：已铺 985/985
[18:11:53] PASS tier1 路网显示率 1.000 / 围墙 0.999 / 房屋 0.990 / 规划方块 985 ≥ 200
[18:11:53] PASS tier4 建城铺满：已铺 88752/88752
[18:11:53] PASS tier4 路网显示率 1.000 / 围墙 1.000 / 房屋 0.994 / 规划方块 88698 ≥ 500
shape tier1: {"built": 21233, "bbox": [327, 144, 200, 200], "fill": 0.5308, "corner_mean": 0.0195, "center_density": 0.9205}
shape tier4: {"built": 130420, "bbox": [148, 80, 594, 315], "fill": 0.697, "corner_mean": 0.2465, "center_density": 0.998}
[18:11:53] PASS 两城俯瞰都能认出人工方块像素（tier1=21233 tier4=130420）
[18:11:53] PASS tier4 城像素面积 130420 ≥ 2.0×tier1 的 21233
[18:11:53] PASS tier4 城包围盒宽 594 px ≥ 2.0×tier1 的 200 px
[18:11:53] PASS tier4 城轮廓填满率 0.697 ≤ 0.80（方框应接近 1）
[18:11:53] PASS tier4 城中心占用 0.998 ≥ 0.50
[18:11:53] PASS tier4 城四角占用 0.246 ≤ 0.6×中心 0.998（非方框）
[18:11:53] city-plan 判据：0 条失败
```

四张图的完整读数（bytes / 非黑比例 / 平均亮度 / 色彩桶 / 相机 / 重拍次数）在 readings.json 里，四张都一次过（attempts=1）。

## 场景与判据

- 场景：`ci/visual/scenario/worldbox/city-plan.sh` → `tools/city_plan_scene.py`：新建世界 → 沙盘 → setup three → 在锚城 100+ 格外找空位 → 落 tier1 与 tier4 两城 → 等 build-growth 判据显示铺满 → 读 `build info` 拿首栋房地面 y 当基准 → 俯瞰一张 + 主街近景一张 → 收尾 `build status`。
- 机位：`overview = 城心正上方 (x, 190, z, yaw 0, pitch 90)`（y=190 在云层 y=192 之下，云不挡画面）；`street = 主街中段 (x+0.5, base_y+5, z+30, yaw 180, pitch 6)`。统计带 `24..height-85`（俯视无地平线，只裁底部聊天字）。
- 判据：`ci/visual/scenario/worldbox/city-plan-gate.py` 逐条校验：字节下限（只当空帧兜底 30000）、非黑比例、平均亮度、色彩桶 ≥24；两城俯瞰都能差分出人工方块（与建城前同机位底图逐像素差，阈值 36）；tier4/tier1 面积比与包围盒宽比 ≥2；tier4 轮廓填满率 ≤0.80、中心占用 ≥0.50、四角占用 ≤0.6×中心（非方框）。
- 形状统计的连通域过滤：逐像素差分后只保留面积 ≥200 px 的连通片，草色渐变/树影之类的散点不再把 bbox 撑爆（实测 tier1 主片 20801 px、tier4 主片 128196 px，次大碎块 ≤224 px）。
- 复跑命令：`gh workflow run visual.yml --ref item372-wall-plan -f scene=worldbox/city-plan -f seed=20261218 -f gate_script=ci/visual/scenario/worldbox/city-plan-gate.sh`。

## 已知取舍

- 俯瞰图的包围盒底边会被统计带（裁掉底部 85 行聊天字）切掉一点，读数里的 bbox 高是带高不是城高；宽高比、面积比、填满率、中心/四角占用都基于带内像素，判据不受影响。
- 字节下限只当「空帧/纯色帧」兜底：软件渲染把大片同色压得极狠，俯瞰图本身色块少，3 万字节正常；真判据是非黑比例、亮度、色彩桶与像素面积对照。
- 农田外推（tier1 只有 1 块田、tier4 有 6 块）由 `CityPlanner` 按 tier 规划，场景里两个 pop 值用环境变量兜底（40 / 900）。