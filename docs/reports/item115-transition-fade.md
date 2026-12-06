# Item 115 中心渐变过渡（进出沙盘 / 视角段切换）报告

- 分支：`YuMo-233/yumo-115-sandbox-view`（Orca 工区 `C:\Users\Administrator\orca\workspaces\小游戏mod\bonefish`）
- ADR：`docs/adr/0017-transition-fades.md`（2026-12-06 采纳）
- 环境：MC 1.21.1 / NeoForge 21.1.268 / Java 21（`C:/Program Files/Java/jdk-21.0.11`）
- 门禁编号：`G115-1` ~ `G115-8`（写在 `GATES.md` 本节）

## 1. 做了什么（一句话）

换维度与俯瞰↔近景切换时，把切换**前**那一帧留在离屏贴图里，新画面照常渲染；旧帧以**屏幕中心**为圆心
开一个越来越大的洞（半径 0 → 半个对角线），洞外按进度整体淡出，0.6 s / 0.3 s 后贴图释放。
抓帧失败（主缓冲尺寸为 0、GL 抛错、着色器没加载）就**直接跳过**，绝不卡住游戏。

## 2. 落点

| 东西 | 文件 |
| --- | --- |
| 过渡组件（状态机 + 抓帧 + 画遮罩 + 输入封锁 + 读数） | `src/main/java/com/yumo233/worldbox/client/render/ViewTransition.java` |
| 遮罩数学（进度 / 半径 / 内外判定 / 羽化 alpha，纯逻辑可单测） | `src/main/java/com/yumo233/worldbox/client/render/ViewFadeMath.java` |
| 着色器注册 | `src/main/java/com/yumo233/worldbox/client/render/ViewFadeShaders.java` |
| 着色器 | `src/main/resources/assets/worldbox/shaders/core/view_fade.{vsh,fsh,json}` |
| 维度触发（`Minecraft.setLevel` 的 HEAD） | `src/main/java/com/yumo233/worldbox/mixin/MinecraftMixin.java` |
| 每帧收尾（`GameRenderer.render` 的 TAIL） | `src/main/java/com/yumo233/worldbox/mixin/GameRendererMixin.java` |
| 鼠标位移 | `src/main/java/com/yumo233/worldbox/mixin/MouseHandlerMixin.java` |
| 键盘 | `src/main/java/com/yumo233/worldbox/mixin/KeyboardHandlerMixin.java` |
| 视角段触发（吃 `ViewState.transitionGeneration()`） | `src/main/java/com/yumo233/worldbox/client/ViewStateClient.java`、`src/main/java/com/yumo233/worldbox/client/ViewState.java` |
| 诊断指令 `/worldbox view fade` | `src/main/java/com/yumo233/worldbox/client/ViewCommands.java` |
| 界面文案 | `src/main/resources/assets/worldbox/lang/zh_cn.json`、`en_us.json`（`worldbox.view.fade.*`） |
| 单测 | `src/test/java/com/yumo233/worldbox/client/render/ViewFadeMathTest.java`、`src/test/java/com/yumo233/worldbox/client/ViewStateTransitionGenerationTest.java` |
| 门禁脚本 | `tools/g115_fade_shots.sh`（连拍）、`tools/g115_fade_check.py`（中心/四角像素判读） |

`worldbox.mixins.json` 的 `client` 数组现在是：`LevelRendererMixin`、`GameRendererMixin`、
`MinecraftMixin`、`MouseHandlerMixin`、`KeyboardHandlerMixin`。

## 3. 两个触发点为什么这么挂

### 3.1 维度进出：挂在 `Minecraft.setLevel` 的 HEAD

`setLevel` 自己会先 `post(LevelEvent.Unload)` 再换 `level`，所以**不能**用 `LevelEvent.Unload` 收贴图
（会在「刚抓完帧、还没开动画」时把贴图收掉）。改成：

