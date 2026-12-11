# Item 216 外交面板：附庸 / 宗主可见、目标行带状态、联盟不再 3 行

## 结论

外交面板能看见「我有几个附庸、他们叫什么」和「我归谁」，目标行带立场与兵力城数，联盟与停战不再被
3 行硬上限卡死。单测（`build` job）与云端画面（`visual.yml`）都绿，PR #96 保持 OPEN 等主人合。

「看得见」是**断言**出来的、不靠肉眼：854×480（GUI 缩放 2）下这两栏曾被面板底边裁在屏幕外，
数据读数全绿、图上没有。诊断行带几何，判据断言 `行y > 0 且 行y + 行高 <= 屏高`。

第一版过审被打回两处（`My overlord` 被列宽切成 `My overl**`；左栏空着没有「暂无」占位），
已修并补了对应判据；两处新断言都喂改前产物、都判红（见「改前对照」）。

## 与 #98 的分工：附庸块归 #98，本单只保留判据

master 上 PR #98（`diplo-fix`，items 208/209/214）自己实现了一套附庸功能：`vassal-self`、
`vassal-request`、`vassal-row-0..2`、`vassal-line-0..2`、`vassal-free-0..2`、`vassal.hint`、
`VASSAL_ROWS = 3`，以及 `DiplomacyViewPayload` 里的 `VassalView` / `overlord` / `vassals`。

本单原先也写了一套（`ui-suzerain` + `vassal-line-0..7` + `DiplomacyPanelModel`）。两套并存会撞车：
两边都 `setText("vassal-line-" + i)`，而 AUI 的 `getElementById` 只返回第一个匹配，两套会互相覆盖。
主人拍板「按 A 做」：**让 #98 的块赢，删掉本单重复的那套**。

具体动作：

- 删 `DiplomacyPanelModel.java` 及其单测（`DiplomacyPanelModelTest.java`）；
- 删 html 里本单那套顶部「我的宗主 / 我的附庸」块（`ui-suzerain`、`label-suzerain`、8 行 `vassal-line-*`）；
- `DiplomacyViewPayload` / `DiplomacyService` / `DiplomacyPayloadGameTest` 取 #98 的形态（`--theirs`）；
- **不动 #98 的 id、不改它的实现、不改它的测试**。

### 为什么把 #98 的块挪到面板顶部

#98 的块原本排在联盟、停战、目标列表**之后**。面板竖直预算只有 208 px（`top=8`、`max-h=208`），
四段栏目一压，`vassal-line-0` 落到 `y≈236`、屏高 240 —— 下沿越界，可见性断言和证据图都失去意义。

只改**位置**（紧跟状态条、两栏列表之前），markup / id / class / 结构一字未动，既保住 #98 的功能，
又让「附庸行可见」这条断言说的是真话。挪完几何 `宗主行y=73`、`附庸行y=88`，都在屏幕内。

### 判据怎么跟着换挂点（一条都没放松）

| 原断言 | 换挂点后 | 有没有放松 |
| --- | --- | --- |
| 标签完整性（含 `label-suzerain`） | 改挂到**剩下五栏**的标签：`label-inbox / label-outbox / label-alliances / label-truces / label-targets`（另含 title/vassals/compose/target/kind/note 共 11 条），每条 `渲染宽 <= 允许宽` 且 `截断=no` | 没有。判据从「按名字查一个标签」变成「逐条量宽」，比原来更严；**不用「文本含某词」判** |
| 空栏占位（inbox/outbox/alliance/truce/targets） | 五栏都要求 `行数=0` 时带 `空栏=暂无`，且**占位行盒里真有字**（墨点 ≥ 60） | 没有。多了像素级「字真画出来了」，光读文本不算数 |
| 附庸可见 | 改挂 #98 的 `vassal-line-0`：`行 y + 行高 <= 屏高`、`行 y > 0`、**行文本非空** | 没有。文本非空这条是本单新加的更严要求 |

阈值一个字节没动：`CHANGED_RATIO_MIN=0.35`、`MEAN_ABS_MIN=8.0`、`INK_MIN_PIXELS=60`、
`INK_CHANNEL_DIFF=40`。

## 合并时被回退的一处（云端判据当场抓到）

取 master 版 `DiplomacyService` 时，联盟一栏的过滤条件跟着回到了旧实现：
`if (!alliance.has(polityId) || ...) continue;` —— 只列「自己参与的」联盟。本单当初修的就是这个
（自己没入盟时整栏空着，玩家看不到世界格局；旧实现还有 3 行硬截断）。

