# 拍照与标点进聊天框（item 121）交付报告

## 顶部

> 范围：聊天面板新增「标点」「拍照」两个按钮（世界盒子没有自己的聊天页，按钮注入 yumoai 的 AUI 聊天屏）；拍照把画面 + 世界信息发给参谋，标点只预填一句人话。
> 验收：G260 ~ G269（见 `GATES.md` 末尾）。
> 分支：`YuMo-233/photo-pin-final`（产品代码，PR #35 已合入 master `4aab7e0`）；`YuMo-233/photo-shots`（云端取证场景与判据，PR https://github.com/YuMo-233/worldbox/pull/52）。

## 一句话

聊天框多了两个按钮：「拍照」是「你看」——发图，天数和坐标只作后台信息；「标点」是「我说的就是这儿」——不发图不调模型，只把「（坐标 x, z，在「某城」附近）我想说的是这里：」预填进输入框，玩家自己接着写。

## 改动清单

| 文件 | 改动 |
|---|---|
| `src/main/java/com/yumo233/worldbox/client/photo/PhotoCapture.java` | 截图源可注入的拍照封装：无视觉模型时一次都不碰截图源，返回 guard 文案 |
| `src/main/java/com/yumo233/worldbox/client/photo/PhotoModeMachine.java` | 拍照 / 标点状态机：OFF / PHOTO / PIN，左键拍或落点、右键退出 |
| `src/main/java/com/yumo233/worldbox/client/photo/PhotoShot.java` | 照片附带的世界信息：天数、速度、视角、光标点、命中物、选中实体、政体；`receipt()` 只进后台 extraContext |
| `src/main/java/com/yumo233/worldbox/client/photo/PinTarget.java` / `PinLocator.java` | 标点坐标 → 城归属（复用 `TerritoryClaim`）与预填文案 |
| `src/main/java/com/yumo233/worldbox/client/photo/PhotoOverlay.java` | 拍照 / 标点模式的取景框、准星、提示行（不进照片） |
| `src/main/java/com/yumo233/worldbox/client/photo/PhotoPinClient.java` | 按钮注入、两个模式的事件循环、截图与 `YumoAi.sendPhoto` 接线 |
| `build.gradle:198` | `com.yumo233:yumoai:1.1.4` → `1.1.5`（照片气泡与「历史只留文字」在 1.1.5 落地） |
| `.github/workflows/build.yml` | `YUMOAI_REF` → `d84bf9dee058cd644c6a2f586f17ea840cf1a887`（yumoai PR #21 合并提交）；两个 job 的制品检查路径 → 1.1.5 |
| `tools/g264_photo_shots.py` / `tools/g268_engine_tap.py` / `tools/g269_regression.py` | 真机取证脚本（四图、连发读数、五页面回归），标准库，不进产品代码 |
| `ci/visual/aui_dom.py` / `stub-model.py` / `frame_probe.py` | 云端取证：AUI 调试服标准库客户端、桩模型、取景框像素探针 |
| `ci/visual/scenario/worldbox/prep-photo.sh` / `photo-pin.sh` / `photo-pin-gate.sh` | 云端取证：准备（桩引擎 + mmproj 占位 + AUI remoteDebug）、场景（五图 + 连发 + 回归）、判据 |
| `.github/workflows/visual.yml` | 新增 input `prep_script`（默认仍是 `prep-yumoai.sh`），换准备脚本不用改文件 |
| `CONTEXT.md` | 「拍照模式」「标点」两条词条按最终口径更新 |

## 怎么用

1. 按 **V** 打开 yumoai 聊天面板，操作行里「发送」左边多出「标点」「拍照」两个按钮。
2. **拍照**：点「拍照」→ 聊天面板收起，屏幕上出现取景框和「左键拍照 · 右键退出」→ 左键拍，画面截成 PNG（长边最多 1024）发出去，聊天栏显示照片气泡；右键退回聊天框，什么都不发。若想让照片带一句自己的话，先在输入框里写好再点「拍照」，那句话就是图注；输入框空着就只显示照片。
3. **标点**：点「标点」→ 同样有取景框 → 左键在地面落一个临时圈（只在客户端画，不改地形、不碰模拟）→ 右键退回聊天框，输入框里已经预填好「（坐标 495, 512，在「城1」附近）我想说的是这里：」→ 玩家自己接着打字，按「发送」才发出去。这句用后即清，圈也跟着消失。

