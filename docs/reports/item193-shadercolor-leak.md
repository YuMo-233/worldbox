# Item 193：TerritoryOverlayRenderer 的 shaderColor 泄漏

## 症状

PR #58（`4a6a3f9`）之后，沙盘上领土层渲染之后画的所有 GUI（面板、文字、按钮）都被乘上边界线
`opacity`（`lineOpacity()`，拉满正好 0.78），肉眼可见变淡。

## 根因

`src/main/java/com/yumo233/worldbox/client/ui/TerritoryOverlayRenderer.java:153`：

```java
RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, opacity);
```

同一个 try 的 finally 只做了 `RenderSystem.enableCull()`、`RenderSystem.depthMask(true)`、
`RenderSystem.disableBlend()`、`renderType.clearRenderState()`，**没有**把颜色还原成 `(1,1,1,1)`。
PR #58 之前这行本来就是 `(1,1,1,1)`，改成 `opacity` 时漏了还原。

`RenderSystem.shaderColor` 是全局静态数组（vanilla `RenderSystem.java:80`），进程内所有后续绘制
（含 GuiGraphics 的面板与 `Font` 的文本）都继承它，所以一个不还原就等于整层 GUI 变淡——面板和文字
是一个泄漏，不是两个。

## 改了什么

`src/main/java/com/yumo233/worldbox/client/ui/TerritoryOverlayRenderer.java`，finally 第一行：

```java
RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
```

放在 finally 内，异常路径同样还原。**最小改动，渲染流程没动**。

全文件（以及整个 `client` 包）搜过 `setShaderColor`，只有这一处写非 1.0 alpha：
`SandboxPixelRenderer`、`TerritoryArtLayer`、`WarArtLayer`、`FarSpriteRenderer`、`ResidentRenderer`
里的调用一律是 `(1,1,1,1)`，本身无泄漏，未改。

## 还了哪些状态（以及为什么还不动 shader）

还了：`RenderSystem.shaderColor` 的 alpha（原本就只有这一处泄漏的状态）。
`enableCull / depthMask(true) / disableBlend / clearRenderState` 原本就已还原，未动。

**不还原 `RenderSystem.setShader(GameRenderer::getPositionColorShader)`**，理由：

- 面板与文字走 GuiGraphics 自己的 RenderType shader（vanilla `RenderType.GUI` = POSITION_COLOR +
  RENDERTYPE_GUI_SHADER），泄漏的 shader 对它们无可见症状；`Font` 自己在绘制时设
  `getPositionTexShader / PositionTexColorShader`。
- 兄弟类 `TerritoryArtLayer:226`、`WarArtLayer:286` 同款 `setShader(...)` 且不还原，是线上主路径、
  长期无故障，本类不还原不会引入新语义。
- `RenderSystem.getShader()` 返回 `@Nullable`，渲染步骤结束时 shader 本来就可能为 null，
  「还原成原来那个 shader」没有良定义，盲目还原反而可能弄坏
  `PlacementOverlay.java:139/142` 这类直接读 `getShader()` 的路径。

## 门禁

### G476（代码级，单测，不起渲染）

`src/test/java/com/yumo233/worldbox/client/ui/TerritoryShaderColorRestoreTest.java`：扫源码，
断言凡写非默认颜色（含非 1.0 alpha）的 `setShaderColor(` 调用，其所在最内层 try 有 finally，
且 finally 里含 `setShaderColor(1.0F, 1.0F, 1.0F, 1.0F)`。两个用例：本类、整个 `client` 包。
先扫注释/字符串字面量剥掉再匹配（类注释里出现 `setShaderColor(…, opacity)`，不剥会误判为调用）。

自证有效性：删掉 finally 里那行还原 → 两个用例都红（报「…的 finally 里没有
setShaderColor(1.0F, 1.0F, 1.0F, 1.0F)」），恢复即绿。

### G477（像素级，云端）

判据脚本 `ci/visual/scenario/worldbox/item193-shadercolor-gate.sh`，读数工具
`tools/item193_gui_alpha_measure.py`（纯标准库，借用 `ci/visual/png_stats.py` 的 PNG 解码）。
带 = 场景 `place-confirm-look.sh` 打印的 RECT 行（`#ya-hud-panel`、`#place`）按 guiScale 换算成物理像素。

| 读数 | 门槛 | 依据 |
|---|---|---|
| 面板带底色 `#0e1013` 占比 | ≥ 0.60 | 修前 0.8396，坏帧 0.0735 |
| 面板带最大亮度（Rec.709 luma） | ≤ 48.0 | 修前 40.0，坏帧 57.8（被 0.78 透明度抬亮） |
| `#place` 带白字峰值（带内单通道最大值） | ≥ 230 | 修前 247，坏帧 214 |

`#place` 白字峰值口径说明：工单给的 254/255 在修前与坏帧上**都复现不到**（两帧 `单通道 ≥ 250`
的像素数都是 0），所以按两帧读数中点定 230——坏帧 214 仍然红，不是把门禁放宽。

## 读数对照（修前 / 坏帧 / 修复后）

| 读数 | 修前（yumoai 1.1.6，run 62） | 坏帧 `4a6a3f9`（run 48364854700） | 修复后（run 48405528587，artifact `visual-worldbox-201`） |
|---|---|---|---|
| 面板带 `#0e1013` 占比 | 0.8396 | 0.0735 | **0.7508**（≥ 0.60） |
| 面板带最大亮度 | 40.0 | 57.8 | **40.0**（≤ 48.0） |
| `#place` 白字峰值 | 247 | 214 | **251**（≥ 230） |

修复后三行全 PASS（判据脚本退出码 0，读数落盘 `item193-readings.txt / .json`）。

面板占比 0.7508 与修前 0.8396 不同属正常：本帧引擎是 yumoai 1.1.8，`#ya-hud-panel` 是 176×22
（修前 320×34），带里含的文字量不同，占比天然不同；**最大亮度 40.0 与修前完全一致**才是这次的判据核心——
泄漏时被 0.78 透明度抬到 57.8，修好后回到 40.0。坏帧自证：该 run 的场景脚本自带断言也 FAIL
（`place-confirm-look.sh:391`，`micro面板带（物理像素）=(20,384,352,44)`，`bg_ratio=0.0735`）。

## 附带修（不修则本次云端跑不起来）

`.github/workflows/visual.yml` 的 `jobs.shot.with` 里 `timeout_minutes` 写了两行（合并 PR #69 时
带进来的 `timeout_minutes: 90` 与原有的输入行），YAML 重复键让整条 workflow 解析失败：push 会
自动生成一个 `".github/workflows/visual.yml"` 的失败 run，`workflow_dispatch` 报
`HTTP 422: Invalid Argument - failed to parse workflow: (Line: 70, Col: 7): 'timeout_minutes' is already defined`。
只留输入驱动的一行（默认 45），AI 参谋真引擎场景照旧显式带 `-f timeout_minutes=90`。

## 复跑

```
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item193-shadercolor \
  -f scene=worldbox/place-confirm-look \
  -f gate_script=ci/visual/scenario/worldbox/item193-shadercolor-gate.sh
gh run download <run-id>   # 产物 visual-worldbox-<run>/，截图在 ci-visual-out/ 下
```

代码级门禁：`./gradlew test --tests '*TerritoryShaderColorRestoreTest'`（云端由 PR 的
`Build & GameTest` 工作流跑 `./gradlew build`，本机不跑 JVM）。
