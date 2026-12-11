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

见下方「云端 run」。

## 云端场景怎么造出 ≥6 个盟友

`+N` 要的是「一个政体的盟友表里有 >5 个国」。真人只有 Dev / Alex 两个，其余用服务端指令造：

1. 控制台执行 `/worldbox settle <名字>` ⇒ `SettleService.ensurePlayerPolity` **新开一个王国**；
   控制台没有玩家实体 ⇒ 新王国 `playerUuid` 为空 ⇒ 名牌画该王国的纹章格（不是默认皮头像）。
2. `/worldbox sim ally <Dev 的王国> <id,id,…>` 把这些王国写进 Dev 的盟友表。

**第 2 步为什么必须新开一条指令**：正规结盟信要求「答复方是该政体自己的执行者」
（`DiplomacyCommands.selfPolity`），AI 王国没有玩家、控制台又没有玩家身份 ⇒ 这条路在机制侧
没通（Item 224）。`sim ally` 只调 `SandboxSim.setStance(ALLIANCE)`——正规外交最终落下的
**同一个状态**，不改任何外交规则，且挂在 `god/op` 的 `gated` 节点下，正常玩家路径到不了。

## 判据逐条

`tools/item220_allylist_gate.py`，退出码 0/1，输出 `verdict=GREEN / RED`。

1. 三帧齐全 + 同机位（相机坐标 / 俯仰 / 偏航逐字段相等）+ `GUI×1`；
2. 展开帧诊断行说「展开=开」且 **行数 ≥ 2**；
3. **可见性**（数据有 ≠ 玩家看得见）：`末行y > 0`、`末行y + 行高 ≤ 屏高`、`首行y > 0`、
   名单矩形完整落在屏幕内；四个数全从诊断行读；
4. **名单内容**：诊断行「名单=…」里的名字就是被折叠的那几个盟友（名字串首尾与「首行/末行」读数
   也对得上）；
5. **N 口径**：`N = 盟友数 − 5`，且 `行数 + 还有 = N`（一个盟友都不许凭空消失）；
6. **像素**：展开 vs 折叠，名单矩形 `changed_ratio ≥ 0.35`、`mean_abs ≥ 8.0`（与 188/216 同一套
   常量，不放宽）；关闭 vs 折叠 `≤ 0.10 / ≤ 3.0`（关得掉）；
7. 证据图：名单区域裁图 1× + **2×** 最近邻放大（只存盘）。

## 云端读数

（等 run 结果后填）

## 改前对照

（等 run 结果后填）