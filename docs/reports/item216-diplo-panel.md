# Item 216 外交面板：附庸 / 宗主可见、目标行带状态、联盟不再 3 行

## 结论

外交面板现在能看见「我有几个附庸、他们叫什么」和「我归谁」，目标行带立场与兵力城数，联盟与停战
不再被 3 行硬上限卡死。单测（`build` job）与云端画面（`visual.yml`）都绿。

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
| `client/ui/DiplomacyScreen.java` | 附庸/联盟/停战行池 3 → 8；加「我的宗主」「我的附庸」两栏的填充；目标行补立场/兵力/城数/「已被 X 附庸」；每次真正重画打一行 `[diplo-panel]` 诊断 |
| `src/main/resources/worldbox/pages/hud/diplomacy.html` | 加 `ui-suzerain` 与 `vassal-line-0..7`；联盟、停战行池扩到 8 |
| `src/main/resources/assets/worldbox/lang/zh_cn.json` / `en_us.json` | 9 个新语言键（附庸 / 宗主 / 独立 / 六档立场 / 目标行 / 已被附庸） |
| `net/DiplomacyViewPayload.java` | 状态包加 `vassals`、`suzerain`；`TargetView` 加立场序号 / 兵力 / 城数 / 已被谁附庸；编解码同步 |
| `net/DiplomacyService.java` | 视图改为由 `DiplomacyPanelModel` 折算，删掉原来的 `targets/alliances/truces` 三个私有拼装方法 |
| `sim/DiplomacyOffice.java` | 加 `foundAlliance(...)`：新建两国联盟（**不合并**），供造局与单测使用 |
| `sandbox/SetupService.java` | 加 `diplo(...)`：摆六个王国与关系，给云端判据一个固定局面 |
| `command/SandboxSetupCommands.java` | 挂 `/worldbox setup diplo [seed]` |
| `client/ui/HudResources.java` | `UI_VERSION` 15 → 16（页面变了，客户端要重解压） |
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

- 最终一次（PR 96 的合并前检查）：run `48684698333`，`build` **pass**（1m3s）、`game-test` **pass**（12m13s，
  两种沙盘尺寸 512 / 1024 各跑一遍）。job `149644462521` 的「Build with Gradle」步骤 success。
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
  -f prep_script=ci/visual/scenario/worldbox/prep-item216-diplo.sh \
  -f gate_script=ci/visual/scenario/worldbox/item216-diplo-gate.sh \
  -f timeout_minutes=90
```

- run `48681560440`：**conclusion = success，`verdict=GREEN`**（5m0s）。对应提交 `7382f2d`；
  之后的两个提交只动了改前对照脚本（加依赖安装）与本报告，场景与判据常量一字未改。

### 判据逐条读数

诊断行（`client.log`）：

```
[diplo-panel] 附庸=乙国,丙国 宗主=- 目标行数=5 联盟行数=4
```

| 判据 | 要求 | 实测 | 结论 |
| --- | --- | --- | --- |
| 附庸栏含乙国 | 含 | `附庸=乙国,丙国` | ok |
| 附庸栏含丙国 | 含 | `附庸=乙国,丙国` | ok |
| 宗主栏 | `-`（甲自己就是宗主） | `宗主=-` | ok |
| 目标行数 | = 5 | `5` | ok |
| 联盟行数 | ≥ 4 | `4` | ok |
| 面板矩形 `changed_ratio` | ≥ 0.35 | **0.955** | ok |
| 面板矩形 `mean_abs` | ≥ 8.0 | **63.46** | ok |

面板矩形：GUI `8 8 411 224`，guiScale 2.0 → 物理 `16,16,822,448`（帧 854×480）。
像素判据的常量与 item 188 同一档：`CHANGED_DIFF=12 / CHANGED_RATIO_MIN=0.35 / MEAN_ABS_MIN=8.0`。

### 截图存盘路径

- 面板帧：`ci-visual-out/worldbox/item216-diplo/shots/item216-diplo-panel.png`（231026 字节，854×480）
- 基线帧（面板关）：`ci-visual-out/worldbox/item216-diplo/shots/item216-diplo-closed.png`
- 矩形读数：同目录 `item216-diplo-rect.tsv`

图只存盘，未回看。

### 跑这一轮时踩到的两处（已修）

1. 造局必须 `/execute as @a at @s run worldbox setup diplo <seed>` —— `setup diplo` 要把**执行者**
   绑到宗主「甲」，控制台没有玩家身份，绑不上面板就是空的。
2. 诊断行的宗主记号一开始打的是界面译文，云端默认 `en_us` 打出 `宗主=Independent`，判据按 `-`
   断言直接假红。诊断行必须**语言无关**：独立国打 `-`，否则打宗主名字。
   （这不是放宽判据 —— 判据没动，改的是诊断行本身不该带译文。）

## 验收 C：改前对照

「在改前分支上跑一遍本场景」这条路走不通：造局靠的是本次新增的 `/worldbox setup diplo`，改前代码里
没有这条指令，摆不出「甲宗主 / 乙丙附庸 / 4 联盟」，那时候判红是因为世界没造出来，不是因为它要证明
的那两件事。所以对照改为喂**改前形态的产物**（同一份判据、同样常量，只换输入）：

| 对照输入 | 为什么它代表改前 | 期望 |
| --- | --- | --- |
| 客户端日志里**没有** `[diplo-panel]` 行 | 这行本身是 item 216 才加的，旧面板不打 | RED |
| `[diplo-panel] 附庸=- 宗主=- 目标行数=5 联盟行数=3` + 面板矩形空白 | 旧面板联盟是 3 行硬上限，且没有附庸栏 | RED |

脚本：`ci/visual/scenario/worldbox/item216-diplo-gate-before.sh`。
它把上面两种输入各跑一遍判据，**任何一种是 GREEN 就自己判红**（说明判据放水了）。

运行方式与 B 相同，只把 `gate_script` 换成 `.../item216-diplo-gate-before.sh`。

- run `48683667394`：**conclusion = success**（对照脚本自己判绿 = 两种改前输入都被判红了；有任一判绿它才红）。

| 对照输入 | 判据退出码 | verdict | 关键读数 |
| --- | --- | --- | --- |
| ① 日志里没有 `[diplo-panel]` | 1 | **RED** | 诊断行缺失 → 五条日志判据全红；像素 `changed_ratio=0.000 / mean_abs=0.00` |
| ② 联盟 3 行 + 面板区域空白 | 1 | **RED** | `附庸=-`（无乙国/丙国）、`联盟行数=3`（< 4）；像素 `changed_ratio=0.000 / mean_abs=0.00` |

两次的 `ok 判红（本来就该红）` 都打出来了 —— 判据没有放水：改前形态的产物过不去。

> 这一轮也踩过一个坑：第一版对照脚本没自己装 numpy / Pillow，基线帧造不出来，判红其实来自
> 「文件缺失」。已改成先装依赖再造帧、再跑判据，上面这两行的像素读数才是判据自己算出来的。

## 交付状态

- 分支：`YuMo-233/item216-diplo-panel`；PR：<https://github.com/YuMo-233/worldbox/pull/96>
- 合并等主人拍板。
- 本机没有起任何 JVM：build / test / runClient 全在 GitHub Actions。
- `GATES.md` 未改动。
