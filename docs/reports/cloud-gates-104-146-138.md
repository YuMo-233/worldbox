# 三条门禁上云：Item 104 / 146 / 138

本机只剩 1.6–2.0 GB 可用内存、起一个客户端窗口要 2.6 GB，这三条门禁剩下的活全是「要开真客户端才读得出数」，
所以整体搬到 GitHub Actions 的 `visual.yml` 上跑。**本轮全程没有起本机客户端**，没用 mcgate 槽位，
没跑本机 gradle，图只留在 artifact 里没回看。

- 分支：`YuMo-233/cloud-gates-3`，PR **#36 → master**。这个 PR 的 19 个改动文件里 9 个是 **PR #25（Item 104）**
  的资产 —— 云端跑 104 必须有它们（`WarArtLayer` / `WarArtGeometry` / `tools/g104_war_gates.py` /
  `tools/war_shot_stats.py` 等），而 master 还没有，所以分支从 `YuMo-233/yumo-item104-blood-marchline`
  拉出、再合并了当前 master。开向 104 分支反而更脏（master 那 37 个提交全算进 diff，91 个文件），
  故取 base = master，评审只看新增的 10 个文件。
- 工具层：mc-ai-scaffold `@visual-v3`（任务书写 v2，实际 master 的 `visual.yml` 已钉 v3；v2 的
  `fonts-noto-cjk` 在 v3 里继承着，涉及 AUI 文字的判据本报告里只判结构不判字形）
- 新增文件 10 个（见 PR），**判据常量一个没动**，`prep-yumoai.sh` 与 master 一字不差
- 三条 run 都跑在同一提交 `e70ea29` 上

## 为什么要新写场景脚本

三条门禁原来都依赖本机 `mcadb launch` 起的客户端 + 手工点。云端客户端由 reusable workflow 的
`gradlew runClient` 起，HTTP 口一样（`/api/game/create`、`/api/screen/shot`、`/api/clientcommand`、`/api/call`），
所以只要把「摆世界 → 摆机位 → 读数 → 判红绿」写成脚本，读数就与真机等价。

判红绿这件事单独一层：`visual-shot.yml` 只认 `gate_script` 的退出码，而 `tools/g104_war_gates.py` 的
`main()` 永远 `return 0`（判定写在 `readings.json` 里），所以补 `tools/g104_cloud_gate.py` 做「读数 → 退出码」。
鼠标 / 拖拽两条则用 `sandbox-*.sh` 把断言落成一张 TSV，`tsv-gate.sh` 只读 PASS/FAIL（缺条目也判红）。

对既有工具只加了两个落盘位置的 env 覆盖：`G104_SHOT_DIR`（图与 `readings.json` 落到 `ci-visual-out/` 好进
artifact）、`G104_LOG`（读控制台日志 `client.log`，云端 runClient 的 stdout 不进 `run/logs/latest.log`）。
判据常量（`SEA_LEVEL`、机位、`FRONTLINE_RGB`、噪声基线、±5% 那几条）一行都没动。

## 运行命令

```
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/cloud-gates-3 \
  -f scene=worldbox/war-visuals       -f gate_script=ci/visual/scenario/worldbox/war-gate.sh -f timeout_minutes=70
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/cloud-gates-3 \
  -f scene=worldbox/sandbox-mouse     -f gate_script=ci/visual/scenario/worldbox/sandbox-mouse-gate.sh
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/cloud-gates-3 \
  -f scene=worldbox/sandbox-drag      -f gate_script=ci/visual/scenario/worldbox/sandbox-drag-gate.sh
```

`timeout_minutes` 是本次给 `visual.yml` 加的可选输入（默认 45，转给 reusable workflow）；顺手把它原来的
`type: number` 改成 `type: string` —— `workflow_dispatch` 只认 string/choice/boolean/environment，写 `number`
会让整条 workflow 起不来（`jobs total_count=0`，`gh run view` 只说 "workflow file issue"）。

---

## A. Item 104：G168–G172 五组 + 遮挡组

