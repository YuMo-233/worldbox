# 拍照与标点进聊天框（item 121）交付报告

## 顶部

> 范围：聊天面板新增「标点」「拍照」两个按钮（世界盒子没有自己的聊天页，按钮注入 yumoai 的 AUI 聊天屏）；拍照把画面 + 世界信息发给参谋，标点只预填一句人话。
> 验收：G260 ~ G269（见 `GATES.md` 末尾）。
> 分支：`YuMo-233/photo-pin-final`。PR：https://github.com/YuMo-233/worldbox/pull/35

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
| `build.gradle:198` | `com.yumo233:yumoai:1.1.4` → `1.1.5` |
| `.github/workflows/build.yml` | `YUMOAI_REF` → `d84bf9dee058cd644c6a2f586f17ea840cf1a887`（yumoai PR #21 合并提交）；两个 job 的制品检查路径 → 1.1.5 |
| `tools/g264_photo_shots.py` / `tools/g268_engine_tap.py` / `tools/g269_regression.py` | 真机取证脚本（四图、连发读数、五页面回归），标准库，不进产品代码 |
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
- 连发三张（G268 口径 A）：**三次 `sendPhoto`、每次 1 张**，不是一次请求塞 3 张图。用 `tools/g268_engine_tap.py` 在本机回环做透明中转（11500 → 11446），逐请求记录 `path`、`Content-Length`（请求体字节）、image 块个数、HTTP 状态与 `input_tokens` / `output_tokens`，三次都必须 200、每次 image 块数 = 1。
- 读数见门禁 G268（本机真引擎待验）。

## 截图与门禁状态（2026-12-08 改口径）

- **界面截图走云端槽位**：`gh workflow run visual.yml -f scene=worldbox/photo-pin`，桩模型替真引擎。云端只证明「照片气泡的渲染与发图路径」，不证明模型智能。`06-photo-bubble.png` 判缩略图，`photo/01-chat-buttons.png` 判三按钮同排。
- **本机不再起客户端**：G265 取景框与系统指针、G267 标点发言、G268 三连发的 token 读数、G269 的「发送」真实回包，都需要本机真引擎，门禁里标「本机真引擎待验」。取证脚本已就绪：`tools/g264_photo_shots.py`（ensure-world / shot01 / photo-mode / shoot / shot03 / pin-mode / shot04 / burst）、`tools/g269_regression.py`、`tools/g268_engine_tap.py`。
- **AUI 点击走调试服**：`run/apricity/debug.json` 里的 token，单连接 `Target.attach` 拿 `sessionId` 后 `DOM.click`；sessionId 按连接存，不能每次新开连接。

## 已知限制

- **多图连发**：按协调者口径 A 走三次各 1 张；同一条消息塞多图不在本工单范围。历史只留文字，照片由 yumoai 落盘（`apricity/yumoai/ai/photos/`，唯一文件名，最多留 20 张且不删历史仍引用的）。
- **正交视角取点精度**：沙盘 / 正交视角给平面格坐标（x, z），y 只是地表高度参考；近景 3D 才给方块三件套。
- **没有视觉投影文件（mmproj）时**：进入拍照会明确提示「当前模型看不了图（没有视觉投影文件），先在设置里配上再拍」，一次都不碰截图源，也不发空请求。
- 按钮宽度必须写 `style="width:auto;flex:0 0 auto;min-width:0"`，否则 AUI 会把 button 撑成整行宽，把输入框挤掉。

## 门禁读数

| 门禁 | 读数 |
|---|---|
| G260 `./gradlew build` | `BUILD SUCCESSFUL in 1m`；CI run 48035697831 `build` success |
| G261 消息拼装 + 无 mmproj guard | `PhotoShotTest` 9/9、`PhotoCaptureTest` 5/5 全过（failures=0 errors=0） |
| G262 标点 → 城归属 | `PinLocatorTest` 6/6 全过（边界 / 海面 / 无主地 / 地图外 / 无 claim / 预填可见） |
| G263 拍照状态机 | `PhotoModeMachineTest` 10/10 全过（进入 / 左键拍 / 右键退 / 模式互切） |
| G264 聊天框两按钮 | 云端 `worldbox/photo-pin` 场景出图（`06-photo-bubble.png`）；`DOM.getBoxModel` 读数本机真引擎待验 |
| G265–G267 取景框 / 照片气泡 / 标点发言 | 缩略图云端可判；取景框指针与 AI 引用坐标本机真引擎待验 |
| G268 连发三张 | 本机真引擎待验，口径 A（三次各 1 张） |
| G269 既有页面与聊天行为回归 | DOM 部分云端可判；「发送」真实回包本机真引擎待验 |

## CI

- PR #35：https://github.com/YuMo-233/worldbox/pull/35
- 分支 head：`4ec5894d6377a599ac460a8e46da02ccbaee37ea`（本报告提交）
- run 48040405089（https://github.com/YuMo-233/worldbox/actions/runs/48040405089，head `4ec5894`，10:35:15Z 完成）：`build` conclusion=success、`game-test` conclusion=success。
- 早前 run 48035697831（head `5f006b4`，仅 1.1.5 依赖升级）同样两绿。

## 提交链

`cdf3b9b` 拆掉命令取证口 → `2ade558` 照片入气泡标点预填 → `08a722a` 拍照取证脚本 → `5f006b4` 升依赖到 1.1.5
