# Item 220：名牌上的 +N 要能展开看名单

名牌的盟友块最多画 5 个格，再多只画一个 `+N` 角标，玩家看不出被折起来的是哪几个盟友。
这一版把 `+N` 变成可交互：**鼠标悬停**在角标上弹出一张名单，列出被折叠的盟友名字，鼠标挪开就收。

## 为什么选悬停而不是点击

名牌本来就跟着相机满屏飞：点击要先「选中再展开」两步，还得跟点击选城抢同一个左键；
悬停一问就走、一挪就收，最贴近「看看把谁折起来了」这个念头，也不在世界里留下任何状态
（不必记「上一帧点开了谁」）。所以判据里那条交互验证就是「鼠标怼上去 → 展开」，**没有点击语义**。

## 改了什么

| 文件 | 作用 |
|---|---|
| `src/main/java/.../client/ui/NameplateAllyList.java`（新） | 名单模型：`allyPolityIds()` → 被折叠那一段的行；上限 `MAX_ROWS = 20` + 末行「还有 M 个」 |
| `src/main/java/.../client/ui/NameplateTextLayout.java` | `AllyListRects` 版面（`allyListLayout` / `allyListBadge` / `allyListCollapsed`）、`Entry` 增名单字段与 `allyTotal`、`Layout` 末尾追加 `allyList`（保留 188 那几档兼容构造） |
| `src/main/java/.../client/ui/NameplateRenderer.java` | 每帧判 `pickAllyBadge`（悬停命中）、`withAllyListExpanded`、`[allylist]` 诊断行；`draw()` 里选牌之后的世界层绘制原样抽成 `drawWorldLayer` |
| `src/main/java/.../client/ui/NameplateOverlay.java` | 画名单面板（底板 / 描边 / 标题 / 每行王国色小方块 + 名字 / 「还有 M 个」） |
| `src/main/java/.../client/ui/NameplateHover.java`（新） | 悬停靶子（真鼠标 / 云端 `probe` 都喂给同一条判定） |
| `src/main/java/.../client/ViewCommands.java` | `/worldbox view probe x <x> <y>` / `probe off`：云端投递悬停点（设备像素，与诊断行同一套单位） |
| `src/main/java/.../command/WorldBoxCommands.java` | `/worldbox sim ally <polityId> <id,id,…>`：取证用，只写 `setStance(ALLIANCE)`（见下） |
| `src/test/java/.../client/ui/NameplateAllyListTest.java`（新） | 数据面判据（同源 / 上限 / N 口径） |
| `tools/item220_allylist_gate.py`（新） | 云端判据本体 |
| `ci/visual/scenario/worldbox/prep-item220-allylist.sh`、`item220-allylist.sh`、`item220-allylist-gate.sh`（新） | 云端薄壳三件 |

**没动的口径**：块几何（城主格 + 盟友格等大、`cell = min(18, 36/max(rows,cols))`、`+N` 接块尾、
与头像格等大）、附庸档（缩 2/3 挂下方）、飘带尺寸——一个数都没改。`+N` 角标的外观与位置也没变：
展开时只是把「本来就在那一格的东西」写出来，并把它下面那块面板补上。

## 数据源同源

名单的每一项都从 `polity.allyPolityIds()` 直接映射：与盟友块里那些格子同一份来源、同一个顺序
（先剔自己、再按快照顺序铺开）。渲染层**不攒第二份数组**，也不按名字重排，所以「块里画了哪几个」
与「名单里列了哪几个」永远对得上。单测 `名单不吃渲染层的列表_只吃盟友列表` 就是钉这一条：
换掉盟友列表，名单必须跟着换。

`N` 的口径只有一处：`allyListCollapsed(allyTotal) = allyTotal − MAX_ALLY_CELLS`，与
`NameplateLayout.allyCells` 的角标读数**逐值相等**（单测对 1..40 个盟友逐个比）。

## 单测读数（云端 `build` job）

`NameplateAllyListTest` 8 条全绿（run `48890625813`，head `046bf31`，job `build`）：

- `角标N等于盟友数减5()` —— 对 n=6..40 逐个断言 `N = n − 5`，且与 `NameplateLayout.allyCells(n)[1]` 同源相等；
- `盟友数超过上限时_行数等于上限且还有M个等于总数减已列出的()` —— 超过上限时行数封顶、`还有 M` = 总数 − 已列出；
- `每項都与盟友列表一致_同一顺序同一批polityId()` —— 名单逐项与盟友列表同序同批（同源、不重排不截断）；
- `名单不吃渲染层的列表_只吃盟友列表()` —— 数据只来自盟友列表，不吃渲染层另存的副本；
- `六个盟友时折叠的是最后一个且N等于1()`、`刚好到上限时不展开()`、`盟友列表里混了自己的id时先剔掉()`、
  `查不到的王国用id兜底不跳过()`。

## 云端场景怎么造出 ≥6 个盟友

