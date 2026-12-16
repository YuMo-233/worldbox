# Item 295 视觉门禁（上帝面板 HUD）V1 修复报告

分支 `item295-god-panel-hud`。云端验收 run **[49775512336](https://github.com/YuMo-233/worldbox/actions/runs/49775512336)**（`visual.yml`，`scene=worldbox/item295`，`seed=20261206`，`lang=zh_cn`）。

## 结论

**V1~V5 五条全绿，`verdict=GREEN`。** V1 的「近景点必然失败的格 → 有回话 + 闪红」由云端实跑证实，不是判据自说自话。

## 真实命令与真实输出

```bash
gh workflow run visual.yml --ref item295-god-panel-hud -f scene=worldbox/item295 \
  -f seed=20261206 -f lang=zh_cn -f gate_script=ci/visual/scenario/worldbox/item295-gate.sh -f timeout_minutes=60
gh run download 49775512336 --dir build/item295-art5
python tools/item295_gate.py --readings build/item295-art5/visual-worldbox-656/worldbox/item295/item295-readings.txt \
  --shots build/item295-art5/visual-worldbox-656/worldbox/item295/shots
```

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

## V1 为什么之前红：根因

**不是产品没回话，是服务端队列被前面的重任务堵住了。** 旧场景在 V1 前先跑 `sculpt.raise`（抬地形），它分帧排了一堆列（日志 `地形排上队了…还剩 175 列，分帧继续`），排在后面的 `order.attack` 在 V1 的约 20 秒等待窗内**根本没被执行**：既没有服务端的 `god panel order.attack → ok=…`，也没有客户端 `[god-msg] bad=1` / `[god-fail]`，于是判据全空 → RED。

**修法（只动场景与判据，不改产品代码）**：V1 段**整体删掉抬地形**，直接切近景点快捷栏里排的 `order.attack`。该格在当前种子下**必然失败**，失败回执自己就会回来，不依赖任何排队前提。

## 证据行（product 自己打的，非判据合成）

```
[god-tap] x=455.0 y=464.0 full=false boxes=15 hit=god-slot-5          ← 近景、命中格取自实际这一下
god panel order.attack → ok=false 打不了：城 #1 驻军只有 2，少于出兵下限 5   ← 服务端确实失败
[god-msg] text=打不了：城_#1_驻军只有_2，少于出兵下限_5 bad=1 w=240.0 h=31.7 ← 客户端回话，bad=1
[god-fail] id=god-slot-5 ticks=50 found=true                         ← 闪红挂上
[god-fail] id=god-slot-5 ticks=0                                    ← 衰减后摘掉
```

失败文案的真实原因是「城 #1 驻军只有 2，少于出兵下限 5」，比场景注释原先写的「单国无别国城」更硬，注释已按实测口径改正（仅注释，不改行为）。

## 这次一起修的判据/场景缺陷

| 项 | 问题 | 修法 |
|---|---|---|
| V1 格号 | 旧判据写死 `god-slot-6`，场景也写死第 6 格 | 都从**实际那一下**的 `hit=god-slot-N` 取，场景从面板 dump 的 `ids=` **动态算** `order.attack` 的格号 |
| V1 近景判定 | 判据只认 `full=0`，Java 打的是 `full=false` | 判据接受 `full=(0|false)` |
| V3 读数 | `HUD-FONT` 每档只打一行，落在 `tail -1500` 的窄窗口外，427x240 档那行被挤掉 → 缺读数假红 | 场景新增 `log_wide`（`tail -8000`），`snap` 里 HUD-FONT 单独走 `log_wide` |
| V3 段落 | 判据从 427 档最后一行取，会拿到 `place.html`（恒 0） | 判据反向优先取含 `doc=worldbox/hud/panel.html` 的那一行 |
| V5 字号 | 判据比较 `13px`/`12px`，Java 打的是不带 `px` 的 `13`/`12` → 恒不成立 | 判据先 `rstrip("px")` 再比较 |

## 改了哪些文件

- `ci/visual/scenario/worldbox/item295.sh`：V1 去掉抬地形、动态取格号、`log_wide` + `snap` 抓 HUD-FONT、注释口径改正。
- `tools/item295_gate.py`：`check_v1` 按实际命中格取 `hid`、接受 `full=false`；`hud_font` 优先 panel.html；`check_v5` 去 `px`。

## 备注

- 产品侧 `GodPanel` 崩溃按钮可点（V2 相关）的修复在本次之前已提交，不回退。
- 本仓 `GATES.md` 已被 `79a23018` 移出 git，本门禁的真实命令与输出按项目规则记在此报告。
- 云端为软件渲染（Xvfb + Mesa llvmpipe），不代表最终画面；本门禁只读产品日志读数，不读像素。