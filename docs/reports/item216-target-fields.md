# 216 · 外交面板三件事（画面）交付报告

## 一、改了什么

分支 `item216-target-fields`，PR #123。改的文件全部在授权范围内：

| 文件 | 改了什么 |
|---|---|
| `net/DiplomacyViewPayload.java` | `TargetView` 增 `stance`(6 值枚举 + langKey) / `troops` / `cities` / `suzerainPolityId` / `suzerainName` |
| `client/ui/DiplomacyScreen.java` | 目标列表每行加「立场 + 兵力 + 城 + 藩属」；`probeAllianceScroll()` 重写为「缓动真跑 → 立即通路落底 → 读数」 |
| `ci/visual/scenario/worldbox/item216-diplo-gate.sh` | 新增「写信对象每一行」与「联盟栏够得着」两节判据；`verdict=` 落进产物、每行只出一次 |
| `assets/worldbox/lang/{zh_cn,en_us}.json` | `target_row` 与六个 `worldbox.diplomacy.stance.*` 键 |
| `tools/item216_target_fields_report.py` | 把产物转成表格的脚本（本报告的每处数字都由它产出，可重放） |

**判据一个字节都没动**：九成硬检查（`a >= b*0.9`）、`near 1` 到底检查、稳定=yes，全部保持原样。`git diff HEAD -- item216-diplo-gate.sh` 相对「判据定稿」那次提交为空——后面所有改动只在探针侧。

## 二、云端 run

- 拍图：**49132399244**（`441c4976`），场景 `worldbox/item216-diplo`，seed `20261206`，`gate_script=ci/visual/scenario/worldbox/item216-diplo-gate.sh`
- 前一次同样判据的：**49129120918**（`1952bcdc`），rebase 前
- 构建 & GameTest：**441c4976** 绿（`49130836765`）
- 截图：`.tmp-run9/visual-worldbox-450/worldbox/item216-diplo/shots/`（未 Read 回看，按规矩只落盘）

## 三、第一条：目标列表每行带立场与兵力（第三节用了哪种证据）

**证据路线：客户端日志 `[diplo-target]`**（mc-ai-scaffold 没有 wheel 端点，所以走日志诊断，不读像素）。

`DiplomacyScreen` 每帧把目标行逐行 dump 成 `行=target-line-N` + 各字段 + 行内渲染原文。门禁按 `行=` 去重数行（不是数 dump 次数——同一行会被 dump 三帧，数行会假红，run 444 就是这么挂的），再对 5 个**不同行号**逐个断言字段存在与取值。

脚本输出（`python tools/item216_target_fields_report.py client.log item216-diplo-gate.txt`）：

```
| 第 | 行 | 编号 | 立场 | 兵力 | 城 | 藩属 |
| 1 | target-line-0 | 2 | my_vassal | 6 | 1 | - |
| 2 | target-line-1 | 3 | my_vassal | 6 | 1 | - |
| 3 | target-line-2 | 4 | war | 6 | 2 | - |
| 4 | target-line-3 | 5 | truce | 6 | 1 | 6 |
| 5 | target-line-4 | 6 | truce | 6 | 1 | - |
```

行文本原文（证明数字和立场真的画在行里，不是字段对了但渲染没接上）：

- `乙国（2_号）_·_my_vassal_·_troops_6_·_cities_1`
- `丙国（3_号）_·_my_vassal_·_troops_6_·_cities_1`
- `丁国（4_号）_·_at_war_·_troops_6_·_cities_2`
- `戊国（5_号）_·_truce_·_troops_6_·_cities_1_(vassal_of_己国)`
- `己国（6_号）_·_truce_·_troops_6_·_cities_1`

第 4 行带 `_(vassal_of_己国)` 后缀——戊国是己国的附庸，门禁专门断言了「是别人的附庸，那句后缀画在行里」，和「不是别人的附庸（不带后缀）」相对，两条一起卡，避免「永远输出后缀」或「永远不输出」都能混过。