`+N` 要的是「一个政体的盟友表里有 >5 个国」。真人只有 Dev / Alex 两个，其余用一条服务端指令造：

`/worldbox sim ally <Dev 的王国> new:6,<Alex 的王国>` —— `new:6` 在固定座位的空地上新开 6 个
AI 王国（间距不足的座位跳过并报出来），再用 `setStance(ALLIANCE)` 把它们塞进 Dev 的盟友表。
本轮实际落到 7 个盟友（6 个新国 + Alex），诊断行 `盟友格 #1=7`，`N = 2`。

**为什么必须新开一条指令、而不走正规结盟**：正规结盟信要求「答复方是该政体自己的执行者」
（`DiplomacyOffice.respond` 校验身份 = 自己那个玩家的政体），AI 王国没有玩家、控制台又没有玩家
身份 ⇒ 这条路在机制侧没通（Item 224）。`sim ally` 只调 `SandboxSim.setStance(ALLIANCE)`——
正规外交最终落下的**同一个状态**，不改任何外交规则，且挂在 `god/op` 的 `gated` 节点下，
正常玩家路径到不了。

**为什么不用 `/worldbox settle <名字>`**：`SettleService` 从「指令来源位置」解析落点，控制台来源是
(0,0)，连开几个会全挤在同一处判定失败。`sim ally … new:<n>` 显式给每个新国一个不同座位，
才能稳定造出 ≥6 个。

## 判据逐条

`tools/item220_allylist_gate.py`，退出码 0/1，输出 `verdict=GREEN / RED`。

1. 三帧齐全 + 同机位（相机坐标 / 俯仰 / 偏航逐字段相等）+ `GUI×1`；
2. 展开帧诊断行说「展开=开」且 **行数 ≥ 2**；
3. **可见性**（数据有 ≠ 玩家看得见）：`末行y > 0`、`末行y + 行高 ≤ 屏高`、`首行y > 0`、
   名单矩形完整落在屏幕内；四个数全从诊断行读；
4. **名单内容**：诊断行「名单=…」里的名字就是被折叠的那几个盟友（名字串首尾与「首行/末行」读数
   也对得上）；
5. **N 口径**：`N = 盟友数 − 5`，且 `行数 + 还有 = N`（一个盟友都不许凭空消失）；
6. **像素 ROI**：`ROI = 名单矩形 ∪ 角标矩形，各外扩 8 像素`，面积须 > 2000。
   不量整帧——名单矩形约 7.3k 像素、整帧 132.7 万，占比 **0.55%**：一个占整帧 0.55% 的弹层
   无论怎么变都拉不动全帧平均差，拿整帧阈值量它必然假红（不是产物不够明显，是统计域错了）。
   角标必须并进来：折叠态画 `+N`、展开态那块换成名单头一格，它自己也变了，只量名单矩形会漏。
7. **像素**（都在 ROI 内比，数字一个没放宽）：展开 vs 折叠 `changed_ratio ≥ 0.35`、`mean_abs ≥ 8.0`
   （与 188/216 同一套常量）；关闭 vs 折叠 `≤ 0.10 / ≤ 3.0`（关得掉）。
8. **ROI 之外必须几乎不动**（`changed_ratio ≤ 0.02`）：整帧统计精确减去 ROI 统计。这条比全帧平均差
   更能说明问题——它证明「只有弹层变了，机位没动、没别的东西在闪」。
9. 证据图：名单区域裁图 1× + **2×** 最近邻放大（只存盘）。

### 判据怎么找到角标（云端没有真鼠标）

云端 Xvfb 里没有真鼠标，悬停靠注入靶子 `/worldbox view probe x <x> <y>`。**靶子坐标不许在场景里
复算几何**——复算一定和渲染器对不上（第一版就是按「盟友格位末格右沿 + 半格」估，而 7 个盟友时
末格本身就是那个 `+N` 格，再往右半格出了右沿 8 像素，超出 `HOVER_SLOP=2`，必然点空）。
正确做法：**折叠帧的诊断行直接报 `角标=x,y,s`**（用折叠态那块牌算，正是 `pickAllyBadge` 判命中的
同一份几何），场景读它怼中心。所以「折叠态也报角标」是判据能工作的前提，不是可选的美化。

## 云端读数

run `48890620379`（head `046bf31`，head 上 `verdict=GREEN`，判据脚本退出码 0）。

**判据八项断言**（`tools/item220_allylist_gate.py`）：

| 项 | 断言 | 结果 |
|---|---|---|
| ① | 三帧齐全 + 同机位（相机 521/88/759 俯仰14° 偏航76°）+ GUI×1 | ✓ |
| ② | 展开帧诊断行「展开=开」且行数 ≥ 2 | ✓ |
| ③ | 可见性：末行y>0、末行y+行高≤屏高、名单矩形在屏内 | ✓ |
| ④ | 名单内容：列出的就是被折叠的那几个盟友 | ✓ |
| ⑤ | 鼠标：三帧 来源=probe；折叠/关闭 鼠标=-1,-1，展开帧真怼角标 | ✓ |
| ⑥ | 像素 ROI 面积 > 2000 | ✓ |
| ⑦ | 像素（ROI 内 展开 vs 折叠）：changed_ratio ≥ 0.35 / mean_abs ≥ 8.0 | ✓ |
| ⑧ | ROI 之外几乎不动：changed_ratio ≤ 0.02 | ✓ |

