# Item 216 外交面板：附庸 / 宗主可见、目标行带状态、联盟不再 3 行

## 结论

外交面板现在能看见「我有几个附庸、他们叫什么」和「我归谁」，目标行带立场与兵力城数，联盟与停战
不再被 3 行硬上限卡死。单测（`build` job）与云端画面（`visual.yml`）都绿。

「看得见」这件事是**断言**出来的、不是靠肉眼：854×480（GUI 缩放 2）下这两栏曾被面板底边裁在
屏幕外，数据读数全绿、图上没有。现在诊断行带几何，判据断言 `行y > 0 且 行y + 行高 <= 屏高`，
改前形态（`y=236 行高=9 屏高=240`）会被判红。

第一版过审时被主人打回两处，已修并补了对应判据（见下面「打回后的两处修复」）：
`My overlord` 被列宽切成 `My overl**`、左栏空着没有「暂无」占位。

## 改了哪些文件

### 新增

| 文件 | 作用 |
| --- | --- |
| `src/main/java/com/yumo233/worldbox/sim/DiplomacyPanelModel.java` | 面板数据模型：把沙盘 + 外交台账折成「我的附庸 / 我的宗主 / 目标（含立场）/ 联盟 / 停战」几组行。纯 Java，不碰 `net.minecraft` |
| `src/test/java/com/yumo233/worldbox/client/ui/DiplomacyPanelModelTest.java` | 单测：造 A 宗主 / B、C 附庸 / D 交战 / E 为 F 附庸的世界，断言四件事 |
| `ci/visual/scenario/worldbox/prep-item216-diplo.sh` | 场景准备：复用 `prep-yumoai.sh` 的版本口径发布 yumoai |
| `ci/visual/scenario/worldbox/item216-diplo.sh` | 场景：建世界 → `setup diplo` → 开面板 → 截基线帧与面板帧 → 量面板矩形 |
| `ci/visual/scenario/worldbox/item216-diplo-gate.sh` | 判据薄壳：读诊断行 + 面板矩形像素差分，输出 `verdict=GREEN/RED` |
| `ci/visual/scenario/worldbox/item216-diplo-gate-before.sh` | 对照：把「改前形态」的产物喂同一套判据，必须判红 |

### 修改

| 文件 | 改动 |
| --- | --- |
| `client/ui/DiplomacyScreen.java` | 附庸/联盟/停战行池 3 → 8；加「我的宗主」「我的附庸」两栏的填充；目标行补立场/兵力/城数/「已被 X 附庸」；每次真正重画打一行 `[diplo-panel]` 诊断；诊断行带可见性几何（附庸行 y/行高、宗主行 y/行高、屏高） |
| `src/main/resources/worldbox/pages/hud/diplomacy.html` | 加 `ui-suzerain` 与 `vassal-line-0..7`；联盟、停战行池扩到 8；这两栏钉在**面板最上面**（放底部会被 `max-height` 裁在屏幕外） |
| `src/main/resources/assets/worldbox/lang/zh_cn.json` / `en_us.json` | 9 个新语言键（附庸 / 宗主 / 独立 / 六档立场 / 目标行 / 已被附庸） |
| `net/DiplomacyViewPayload.java` | 状态包加 `vassals`、`suzerain`；`TargetView` 加立场序号 / 兵力 / 城数 / 已被谁附庸；编解码同步 |
| `net/DiplomacyService.java` | 视图改为由 `DiplomacyPanelModel` 折算，删掉原来的 `targets/alliances/truces` 三个私有拼装方法 |
| `sim/DiplomacyOffice.java` | 加 `foundAlliance(...)`：新建两国联盟（**不合并**），供造局与单测使用 |
| `sandbox/SetupService.java` | 加 `diplo(...)`：摆六个王国与关系，给云端判据一个固定局面 |
| `command/SandboxSetupCommands.java` | 挂 `/worldbox setup diplo [seed]` |
| `client/ui/HudResources.java` | `UI_VERSION` 15 → 16（页面变了，客户端要重解压）→ 17（这两栏挪到面板顶部） |
| `test/.../DiplomacyPageTest.java` | 行池契约跟着放宽到 8，并锁 `ui-suzerain` / `vassal-line-*` |
| `gametest/DiplomacyPayloadGameTest.java` | 跟新的状态包结构对齐（含附庸、宗主、目标行新字段） |

## 两处判断口径（读代码才知道的取舍）

