# Item 115 中心渐变过渡（进出沙盘 / 视角段切换）报告

- 分支：`YuMo/transition-fade`（Orca 工区 `C:\Users\Administrator\orca\workspaces\小游戏mod\bonefish`）
- ADR：`docs/adr/0017-transition-fades.md`（2026-12-06 采纳）
- 环境：MC 1.21.1 / NeoForge 21.1.268 / Java 21（`C:/Program Files/Java/jdk-21.0.11`）
- 门禁编号：`G115-1` ~ `G115-8`（写在 `GATES.md` 的 G115 节）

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

八条全过。命令、期望与逐条原始读数写在 `GATES.md` 的 G115 节；这里放关键数值与证据文件。
所有视觉门禁都在 854×480、客户端端口 25641、存档 `fade115` 上跑，截图走
`/api/screen/shot` 直连，文件在 `docs/debug_shots/fade/`（该目录 gitignore，不入库），
每批的毫秒时间戳与字节数在同名 `.manifest.tsv` 里。

| 门禁 | 结果 | 关键读数 | 证据文件 |
|---|---|---|---|
| G115-1 构建 | 过 | `BUILD SUCCESSFUL in 9s` | — |
| G115-2 单测 | 过 | `xml files=45 tests=333 failures=0 errors=0 skipped=0` | — |
| G115-3 GameTest | 过 | 1024：81 条 / 1.056 min；512：81 条 / 42.93 s，两档 `All 81 required tests passed :)` | — |
| G115-4 维度进 | 过 | enter-2 内 0.00 / 外 0.55 / 边缘 1.00；enter-3 内 0.00 / 外 0.44 / 边缘 1.20 | `enter-1..6.png`、`enter-ref.png`、`enter-post.png` |
| G115-5 维度出 | 过 | leave-1/2/3 内 0.00，外 0.71 / 0.60 / 0.40，孔边缘 0.46 / 0.86 / 1.19 | `leave-1..6.png`、`leave-ref.png`、`leave-post.png` |
| G115-6 视角段 | 过 | phase-2/3/4 中心度 0.74 / 0.84 / 0.94，四角 0.56 / 0.63 / 0.75 | `phase-1..5.png`、`phase-ref.png`、`phase-post.png` |
| G115-7 静止 | 过 | 三张两两 differing px=0、maxdiff=0、mae=0.000000 | `idle-1..3.png` |
| G115-8 二十轮 | 过 | 40 次翻转，贴图 18/18→58/58，GL 报错 0 | `tools/g115_cycles.py` 输出 |

判读口径：`tools/g115_fade_radial.py` 把画面按到中心距离分成 10 个环，算每环 RGB 平均绝对差，
按 `view_fade.fsh` 的公式反推 progress（半径、羽化都按同一套公式），并给出孔边缘位置。
视角段那条另用 `--score`：每像素按「更像旧参考还是更像新参考」算 0~1 的中心度，
因为 300 ms `ProjectionMorph` 与 fade 同源叠加，绝对差模型会把整帧变化误当成过渡。

### 6.1 G115-4 维度进（05:01:04）

```
enter-ref.png 212971 B（旧画面：主世界 y=120 朝前）
marker 'fade start' at 1796590864878
frame1 124 ms 256657 B   frame2 319 ms 236977 B   frame3 377 ms 199942 B
frame4 510 ms 169250 B   frame5 619 ms 141784 B   frame6 722 ms 203854 B
post 1736 ms 247354 B（新画面：沙盘）
```

```
帧        内圈   外圈   拟合p  rmse   边缘   判定
enter-1   0.83   0.85   0.02   0.127   -     其它（过渡刚起步，孔还没张开）
enter-2   0.00   0.55   0.45   0.001   1.00  圆形扩散 中心新四角旧
enter-3   0.00   0.44   0.56   0.002   1.20  圆形扩散 中心新四角旧
enter-4   0.00   0.11   0.78   0.001   -     整屏新
enter-5   0.00   0.00   0.98   0.000   -     整屏新
enter-6   0.00   0.00   0.98   0.000   -     整屏新
```

中心度：enter-2 中心 0.97 / 四角 0.46，enter-3 中心 0.97 / 四角 0.56 —— 中心已是新画面、四角还是旧的。

日志原文：

```
05:01:04.688 fade 贴图创建 854x480（建/废=59/58）
05:01:04.688 fade armed dim minecraft:overworld -> worldbox:sandbox，等新世界露出来再计时
05:01:04.868 fade start reason=DIMENSION duration=600ms texture=854x480
05:01:05.515 fade end reason=DIMENSION cause=放完 duration=600ms 贴图 建/废=59/59
```

### 6.2 G115-5 维度出（05:01:21）

```
leave-ref.png 247414 B（旧画面：沙盘）
marker 'fade start' at 1796590881438
frame1 155 ms 311726 B   frame2 259 ms 336736 B   frame3 380 ms 338221 B
frame4 505 ms 285246 B   frame5 594 ms 243966 B   frame6 735 ms 241863 B
post 2350 ms 238595 B（新画面：主世界）
```

