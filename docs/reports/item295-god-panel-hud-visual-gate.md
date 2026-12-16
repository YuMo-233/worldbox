# Item 295 视觉门禁 V1 修复报告（合并 299 后变红）

分支 `item295-god-panel-hud`，验证 head `b1af9d62e65cc8f8c35348776e7eaf6043b586e6`。云端两轮验收（同一 head）：

- **Build & GameTest**：run [49868575215](https://github.com/YuMo-233/worldbox/actions/runs/49868575215)，`conclusion=success`；job `build` **153672572225**、`game-test` **153673555753**，均 success。
- **Visual（云端拍图）**：run [49869078852](https://github.com/YuMo-233/worldbox/actions/runs/49869078852)，`conclusion=success`；job `shot / visual-shot` **153674121453**。

## 结论

**V1~V5 五条全绿，`verdict=GREEN`，FAIL 计数 0。**

## 真实命令与真实输出

```bash
gh workflow run build.yml --ref item295-god-panel-hud
gh workflow run visual.yml --ref item295-god-panel-hud -f scene=worldbox/item295 \
  -f seed=20261206 -f lang=zh_cn -f gate_script=ci/visual/scenario/worldbox/item295-gate.sh
gh run download 49869078852 --dir build/item295-new
python tools/item295_gate.py \
  --readings build/item295-new/visual-worldbox-657/worldbox/item295/item295-readings.txt \
  --shots build/item295-new/visual-worldbox-657/worldbox/item295/shots
```

Build & GameTest 读数（两个 job 各自通过）：

```
[18:19:14] [Server thread/INFO] [minecraft/GameTestServer]: All 139 required tests passed :)
[18:19:14] [Server thread/INFO] [minecraft/GameTestServer]: ========= 139 GAME TESTS COMPLETE IN 5.242 min ======================
[18:40:20] [Server thread/INFO] [minecraft/GameTestServer]: All 139 required tests passed :)
[18:40:20] [Server thread/INFO] [minecraft/GameTestServer]: ========= 139 GAME TESTS COMPLETE IN 20.74 min ======================
BUILD SUCCESSFUL in 5m 37s / BUILD SUCCESSFUL in 20m 59s
```

`] FAIL ` 只匹配到场景里 `grep` 命令自身被 echo 出来的那一行，**不是测试失败输出**；两次 GameTest 结论均为 success，**FAIL 计数 = 0**。

Visual 读数：

```
V1 近景失败点击有回话+闪红：GREEN
  854x480：近景点中 god-slot-5（full=false），失败回话行有字 h=31.7，闪红挂上 ticks=50、ticks=0 摘掉，点前无该失败，两图在 → GREEN
  640x360：近景点中 god-slot-5（full=false），失败回话行有字 h=31.7，闪红挂上 ticks=50、ticks=0 摘掉，点前无该失败，两图在 → GREEN
V2 面板可折叠：GREEN
V3 藏行数按真实高度（非写死400）：GREEN（427x240 折 city=7/army=2）
V4 状态条 chip 不出界：GREEN
V5 HUD 字号独立档：GREEN（guiScale=2 时 640x360=13、427x240=12）
verdict=GREEN
```

## V1 变红的根因

合并 299（上帝面板开火/瞄准重构）后，**点快捷栏格不再直接执行动作**。`GodPanel.tap()` 只做「选中 → 瞄准」：命中 `god-slot-N` 时走 `activate(id)` → `GodAim.arm(kind)`，返回 `true` 但**不开火**；`id == null` 才落空，且 `lastActionId` 的赋值在空值检查之后，所以点空白世界点不会覆盖 `lastActionId`。

旧场景靠「第二下再点同一个格」等回执，299 下这第二下只是**重新 arm 一次**：服务端不发单、客户端不打 `[god-fail]`，V1 的四类读数（`[god-fail] ticks=50` / `ticks=0`、`[god-msg] bad=1`、闪红存在）全空 → RED。

## 修法

**只动场景与判据取值，不动产品代码，门禁三个阈值一字未改**（`bad=1`、`ticks=50`、`ticks=0`）。

V1 场景改为走 299 的真实开火路径：

1. 近景点一下快捷栏排的 `order.attack` 格 → 打印 `[god-tap] ... full=false hit=god-slot-N`，进瞄准态；
2. `/worldbox view force overview` 切俯瞰（`debugTapButton` 的手势门只放行 OVERVIEW 段）；
3. `/worldbox view aim cursor PX PY` 把注入光标钉到**避开 HUD 矩形的空白世界点**，再 `/worldbox view aim tap 0 PX PY` → 走 `GodAim.fire()` 那条射线发包；
4. 等 `[god-fail] id=god-slot-N ticks=0` 摘灯。

**失败与坐标无关**：服务端 `order.attack` 按选中的城 #1 驻军 < `ATTACK_MIN_STRENGTH=5` 判失败，坐标只决定射线是否打到地面。选点只是保证射线落地（候选点由 HUD 的 `RECT` 矩形排除法算出，不是挑必然成功的点）；发没发包由 `瞄准 落点=... 已发` 实测确认，不做假设。

判据 `tools/item295_gate.py` **只加了一段负对照注释，断言与阈值一字未动**：`bad=1`、`ticks=50`、`ticks=0`、`prev_fail`、`near`、`has_h`、`text`、出图七条全部原样。取格号仍走 `last(after, "[god-tap]")`——现在这条路径不会打 `[god-tap] hit=-`，所以最后一条就是进瞄准态那一下的槽位命中行；`[god-fail] id=<hid>` 与它同源同时序。以后若换别的开火路径开始打 `hit=-`，`near` 断言（`full=(0|false)` 且 `hid != "-"`）会判红而不是静默放过，方向是安全的。

## 证据行（product 自己打的，非判据合成）

```
[17:07:32] [god-tap] x=455.0 y=464.0 full=false boxes=15 hit=god-slot-5   ← 近景、命中格取自实际这一下
[17:07:33] [god-msg] text=- bad=0 w=172.0 h=15.9                        ← arm 后清空上一条回话
[17:07:37] [Server thread] god panel order.attack → ok=false 打不了：城 #1 驻军只有 2，少于出兵下限 5
[17:07:37] [Server thread] god panel order.attack 落点=(512,518) 来源=光标
[17:07:37] [god-fail] id=god-slot-5 ticks=50 found=true                 ← 闪红挂上
[17:07:37] [god-msg] text=打不了：城_#1_驻军只有_2，少于出兵下限_5 bad=1 w=240.0 h=31.7
[17:07:40] [god-fail] id=god-slot-5 ticks=0                             ← 衰减后摘掉
```

## 撤掉 295 的机制时，哪条断言会判红

门禁 V1 的读数彼此独立，撤掉哪条机制就由哪几条断言兜住：

- **撤掉失败回话**（`[god-msg] bad=1` 不打或不显示）：`bad=1`、`h>0`、`text` 非空且非 `-` 三条全判红。
- **撤掉闪红**（`FlashFail` 不打）：`fail_set`（`[god-fail] id=<hid> ticks=50 found=true`）与 `fail_done`（`[god-fail] id=<hid> ticks=0`）两条判红。
- **负对照**：判据已有现成的 `prev_fail` 断言——`before` 段（点前）不得出现该 `[god-fail]`。它证明闪红是**本次这一下**挂上的，不是上一轮遗留、也不是循环里上一次的残留。这条负对照保留，未删除、未放宽。

## 改了哪些文件

- `ci/visual/scenario/worldbox/item295.sh`：V1 第二下改为世界点开火（`aim cursor` + `aim tap`，含 HUD 矩形排除选点与发包确认），修正段落标签。
- `tools/item295_gate.py`：只加了 6 行负对照注释（写清撤掉回话/闪红分别由哪条断言判红），**断言与阈值一字未改**。
- `docs/reports/item295-god-panel-hud-visual-gate.md`：按 299 合并后的真实路径重写根因、修法与证据（旧版写的「第二下点格直接开火」已过时）。

## 备注

- 产品侧 `GodPanel` 崩溃按钮可点（V2 相关）的修复在本次之前已提交，不回退。
- 本仓 `GATES.md` 已被 `79a23018` 移出 git，本门禁的真实命令与输出按项目规则记在此报告。
- 云端为软件渲染（Xvfb + Mesa llvmpipe），不代表最终画面；本门禁只读产品日志读数，不读像素。
- 本机不跑 JVM：构建与测试一律交云端 workflow。
