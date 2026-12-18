# Item 257 小视口：城市面板按行定形 + 事件日志只画整行

## 结论

- 侧栏不再按「固定矩形」拍死，改成**按行定形**：高度 = 标题栏 `PANEL_CHROME`(19) + 行数 × `ROW_HEIGHT`(11)。小视口新增 `rail-small` 152×63 = 19 + 4×11，`form-rail-narrow` 140×44 只够 2 行，不再是 427×240 的落点。
- 事件日志只画**装得下的整行**，默认最多 4 行；藏起来的条数（含 `clearedSeq` 水位线以下的旧事件）在标题行右侧显示为独立的 `+N` 按钮，不在 `#log-handle` 拖拽区内。点击后面板按实测行高补高，位置不动，最多露 12 行；视口放不下时仍只画整行。可见行判定的浮点容差从 0.5px 收到 `1e-4`——0.5px 容差会让 10.9px 的槽位吞下 11px 的行，那正是半行的来源。
- 三条单测全绿，云端实拍两张。老的三个云端判据里 g1 的期望落点仍是 `rail-narrow 140×44`，本轮没动（见「已知未处理」）。

## 验收命令（三处同步：PR 描述 / 本报告 / Item 评论）

```bash
# 单测：本机不起 JVM，全部走云端 CI
gh pr checks 125
gh run view 49155995343 --log --job 151213544359 | grep -a 'G264\|G265\|G266'

# 聚合读数：从源码常量重算落点 / 行数 / 角标位置
python tools/item257_overlay_budget.py

# 云端实拍 + 几何判据（854×480 + guiScale 2 → GUI 视口 427×240）
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item257-small-viewport \
  -f scene=worldbox/wbov-overlay \
  -f gate_script=ci/visual/scenario/worldbox/item257-gate.sh \
  -f seed=20261206 -f timeout_minutes=70
```

## G264：427×240 下城市面板必须露够整行（红 → 绿）

改之前先让判据在旧代码上变红，红就是工单说的那件事：427×240 落到 `rail-narrow` 140×44，只有标题栏 + 2 行。

