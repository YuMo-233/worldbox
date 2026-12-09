# worldbox 事件日志锚点统一贴左上（eventlog-anchor）

日期：2026-12-09 ｜ 分支：`YuMo-233/eventlog-anchor` ｜ 类型：修锚点（改布局坐标，不改尺寸与预算接线）

## 一句话结论

`.wb-log` 基类原来用 `left: 50%` + `margin-left: -88px` + `top: calc(50% - 140px)` 浮动锚点，只在
GUI 视口高 ≥ 401 的档位生效（矮档 `@media` 里另写死 `left: 8px / top: 26px`）。两套锚点并存，主档的
浮动锚点会把事件日志压到画面中间。改成所有档位同一套锚点：`left: 8px / margin-left: 0 / top: 26px`；
左侧信息面板 `.wb-panel` 顶边随日志底边顺延 26 → 136px。`build + test` 全绿（81 文件 / 550 用例 /
0 失败），云端三组窗口（含 vh≥400 的主档 g3）锚点判据 `verdict=PASS`，两组既有尺寸（g1/g2）复拍不回退。

## 根因与改法（全部落在 `src/main/resources/worldbox/pages/hud/hud.css`）

| 位置 | 改前 | 改后 | 为什么 |
|---|---|---|---|
| `.wb-log` 基类（`hud.css:195-212`） | `left: 50%; margin-left: -88px; top: calc(50% - 140px)` | `left: 8px; margin-left: 0; top: 26px`（`width: 176px; max-height: 106px` 不动） | 与矮档同一套锚点；浮动锚点随视口尺寸移动，正是「跑到画面中间」的直接来源 |
| `@media (min-height: 401px) { #eventlog { margin-left: var(--wb-ov-ml, -88px); } }` | 整段 | **整段删除** | 不删的话主档仍左移 88px，基类修复无效；`--wb-ov-ml` 不再被 CSS 消费 |
| `.wb-panel { top: 26px }` | `26px` | `136px` | 日志底边 132，留 4px 缝；与矮档 `103 = 26 + 73 + 4` 同算法 |
| `.wb-sel`（右侧选中面板）/ 矮档 `@media (max-height: 400px)` | — | **不动** | 工单只让改左侧面板顶边与日志锚点 |
| 文件头 + 事件日志段注释 | 写「居中」口径 | 改写成新锚点口径 | 口径与实现一致，避免下一个人按旧注释改回去 |

两点要写清楚：

- **`#selpanel` 不动**：它本来就在右侧贴边（`right: 6px; top: 26px`），与日志锚点无关。
- **预算接线不动**：`OverlayBudget.java` / `AuiHudScale.java` / `AuiHud.applyOverlayBudget` 一个没改，
  `--wb-ov-ml` 仍照常下发（Java 侧不动），只是 CSS 不再消费它。三块浮层的宽高来源没变，本轮只改落位。

## 云端取证（G-EA-04 / G-EA-05）

新增第三组 **g3 = 1536×864 窗口 + `guiScale:2` → GUI 视口 768×432 → 预算 `rail-full` 176×106**，
这是唯一走 `vh >= 400` 主档的档位：g1（854×480@2 → 427×240）、g2（1536×864@3 → 512×288）都落在矮档，
日志锚点本来就被 `@media` 写死，验不出居中回归。每组再补一个 **d 态**：关掉右面板开关（`/worldbox ui
panel off`）再选中 `city:1`，此时 `#panel` 才上场（a/b 态下 `AuiHud` 把 `#panel` 整块 `display:none`，
RECT 读回来是 0×0），只有这个态能读到 `#panel` 顶边，用来验「136 = 26 + 106 + 4」。

判据脚本 `ci/visual/scenario/worldbox/eventlog_anchor_gate.py`：**先原样复跑**
`tools/overlay_audit/wbov_overlay_gate.py`（G-WBOV-07 的全部判据：g1/g2/g3 三态几何、行裁剪、像素框下带），
**再判锚点**：`#eventlog` 左边 ∈ [0,16]、顶边 ∈ [24,40]、底边 ≤ vh−100、宽 ≤ 176、与 `#selpanel`
不相交、`#panel` 顶边 ≥ 日志底边 + 4（a/b 态 `#panel` 隐藏则记 note 跳过，d 态必须上场）。
结论只认脚本末行 `verdict=`。

