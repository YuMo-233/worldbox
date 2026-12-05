# 沙盘 HUD 换 AUI + 城市名牌改世界空间立体牌（Item 65）

沙盘的屏幕 HUD 原来是手绘的，城市/军队名牌是屏幕空间贴字：远看糊成一坨、被地形挡住照样浮在最上层、
字号随分辨率漂。这一单把 HUD 交给 ApricityUI（HTML/CSS 驱动），名牌换成世界空间里四角对齐相机的立体牌。

- 工单：`specs/worldbox-aui-hud-nameplate.md`
- 分支：`YuMo/aui-hud-nameplate`（从 `master` 切出，基线含远景体素交付 A `87e7f3b`）
- 提交：`caae148` 名牌立体化并换HUD（主改动）、`b9d55ea` 城墙边水改石（顺带修 master 遗留的偶发失败）
- 本仓库无 remote，没有 push

## 做了什么

### HUD 走 AUI

- 两份页面：`src/main/resources/worldbox/pages/hud/status.html`（顶部状态条：天数、速度、城数、军数、
  倒计时五个 chip）与 `selection.html`（左上角选中面板：政体、人口、粮食、兵力、幸福、科技、等级、
  城墙、领地，军队时换成驻扎/目标/行军）。样式在 `hud.css`，图标 16 个 16×16 PNG 走
  `assets/worldbox/textures/gui/icons/`。
- 运行时由 `HudResources` 释放到 `<gameDir>/apricity/worldbox/hud/`（图标 `apricity/worldbox/icons/`、
  种族 `apricity/worldbox/races/`），带 `version.txt` 版本比对，内容没变不重拷，写入用 `.tmp` 再原子改名。
- `AuiHud` 每客户端 tick 生成 DOM 指纹，只有数字/选中项变化才回写文本；资源重载后靠
  `getRefreshGeneration()` 识别旧 DOM 已失效并重建；两份文档缺一份就成对重建。
- 兜底：AUI 不可用（依赖缺失、页面没建出来）时，`SandboxHud` 退回原来的纯文字顶栏/面板，不留空白。
  日志会写一条「退回纯文字版本」，避免玩家一脸问号。

### 名牌换世界空间立体牌

- `NameplateLayout` 是纯逻辑（不 import 任何 Minecraft 类，可单测）：模式判定（俯仰 78° 进正交、
  68° 退透视，中间留滞回）、世界尺寸标定、候选筛选与排序。
- 牌面尺寸按 FOV 和帧缓冲高度标定：透视段一米十来个屏幕像素起步，随距离线性放大但封顶 8 倍，
  所以远处的牌不会变成一堵墙；正交段不封顶，屏幕占比恒定，俯瞰时全图一样大。
- 版面：左侧 18×18 头像，城名，人口；第二行兵力或「→ 目标城名」，盟友头像拼在右侧；首都挂皇冠角标。
  选中牌加粗描边、亮边框，并且穿透地形画在最上层（唯一例外）；其余牌被地形完全挡住就一点都不画。
- 剔除：透视段距离 1600 格外剔掉、屏幕外剔掉，每帧最多 120 块；正交段只剔屏幕外，
  按人口取前 120，不设距离上限。遮挡判定透视段用 `ClipContext.Block.VISUAL` 射线，
  正交段用高度图采样，按 8 格分格缓存。
- 头像数据驱动：`src/main/resources/worldbox/races/{human,zombie,skeleton,pillager}.json` 决定贴图与脸部 UV，
  人类取玩家皮肤（拿不到就用默认皮肤），其它裁原版实体贴图脸。
- 旧的 `CityLabelRenderer`（屏幕空间 `drawString`）、`ArmyMarkerRenderer`（旗杆 + 旗面 + 脚下圆环）整份删除。

### 原版 HUD 全隐 + 依赖自持

- `SandboxHud` 在 `RegisterGuiLayersEvent` 里对 `VanillaGuiLayers` 全部 25 个常量逐个 `wrapLayer`，
  沙盘维度里直接不放行：物品栏、血条、护甲、经验、准星、聊天一并消失。
  （不能用 `RenderGuiEvent.Pre` 取消：取消后 Post 不触发，AUI 的 HUD 也画不出来。）
- AUI 依赖由 worldbox 自己声明：`build.gradle` 加 `com.sighs:ApricityUI-neoforge-1.21.1:1.3.2`，
  `neoforge.mods.toml` 加 `apricityui` required / CLIENT / AFTER `[1.3.2,)`，不再靠别的模组传递。

### sim 只加字段

`Polity.race`、`Polity.playerUuid`、`SandboxSim.playerPolities`、`SimSnapshot` 带出新字段；
AI 建国时按环形顺序轮换种族（`SimHost.AI_RACES`）。模拟计算逻辑一行没动，既有断言一条没改。

## 顺带修掉的两个 master 遗留缺陷

