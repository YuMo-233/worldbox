# Item 246 外交面板联盟行折行：折宽改成「布局算一次的稳定基准」

## 结论

联盟行的折行宽度不再取「上一 tick 渲染出来的盒宽」，改由布局算一次：
**父容器内容右缘 − 本行内容左缘**。逐 tick 正反馈收缩的环从根上断掉——不是因为「先折对了再兜」。

产物读数：改前 `允许宽=172.2 行数=3` → `163.2` → `154.2` → `145.2` → `136.2` → `127.2` → `125.1`，
最后 9 行、每行一个字、中间夹孤立的顿号；改后 `折宽=179.5` 在所有 tick 上恒等，`允许宽` 一次都不落。

## 根因

`.wb-hint` 是 `flex: 0 1 auto`，盒宽等于**上一 tick 折出来的最宽行**。代码拿 `rect.width`（面板诊断里的
「允许宽」）当折宽用，于是：折一次 → 盒变窄 → 下一 tick 折得更窄 → 盒再变窄。这是正反馈，稳定收敛到
「一行一个字」。与 Item 216 修过的那类「量自己的渲染结果」是同一个 bug 类，所以这次连判据一起钉根因。

## 修法

`DiplomacyScreen.stableWrapWidth(Element, DOMRect)`：

```
parentContentRight = parentRect.x + parentRect.width − parent.getBorderRight() − parent.getPaddingRight()
hintContentLeft    = rect.x + this.getBorderLeft() + this.getPaddingLeft()
wrapWidth          = floor(parentContentRight − hintContentLeft)
```

- 三个只有布局能决定的量，跟上一 tick 画成什么样完全无关；父容器还没布局时返回 0，本 tick 跳过。
- 算出来：联盟行 **179.5**、停战线 `truce-line-N` **192.5**、目标行 `target-line-N` 与 `#hint0` **393.0**；
  非联盟的提示行上，这个基准与 `rect.width` 逐字节相等（不需要 epsilon）。
- AUI 的 `Text.resolveWrapWidth` 取的是父容器内宽（192.5），Java 在 179 处折好，AUI 不会二次折。

## 判据（`ci/visual/scenario/worldbox/item216-diplo-gate.sh` 一·五·三）

| 断言 | 抓什么 |
| --- | --- |
| 甲 非末行 >= 2 字 | 一行一个字的形状 |
| 乙 无孤立分隔符 | 顿号/逗号单独占一行 |
| 丙 「乙国」同在一行 | 名字被从中间劈开 |
| 丁 联盟行 <= 4 行 | 折成十几行把块撑爆 |
| 戊-1 折宽跨 tick 恒等 | **钉根因**：折宽跟着上一 tick 走就会变 |
| 戊-2 允许宽不逐 tick 收缩 | 正反馈环本身的形状 |

两条语义断言（甲、丙）光报「通过」不算数：报告里逐条贴出**入参原文**，汉字真在文本里、且没被劈开才看得见。

## 验收 A：单测

`./gradlew build` → Actions `Build & GameTest`，run `49109585931`，`build` / `game-test` 均 **success**
（该 run 的 head 已含本单全部 Java 改动；其后两个提交只动 `ci/` 下的判据脚本）。

```
===== sandbox.size=512 =====
PASS 行数：78
========= 132 GAME TESTS COMPLETE IN 3.457 min ======================
All 132 required tests passed :)

===== sandbox.size=1024 =====
PASS 行数：78
========= 132 GAME TESTS COMPLETE IN 9.675 min ======================
All 132 required tests passed :)
```

## 验收 B：云端画面（head `cacae927`）

```
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item246-diplo-wrap \
  -f scene=worldbox/item216-diplo -f gate_script=ci/visual/scenario/worldbox/item216-diplo-gate.sh
```

run `49111742075`：**conclusion = success，`verdict=GREEN`**，全报告 `【红】` 计数 **0**。

```
== 折行结果：每行 >= 2 字 / 无孤立分隔符 / 乙国不劈开 / 行数上限 / 折宽跨 tick 恒等 ==
  -- 重建读数：17 条（联盟 4 / 提示 13）
  ok 甲 非末行>=2字：所有非末行都 >= 2 字
  ok 乙 无孤立分隔符：没有整行只有分隔符的行
  ok 丙 乙国同在一行：4 条含「乙国」的读数里两个字都同在一行
  -- 附 入参原文 alliance-line-0：乙丙盟 (level 1), members 乙国、丙国、 ⏎ 己国 · this level's bonus not  ⏎ implemented
  -- 附 入参原文 alliance-line-1：乙己盟 (level 1), members 乙国、己国 ·  ⏎ this level's bonus not implemented
  -- 附 入参原文 alliance-line-2：丙己盟 (level 1), members 丙国、己国 ·  ⏎ this level's bonus not implemented
  -- 附 入参原文 alliance-line-3：丁己盟 (level 1), members 丁国、己国 ·  ⏎ this level's bonus not implemented
  ok 丁 联盟行<=4行：4 条联盟读数都没超过 4 行
  ok 戊-1 折宽恒等：17 行的折宽在所有 tick 上都一样
  ok 戊-2 允许宽不逐 tick 收缩：最多收缩 0 次（无）
```

联盟行逐行读数（「允许宽」是盒子渲染宽，与「折宽」是两个量）：

```
  ok 联盟行 172.2 未被省略号截断（渲染宽=357.0 允许宽=172.2）
  ok 联盟行 171.7 未被省略号截断（渲染宽=330.0 允许宽=171.7）
  ok 联盟行 171.7 未被省略号截断（渲染宽=330.0 允许宽=171.7）
  ok 联盟行 171.7 未被省略号截断（渲染宽=330.0 允许宽=171.7）
```