跑法：

```bash
gh workflow run visual.yml --ref YuMo-233/eventlog-anchor \
  -f scene=worldbox/wbov-overlay \
  -f gate_script=ci/visual/scenario/worldbox/eventlog-anchor-gate.sh \
  -f seed=20261206
```

本地反向验证（不入库的 `.tmp-ea/`）：同一份判据喂「旧居中坐标的合成切片」→ `verdict=FAIL (failures=7)`
（左边 296 不在 [0,16]、顶边 76 不在 [24,40]、`#panel` 顶边 136 < 186）；喂「新锚点合成切片」→
`verdict=PASS (failures=0)`。生产判据本体在同一份合成产物上也是 `verdict=PASS (failures=0)`。

### 实拍读数（PR head run 48204598512，`verdict=PASS (failures=0)`）

> 前一次 run 48201926230（判据脚本补「本地重跑兜底路径」之前）读数与下表逐字相同、同为 `verdict=PASS (failures=0)`；
> 下表以 PR head `4059262` 上的 run 48204598512 为准。

窗口与预算：g1 854×480@gui2 → 427×240 `rail-narrow 140×44`；g2 1536×864@gui3 → 512×288
`rail-compact 176×73`；g3 1536×864@gui2 → 768×432 `rail-full 176×106`。

| 组 | 态 | `#eventlog` | 底边 / vh | `#selpanel` | `#panel` | 判据 |
|---|---|---|---|---|---|---|
| g1 | a | 140×44 @(8.0, 26.0) | 70 / 240 | 140×44 @(281.0, 26.0) | 隐藏（0×0） | `[ OK ]` 日志开 + 有选中 |
| g1 | b | 140×44 @(8.0, 26.0) | 70 / 240 | — | 隐藏 | `[ OK ]` 日志开 + 无选中 |
| g1 | c | — | — | — | 隐藏 | `[ OK ]` 日志关 + 无选中 |
| g1 | d | 140×44 @(8.0, 26.0) | 70 / 240 | — | 顶边 **103.0** ≥ 70+4 | `[ OK ]` 顺延成立 |
| g2 | a | 176×73 @(8.0, 26.0) | 99 / 288 | 176×73 @(330.0, 26.0) | 隐藏 | `[ OK ]` 日志开 + 有选中 |
| g2 | b | 176×73 @(8.0, 26.0) | 99 / 288 | — | 隐藏 | `[ OK ]` 日志开 + 无选中 |
| g2 | c | — | — | — | 隐藏 | `[ OK ]` 日志关 + 无选中 |
| g2 | d | 176×73 @(8.0, 26.0) | 99 / 288 | — | 顶边 **103.0** ≥ 99+4 | `[ OK ]` 顺延成立 |
| **g3** | a | **176×106 @(8.0, 26.0)** | **132 / 432** | 176×96 @(586.0, 26.0) | 隐藏 | `[ OK ]` 日志开 + 有选中 |
| **g3** | b | **176×106 @(8.0, 26.0)** | **132 / 432** | — | 隐藏 | `[ OK ]` 日志开 + 无选中 |
| g3 | c | — | — | — | 隐藏 | `[ OK ]` 日志关 + 无选中 |
| **g3** | d | **176×106 @(8.0, 26.0)** | **132 / 432** | — | 顶边 **136.0** ≥ 132+4 | `[ OK ]` 顺延成立 |

原始 RECT 行（g3）：

```
RECT doc=worldbox/hud/eventlog.html   el=#eventlog x=8.0  y=26.0  w=176.0 h=106.0   # g3-a / g3-b / g3-d 逐字相同
RECT doc=worldbox/hud/selection.html  el=#panel    x=6.0  y=136.0 w=176.0 h=106.0   # g3-d（关右面板 + 选中 city:1）
覆盖层预算 doc=worldbox/hud/eventlog.html page=EVENTLOG vw=768 vh=432 form=form-rail-full size=176x106   # g3
```