云端判据第一次跑就报 `【红】联盟行数应 >= 4，实际：0`。改成列**全服**联盟、上限仍按
`ALLIANCE_LIMIT`（8 行），`polityId` 参数随之删掉。场景（seed 20261206）里 4 个联盟都不含甲，
改完全服视图正好 4 行 —— 断言由**数据**满足，不动阈值。

## 两处判断口径（读代码才知道的取舍）

1. **联盟栏列全服，不是「我参加的」**。`DiplomacyOffice.formAlliance` 遇到任一方已在盟里就并进去，
   一个王国同时只属于一个联盟 —— 「我的联盟」最多一行，3 行硬上限永远碰不到，item 216 说的
   「联盟一多就看不全」也就无从谈起。所以这一栏改成「天下有哪几家联盟」，与
   `/worldbox diplo alliance list` 给 op 的视图一致。
2. **备战（TENSION）归进「宣战」档**。界面只列六档（中立 / 宣战 / 停战 / 盟友 / 我是其宗主 /
   我为其附庸），备战属于「正在走向敌对」，不留成第七种。

## 验收 A：单测

`./gradlew build` → GitHub Actions `Build & GameTest` 的 **`build`** 与 **`game-test`** 两个 job。

- 合并后（head `c6d9173`）：run `48778630147`，`build` **success**、`game-test` **success**。
- 合并前（head `434d71c`）：run `48769782620`，两 job 均 **success**。
- 本机没起任何 JVM：build / test / runClient 全在 GitHub Actions。

## 验收 B：云端画面（最终 head `28e386d`）

```
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item216-diplo-panel \
  -f scene=worldbox/item216-diplo -f seed=20261206 \
  -f gate_script=ci/visual/scenario/worldbox/item216-diplo-gate.sh
```

`--ref` 不能省：不带它跑的是默认分支 `master`，那里没有 item216 的脚本，两步都以
`bash: ci/visual/scenario/worldbox/item216-diplo.sh: No such file or directory`（退出码 127）失败。

- run `48787330521`：**conclusion = success，`verdict=GREEN`**。

### 判据逐条读数

诊断行（`client.log` 最后一条）：

```
[diplo-panel] 附庸=乙国,丙国 宗主=- 目标行数=5 联盟行数=4 附庸行y=88 附庸行高=11 宗主行y=73 宗主行高=11 附庸文本=乙国_·_troops_0_·_cities_1_·_… 屏高=240
```

| 判据 | 要求 | 实测 | 结论 |
| --- | --- | --- | --- |
| 附庸栏含乙国 / 丙国 | 含 | `附庸=乙国,丙国` | ok |
| 宗主栏 | `-`（甲自己就是宗主） | `宗主=-` | ok |
| 目标行数 | = 5 | `5` | ok |
| 联盟行数 | ≥ 4 | `4` | ok |
| 附庸行可见 | y > 0 且 y + 行高 ≤ 屏高 | `y=88 行高=11 下沿=99 ≤ 240` | ok |
| 宗主行可见 | 同上 | `y=73 行高=11 下沿=84 ≤ 240` | ok |
| 附庸行文本非空 | 非空 | `乙国 · troops_0 · cities_1 · …` | ok |
| 面板矩形 `changed_ratio` | ≥ 0.35 | **0.940** | ok |
| 面板矩形 `mean_abs` | ≥ 8.0 | **64.16** | ok |

标签完整性（11 条全 `截断=no`）：

```
label-title     渲染宽=50.6  允许宽=393.0
label-vassals   渲染宽=35.8  允许宽=393.0
label-inbox     渲染宽=101.0 允许宽=192.5   ← 主人打回的「What others did to me」
label-outbox    渲染宽=89.4  允许宽=192.5
label-alliances 渲染宽=40.1  允许宽=192.5
label-truces    渲染宽=30.1  允许宽=192.5
label-targets   渲染宽=114.5 允许宽=393.0
label-compose   渲染宽=86.1  允许宽=393.0
label-target    渲染宽=11.0  允许宽=13.0
label-kind      渲染宽=33.6  允许宽=35.0
label-note      渲染宽=21.3  允许宽=23.0
```

空栏占位（`行数=0` 的栏必须带「暂无」，且占位行盒里真有字）：

```
[diplo-col] 栏=inbox  行数=0 空栏=暂无 y=149 行高=14 屏高=240 盒=30,298,385,28
[diplo-col] 栏=outbox 行数=0 空栏=暂无 y=149 行高=14 屏高=240 盒=431,298,385,28
[diplo-col] 栏=alliance 行数=4   [diplo-col] 栏=truce 行数=4   [diplo-col] 栏=targets 行数=5
墨点：inbox 262/10780 (2.4%)、outbox 262/10780 (2.4%)，均 ≥ 60
```