**红（run [49128510052](https://github.com/YuMo-233/worldbox/actions/runs/49128510052)，sha `57078fe0`）**

```text
OverlayBudgetSmallViewportTest > G264：427×240 选出的档位必须让城市面板露出至少 4 整行，且底边不出屏 FAILED
    org.opentest4j.AssertionFailedError: 427×240 选了 rail-narrow 140×44，城市面板只能露 2 整行（要 ≥ 4） ==> expected: <true> but was: <false>
        at app//com.yumo233.worldbox.client.ui.OverlayBudgetSmallViewportTest.g264CityPanelShowsAtLeastFourRows(OverlayBudgetSmallViewportTest.java:81)
861 tests completed, 1 failed
BUILD FAILED in 29s
```

**绿（run [49155995343](https://github.com/YuMo-233/worldbox/actions/runs/49155995343)，sha `e30aa237`）**

```text
OverlayBudgetSmallViewportTest > 四个已知落点：1537×864、513×288、427×241、320×240 各选哪一档、宽高从形态表现算 PASSED
OverlayBudgetSmallViewportTest > G264：427×240 选出的档位必须让城市面板露出至少 4 整行，且底边不出屏 STANDARD_OUT
    G264 落点表（视口 → 档名 宽×高 → 整行数）：
      1537×864 → rail-full 176×106 → 7 行（fits=true）
      513×288 → rail-compact 176×73 → 4 行（fits=true）
      427×241 → rail-small 152×63 → 4 行（fits=true）
      427×240 → rail-small 152×63 → 4 行（fits=true）
      320×240 → rail-narrow 140×44 → 2 行（fits=false）
OverlayBudgetSmallViewportTest > G264：427×240 选出的档位必须让城市面板露出至少 4 整行，且底边不出屏 PASSED
BUILD SUCCESSFUL in 28s
```

判据落在 `src/test/java/com/yumo233/worldbox/client/ui/OverlayBudgetSmallViewportTest.java` 的 `g264CityPanelShowsAtLeastFourRows`：
先建「视口 → 档位 → 行数 → fits」表，再断言 427×240 的行数 ≥ `OverlayBudget.MIN_PANEL_ROWS`、且 `AUI_RAIL_TOP + 高度 ≤ 视口高`；另外把 640×360 与 1280×720 的落点各钉一条 `rail-full`。

## G265：高度只够 2.4 行时画 2 行（不许半截）

判据在 `src/test/java/com/yumo233/worldbox/client/ui/EventLogRowsTest.java`，纯算术（不碰 MC / AUI），走 `EventLogRows.visible(...)`：

```text
EventLogRowsTest > G265：高度只够 2.4 行时画 2 行，绝不把第 3 行挤出半截 PASSED
EventLogRowsTest > G265/G266 连起来：装不下就停，藏的条数正好是余数 PASSED
```

实现侧：`EventLogPanel` 里原来的 `MIN_ROWS = 3` 兜底删掉了——它会在只剩 2 行空间时硬塞 3 行，正是半行的另一半来源。`EventLogRows.visible(...)` 先算装得下的整行数，`EventLogFold.visible(...)` 再套默认或展开的行数上限。

## G266：12 条画 3 行时藏 9 条（`+N` 角标）

```text
EventLogRowsTest > G266：12 条事件画 3 行时，藏起来的是 9 条（含水位线以下的旧事件） PASSED
```

角标 `N = all.size() - visible`，算的是**全部**事件，不按 `clearedSeq` 截断，所以水位线以下被清掉的旧事件也计入。以下为验收时 `tools/item257_overlay_budget.py` 从源码里数角标落点的原样输出：

```text
=== G266: where the '+N' hidden-row badge lives in the sources ===
src/main/resources/worldbox/pages/hud/eventlog.html 1 hit(s)
    src/main/resources/worldbox/pages/hud/eventlog.html:11 <div class="wb-log-title" id="log-title"><span class="wb-log-title-text" id="log-title-text"><translation>worldbox.log.title</translation></span><span id="log-more"></span></div>
src/main/resources/worldbox/pages/hud/hud.css  2 hit(s)
    src/main/resources/worldbox/pages/hud/hud.css:248 .wb-log-title-text {
    src/main/resources/worldbox/pages/hud/hud.css:258 .wb-log-more {
src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java 5 hit(s)
    src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java:71 /** 标题行右边 "+N" 角标的元素 id（hud.css 的 {@code .wb-log-more}）。 */
    src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java:72 private static final String MORE_ID = "log-more";
    src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java:283 setText(doc, "log-title-text", tr("worldbox.log.title"));
    src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java:482 more.getClassList().add("wb-log-more");
    src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java:484 more.getClassList().remove("wb-log-more");
```

## 聚合读数（`python tools/item257_overlay_budget.py`，原样）

```text
=== item 257 source constants (parsed from OverlayBudget.java) ===
ROW_HEIGHT = 11, PANEL_CHROME = 19, MIN_PANEL_ROWS = 4, panelHeight(4) = 63
AUI_RAIL_TOP = 26, AUI_GAP = 4
SMALL_VIEWPORT = 512x300, small caps width 0.38 / height 0.30

=== rail forms (RAIL_FORMS parsed from source) ===
form              width   height     rows    shareH
rail-full           176      106        7     44.2%
rail-compact        176       73        4     30.4%
rail-small          152       63        4     26.2%
rail-narrow         140       44        2     18.3%

=== landings (budget selection algorithm, nothing copied) ===
 1537x864   -> rail-full    176x106  7 rows  fits=True  stackedBottom=242 <= 864: True
  640x360   -> rail-full    176x106  7 rows  fits=True  stackedBottom=242 <= 360: True
 1280x720   -> rail-full    176x106  7 rows  fits=True  stackedBottom=242 <= 720: True
  513x288   -> rail-compact 176x73   4 rows  fits=True  stackedBottom=176 <= 288: True
  427x241   -> rail-small   152x63   4 rows  fits=True  stackedBottom=156 <= 241: True
  427x240   -> rail-small   152x63   4 rows  fits=True  stackedBottom=156 <= 240: True
  320x240   -> rail-narrow  140x44   2 rows  fits=False stackedBottom=118 <= 240: True

=== G264: 427x240 city panel whole rows >= 4 ===
427x240 -> rail-small 152x63 -> 4 rows : PASS
```

## 云端实拍 + 几何判据

run [49166572168](https://github.com/YuMo-233/worldbox/actions/runs/49166572168)（`conclusion=success`，sha `2b1cf7bf`）。场景 `worldbox/wbov-overlay` 的 g1 档就是 854×480 + GUI 缩放 2 → 视口 427×240；态 a 选中 city、态 b 不选中。判据脚本 `ci/visual/scenario/worldbox/item257-gate.sh` → `tools/overlay_audit/item257_gate.py`（`visual.yml` 只认 `gate_script` 的退出码）。原样输出：

```text
== Item 257 判据：小视口整行 ==  rect=/home/runner/work/worldbox/worldbox/ci-visual-out/worldbox/wbov-overlay/wbov shots=/home/runner/work/worldbox/worldbox/ci-visual-out/worldbox/wbov-overlay/shots
  预算接线：EVENTLOG vw=427 vh=240 form=form-rail-small size=152x63
  #eventlog x=6.0 y=93.0 w=152.0 h=63.0
  #selpanel x=269.0 y=26.0 w=152.0 h=63.0
  实拍图 wbov-g1-a.png 303775 字节
  实拍图 wbov-g1-b.png 289630 字节
PASS 小视口（427×240）落点 form-rail-small 152x63，事件日志只画整行（≤4 行），城市面板同档定宽
verdict=PASS (failures=0)
```

同一次运行里客户端自己打的预算行（从 `client.log` 取的原文）：

```text
[worldbox] 覆盖层预算 doc=worldbox/hud/panel.html page=PANEL vw=427 vh=240 form=form-rail-small size=152x63
[worldbox] 覆盖层预算 doc=worldbox/hud/selection.html page=SELECTION vw=427 vh=240 form=form-rail-small size=152x63
[worldbox] 覆盖层预算 doc=worldbox/hud/eventlog.html page=EVENTLOG vw=427 vh=240 form=form-rail-small size=152x63
[worldbox] RECT doc=worldbox/hud/eventlog.html el=#eventlog x=6.0 y=93.0 w=152.0 h=63.0
[worldbox] RECT doc=worldbox/hud/panel.html el=#selpanel x=269.0 y=26.0 w=152.0 h=63.0
```

两张图（`docs/debug_shots/` 不入库，路径如下）：

| 内容 | 路径 | 取图档位 |
|---|---|---|
| 选中城市时的城市面板（含事件日志） | `docs/debug_shots/item257-city-panel-854x480-gui2.png` | 854×480，GUI 缩放 2 → 427×240 |
| 事件日志窗口（无选中） | `docs/debug_shots/item257-eventlog-854x480-gui2.png` | 同上 |

## 为什么 rail-small 是 152×63

- 427×240 视口下 `rail-full` 176 宽超过小视口宽度上限 0.38 × 427 = 162.26，直接被 `fits()` 挡掉；能过的只有 140 与 152 宽那一档。
- `rail-narrow` 140×44 = 19 + 2×11，只露 2 整行 —— 这就是工单说的「县城高度下糊住」。
- 高度上限 0.30 × 240 = 72。19 + 4×11 = 63（26.2%）、19 + 5×11 = 74（30.8% 越界）。所以 4 整行是这一档能给的极限。
- 底线常数 `MIN_PANEL_ROWS = 4` 钉在 `OverlayBudget` 里，由 G264 这条单测咬住，没有散在 `if` 里拼出来的临时数。

## 与工单字面的差异（不改工单，原样记）

工单正文写的是城市面板「至少 6 整行」。427×240 下 6 行需要 19 + 6×11 = 85px，占视口 35.4%，已越过小视口 30% 的高度上限，也与主人在同一批拍板里定的「小视口不许糊住左半屏」相冲。实现按 **4 整行** 收口（`MIN_PANEL_ROWS = 4`），G264 的断言与云端绿灯用的都是 4。这条差异留在这里，等主人要不要抬上限再定。

## 已知未处理（要单独定夺，本轮不动）

1. **老的三个云端判据还把 g1 的落点写成 `rail-narrow 140×44`**：`tools/overlay_audit/wbov_overlay_gate.py:47,51`、`eventlog_gate.py:9,71`、`item175_gate.py:24,237`。它们不在本工单范围内，本轮一行没动；下次谁跑它们，427×240 会按旧落点对不上。要一并收口得单独开一条。
2. **`#selpanel` 的框已经是 4 行了，但页面里固排 7 条 stat 行**。云端实测行位 y=41/52/63/74/85/96/107（每条 11 高），框底在 89 —— 第 5 条起落在框外。小视口保留哪几条、还是改成可滚动，属于产品取舍（工单只给了「露够整行 或 明确可滚动」两个方向，没说是哪几条），本轮没定。
3. `ci/visual/scenario/worldbox/wbov-overlay.sh` 里 g1 的头注释仍写 `rail-narrow 140×44`，已过期；改它会把上面第 1 条一起牵动，所以一并留给那一条。

## 改了哪些文件

```text
src/main/java/com/yumo233/worldbox/client/ui/OverlayBudget.java       按行定形 + rail-small
src/main/java/com/yumo233/worldbox/client/ui/EventLogRows.java        新增：整行算术（纯函数）
src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java       去掉 MIN_ROWS 兜底，接可见行 + "+N"
src/main/resources/worldbox/pages/hud/eventlog.html                   标题行拆成文字 + 角标两个 span
src/main/resources/worldbox/pages/hud/hud.css                         --wb-ov-h 接预算、小视口媒体查询
src/test/java/com/yumo233/worldbox/client/ui/EventLogRowsTest.java    新增 G265/G266
src/test/java/com/yumo233/worldbox/client/ui/OverlayBudgetSmallViewportTest.java  G264
src/test/java/com/yumo233/worldbox/client/ui/OverlayBudgetMappingTest.java       落点表
tools/item257_overlay_budget.py                                      聚合读数（本报告的数字全来自它）
tools/overlay_audit/item257_gate.py                                  云端几何判据
ci/visual/scenario/worldbox/item257-gate.sh                          判据入口薄壳
```

`hud.css` 里没有碰任何 `.wb-diplo*` 规则。