1. **进沙盘约 5 秒必崩**（远景体素交付 A 的遗留）：`TerritoryClaim` 产的几何没带格心/伪随机值，
   而 `VanillaMeshUploader.upload` 硬校验，抛
   `IllegalStateException: 远景几何没带格心/伪随机值，画不出接缝毛边`。
   修法：`SeamMask` 加 `ANNOTATION` 哨兵格子（不参与接缝啃咬、不下压、不当海），`far_voxel.vsh` 识别它，
   `FarGeometry.asAnnotation()` 补齐格属性，`TerritoryOverlayRenderer` 上传前调用。
2. **`city_border_does_not_leave_board` 偶发失败**：井/农田的水贴在棋盘最外圈时会顺着边往外淌，
   在棋盘外留下方块（失败样本 `棋盘外扫描带非空20格（应为 0），种类: {water=18, lava=2}`）。
   修法：`CityLayout.put` 里贴边一圈的流体一律换石头——只改摆块落点，布局与断言不动。

## 门禁（工单 §5）

四条门禁的实跑命令与输出原文如下。

### 1. 构建

```
$ ./gradlew build --console=plain
BUILD SUCCESSFUL in 1s
7 actionable tasks: 1 executed, 6 up-to-date
```

`build/libs/worldbox-1.0.0.jar` 内含 16 个图标 PNG、4 个种族 JSON、`worldbox/ui/version.txt`、
`worldbox/ui/pages/{hud.css,selection.html,status.html}`；`META-INF/neoforge.mods.toml` 里
`[[dependencies.worldbox]] modId="apricityui" type="required" versionRange="[1.3.2,)" ordering="AFTER" side="CLIENT"`。

单元测试：`./gradlew test` 全绿，11 个测试类 109 条 0 失败
（CityPlotsTest 21、NameplateLayoutTest 7、ScreenProjectorTest 6、SimClientStateTest 5、TerritoryClaimTest 13、
VoxelFarTest 13、GodToolsTest 3、SculptPlanTest 10、SimSnapshotTest 6、TravelTargetsTest 17、SandboxSimTest 8）。

### 2. GameTest 两档棋盘

跑前抢 headless 槽（`mcgate acquire --holder aui-hud --kind headless --hold 45 --timeout 150`），跑完释放。

1024（`run/config/worldbox-common.toml` 第 19 行 `size = 1024`）：

```
$ ./gradlew runGameTestServer --console=plain > build/gate-1024.log 2>&1; echo "exit=$?"
exit=0
[10:47:23] [Server thread/INFO] [minecraft/GameTestServer]: ========= 27 GAME TESTS COMPLETE IN 1.012 min ======================
[10:47:23] [Server thread/INFO] [minecraft/GameTestServer]: All 27 required tests passed :)
```

512（临时把 `size` 改 512，跑完已还原成 1024）：

```
$ ./gradlew runGameTestServer --console=plain > build/gate-512.log 2>&1; echo "exit=$?"
exit=0
[10:51:16] [Server thread/INFO] [minecraft/GameTestServer]: ========= 27 GAME TESTS COMPLETE IN 31.03 s ======================
[10:51:16] [Server thread/INFO] [minecraft/GameTestServer]: All 27 required tests passed :)
```

两档各 27 条全绿，既有断言一条没改。修 `CityLayout` 之前 512 档偶发红在
`city_border_does_not_leave_board`，就是上面第 2 条遗留缺陷。

### 3. 实跑截图

`./gradlew runClient --console=plain --no-daemon` 起客户端，用 aiscaffold 的 HTTP 端点建世界、进沙盘、打指令、
存图，全部只落盘到 `docs/debug_shots/`：

| 截图 | 内容 |
| --- | --- |
| `docs/debug_shots/m65-p2-ortho-overview.png` | 正交俯瞰全景（俯仰 90°，`/worldbox ui select 3` 选中一块） |
| `docs/debug_shots/m65-p1-perspective-near.png` | 近景 3D 名牌（抬到 700/260/700 俯仰 38°） |
| `docs/debug_shots/m65-01-ortho-overview.png` | 正交俯瞰（早一批机位） |
| `docs/debug_shots/m65-02-perspective-3d.png` | 透视近景 |
| `docs/debug_shots/m65-03-ortho-closeup.png` | 正交近景 |
| `docs/debug_shots/m65-p3-inventory.png` | 开背包（物品栏界面照常，AUI 覆盖层隐起） |
| `docs/debug_shots/m65-p4-hud-fallback-off.png` | `/worldbox ui hud off` 后 |
| `docs/debug_shots/m65-p5-hud-on-again.png` | `/worldbox ui hud on` 后 |

运行时日志原文（`run/logs/latest.log`）：