1. **联盟栏列全服，不是「我参加的」**。`DiplomacyOffice.formAlliance` 遇到任一方已在盟里就并进去，
   一个王国同时只属于一个联盟 —— 「我的联盟」最多一行，3 行硬上限永远碰不到，item 216 说的
   「联盟一多就看不全」也就无从谈起。所以面板这一栏改成「天下有哪几家联盟」，与
   `/worldbox diplo alliance list` 给 op 的视图一致。
2. **备战（TENSION）归进「宣战」档**。界面只列六档（中立 / 宣战 / 停战 / 盟友 / 我是其宗主 /
   我为其附庸），备战属于「正在走向敌对」，不留成第七种。

## 验收 A：单测

`./gradlew build` → GitHub Actions `Build & GameTest` 的 **`build` job**。

- 最终一次（PR 96 的合并前检查）：run `48692503702`，`build` **pass**、`game-test` **pass**
  （两种沙盘尺寸 512 / 1024 各跑一遍），对应提交 `d3f91d5`。
- 更早一次：run `48684698333`，`build` **pass**（1m3s）、`game-test` **pass**（12m13s）。job `149644462521`
  的「Build with Gradle」步骤 success。
- 新测试 `DiplomacyPanelModelTest` 出现在测试清单里，5 条全绿：

| 用例 | 断言 |
| --- | --- |
| `overlordSeesItsVassalsWithCityCounts` | A 视角 `vassals` 含 B、C，各带城数；`suzerain` 为空、`independent` 为真 |
| `vassalSeesItsSuzerain` | B 视角 `suzerain` = A，且 B 自己没有附庸 |
| `targetRowsCarryStanceTroopsCitiesAndBlockedMarker` | 目标 5 行；D = 宣战、E = 中立且标「已被己附庸」、B/C = 我是其宗主；每行带兵力与城数 |
| `allianceAndTruceRowsGoPastThree` | 4 个联盟、4 段停战，且 `visibleAlliances() > 3` |
| `noPolityGivesEmptySnapshot` | 没王国时全空快照 |

> 说明：这 5 条第一次跑是红的，`706 tests completed, 5 failed`，原因两处已修：
> ① `setSettleMinDistance(1)` 越界（该方法只收 16~512，测试用 `foundCityForce` 本就不校验间距，已删）；
> ② 状态包 `SuzerainRow` → `SuzerainView` 类型不匹配。修完之后 `build` job 全绿。

## 验收 B：云端画面

```
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item216-diplo-panel \
  -f scene=worldbox/item216-diplo -f seed=20261206 \
  -f gate_script=ci/visual/scenario/worldbox/item216-diplo-gate.sh
```

`--ref` 不能省：不带它跑的是默认分支 `master`，那里没有 item216 的脚本，两步都以
`bash: ci/visual/scenario/worldbox/item216-diplo.sh: No such file or directory`（退出码 127）失败。

- 最终一次 run `48692519251`：**conclusion = success，`verdict=GREEN`**，对应提交 `d3f91d5`。
- 更早一次 run `48681560440`：**conclusion = success，`verdict=GREEN`**（5m0s），对应提交 `7382f2d`。
  但这一轮的绿是**假绿**：断言只看「数据读到了」，没看「这两栏在屏幕上有没有落进画面」，
  见下面「附庸栏被裁在屏幕外」一节。

### 判据逐条读数

诊断行（`client.log`，最后一条）：

```
[diplo-panel] 附庸=乙国,丙国 宗主=- 目标行数=5 联盟行数=4 附庸行y=86 附庸行高=11 宗主行y=60 宗主行高=11 屏高=240
```

| 判据 | 要求 | 实测 | 结论 |
| --- | --- | --- | --- |
| 附庸栏含乙国 | 含 | `附庸=乙国,丙国` | ok |
| 附庸栏含丙国 | 含 | `附庸=乙国,丙国` | ok |
| 宗主栏 | `-`（甲自己就是宗主） | `宗主=-` | ok |
| 目标行数 | = 5 | `5` | ok |
| 联盟行数 | ≥ 4 | `4` | ok |
| 附庸栏第一行可见 | y > 0 且 y + 行高 ≤ 屏高 | `y=86 行高=11 下沿=97 ≤ 240` | ok |
| 宗主栏那一行可见 | y > 0 且 y + 行高 ≤ 屏高 | `y=60 行高=11 下沿=71 ≤ 240` | ok |
| 面板矩形 `changed_ratio` | ≥ 0.35 | **0.954** | ok |
| 面板矩形 `mean_abs` | ≥ 8.0 | **73.39** | ok |

坐标都是 GUI 逻辑 px（854×480 在 GUI 缩放 2 下是 427×224 逻辑视口，`屏高=240` 是 AUI 报的视口高）。

