# Item 137：事件日志面板水平居中（主档）

## 结论

- `hud.css` `.wb-log` 主档（vh>=400）改为 `left:50%; margin-left:-88px; top:calc(50% - 140px)`。
  不用 `transform`（AUI 1.3.2 未见支持）；`calc()` 只用于 `top`（AUI 对 top/max-height 里 calc 的支持没问题，坑只在 max-width/max-height 的夹紧，见文件头注释）。
- 尺寸锚点全部不动：宽 176、字 9、行高 11、行数 8（矮档 5 行）。
- 矮档（vh<400）**保持 left:8 不居中**，只新增 `left:8px; margin-left:0` 覆盖（基类改成居中后矮档必须还原水平位置）；垂直布局原封不动（top:26 / #panel:103）。

## 主档几何（为什么是 -140）

面板矩形 `[vw/2-88, vh/2-140, 176, 106]`，对任意视口恒成立：

| 约束 | 不等式 | 成立条件 |
|---|---|---|
| 水平居中 | 左右边距差恒 0 | 任何 vw |
| 不压准星（中心±24） | 底边 `vh/2-34` ≤ 准星上缘 `vh/2-24`，恒缝 10px | 任何 vh |
| 不压横幅带 [34,46] | 顶边 `vh/2-140` ≥ 46 | vh ≥ 372（主档 ≥400 恒成立） |
| 不压 LLM 区（底 ≤ vh-110） | `vh/2-34 ≤ vh-110` | vh ≥ 152 |
| 不越界 | 顶 ≥ 0 需 vh ≥ 280；右 ≤ vw 需 vw ≥ 176 | 主档恒成立 |

## 矮档为什么不能居中（写死在注释里，别再试）

矮档竖带（状态条底 22 → LLM 面板顶 vh-100）在 240 档只有 118px，堆不下 日志 73 + 信息面板 63 + 选中面板 96 = 232px，只有左右分列。居中时（vw<540）日志与右侧 `#selpanel` 的 x 必重叠、y 同带，G177 ROOTS 判据（不放宽）直接挂。

## 探针 `tools/uiscale_check.py` 新增三判据（全纳入退出码，原四条未动）

1. **CENTER**（判据 5）：vh≥400 硬判左右边距差 ≤2px；vh<400 豁免（左右分列是唯一解）。
2. **CROSSHAIR**（判据 6）：全档硬判日志与屏幕中心 ±24px 方块不相交（矩形相交判）。
   矮档 left:8 时日志右缘 184 < 准星左缘 vw/2-24（vw≥416），自动过；vw=320 地板档会相交，属 item 117 既有边界（无实测档）。
3. **BANNER**（判据 7）：vh≥400 硬判与「视角被强制」横幅带 [34,46]（SandboxHud.renderForcedBanner，MARGIN=6 + LINE_HEIGHT=10×3，仅 forced 调试态绘制）垂直不相交；vh<400 豁免（12+48+100+22=182 > vh-73=167@240，物理无解；AUI 层级在横幅之上，实机后果仅是调试文案被遮 12px）。

新增 `--selftest`：8 个合成用例，三条判据各含 PASS/FAIL 用例。

## 验证读数

- `./gradlew build`：**BUILD SUCCESSFUL in 34s**（mcgate free=3.7GB ≥ 3GB，满足 G185；build 只含纯 JVM 单测，未起 MC 实例）。
- `python tools/uiscale_check.py --selftest`：**SELFTEST PASS：8 个合成用例全部符合预期**，exit=0。
- 端到端合成探针输出三份（`.tmp-item137/`，已删，可按本节矩形重造）：
  - 主档 769×432 新布局（eventlog 296.5,76,176,106）→ 全判据 OK，PASS，exit=0；
  - 矮档 427×240 布局（eventlog 8,26,176,73）→ CENTER/BANNER 豁免、CROSSHAIR OK，PASS，exit=0；
  - 旧布局（eventlog 8,163,176,106）→ `FAIL eventlog 事件日志不居中（差=577.0）`，exit=1。
- jar 抽验：`build/libs/worldbox-1.0.0.jar` 内 `worldbox/pages/hud/hud.css` 已含 `margin-left: -88px` 与矮档 `left: 8px` 覆盖。

## 已知边界（写进 PR，非本次引入）

- 主档 vw<540 且信息面板 `#panel` 实高 > `0.5vh-166` 时，展开的 #panel 与居中日志水平重叠（实测档位最小主档 vw=769，无实机档命中）。
- 320×240 地板档（无实测）：矮档日志 [8..184] 与准星方块 x [136..184] 相交，CROSSHAIR 判挂，属 item 117 既有边界。

## 实机拍图清单（待补，视觉槽归位后）

- 谁拍：主人（本工单不占视觉槽）。
- 三档：769×432（主档代表）、513×384（中间档）、427×240（矮档代表）；可加 1537×864 对照。
- 每档要 `/worldbox ui rects` 输出（跑 `python tools/uiscale_check.py <rects> --expect-vw … --expect-vh …`）。
- **拍图前必须清解压副本**：`HudResources.ensureExtracted()`（UI_VERSION="4"）是「version.txt 相同且 UI_FILES 齐全就跳过不覆盖」——本次不改 .java 即不改 UI_VERSION，实机默认加载旧副本。删除 `<gameDir>/apricity/worldbox/version.txt`（或整个 `hud/`）触发重拷，缺文件校验会逐文件补拷（先写 `.tmp` 再原子替换）。

## 改动范围

- `src/main/resources/worldbox/pages/hud/hud.css`（注释 + `.wb-log` 基类 + 矮档媒体查询覆盖）
- `tools/uiscale_check.py`（docstring、常数、check_center/check_crosshair/check_banner、--selftest、main 接入判据 5/6/7）
- 未动任何 `.java`；未动 `tools/g210_residents*.py`、`g104_war_gates.py`、`g167_plate_shape.py`；未新增 GATES 条目（G176/G177 口径未变，探针增强向后兼容）。