```
[0512月2026 10:03:43.778] [Render thread/INFO] [com.yumo233.worldbox.WorldBoxMod/]: worldbox: 沙盘维度里隐藏原版 HUD 层 25/25
[0512月2026 10:05:06.600] [Render thread/INFO] [com.yumo233.worldbox.WorldBoxMod/]: worldbox AUI HUD 页面已就绪: worldbox/hud/status.html / worldbox/hud/selection.html（视口 1280.0x719.0）
[0512月2026 10:17:51.511] [Render thread/INFO] [com.yumo233.worldbox.WorldBoxMod/]: worldbox 名牌诊断: 模式 PERSPECTIVE，牌子 3 块 → 候选 3 块 → 本帧画 3 块（遮挡剔除 0 块）
[0512月2026 10:18:41.713] [Render thread/INFO] [com.yumo233.worldbox.WorldBoxMod/]: worldbox 名牌诊断: 模式 ORTHO，牌子 3 块 → 候选 3 块 → 本帧画 3 块（遮挡剔除 0 块）
```

名牌真的画在屏幕上了（不只是日志说画了）：同一机位 `/worldbox ui labels on` 与 `off` 各拍一张，
只在 on 里出现的亮像素 1015 个，聚成 3～4 个 40px 格簇，正好对应 3 块牌。

名牌诊断日志每 5 秒一条，含模式、牌子数、候选数、遮挡剔除数；候选全被剔掉时会把每块的屏幕坐标与距离
一起打出来，方便下次排查「为什么一块都不见」。

### 4. `/worldbox ui hud off|on` 仍然有效

```
[0512月2026 10:21:32.061] [Render thread/INFO] [com.yumo233.worldbox.WorldBoxMod/]: worldbox AUI HUD 已拆掉：HUD 被关掉了
[0512月2026 10:22:04] [Render thread/INFO] [com.sighs.apricityui.ApricityUI/]: [AUI Open] id=5 path=worldbox/hud/status.html source=document.create … stage=SUMMARY status=ready … resourceFailures=0 …
[0512月2026 10:22:04] [Render thread/INFO] [com.sighs.apricityui.ApricityUI/]: [AUI Open] id=6 path=worldbox/hud/selection.html source=document.create … stage=SUMMARY status=ready … resourceFailures=0 …
```

off 时 AUI 文档被 `ApricityUI.removeDocument` 拆掉，on 时两份页面重新建出来并首次绘制完成
（`source=document.create`、`status=ready`、`cssPending=0`、`fontsPending=0`、`resourceFailures=0`、
`paints=19`），日志里两条 `…` 之间省略的是 AUI 的计时明细，原文都在 `run/logs/latest.log`。

## 没做到 / 已知限制

- **截图是在 `caae148` 上拍的**，之后 `b9d55ea` 只改了服务端摆块（城墙边水换石头），
  HUD 与名牌画面一个字没动，所以没有重拍。
- 名牌只在透视看到的范围内画；正交段按人口取前 120，人口排在 120 名往后的城在看板上不显示名牌
  （工单要求，不是漏做）。
- 人类头像依赖玩家皮肤，离线/皮肤服务拿不到时退默认皮肤，不会缺图。
- 军队牌的盟友头像拼图仅在有盟友时显示；单城玩家看不到拼图，属正常。
- 两张 AUI 页面是手写 HTML/CSS，没有做自适应换行；GUI 缩放拉到最小（视口低于约 900 宽）时状态条会偏挤，
  没为此加媒体查询。

## 改动文件清单

新增：

- `src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java`
- `src/main/java/com/yumo233/worldbox/client/ui/HudResources.java`
- `src/main/java/com/yumo233/worldbox/client/ui/NameplateLayout.java`
- `src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java`
- `src/main/java/com/yumo233/worldbox/client/ui/RaceProfiles.java`
- `src/test/java/com/yumo233/worldbox/client/ui/NameplateLayoutTest.java`
- `src/main/resources/worldbox/pages/hud/{status.html,selection.html,hud.css,version.txt}`
- `src/main/resources/worldbox/races/{human,zombie,skeleton,pillager}.json`
- `src/main/resources/assets/worldbox/textures/gui/icons/` 下 16 个 PNG

删除：

- `src/main/java/com/yumo233/worldbox/client/ui/CityLabelRenderer.java`
- `src/main/java/com/yumo233/worldbox/client/ui/ArmyMarkerRenderer.java`

修改：

- `build.gradle`、`src/main/templates/META-INF/neoforge.mods.toml`（AUI 依赖自持）
- `src/main/java/com/yumo233/worldbox/WorldBoxModClient.java`（HUD 注册顺序）
- `src/main/java/com/yumo233/worldbox/client/ui/SandboxHud.java`（wrapLayer 隐藏原版 HUD + 纯文字兜底）
- `src/main/java/com/yumo233/worldbox/client/ui/TerritoryOverlayRenderer.java`、`far/FarGeometry.java`、
  `far/SeamMask.java`、`assets/worldbox/shaders/core/far_voxel.vsh`（崩溃修复）
- `src/main/java/com/yumo233/worldbox/god/SettleService.java`、`net/SimSnapshot.java`、`sim/Polity.java`、
  `sim/SandboxSim.java`、`sim/SimHost.java`（种族与玩家字段透传到 HUD / 名牌）
- `src/main/java/com/yumo233/worldbox/build/CityLayout.java`（棋盘边流体换石头）