### 附庸栏被裁在屏幕外（这一轮修的就是它）

上一版的图是绿的，图上看不见附庸栏：854×480 下外交面板的竖直预算只有 208 px
（`top=8`、`max-h=208`，见 `DiplomacyPanelBudget.vertical`），而「我的宗主 / 我的附庸」那一块
排在联盟、停战、目标列表**之后**，被 `max-height` + `overflow` 裁在面板底边以下——
诊断读数里有「乙国,丙国」，画面里没有。改前形态的实测几何就是 `宗主行y=228`、`附庸行y=236`、
行高 9、屏高 240（下沿 245 > 240）。

修法：**把这块挪到面板最上面**（紧跟状态条，两栏列表之前），不改版式、不压字号。
挪完的几何是 `宗主行y=60`、`附庸行y=86`，都在屏幕内。没选「压行距 / 加分栏滚动」，
是因为 AUI 的滚动在本仓不可靠（同一 tick 内滚动位置会被布局重算覆盖），而这两栏是本职内容，
本来就该开机就在视野里。

面板矩形：GUI `8 8 411 224`，guiScale 2.0 → 物理 `16,16,822,448`（帧 854×480）。
像素判据的常量与 item 188 同一档：`CHANGED_DIFF=12 / CHANGED_RATIO_MIN=0.35 / MEAN_ABS_MIN=8.0`。

### 截图存盘路径

artifact 内（`gh run download 48692519251`）：`ci-visual-out/worldbox/item216-diplo/shots/`：

- 面板帧：`item216-diplo-panel.png`（148904 字节，854×480）
- 基线帧（面板关）：`item216-diplo-closed.png`（140343 字节）
- 矩形读数：`item216-diplo-rect.tsv`（`16,16,822,448`）
- **附庸栏可见性证据图**：`item216-diplo-vassals-2x.png`（313555 字节，1644×244）
  —— 按诊断行的 GUI 坐标（宗主行 y=60、附庸行 y=86，guiScale 2）从面板帧裁出 822×122，
  放大 2 倍；那一块里就是「我的宗主 / 我的附庸 + 乙国、丙国两行」。

本机存盘副本（`docs/debug_shots/` 已 gitignore，不入库）：
`docs/debug_shots/item216-diplo/{item216-diplo-panel.png,item216-diplo-closed.png,item216-diplo-vassals-2x.png,item216-diplo-rect.tsv}`。

图只存盘，未回看。

### 跑这一轮时踩到的三处（已修）

1. 造局必须 `/execute as @a at @s run worldbox setup diplo <seed>` —— `setup diplo` 要把**执行者**
   绑到宗主「甲」，控制台没有玩家身份，绑不上面板就是空的。
2. 诊断行的宗主记号一开始打的是界面译文，云端默认 `en_us` 打出 `宗主=Independent`，判据按 `-`
   断言直接假红。诊断行必须**语言无关**：独立国打 `-`，否则打宗主名字。
   （这不是放宽判据 —— 判据没动，改的是诊断行本身不该带译文。）
3. 裁证据图那步第一版没自己装 Pillow：场景步骤与判据步骤是两个 shell，Pillow 不会从判据那边
   继承过来，python 直接 `ModuleNotFoundError`，而脚本当时只打了「裁图退出码 1」就把原因吞了
   （云端 run `48691600149` 实测）。已改成裁图前自己 `import PIL` 探一下、缺了就装
   `pillow==13.0.0`，并把 python 的 stdout/stderr 收进读数、非零退出码打红。

## 验收 C：改前对照

「在改前分支上跑一遍本场景」这条路走不通：造局靠的是本次新增的 `/worldbox setup diplo`，改前代码里
没有这条指令，摆不出「甲宗主 / 乙丙附庸 / 4 联盟」，那时候判红是因为世界没造出来，不是因为它要证明
的那两件事。所以对照改为喂**改前形态的产物**（同一份判据、同样常量，只换输入）：

| 对照输入 | 为什么它代表改前 | 期望 |
| --- | --- | --- |
| 客户端日志里**没有** `[diplo-panel]` 行 | 这行本身是 item 216 才加的，旧面板不打 | RED |
| `[diplo-panel] 附庸=- 宗主=- 目标行数=5 联盟行数=3` + 面板矩形空白 | 旧面板联盟是 3 行硬上限，且没有附庸栏 | RED |
| 数据读数全对，但 `附庸行y=236 行高=9 屏高=240` | 2026-12-11 那次假绿的真实形态：两栏被裁在屏幕外 | RED |

