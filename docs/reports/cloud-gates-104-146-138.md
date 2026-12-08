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
- B / C 两条 run 跑在 `e70ea29`；A 段两轮：口径修正前 `e70ea29`（48030589414），修正后 `c51ec27`（48062548058）
- 同一提交 `c51ec27` 的 Build & GameTest 也绿（run 48061786599）：冻结时钟那套 Java 改动编译通过、
  451 条单测（含新增 `WarArtGeometryTest.frozenClockKeepsAlphaStable`）全过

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

**实测（本轮 run [48062548058](https://github.com/YuMo-233/worldbox/actions/runs/48062548058)，artifact `visual-worldbox-40`，提交 `c51ec27`）**：
**7 绿 / 1 存疑 / 0 红**。判据步骤 exit=0，`war-gate.txt` 末行原文：`== 判定汇总：0 项未通过 ==`。
（口径修正前的上一轮 run 48030589414 / `visual-worldbox-38` 读数全部并列在下方「上一轮」列，便于对照。）

| 项 | 上一轮（并集口径 / 不冻结） | 本轮（后帧口径 / 冻结衰减） | 判定 |
|---|---|---|---|
| run id | 48030589414（首个 war run 48024101614，留档 `visual-worldbox-35`） | **48062548058**（提交 `c51ec27`） | |
| artifact | `visual-worldbox-38` | **`visual-worldbox-40`** | |
| G168 宣战前后纯红像素 | 前 0 → 后 336；`diff=50370`；血带 bbox `[423,216,437,317]`（342 px） | 前 0 → 后 336；全帧旁证 0 → 336；`scale=2.225`；`diff=45944`；血带 bbox `[423,216,437,317]`（342 px） | **通过** |
| G171 行军几何 | 基线 92 格、线缩短 12、军队端位移 12、误差 `{t0:0.0,t1:0.0}`、钉住 `True`、t0 56/56、t1 44/44 | 基线 92 格（开拍前已走 8 格）、线缩短 12、军队端位移 12、误差 `{t0:0.0,t1:0.0}`、钉住 `True`、t0 `marchq=16` 线长 56（预期 56）、t1 `marchq=13` 线长 44（预期 44） | **通过** |
| G169 血迹 2s→13s | 2s 34 px，13s 1 px；噪声基线 0 px；`stains(2s/13s)=40/0` | 2s **58 px**，13s 1 px；噪声基线 0 px；`stains(2s/13s)=40/0`；`within_baseline=True` | **存疑**（13s 那 1px 在噪声基线内，判据规定记存疑不判红） |
| G170 破城火焰 | 28 px（全帧 54）、热点 24 px、年代 15.51s | `captured=True`；28 px（全帧 55）、热点 24 px、年代 15.48s；三重条件(色带∩差分∩bbox)=可见；`flame_bbox={389,142,464,262,76,121}`；2s/13s/近景/遮挡 = 28/0/0/0 | **通过** |
| G172 近景不画战线、地上有血 | 近景纯红差分 0 px；footprint 血迹 16 px | 近景纯红差分 0 px；footprint 血迹 16 px | **通过** |
| occl 遮挡组 | `blood_in_footprint_px=3`（并集口径，3px 全来自干净帧） | **`blood_in_footprint_px=0`**、`footprint_changed_frac=0.754`、`wall_box=[116,67,61,132,100,61]`、`cam_to_target_blocks=55.0`、`wall_cleared=true`、`flame_occl_px=0` | **通过**（0 才算绿） |
| overlay | `{"overlap":{},"nearq_seen":true,"ok":true}` | 同左 | 通过 |
| zfight（两次同机位连拍） | `diff_px=1`、`blood_diff_px=0`、`blood_px_a=34`、`blood_px_b=22`、`blood_rel_delta=0.35`、阈值 12 → 红 | `frozen=true`；`diff_px=2`、`blood_diff_px=0`、**`blood_px_a=58`、`blood_px_b=58`**、`flame_diff_px=2`、阈值 12；`zfight8`：`thr=8`、`noise_baseline_px=3`、`blood_band_px=88`、`blood_rel_delta=0.0`、`ok=true` | **通过** |
| zfight 冻结开关取证 | （无此开关） | `{"frozen_at_s2":true,"frozen_at_s2b":true,"after_off":false,"cmd_on_ok":true,"cmd_off_ok":true}` | 通过 |

三处血读数字典（`war-gate.txt` 原文）：`bloodq {near_clean:0, fire:0, s2:0, s13:0, near:0}`、
`nearq {near_clean:0, fire:35, s2:35, s13:0, near:35}`、`flameq {near_clean:0, fire:10, s2:10, s13:0, near:10}`、
`capturedq {near_clean:0, fire:1, s2:1, s13:0, near:1}`、`marchq` 近景段全 0。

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
**本轮按后帧口径重拍（run 48062548058 / `visual-worldbox-40`）：`blood_in_footprint_px` 从 3 变 0，
`footprint_changed_frac` 仍是 0.754，`ok=true`** —— 与逐像素复算的预测一致。

**云端 vs 真机：遮挡组差异的可能来源**（真机那组 9px / `changed_frac=0.1` 是 `top=83` 的旧墙拍的，
见 `docs/reports/item104-war-visual-gates.md`；**已于 2026-12-08 用现脚本真机复拍闭环，读数见本节末**）：

| 变量 | 真机旧证据（红） | 本轮云端（绿） | 说明 |
|---|---|---|---|
| 墙顶 | 83（固定 `base+16`） | **100**（按视线交点算 `ceil(max(hits)+3)`） | 近景相机 y=99、pitch≈26.9°，视线越过墙平面 z=61 时仍有约 91 格高，83 的顶比视线低 6 格 ⇒ 墙只盖住 footprint 下缘。这是 9px / 0.1 的**唯一直因** |
| 机位 | 未留读数（旧证据图） | 近景 `(124,99,79.0) yaw=180 pitch=26.9`（`g104-run.txt` 原文），由 `probe_near_camera` 从 y=145 往下试「地形可见」后定 | 机位一变，按视线算出的墙顶就跟着变；固定 83 只在某一机位碰巧成立 |
| 视线/墙平面交点高度 | ≈91 格（越 83 顶 6 格） | `wall_box=[116,67,61,132,100,61]`（底 67、顶 100）、`cam_to_target_blocks=55.0`、墙厚 1 格、宽 ±8 格 | 交点按 `cam.y + t*(w_y - cam.y)` 逐条算，`t=(cam.z - cz)/(cam.z - w_z)`；相机到观察点 55 格、墙位于其中 35%（`min(18, len×0.35)`） |
| 世界/地形 | 旧世界（历史证据图） | 新世界 `_g104_war_1208_1245`，seed 12345 | 地形高度差会改近景相机落点与 pitch，进而改所需墙顶 |

结论：真机要闭环不是重算旧图，而是用现在的脚本**重跑一次遮挡组**（墙顶会自动按当次机位算出来）。
云端这轮 `wall_box` 顶刚好 100、`changed_frac=0.754`、后帧血 0，说明「按视线算顶」这条公式在这套机位上是对的；
真机那 9px / 0.1 是 83 矮墙的产物，不是渲染差异。

**真机复拍闭环（2026-12-08，worktree `melusine` @ `c51ec27`，客户端 port 25622，世界 `_g104_war_1208_2245`，seed 12345）**：
`python tools/g104_war_gates.py all --port 25622` EXIT=0，`wall_box=[116,67,61,132,100,61]`（顶 **100**，按当次机位自动算出）——
`blood_in_footprint_px=0`、`footprint_changed_frac=0.746`、`flame_occl_px=0`、`wall_cleared=true`，**绿**；
zfight 开冻结衰减 `blood_px_a=60` / `blood_px_b=60`、`blood_diff_px=0`、`blood_rel_delta=0.0`、`diff_px=2`（thr=12），**绿**；
G169 仍「存疑」（2s 60 px → 13s 1 px、噪声基线 2 px、`within_baseline=true`，未动阈值）。
即「9px / 0.1 是 83 矮墙的产物」在真机得到了直接验证：同一机位下墙顶抬到 100 后两条读数归零。
逐项读数（含机位、footprint、flame_box、world stamps）见 `docs/reports/item104-local-occl-zfight.md`。
血点四边形是按**真实时间**衰减的（`WarArtGeometry.java:189-190`：`age = nowNanos - trace.bornNanos()`、
`life = 1 - age/lifetime`），而云端两张连拍各走一次 HTTP 截图，间隔约 1–1.5 s，这 12 px 就是这段间隔里的
真实衰减，不是 z-fight。首个 war run（48024101614）同一对帧是 58 / 58、`ok=true` —— 这条在云端是**会飘的**。
处置：连拍前开 `/worldbox view war freeze on`（钉住 alpha 时钟）、拍完立刻 `off`，5% 阈值与衰减公式都不动，
见上方「本轮对上一轮两条红的处置」。
**本轮实测印证**：`zfight_freeze={"frozen_at_s2":true,"frozen_at_s2b":true,"after_off":false,
"cmd_on_ok":true,"cmd_off_ok":true}` —— 两帧都在冻结态拍的，读数 **58 vs 58（差 0，`blood_rel_delta=0.0`）**，
与首个 run 的 58/58 完全一致；红那条的 34/22 确实是两次 HTTP 之间的真实衰减。

**A 段结论**：**五组 + 遮挡组 + overlay + zfight 全绿，0 红**（`war-gate.txt`：`== 判定汇总：0 项未通过 ==`）；
G169 沿用既有「存疑」口径（13s 1px 在噪声基线 0px 内，判据本来就规定记存疑）。
上一轮两条红（occl 3px / zfight 34 vs 22）在协调者定夺的取样口径修正后归零，**阈值与判定常量一个字节都没动**。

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

**本机复拍（2026-12-08，worktree `melusine`，客户端 port 25622，世界 `cloud-drag138`，seed 20261206）**：
同一脚本 `ci/visual/scenario/worldbox/sandbox-drag.sh` **11/11 PASS** —— 半高 `382.35`（差 0.006）、
`worldPerPixel=1.5931`（差 0.000000）、右键拖 200 px 位移 `318.626`、左键 `被接管=false` 且位移 `0.000`。
读数原文见 `docs/debug_shots/item138/drag-assertions.tsv` 与 `readings-local.txt`；
即云端复现的真机读数，反过来在本机也同样成立，两端在 fov（77.00）与像素↔格换算上一致。

---

## 失败项与环境差异（如实记）

1. **Item 104 的 occl / zfight 两条红（上一轮 run 48030589414）—— 已在 `c51ec27` 重跑后归零**：
   协调者 2026-12-08 定夺为「云端取样口径」问题，不是产品回归 —— occl 的 3px 是干净帧的血被墙盖成灰
   （后帧口径 0）；zfight 的 34 vs 22 是两次截图间隔里血点按真实时间衰减。处置见 A 段开头：occl 改后帧口径
   （期望仍是 0）、zfight 加衰减冻结开关（5% 阈值与 `WarArtGeometry` 衰减公式都没动）。
   **本轮 run 48062548058 / `visual-worldbox-40`：occl 0 px、zfight 58/58（`blood_rel_delta=0.0`），全绿。**
   真机旧证据（`top=83` 矮墙的 9px / `changed_frac=0.1`）**已按现脚本真机复拍**：墙顶 100、
   `blood_in_footprint_px=0`、`footprint_changed_frac=0.746`，绿；差异来源与读数见 A 段「云端 vs 真机」小表与本节末，
   逐项见 `docs/reports/item104-local-occl-zfight.md`。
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