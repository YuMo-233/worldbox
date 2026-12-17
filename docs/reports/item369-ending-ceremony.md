# Item 369 · 成就/终局弹窗重做「A 晨光羊皮」炫酷版

分支 `YuMo-233/permit` → PR #190（**未合并**，等监工核）。

## 一句话结论

成就弹条与终局结算现在共用同一套羊皮纸/烫金纹章语言；终局「谁赢了」变成 28px 金字 + 金线纹章印 + 羊皮卷面 + 金框，光晕走 `box-shadow`；Java 侧**一个颜色值都不留**（只写 `opacity` 与金线宽度/字距），配色唯一源是 `ending.css` 的 26 个 `:root` token。

## 改哪些文件

| 文件 | 改了什么 |
|---|---|
| `src/main/resources/worldbox/pages/hud/ending.css` | 换掉 `.wb-end-victor` 整块为「卷面 card / 纹章 crest+rule+seal+inner / 胜者大字 victor」；`.wb-ach-head` 列头线改金 token；`.wb-ach-toast-row` 加 4px 金左脊；无新增第 27 个色值，无 `:root` 外字面色值 |
| `src/main/resources/worldbox/pages/hud/ending.html` | `#ending-last` 内新增 `#ending-victor-card` > `#ending-crest`（`ending-crest-rule-l` / `wb-end-crest-seal` > `wb-end-crest-inner` / `ending-crest-rule-r`）+ `#ending-victor`；`#ending-rival`、`#ending-last-day` 不动 |
| `src/main/java/com/yumo233/worldbox/client/ui/EndingToastStyle.java` | 整文件重写：零色值，只剩 token 名常量 + `PROPERTY="opacity"` + `opacity(int)` |
| `src/main/java/com/yumo233/worldbox/client/ui/AchievementToast.java` | 淡出只写整行 `opacity`，删掉背景/描边/文字色内联写入；探针加 `底色/字色/左脊/不透明/内联` 字段 + `computed()`/`inlineCssText()` 帮手 |
| `src/main/java/com/yumo233/worldbox/client/ui/EndingPanel.java` | 胜者仪式块展开：`REVEAL_MS=200L`、`tickReveal()/paintReveal()` 只写金线宽、字距、印面 `opacity`；`setMotion()/motion()` 开关；探针加 `纹章/金线宽/胜者字号/胜者色/胜者描边/胜者字距/卷面/展开/展开次数/动效` |
| `src/main/java/com/yumo233/worldbox/client/ui/EndingCommands.java` | 加 `/worldbox ending motion [on|off]`（不带参数切换），减少动效时直接到终态 |
| `src/test/java/.../EndingToastStyleTest.java` | 重写为新契约：Java 只出 opacity 且单调、Java 字符串常量无 HEX/rgba、ending.css 提示规则全 `var()`、提示正文 13px、ach-toast.html 无字面色 |
| `src/test/java/.../Item304EndingTest.java` | `toastStyleFades` 改成 opacity 语义 |
| `tools/item369_ending_gate.py` | 新门禁，58 条判据（静态 + 运行时语义） |
| `ci/visual/scenario/worldbox/item369-ending-gate.sh` | 新门禁壳 |
| `ci/visual/scenario/worldbox/item351-ending.sh` | 加 `--states=`（状态子集）与 `--tag=`（段号），同一场景连跑两次（`&states=last,ach,toast&tag=01` / `tag=02`）出 6 张图 |

不碰 `sim/`、存档格式、经济数值、命令层业务逻辑、`tools/sim_surface_report.py`。

## 设计取舍（代码读不到的部分）

- **金只有一档**：`docs/ui/design-language.md` 不许加第 27 个色值，烫金 = `--wb-color-god-creation #9A6A00`，辅 `--wb-color-accent-warning #8A5A00`。光晕写成 `box-shadow: var(--wb-shadow-raised), 0 0 10px var(--wb-color-god-creation)`。
- **动效靠 Java 每 tick 写内联**：AUI 1.3.2 没有动画系统（`ending.css` 顶部注释已写明），200ms 内只推金线宽/字距/印面 opacity，**颜色一条都不写**；文字第一帧就是全的（设计规范：不得延迟信息出现）。
- **纹章不用 SVG、不用字体图形字符**：AUI 字体里没有的那类字符画不出来，纹章 = 左右金细线（Java 从 0 长到 64px）+ 22×22 金边印 + 内圈 warning 金线。
- **AUI 1.3.2 能力核实**（sources jar 实证，均有渲染实现不是只解析）：`text-stroke` / `text-shadow`（只吃第一层、blur 不生效，故只做 `0 2px 0` 偏移）/ `letter-spacing` / `background-image: linear-gradient()` / `box-shadow`（含高斯模糊）/ `opacity` / `var()` 对任意 Style 字段生效，`getComputedStyle()` 返回解析后的 HEX。
- **做不到的（没硬塞）**：`filter`、`transform` 动画、`transition`（无动画器，写了也不动）→ 逐字打字机改成「金线展开 + 字距收拢 + 印面渐显」，信息不延迟。
- **探针读的是算出来的值**：`getComputedStyle()` 里的 `#9A6A00` 是 AUI 把 `var(--wb-color-god-creation)` 解析后的结果，门禁拿它与 `ending.css :root` 的 token 值逐位比 —— 证明配色真的走 token，不是 Java 手里的常量。

## 门禁判据与实测值（运行时场景，run 49970156471）

