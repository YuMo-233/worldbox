# Item 188 同盟拼图云端证据（2026-12-10）

**结论**：同盟名牌的「盟友头像拼图」有云端画面证据，且证据量在**牌身内部的格子矩形**上——
同盟城首都牌 `盟友格 #1=1`、格矩形 `820,502,13,13`、整块落在牌身 `686,495,163x25` 里；
结盟前的同一座城 `#1=0`、无格矩形。同一块矩形上同盟帧 vs 对照帧
`changed_ratio 0.5289 / mean_abs 41.59`，同机位连拍噪声基线 `0.0 / 0.0`。
**五个判据阈值（`MIN_CHANGED=0.35`、`MIN_MEAN_ABS=8.0`、`MAX_DUP_CHANGED=0.10`、`MAX_DUP_MEAN=3.0`、`MIN_BAND_SIDE=8`）一个字节没改**；
改的是几何常量（跟着产品把格子从飘带外挪进牌身）与判据量法。

- 分支 `YuMo-233/item188-ally-mosaic`（从 master `851e0c8` 起，已 `git merge origin/master` = `a054ccb`，未合）
- 判绿 run [48570179686](https://github.com/YuMo-233/worldbox/actions/runs/48570179686)（head `750f317`，artifact `visual-worldbox-251`）
  - 该读数的取证代码与场景脚本在合并后**逐字节未变**（`git diff --name-only 3fd306c HEAD -- <本分支 9 个文件>` 为空），
    因此**未重跑云端**；master 后来的 `f292633` / `6e51516` / `84002f8` / `a054ccb` 只动
    `ci/visual/scenario/worldbox/ai-city-policy*.sh` 与 `docs/reports/ai-advisor-cloud.md`，
    与本分支 9 个文件零重叠（`git diff --name-only HEAD...origin/master` 已核），读数仍然成立。
- 历史 run：[48464321511](https://github.com/YuMo-233/worldbox/actions/runs/48464321511)（首跑，取证工具侧两条红）、
  [48466555557](https://github.com/YuMo-233/worldbox/actions/runs/48466555557)（旧几何下判绿，`0.5542 / 40.23`）、
  [48564211183](https://github.com/YuMo-233/worldbox/actions/runs/48564211183)（专用服被 MC watchdog 强杀，见 §7）

## 1. 为什么格子在牌身内（本轮的返工点）

旧实现把拼图条挂在**飘带下沿之外**（`ALLY_STRIP_TOP_PIXELS = PLATE_HEIGHT_PIXELS / 2F + 1F` = 11），
画是画出来了，但云端判据只能量「牌身矩形」和它外面的空地——等于没验到牌面里的东西。
本轮把条带垂直居中进牌身：

| 量 | 旧 | 新 | 依据 |
|---|---|---|---|
| `ALLY_STRIP_TOP_PIXELS` | `PLATE_HEIGHT_PIXELS / 2F + 1F` = 11（飘带外） | `-ALLY_CELL_SIZE_PIXELS / 2F` = −5 | 格高 10、牌高 20 ⇒ 带占 −5…+5，整条在牌身内 |
| 牌面宽 | 不含拼图带 | `bannerWidth(metrics, kind, allyCount)` 加 `allyStripPixels(allyCount)` | 格子和字不抢位置 |
| 文字右界 | `width − px(TIP + RIGHT_PAD)` | 再扣掉 `allyStrip` | 同上 |
| 格右沿 | `width − px(RIGHT_PAD) − n·pitch` | `width − px(ALLY_STRIP_RIGHT_EDGE + allyStrip)`，`ALLY_STRIP_RIGHT_EDGE = TIP + RIGHT_PAD = 12` | 飘带在 y=±半高处的右沿是 `半宽 − TIP`，格右沿在这条线内就不会压出斜边 |

源码：`src/main/java/com/yumo233/worldbox/client/ui/NameplateLayout.java:98`、
`NameplateTextLayout.java:49`（`ALLY_STRIP_RIGHT_EDGE`）、`:226`（三参 `bannerWidth`）、`:246`（`allyStripPixels`）、
`:348/:415`（`layout()` 里扣带宽并右对齐）、`NameplateRenderer.java` 的 `drawAvatars`（世界层画头像，同口径）。

**诊断行随之报设备像素矩形**：`NameplateRenderer` 的 `alliesRectSummary(...)` 输出 `盟友格矩形 #i=x,y,w,h`
（设备像素、与 `drawAvatars` 同一套偏移；有「+N」角标时让出一格）。这是判据唯一的量取入口——
判据不再自己猜坐标，只用诊断行给的矩形，再用几何公式反算一份做交叉校验（`--predicted`）。

牌面加宽的实测：`#1 城 693/495 149x25` → `#1 城 686/495 163x25`，宽 +14 设备像素
（= `ALLY_CELL_PIXELS` 11 牌面像素 × `SCREEN_SCALE` 1.25 = 13.75，取整 14），**中心不动**（Δ 0.0/0.0 px）。

## 2. 两次读数：旧产物判红、新产物判绿

同一份判据脚本、同一套阈值，分别喂旧 run 的图和本 run 的图（`VB_SKIP_PIP=1` 离线复跑）：

| 断言 | 旧产物（run 48466555557，格画在飘带外） | 新产物（run 48570179686，格画在牌身内） |
|---|---|---|
| ① 同盟帧首都牌盟友格数 | `1 ≥ 1` ✓ | `1 ≥ 1` ✓ |
| ② 对照帧（结盟前）格数 | `0` ✓ | `0` ✓ |
| ③a 诊断给格矩形 | **✗** 旧诊断只报格数、不报矩形 | ✓ `#1=820,502,13,13` |
| ③b 格 ⊂ 牌身 | **✗**（无矩形，退回量整块牌身） | ✓ `820,502,13,13 ⊂ 686,495,163x25` |
| ④ 两帧机位一致 | ✓ `521/102/759 俯仰14° 偏航76°` | ✓ 同 |
| ⑤ 两帧牌身中心一致 | ✓ Δ 0.0/0.0 | ✓ Δ 0.0/0.0 |
| ④b 格矩形像素差分 | **✗** 退出码 3：`pixels 4077, changed_px 0, changed_ratio 0.0, mean_abs 0.0` | ✓ 退出码 0：`pixels 225, changed_px 119, changed_ratio 0.5289, mean_abs 41.59, max_abs 214` |
| **verdict** | **RED**（退出码 1） | **GREEN**（退出码 0） |

旧产物判红要如实说明：**格子其实画出来了，只是画在飘带下沿之外**，牌身里那块矩形确实一点变化没有
（`changed_px 0`）。这正是把格子挪进牌身的原因——之前的绿是「牌外空地有像素差」，不是「牌面里有头像」。

噪声基线（新产物，同机位连拍 `02-ally-dup.png` vs `02-ally-on.png`）：`changed_px 0 / changed_ratio 0.0 / mean_abs 0.0 / max_abs 0`。
labels off 旁证（不算判）：`changed_ratio 0.0 / mean_abs 0.01` 与 `0.0112 / 1.05`。

## 3. 为什么必须两个真人玩家

拼图只在「盟友政体的 `playerUuid` 非空」时才画：`src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java`
的 `allyUuids(...)` 跳过 playerUuid 为空或空白的政体（AI 王国恒为空）。
`allyPolityIds` 来自 `SimSnapshot.alliesOf`（`view.stance(self, other) == ALLIANCE`），结盟对称 ⇒ 两边牌都出格。
所以：**AI 王国 + 结盟 ⇒ 一格都画不出来**，必须两个真人玩家。

## 4. 两个玩家怎么造、盟怎么结

基建复用主线 Item 122 的双人云端（PR #75 已合）：`runClient2`（Alex，`:25600`）、`runServerMp`（专用服，`:25601`）、
`prep-two-player.sh`、`two-player/server.properties`。`ci/visual/scenario/worldbox/prep-item188-ally.sh` 是薄壳
（调 `prep-two-player.sh`，再补窗口 1536×864 + `guiScale:1` + 专用服 `level-seed=20261206` + 减负，见 §7），**没有第二份 prep**。

流程（全部由 `ci/visual/scenario/worldbox/item188-ally.sh` 在专用服控制台执行，玩家不手打命令）：

| 步 | 命令 | 依据 |
|---|---|---|
| 1 | `worldbox enter`（两人，A 走界面直连、B 由 `--quickPlayMultiplayer` 自动进） | — |
| 2 | `worldbox setup three 20261206` → 从日志抠 3 组合法落点 | `SetupSites.planTriangle`，日志 `setup three 完成：seed … 3 城 …` |
| 3 | `worldbox game rule wildAiPolities 0` → `worldbox game start` | `start` 会把 mode 设回 `MANUAL`，才能落子 |
| 4 | `execute as Dev run worldbox game place 480 768` / `execute as Alex run … 1000 24` | `game place` 取 `source.getPlayer()`，控制台发会回「这条指令要玩家来执行」 |
| 5 | `worldbox sim tick 60` | 声望每天 +1，结盟门槛 `ALLIANCE_RENOWN_MIN=60`，无命令可直改 |
| 6 | `execute as Dev run worldbox diplo send ALLIANCE 2` → 抠 `信 #N` | `DiplomacyOffice.send` 要求声望 ≥ 60 |
| 7 | `execute as Alex run worldbox diplo respond <N> accept` | `accept` 内部 `sim.setStance(from,to,ALLIANCE)` |
| 8 | `worldbox diplo alliance list` | 控制台是 op，看全服 |

`diplo send/respond` 的 `selfPolity` 在控制台无实体时退全局单值 ⇒ 必须 `execute as <玩家>`。

本 run 实测回执（原文）：`diplo 回执（成功）：Dev 向 Alex 递了结盟信 #1`、
`diplo 回执（成功）：已结盟：联盟#1 Dev联盟 Lv1 成员[1, 2]（兵力上限+5 塔上限+0 护甲+0% 伤害+0% 单位等级+0）`、
`diplo：全服联盟（1 个）： 联盟 #1 Dev联盟 等级1（…） 成员 #1 Dev、#2 Alex`，第 1 次就成功。

## 5. 取景与冻结

- 相机：`worldbox travel city <id>` 量 y，机位 = 城坐标 **+40 / −10**、`yaw 76`、`pitch 14`；两次 `tp` 后 `expect_camera` 自证落点（容差 6）。
- 结盟前后**同一机位**：两帧诊断行都是 `相机 521/102/759 俯仰14° 偏航76°`，判据硬校验逐字段相等。
- 冻结：`doDaylightCycle/doWeatherCycle false`、`time set 6000`、`weather clear`、全员落定后 `worldbox sim speed 0`
  （世界时间在走时两帧差分噪声比信号大 5 倍，必须冻）。
- `guiScale:1` 让设备像素 = GUI 像素，诊断矩形可直接当设备像素用，不带来换算取整误差。
- 两帧牌面读数（原文）：`牌面 #0 城 791/355 144x26 #1 城 693/495 149x25 首`（对照）→
  `牌面 #0 城 784/355 158x26 #1 城 686/495 163x25 首`（同盟）。非首都的 `#0`（Alex 的城）也各 +14，符合预期。

## 6. 判据读数（`item188-ally-gate.sh`，全文在 artifact `item188-ally-gate.txt`）

```
【达标】① 同盟帧 首都牌盟友格数 = 1 ≥ 1
【达标】② 对照帧（结盟前） 首都牌盟友格数 = 0
【达标】④ 两帧机位一致：相机 521/102/759 俯仰14° 偏航76°
【达标】⑤ 两帧牌身中心一致（Δ中心 0.0/0.0 px ≤ 2/1；solo 149x25 → ally 163x25，加宽 14 px）
【达标】截图 1536×864（没有退化成小窗口）
【达标】③a 诊断行给出盟友格矩形 #1=820,502,13,13（设备像素）
【达标】③b 拼图格整块落在牌身里（格 820,502,13,13 ⊂ 牌 686,495,163x25）
【达标】④b 同盟帧 vs 对照帧 拼图格差异达标（≥0.35 / ≥8.0），且高于连拍噪声基线（退出码 0）

断言：①同盟格数≥1=✓ ②对照格数=0=✓ ③a有格矩形读数=✓ ③b格在牌身内=✓ ④机位一致=✓ ⑤牌身中心一致=✓ ④b像素差分=✓
verdict=GREEN
```

格矩形差分（`tools/item188_ally_band.py`，矩形 `820,502,13,13` = 225 设备像素）：

| 量 | 同盟帧 vs 对照帧 | 同机位连拍（噪声基线） | 阈值 |
|---|---|---|---|
| `changed_ratio` | 0.5289（119 px） | 0.0 | ≥ 0.35 |
| `mean_abs` | 41.59 | 0.0 | ≥ 8.0 |
| `max_abs` | 214 | 0 | — |

几何交叉校验：诊断给的 `820,502,13,13` 与按 `u = 高/20`、`右沿 = 牌宽/u/2 − 12`、`x0 = 中心 + (右沿 − 格数·11)·u`
反算的 `820,501,12,12` 一致（`check_rect_matches_predicted: true`，容 2 px）⇒ 诊断矩形与渲染器几何对得上，
量的就是画上去的那一格。格内像素形状（8×8 缩略，`#`/`+` = 与对照帧有差）：

```
........
...+++..
....+...
........
..#+.+#+
.+.+..+.
...+....
........
```

整块牌身（含头像带）`changed_ratio 0.6928 / mean_abs 77.54`，作为「格只是牌面变化的一部分」的对照。
6 张图全 1536×864、`nonblack=1.0000`（`png-stats.txt`）。

## 7. 那次红：专用服被 watchdog 强杀（不是结盟逻辑）

run 48564211183 在拍对照帧期间专用服死掉，之后所有指令回执都是空串、`sim tick 20` 等满 curl 240 秒超时。
`server.log` 原文：

```
[14:14:06] [Server Watchdog/ERROR] A single server tick took 60.00 seconds (should be max 0.05)
[14:14:06] [Server Watchdog/ERROR] Considering it to be crashed, server will forcibly shutdown.
```

认定是「4 核 runner 上两个软渲染客户端 + 4000 chunk 沙盘」把单 tick 拖过 60 秒的临界负载，不是产品逻辑。
两条减负（判据阈值零改动）：

1. `server.properties` 补 `max-tick-time=-1`（不再强杀）；
2. B 端（Alex）窗口 1536×864 → 480×270、`renderDistance/simulationDistance → 2`——B 端只当「登录着的第二个玩家」，
   画面不进任何证据图；判据看的是 A 端截图与诊断行，服端只是执行器。

同时场景新增 `srv_or_die`：指令回执为空即判定「服端没执行」，把 watchdog / `Stopping server` / 日志末尾原文写进 readings
后立刻退出，不再空转 3×240 秒。本 run 实测：`服端探活 OK；watchdog 警告数=0`、
`服端 watchdog 单 tick 超时警告数=0（关掉 max-tick-time 后应不再强杀）`，整轮 413.9 秒（构建 94.0 / 起客户端 24.8 / 拍图 265.4）。

## 8. 已知限制（实话）

- **拼图里的头像看起来都一样**：两个离线 UUID 都走 `ResidentSkin.texture` 的兜底 `DefaultPlayerSkin.getDefaultTexture()`，
  取的是同一张默认皮肤，没有按 UUID 分皮肤。**没有用调色/换贴图造「看着不一样」**。
  本轮只能证「格子在牌身内、位置和尺寸对、结盟才出现、不结盟不出现」，不能证「两个不同玩家画出不同头像」。
- 2 人局只有 1 个盟友 ⇒ 每块牌只画 1 格；**多格形态（`MAX_ALLY_CELLS=5`、超了画「+N」）没有云端取证**，只有单测覆盖
  （`NameplateTextLayoutTest` 的 `bannerWidthGrowsByAllyStrip` / `allyMosaicOverflowShowsBadge` / `allyMosaicNeverExceedsFiveSlots` /
  `allyMosaicSitsInsideBannerRightAligned` / `noAllyMosaicWithoutPlayerMembers`）。
- 云端是 Xvfb + llvmpipe 软件渲染，只代表结构不代表最终观感；人眼观感仍需本机。
- `worldbox travel city` 的落点 y 抠不到（`execute as <玩家>` 的反馈进玩家聊天、不进专用服日志）⇒ 相机 y 用默认值，
  机位正确性由 `expect_camera` 自证。
- 场景依赖主线的双人基建（PR #75 已合）。若将来 `prep-two-player.sh` 的目录/端口约定变了，本场景的 `srv()`（`:25601`）要跟着改。

## 9. 复跑

```bash
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item188-ally-mosaic \
  -f scene=worldbox/item188-ally -f seed=20261206 \
  -f prep_script=ci/visual/scenario/worldbox/prep-item188-ally.sh \
  -f gate_script=ci/visual/scenario/worldbox/item188-ally-gate.sh \
  -f timeout_minutes=90
```

单测/编译由该 workflow 的「构建调用方项目」步骤覆盖（`./gradlew build` 含 test；本机零 JVM）。

证据图（artifact 解包后）：
- 同盟城：`shots/02-ally-on.png`（`shots/02-ally-dup.png` 连拍、`02-ally-off.png` labels off）
- 对照城：`shots/01-solo-on.png`（结盟前同机位；`01-solo-dup.png`、`01-solo-off.png` 同理）
