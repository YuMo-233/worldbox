# Item 188 盟友格只留王国色（分支 `item188-ally-plain`）

**结论**：盟友格的格心不再叠图案，只剩世界层铺的王国色底 + 深色外框；`ally.png` 从闲置文件变成页面引用，落在外交面板 8 行联盟行的行首与选城面板「同盟」一行的行首。新加的第 ⑫ 条判据「格内纯王国色、无图标」在旧产物上判红、在新产物上判绿，块几何 / 格类型 / 凸出定位 / 差分 / 附庸档 五条原有条款一条没动。

分支：`item188-ally-plain`，两个提交，base `origin/master`（`77998024`，PR #96 合并）。

| 提交 | 标题 | 内容 |
|---|---|---|
| `a71f403d` | 盟友格只留王国色 | 10 个文件：格心删 `blitCrest`、`ally.png` 上页面、措辞改本级、判据加 ⑫、单测新建 |
| `d28e2606` | 修一条页面注释 | 注释里出现 ` = ` 踩了页面字段名红线，改掉；顺带把判据 docstring 编号对齐断言表 |

## 一、口径：第 ⑫ 条「格内纯王国色、无图标」

内区取样：从格矩形四边各缩 20%、且至少缩 2 个设备像素（避开深色外框与角标），断言内区
**≥95% 的像素就是该格的王国色**，且**内区颜色种类 ≤ 4**。

- 只对能从画面读到矩形的格取样：纹章格（盟友格）、附庸格。
- 内区颜色种类上限 4 是「纯色填充」的容差：世界层 `NameplateRenderer` 在格内只铺王国色底 +
  深色外框，内区本应只有 1 种颜色，多出的都是图标压出来的东西。
- 旧机制下格心叠 `city.png` 小房子，旧产物实测 **0.00 / 11 种颜色**；纯色填充应为 **1.00 / 1 种**。
  两头都离阈值远，判据有牙且不靠阈值贴边。
- 该条纯新增，不改任何既有条款：断言表里 ①–⑪ 一条未动。

## 二、代码改了哪些

| 文件 | 改动 |
|---|---|
| `client/ui/NameplateOverlay.java` | 删盟友块、附庸档两处 `blitCrest(...)` 循环与 `blitCrest` 本身。剩下 3 处 `blitIcon(graphics, ...)`：160 `ICON_CITY` 牌左端纹章圆盘、165 `ICON_CROWN` 城主格右上角标、170 `ICON_ARMY` 军牌旗，都不在格心之内，照旧 |
| `client/ui/DiplomacyScreen.java` | 联盟行显隐由 `alliance-line-N` 改切 `alliance-row-N`（整行 = 图标 + 文字），文字元素 id 不变，`[diplo-alliance]` 诊断与 item216 的「截断=no」门禁照旧可测 |
| `client/ui/HudResources.java` | `UI_VERSION` 19 → 20（页面与图标变了） |
| `pages/hud/diplomacy.html` | 8 行联盟行从单个 `<div id="alliance-line-N">` 改成 `.wb-diplo-row`（行首 `<img class="wb-ico" src="/worldbox/icons/ally.png">` + 原文字 div） |
| `pages/hud/panel.html` | 选城面板「同盟」一行行首加同一个 `ally.png` |
| `lang/zh_cn.json` / `lang/en_us.json` | `worldbox.diplomacy.alliance.na`：`本作未实现` → `本级加成未实现`；`not implemented yet` → `this level's bonus not implemented`。逐文件 1 行改动。`AllianceBonuses#describe()` 里服务端命令路径的 `（本作未实现）` 不动（`DiplomacyGameTest` 有断言） |
| `tools/item188_ally_block.py` | 断言表加第 ⑫ 条 + 内区取样函数；docstring 编号与断言表对齐 |
| `tools/item188_ally_block_selftest.py` | 场景 D：往纹章格、附庸格格心各抹 5×5 杂色，判据必须判红且只有 ⑫ 红 |
| `test/.../NameplateAllyPlainCellTest.java`（新） | 4 条单测：8 行联盟行行首都挂 `ally.png` 且 id 从 0 连续、选城面板同盟行也挂、`UI_VERSION ≥ 20`、源码里 `blitCrest(` 不存在且 `blitIcon(graphics,` 恰好 3 处 |