脚本：`ci/visual/scenario/worldbox/item216-diplo-gate-before.sh`。
它把上面三种输入各跑一遍判据，**任何一种是 GREEN 就自己判红**（说明判据放水了）。

运行方式与 B 相同，只把 `gate_script` 换成 `.../item216-diplo-gate-before.sh`。

- run `48691617647`：**conclusion = success**（对照脚本自己判绿 = 三种改前输入都被判红了）。
- 更早 run `48683667394`：同样 success，但那时只有前两种输入。

| 对照输入 | 判据退出码 | verdict | 关键读数 |
| --- | --- | --- | --- |
| ① 日志里没有 `[diplo-panel]` | 1 | **RED** | 诊断行缺失 → 日志判据全红；像素 `changed_ratio=0.000 / mean_abs=0.00` |
| ② 联盟 3 行 + 面板区域空白 | 1 | **RED** | `附庸=-`（无乙国/丙国）、`联盟行数=3`（< 4）；几何读数全空；像素 `0.000 / 0.00` |
| ③ 数据都对但附庸栏在屏幕外 | 1 | **RED** | 五条老断言**全 ok**，只有新断言判红：`【红】附庸栏第一行 被裁在屏幕外（y=236 行高=9 下沿=245 > 屏高=240）` |

三例的 `ok 判红（本来就该红）` 都打出来了 —— 判据没有放水。第 ③ 例是关键：它证明新加的
可见性断言确实在拦「数据有、画面没有」这种情况，而不是一条永远会绿的空断言。

> 这一轮也踩过一个坑：第一版对照脚本没自己装 numpy / Pillow，基线帧造不出来，判红其实来自
> 「文件缺失」。已改成先装依赖再造帧、再跑判据。

## 打回后的两处修复

主人看过图后打回两处：标签被切成 `My overl**`、左栏空着没有占位文案。

### 一、标签不再被截断

根因：`hud.css` 的 `.wb-key { width: 40px }` 是给「寄给 / 事项 / 附言」这类短标签定的，
英文 `My overlord` 在 9px 下要 **53.4px**，多出来的被 `text-overflow: ellipsis` 吃掉。

修法：**列宽按实测字宽下发**，不吃写死的 40px。

- 页面给每个栏位标签加 id（`label-title` / `label-suzerain` / `label-vassals` / `label-inbox` /
  `label-outbox` / `label-alliances` / `label-truces` / `label-targets` / `label-compose` /
  `label-target` / `label-kind` / `label-note`），共 12 个。
- `DiplomacyScreen.applyLabelWidths()`：每个 `.wb-key` 取「这句字要多宽」+1 写进内联 `width`，
  宽度没变不重复写。短标签（`To` 11px）不会被无故拉宽，长标签（`My overlord` 53.4 → 55px）完整。
- 量宽的口径与 AUI 同一条尺子（`SetupPresets.textWidth`，48px 基准 × 字号/48）；粗体标题
  （`.wb-title`）按正体量会低估，补 6%。

**踩过一个自说自话的坑**：第一版用 `element.getTextContent()` 量宽，云端读数打出
`文本=worldbox.diplomacy.suzerain` —— AUI 的 `<translation>` 在 DOM 里留的是语言键，屏幕上画的是
译文。于是「渲染宽=131.6 / 允许宽=133.0」量的是 27 个字符的键宽，允许宽跟着虚高，断言怎么都会绿。
现在 `labelText()` 以 `worldbox.` 开头就按语言键翻一次再量，读数才对得上屏幕。

### 二、空栏写「暂无」

- 收件箱 / 发件箱 / 联盟 / 停战 / 目标五栏各加一个占位行（`inbox-empty` / `outbox-empty` /
  `alliance-empty` / `truce-empty` / `targets-empty`），该栏一行内容都没有时显示「暂无」。
- 行高与有内容时一致：收件箱/发件箱的真实行里有 14px 迷你按钮，占位行在 CSS 里也钉 14px
  （`.wb-diplo-row.wb-diplo-empty`）；联盟/停战/目标是 `.wb-hint` 行，同一个类自然等高。
- 新语言键 `worldbox.diplomacy.empty`（中「暂无」/ 英「None」）。

### 两条新判据（都进云端判据，不是人工看图）

