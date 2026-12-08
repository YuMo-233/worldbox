# Item 104 本机复拍：遮挡（occl）/ 贴面（zfight）/ G169 血迹残留

## 0. 本轮事实卡

| 项 | 值 |
|---|---|
| 工作区 | `C:\Users\Administrator\orca\workspaces\小游戏mod\melusine`（branch `YuMo-233/item104-138-local-reshoot`，已 `git reset --hard origin/YuMo-233/cloud-gates-3`，commit `c51ec27`） |
| 构建 | `./gradlew build -x test` → BUILD SUCCESSFUL（36s），`build/libs/worldbox-1.0.0.jar` 1,116,836B；yumoai 1.1.4 |
| 世界 | `_g104_war_1208_2245`，seed 12345，截图 `docs/debug_shots/war/gates/`（18 张 PNG，854×480） |
| 客户端 | 端口 25622，pid 13972，`runClient` 起 2026-12-08 22:45:19；整轮 `tools/g104_war_gates.py all --port 25622` 22:45:19→22:46:53（EXIT=0） |
| 判据脚本 | `tools/g104_war_gates.py`（SHOT_DIR/LOG 默认指本工区） |
| 读数留档 | `docs/debug_shots/war/gates/readings-local2.json` |

结论一句话：**occl 转绿（新墙 top=100，0px / 74.6%），zfight 转绿，G169 仍写「存疑」（按现判据，不改判据）。**

---

## 1. 遮挡组（G104 occl）——由红转绿

判据（`tools/g104_war_gates.py:1841-1858`，未改）：墙立起的那一帧，战场方框内
`blood_in_footprint_px == 0`（血从墙里透出来=红）且 `footprint_changed_frac >= 0.3`（墙真的盖到了这块画面）。
遮挡组**用后帧色带口径**（`band_in_bbox_after`，取墙帧的干净色带，不用干净帧∪墙帧并集），所以「干净帧本来就有的血」不算「透出来」。

本轮读数（`readings-local2.json` → `measured.battle.occl`）：

```json
{"blood_in_footprint_px": 0, "cam_to_target_blocks": 55.0, "footprint_changed_frac": 0.746, "ok": true,
 "wall_box": [116, 67, 61, 132, 100, 61], "wall_cleared": true}
```

- `wall_box = [116, 67, 61, 132, 100, 61]`：左/下/上/右/顶/底像素框，**top=100**（=旧墙 83 + 17，动态 top 按视线交点取整 +3 生效）。
- `footprint`（战场方框，城中心 ±14 格）：`{x0:342, y0:220, x1:511, y1:287, w:170, h:68}`。
- 机位：overview `x74 y200 z24 yaw0 pitch90`（`state.camera.overview`）；前线城 cid4 名「前线城」，中心 `(124,24)`，离城 100.0 格。

与上一轮本机红读数对比：

| 轮次 | 墙 top | `blood_in_footprint_px` | `footprint_changed_frac` | 判定 |
|---|---|---|---|---|
| 上一轮（旧墙 top=83） | 83 | **9** | **0.1** | 红 |
| 本轮（新墙 top=100） | 100 | **0** | **0.746** | 绿 |

截图：`docs/debug_shots/war/gates/g-occl.png`（墙帧）、`g-occl.png` 同目录 `g172-near.png`（近景对照）。

## 2. 贴面组（zfight，冻结衰减开关）

流程：`/worldbox view war freeze on` → 同机位连拍两帧（间隔 <3s）→ `freeze off`（`tools/g104_war_gates.py:1271-1283`，命令回执 `zfight_freeze`）。

```json
"zfight": {"blood_diff_px": 0, "blood_px_a": 60, "blood_px_b": 60, "diff_px": 2, "flame_diff_px": 2, "frozen": true, "thr": 12}
"zfight_freeze": {"after_off": false, "cmd_off_ok": true, "cmd_on_ok": true, "frozen_at_s2": true, "frozen_at_s2b": true}
```

- 判据 `diff_px <= thr(12)`：实测 `diff_px=2`（<12），**绿**。
- 冻结开关命令两次都回执成功（`cmd_on_ok/cmd_off_ok`、`frozen_at_s2/s2b` 均 true），`after_off=false` 表示关掉后画面仍在同一冻结时钟下（同机位、无模拟推进）。
- 血迹 60px（2s 帧）在两帧间完全不动（`blood_diff_px=0`），说明「冻结衰减」确实把血迹像素钉住了，不是渲染噪声。
- 截图：`g169-2s.png` / `g169-2s-b.png`（两帧连拍）。