`ally.png` 的图标与文字必须放在同一个 `.wb-diplo-row` 里：Java 每帧 `setTextContent(...)` 会把子节点
冲掉，图标放进 `alliance-line-N` 里每帧都被清空；只切文字那一半又会把孤零零的图标留在面板上。

## 三、判据抓的是什么（红绿证明）

同一批产物，三张读数，互为对照：

| # | 判据版本 | 产物 | 结果 |
|---|---|---|---|
| 1 | 旧（①–⑪） | 旧产物 | `verdict=GREEN` |
| 2 | **新（①–⑫）** | **同一批旧产物** | **`verdict=RED`，只红第 ⑫ 条** |
| 3 | **新（①–⑫）** | **新产物** | **`verdict=GREEN`，⑫ ✓** |

### 读数 2：新判据 + 旧产物（必须先红）

旧产物取自基线视觉 run **49025324117**（master，`headBranch: master`，`conclusion: success`）的截图，
用本轮的新判据脚本原地重放：

```
python tools/item188_ally_block.py --tsv <run 49025324117 shots>/item188-ally-diag.tsv \
    --shots <run 49025324117 shots> --expect 2,4 \
    --pair 01-dev-solo:03-dev-ally --pair 02-alex-solo:04-alex-ally \
    --vassal-frame 03-dev-ally --ai-frame 05-ai-kingdom --json --require
exit=1
【不达标】[03-dev-ally] 附庸格 #1-0 内区 689,351 9x9 不是一片王国色 ffb06bff：只有 0/81 像素 ≈ 该色（0.00 < 0.95）、11 种颜色（要 ≤4）——格心还叠着别的东西（图标？）
【未验证】AI 纹章格：现机制下 AI 王国无法结盟，本轮未验证（Item 224）
断言：①帧读数（含 GUI×1、同机位）=✓ ②按盟友数挑出目标牌（并列时取画面中心那块）=✓ ③块几何==独立反算=✓ ④等大方形+每行居中+上下对称=✓ ⑤城主格边长==队友格边长、且就是块的第 0 格=✓ ⑥王冠角标落在城主格右上角=✓ ⑦牌宽增量对得上（城主格 / 普通城两套口径）=✓ ⑧格类型（友 格在 / 纹章格取该王国色）=✓ ⑨像素凸出定位（≥2 行才量，画面上量出来）=✓ ⑩格矩形差分+连拍噪声基线=✓ ⑪附庸档四条（2/3 边长 / 档在盟友块下方 / 左沿对齐 / 连线像素）=✓ ⑫格内纯王国色、无图标（纹章格 / 附庸格里只剩底色 + 深色外框）=✗
verdict=RED
```

同一批旧产物，旧判据（①–⑪）在同一脚本上是绿的（见下），说明红的**只有新加的那一条**。

### 读数 1：旧判据 + 旧产物（基线绿）

```
断言：①帧读数（含 GUI×1、同机位）=✓ … ⑨像素凸出定位（≥2 行才量，画面上量出来）=✓ ⑩格矩形差分+连拍噪声基线=✓ ⑪附庸档四条（2/3 边长 / 档在盟友块下方 / 左沿对齐 / 连线像素）=✓
verdict=GREEN
verdict=GREEN（判据脚本退出码 0）
```

### 读数 3：新判据 + 新产物（必须绿）

云端视觉 run **49035336456**（`visual.yml`，`scene=worldbox/item188-ally`，`seed=20261206`，
`prep_script=ci/visual/scenario/worldbox/prep-item188-ally.sh`，
`gate_script=ci/visual/scenario/worldbox/item188-ally-gate.sh`，`timeout_minutes=90`），
`conclusion: success`，artifact `visual-worldbox-401`，判据原文（关键行）：