云端固定 `lang=en_us`，政体名仍是汉字：名字是场景写死的字符串，不走翻译键。同一行里的
`this level's bonus not implemented` 是英文文案，与判据无关。四行原文都贴在报告里，不需要相信断言的自述。

## 验收 C：改前对照（同一份判据、只换输入）

「在改前代码上重跑本场景」走不通：那条正反馈环依赖**上一 tick 渲染出来的宽**，本机与云端字体度量不同、
折行结果不可复现，重跑出来的不是当初那个形状。所以对照改为喂**改前形态的真实读数**：脚本
`ci/visual/scenario/worldbox/item246-wrap-gate-before.sh` 自带两份 `client.log`（一份是改前逐 tick 收缩的
真读数，一份是改后形态），调同一份判据跑两遍，判定「该红的红了、该绿的不红」。

run `49111710408`：**conclusion = success，`verdict=GREEN`**，报告里只有这一行 `verdict=`。

用例甲（改前形态）——五条全红：

```
  ok 甲 非末行>=2字 → red（该 red）
  ok 乙 无孤立分隔符 → red（该 red）
  ok 丙 乙国同在一行 → red（该 red）
  -- 附 入参原文 alliance-line-0：乙丙盟 (level 1), members 乙国、丙国、 ⏎ 己国 · this level's bonus not  ⏎ implemented
  ok 丁 联盟行<=4行 → red（该 red）
  ok 戊-2 允许宽不逐 tick 收缩 → red（该 red）

【红】折行结果 甲 非末行>=2字：9 处单字行，例如 alliance-line-0 第 2 行只 1 字「、」
【红】折行结果 乙 无孤立分隔符：4 行只有分隔符，例如 alliance-line-0 有一整行只有「、」
【红】折行结果 丙 乙国同在一行：1/4 条含「乙国」的读数里两个字不在同一行，例如 alliance-line-0 把「乙国」劈成两行（折开看：乙丙盟 (level 1), members / 乙 / 国 / 、 / 丙 / 国 / 、 / 己国 · this level's bonus not / i）
【红】折行结果 丁 联盟行<=4行：2 条超限，例如 alliance-line-0 折成 5 行 / AUI 画 5 行
【红】折行结果 戊-2 允许宽不逐 tick 收缩：alliance-line-0 的「允许宽」跨 tick 收缩了 3 次（172.2→163.2、163.2→154.2、154.2→125.1），这就是正反馈环
```

用例乙（改后形态）——五条全不红：

```
  ok 甲 非末行>=2字 → notred（该 notred）
  ok 乙 无孤立分隔符 → notred（该 notred）
  ok 丙 乙国同在一行 → notred（该 notred）
  ok 丁 联盟行<=4行 → notred（该 notred）
  ok 戊-2 允许宽不逐 tick 收缩 → notred（该 notred）

      ok 丙 乙国同在一行：3 条含「乙国」的读数里两个字都同在一行
      -- 附 入参原文 alliance-line-0：乙丙盟 (level 1), members 乙国、丙国、 ⏎ 己国 · this level's bonus not  ⏎ implemented
      ok 戊-2 允许宽不逐 tick 收缩：最多收缩 1 次（alliance-line-0）：172.2→163.2
```

改前产物没有「折宽」字段，所以用例甲里戊-1 显式跳过、不计红（`-- 戊-1 折宽恒等：1 行的读数都没有「折宽」
字段（旧产物），本条跳过、不计红`）；戊-1 的正向行使由真实场景负责（见验收 B 的「17 行的折宽在所有 tick
上都一样」）。内层判据自己也会打一行 `verdict=`，脚本把它单独落到用例目录、报告里只留本脚本的结论，
免得把两层结论混成一条。

## 三处口径取舍（读代码 / 读产物才知道，别再改回去）

1. **「不越底缘」换成「行数 <= 4」**。`.wb-diplo` 是滚动容器（`max-height` + `overflow-y:auto`），联盟块在
   健康状态下也会越过面板底：本次全绿的产物里 `3/4 条联盟读数的行底越过面板底`。所以 `行底=` / `面板底=`
   只作诊断，判红的是**行数上限**。
2. **戊-2 阈值取「收缩 > 1 次算红」**，不是「恰好 1 次」。改后实测 `最多收缩 0 次`——浏览器在 179.5 处
   自己折出来的行宽与 Java 折的一致，首 tick 就落不下去；写死「恰好 1 次」会假红。`> 1` 已经堵住
   「连落两次」这种坏形状。
3. **丙 摸不到「乙国」时判红，不判空**。判空会让这条断言在任何语言/任何场景下恒真，那比判错更危险。

## 门禁条目

本仓库当前没有 `GATES.md`（提交 `79a23018` 已把它移出 git，主检出里只剩 `build/GATES.md.bak`），
旧规则里「追加到末尾」无处可追，本单的判据条目暂记在本报告；`GATES.md` 归位后按原编号续上。

## 交付状态

- 分支 `YuMo-233/item246-diplo-wrap`，head `cacae927`。
- 只动三处：`DiplomacyScreen.java`、`ci/visual/scenario/worldbox/item216-diplo-gate.sh`、新增
  `ci/visual/scenario/worldbox/item246-wrap-gate-before.sh`。没碰配色、标识格、`DiplomacyViewPayload`、
  `DiplomacyService`、`hud.css`、`diplomacy.html`。
- 截图只落在 artifact 与 `docs/debug_shots/`（该目录 gitignore），未回看。
- 本机没起任何 JVM。