```
帧        内圈   外圈   拟合p  rmse   边缘   判定
leave-1   0.00   0.71   0.23   0.168   0.46  圆形扩散 中心新四角旧
leave-2   0.00   0.60   0.42   0.028   0.86  圆形扩散 中心新四角旧
leave-3   0.00   0.40   0.60   0.016   1.19  圆形扩散 中心新四角旧
leave-4   0.00   0.12   0.80   0.026   -     整屏新
leave-5   0.00   0.07   0.90   0.032   -     整屏新
leave-6   0.00   0.06   0.90   0.029   -     整屏新
```

孔边缘 0.46→0.86→1.19 单调外推；中心度 leave-1/2/3 为 0.91 / 0.96 / 1.00，四角 0.36 / 0.45 / 0.59。
leave-1 的 rmse 偏大是新主世界还在流式加载，外圈参考不干净，但不影响「内低外高」的形态判定。

日志原文：

```
05:01:21.329 fade 贴图创建 854x480（建/废=60/59）
05:01:21.329 fade armed dim worldbox:sandbox -> minecraft:overworld，等新世界露出来再计时
05:01:21.429 fade start reason=DIMENSION duration=600ms texture=854x480
05:01:22.035 fade end reason=DIMENSION cause=放完 duration=600ms 贴图 建/废=60/60
```

### 6.3 G115-6 视角段（05:03:26）

工单写的是「俯瞰滚轮降到近景」，但滚轮在本项目里不控制相机高度（`MouseScrollingEvent` 只被
过渡组件用来吞输入），所以改用同一条状态机的高度通路：`/tp @s ~ 200 ~` 站到俯瞰，等 2 s，
再 `/tp @s ~ 70 ~` 降到近景。另外也用 `/worldbox view force overview|near` 复核过一遍，
两次都拿到合格中间帧，下面记高度通路这一组。

```
phase-ref.png 41494 B（俯瞰，正交）
marker 'fade start' at 1796591006281
frame1 95 ms 176595 B   frame2 155 ms 105685 B   frame3 221 ms 78500 B
frame4 285 ms 53161 B   frame5 352 ms 66175 B
post 1912 ms 66207 B（近景，透视）
```

```
帧        中心度  四角  判定
phase-1   0.68   0.55  无明显径向偏置（差 0.13，差一点点）
phase-2   0.74   0.56  中心偏新 四角偏旧
phase-3   0.84   0.63  中心偏新 四角偏旧
phase-4   0.94   0.75  中心偏新 四角偏旧
phase-5   1.00   0.99  无明显径向偏置（已放完）
```

径向绝对差那一列在这条上全是「其它」（拟合 rmse 0.08~0.26）：正交→透视的投影形变本身就从中心往外扩，
跟遮罩孔叠在一起，参考帧对不上整帧。所以视角段以中心度为准，三帧中间态成立。

日志原文：

```
05:03:26.271 fade 贴图创建 854x480（建/废=69/68）
05:03:26.271 fade start reason=VIEW duration=300ms texture=854x480
05:03:26.597 fade end reason=VIEW cause=放完 duration=300ms 贴图 建/废=69/69
```

### 6.4 G115-7 静止不过渡（05:00）

主世界 `/tick freeze`、F1 隐藏 HUD、脚下铺 13×13 石地板朝下看，连拍三张：

```
idle-1 vs idle-2: differing px=0 maxdiff=0 mae=0.000000
idle-2 vs idle-3: differing px=0 maxdiff=0 mae=0.000000
idle-1 vs idle-3: differing px=0 maxdiff=0 mae=0.000000
```

不铺地板时会有约 0.07% 像素差 1~2 级（云、水这类按真实时间走的贴图动画），那是画面本身的动画，
不是过渡；铺纯石地板把变量去掉后严格为 0。

### 6.5 G115-8 二十轮进出（04:58–04:59）

```
start dimension='minecraft:overworld' cycles=20 first=enter
cycle 01..20 enter/leave 全 OK，wait_dimension 全在 0.2 s 内返回
done in 58.4s failures=0
texture counters 建/废=58/58
diag: [worldbox] 过渡状态=IDLE progress=0.000 时长=0ms 原因=无 贴图=0x0 ｜ 贴图 建/废=58/58
GL/异常行 0 条
RESULT PASS
```

窗口内计数：`fade start reason=DIMENSION` 40 条、`fade end reason=DIMENSION` 40 条；
贴图从 18/18 起，每轮 +2 建 +2 废，收在 58/58，没有只建不废的条目。
脚本每次翻转后等 1.2 s，避免新世界还在加载时下一条聊天指令被吞（第一版就栽在这）。

## 7. 没做 / 边界

- 没做常驻状态机：开始创建、结束/打断即销毁，不参与状态判定、不改玩家设置。
- 没加音效、粒子、黑场（工单明确禁止纯黑/纯白代替中心渐变）。
- 没改视角状态机的阈值（`overviewAbove=120` / `nearBelow=80` / 停留 400 ms / 渐变 300 ms）。
