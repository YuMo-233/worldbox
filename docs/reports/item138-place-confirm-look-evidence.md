# Item 138 收尾取证：放营地确认框观感 + 512 档 GameTest

- 工单：Item 138（沙盒操控第三轮）的收尾两条证据；阻塞它的 Item 160（事件日志与城市信息换位 + 接 OverlayBudget）已在 master。
- 范围：**只补证据，不改产品行为**。分支 `YuMo-233/item138-evidence`（PR [#77](https://github.com/YuMo-233/worldbox/pull/77)，base `master` —— 本仓库默认分支就是 `master`，没有 `main`）相对 origin/master（`274b978`）只动两个文件：
  `ci/visual/scenario/worldbox/place-confirm-look.sh`、`ci/visual/scenario/worldbox/place-look-gate.sh`；
  `git diff --name-only origin/master...HEAD | grep -E '^src/'` 无命中。
- 本机零 JVM：本轮所有拍图与 GameTest 全在云端（不占 mcgate，本机未起任何客户端）。

> **复测口径**：下文的 `#panel` 矩形、`panel off` 构造步骤与 PASS/FAIL 属于本次取证。左侧 `#panel` 已退役；`place-confirm-look.sh` 的 G-PCF-07 检查确认框与 `#eventlog`、右上 `#selpanel` 是否相交，不再先执行 `/worldbox ui panel off`。该开关只会隐藏右上面板。旧窄档交叠结果不能代替按实际日志顶边重新取数。

## 结论（一句话）

宽档（GUI 768×432）**22 PASS / 0 FAIL / 0 SKIP**：确认框既不被事件日志压住、也不被左上城市信息压住；提示行与说明行都不越框；名牌不被压、也不被整块盖住。
窄档（GUI 427×240）上 `#eventlog` 仍与确认框相交 —— 这是**视口档位的几何必然**（推导见 §4），不是本单或 Item 160 引入的回归，宽档已给出无交叠的实测。
512 档 GameTest 云端本来就跑，`105 GAME TESTS COMPLETE` / `All 105 required tests passed`，**配置一字未改**。

## 1. 云端读数：宽档（判据全绿）

- run **[48451385846](https://github.com/YuMo-233/worldbox/actions/runs/48451385846)**（head `6ae7295`，artifact `visual-worldbox-230`，conclusion success，judge exit 0）
- 命令：`gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item138-evidence -f scene=worldbox/place-confirm-look -f seed=20261206 -f gate_script=ci/visual/scenario/worldbox/place-look-gate.sh -f scenario_args=--wide`
- 窗口自证（`screen/state` 与放置读数行）：`{"width":768,"height":432,"scale":2.0,…}`、`gui=768x432 物理=1536x864 guiScale=2.00`、`视口：vw=768 vh=432`。
- 断言全文在 artifact 的 `place-look-assertions.txt`（22 条 PASS，无 FAIL/SKIP）。逐条原文摘要：

| 判据 | 原文读数 |
|---|---|
| 确认框 | `确认框 #place=(274.0,309.1,220.0,70.9)` |
| 提示 / 说明 | `提示 #place-hint=(280.0,313.1,208.0,22.0)`、`说明 #place-tip=(280.0,337.0,208.0,22.0)` |
| **G-PCF-07 `#eventlog`** | `#eventlog=(6.0,136.0,176.0,106.0)` / `#eventlog 与 #place 相交=0` / `PASS 确认框与 #eventlog 无交叠（不被压住） 实得=0 = 0` |
| **G-PCF-07 `#panel`** | `#panel=(6.0,26.0,176.0,106.0)` / `#panel 与 #place 相交=0` / `PASS 确认框与 #panel 无交叠（不被压住） 实得=0 = 0` |
| 底框与提示 | `PASS 底框宽 ≤ 视口宽−16 实得=220.0 <= 752.0`、`提示文本宽 ≤ 底框宽−4 实得=208.0 <= 216.0`、`提示左缘 280.0 >= 274.0`、`提示右缘 488.0 <= 494.0`、`提示下缘 335.1 <= 380.0` |
| 说明行不出框 | `说明文本宽 ≤ 底框宽−12 实得=208.0 <= 208.0`、`说明左缘 280.0 >= 274.0`、`说明右缘 488.0 <= 494.0`、`说明下缘 359.0 <= 380.0` |
| 名牌不被压 | `名牌块数=1（取数版里每块牌只出现一次）`、`名牌 云起城 矩形=(349.9,294.8,68.1,13.1) 与确认框相交=0`、`PASS G-PCF-04 名牌 云起城 不压确认框` |
| 名牌不被整块盖住 | `被确认框整块盖住的名牌数=0 / 1`、`PASS （G-PCF-04b）没有名牌被确认框整块盖住 实得=0 = 0` |
| 引擎提示 | `引擎提示形态=full（按 #ya-hud-panel 高判：22/52/104）`、`#ya-hud-panel=(10.0,302.0,320.0,104.0)`、`引擎提示与 #panel 无交叠 实得=0` |
| 像素带 | `提示带 读数：… band=34,772,612,30 … bg_ratio=0.8916 diff_ratio=0.1084`、`PASS 提示带 内底色 #0e1013 占比 ≥ 0.60 实得=0.8916 >= 0.60`、`PASS 提示带内与底色差>40 的像素数 ≥ 30 实得=1991 >= 30` |
| 交互不回归 | `PASS 确定后城数+1 实得=2 期望=2`、`PASS 确定后预览=否 实得=否 期望=否` |

几何核对（三条判据的答案）：
1. `#eventlog` 右缘 = 6 + 176 = **182 < 274**（确认框左缘），纵向 log 136..242 与框 309.1..380 也不重叠 → **不相交**。
2. `#panel` 下缘 = 26 + 106 = **132 < 309.1** → **不相交**（中间隔着整条事件日志，互不压住）。
3. 提示行（`#place-hint`）与说明行（`#place-tip`）四缘都在框内；名牌 `云起城` 下缘 294.8+13.1 = **307.9**，框上缘 309.1，**余量 1.2px** —— 不压框，但很贴（若名牌字号变大或框上移就会压上，属该帧机位的结果，不是余量充裕）。
4. 名牌与确认框**同屏可量**（本场景俯视机位 142 高、城在框正下方），所以第三条问题给的是实测值而非「拍不到」。

## 2. 云端读数：窄档对照（诚实记录，不作回归判据）

- run **[48449788927](https://github.com/YuMo-233/worldbox/actions/runs/48449788927)**（head `d545391`，artifact `visual-worldbox-229`，conclusion success；GUI 427×240、window 854×480、guiScale 2.00）
- 同帧 dump（`01:39:13`）：`#panel=(6.0,26.0,140.0,44.0)`、`#eventlog=(6.0,74.0,140.0,44.0)`、`#place=(103.5,86.1,220.0,70.9)`、`#place-hint=(109.5,90.1,208.0,22.0)`、`#place-tip=(109.5,114.0,208.0,22.0)`、`RECT-PLATE i=0 kind=1 name=云起城 x=179.4 y=160.9 w=68.1 h=13.1`
- 断言原文：
  - `#panel 与 #place 相交=0` → `PASS 确认框与 #panel 无交叠（不被压住） 实得=0 = 0`
  - `#eventlog=(6.0,74.0,140.0,44.0)` / `#eventlog 与 #place 相交=1` → `FAIL 确认框与 #eventlog 无交叠（不被压住） 实得=1 = 0`
  - `PASS G-PCF-04 名牌 云起城 不压确认框`（牌 160.9..174.0 在框下缘 157.0 之下 3.9px）、`（G-PCF-04b）… 实得=0 = 0`
  - `PASS 确定后城数+1 实得=2 期望=2`、`PASS 确定后预览=否 实得=否 期望=否`

与 Item 160 的关系：换位后 `#panel` 固定在 `left:6 / top:26`（`hud.css` `.wb-panel`）、`.wb-log` 顶边 = `calc(30px + var(--wb-ov-h))`，两者在窄档下分别是 140×44（预算窄档）与 140×44，位置分得开；窄档唯一的交叠来自**居中的确认框与贴左的事件日志在 427 宽下必然相撞**，与面板换位无关。

## 3. 为什么默认要跑宽档

云端默认 `options.txt`（`ci/visual/scenario/worldbox/options.txt`）是 `guiScale:0`（auto）+ 854×480，在软件渲染下 auto 落到 **GUI 427×240**，GUI 预算走「窄档」（事件日志 140×44）。只测这一档等于只测最坏档；真机 1920×1080@2 的 GUI 是 960 宽，走「主档」（176×106）。所以给场景加了 `--wide`：拷 `options-1536x864-scale2.txt` 到 run 目录、改 `config/fml.toml` 的 `earlyWindowWidth/Height`，`client.sh stop/start` 重启后重跑同一流程（重启前 `unset VB_XVFB_PID`，否则会把 Xvfb 一起杀掉）；`screen/state` 的 `width/height/scale` 是它生效的自证。

## 4. 相交的几何门槛（写进判据，供以后判读）

`#place` 左缘 = GUI 视口宽/2 − 110（`.wb-place` 的 `left:50%` + `width:220px` + `margin-left:-110px`）；事件日志贴左上，右缘 = 6 + 预算宽。
不相交 ⇔ `vw/2 − 110 ≥ 6 + 预算宽`：

| 覆盖层预算档 | 事件日志宽 | 需要 GUI 视口宽 | 对应窗口（guiScale 2） |
|---|---|---|---|
| 窄档 | 140 | ≥ **512** | 1024×576 |
| 紧凑档 | 176 | ≥ **584** | 1168×656 |
| 主档 | 176 | ≥ **584** | 1168×656 |

因此：云端 427 必相交（实测非回归）；宽档 768 不相交（实测）；真机 960 不相交。

## 5. 512 档 GameTest：跑成了，且不用改配置

`.github/workflows/build.yml` 的 `game-test` job **本来就有** `GameTest sandbox.size=512` 与 `GameTest sandbox.size=1024` 两步（`./gradlew runGameTestServer -Dsandbox.size=512 --console=plain 2>&1 | tee gametest-512.log`，8 分钟 jcmd 看门狗），尺寸走系统属性（`src/main/java/com/yumo233/worldbox/Config.java` `.defineInRange("sandbox.size", 1024, 128, 2048)`），**不读 `worldbox-common.toml`**。所以任务里说的「临时改配置再改回」不适用：仓库内没有该 toml（运行期生成），master 配置一字未动。

- build run **[48435369682](https://github.com/YuMo-233/worldbox/actions/runs/48435369682)**（head `bc12139`，conclusion success，无 artifact）。512 段原文：
  - `[worldbox] 沙盘边长由系统属性 -Dsandbox.size=512 指定，压过配置文件`（`src/main/java/com/yumo233/worldbox/sandbox/SandboxChunkManager.java` 的 `readConfiguredSize()` 命中系统属性时打）
  - `========= 105 GAME TESTS COMPLETE IN 1.316 min ======================`
  - `All 105 required tests passed :)`
  - `PASS 行数：70`
- 同 run 的 1024 段：`-Dsandbox.size=1024` 指定行、`105 GAME TESTS COMPLETE IN 2.306 min`、`All 105 required tests passed :)`、`PASS 行数：70`。
- **最终 head 复核**：PR #77 的 `Build & GameTest` 最后一次全绿 run 是 **[48455498786](https://github.com/YuMo-233/worldbox/actions/runs/48455498786)**（head `fd493c1`，build=success / game-test=success；日志抄本 `.tmp-item138/pr-ci-final.log`）：
  512 段 `[02:21:18] … -Dsandbox.size=512 指定，压过配置文件` → `[02:22:24] … 105 GAME TESTS COMPLETE IN 59.24 s` → `All 105 required tests passed :)` / `PASS 行数：70`；
  1024 段 `[02:22:37] … -Dsandbox.size=1024` → `[02:24:33] … 105 GAME TESTS COMPLETE IN 1.910 min` → `All 105 required tests passed :)` / `PASS 行数：70`。
  同一 PR 更早的 run [48453252507](https://github.com/YuMo-233/worldbox/actions/runs/48453252507)（head `6ae7295`）读数同款（1.274 min / 2.291 min）。此后分支上的提交只动 `docs/`。

## 6. 判据脚本这轮补了什么（都是取证侧，不进产品）

1. **取数收敛到同一帧**：`/worldbox ui rects` 每次连打好几版 dump、`wait_plates` 又反复喊，原来按「最后一条匹配行」取数会让 `#place` 与名牌出自不同帧（曾出现「名牌块数=2」的翻倍假读数、以及取到末版近景帧的 `Dev的城`）。现在先落 `place-look-rects-raw.txt`，再只保留**最后一版同时含 `#place` 矩形与名牌**的 dump 到 `place-look-rects.txt`。
2. **G-PCF-07**：确认框 vs `#eventlog` / `#panel` 相交判定，读不到矩形打 `SKIP` 并写明原因（不拿读不到冒充通过）。
3. **G-PCF-04b**：数「被确认框整块盖住的名牌」，断言 0。
4. **说明行 `#place-tip` 四条不出框判据**（原来只有提示行有）。
5. **选城改客户端投键 + 兜底**：`#panel` 有两道隐藏规则（`AuiHud.java:261 setSelectionPanelHidden(!hasSelection || snapshot.panel())`，即「选了才有」「右上 #selpanel 在场时让位」），要先 `/worldbox ui panel off` 再选中才上屏。云端 `mc.runCommand` 的回调只在 `sendSuccess` 时触发，`/worldbox ui select city:1` 回 `ok:false`（`command timed out after 10s`）**却实际生效**（`ui status` 回读 `selected=city:1`），所以先投 TAB（`/api/input/key` → `SandboxInputHandler.onKey` → `SimSelectPayload` 网络包），没中再退回 `ui select` 并用 `ui status` 回读确认。

## 7. 已知残留（不粉饰）

- **TAB 投键在观感场景里没选中**：回包 `{"ok":true,"key":"TAB","code":258,"mode":"keyboard","inputReady":true}`，但 `ui status` 仍是 `selected=none`。该场景点落点前客户端刚被 AUI 接管过输入（`screen` 状态与输入注入路径在场景里没法完全对齐 `onKey` 的守卫），这一点没再深挖——`#panel` 的读数最终由兜底路径拿到，判据本身不受影响；若以后要靠 TAB 做别的门禁，需要先查这条。
- 名牌余量 1.2px 属该帧机位结果，不是布局余量；换机位/换字号要重测。
- `#selpanel` 在宽档本帧没有矩形（`ui panel off` 后的预期态），只记读数不算判据。

## 8. 复现与产物

```sh
# 宽档（推荐，对应真机 GUI 960 档）
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item138-evidence \
  -f scene=worldbox/place-confirm-look -f seed=20261206 \
  -f gate_script=ci/visual/scenario/worldbox/place-look-gate.sh -f scenario_args=--wide
# 窄档对照（去掉 scenario_args）
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item138-evidence \
  -f scene=worldbox/place-confirm-look -f seed=20261206 \
  -f gate_script=ci/visual/scenario/worldbox/place-look-gate.sh
# 512 档 GameTest
gh workflow run build.yml -R YuMo-233/worldbox --ref YuMo-233/item138-evidence
```

- 宽档 artifact `visual-worldbox-230` → 本地 `.tmp-item138/visual7/worldbox/place-confirm-look/`（`place-look-assertions.txt`、`place-look-rects.txt`、`place-look-rects-raw.txt`、`place-look-plates.txt`、`client.log`、`png-stats.txt`、`shots/place-look-confirm.png`、`shots/place-look-confirmed.png`、`shots/place-look-house.png`）
- 窄档 artifact `visual-worldbox-229` → 本地 `.tmp-item138/visual6/worldbox/place-confirm-look/`
- 宽档三张图为 1536×864（`png-stats.txt`：`place-look-confirm.png nonblack=1.0000 brightness=83.83`、`place-look-confirmed.png nonblack=1.0000 brightness=73.09`、`place-look-house.png nonblack=0.9999 brightness=72.68`），云端软件渲染，最终观感仍以本机人眼为准。