```
【未验证】AI 纹章格：现机制下 AI 王国无法结盟，本轮未验证（Item 224）——05 帧没有截图，其余读数照常产出
【达标】[03-dev-ally] 附庸格 #1-0 内区 689,351 9x9 就是一片王国色 ffb06bff：81/81 像素 ≈ 该色（1.00 ≥ 0.95）、只有 1 种颜色（≤4）
【达标】[03-dev-ally] 块矩形像素差分达标：changed_ratio 0.9140（≥0.35）mean_abs 67.01（≥8.0）
【达标】[03-dev-ally] 连拍噪声基线低：changed_ratio 0.0000 mean_abs 0.00（≤0.10 / ≤3.0）
[04-alex-ally] 本帧没有纹章格 / 附庸格的逐格矩形，格内纯色那条跳过
断言：①帧读数（含 GUI×1、同机位）=✓ ②按盟友数挑出目标牌（并列时取画面中心那块）=✓ ③块几何==独立反算=✓ ④等大方形+每行居中+上下对称=✓ ⑤城主格边长==队友格边长、且就是块的第 0 格=✓ ⑥王冠角标落在城主格右上角=✓ ⑦牌宽增量对得上（城主格 / 普通城两套口径）=✓ ⑧格类型（友 格在 / 纹章格取该王国色）=✓ ⑨像素凸出定位（≥2 行才量，画面上量出来）=✓ ⑩格矩形差分+连拍噪声基线=✓ ⑪附庸档四条（2/3 边长 / 档在盟友块下方 / 左沿对齐 / 连线像素）=✓ ⑫格内纯王国色、无图标（纹章格 / 附庸格里只剩底色 + 深色外框）=✓
verdict=GREEN（判据脚本退出码 0）
```

旧 0.00 / 11 色 与 新 1.00 / 1 色，差值即「删掉格心图标」这一件事的净效果，不是阈值贴边。

## 四、测试与构建读数

`build.yml`，run **49032520320**，`conclusion: success`（`headSha: d28e2606`）：

```
NameplateAllyPlainCellTest > allyCellsCarryNoIcon() PASSED
NameplateAllyPlainCellTest > uiVersionCoversTheAllyIcon() PASSED
NameplateAllyPlainCellTest > allianceIconSitsInThePanelAllianceRow() PASSED
NameplateAllyPlainCellTest > allianceIconStandsAtEveryAllianceRow() PASSED
BUILD SUCCESSFUL in 28s
```

游戏测试两档都过（同一 run 的 `game-test` job）：

```
[Server thread/INFO] [minecraft/GameTestServer]: ========= 121 GAME TESTS COMPLETE IN 3.225 min ======================
[Server thread/INFO] [minecraft/GameTestServer]: All 121 required tests passed :)        （sandbox.size=512）
[Server thread/INFO] [minecraft/GameTestServer]: ========= 121 GAME TESTS COMPLETE IN 8.179 min ======================
[Server thread/INFO] [minecraft/GameTestServer]: All 121 required tests passed :)        （sandbox.size=1024）
```

判据脚本自检（场景 D 证明第 ⑫ 条有牙）：`tools/item188_ally_block_selftest.py`，`exit=0`，
`SELFTEST_V5_ALL OK`；场景 A/B 判绿，场景 C/D（格心抹杂色）判红且只有第 ⑫ 条红，最后一行
`SELFTEST_D_ICON rc=1 verdict=RED`。

### 本轮三轮跑失败的记录（均已定位，不是遗留问题）

| run | 结果 | 原因 | 处置 |
|---|---|---|---|
| build **49031550437** | failure | `DiplomacyPageTest.pageLeaksNoEnglishFieldNames()`：页面里不许出现 ` = `，而我新写的注释含 `" = "` | 注释改写，提交 `d28e2606` |
| visual **49031562691** | failure | 同上：build 这一步就红，客户端没起，判据拿不到截图 → `verdict=RED` | 同上 |
| visual **49032533811** | failure | 客户端 `Rendering overlay` 崩：`net.minecraft.ReportedException: Rendering overlay` / `Caused by: java.lang.IllegalStateException: Already building`（`runClient2`，即 Alex），属云端软件渲染环境的偶发崩，与本次改动无关 | 原样重跑 → **49035336456 success（GREEN）** |

## 五、本轮未做与未验证

- **没截新图**：按本轮约定只交代码 + 单测 + 判据，判据自身产出的 `03-dev-ally` 等截图留在判据产物里，
  报告只记路径不贴图。
- **AI 纹章格未验证**：现机制下 AI 王国无法结盟（Item 224），`05-ai-kingdom` 无截图，
  该子项记 `【未验证】`。第 ⑫ 条不依赖 AI 帧：可用的纹章格 / 附庸格读数都来自 `03-dev-ally`。
- 冻结未动：拼图头像几何 / 格尺寸 / 布局 / 凸出定位、图层快捷键与图例、颜色链
  （`SimSnapshot` / `AllianceView` / `MapLayerColors`）。
- 未合并、未改其他 PR 的 base、未 force-push、未动 `creatures-bodies.sh`。
