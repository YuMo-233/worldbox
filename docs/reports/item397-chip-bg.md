# Item 397：顶栏「城市 / 军队」chip 丢底色

## 结论（大白话）

顶栏 6 枚 chip 里，第 4 枚（城市）和第 5 枚（军队）的底色不是被别的样式盖住了，是 **ApricityUI（AUI）的渐变背景绘制在个别运行里整块不画**：计算样式（background-color / background-image）都在、DOM 读数完全一致，但截图上这个元素的底色（连通色底）一起没了，后面的世界画面直接透过来。

- 两枚出问题的 chip 宽度都是 53px、样式完全相同，会落到 AUI 渐变背景离屏缓存的同一个键上；所以要么都正常、要么一起消失，而宽度不同的 chip（day/speed/countdown）不挂。
- 这不是 PR #245 的羊皮纸材质引入的：**master 原样也会偶发**（4 次云端跑 2 挂 2 过，失败态像素覆盖率稳定是 0.077 / 0.091，通过态 0.613 / 0.798）。同一份代码同样场景，跑一次好一次挂，属于 AUI 侧的非确定性绘制。
- 修法不碰 AUI 库，也不动 #245 的顶栏材质：把 `.wb-status .wb-chip` 的 `background-image` 置 `none`，chip 只用 `background-color` 纯色底（走基础圆角实色绘制路径），不再经过渐变背景那一层。视觉上 chip 上几乎看不见的纸纤维细纹没了，颜色/形状/文字/图标一致；顶栏本身的羊皮纸材质照旧由 `--wb-parchment-*` 管。

## 改动文件

- `src/main/resources/worldbox/pages/hud/hud.css`：文件末尾追加 `.wb-status .wb-chip { background-image: none; }`（含说明注释）。选择器 (0,2,0) 高于 `.wb-chip` 的 (0,1,0)，不依赖源码顺序；`background-color` / `border-color` / `box-shadow` 全部保持原样。
- `ci/visual/scenario/worldbox/prep-item397-chip-bg.sh`：视觉环境准备（guiScale:1、开 AUI 远程调试）。
- `ci/visual/scenario/worldbox/item397-chip-bg.sh`、`item397-chip-bg-gate.sh`：薄壳入口。
- `ci/visual/scenario/worldbox/item397-chip-bg/scenario.sh`：云端场景（建世界→建国→建城→等 HUD→读数→截图）。
- `ci/visual/scenario/worldbox/item397-chip-bg/readings.py`：用 AUI 远程调试读 `.wb-status` 与 6 枚 `.wb-chip` 的边框盒、计算样式、文字，并按 #cities / #armies 中心定位城市/军队 chip。
- `ci/visual/scenario/worldbox/item397-chip-bg/gate.sh`：门禁。S 静态 2 条（纯色底规则存在、`background-image: none`）+ D 读数（6 枚 chip 框/底色/背景图 none、城市军队底色与 day chip 一致、顶栏尺寸单值等）+ P 像素（按边框盒内缩 3px 采样，与该 chip 计算底色 RGB 差 ≤12 的像素占比 ≥ 0.30，且城市/军队 ≥ day chip 的一半）+ E 图证据（chips.png ≥ 60000 字节）。合计 36 条判据。

## 与 PR #245（`item372-parchment`，已并入 master `10d9d0cb`）的关系

- 本 PR 基于含 #245 的最新 master（`10d9d0cb`），只追加 `.wb-chip` 纯色底一条规则和 6 个场景/门禁文件，与 #245 的 `:root` 令牌、`.wb-status` 七层材质零冲突，无需改动 #245 任何代码。
- 本 PR 在 #245 已合入的代码上验证通过（`era_class_seen=1`）：顶栏仍是 #245 的羊皮纸七层材质，chip 只是不再带渐变背景层，使用纯色底。
- #245 自身不修这个丢底问题：它的 7 层材质同样会偶发丢底（见下实验表），根因在 AUI 渐变背景绘制。

## 云端实验与读数（GitHub Actions，worldbox 仓库）

| 分支/代码 | run id | 结果 | chip4 / chip5 底色覆盖率 |
|---|---|---|---|
| PR #245 原样 | 50276077758 | FAIL | 0.077 / 0.091 |
| #245 + 旧规则 G1（单值 size/repeat） | 50276083831 / 50277896470 / 50281134576 / 50281142983 | 2 过 3 挂 | 过 0.613 / 0.798，挂 0.077 / 0.091 |
| #245 + 旧规则 G2（只留 fiber） | 50276090605 / 50277907213 | FAIL | 0.077 / 0.091 |
| master 原样（无任何改动） | 50280185846 / 50281109012 / 50281117097 / 50281125146 | 2 过 2 挂 | 过 0.613 / 0.798，挂 0.077 / 0.091 |
| master + 旧规则 G1 | 50277885146、连拍诊断 50279165081（7 个时刻全一致） | FAIL | 0.077 / 0.091 |
| 本 PR（chip 纯色底，旧 master 基线） | 50284109209 / 50284117986 / 50284126509 | 3/3 PASS | 0.613 / 0.798（36 PASS / 0 FAIL） |
| **本 PR（变基到含 #245 的 master 10d9d0cb）** | 50286810214 / 50286818888 / 50286829245 | **3/3 PASS** | 0.613 / 0.798（36 PASS / 0 FAIL，era_class_seen=1） |

- 结论：丢底与 #245 的 CSS、与我们的旧规则都无关；同一份代码多次运行在「画了 / 没画」两种稳定态间跳。早期单次跑得出「master 不复现、#245 才复现」的结论不成立。
- 修复后连续 3 次云端视觉门禁：`判据汇总：PASS 36 / FAIL 0 / SKIP 0`、`verdict=PASS`。
- 截图与产物路径：`docs/debug_shots/item397-chip-bg/<run id>/visual-worldbox-<N>/worldbox/item397-chip-bg/shots/chips.png`（Actions artifact `visual-worldbox-<N>`）；本地留存 `docs/debug_shots/item397-chip-bg/{broken,g1,g1r,g2r,pr1,m1,m3,time}` 等对照。

## 门禁编号说明

GATES.md 已移出 git（台账在协调器侧维护），本 PR 新增的场景/门禁/报告编号待协调器按台账补 `Item 397` 对应条目。

## 合并状态

按任务要求只开 PR，未自行合并。