## 拍照带哪些字段

`PhotoShot` 在拍照瞬间收集，全部只作为 `sendPhoto(caption, png, extraContext)` 的第三参数发给模型，**不进聊天栏、不进历史**：

| 字段 | 说明 | 例子 |
|---|---|---|
| 天数 | 快照里的 day | `第 138 天` |
| 速度 | periodMillis 换算成倍率，0 = 暂停 | `3 倍速` / `已暂停` |
| 视角 | 沙盘 / 3D / 正交 | `沙盘视角` |
| 光标世界点 | 准星射线命中方块给 `(x, y, z)`；沙盘 / 正交给平面格 `(x, z)` + 地表 y；没打到写「坐标未知」，不编 0 | `方块坐标 (12, 64, 34)` / `沙盘平面格 (12, 34)，地表 y=64` |
| 光标命中 | 沙盘上叠在点上的城 / 军 | `城『长安』` |
| 当前选中 | `SimClientState` 里选中的城 / 军队 | `城『长安』` / `无` |
| 我的政体 | 自己政体 id 与名字 | `#1『赤』` / `无` |

`modelContext()` = 一行回执（`[照片] 已发送（第 138 天 · 3 倍速 · 沙盘视角 · 坐标 12, 34）`）+ 结构化明细，最后一句告诉模型「照片就是玩家正看着的画面，回答可以引用上面的坐标、天数和速度」。

## token 预算

- 单张照片：`captureScreenshotPng` 长边最多 1024，PNG 原始字节按图像内容变化；模型侧按视觉 token 计费，一张 1024 边图片约为数百到一千余视觉 token（取决于宽高比与量化）。
- 连发三张（G268 口径 A）：**三次 `sendPhoto`、每次 1 张**，不是一次请求塞 3 张图。云端跑能记逐请求请求体字节与 image 块数；真 token 要用 `tools/g268_engine_tap.py` 在本机回环做透明中转（11500 → 11446）。
- 读数见门禁 G268。

## 云端取证（2026-12-09，G264–G269 全跑通）

G264–G269 原本要本机真客户端；按主人口径改云端跑，新开一个薄壳场景：

```sh
gh workflow run visual.yml --ref YuMo-233/photo-shots \
  -f scene=worldbox/photo-pin \
  -f prep_script=ci/visual/scenario/worldbox/prep-photo.sh \
  -f gate_script=ci/visual/scenario/worldbox/photo-pin-gate.sh \
  -f seed=20261206 -f scaffold_ref=visual-v4
```

- `ci/visual/stub-model.py`：桩模型，`/v1/messages` 照回 SSE 流；收到带图请求就回一句「你给的是坐标 480,768、第 40 天……」，收到带「我想说的是这里」的请求回「收到，你说的是那个位置……」并把 `pin coord= / city=` 打进日志。云端只证渲染与发图路径，不证模型智能。
- `ci/visual/aui_dom.py`：AUI 外部调试服（`ws://127.0.0.1:25321/apricity`）的纯标准库客户端，`ready / query / click / fill / attrs / css / box / boxes`，`sessionId` 按连接存（每条 WS 连接一个 `DebugProtocolSession`）。
- `ci/visual/scenario/worldbox/prep-photo.sh`：先跑 `prep-yumoai.sh`（`yumoai-src` 已在就不重复），再跑 `prep-stub.sh` 装桩 `llama-server`，然后写 `run/config/yumoai-client.toml`（`[engine] mmproj="stub.gguf"`，空着会被 `photoGuardMessage()` 挡住拍照）与 `apricityui_config.toml`（`[debug] remoteDebug = true`）。
- `photo-pin.sh`：建世界 → `worldbox enter` → `/worldbox setup three 20261206` → 按 V 开聊天 → 四张图 + G268 连发 + G269 回归；`photo-pin-gate.sh` 只读 artifact 判 PASS/FAIL。
- 世界左键 / 右键走 `POST /api/control {"state":"human"}` + `xdotool`：AI 态下 `MouseHandlerMixin.aiscaffold$cutHumanPress` 与 `AiControl.onMouseButtonPre` 会掐掉真鼠标，HUMAN 态不拦；AUI 按钮改用 `DOM.click`（进程内，与脚手架控制权无关）。
- 取景框由客户端自绘，非黑比例恒 1.0000 量不到，所以 `ci/visual/frame_probe.py` 直接数像素：四角折线白像素占比、中心十字连续白像素、顶部提示带近白像素。