## 3. G169 血迹 2s→13s 残留——仍写「存疑」

按现判据（不改判据）报原文：

```json
"blood_2s_px": 60, "blood_2s_b_px": 60, "blood_13s_px": 1, "blood_13s_b_px": 1
"blood_2s_in_footprint_px": 42, "blood_13s_in_footprint_px": 1, "blood_13s_b_in_footprint_px": 1
"g169_noise": {"baseline_blood_band_px": 31, "baseline_blood_diff_px": 0, "baseline_diff_px": 2,
 "err_vs_clean_a_px": 1, "err_vs_clean_b_px": 1, "footprint_13s_b_px": 1, "footprint_13s_px": 1,
 "static_same_px": true, "thr": 8, "within_baseline": true}
"timing_s": {"fire": 2.92, "s2": 3.16, "s13": 13.18}, "captured_age_s": 14.95
```

判据逻辑（`tools/g104_war_gates.py:1780-1820`）：13s 帧的血迹像素若不超过两帧自身差异（2px），且两帧血迹色带位置完全一致（`blood_diff_px=0`）、sim 侧 stains=0，则判「在噪声基线内」。
本轮：2s 帧 60px 血迹（战场方框内 42px）在 13s 后降到 1px 全帧/1px 方框内，sim 侧 stains 从 40 归零（`stains: {fire:40, s2:40, s13:0, near:40, near_clean:0}`），但残 1px 与基线 2px 同量级，且位置不在血迹色带的运动轨迹里（`static_same_px=true`、`footprint_13s_px=1`）。
**结论：存疑（13s 血迹像素在噪声基线内：1px，基线 2px）——按任务要求如实写「存疑」，不硬写成通过，也不改判据阈值。**

## 4. 同轮其它读数（供比对，不改判据）

```json
"flame_box": {"x0": 389, "y0": 142, "x1": 464, "y1": 262, "w": 76, "h": 121}
"flame_px": 28, "flame_hot_px": 24, "flame_2s_px": 28, "flame_13s_px": 0, "flame_near_px": 5
"flame_full_px": 51, "flame_occl_px": 0
"near_blood_px": 16, "near_frontline_diff_px": 0, "near_frontline_abs_px": 3
"overlay": {"nearq_seen": true, "ok": true, "overlap": {}}
"nearq": {"fire": 35, "s2": 35, "s13": 0, "near": 35, "near_clean": 0}
"bloodq": {"fire": 0, "s2": 0, "s13": 0, "near": 0, "near_clean": 0}
"stains": {"fire": 40, "s2": 40, "s13": 0, "near": 40, "near_clean": 0}
"flameq": {"fire": 10, "s2": 10, "s13": 0, "near": 10, "near_clean": 0}
"nearq": ... 见上
```

`verdicts` 原文：`{"g169":"存疑（13s 血迹像素在噪声基线内：1px，基线 2px）","g170":"通过","g172":"通过","occl":"通过","overlay":"通过","zfight":"通过"}`。
火焰遮挡组 `flame_occl_px=0`（绿），但 `flame_13s_px=0` 也受同一冻结开关影响，未作为独立判据。

---

## 5. Item 138（C 节结构读数 + 四张观感帧）

本轮补拍：客户端端口 25622（pid 43288，23:16 起），世界 `cloud-drag138`（`sandbox-drag.sh` 建，seed 20261206），2026-12-08 23:20–23:28。读数全文 `docs/debug_shots/item138/readings-local.txt`，断言原文 `docs/debug_shots/item138/drag-assertions.tsv`。

### 5.1 C 节四条结构读数（11/11 PASS）

| 项 | 期望 | 实测 | 结果 |
|---|---|---|---|
| 机位半高 halfHeight | 382.344 ±0.5 | 382.35（差 0.006） | PASS |
| worldPerPixel | 1.5931（差 ≤0.002） | 1.5931（差 0.000000） | PASS |
| 右键拖 200 物理像素 → 相机 XZ 位移 | 318.62 ±2%（±6.372） | 318.626，位移=(318.626,0.000)，被接管=true | PASS |
| 左键拖同量对照 | 被接管=false 且位移=0 | 被接管=false，位移=(0.000,0.000)，state XZ 不动 | PASS |