接线与像素（g3）：`左半屏并集 176.0 / 768 = 22.9%`、`#selpanel` 与日志不相交、`占宽 22.9%`；
行布局 8 行（y=42.0..130.0）全在框内（`跨底边 0`、`框外 0`、`最大超出框底 0.0 px`）；
像素 `框内带 y=28..130 差异 98.78%（阳性对照）`、`框下带 y=134..172 差异 0.00%`、`噪声带 0.00%`
⇒ 日志行被 `overflow-y:auto` 裁在框内，没画出框外。

g1/g2 复拍（G-EA-05 不回退）：g1 `140.0x44.0 @(8.0,26.0)`、`form-rail-narrow size=140x44`、左半屏 32.8%；
g2 `176.0x73.0 @(8.0,26.0)`、`form-rail-compact size=176x73`、左半屏 34.4%；两组 `#eventlog` 与
`#selpanel` 均不相交，框下带差异 0.00%（g1 框 y=26..70 / g2 框 y=26..99）。**注意**：g1/g2 视口高
240/288 走的是矮档 `@media (max-height:400px)`，它们本来就贴左边，所以只能证明没回退，
**证明「不再居中」的是 g3**。

截图（只存盘，`docs/debug_shots/` 已 gitignore，不入库）：

```
docs/debug_shots/eventlog-anchor-4059262/wbov-g1-a.png  …-g1-b.png  …-g1-c.png  …-g1-d.png
docs/debug_shots/eventlog-anchor-4059262/wbov-g2-a.png  …-g2-b.png  …-g2-c.png  …-g2-d.png
docs/debug_shots/eventlog-anchor-4059262/wbov-g3-a.png  …-g3-b.png  …-g3-c.png  …-g3-d.png
```

判据脚本另在本地用下载回来的产物重跑过一次（`.tmp-ea/run2/visual-worldbox-*/worldbox/wbov-overlay/wbov`）：
`verdict=PASS (failures=0)`，说明结论可离线复现，不依赖云端环境。

## 门禁（编号按工单 G-EA-01..06）