坐标都是 GUI 逻辑 px（854×480 在 GUI 缩放 2 下是 427×224 逻辑视口，`屏高=240` 是 AUI 报的视口高）。
面板矩形：GUI `8 8 411 224`，guiScale 2.0 → 物理 `16,16,822,448`。

### 证据图

`item216-diplo-proof-2x.png`：按面板自报坐标裁 `822×322`（从宗主行上方到**面板底**）再放大 2 倍 →
`1644×644`。一张图同时看清：**剩下五栏的标签都完整** + **空栏写了「暂无」** + **#98 的附庸行可见**。

artifact 内（`gh run download 48787330521`）：`ci-visual-out/worldbox/item216-diplo/shots/`
（`item216-diplo-panel.png` 275711 字节、`-closed.png` 295872 字节、`-proof-2x.png` 497432 字节、
`-rect.tsv`）。本机副本在 `docs/debug_shots/`（该目录 gitignore，不入库）。**图只存盘，未回看。**

### 跑这一轮踩到的三处（已修）

1. 造局必须 `/execute as @a at @s run worldbox setup diplo <seed>` —— `setup diplo` 要把**执行者**
   绑到宗主「甲」，控制台没有玩家身份，绑不上面板就是空的。
2. 诊断行的宗主记号必须**语言无关**：独立国打 `-`，否则打宗主名字。云端默认 `en_us`，
   若打译文会出 `宗主=Independent` 而判据按 `-` 断言 → 假红。（判据没动，改的是诊断行不该带译文。）
3. 裁证据图那步要自己装 Pillow：场景步骤与判据步骤是两个 shell，Pillow 不继承，缺了会
   `ModuleNotFoundError`。已改成裁图前 `import PIL` 探一下、缺了装 `pillow==13.0.0`，
   并把 python 的 stdout/stderr 收进读数、非零退出码打红。

## 验收 C：改前对照（同一份判据、只换输入，六例都必须红）

「在改前分支上跑一遍本场景」走不通：造局靠本次新增的 `/worldbox setup diplo`，改前代码没有这条指令，
判红是因为世界没造出来，不是因为它要证明的事。所以对照改为喂**改前形态的产物**。

脚本 `ci/visual/scenario/worldbox/item216-diplo-gate-before.sh`，run `48787346555`：
**conclusion = success**（对照脚本自判绿 = 六例都被判红）。

| 对照 | 喂什么 | 判据原文 |
| --- | --- | --- |
| ① 旧面板不打印诊断行 | 没有 `[diplo-panel]` | `【红】日志里没有 [diplo-panel] 诊断行` → `verdict=RED` |
| ② 联盟 3 行 + 面板空白 | `联盟行数=3`、附庸 `-`、无几何 | `【红】联盟行数应 >= 4，实际：3` / `【红】附庸行 vassal-line-0 没有文本（拿到：空）` → `verdict=RED` |
| ③ 数据全对但附庸栏被裁 | `附庸行y=236 行高=9 屏高=240` | `【红】附庸栏第一行 被裁在屏幕外（下沿=245 > 屏高=240）` → `verdict=RED` |
| ④ 上一版全部产物 | 无标签几何、无空栏读数、无附庸文本 | `【红】日志里没有 [diplo-label] 几何读数` / `【红】日志里没有 [diplo-col] 栏位读数` / `【红】没有可裁的空栏占位盒` → `verdict=RED` |
| ⑤ 上一版真实列宽 | 列宽 40px vs `label-inbox` 实测 101.0px，其余全合规 | `【红】label-inbox 被截断（渲染宽=101.0 > 允许宽=40.0，截断=yes）` → `verdict=RED`（**只有这一条红**） |
| ⑥ 附庸块是空壳 | 其余全对，只把附庸行喂成 `-` | `【红】附庸行 vassal-line-0 没有文本（拿到：-），这块可能是空壳` → `verdict=RED` |

⑤ 只红在标签那条、⑥ 只红在空壳那条，才证明得了新断言真在拦对应问题，而不是靠别的 red 蒙对。
为让 ⑤ 只红一处，伪造帧改成「面板矩形填色 + 占位盒里画一排浅色点当字」，像素差分与墨水两条判据都能过。

## 交付状态

- 分支 `YuMo-233/item216-diplo-panel`，head `28e386d`；PR <https://github.com/YuMo-233/worldbox/pull/96> **保持 OPEN**。
- `Build & GameTest`（head `c6d9173`）：run `48778630147`，`build` / `game-test` 均 **success**。
- 云端判据（head `28e386d`）：run `48787330521` **GREEN**；改前对照 run `48787346555` 六例全红。
- 合并等主人拍板；本机没起任何 JVM。