| 判据 | 读数格式 | 断言 |
| --- | --- | --- |
| 标签完整性 | `[diplo-label] 栏位=<id> 渲染宽=W 允许宽=MAX 截断=no\|yes 文本=<译文>` | 12 个标签逐个 `截断=no`；**不**用「文本里出现过 My overlord」判 —— 被省略号切掉时那句话照样成立 |
| 空栏占位 | `[diplo-col] 栏=<id> 行数=N [空栏=暂无 y= 行高= 屏高= 盒=x,y,w,h]` | 行数为 0 的栏必须带 `空栏=暂无`、占位行 `y > 0 且 y + 行高 <= 屏高`；再把盒（物理像素）从面板帧裁出来，断言盒内与最常见色通道差 > 40 的像素 ≥ 60 个（占位字真的画出来了） |

原有断言与像素阈值（`0.35` / `8.0`）一个字节没动；附庸/宗主可见性断言照旧，且复查未回退
（`附庸行y=86 行高=11`、`宗主行y=60 行高=11`、屏高 240）。

### 读数（最终 head `434d71c`）

画面判据 run `48772071903`：**conclusion = success，`verdict=GREEN`**。

```
ok label-suzerain 未截断（渲染宽=53.4 <= 允许宽=55.0）
ok label-title 未截断（渲染宽=50.6 <= 允许宽=393.0）
ok label-inbox 未截断（渲染宽=101.0 <= 允许宽=192.5）
ok label-target 未截断（渲染宽=11.0 <= 允许宽=13.0）
（12 个栏位标签全部 截断=no）
ok 栏=inbox 空栏有占位（行数=0，空栏=暂无，y=130 行高=14 屏高=240）
ok 栏=outbox 空栏有占位（行数=0，空栏=暂无，y=130 行高=14 屏高=240）
栏=inbox 盒=30,260,385,28 底色=[13 16 23] 墨点=262/10780 (2.4%)   ok 占位行里画出了字
栏=outbox 盒=431,260,385,28 底色=[13 16 23] 墨点=262/10780 (2.4%)  ok 占位行里画出了字
ok changed_ratio 0.940 >= 0.35 / mean_abs 63.67 >= 8.00
```

证据图（只存盘未回看）：`item216-diplo-proof-2x.png`，1644×352，按面板自报坐标裁
「My overlord 那一行 + 附庸两行 + 两栏的暂无占位」822×176 再放大 2 倍。
本机副本在 `docs/debug_shots/item216-diplo/`（该目录 gitignore）。

### 改前对照（同一份判据、只换输入，五例都必须红）

脚本 `item216-diplo-gate-before.sh`，run `48772088162`：**conclusion = success**
（对照脚本自判绿 = 五例都被判红）。新增两例的原文读数：

| 对照 | 喂什么 | 判据原文 |
| --- | --- | --- |
| ④ 上一版 b77beb9 全部产物 | 只有 `[diplo-panel]`，没有标签几何、没有空栏读数 | `【红】日志里没有 [diplo-label] 几何读数（标签完整性无从断言）` / `【红】日志里没有 [diplo-col] 栏位读数（空栏占位无从断言）` / `【红】没有可裁的空栏占位盒` → `verdict=RED` |
| ⑤ 上一版真实几何 | 列宽 40px vs `My overlord` 实测 53.4px，其余全部合规 | `【红】label-suzerain 被截断（渲染宽=53.4 > 允许宽=40.0，截断=yes）` → `verdict=RED`（**只有这一条红**，像素/数据/可见性/占位都过） |

⑤ 的红只出在标签那条上，才证明得了新断言真在拦「被裁」而不是靠别的 red 蒙对。为让它只红一处，
伪造帧改成「面板矩形填色 + 占位盒里画一排浅色点当字」，像素差分与墨水两条判据都能过。

## 与 master 的合并

master 上 item 200（上帝面板）把 `UI_VERSION` 推到 16，与本工单的 16 撞号，且分支已
`CONFLICTING` —— 冲突状态下 GitHub 不给 `pull_request` 生成合并提交，`Build & GameTest` 干脆不跑
（PR 显示 `no checks reported`）。合并 master 时把上帝面板顺延为 **v19**，版本号取 19，
两边历史都留在注释里；其余文件自动合并。合并后 `mergeable=MERGEABLE`，build 恢复触发。

## 交付状态

- 分支：`YuMo-233/item216-diplo-panel`，head `434d71c`；PR：<https://github.com/YuMo-233/worldbox/pull/96>
- `Build & GameTest`（head `434d71c`）：run `48769782620`，`build` **pass**、`game-test` **pass**。
- 合并等主人拍板。
- 本机没有起任何 JVM：build / test / runClient 全在 GitHub Actions。
- `GATES.md` 未改动（本仓没有这份文件）。