| 门禁 | 命令 | 实测（2026-12-09；本地读数在 `2723f31` 工作树上实跑，云端读数在 `4059262` 上的 run 里） |
|---|---|---|
| **G-EA-01** | `./gradlew build --console=plain` | `BUILD SUCCESSFUL in 1s`（7 tasks up-to-date，之前已完整构建过），`BUILD_EXIT=0` |
| **G-EA-02** | `./gradlew test --rerun-tasks --console=plain` | `BUILD SUCCESSFUL in 34s`，`TEST_EXIT=0`；`build/test-results/test/*.xml` 汇总 `files=81 tests=550 failures=0 errors=0 skipped=0`（工单基线 79/542，差异见下注） |
| **G-EA-03**（禁止项） | `awk '/^\.wb-log \{/,/^\}/' src/main/resources/worldbox/pages/hud/hud.css \| grep -nE 'left: 50%\|margin-left: -88px\|calc\(50%'` | 无输出，`grep_exit=1` |
| G-EA-03（基类实际内容） | `awk '/^\.wb-log \{/,/^\}/' … \| grep -nE 'left:\|top:\|width:\|max-height:\|margin'` | `left: 8px` / `margin-left: 0` / `top: 26px` / `width: 176px` / `max-height: 106px`（块内第 3/4/5/7/8 行） |
| G-EA-03（矮档仍在） | `awk '/^@media \(max-height: 400px\) \{/,/^\}/' …` | `.wb-log{left: 8px; margin-left: 0; top: 26px; max-height: 73px}`、`.wb-log-row:nth-child(n+8){display:none}`、`#panel{top: 103px}` |
| G-EA-03（面板顶边） | `awk '/^\.wb-panel \{/,/^\}/' …` | `top: 136px; left: 6px; width: 176px; max-height: 40vh`；`.wb-sel` 仍 `top: 26px; right: 6px` |
| G-EA-03（旧覆盖已删） | `grep -n 'min-height: 401' src/main/resources/worldbox/pages/hud/hud.css` | 无输出，`grep_exit=1` |
| G-EA-03（残留归属） | `grep -n 'left: 50%' …` | 全文只剩 3 处，均非日志：`hud.css:268` `.wb-place`、`:330` `.wb-setup`、`:590` `.wb-diplo`（各配负半宽 `margin-left` 居中，按工单不动） |
| **G-EA-04** | 见上节跑法 | run [48204598512](https://github.com/YuMo-233/worldbox/actions/runs/48204598512) `completed success`，日志末行 `verdict=PASS (failures=0)`；g3 `#eventlog 176×106 @(8.0,26.0)`（底边 132 / vh 432、宽 176）、`#panel` 顶边 136.0 ≥ 132+4、与 `#selpanel` 不相交 |
| **G-EA-05** | 同 G-EA-04 | g1 `140×44 @(8.0,26.0)`（`form-rail-narrow size=140x44`）、g2 `176×73 @(8.0,26.0)`（`form-rail-compact size=176x73`），与工单给的已合版本读数逐字一致；两组框下带差异 0.00%、与 `#selpanel` 不相交，全部 `[ OK ]`，`verdict=PASS (failures=0)` |
| **G-EA-06** | `git diff --stat origin/master...HEAD` | 6 文件全在白名单：`hud.css` + `ci/visual/scenario/worldbox/` 4 个（场景 sh、判据 py、判据 sh、选项 txt）+ `docs/reports/eventlog-anchor.md`；产品代码只动了 `hud.css` |
| 附：PR 检查 | `gh pr view 54 --json statusCheckRollup` | PR [#54](https://github.com/YuMo-233/worldbox/pull/54)：`build=SUCCESS`、`game-test=SUCCESS`（未合并） |

`git diff --stat origin/master...HEAD` 原文：

```
 .../scenario/worldbox/eventlog-anchor-gate.sh      |  28 +++
 .../scenario/worldbox/eventlog_anchor_gate.py      | 246 +++++++++++++++++++++
 .../scenario/worldbox/options-1536x864-scale2.txt  | 106 +++++++++
 ci/visual/scenario/worldbox/wbov-overlay.sh        |  61 ++++-
 docs/reports/eventlog-anchor.md                    | 165 +++++++++++++
 src/main/resources/worldbox/pages/hud/hud.css      |  49 ++--
 6 files changed, 620 insertions(+), 35 deletions(-)
```

**关于用例数**：工单基线是 `files=79 tests=542`。开工时基线是 PR #46 的 `b8a6e78`；按 `origin/master`
重放时 master 已前进（PR #48/#49/#53，36 个提交），其中带了 2 个测试文件 / 8 个用例，
所以当前基线上 `build/test-results` 是 81 文件 / 550 用例。**本次提交不含任何 Java/测试改动**
（`git show --stat` 只有 `hud.css` 与 `ci/visual/scenario/worldbox/*`），81 文件 / 550 用例全绿可直接当等价基线。

## 边界与未做

- 只改事件日志与左侧面板的落位，**没有动**其它面板尺寸、没有动预算接线、没有动 `#selpanel` 与矮档布局。
- `--wb-ov-ml` 变成 CSS 侧无人消费的变量：Java 侧仍按现状下发，留待后续预算重构时再清理（本轮不动接线）。
- 横幅带 [34,46] 与日志顶部 26..132 在主档重叠，是既有的 forced 调试态现象（AUI 层级在其上），本轮不处理。

## 复现

```bash
# 本地：构建 + 用例
./gradlew build --console=plain
./gradlew test --rerun-tasks --console=plain
# 本地：静态断言（hud.css 锚点）
awk '/^\.wb-log \{/,/^\}/' src/main/resources/worldbox/pages/hud/hud.css | grep -nE 'left:|top:|width:|max-height:|margin'
awk '/^\.wb-log \{/,/^\}/' src/main/resources/worldbox/pages/hud/hud.css | grep -nE 'left: 50%|margin-left: -88px|calc\(50%'   # 应无输出

# 云端：三组窗口 × 四态（g3 是 vh≥400 主档，d 态读 #panel 顶边）
gh workflow run visual.yml --ref YuMo-233/eventlog-anchor \
  -f scene=worldbox/wbov-overlay -f gate_script=ci/visual/scenario/worldbox/eventlog-anchor-gate.sh
# 产物：wbov/{g1,g2,g3}-{a,b,c,d}-*.txt（RECT 切片）、shots/wbov-g{1,2,3}-{a,b,c,d}.png
# 下载 artifact 后可本地重跑判据（不入库的临时目录）
python ci/visual/scenario/worldbox/eventlog_anchor_gate.py <产物目录>
```
