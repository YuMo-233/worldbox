# 军队名牌改胶囊形（城市牌保持矩形）

日期：2026-12-06　分支：`YuMo-233/kokanee`（基址 a591743）

## 一、目标

世界空间「军队名牌」原来是直角矩形牌面，和「城市名牌」长得一模一样，肉眼只能靠颜色和文字区分。本次把军队牌改成左右两端半圆的胶囊（圆角椭圆），城市牌继续走矩形。

硬要求：透视 / 正交两种投影下形状都必须对；字号、头像、图标、第二行兵力与同盟格、选中金圈、重叠避让一个都不许回退。

## 二、链路说明（改之前的事实）

名牌完全不走 UI 层，是纯世界空间 billboard，代码只有两个文件：

1. `src/main/java/com/yumo233/worldbox/client/ui/NameplateLayout.java` —— 纯数学，不 import `net.minecraft`。负责：按俯仰角在「透视 / 正交」之间切换（进入 78°、退出 68°，回滞 10°）、算每块牌的世界尺寸（`worldPerPixel`）、收集候选、投屏算 bbox、重叠避让、正交投影。
2. `src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java` —— 渲染。每帧拿相机矩阵乘一个朝向相机的基矩阵（`basisMatrix(right, down, normal, scale)`），然后用 `POSITION_COLOR` 顶点直接画四边形：牌身是几个纯色 QUADS 叠出来的（`drawBackdrop`：底色 = 政体色压到 75% 不透明 → 下三分之一 `0x3A000000` → 再往下 `0x66000000` → 顶部 2px 王国色亮条 → 1px 白色描边，或选中时 2.2px 金色 + 内圈 0.8px 白色），头像 / 图标用 `POSITION_COLOR_TEX_LIGHTMAP`，文字用 `Font.drawInBatch`。

关键事实：`src/main/resources/worldbox/pages/hud/hud.css` 与 AUI 页面里**没有任何名牌样式**，也没有九宫格贴图。所以「圆角」不能靠 `border-radius`，只能在几何层自己画。

## 三、改了什么

### 1. 形状常量与几何公式（`NameplateLayout.java`）

- `NameplateLayout.java:54-55` 新增 `ARMY_PLATE_WIDTH_PIXELS = 162`、`ARMY_PLATE_HEIGHT_PIXELS = 44`。
- `NameplateLayout.java:58-65` 新增 `public enum PlateShape`：`RECTANGLE(148, 40)`、`CAPSULE(162, 44)`，提供 `width() / height() / halfWidth() / halfHeight() / cornerRadius()`（胶囊返回 `height / 2 = 22`，矩形返回 0）。
- `NameplateLayout.java:104-118` `halfWidthAt(double y)` 与 `contains(double x, double y)`：胶囊在高度 `y` 处的半宽 = `(halfWidth - radius) + sqrt(radius² - y²)`，`|y| > radius` 返回 0；矩形恒定半宽。
- `NameplateLayout.java:141` `public static double capsuleHalfWidth(double halfWidth, double radius, double y)`：渲染器切片与 `PlateShape` 共用同一份公式，避免两边各写一遍算出不同的圆。

### 2. 牌身绘制（`NameplateRenderer.java`）

- `NameplateRenderer.java:81-86` 新增 `ARMY_PLATE_W / ARMY_PLATE_H`、`CAPSULE_SLICE = 0.5F`（沿 y 的切片厚度，单位 = 牌面像素）、`CAPSULE_ARC_STEPS = 16`（每侧圆弧分段）。
- `NameplateRenderer.java:470-490` `drawBackdrop` 拆成按形状二选一：`capsuleBackdrop` 或 `rectangleBackdrop`。头像那片黑色底框两套共用，仍按原来的 148×40 版面坐标摆。
- `NameplateRenderer.java:507` `rectangleBackdrop`：原 `drawBackdrop` 逐行原样搬过来，城市牌的像素输出与改之前完全一致。
- `NameplateRenderer.java:533` `capsuleBackdrop`：`capsuleBand` 铺底色 → 两档渐变按**胶囊自身高度**三等分（`radius/3 ~ 2radius/3` 压 `0x3A000000`、`2radius/3 ~ radius` 压 `0x66000000`，跟矩形一样保证底部被压暗）→ 顶边 2px 王国色亮条 → 选中 `capsuleRing(0, 2.2, 0xFFFFD24A)` + `capsuleRing(2.8, 0.8, 0xCCFFFFFF)`，否则 `capsuleRing(0, 1.0, 0xE6FFFFFF)`。描边画在色块之上，只露内侧，宽度与矩形描边一致。
- `NameplateRenderer.java:554` `capsuleBand`：把 `[y0, y1]` 夹到 ±radius，按 `CAPSULE_SLICE = 0.5` 切成梯形横条，每条的左右边界直接用 `capsuleHalfWidth(...)` 求，所以轮螺旋和半圆完全贴合，不依赖近似多边形。
- `capsuleRing` / `arcRingQuad`：外轮廓半径 `radius - inset`、内轮廓 `radius - inset - width`，直边长恒为 `halfWidth - radius`，因此直边段与弧段是等宽的环；直边用两个四边形，弧边左右各 16 段，每段一个四边形。
- 新增顶点原语 `trapezoid(...)`、`quad4(...)`，其余（`quad` / `border` / 图标 / 文字）全部复用旧代码，**没有新增渲染类型，也没有新增渲染 pass**。