门禁读数（合并主干后的复跑：run 48202344926 / artifact `visual-worldbox-91`，head `f557f08`，**32 PASS / 0 FAIL**）：

| 门禁 | 读数 |
|---|---|
| G264 聊天框两按钮 | `#wb-pin-button x=324 y=210 w=18 h=11`、`#wb-photo-button x=360 y=210 w=18 h=11`、`#ya-input x=47 y=211 w=223 h=11`（GUI 宽 427 → 按钮阈值 0<w≤213、输入框 ≥106，全过） |
| G265 取景框 + 十字 | `size=854x480 gui=427x240 scale=2.00`；`corners TL=1.00 TR=1.00 BL=1.00 BR=1.00`；`crosshair h_run=43 v_run=14`；`topline_white_px=2760`；`02 进模式后 screen=None 427x240 scale=2.0`、光标钉到 `x=427 y=240`（对照组 01 图四角 0.00~0.09、十字 0、文字带 767 → 判据有区分度） |
| G266 照片气泡 | 落盘 `run/apricity/yumoai/ai/photos/shot-1-576692519514.png（88911 字节）`，`.ya-photo` 的 `src=photos/shot-1-576692519514.png`，气泡盒 `123 43 256 34`；日志 `[worldbox] 拍照 [照片] 已发送（第 40 天 · 已暂停 · 正交视角 · 坐标 480, 768），PNG 88911 字节`；回复「你给的是坐标 480,768、第 40 天、「无」」 |
| G267 标点发言 | 落点日志 `[worldbox] 标点 （坐标 480, 768，在「银杉堡4」附近）（owner=1, city=1）`；发言气泡出现 `（坐标 480, 768，在「银杉堡4」附近）我想说的是这里：`；桩模型 `pin coord=480,768 day=- speed=- city=银杉堡4` |
| G268 连发三张 | 三行 `status=200 tools=submit_plan images=1 bytes=88911 body_bytes=121776 blocks=text reply=text`（01:13:46 / 01:13:55 / 01:14:04，三次相同 → 后两次没把旧图带上）；请求体字节 121776 ×3。**token 真值没有**：桩模型回固定 `input_tokens=8 / output_tokens=24` 是假值 |
| G269 回归 | `hud off` 后 `status=0 eventlog=0 panel=0 selection=0`、`on` 后 `status=1 eventlog=1 panel=0 selection=1`；`log off` 只拆 eventlog、`panel off` 只拆 panel；点「关闭」后 `screen` 空；发送「回归测试一句话」后 `#ya-log` 含该句 |

同一套判据的早前读数（run 48195967163 / head `e42b6b0`）与这次只差像素带行数（`topline_white_px` 2960 → 2760，光合成的文字带随相机与世界状态浮动）与图字节，判定全部一致。

五张图（`docs/debug_shots/` 已 `.gitignore`，只存盘不回看；字节是本次 run 的 artifact 读数）：

| 图 | 字节 | 内容 |
|---|---|---|
| `docs/debug_shots/photo/01-chat-buttons.png` | 45517 | 聊天操作行：标点 / 拍照 / 发送 三按钮 + 输入框 |
| `docs/debug_shots/photo/02-photo-mode.png` | 90434 | 取景框四角折线 + 中心光标十字 + 顶部「拍照模式 · 第 40 天 · 已暂停」+ 底部「左键拍照 · 右键退出」 |
| `docs/debug_shots/photo/03-photo-reply.png` | 78563 | 照片气泡（缩略图 + 图注）+ 参谋回复 |
| `docs/debug_shots/photo/04-pin.png` | 96392 | 标点落点圈 + 发言气泡带坐标与城名 |
| `docs/debug_shots/photo/05-burst.png` | 90199 | 连发第三张的取景框（G268 留痕） |