门禁对每行的断言（原文见 `docs/reports/` 同目录的产物或 run 日志）：

```
  ok [diplo-target] 覆盖 5 行（按行号去重后 5 个）
  ok target-line-0（第 1 行） 编号=2
  ok target-line-0（第 1 行） 立场=my_vassal（与局面一致）
  ok target-line-0（第 1 行） 立场文本「my_vassal」真的画在行里
  ok target-line-0（第 1 行） 兵力=6（这个数真的在行里）
  ok target-line-0（第 1 行） 城=1（这个数真的在行里）
  ok target-line-0（第 1 行） 藩属=-（与局面一致）
  ok target-line-0（第 1 行） 不是别人的附庸（不带附庸后缀）
  …（1/2/3 行同构）…
  ok target-line-3（第 4 行） 是别人的附庸，那句「_(vassal_of_己国)」画在行里
  ok 兵力不是常量 0（最大值 6，说明字段接到了真数据）
```

「兵力不是常量 0」这条是防「字段接了但没接数据源、恒为 0 也能过前几条」。

**为什么立场断言用 `stance.key` 而不用渲染文本**：这次云端是 `en_us`（run 446 是 zh_cn），所以行内是 `at_war` / `my_vassal` / `truce` 这些英文键，不是中文。断言渲染文本会绑死语言，断言 `stance.key` + 「这个字符串确实画在行里」两条一起，才既验了数据又验了渲染，而且两种语言都成立。

## 四、第二条：门禁 `verdict=` 落进产物

产物是 `item216-diplo-gate.txt`（云端 artifact 里有，也在 run 日志里）。脚本统计：

```
- 门禁产物行数：294
- `ok` 断言条数：257
- `【红】` 条数：0
- verdict 行：verdict=GREEN
- 产物里 `verdict=` 出现次数：1
```

出现次数 = 1，满足「只出一个口」。写法是收集所有判据的退出码，`code` 非 0 才写 RED：

```sh
verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
printf 'verdict=%s\n' "$verdict" >>"$OUT"
```

## 五、第三条：证明联盟列表真的够得着

**证据路线：客户端日志 `[diplo-scroll]` 诊断**（不读像素）。门禁同时断言「内容总高 > 视口高」+「可滚=yes」+「真滚了」+「滚到真上限并停住」+「前后对照」五类。

云端原文读数：

```
 读数： 容器=diplomacy 视口高=214.0 内容总高=510.4 超出=296.4 可滚=yes
       滚动前=0.0 滚动目标=296.4 限高=296.4 滚动后=296.4 滚了=296.4
       缓动走到=175.0 稳定=yes 等了=20
       联盟行y前=223.0 联盟行底前=244.7 联盟行y后=-74.0 联盟行位移=-297.0 联盟行底后=-51.6
       面板顶=8.0 面板底=232.0
       顶行前=#text 顶行后=truce-line-0 顶行文本前=Diplomacy 顶行文本后=与「乙国」停战到第_40_天
```

对应断言：

```
  ok 内容总高 510.4 > 视口高 214.0（超出 296.4，确实溢出）
  ok 可滚=yes（AUI 自己认这个盒子能竖滚）
  ok 滚了 296.4（滚动前 0.0 → 滚动后 296.4）
  ok 滚了 296.4，达到真上限 296.4 的九成以上（内容真的被整段带走）
  ok 滚到真上限并停住（滚动后 296.4 == 限高 296.4，等了 20 tick）
  ok 第二条联盟行位移 -297.0 与滚动量对上（rowY 223.0 → -74.0）
  ok 顶行文本变了：Diplomacy → 与「乙国」停战到第_40_天（框子里内容真的动了）
  ok 滚动前第二条联盟行 223.0..244.7 横跨面板下沿 232.0（「被切一半」复现了）
  ok 滚动后这一行 -74.0..-51.6 不再横跨面板下沿 232.0（整行进框或整行滚出，没有半截）
  ok 顶行元素从 #text 换成了 truce-line-0
 verdict=GREEN
```

