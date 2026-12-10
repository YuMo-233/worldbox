# Item 188 名牌头像 + 距离淡出：交付报告

> 类型：交付报告（一轮一任务）
> 分支：`YuMo-233/feat-nameplate-avatar-fade`，PR #76（base `master`）
> 云端：after run **48439790085**、before run **48439797084**（均 success）

## 0. 一句话

首都牌换成玩家皮肤头、皇冠做头像右上角角标，军牌加头右侧军旗，同盟拼图头像小格；
整块牌随距离淡出（60 格起、160 格最虚、最虚留 25%），沙盘正交段不衰减。
云端 before/after 两套各跑通，两边判据都绿。

## 1. 产品改动（本分支相对 master）

| 文件 | 改了什么 |
|---|---|
| `src/main/java/com/yumo233/worldbox/client/ui/NameplateLayout.java` | 淡出布局：`fadeAlpha(distance, near, far, floor)`、`viewAlpha(perspective, orthoWeight)`、`scaleAlpha(argb, alpha)`；头像/皇冠角标/军旗图标/拼图小格的牌面几何与像素 |
| `src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java` | 每帧算一份 `alpha = plateAlpha(distance)` 喂给世界层 `Job` 与 GUI 层 `NameplateTextLayout.Entry`；牌身/飘带/文字统一过 `scaleAlpha` |
| `src/main/java/com/yumo233/worldbox/client/ui/NameplateOverlay.java` | 头像贴图与飘带**同层画**（`registerBelowAll`，`NameplateOverlay.java:76`）；`blitIcon` 开混合状态（原来 `blit` 不碰混合，远景皇冠还是实色） |
| `src/main/java/com/yumo233/worldbox/Config.java` | 三键 `nameplateFadeNearBlocks`(60) / `nameplateFadeFarBlocks`(160) / `nameplateFadeMinAlpha`(0.25)，NeoForge `ModConfigSpec` —— 首次起客户端时由 NeoForge 落盘成 `worldbox-common.toml`（运行时生成，不入库） |
| `src/main/java/com/yumo233/worldbox/client/render/ResidentSkin.java` | 头像 = 该城所属玩家的皮肤头：按 UUID 查皮肤，无 UUID / 离线号兜底默认皮肤 |
| `src/main/java/com/yumo233/worldbox/client/ui/NameplateTextLayout.java` | GUI 层文字/图标吃同一份 alpha |

合并主线进来的是 `docs/reports/item166-territory-display-style.md`（纯文档），没碰任何 Nameplate 文件。

## 2. 判据（`ci/visual/scenario/worldbox/` + `tools/item188_*`）

- 场景 `item188-nameplate.sh`：固定种子 / 固定机位，逐帧打诊断行（每块牌中心屏幕坐标、牌宽高、
  是否首都、GUI 倍率），每帧出「开名牌 / 关名牌」两张同机位图。
  四帧：沙盘正交、近景 41 格、中途 139 格、最虚 265 格，外加放大特写。
- 读数 `tools/item188_plate_readings.py`：按**矩形裁切**量头像、皇冠角标、军旗、皮肤色；
  框从诊断行抓（`--box x,y,w,h --gui-scale N`），不靠全局连通块猜形状。
- 淡出 `tools/item188_fade_ratio.py`：同一张「开」帧里 `on = a·C + (1−a)·off`，
  `C` 用近景（a 恒 1.00）牌身中位色标定，每档 `a = median((off−on)/(off−C))`，
  只取牌身上半且把背景压暗的像素 —— 与背景亮度无关，改掉了早先「盒内平均绝对差分」那条会假红的路子。
- 判据形态：
  - after（`item188-gate.sh`）：`near ≥ mid ≥ far`、`mid ≤ 0.75·near`、`far ≤ 0.50·near`、
    正交帧 `a = 1.00 ± 0.05`；另加诊断行对账（模式 / 正交权重 / 最近 / 最远 / 最虚 与公式一致）。
  - before（`item188-gate-before.sh`）：**三档齐平**（mid 差 ≤ 0.10、far/沙盘差 ≤ 0.15），
    并要求 after 的判据在这份产物上不成立。改前没有这些像素，拿 after 判据跑它必然全红，
    那是「功能没做」而不是缺陷，所以 before 有单独一套期望值。

## 3. 云端结果

| 帧 | after 混合比例 | before 混合比例 | 诊断（距离格 / 模式 / 最虚） |
| --- | --- | --- | --- |
| 01-near | **1.000** | 1.021 | 44/44，PERSPECTIVE，1.00 |
| 02-closeup（特写） | — | — | 31/892，PERSPECTIVE，0.25 |
| 03-mid | **0.593** | 1.047 | 53/191，PERSPECTIVE，0.25 |
| 04-far | **0.396** | 1.115 | 191/332，PERSPECTIVE，0.25 |
| 05-ortho（沙盘） | **1.000** | 1.118 | 318/448，ORTHO 权重 1.00，1.00 |

判据：after 四段全绿（exit 0），before 三段全绿（exit 0）。
装饰：01-near 目标牌 近白=18 / 皮肤色=330 / 皇冠金=38；02-closeup 皮肤头 + 皇冠角标（金=37）；
沙盘军牌 旗杆=22 / 红=49 —— 全绿。普通城（`首都=0`）皇冠金=0，符合「普通城保留圆形纹章」。

图（本机 artifact 目录，未入库）：

```
.tmp-188/art-after-4/visual-worldbox-221/worldbox/item188-nameplate/shots/   # 01-near / 02-closeup / 03-mid / 04-far / 05-ortho，各 -on.png / -off.png
.tmp-188/art-before-4/visual-worldbox-222/worldbox/item188-nameplate/shots/   # 同结构
```

对应 `item188-gate.txt` / `item188-gate-before.txt` / `item188-fade.txt` / `item188-fade-before.txt` /
`shots/item188-diag.tsv` 也在各自目录里。

## 4. 说明与遗留

- 本机不起 JVM；`./gradlew build` / `test` 全没在本机跑，编译结论以云端 run 的 success 为准。
  本分支带三份单测（`ResidentSkinTest` / `NameplateLayoutTest` / `NameplateTextLayoutTest`），
  本轮**没有**单独跑过 `./gradlew test`，测试结论待 CI 或主人明确允许本机跑时补。
- 仓库里没有 `GATES.md`（项目级 CLAUDE.md 提到它，实际不存在）；本轮没有可追加的门禁条目，
  云端证据留在 PR #76 的读数表里。