**三帧诊断行读数**（`[allylist]` 开头那行）：

```
01-folds  展开=关 牌=#1 角标=828,352,16 行数=0 … 名单=- 盟友数=7 N=2 名单矩形=- 屏=1536x864 来源=probe 鼠标=-1,-1
02-open   展开=开 牌=#1 角标=828,352,16 行数=2 条数=2 首行=AI国7 末行=AI国8 行高=22 首行y=400 末行y=422
           屏高=864 名单=AI国7,AI国8 盟友数=7 N=2 还有=0 名单矩形=828,374,96,76 屏=1536x864 来源=probe 鼠标=836,360
03-closed 展开=关 牌=#1 角标=828,352,16 行数=0 … 名单=- 盟友数=7 N=2 名单矩形=- 屏=1536x864 来源=probe 鼠标=-1,-1
```

**关键读数**：展开帧 `行数=2`（≥2），`N=2 = 盟友数 7 − 5`，`行数 + 还有 = 2 + 0 = 2 = N`（一个盟友都没丢）；
`首行/末行 = AI国7 / AI国8` 正是被折进 `+N` 的那 2 个，且与「名单=」串首尾一致。可见性上
`末行y=422 > 0`、`末行y+行高=444 ≤ 屏高 864`，名单矩形 `828,374,96,76` 完整落在 `1536x864` 内。

**像素**（ROI = 名单矩形 ∪ 角标矩形，各外扩 8 像素 = `820,344,112,114`，面积 12768，占整帧 0.96%）：

- 展开 vs 折叠（ROI 内）：`changed_ratio 0.5732 ≥ 0.35`、`mean_abs 32.11 ≥ 8.0`；
- 关闭 vs 折叠（ROI 内）：`changed_ratio 0.0172`、`mean_abs 0.69`（≤0.10 / ≤3.0）—— 关得掉；
- **ROI 之外**：`changed_ratio 0.0131 ≤ 0.02`、`mean_abs 0.234` —— 只有弹层变了；
- 连拍噪声基线：`changed_ratio 0.0135`、`mean_abs 0.53`。

**探针原文**（云端没有真鼠标，靶子由客户端指令注入）：

```
[22:44:42] [Render thread/INFO] [co.yu.wo.WorldBoxMod/]: [[allylist] 靶子=x 点=836,360 存活=true]
[22:44:42] [Render thread/INFO] [co.yu.wo.WorldBoxMod/]: [allylist] 探针命中 #1 指针=836,360 角标=828,352,16 命中=true
```

`命中=true` 证明「鼠标位置 → `pickAllyBadge` 判命中」这条链在云端跑通了：`+N` 角标确实被怼中，
展开才成立。折叠/关闭帧 `鼠标=-1,-1` 说明靶子确实挪开了，不是「一直开着」。

**截图**（只存盘，路径见下）：

```
docs/debug_shots/item220/01-folds-on.png
docs/debug_shots/item220/01-folds-dup.png
docs/debug_shots/item220/02-open-on.png
docs/debug_shots/item220/02-open-dup.png
docs/debug_shots/item220/03-closed-on.png
docs/debug_shots/item220/03-closed-dup.png
docs/debug_shots/item220/02-open-list-1x.png
docs/debug_shots/item220/02-open-list-2x.png
```

## 改前对照

用**最终版**判据脚本（`tools/item220_allylist_gate.py`，pillow 13.0.0）跑**改前**产物
（run `48806122663` 的 artifact，改前代码没有展开能力），结果 `verdict=RED`、退出码 1。

改前失败项：

```
【不达标】展开帧没有 [allylist] 展开=开 诊断行 —— 名单根本没展开（改前产物就是这里红）
【不达标】折叠帧 没有 [allylist] 诊断行，读不到 来源/鼠标
【不达标】展开帧 没有 [allylist] 诊断行，读不到 来源/鼠标
【不达标】关闭帧 没有 [allylist] 诊断行，读不到 来源/鼠标
【不达标】算不出像素 ROI（名单矩形=None 角标=None），像素差分判不了
断言：①✓ ②✗ ③✓ ④✓ ⑤✗ ⑥✓ ⑦✗ ⑧✗
verdict=RED
```

改前代码里根本没有名单面板与 `[allylist]` 诊断行，所以展开帧读不到「展开=开」、也算不出 ROI，
判据直接判红。这证明判据不是「永远绿」的摆设：同一套脚本、同一套阈值，改前红、改后绿。
（注：改前红的一部分原因也是诊断行本身不存在——这恰好说明「没有展开能力」与「没有可测读数」
在改前是同一件事；改后两者同时具备。）