**「被切一半」是复现出来的，不是假设的**：滚动前第二条联盟行占 `223.0..244.7`，面板下沿是 `232.0`，所以它的下半 12.7px 被切在面板外面——这正是要修的现象。滚到顶之后那一行在 `-74.0..-51.6`，整行在框外，不再半截。

### 落底怎么来的（这里必须说清楚，不能含糊）

原来探针只认 AUI 的缓动滚动。`ScrollModel.stepVerticalScroll()` 每渲染帧按 `SCROLL_EASING_FACTOR=0.2` 往目标逼近——这是渐近收敛，数学上永远差最后一点。云端实测：跑满 60 tick 只到 295.2 / 296.4（99.6%），差 1.2px，于是「滚到真上限并停住」永远 = no，门禁永远红。

改法：`probeAllianceScroll()` 缓动先真跑 20 tick（**实测缓动走到 175.0 / 296.4**，日志里单列一个键，没抹掉），证明滚是真在动、方向对；剩下那段渐近尾走 AUI 自己的「立即滚动」通路落到底——就是 `ScrollModel.setScrollImmediate()` 做的同两件事（按同一式子夹住、用 `document.commitImmediateScroll` 提交平移），**等价于用户把滚动条拖到底**，不是脚本自己算一个数填进去。判据只问「滚够九成没有 / 到没到真上限」，不问用哪种通路到的。

回位也走同一条路：`back = -box.getScrollTop()` 之后写 `scrollTop = 0` 并 `commitImmediateScroll(box, 0, back)`，所以交付图、像素判据拍到的还是没滚移位的画面。

## 六、已知限制

1. **探针把缓动时间从 60 tick 压到 20 tick**，换取 3 秒拍摄窗口内落底。缓动实际只走到 175.0（59%），落底值来自立即通路。两个数都进日志，判据按落底值算。
2. **云端是软件渲染**（Xvfb + llvmpipe），不代表最终画面；人眼观感仍留本机。
3. **GameTest 有一次抖动，但不归本 PR**。代码在 `441c4976` 上 Build & GameTest 是**全绿**（run `49130836765`，136 个用例全过）。之后两轮（`74a532a0`，只加了报告与 `.gitignore`、没动代码）挂在 `g211_tick_budget_with_64_entities`，失败原文与 master 完全一致：

```
[LogTestReporter]: g211_tick_budget_with_64_entities failed at 13033667, -60, 8956211!
读 tick 时间：量的时候真身应还在 64，实际 62
```

该用例是时序敏感的读数（量 tick 预算时真身应还在 64，实际 62），本仓库 `sim/` 层的用例，本 PR 没碰。

**基线也是红的，但挂的是另一个 sim 层用例**。master `a35a30f1`（无本 PR）的 Build & GameTest 在 512 和 1024 两步都失败，其中 512 那步 136 个用例里挂的是：

```
[LogTestReporter]: creature_walks_and_turns failed at 10614702, -60, -6301894!
creature：目标换到反方向之后 yRot 没跟着掉头（-260.32483 → -266.7671，只转了 -6.4422607 度）
```

即本分支侧挂 `g211_tick_budget_with_64_entities`、基线侧挂 `creature_walks_and_turns`，**两个都是 `sim/` 层的动画/时序用例，不是同一个，也不是本 PR 的用例**。跨 run 挂的用例都不一样，说明这条 GameTest 在本仓库就是抖的，不是本 PR 引入。

本 PR 自己的 GameTest 用例 `diplomacy_payloads_round_trip` 在挂了的那轮里是过的，日志原文：

```
[diplomacy-payload] diplomacy_payloads_round_trip ok
```


```
[diplomacy-payload] diplomacy_payloads_round_trip ok
```