1. `setLevel` HEAD：此刻主缓冲里还是旧维度最后画出来的那一帧 → blit 进离屏贴图，标记「待生效」；
2. 之后每帧 TAIL：等到 `renderLevel && screen == null`（加载画面/「正在下载地形」消失、新世界真的画出来了）
   才开始计时 0.6 s；等超过 10 s 直接放弃。

第 2 步是关键：进沙盘会先弹 ReceivingLevelScreen / DimensionTransitionScreen，如果 setLevel 当场就开始计时，
0.6 s 全耗在那块加载屏幕上，玩家什么也看不到，门禁也拍不到中间帧。

### 3.2 视角段：吃 `ViewState` 的切换代号

`ViewState.beginFade(...)` 里 `transitionGeneration++`（`ViewState.java`），`ViewStateClient` 在
`AFTER_SKY` 更新完状态后比对代号，变了就 `ViewTransition.beginView()`，**本帧 TAIL** 才抓帧
（AFTER_SKY 时画面只画了一半，抓到的不是完整旧帧）。只在真切换时触发一次，`ProjectionMorph`
自带的 300 ms 插值原样保留，两者叠加。

## 4. 输入封锁

| 输入 | 手段 | 为什么 |
| --- | --- | --- |
| 鼠标移动 | `MouseHandlerMixin` 掐 `MouseHandler.onMove` 的 HEAD | 这一层掐掉连 `accumulatedDX` 都不会留，过渡结束不会突然甩视角 |
| 鼠标左右键 | `InputEvent.MouseButton.Pre` 取消 | 可取消事件 |
| 滚轮 | `InputEvent.MouseScrollingEvent` 取消 | 可取消事件 |
| 交互键 | `InputEvent.InteractionKeyMappingTriggered` 取消 | 可取消事件 |
| 键盘 | `KeyboardHandlerMixin` 掐 `KeyboardHandler.keyPress` 的 HEAD + 每 tick `KeyMapping.releaseAll()` | `InputEvent.Key` **不可取消**，而且它在 `keyPress` 里比 `KeyMapping.set(...)` 更晚，取消也没用；只能掐最外层 |
| 放置/点选旁路 | `PlacementInput`、`SandboxInputHandler` 里加 `ViewTransition.active()` 早退 | 这两个入口不查 `isCanceled`，光取消事件拦不住 |

过渡只有 0.3 / 0.6 秒，期间 Esc 也被吃掉，这是有意为之（ADR 0017「过渡期间输入全部吃掉」）。

## 5. 画法口径

- 坐标：以屏幕中心为原点、半高为 1 的空间，x 按宽高比拉伸；屏幕四角距离恒为 `length(aspect,1)`。
- 半径：`progress * length(aspect,1)`；进度 1 = 盖满整块屏幕。
- 遮罩内：`discard`，露出本帧照常渲染的新画面（不画任何旧帧）。
- 遮罩外：旧帧 alpha = `(1 - progress) * clamp((d - r) / (feather), 0, 1)`，`feather = length(aspect,1) * 0.03`；
  `alpha <= 0.002` 也 `discard`。
- Java 侧 `ViewFadeMath` 与 `.fsh` 是同一套公式，`ViewFadeMathTest` 把口径钉在单测里。
- 抓帧走 GPU：`glBlitFramebuffer(GL_READ_FRAMEBUFFER → GL_DRAW_FRAMEBUFFER, GL_COLOR_BUFFER_BIT, GL_NEAREST)`，
  **不读回 CPU**；贴图 `TextureTarget(w, h, false, Minecraft.ON_OSX)`，只在过渡期间存在。

## 6. 门禁结果（原始读数）

见 `GATES.md` 的 `G115-1` ~ `G115-8` 节，每条都写了日志原文与像素差数值。

## 7. 没做 / 边界

- 没做常驻状态机：开始创建、结束/打断即销毁，不参与状态判定、不改玩家设置。
- 没加音效、粒子、黑场（工单明确禁止纯黑/纯白代替中心渐变）。
- 没改视角状态机的阈值（`overviewAbove=120` / `nearBelow=80` / 停留 400 ms / 渐变 300 ms）。