### 3. 尺寸口径（同一文件）

`screenBox(...)` 里的半宽 / 半高改成 `plateWidth(plate) / 2`、`plateHeight(plate) / 2`（`NameplateRenderer.java:492-505`：军 `162×44`、城 `148×40`），`localOffsetY = offsetY * plateHeight / box.height()`，屏外判定的 margin 也按形状取。重叠避让算法本身（上下错开、步长 = 牌高 + 2、最多 3 步、选中不挪、挤不下整块不画）一行没改，只是拿到的矩形 bbox 换成了新尺寸。

### 4. 单测

`src/test/java/com/yumo233/worldbox/client/ui/NameplateLayoutTest.java` 新增 6 条：`cityPlateStaysRectangle`、`armyPlateIsCapsuleNotRoundedRectangle`、`capsuleHalfWidthIsSymmetricAndShrinksTowardEnds`、`capsuleKeepsExistingContentInside`、`capsuleBoundingBoxGrowsAtMostTenPercent`、`capsuleHalfWidthHelperMatchesShape`。其中 `armyPlateIsCapsuleNotRoundedRectangle` 明确区分「胶囊」和「小圆角矩形」：要求 `y = 0` 半宽 81、`y = ±22` 半宽 59、四角 (80,21) 落在形状外。

## 四、为什么军队牌大了一圈（148×40 → 162×44）

胶囊两端是半圆，在靠近上下边缘的行里可用宽度是往里收的：`halfWidthAt(y) = 59 + sqrt(484 - y²)`。而现有版面（头像 / 名字 / 兵力 / 同盟格）的坐标是照矩形 148×40 排的，最外侧的几个角是：

| 版面元素极值 | 坐标（牌面像素，原点中心、y 向下） | 该行需要的半宽 |
| --- | --- | --- |
| 头像黑框左上角 | (-71, -17) | 72.96 |
| 兵力图标左下沿 | (-70, 16) | 74.10 |
| 同盟拼图右下角 | (70, 15) | 75.09 |

如果直接套 148×40 的胶囊（`halfWidth = 74`、`radius = 20`），上面三个角都会被切掉——头像黑框和兵力图标的左上会被啃掉一块，字和图标就“贴边裁掉”了，等于回退了可读性。所以外接框放到 **162×44**（`radius = 22`、直边半长 `(162-44)/2 = 59`）：该行半宽变成 `59 + sqrt(484-289) = 72.96`…`59 + sqrt(484-225)=75.09` 全部落在形状内，实测余量 > 1.5px。

代价：**宽 +9.46%（148→162）、高 +10.0%（40→44）**，都在工单允许的 ±10% 以内。城市牌尺寸不动。

字号、图标尺寸、第二行缩放（0.8×）、选中金圈宽度全部未改，只是牌面轮廓变大一圈，视觉上字和图标相对牌面的位置与原来完全一致。

## 五、门禁读数

### G165 build + 单测

```
./gradlew cleanTest test   → exit=0
build/test-results/test/*.xml 汇总：42 个文件 tests=317 failures=0 errors=0 skipped=0
./gradlew build            → exit=0  BUILD SUCCESSFUL
```

基线：`git diff --stat master...HEAD -- src/test` 为空，说明分支相对 master 没有动过测试；HEAD a591743 实测基线 311 例 + 本次新增 6 例 = 317。（工单里写的 309 是更早的读数。）

### G166 runGameTestServer

```
./gradlew runGameTestServer → exit=0
========= 80 GAME TESTS COMPLETE IN 1.082 min =====
All 80 required tests passed :)
BUILD SUCCESSFUL in 1m 30s
```

两条门禁的完整日志：`docs/debug_shots/nameplate-shape/gates-run.log`（headless 槽 holder=`nameplate-shape-gates`，跑完已 release）。

### G167 像素判形状

脚本 `tools/g167_plate_shape.py`。做法是同一机位拍「名牌开 / 名牌关」两张，逐通道差分 > 12 得到掩膜，8 邻域连通、面积 ≥ 400 的块里按 w∈[100,420]、h∈[28,130]、宽高比∈[2.0,6.0] 认牌。

- 主判据 `top_ratio` = 首条真实行宽 / 最大行宽：胶囊顶部若干行宽会明显变窄（`≤ 0.85`），矩形恒宽（`≥ 0.98`）。
- 辅判据：顶部两角 patch 覆盖率，矩形 1.00、胶囊 0.00。
- 文字区：牌框内缩 3px 后 x∈[+0.14w,+0.80w]、y∈[+0.10h,+0.58h] 内三通道全 ≥ 200 的像素数，须 > 0。

读数（退出码 0，PASS）：

