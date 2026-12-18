# worldbox HUD 覆盖层尺寸复核（wb-overlay-audit）

日期：2026-12-08 ｜ 分支：`YuMo-233/wb-overlay-audit` ｜ 类型：取证 + 结论（不改观感）

> **取证口径**：下文的三块覆盖层、尺寸表与门禁读数均为本次审计的留档。`OverlayAuditProbe` 的审计清单只含 `#eventlog` 和右上 `#selpanel`；左侧 `#panel` 已退役，不能用下文的左侧面板列作为复测要求。见[左侧面板退役报告](item414-retire-left-panel.md)。

## 一句话结论

三组窗口×档位里，事件日志 / 信息面板 / 选中面板 **没有一块超出 yumoai 覆盖层预算的 rail-full（176×106，45%×45%）**；
「太大」不是像素超了 cap，而是 GUI 视口在小窗口档位缩到 427×241 / 513×288 后，**固定 176px 宽的面板占屏比天然逼近上限**：
854×480@2 时面板宽占 41.2%（离 45% 上限只剩 3.8 个点）、选中面板高占 39.8%，两块叠起来吃掉视口约 28.9% 面积。

## 取证方法

- 本机视觉槽实拍（云端 `visual.yml` 的 Xvfb 固定 1280×800，做不了 1536×864，且云端无窗口/档位运行时接口）。
- 3 组「窗口 × GUI 档位」：1536×864@1、1536×864@3、854×480@2；每组三张图（存 `docs/debug_shots/overlay-audit/`，gitignore，不读回）：
  - `s<档>-<W>x<H>-hud.png`：状态条 + 事件日志 + 左侧信息面板，无选中；
  - `s<档>-<W>x<H>-sel.png`：同上 + 右侧选中面板（`/worldbox ui select "city:1"`）；
  - `s<档>-<W>x<H>-off.png`：`ui hud off` + `ui panel off` 的纯地形参照（同机位）。
- 每组 `hud` / `sel` 两状态各跑一次 `/worldbox ui rects`（客户端指令通道），按日志字节偏移截取、GBK→UTF-8，落 `rects-s<档>-<W>x<H>-<状态>.txt`。
- 尺寸取探针输出的 GUI 像素；占屏比 = 面板宽高 ÷ AUI 报的 `gui` 视口宽高（即 `window / guiScale`，AUI 四舍五入）。
- 尺子：yumoai `OverlayBudget.java`（PR #18 分支 `YuMo-233/aui-overlay-budget`，commit `24255ab`）原样拷入 `src/main/java/com/yumo233/worldbox/client/ui/OverlayBudget.java`（仅改 package），逻辑零改动。

## 尺寸表（终版，sel 状态；数据由 OverlayAuditProbe 从探针日志生成）

| 组 | 状态 | GUI 视口 | #eventlog 事件日志 | #panel 信息面板 | #selpanel 选中面板 | 预算形态 | 判定 |
|---|---|---|---|---|---|---|---|
| s1-1536x864 | sel | 1537×864 | 176×106 11.5%×12.3% | 0×0 0.0%×0.0% | 176×96 11.5%×11.1% | rail-full 176×106 | WITHIN |
| s2-854x480 | sel | 427×241 | 176×73 41.2%×30.3% | 0×0 0.0%×0.0% | 176×96 41.2%×39.8% | rail-full 176×106 | WITHIN |
| s3-1536x864 | sel | 513×288 | 176×73 34.3%×25.3% | 0×0 0.0%×0.0% | 176×96 34.3%×33.3% | rail-full 176×106 | WITHIN |

补充（hud 状态，无选中时 #panel 才显示）：

| 组 | GUI 视口 | #eventlog | #panel（信息面板） | 两面板合计占屏面积 |
|---|---|---|---|---|
| s1-1536x864 | 1537×864 | 176×106 11.5%×12.3%（y=292，水平居中 x=680.5） | 176×63 11.5%×7.3%（x=6,y=26） | 2.2% |
| s2-854x480 | 427×241 | 176×73 41.2%×30.3%（x=8,y=26） | 176×63 41.2%×26.1%（x=6,y=103） | 23.3% |
| s3-1536x864 | 513×288 | 176×73 34.3%×25.3%（x=8,y=26） | 176×63 34.3%×21.9%（x=6,y=103） | 16.2% |

- `#panel` 在 sel 状态变 0×0：打开选中面板时左侧信息面板会折叠隐藏，属现有设计，不是缺格。
- 事件日志位置随档位切换：vh≥400 时水平居中（`left:50% + margin-left:-88px`）且 `top=calc(50% - 140px)`（@1 实测 x=680.5 y=292，正是 1537/2−88、432−140）；
  vh<400 触发 `@media (max-height:400px)` 后落左上角（@2/@3 实测 x=8 y=26），高度从 106 压到 73。

## 预算对照（尺子：`OverlayBudget.budget(RAIL, vw, vh)`）

- 三组预算形态均为 `RAIL/rail-full 176×106 cap=45%×45% fits=true`（RAIL 类按视口取「能装下的最大形态」）。
- 逐格余量（宽×高）：s1 事件日志余 1361×758（占屏 11.5%×12.3%）、选中面板余 1361×768；
  s2 事件日志余 251×135（41.2%×30.3%）、选中面板余 251×145（41.2%×39.8%）、信息面板余 251×178；
  s3 事件日志余 337×182（34.3%×25.3%）、选中面板余 337×192（34.3%×33.3%）、信息面板余 337×225。
