# 工单：进出沙盘与视角段切换的中心渐变过渡（Item 115）

主人 2026-12-06 拍板（Item 115 评论 e1016 / e1018）：
- 维度进出：「旧画面中心渐变淡出，新画面淡入」。
- 俯瞰↔近景：「要的也是旧画面中心渐变淡出，新画面淡入」，时长 0.3 秒。

决策全文见 `docs/adr/0017-transition-fades.md`。从 `origin/master` 开分支 `YuMo/transition-fade`。

## 要做的

1. 新增客户端过渡组件（建议 `client/render/ViewTransition.java` + 一个 `RenderGuiEvent.Post` 或 GuiLayer 挂钩）：
   - `begin(long durationMillis)`：把**当前帧**抓成一张贴图（GPU 侧 copy，别读回 CPU），置为「正在过渡」。
   - 每帧：照常画世界，在上面盖旧帧贴图，用**圆形遮罩**——半径从 0 涨到屏幕对角线（含钳制），遮罩内部不画旧帧（露出新画面）、外部画旧帧并按进度淡出 alpha。
   - 时长到位 → 释放贴图、结束。
   - 抓帧失败（尺寸为 0、GL 异常、无主 render target）→ 直接跳过过渡，绝不卡住游戏。
2. 两个触发点：
   - **维度进出**：客户端发现 `minecraft.level` 换了（或 `ClientPlayerNetworkEvent.Clone` / `ClientboundRespawnPacket` 生效后第一次 `level` 变化）→ `begin(600)`。别在发指令时抓帧（那一刻旧的还在）。
   - **视角段切换**：跟视角状态机同源（`ViewState` phase 由 OVERVIEW↔NEAR 变化）→ `begin(300)`。`ProjectionMorph` 的 300ms 插值保持不动，两者叠加。
3. 过渡期间：
   - 吃掉键盘/鼠标输入（一层极简 screen 或 Mixin 拦截），过渡结束立刻放开。
   - 过渡贴图只在过渡期间存在，结束时释放；反复进出 20 次不许显存增长。
4. 语言文件里给（如果加了指令）加 zh_cn 与 en_us 两份；不要硬编码中文在代码里。

## 诊断指令（可选但推荐）

`/worldbox view fade` 打一行：`过渡状态=IDLE|RUNNING progress=0.42 时长=600ms 原因=维度|视角 贴图=1920x991`。

## 不许做

- 不许开 PR；不许 `git push --force`；不许改视角状态机阈值（0011）；不许给过渡加音效或粒子。
- 不许用整屏纯黑/纯白代替中心渐变（主人明确要中心渐变）。

## 门禁（写进 `GATES.md` 新节，编号 `G115-1` ~ `G115-8`）

| 编号 | 验什么 | 怎么验 | 期望 |
|---|---|---|---|
| G115-1 | 构建 | `./gradlew build --console=plain` | SUCCESSFUL |
| G115-2 | 单测 | `./gradlew test --no-build-cache --rerun-tasks --console=plain` | 0 failures 0 errors |
| G115-3 | GameTest 1024 / 512 | `runGameTestServer --console=plain`，512 改 `run/config/worldbox-common.toml` 的 `size`，跑完还原 | 两档全过 |
| G115-4 | 维度进过渡 | 连拍 6 张：发 `/worldbox enter` 前 1 张、之后每 120ms 一张 | 中间帧里**画面中心已经是新画面、四角还是旧画面**（像素差可判） |
| G115-5 | 维度出过渡 | 同上，`/worldbox leave` | 同上，方向相反 |
| G115-6 | 视角段过渡 | 俯瞰滚轮降到近景，连拍 5 张 | 至少 1 帧处于中间态（中心新、四角旧） |
| G115-7 | 不该过渡时不过渡 | 静止站着连拍 3 张 | 三张完全一样（像素差 0） |
| G115-8 | 反复进出不泄显存 | 进出 20 次 | 结束状态正常、无 GL 报错、日志里贴图创建/释放次数配对 |

截图放 `docs/debug_shots/fade/`，文件名 `enter-1..6.png` / `leave-1..6.png` / `phase-1..5.png` / `idle-1..3.png`。
`docs/reports/item115-transition-fade.md` 写清每条门禁的原始读数（日志行原文、像素差数值、文件名）。**不许 Read 图片**，只许拍。

## 起客户端

只用 `D:/app/mc-ai-scaffold/bin/mcadb.cmd launch --project "<本工区>" --port <端口> --hold <分钟>`，收工 `mcadb.cmd stop`；禁手 `./gradlew runClient`。跑 GameTest 前 `mcgate.cmd acquire --holder <名> --kind headless --hold 30`、完事 release。visual 槽空 + 可用内存 ≥2GB 才起；起后 4 分钟进不去世界就杀进程并 release、回报。
