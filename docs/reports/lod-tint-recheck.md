# 报告：Item 384 R3 前置 — PR #226 远景草色复核

复核对象：PR #226「远景草地颜色对齐真实草方块 + 群系染色」（merge commit `3fc7ae35`），
场景 `worldbox/far-tint`（`ci/visual/scenario/worldbox/far-tint.sh` → `tools/far_tint_scene.py`），
判据 `ci/visual/scenario/worldbox/far-tint-gate.py`。本次修复分支 `item384-lod-tint-check`。

## 结论（一句）

PR #226 的方向对，但**群系染色从来没生效过**（`/fillbiome` 体积超原版上限、失败静默），
叠加**近景取样框被选点网格 UI 压暗**，两条根因都已修，云端 far-tint 门禁 `verdict=PASS`。
郁酱吐槽的「草方块像核辐射」主要来自近景读数被 UI 盖住 + 远景草色本身偏哑橄榄绿（非荧绿）；
对齐后近/远 dE2000=6.40（判据 ≤15），两群系 dE2000=17.95（判据 ≥15），都在绿区。

## 读数（云端 run 50163266957，绿）

| 项 | 读数 | 判据 | 结果 |
|---|---|---|---|
| 探针 A_final（plains 区） | grassTint `#91BD59`，expectedGrass `(84,109,51)`，palette 3 | 存在 tint | PASS |
| 探针 B_final（swamp 区） | grassTint `#4C763C`，expectedGrass `(44,68,35)`，palette 3 | 存在 tint | PASS |
| 群系 tint 不同 | A=`#91BD59` B=`#4C763C` | A≠B | PASS |
| near_grass（框 [357,195,397,235]，1600px） | RGB `[76.57, 99.17, 38.83]`，non_black 0.9847，mean_lum 68.92 | 非黑/亮度合格 | PASS |
| far_plains（框 [422,235,432,245]，100px） | RGB `[90.8, 116.8, 46.0]`，mean_lum 93.8 | 非黑/亮度合格 | PASS |
| far_swamp（同框，100px） | RGB `[43.0, 66.67, 26.98]`，mean_lum 91.56 | 非黑/亮度合格 | PASS |
| 远/近草色对齐 | 通道差 `[14.23, 17.63, 7.17]`，max 17.63，**dE2000=6.40** | ≤12 或 dE≤15 | PASS |
| 两群系远景可区分 | 通道差 `[47.8, 50.13, 19.02]`，max 50.13，mean 38.98，**dE2000=17.95** | ≥20 或 dE≥15 | PASS |
| verdict | **PASS** | — | — |

对照（改前 run 50157289639，`verdict=FAIL fails=3`）：群系项 A=B=`#91BD59` FAIL、对齐 dE2000=26.85 FAIL、两群系 FAIL；
near_grass `[18.7, 36.87, 1.34]`（mean_lum 42.56、non_black 0.8567）——不是草色，是 UI 压暗后的读数。
更早的 item372 历史 run 对齐项曾 PASS，是当时场景用 desert + 半径小、near 框没被网格盖住，属侥幸。

截图（artifact `visual-worldbox-744/worldbox/far-tint/shots/`）：`far-tint-near.png`、`far-tint-far-plains.png`、`far-tint-far-swamp.png`。
far-plains 帧：左半海面、右半暗绿地形带，读数 `(90.8, 116.8, 46.0)` 偏哑橄榄绿，不是荧绿/发白。

## 根因（两条，都不在渲染代码里）

1. **`/fillbiome` 超原版上限、失败静默。** 原场景填 `y 32..127` → 33×33×96 = 104544 格，
   超 1.21 `FillBiomeCommand` 的 32768 格单次上限，命令直接不生效；而 `mc.runCommand` 只在 `sendSuccess` 时回 `ok`，
   「失败」在回包里是 `ok=false`、日志里只有一条命令记录、没有任何报错，所以群系一直停在 plains。
   修法（`tools/far_tint_scene.py`）：只填取样那一层 `BIOME_Y0..Y1 = 64..79`（17424 格，取样 y=70 在内），
   发命令前加体积硬断言（>32768 直接 `SystemExit`，防以后改半径再静默坏），用 `/execute if biome` 回读命中，
   未命中先 `forceload add` 重试一次。回包实证：`fillbiome 104 64 8 136 79 40 minecraft:swamp` count=324、
   `execute if biome 120 70 24 minecraft:swamp` 命中、`群系落位=True`。
2. **近景取样框被选点网格盖住。** 沙盘默认 `phase=paused + mode=manual`，`PlacementOverlay.render` 有
   `if (!SetupClientState.selecting()) return;` 守卫，选点模式会把地表压暗并在底部挂「可建立部落」提示条；
   `worldbox ui hud off` / `panel off` 压不掉这层（它在客户端覆盖层里，不在 HUD 文档里）。
   修法：进场后 `worldbox setup go`（`SetupService.go` 只置 `phase=RUNNING`、不动 sim speed，`selecting()` 变 false，网格与提示条都撤掉），
   随即 `worldbox sim speed 0`（`go` 会把速度恢复成 1，再冻一次；`sim speed` 不碰 phase，不会退回选点模式）。
   修后 near_grass 从 `[18.7, 36.87, 1.34]` 回到 `[76.57, 99.17, 38.83]`（≈ 草纹理均值 (147,147,147) × plains tint `#91BD59`=(145,189,89)/255）。

## 其它场景对照

- `city-plan`（run 50129358511）：远景草地偏哑中绿，与 far_plains 同族，无荧绿。
- 全帧均值（含海面/城市）参考：city-plan-tier1-overview `[91.87, 156.56, 61.34]`。
- three-cities 未单独取图：far_tint + city-plan 两族已足够回答「远景草色是否核辐射」这个问题。

## 验证

- 复跑命令：`gh workflow run visual.yml --ref item384-lod-tint-check -f scene=worldbox/far-tint -f prep_script=ci/visual/scenario/worldbox/prep-yumoai.sh -f gate_script=ci/visual/scenario/worldbox/far-tint-gate.sh -f seed=20261206`（参数三件套取自历史 run 日志回显，不是猜）。
- run **50163266957** `success`，约 3 分钟；`verdict=PASS`。
- 本机未跑 JVM（环境约束），场景脚本只做了 `python -m py_compile` 语法自检。
- 未做：本机人眼看真机画面（云端是 Xvfb + Mesa llvmpipe 软件渲染，不代表最终画面，按 CLAUDE.md 口径）。

## 遗留

- swamp 区 tint `#4C763C` 未按原版常量逐项核对（只保证 plains 与 swamp 两族可区分且都偏哑），
  若 Item 384 要求「逐群系对齐原版 tint」需另起单做。
- 远/近对齐只做了通道差 / dE2000 判据，没做逐像素 LUT 对比。