- **9 格全 WITHIN，0 格 EXCEEDS**：没有面板需要为「超预算」而缩。
- 但注意余量分布：s2 的宽度余量只有 251px（视口 427 的 58.8%）等义于面板宽已用掉 cap 的 91.6%；@3 用掉 cap 的 76%。档位越低，剩余宽度越少。

## 结论

1. **“太大”不是尺寸超了 cap**：三档的 176×106 都在 rail-full 预算内，且事件日志在 vh<400 时自己已降级到 73 高（等价 rail-compact 高度），说明现有 CSS 媒体查询已做了一档降级。
2. **真正的挤点在视口，不在面板**：854×480@2 的 GUI 视口只有 427×241，固定 176px 宽即 41.2%；3 档 513×288 也到 34.3%。两块面板叠起来 23.3%（@2 hud）/ 16.2%（@3 hud），加上状态条 22px 和选中面板高 96px，小屏上一半视野被覆盖层吃掉是观感问题，不是超预算问题。
3. **选中面板 176×96 是个“中间态”**：它既不等于 rail-full 高 106、也不等于 rail-compact 高 73，属于内容高度驱动（40vh 上限在 @2/@3 都没顶到）；若未来要按档位降级，它是第一压缩对象（降到 73 高可再省 23px）。
4. **要防的是“叠加”而不是“单块”**：以 s2 为例，视口宽 427 已被事件日志吃掉 41.2%，再开一个 LLM 聊天栏（最小 320px 宽）就是 320/427=74.9%，必然叠盖或挤出视口——单块预算通过不代表组合通过。

## 建议

- **不动现有 nominal 尺寸，也不改 `hud.css`**（本轮只取证）；OverlayBudget 的 `budget(RAIL, vw, vh)` 已经能把“装不下”判出来，缺的是调用方。
- **「开 LLM 聊天自动收侧栏」可行，且不需要新机制**：
  - 现有开关已够：`SandboxUiCommands` 的 FLAGS 里已有 `hud` / `panel` 的 on/off，`/worldbox ui hud off`、`/worldbox ui panel off` 就是“收侧栏”的现成动作；
  - 判定用尺子：聊天栏打开时以 `budget(RAIL, vw, vh)` 的 `fits` 或“剩余宽度 < 聊天栏宽”为条件，自动把信息面板+事件日志降级/收起；
  - 需要补的是**理由栈**（reason stack）：用户手动开关是最高优先级，聊天自动收是临时理由，聊天关闭后按栈还原，避免“自动收”覆盖用户选择。这是命令层小改，不碰渲染。
- 若只想先缓解小屏观感：把 `#selpanel` 在 vh<400 时的高度上限从 96 收到 73（与事件日志同档），@2 可把选中面板高占比从 39.8% 降到 30.3%；仍属观感改动，另开工单。

## 复现

```bash
bash tools/overlay_audit_driver.sh        # 取槽 → 三组取证 → 还槽（截图与 rects 落 docs/debug_shots/overlay-audit/）
java -Dfile.encoding=UTF-8 -cp build/overlay-audit com.yumo233.worldbox.audit.OverlayAuditProbe docs/debug_shots/overlay-audit
bash tools/overlay_audit_gate.sh          # G-AUDIT-01..05
```

## 门禁

| 门禁 | 命令 | 实测（2026-12-08） |
|---|---|---|
| G-AUDIT-01 | `bash tools/overlay_audit_gate.sh 01` | `BUILD SUCCESSFUL in 6s`；`G-AUDIT-01 PASS: BUILD SUCCESSFUL` |
| G-AUDIT-02 | `bash tools/overlay_audit_gate.sh 02` | `BUILD SUCCESSFUL in 31s`；`files=65 tests=451 failures=0 errors=0 skipped=0`（基线 451） |
| G-AUDIT-03 | `bash tools/overlay_audit_gate.sh 03` | 6 份 rects（3 组×hud/sel；s1 hud 84 行 / sel 114 行），探针 `6 个样本、3 组；预算超限 0；校验失败 0`，表 3 行、缺格 0 |
| G-AUDIT-04 | `bash tools/overlay_audit_gate.sh 04` | 15 格明细全 `WITHIN`；三组均 `budget=RAIL/rail-full 176x106 cap=45%x45% fits=true` |
| G-AUDIT-05 | `bash tools/overlay_audit_gate.sh 05` | `改动只在 OverlayBudget 拷贝 / 审计脚本 / 报告`；`hud.css 未改`；收尾 `ALL G-AUDIT PASS` |

GATES.md 对应条目为 G298–G302（该文件被 `.gitignore:67` 忽略，只在本地维护）。

两个坑（写进门禁实测，别踩第二次）：
- 门禁脚本**不要先改 `JAVA_HOME` 再调 gradlew**：会切 Gradle daemon 环境，test worker 对全部用例报 `ClassNotFoundException`（0 测试执行）；固定 javac 路径要单独存 `JAVAC` 变量。
- 改动范围门禁的基线**不能用本地 `master`**：它比开工 commit `a511599` 落后 34 个已合并提交，`master...HEAD` 会把别人的 `visual.yml` / `hud.css` 误判成本轮改动；用 `BASE=a511599`。