环境前置：`fov=77.00 active=false sea=66.000`，`视角段=OVERVIEW`，`投影 ORTHO weight=1.00 halfHeight=382.35 pitch=90.0 yaw=0.0`。拖前/拖后 state 与手势坐标互证（512.5,512.5 → 831.13,512.5）。

三张图（`docs/debug_shots/item138/`）：
- `local-01-halfheight-start.png` 128185B —— tp(512.500,545.060,512.500) yaw0 pitch90 → 相机 512.5/546.68/512.5，halfHeight=382.35
- `local-02-after-right-drag.png` 126532B —— 右键拖后相机 (512.500,512.500)→(831.125,512.500)，位移 318.625，被接管=true
- `local-03-left-control.png` 126532B —— 左键拖：被接管=false，相机不动

### 5.2 四张观感帧（不算判据）

| 文件 | 机位 | 读数 |
|---|---|---|
| `look-01-sandbox-near-baseline.png` 653175B | tp(513.000,118.000,566.000) yaw180 pitch38 | 相机高度=119.62 离海平面=53.62，PERSPECTIVE halfHeight=42.65，NEAR；名牌诊断 牌子3→候选2→本帧画1 |
| `look-02-placement-confirm.png` 132326B | 半高机位（相机 546.68）；`view place click 444 444` 后 | 预览=是 合法=是；确定rect=(163.5,170.0,44.0,14.0) 取消rect=(219.5,170.0,44.0,14.0) gui=427x240 物理=854x480 |
| ~~`look-03-placement-done.png`~~ **废图，作废** | 同上；`view place confirm` 后 | 日志回执「放置确认 落点=(444,444) 已发包」，但**图上是「不可建立：超出沙盘」、顶栏仍 3 城**，与回执矛盾 ⇒ 该帧不能当"落地成功"证据。重拍改云端，本机按新硬规矩不再拍 |
| `look-04-city-nameplate.png` 481254B | tp(513.000,96.000,533.000) yaw180 pitch14 | 相机高度=97.62 离海平面=31.62，PERSPECTIVE halfHeight=25.15；名牌诊断 牌子3→候选1→本帧画1 |

备注：`look-01` 里选点网格高亮仍在（`放置 选点=是`）——客户端执行 server 命令 `/worldbox setup go` 回 `Incorrect argument for command`（无权限），关不掉网格；但该帧没有开放置预览（确定/取消 rect=(无)），名牌与 HUD 正常。

`look-03` 作废原因与已查到的根因线索：那一局先跑过 `/worldbox setup start`（清空世界），随后又混用 `setup three`；`SetupService.start()` 换了 `SandboxSim`，而客户端手里的 `SetupGridPayload` 还是上一局的（`SetupClientState.grid` 只在收到新 payload 时替换），栅格 `size` 与实际棋盘不一致 ⇒ 服务端 `SetupSites.classify` 判 OUT_OF_BOUNDS 打出「不可建立：超出沙盘」。同批次对照：不复用旧世界、直接 `create` + `worldbox enter` 得到 `cities=3` 的那一局，`suggestSpot()` 给 `(444,444)` 且 `view place click 444 444` 回 `合法=是`，说明落点本身没出界。重拍须用**新建世界后不做 setup start**的干净局，并核对确认后顶栏部落数真 +1。

### 5.3 过程坑（流程级，供下次）

`sandbox-drag.sh` 首次跑挂在 `00-view-info`：`run/logs/latest.log` 是 GBK，脚本用 UTF-8 中文 pattern grep 必空。修法（不改共享脚本）：`tail -n 0 -f run/logs/latest.log | iconv -f GBK -t UTF-8 -c >> build/latest-utf8.log`，再 `VB_RUN_LOG=$PWD/build/latest-utf8.log`。另 Windows 商店版 `python3` 是 stub（返回码 49），需 `PATH="$PWD/build/shims:$PATH"`。

**未采集项（本机已按硬规矩停拍，随重拍一起改云端）**：`#eventlog` / `#selpanel` / 确认框的 `rectDebug`（x/y/w/h）。正规入口是客户端命令 `/worldbox ui rects`（`AuiHud.printRects`，`RECT-BEGIN` + `RECT doc=... el=... x=... y=... w=... h=...`，坐标一位小数、gui 系），`rootIds` 里 `worldbox/hud/eventlog.html→eventlog`、`worldbox/hud/panel.html→selpanel`；放置确认框读数用 `view place info` 的「放置按钮 来源=... 确定rect=... 取消rect=...」一行。云上脚本照这两个入口取即可，本机不再起客户端。