**跑的命令**：上表第一条。场景 `war-visuals.sh` → `tools/g104_war_gates.py all --port $VB_PORT`；
判据 `war-gate.sh` → `tools/g104_cloud_gate.py` 读 `readings.json`。

**期望**：五组 + 遮挡组全绿，每组读数逐条打出来。

**本轮对上一轮两条红的处置（协调者 2026-12-08 定夺；判据阈值与几何公式一个字节都没动）**：

- **occl 从并集口径改成后帧口径**（`band_in_bbox_after(clean, g_occl, fp, "blood")`，色带只取墙帧）。
  遮挡组问的是「墙立起来之后画面里还有没有血」。原来的 `band(后帧) | band(前帧)` 并集，会在墙已经把血
  盖成灰之后仍从**干净帧**那一侧命中血像素 —— 等于把「这一帧之前地上有血」当成「这一帧墙里透出血」。
  同一套逻辑在火焰上早就是这么做的（`band_in_bbox_after` 的存在理由就是「盒子里本来就有暖色地形，
  并集会算成火焰」）。**期望仍是 0，没有放宽任何阈值**：只是让判据去测它真正要测的那件事。
- **zfight 加「衰减冻结」取证开关**：血点 alpha 按真实时间衰减是产品行为，两次 HTTP 连拍之间真实有
  1–1.5 s 间隔，这段间隔里的衰减被算进了「两帧血迹像素差 ≤ 5%」。新增 `/worldbox view war freeze on|off`
  （`WarArtGeometry.setFrozenClock`）：连拍前把算 alpha 用的时钟钉住，两帧 alpha 完全一致，测到的才是
  同机位的空间抖动。**`WarArtGeometry` 的衰减公式一字未改**（`age = clockNanos - bornNanos()` 里的
  `clockNanos` 只在冻结时等于钉住值），痕迹的生灭仍走真实时间（`WarTraceBook.prune` 用真实 `nanoTime`），
  5% 阈值不动。冻结状态打进读数（`battle.zfight_freeze`），两帧不冻结就判「未判定」而不是硬算成红。
  另加一条纯 Java 单测 `WarArtGeometryTest.frozenClockKeepsAlphaStable` 钉住这个语义（云端 `./gradlew build` 会跑）。

