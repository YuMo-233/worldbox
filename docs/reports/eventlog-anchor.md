# worldbox 事件日志换到城市信息下面（eventlog-anchor）

日期：2026-12-09 ｜ 分支：`YuMo-233/eventlog-anchor`（PR [#54](https://github.com/YuMo-233/worldbox/pull/54)，**未合并**）
｜ 类型：浮层落位 + 预算接线修正（不改玩法逻辑、不动 `/worldbox` 指令语义、不改任何 id/class 名）

> **锚点口径**：下文的「面板顶 + 档位高 + 4」及云端读数只对应本轮留档。左侧 `#panel` 已退役，`#eventlog` 不再按它的底边顺延；`hud.css` 的 `.wb-log` 基础规则为 `left: 6px; top: 50px`，宽高仍走 RAIL。注意：`max-height: 400px` 的媒体规则仍将 `top` 覆盖为 `calc(54px + var(--wb-ov-h, 63px))`，不能把 `50px` 当作所有档位的实测值。布局变更见[左侧面板退役报告](item414-retire-left-panel.md)。

## 一句话结论

城市信息 `#panel` 在所有档位统一贴左上（`left:6 / top:26`），事件日志排在它**下面**：
顶边 = `26 + 档位高 + 4` = **136 / 103 / 74**（主档 / 紧凑 / 窄档），宽高重新吃 OverlayBudget 的
RAIL 形态（`176×106` / `176×73` / `140×44`），右侧 `#selpanel` 一行没动。云端三组窗口 × 四态
（12 态，run [48262918860](https://github.com/YuMo-233/worldbox/actions/runs/48262918860)）锚点判据
`verdict=PASS (failures=0)`；item 175 的语言/换行场景复跑（run
[48265962402](https://github.com/YuMo-233/worldbox/actions/runs/48265962402)，zh_cn）`verdict=True`；
本地 `build` + `test` 全绿（`files=88 tests=607 failures=0 errors=0`）。

## 一、本轮口径（2026-12-09 主人看图拍板）

| 项 | 定案 |
|---|---|
| `#panel`（城市信息，selection.html） | `left:6px; top:26px`，**所有档位统一**（不再随日志底边顺延） |
| `#eventlog`（事件日志） | 顶边 = 面板顶 26 + 本档位高 + 4 → **136 / 103 / 74**；宽高 = 本档位预算 |
| `#selpanel`（右侧选中面板） | **不动**（`right:6 / top:26`） |
| 尺寸来源 | 三块浮层同一份 OverlayBudget（`Kind.RAIL`），Java 每 tick 下发 `--wb-ov-w / --wb-ov-h` |

为什么这么排（协调者转述的拍板理由）：日志底边三档分别是 118 / 176 / 242，对应视口高 240 / 288 / 432，
都在 `vh − 100`（140 / 188 / 332）**以内**，三档都不压底部 LLM 聊天区；若改成「日志不动、只把城市信息
挪到下面」，g1/g2 的日志底边会越过这条线。所以选「信息在上、日志在下」。

### 本报告覆盖的两处旧口径

1. **本分支早期版本**：`#eventlog` 贴左上 `top:26`、`#panel` 顺延到 `136`（正好上下相反）。本报告替代它。
2. **master 的 item 175 阶段二**（`15bb5f4`）：事件日志「固定 176×106 + 左侧正中
   `left:6 / top:50% / margin-top:-53`、不接预算」。本报告把这两点回退掉，**文案特性全部保留**（见第三节）。

## 二、改动清单

| 文件 | 改法 | 为什么 |
|---|---|---|
| `src/main/resources/worldbox/pages/hud/hud.css` | `.wb-log` → `left:6px; top:calc(30px + var(--wb-ov-h, 106px)); margin-top:0`；新增 `#eventlog{width:min(var(--wb-ov-w,176px),calc(100vw - 16px)); height:var(--wb-ov-h,106px)}`；矮档 `@media (max-height:400px)` 只留日志首帧兜底 `top:calc(30px + var(--wb-ov-h, 73px))`；文件头纵向锚点段与预算段注释改写 | 位置按档位定死，宽高吃预算；`var()` 带 fallback = 原固定值，首帧不塌 |
| `src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java` | `applyOverlayBudget` 的 switch 恢复 `case EVENTLOG_PATH -> AuiHudScale.OverlayPage.EVENTLOG;`，删掉「EVENTLOG_PATH 故意不映射」的注释，javadoc 改成「三块都接预算」 | 日志宽高重新由预算决定；隐藏/展开的其它逻辑没动 |
| `src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java` | **只改注释**：锚点说明改成新布局，`padding-top` 那段降级为「面板内容超高」的兜底 | 新布局下 `panelBottom ≤ 26 + 档位高`（`#panel` 的 `max-height` 就是档位高），恒小于日志顶边，Java 不用改行为；收行与保底 3 行不变 |
| `tools/overlay_audit/wbov_overlay_gate.py` | 回退 item 175 加的两处放水：删掉 `{eventlog,panel}` 相交例外、有选中态恢复检查 `#eventlog` 预算宽 | 日志和面板现在上下不重叠，放水条款会掩盖真回归 |
| `tools/overlay_audit/eventlog_gate.py` | 断言从「固定 176×106、两组尺寸一致」改成按档位（g1 `140×44` 顶 74 / g2 `176×73` 顶 103）；行数/行高/越框容忍度按档位给 | 两组尺寸不再相同，旧断言会假红；窄档 44px 里每行 23.4px，保底 3 行必然有 2 行溢出布局盒（被 `overflow-y:hidden` 裁住） |
| `ci/visual/scenario/worldbox/eventlog_anchor_gate.py` | 断言反成「`#panel` 顶边=26」「`#eventlog` 顶边 ≥ 面板底+4」「宽高=档位」 | 判据跟着新口径走 |
| `ci/visual/scenario/worldbox/{wbov-overlay.sh,eventlog-i18n.sh}` | **只改文件头/段落注释** | 注释里的旧锚点（左中、`136 = 106+26+4` 那种写法）会误导下一个人改回去 |
| `docs/reports/eventlog-anchor.md` | 本文件 | — |

产品代码只动了 `client/ui/` 三个文件（其中 `EventLogPanel.java` 只有注释）+ `hud.css`。

## 三、对 item 175 的覆盖与保留

**覆盖（两点）**：① 固定 `176×106` → 按档位（`176×106 / 176×73 / 140×44`）；
② 左侧正中 `top:50% / margin-top:-53` → `top = 26 + 档位高 + 4`。

**保留（全都没动）**：

- 文案走翻译键（`worldbox.log.*`，中英各一份）——本轮没碰任何语言文件或文案代码；
- 长句整行换行（`.wb-log-row` 块级流 + `NormalFlow.layoutTextRun`，`flex` 会拿到 0 折行宽度那个坑还在注释里）；
- 关键动作金色（`§6/§r` 段的 `wb-log-day`/动词金色，`eventlog_gate.py` 仍按 `GOLD=(255,210,74)` 数像素）；
- 装不下收行（`EventLogPanel.fitToPanel` 按剩余高度隐藏旧行、保底 `MIN_ROWS=3`，逻辑一行没改）；
- `overflow-y:hidden`（行绝不画到框外，像素「框下带」判据仍是 0.00%）。

上面的保底行数和下方读数是锚点验收时的口径。事件日志默认最多露 4 行；点标题右侧的 `+N` 只补高、不挪位置，按实测行高和视口余量最多露 12 行。展开高度随行数写入 `eventlog-pos.txt`；重开时若高度仍适合视口，就按保存的高度恢复（`EventLogPanel.expand()` / `applySavedHeight()`）。

## 四、云端取证（三组窗口 × 四态）

```bash
gh workflow run visual.yml --ref YuMo-233/eventlog-anchor \
  -f scene=worldbox/wbov-overlay \
  -f gate_script=ci/visual/scenario/worldbox/eventlog-anchor-gate.sh
# 产物：wbov/{g1,g2,g3}-{a,b,c,d}.txt（RECT 切片）+ shots/wbov-g{1,2,3}-{a,b,c,d}.png
```

判据脚本 `eventlog_anchor_gate.py` 分两层：**第一层**原样复用 `wbov_overlay_gate.py`（占宽、不相交、
不出屏、无选中不占位、行裁剪像素带），**第二层**判锚点。结论只认末行 `verdict=`。

### 4.1 锚点读数（run 48262918860，`verdict=PASS (failures=0)`）

| 组 / 窗口 / GUI 视口 | 档位 | 态 | `#eventlog` | 顶边 | 底边 / vh | `#panel` | `#selpanel` |
|---|---|---|---|---|---|---|---|
| g1 / 854×480@gui2 / 427×240 | `rail-narrow 140×44` | a | 140×44 @(6,74) | **74** | 118 / 240 | 隐藏 | 140×44 @(281,26) |
| g1 | | b | 140×44 @(6,74) | 74 | 118 / 240 | 隐藏 | — |
| g1 | | c | 日志关（无 RECT） | — | — | 隐藏 | — |
| g1 | | d | 140×44 @(6,74) | 74 | 118 / 240 | **顶边 26.0**，140×44，底 70 | — |
| g2 / 1536×864@gui3 / 512×288 | `rail-compact 176×73` | a | 176×73 @(6,103) | **103** | 176 / 288 | 隐藏 | 176×73 @(330,26) |
| g2 | | b | 176×73 @(6,103) | 103 | 176 / 288 | 隐藏 | — |
| g2 | | c | 日志关 | — | — | 隐藏 | — |
| g2 | | d | 176×73 @(6,103) | 103 | 176 / 288 | **顶边 26.0**，176×73，底 99 | — |
| g3 / 1536×864@gui2 / 768×432 | `rail-full 176×106` | a | 176×106 @(6,136) | **136** | 242 / 432 | 隐藏 | 176×96 @(586,26) |
| g3 | | b | 176×106 @(6,136) | 136 | 242 / 432 | 隐藏 | — |
| g3 | | c | 日志关 | — | — | 隐藏 | — |
| g3 | | d | 176×106 @(6,136) | 136 | 242 / 432 | **顶边 26.0**，176×106，底 132 | — |

三档顶边与公式逐字对上：`74 = 26+44+4`、`103 = 26+73+4`、`136 = 26+106+4`。
d 态（关右侧面板开关 + 选中 `city:1`）是唯一能读到 `#panel` 的态：它的顶边恒 26，高度正好等于档位高
（`max-height` 就是 `--wb-ov-h`），所以「日志顶边 ≥ 面板底 + 4」在 d 态成立且有余量 0。

### 4.2 原始 RECT 与预算接线行

```
RECT-BEGIN guiScale=2 window=854x480 gui=427x240 lang=en_us        # g1
RECT doc=worldbox/hud/eventlog.html el=#eventlog x=6.0 y=74.0 w=140.0 h=44.0
覆盖层预算 doc=worldbox/hud/eventlog.html page=EVENTLOG vw=427 vh=240 form=form-rail-narrow size=140x44
RECT doc=worldbox/hud/selection.html el=#panel  x=6.0 y=26.0 w=140.0 h=44.0     # g1-d
RECT doc=worldbox/hud/panel.html     el=#selpanel x=281.0 y=26.0 w=140.0 h=44.0 # g1-a

RECT-BEGIN guiScale=3 window=1536x864 gui=512x288 lang=en_us       # g2
RECT doc=worldbox/hud/eventlog.html el=#eventlog x=6.0 y=103.0 w=176.0 h=73.0

RECT-BEGIN guiScale=2 window=1536x864 gui=768x432 lang=en_us       # g3
RECT doc=worldbox/hud/eventlog.html el=#eventlog x=6.0 y=136.0 w=176.0 h=106.0
覆盖层预算 doc=worldbox/hud/eventlog.html page=EVENTLOG vw=768 vh=432 form=form-rail-full size=176x106
```

`page=EVENTLOG` 这行是 `AuiHud.applyOverlayBudget` 打出来的，等于证明事件日志**重新接进了预算**
（item 175 阶段二那份实现里不会有这一行）。

占宽：g1 `140 / 427 = 32.8%`、g2 `176 / 512 = 34.4%`、g3 `176 / 768 = 22.9%`，都在 50% 以内；
三态里 `#eventlog` 与 `#selpanel` 均不相交、无一块出屏。

### 4.3 日志行与像素（裁在框内，没画到框外）

| 组 | 行布局盒 | 整行在框内 / 跨底边 / 框外 | 框内带（阳性对照） | 框下带 | 噪声带 |
|---|---|---|---|---|---|
| g1（框 74..118） | 3 行，y=90.0..160.2（每行 23.4） | 1 / 1 / 1 | 99.69% | **0.00%** | 0.00% |
| g2（框 103..176） | 3 行，y=119.0..189.2（每行 23.4） | 2 / 1 / 0 | 96.21% | **0.00%** | 0.00% |
| g3（框 136..242） | 3 行，y=152.0..222.2（每行 23.4） | 3 / 0 / 0 | 97.77% | **0.00%** | 0.00% |

「框下带 0.00% ≈ 噪声水平」⇒ 溢出的布局行被 `overflow-y:hidden` 裁住，屏幕上一个像素都没多画。

### 4.4 已知代价：窄档（`140×44`）整行只剩 1 行

item 175 之后每行是**折行后的块**（实测 23.4px = 两行文字），不是单行 11px。窄档 44px 减去标题 13 与
内边距 7 只剩约 24px ⇒ 1 行整行 + 半行。Java 的 `MIN_ROWS=3` 保底仍让 3 个布局盒存在（剩下的被裁），
所以视觉上「1 行完整 + 1 行露头」。紧凑档 2 行整行 + 半行，主档 3 行整行。

要让窄档多露几行只有两条路，**都不在本条范围**：① 给窄档抬预算高度（`OverlayBudget` 的 RAIL 形态表，
属 item 160 的地盘）；② 去掉 item 175 的 `MIN_ROWS=3` 保底（那是「装不下也至少画 3 行」的既定设计）。
本轮只把实测记在这里，供主人决定。

## 五、item 175 场景复跑（`eventlog-i18n`，语言/换行/金色）

判据 `tools/overlay_audit/eventlog_gate.py` 已按档位改写，跑法：

```bash
gh workflow run visual.yml --ref YuMo-233/eventlog-anchor \
  -f scene=worldbox/eventlog-i18n \
  -f gate_script=ci/visual/scenario/worldbox/eventlog-i18n-gate.sh -f lang=zh_cn
```

- run [48262924945](https://github.com/YuMo-233/worldbox/actions/runs/48262924945)（en_us，**旧口径判据**）：
  `verdict=False`，失败项只有三条 `超出框底太多`——那是窄档 44px 里每行 23.4px、保底 3 行必然溢出布局盒，
  旧断言按主档写死「只能 1 行超出且 ≤13px」，属判据过严，不是产品回归。同一份产物用改好的判据本地复跑
  `verdict=True`。
- run [48265962402](https://github.com/YuMo-233/worldbox/actions/runs/48265962402)（zh_cn，新判据）：
  `verdict=True`。读数：g1 `rail-narrow x=6.0 y=74.0 w=140.0 h=44.0`、3 行、金色像素 769；
  g2 `rail-compact x=6.0 y=103.0 w=176.0 h=73.0`、3 行、金色像素 3637；两组 `lang=zh_cn` 与 options 一致。

## 六、门禁（G-EA-01..06）

| 门禁 | 命令 | 实测（2026-12-09；`build`/`test` 在最终 head 上重跑，静态断言与云端读数取自 `e45eb62`，其后提交只改注释与本报告，不动选择器与数值） |
|---|---|---|
| **G-EA-01** | `./gradlew clean build --console=plain` | `BUILD SUCCESSFUL in 30s`（8 tasks，6 executed，2 from cache）；产物 `build/libs/worldbox-1.0.0.jar` 1383172 B |
| **G-EA-02** | `./gradlew test --rerun-tasks --console=plain` | `BUILD SUCCESSFUL in 38s`；`build/test-results/test/*.xml` 汇总 → `files=88 tests=607 skipped=0 failures=0 errors=0`（本轮无 Java 行为改动，测试数与 master 合并后一致） |
| **G-EA-03**（锚点静态断言） | `awk '/^\.wb-log \{/,/^\}/' src/main/resources/worldbox/pages/hud/hud.css \| grep -nE 'left:\|top:\|width:\|height:\|margin'` | `left: 6px` / `top: calc(30px + var(--wb-ov-h, 106px))` / `margin-top: 0` / `width: 176px` / `height: 106px` |
| G-EA-03（日志吃预算） | `awk '/^#eventlog \{/,/^\}/' …hud.css` | `width: min(var(--wb-ov-w, 176px), calc(100vw - 16px));` `height: var(--wb-ov-h, 106px);` |
| G-EA-03（面板顶边统一 26） | `awk '/^\.wb-panel,$/,/^\}/' …hud.css \| grep -nE 'position\|top:'` + `awk '/^\.wb-sel \{/,/^\}/' …hud.css` | 共同块 `position: fixed;` + `top: 26px;`（选择器在 CSS 里是 `.wb-panel,` 换行 `.wb-sel {`，别按单行 grep）；`.wb-panel{left:6px;width:176px;max-height:40vh}`；`.wb-sel{right:6px;width:176px;max-height:40vh}`（右侧没动） |
| G-EA-03（居中/负半宽残留） | `grep -n 'left: 50%\|margin-top: -53\|margin-left: -88\|wb-ov-ml' …hud.css` | 剩余 3 处 `left: 50%`，均非日志（`.wb-place` `:271`、`.wb-setup` `:339`、`.wb-diplo` `:764`，行号随本文件注释增行而移）；`margin-top:-53` / `margin-left:-88` / `wb-ov-ml` **零命中** |
| G-EA-03（接线恢复） | `grep -n 'EVENTLOG_PATH\|OverlayPage.EVENTLOG' src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java` | `:506 case EVENTLOG_PATH -> AuiHudScale.OverlayPage.EVENTLOG;`（另有 `:393` 常量、`:397` HUD_PATHS、`:633/:643` 探针） |
| **G-EA-04** | 见第四节跑法 | run [48262918860](https://github.com/YuMo-233/worldbox/actions/runs/48262918860) `completed success`，12 态全 `[ OK ]`，末行 `verdict=PASS (failures=0)`；三档顶边 74 / 103 / 136 与公式逐字一致 |
| **G-EA-05** | 同 G-EA-04 + `eventlog-i18n` 组 | run [48265962402](https://github.com/YuMo-233/worldbox/actions/runs/48265962402) `verdict=True`；g1 `140×44 @(6,74)`、g2 `176×73 @(6,103)`，行数 3/3、金色像素 769/3637 |
| **G-EA-06** | `git diff --stat origin/master...HEAD` | 11 文件 829+/98−，全在白名单：`hud.css` + `client/ui/{AuiHud,EventLogPanel}.java` + `tools/overlay_audit/{wbov_overlay_gate,eventlog_gate}.py` + `ci/visual/scenario/worldbox/` 5 个（含 master 带来的 `eventlog-i18n.sh` 只改注释）+ 本报告 |
| 附：PR 检查 | `gh pr view 54 --json statusCheckRollup` | PR #54 head `6a24e00`，`MERGEABLE / CLEAN`；run [48270092055](https://github.com/YuMo-233/worldbox/actions/runs/48270092055) `build` **success 42s** + `game-test` **success 4m28s**（前一个 head `84f0738` 的 run 48268479934 同样双绿：1m12s / 4m07s）；**未合并**，按主人要求等复跑后再说 |

`git diff --name-only origin/master...HEAD` 原文：

```
ci/visual/scenario/worldbox/eventlog-anchor-gate.sh
ci/visual/scenario/worldbox/eventlog-i18n.sh
ci/visual/scenario/worldbox/eventlog_anchor_gate.py
ci/visual/scenario/worldbox/options-1536x864-scale2.txt
ci/visual/scenario/worldbox/wbov-overlay.sh
docs/reports/eventlog-anchor.md
src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java
src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java
src/main/resources/worldbox/pages/hud/hud.css
tools/overlay_audit/eventlog_gate.py
tools/overlay_audit/wbov_overlay_gate.py
```

实拍（只存盘，`docs/debug_shots/` 已 gitignore，不入库）：
`docs/debug_shots/eventlog-anchor-48262918860/wbov-g{1,2,3}-{a,b,c,d}.png`（12 张，非黑比例
0.9988~0.9995，首拍即过、无重拍）。

## 七、边界与未做

- **没碰名牌层**（item 175 另一条工单 `ctx_c94305071ade` 的地盘）：只改了事件日志与 `#panel` 的落位，
  `AuiHud` 里与名牌/其它浮层相关的代码一行没动。
- **没动 `#selpanel`**：右侧面板仍 `right:6 / top:26`，`max-height` 仍是档位高（g3 实测 176×96，
  内容驱动、未撑满 106）。
- **没动玩法与指令语义**：`/worldbox ui rects`、`ui panel off/on`、`ui select` 全部照旧。
- 横幅带 `[34,46]` 在矮档仍与日志顶边重叠（forced 调试态提示、AUI 层级在其上），本轮不处理。
- 窄档只露 1 行整行（第 4.4 节），两条修法都超出本条范围，留给主人定。
- **已知 flaky（与本条无关）**：`e45eb62` 的 CI（run
  [48265947882](https://github.com/YuMo-233/worldbox/actions/runs/48265947882)）`game-test` 红一条
  `m5_sculpt_raise_and_undo`：`M5-4 撤销后 (266,66,34) 没复原：原 Block{minecraft:short_grass}，
  现 Block{minecraft:air}`。同 commit 之前一次 CI（48263872183）绿、最终 head 的 CI（48268479934）也绿，
  且本条改动只有 CSS 落位与判据脚本，碰不到雕刻撤销 → 判为既有 flaky，不属本条回归。

## 八、复现

```bash
./gradlew clean build --console=plain
./gradlew test --rerun-tasks --console=plain
awk '/^\.wb-log \{/,/^\}/' src/main/resources/worldbox/pages/hud/hud.css | grep -nE 'left:|top:|width:|height:|margin'

gh workflow run visual.yml --ref YuMo-233/eventlog-anchor \
  -f scene=worldbox/wbov-overlay -f gate_script=ci/visual/scenario/worldbox/eventlog-anchor-gate.sh
# 下载 artifact 后可离线复跑判据（不入库的临时目录）
python ci/visual/scenario/worldbox/eventlog_anchor_gate.py <产物目录>/wbov
```