`判据汇总：PASS=58 FAIL=0 SKIP=0` / `verdict=PASS (58/58 判据通过)`

运行时读数（`item351-ending-readings.txt`，两档各 3 状态）：

- 胜者国名文本：`胜者=[胜者：甲国]`（≥2 字、非空、含国名）
- `胜者字号=28px`（≥24px，也 ≥ 28px 规范大标题档）
- `胜者色=#9A6A00`（= `:root` 的 `--wb-color-god-creation`）
- `胜者描边=1px #FDFAF2`（= `--wb-color-bg-raised` 纸色）
- `胜者字距=2.0px`（展开收尾值）
- `纹章=是`、`金线宽=64px`、`展开=已收尾`、`展开次数=1`
- `卷面=linear-gradient(180deg, #FDFAF2, #F7F1E3)`（= `--wb-color-bg-raised` → `--wb-color-bg-surface`）
- 弹条：`底色=#FDFAF2`、`字色=#2B2419`、`左脊=4px solid #9A6A00`、`不透明=1.000`、`内联=opacity: 1.000,`（Java 只写 opacity）
- `越界=[]` 两档全绿；`交叠=[]` 在 854×480 全绿，640×360 仅 `交叠=[结算-放置]` —— 见下「已知既有交叠」

静态判据：`ending.css` 首个 `:root` 之外无 HEX/rgba（判据 d，沿用 item351 口径）；`EndingToastStyle.java` / `AchievementToast.java` / `ending.html` / `ach-toast.html` 去注释后无字面色值；`.wb-end-victor` 字号 ≥24px 且色走金 token；crest/rule 走金 token；card 有 gradient token；toast 底色/描边/左脊走 token。

### 已知既有交叠（不是本轮引入）

640×360 窄档、结算面板高 215px（撞 max-height 上限）时 `交叠=[结算-放置]`。同机位跑 **master 基线**（run 49967710768，`item351-ending`）同样读数：`结算=(190.0,48.0,260.0,215.0) 放置=(414.0,233.3,220.0,74.7) 交叠=[结算-放置]`。放置确认是瞬时面板不是常驻 HUD；本工单未加重（两档读数与基线逐位相同），门禁只放行这一对、其它交叠一律红。

## 截图清单（6 张，存 CI artifact `visual-worldbox-*` / 本地 `docs/debug_shots/cloud-item351`）

| 图 | 档 | 证明什么 | 画面统计 |
|---|---|---|---|
| `01-last.png` | 854×480 | 终局胜者块：28px 金字 + 金线纹章印 + 羊皮卷面 + 金框 | 231922 B，nonblack 0.9995，unique 11092 |
| `01-ach.png` | 854×480 | 宽档成就列表：同套羊皮纸 + 金色列头线（视觉语言一致） | 242454 B，unique 10611 |
| `01-toast.png` | 854×480 | 宽档成就弹条：金色左脊 + 羊皮底，不压面板与快捷栏 | 240948 B，unique 10622 |
| `02-last.png` | 640×360 | 窄档终局胜者：小视口下大字不溢出不压侧栏 | 440462 B(=1280×720 实拍), nonblack 0.9999, unique 15648 |
| `02-ach.png` | 640×360 | 窄档成就列表：同套金色列头线，行不被裁 | 448133 B，unique 14761 |
| `02-toast.png` | 640×360 | 窄档成就弹条：仍不压结算面板与快捷栏 | 443778 B，unique 14755 |

（图只存盘不回看，人眼观感归监工。）

## 云端验收原文

- visual（run `49970156471`，scene `worldbox/item351-ending`，gate `ci/visual/scenario/worldbox/item369-ending-gate.sh`，commit `4d45091d`）：

```
  [有] 01-last.png 有内容（231922 字节）
  [有] 01-ach.png 有内容（242454 字节）
  [有] 01-toast.png 有内容（240948 字节）
  [有] 02-last.png 有内容（440462 字节）
  [有] 02-ach.png 有内容（448133 字节）
  [有] 02-toast.png 有内容（443778 字节）
判据汇总：PASS=58 FAIL=0 SKIP=0
verdict=PASS (58/58 判据通过)
```

- build 三档（run `49970161578`，commit `4d45091d`）：`build success`；`game-test (sandbox=512) success`、`game-test (sandbox=1024) success`，两档日志同一行：

```
[03:54:41] [Server thread/INFO] [minecraft/GameTestServer]: All 153 required tests passed   # sandbox=512
[04:14:18] [Server thread/INFO] [minecraft/GameTestServer]: All 153 required tests passed   # sandbox=1024
```

`] FAIL ` 排除 CI 自身 grep 回显后计数 = 0。

## 复现命令

```bash
gh workflow run visual.yml -f scene=worldbox/item351-ending \
  -f gate_script=ci/visual/scenario/worldbox/item369-ending-gate.sh \
  -f scenario_args='&states=last,ach,toast&tag=01&seed=1&ending=last&achv=1'
gh workflow run visual.yml -f scene=worldbox/item351-ending \
  -f gate_script=ci/visual/scenario/worldbox/item369-ending-gate.sh \
  -f scenario_args='&states=last,ach,toast&tag=02&seed=1&ending=last&achv=1&ui_scale=1.5'
# 本地静态干跑（无图时只看静态判据）
PYTHONIOENCODING=utf-8 python tools/item369_ending_gate.py --readings <run 下来的 readings.txt> --shots <shots 目录>
```