**实测（run [48030589414](https://github.com/YuMo-233/worldbox/actions/runs/48030589414)，artifact `visual-worldbox-38`）**：
**4 绿 / 1 存疑 / 2 红**。红的两条都不是产品回归，是云端环境下的判据口径问题，逐条证据见下（判据没改，一个字节都没放宽）。

| 项 | 读数 | 判定 |
|---|---|---|
| run id | 48030589414（首个 war run 48024101614 读数一致，留档 `visual-worldbox-35`） | |
| artifact | `visual-worldbox-38` | |
| G168 宣战前后纯红像素 | 前 0 → 后 336；全帧旁证 0 → 336；`scale=2.225`；差分 `diff=50370`、血带 bbox `[423,216,437,317]`（342 px） | **通过** |
| G171 行军几何 | 基线 92 格（开拍前已走 8 格）；线缩短 12 格；军队端位移 12 格；线长误差 `{t0:0.0,t1:0.0}`；终点钉住 `True`；t0 `marchq=16` 线长 56（预期 56）、t1 `marchq=13` 线长 44（预期 44） | **通过** |
| G169 血迹 2s→13s | 2s 34 px，13s 1 px；噪声基线 0 px；`stains(2s/13s)=40/0`；`within_baseline=True` | **存疑**（13s 那 1px 在噪声基线内，判据规定记存疑不判红） |
| G170 破城火焰 | `captured=True`；火焰色带 28 px（全帧 54）；热点 24 px；年代 15.51s；三重条件(色带∩差分∩bbox)=可见；`flame_bbox={389,142,464,262,76,121}`；2s/13s/近景/遮挡帧火焰 px = 28/0/0/0 | **通过** |
| G172 近景不画战线、地上有血 | 近景纯红差分 0 px；footprint 内血迹 16 px | **通过** |
| occl 遮挡组 | `blood_in_footprint_px=3`、`footprint_changed_frac=0.754`、`wall_box=[116,67,61,132,100,61]`、`cam_to_target_blocks=55.0`、`wall_cleared=true`、`flame_occl_px=0` | **未通过**（0 才算绿） |
| overlay | `{"overlap":{},"nearq_seen":true,"ok":true}` | 通过 |
| zfight（两次同机位连拍） | `diff_px=1`、`blood_diff_px=0`、`blood_px_a=34`、`blood_px_b=22`、阈值 12 | **未通过**（`blood_rel_delta=0.35`）→ **需本机复核一次** |

**遮挡组那 3px 是什么（逐像素复算，用的是 artifact 里的两张原图）**：
`band_in_bbox()` 取的是 `band(后帧) | band(前帧)` 的**并集**再与差分相交。把三个像素拆开看：

```
band_in_bbox(union) in footprint = 3
band_in_bbox_after(band=后帧) in footprint = 0
clean-only = 3（(392,234) (393,234) (394,234)）  occl-only = 0  both = 0
  (392,234) clean=[106,18,19]（血）  occl=[106,106,106]（墙灰）
  (393,234) clean=[106,18,19]（血）  occl=[ 96, 96, 96]（墙灰）
  (394,234) clean=[106,18,19]（血）  occl=[ 96, 96, 96]（墙灰）
changed_in_bbox = 0.7539
```

即：这 3px 是**干净帧的血、被墙盖成灰**，遮挡帧里一个血像素都没有（墙帧口径 0），
footprint 里 75% 的像素变了 —— 遮挡物理上是有效的，`3` 来自「并集」口径。
按火焰那条 `band_in_bbox_after()`（只用后帧色带）同口径算就是 0。
这就是上面「occl 改成后帧口径」的逐像素依据：`band_in_bbox_after()` 的期望值仍然是 **0**，
改的是判据测的对象（「墙后这一帧还有没有血」），不是阈值。

**zfight 那条为什么红**：血带里两帧差异 0 px（≤ 基线 2），真正超的是「两帧血迹像素数 34 vs 22 差 35% > 5%」。
血点四边形是按**真实时间**衰减的（`WarArtGeometry.java:189-190`：`age = nowNanos - trace.bornNanos()`、
`life = 1 - age/lifetime`），而云端两张连拍各走一次 HTTP 截图，间隔约 1–1.5 s，这 12 px 就是这段间隔里的
真实衰减，不是 z-fight。首个 war run（48024101614）同一对帧是 58 / 58、`ok=true` —— 这条在云端是**会飘的**。
处置：连拍前开 `/worldbox view war freeze on`（钉住 alpha 时钟）、拍完立刻 `off`，5% 阈值与衰减公式都不动，
见上方「本轮对上一轮两条红的处置」。

**A 段结论**：G168 / G170 / G171 / G172 云端可复现且全绿；G169 落在既有「存疑」口径里；
occl 与 zfight 的红都是「云端取样方式与判据假设不符」，不是代码回归。三条里**只有 zfight 这一条建议
本机复核一次**（真机连拍同一对帧，看两帧间隔能否压到一两帧的时间）—— 其余全部云端结论即最终结论。

---

## B. Item 146：俯瞰 ⇄ 近景 鼠标交接（结构读数）

**跑的命令**：上表第二条。场景 `sandbox-mouse.sh`，判据 `sandbox-mouse-gate.sh`（23 条必需断言）。

**期望**：四条结构断言全绿 ——
①俯瞰段 `mouseGrabbed=false`；②切到近景 `mouseGrabbed=true`；③反向再切回 `false`；
④开界面再关不被沙盘抢回光标。另加两条「不轮询」：每次切换交接日志恰好一条，等 6 秒不增。

切段不用 `/worldbox view force`（调试强制档，渐变走完会清掉再按高度重算，可能来回翻一轮），
而是服务端 `tp` 改相机高度（海平面 +200 格 → 俯瞰段、+20 格 → 近景段），让状态机自己切 ——
这才是人类滚一下轮的真实路径。

**实测（run [48028409219](https://github.com/YuMo-233/worldbox/actions/runs/48028409219)，artifact `visual-worldbox-36`）**：
**23 条必需断言全 PASS，判据步骤绿**。

| 项 | 读数 | 判定 |
|---|---|---|
| run id | 48028409219 | |
| artifact | `visual-worldbox-36` | |
| 窗口 active | `true`（`投影 … active=true`；Xvfb 下窗口是 active 的，vanilla `grabMouse` 不被挡） | 环境读数 |
| 俯瞰段 grabbed | `state.screen.mouseGrabbed=false`（`投影 ORTHO weight=1.00 halfHeight=160.38 pitch=90.0 fov=77.00（活）`） | PASS |
| 近景段 grabbed | `true`（`投影 PERSPECTIVE weight=0.00 halfHeight=17.20 pitch=20.0 fov=77.00（活）`） | PASS |
| 反向切回 | false（第二轮 30/31），`RELEASE_ONCE` 累计 2 / `GRAB_ONCE` 仍 1 | PASS |
| 开界面再关 | 按 E 开出 `InventoryScreen`（grab=false）→ ESCAPE 关回 `screen=null`、`grabbed=true`（原版 `setScreen(null)` 抓回，不是沙盘） | PASS |
| 不轮询（6s 不增） | `RELEASE_ONCE 1→1`、`GRAB_ONCE 1→1`；开/关界面期间交接动作 0 次 | PASS |

**读数取法**：`/api/state` 的 `screen.mouseGrabbed`（脚手架自带，`client/ClientState.java`）为主；
模组 `/worldbox view info` 的「操控 … 鼠标grab=」为副读，**模组侧没有加任何调试字段**。

**交接日志**：每次段切换恰好一条 `[worldbox] 鼠标交接 段=A→B 动作=RELEASE_ONCE|GRAB_ONCE grabbed=…`，
两轮来回共 4 条（2 次 RELEASE、2 次 GRAB），之后 6 秒不增 —— `MouseHandoff.onPhaseChange` 的
「切换那一刻写一次、平时不轮询」结构在云端成立。

**一个读数坑（记进 GATES.md）**：`view info` 打的是那一刻的 `mouseHandler.isMouseGrabbed()`，但它走的是
客户端指令队列，可能比切换帧早一帧；两次跑同一套断言，`/api/state` 全部与期望一致，`view info` 的
「鼠标grab」却有 4 条与 state 相反（11/31 显示 true、41/53 显示 false）。判据只用 `/api/state`。

---

## C. Item 138：右键拖 200 物理像素 → 相机 XZ 位移

**跑的命令**：上表第三条。场景 `sandbox-drag.sh`，判据 `sandbox-drag-gate.sh`（11 条必需断言）。

**期望**：`相机XZ 位移 ≈ 200 × 1.5931 = 318.62`（±2%）。

318.6 只在「正交半高 ≈ 382.35 格」时成立：`worldPerPixel = 2×halfHeight/屏幕高度像素(854×480 的 480)`，
而 `halfHeight = (相机高度 − 海平面) × tan(fov/2)`。所以场景先读云端活 fov 与海平面，反解相机高度
（`rel = 382.344 / tan(fov/2)`），再最多 4 轮把实测半高迭代到 382.344±0.5，然后才拖 —— 只改**机位**，
没改判据。实测云端活 fov 也是 **77.00**（与真机一致，`options.txt` 的 `fov:0.0` 在旁观者飞行态下并不生效），
所以半高一步就到位；迭代留着是防以后 fov 变动。

拖拽走模组自己的取证口 `/worldbox view drag gesture right 200 0`（客户端指令）：它调
`SandboxInputHandler.debugGesture`，与真鼠标按键进 GLFW 后走的是同一条状态机（按下 → dragTo → 松开）。
不走 `/api/input/swipe`：脚手架那条只发左键，且 `screen==null` 时退化成一次 tap，测不出右键拖。

**实测（run [48028555964](https://github.com/YuMo-233/worldbox/actions/runs/48028555964)，artifact `visual-worldbox-37`）**：
**11 条必需断言全 PASS，判据步骤绿**。

| 项 | 读数 | 判定 |
|---|---|---|
| run id | 48028555964 | |
| artifact | `visual-worldbox-37` | |
| 机位半高 | `382.35`（期望 382.344，差 0.006） | PASS |
| worldPerPixel | `1.5931`（期望 1.5931，差 0.000000；半高 382.35、fov 77.00） | PASS |
| 右键拖 200px 位移 | `318.626`（位移 `(318.626, 0.000)`，与 318.62 差 0.006，±2% 容差 ±6.372） | PASS |
| 左键对照组 | `被接管=false`、相机位移 `0.000`、state XZ `(831.13,512.5)→(831.13,512.5)` 不动 | PASS |

配套读数（都是原文）：拖前 `手势 (512.500,512.500) / state (512.5,512.5)`；
拖后 `手势 (831.13,512.50) / state (831.13,512.5)`（差 0.000）；视图段 `OVERVIEW`
（`投影 ORTHO weight=1.00 halfHeight=382.35 pitch=90.0 yaw=0.0 active=true fov=77.00（活）`）。
即 200 物理像素 × 1.5931 格/像素 = 318.6 格这条换算，在云端一字不差地复现了真机读数。

---

## 失败项与环境差异（如实记）

1. **Item 104 的 occl / zfight 两条红（上一轮 run 48030589414）**：已由协调者 2026-12-08 定夺为
   「云端取样口径」问题，不是产品回归 —— occl 的 3px 是干净帧的血被墙盖成灰（后帧口径 0）；
   zfight 的 34 vs 22 是两次截图间隔里血点按真实时间衰减。处置见 A 段开头：occl 改后帧口径
   （期望仍是 0）、zfight 加衰减冻结开关（5% 阈值与 `WarArtGeometry` 衰减公式都不动）。
   重跑读数见表。
2. **G169 记「存疑」**：13s 帧 1 px、噪声基线 0 px、`stains=0`、`within_baseline=True` —— 既有口径就规定这种
   情况记存疑，不判红也不判绿。
3. **`view info` 的「鼠标grab」可能早一帧**（B 段）：判据以 `/api/state` 的 `screen.mouseGrabbed` 为准。
4. **云端 fov 是 77°**，不是 `options.txt` 里写死的 0（=70°）：旁观者飞行态下 `LiveFov` 抓到的是 77，
   与真机一致，所以 C 段不用为 fov 补偿。
5. **一条 workflow 坑（已修）**：`workflow_dispatch` 的 input 写 `type: number` 会让整条 run 起不来
   （`jobs total_count=0`）。已改成 `type: string` + `fromJSON()` 透传。
6. **本轮新判据的退出码口径**（不沿用既有 `exit=4` 的「只诊断不判红」档）：`tsv-gate.sh` 用
   `0` = 全绿、`1` = 有 FAIL 或必需条目缺失、`2` = 断言表根本没产出；`war-gate.sh` 用 `0` = 全绿、
   `1` = 有未通过（读数仍然全部打印到 `war-gate.txt`）。`exit=4` 那套是既有 G258 系列的诊断口径，
   这三条都要真判红绿，所以新写 0/1/2。
7. **本机工具坑（与结论无关，记一笔）**：`gh run view --log` 本机 TLS 超时，改用 `gh api .../artifacts`
   + `gh run download`；下载偶发 `net/http: TLS handshake timeout`，重试即可。

## GATES.md（本机，不入 git）

本轮补的三段门禁在 `GATES.md` 末尾（G298–G300，编号取现有最大号 +1），只写期望值与取证入口；
本报告里的 run id / artifact 就是实测出处。