## 单测与本机构建读数

| 门禁 | 读数 |
|---|---|
| G260 `./gradlew build` | `BUILD SUCCESSFUL in 1m`；jar `build/libs/worldbox-1.0.0.jar` 1117882 字节；CI run 48040405089 `build` + `game-test` 双绿 |
| G261 消息拼装 + 无 mmproj guard | `PhotoShotTest` 9/9、`PhotoCaptureTest` 5/5 全过（failures=0 errors=0） |
| G262 标点 → 城归属 | `PinLocatorTest` 6/6 全过（边界 / 海面 / 无主地 / 地图外 / 无 claim / 预填可见） |
| G263 拍照状态机 | `PhotoModeMachineTest` 10/10 全过（进入 / 左键拍 / 右键退 / 模式互切） |

## 已知限制

- **桩模型只有一份**：`ci/visual/stub-model.py` 是 photo-pin 与 ui-shots 两个场景共用的唯一那份（`prep-stub.sh` 拷它、`prep-photo.sh` 调 `prep-stub.sh`），日志同时带 `status=` / `body_bytes=`（G268 用）与 `reply=`（界面场景用），剧本里 `tool_result` 只认最后一条（历史里的旧结果不会抢走后续计划），带图请求一律回照片回复。
- **G268 的 token 是真引擎独有读数**：桩模型 usage 是假的，`input_tokens` / `output_tokens` 与真实视觉 token 计费要本机跑 `tools/g268_engine_tap.py`（11500 → 11446 透明中转），本机禁起客户端期间留空。
- **多图连发**：按口径 A 走三次各 1 张；同一条消息塞多图不在本工单范围。历史只留文字，照片由 yumoai 落盘（`apricity/yumoai/ai/photos/`，唯一文件名，最多留 20 张且不删历史仍引用的）。
- **正交视角取点精度**：沙盘 / 正交视角给平面格坐标（x, z），y 只是地表高度参考；近景 3D 才给方块三件套。
- **没有视觉投影文件（mmproj）时**：进入拍照会明确提示「当前模型看不了图（没有视觉投影文件），先在设置里配上再拍」，一次都不碰截图源，也不发空请求。
- 按钮宽度必须写 `style="width:auto;flex:0 0 auto;min-width:0"`，否则 AUI 会把 button 撑成整行宽，把输入框挤掉。

## CI

- PR #35（已合入 master `4aab7e0`）：https://github.com/YuMo-233/worldbox/pull/35
- 云端取证（合并主干后复跑）run：https://github.com/YuMo-233/worldbox/actions/runs/48202344926（head `f557f08`，scene `worldbox/photo-pin`，32 PASS / 0 FAIL，artifact `visual-worldbox-91`）；同参数的早前两轮 run 48195967163（head `e42b6b0`）与 48193331418（head `9432ab6`）分别 32 / 29 PASS。
- PR #52：https://github.com/YuMo-233/worldbox/pull/52 —— head `f557f08` 上 run 48202319392 `build` pass（27s）+ `game-test` pass（4m38s）；此前 48197791311 同样两绿
- 早前 run 48040405089（head `4ec5894`，`build` + `game-test` 双绿）、run 48035697831（head `5f006b4`，仅 1.1.5 依赖升级）同样两绿。

## 提交链

`cdf3b9b` 拆掉命令取证口 → `2ade558` 照片入气泡标点预填 → `08a722a` 拍照取证脚本 → `5f006b4` 升依赖到 1.1.5 → `e2c0d1a` 报告补 CI 读数（#35）。
`YuMo-233/photo-shots`：`fd2588d` AUI 调试客户端与桩模型 → `5bd138c` 云端拍照场景脚本 → `669b771` 修云端判据与连拍读数 → `9432ab6` 修屏幕读数解包与缩略图判据 → `e42b6b0` 取景框像素探针 → `06e6b79` 报告补读数 → `f6fd671` 报告加 PR 链接 → `35d74ae` 报告记 PR 52 双绿 → `f557f08` 合并主干（桩模型两份合一、双场景共用）。