| 投影 | 牌 | bbox | 尺寸 | top_ratio | 顶角 | 文字像素 |
| --- | --- | --- | --- | --- | --- | --- |
| 透视 | 城 16 | (102,203)-(327,248) | 226×46 | 1.000 | 1.00 / 1.00 | 324 |
| 透视 | 军 #1 | (514,206)-(760,248) | 247×43 | 0.757（187/247） | 0.00 / 0.00 | 287 |
| 正交 | 军 #1 | (368,121)-(569,175) | 202×55 | 0.802（162/202） | 0.00 / 0.00 | 129 |
| 正交 | 城 5 块 | — | 185×50 | 1.000 | 1.00 / 1.00 | > 0 |

尺寸对得上：正交图里城 `185×50 = 148×40×1.25`、军 `202×55 = 162×44×1.25`，宽比 `202/185 = 1.092 ≈ 162/148 = 1.095`、高比 `55/50 = 1.10 = 44/40`。

一点如实说明：透视那两张里军牌读到的 43px 高不是牌变矮，是差分掩膜把底部对比弱的几行吃掉了（牌身 75% 不透明叠在深色地面上）；高度以正交读数和像素尺寸公式为准。

### G168 截图

四张 854×480 截图，落在 `docs/debug_shots/nameplate-shape/`（该目录被 `.gitignore` 第 57 行忽略，只存盘不入库）：

- `C:/Users/Administrator/orca/workspaces/小游戏mod/kokanee/docs/debug_shots/nameplate-shape/01-city-and-army-perspective.png` —— 透视，城 + 军同屏
- `C:/Users/Administrator/orca/workspaces/小游戏mod/kokanee/docs/debug_shots/nameplate-shape/02-city-and-army-ortho.png` —— 正交，城 + 军同屏（此机位共 1 军 5 城）
- `C:/Users/Administrator/orca/workspaces/小游戏mod/kokanee/docs/debug_shots/nameplate-shape/03-army-selected.png` —— `army:1` 选中，胶囊金圈跟着圆角走
- `C:/Users/Administrator/orca/workspaces/小游戏mod/kokanee/docs/debug_shots/nameplate-shape/04-city-selected.png` —— `city:16` 选中，矩形金圈不变

另有两张对照底图 `01-...-labels-off.png`、`02-...-labels-off.png`，是 G167 差分的「名牌关」一半，留着让判据可复现。

## 六、机位 setup

世界：`client.createWorld {"name":"shape","seed":20261206,"gamemode":"creative","worldType":"normal"}`，玩家 `Dev`；服务端 `/worldbox setup three 20261206`（银杉堡4#1 @480,768、白泉港5#2 @1000,24、金沙城6#3 @24,24），`/worldbox sim attack 1 2` 出兵军#1，`/worldbox sim tick 40` 推到第 60 天（18 城、军#1 @720,82,528）。

冻结画面（不冻结时昼夜推进会整屏差分）：`/gamerule doDaylightCycle false`、`/gamerule doWeatherCycle false`、`/time set 6000`、`/weather clear`、`/gamemode spectator Dev`。

- 透视：`/tp @s 749 100 697 135 8`，日志 `模式 PERSPECTIVE`。
- 正交：`/tp @s 650 400 598` 再补一次 pitch 89 的 tp（OVERVIEW 阶段相机锁会把 pitch 按成 90，所以必须两次），日志 `模式 ORTHO`、`[worldbox] 投影过渡 weight=0.944 m33=0.9443`。
- `/worldbox ui select "army:1"` / `"city:16"` 取选中态（引号不能省，否则命令解析失败，包装层只报 `command timed out after 10s`）。
- 分辨率 854×480、FOV 默认；窗口截图另为 1782×966（`options.txt` 里 `guiScale:0`、非全屏）。

## 七、已知限制 / 备注

1. **客户端从本工作树启动**：工单给的 `bin/mcadb.cmd launch --project D:/app/小游戏mod` 指向的是主检出（分支 master），那份代码里没有本次改动，跑起来只会看到旧矩形军牌。所以实际用 `mcadb launch --project C:/Users/Administrator/orca/workspaces/小游戏mod/kokanee --port 25633 --no-gate --gate-holder nameplate-shape`，客户端日志里的路径全部落在 `kokanee` 工作树，确认加载的是新代码。
2. 关客户端用 `mcadb stop --project <本工作树>`，视觉槽用 `mcgate release --holder nameplate-shape --kind visual` 释放（都要显式带 `--project` / `--kind`）。
3. 透视下远处的牌会被雾吃掉（诊断里「本帧画 N 块」，但图上只有最近的几块有可见白边）。判形状只能用近处、屏幕上分得开的牌，本报告的读数都取自 100~150 格内。
4. 重叠避让仍按**外接矩形**判定，没有按胶囊真实轮廓算。胶囊的角是空出来的，理论上两块牌在角上可以更贴近，但这一点收益不值得改避让算法（矩形判定更保守，不会让牌叠在一起），本次刻意保持原样。
5. `docs/debug_shots/` 不入库，截图只在本地；报告里给的是绝对路径。
