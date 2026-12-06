# 城市名牌可读性（牌面放大 + 屏幕空间避让）

名牌原来 132×34 的小牌、城名 1 倍字号，一屏挤上十几座城时城名糊成一团，牌与牌还会叠在一起留叠字。
这一单把牌面放到 148×40、城名放大到 1.5 倍并加阴影，再在渲染层加一层屏幕空间的上下错位避让：
挤在一起时按优先级往下/往上错开，错不开就整块不画。

- 工单：`specs/worldbox-nameplate-readability.md`
- 分支：`YuMo/nameplate-readability`（从 `master` 3df7747「合并外交服务端第一批」之上的工作区切出，
  施工中先 `git merge master` 把外交那一批合进来再跑门禁）
- 本次只改名牌：`NameplateLayout.java`（纯数学）、`NameplateRenderer.java`（渲染层）、
  `NameplateLayoutTest.java`（单测）、`CONTEXT.md`（术语表一句话）

## 一、做了什么

### 改动 A：牌面放大 + 城名 1.5 倍 + 阴影

- 牌面 132×34 → **148×40**（`NameplateLayout.PLATE_WIDTH_PIXELS` / `PLATE_HEIGHT_PIXELS`），
  `SCREEN_SCALE = 1.25` 不动，所以屏幕上单牌宽 148×1.25 = **185 屏幕像素**，低于 200 的上限。
- 城名新增 `NameplateLayout.NAME_TEXT_SCALE = 1.5F`：用 `new Matrix4f(matrix).scale(1.5F)` 单独一套矩阵画，
  坐标反向乘 `1/1.5` 保持起点不变，截断宽度按 80 / 1.5 = 53 牌面像素算
  （`font.plainSubstrByWidth(name, (int)(NAME_MAX_WIDTH / NAME_TEXT_SCALE))`），4 个汉字放得下。
- 所有牌面文字（城名、人口数字、兵力/目标、第二行）统一 `drawInBatch(..., dropShadow = true)`。
- 版面重排（牌面局部像素）：头像 18×18 @ (4,4) 不变；城名起点 (26,3)，名字区 26→106；
  人口图标 11px @ (106,6)、人口数字 1 倍 @ (118,7)；第二行图标 11px @ (4,25)、文字 0.8 倍 @ (17,26)；
  目标城图标 (46,25)、文字 (59,26)；盟友拼图 11px 贴第二行右侧 @ y=25，和人口数字不重叠。
- 透视距离缩放、正交屏幕占比这两条既有标定规则一行没动。

### 改动 B：屏幕空间重叠避让（纯数学）

`NameplateLayout` 新增（不 import 任何 Minecraft 类）：

- `public record ScreenBox(int kind, int id, double centerX, double centerY, double width, double height, int rank, boolean selected) {}`
- `public record Placement(ScreenBox box, double offsetY) {}`
- `public static List<Placement> avoidOverlaps(List<ScreenBox> boxes, int screenWidth, int screenHeight)`

规则：优先级 = 选中 > `rank` 大（城=人口、军=兵力）> 离屏幕中心近 > id 小；选中的牌永不挪、永不丢；
其余牌依次试 offsetY = 0、+1、−1、+2、−2、+3、−3 档，每档步长 = 该牌高 + 2 屏幕像素；
候选位置必须整块在屏内（四边留 4px）；两块牌 bbox 相交（各留 2px 余量，贴边不算压）就不接受这一档；
全部档位都压着别的牌 → 这块牌本帧不画。输出顺序 = 输入顺序。

### 渲染层接入

- `NameplateRenderer.draw()` 在 `choose()` 之后、构造 `Job` 之前，把每个候选按**实际投影**投成屏幕矩形：
  牌中心 = 城/军位置，宽高 = 当前模式 `worldPerPixel × 148 × 40`，四个角用 `ScreenProjector.project` 投屏取 bbox
  （`screenBox()`）；然后一次性交给 `avoidOverlaps`。
- 返回的 `offsetY`（屏幕像素）换成牌面局部像素 `offsetY × PLATE_H / box.height()`，
  作用在 `transform()` 的牌面局部 y 上（正交 `.translate(0, offsetY, localZ / wpp)`、
  透视 `.translate(0, offsetY, localZ)`）——**世界坐标锚点不动**，只错开画出来的牌。
- 被丢弃的牌不进 `jobs`、不参与 `lastDrawn`；每帧日志追加
  `重叠避让：移动 N 块，丢弃 M 块`。
- 两套朝向、模式滞回 78/68、120 上限、遮挡规则、首都皇冠、选中金框、头像资源、盟友拼图、正交尺寸标定都没动。

### 单测

`NameplateLayoutTest` 原有 8 条全绿，新增 5 条：

- `overlapAvoidanceKeepsSelectedAnchored`：选中牌 offset 恒为 0 且不被丢
- `overlapAvoidanceDropsWhenNoRoom`：挤不下时只留最高优先级的牌
- `overlapAvoidanceStaysInsideScreen`：错位后仍整块在屏内（四边 ≥ 4px）
- `overlapAvoidanceMovesOnlyVertically`：只改 y，不改 x
- `plateIsBigEnoughForReadableName`：148/40/1.5 的可读性硬指标

## 二、门禁实测

（见下）

## 三、实机截图取证

窗口只有 08:22~08:34 这 12 分钟（mcgate `visual-1`，拍照期间独占），当场拍到四张；透视近景
（04）在 08:53 之后的第二个窗口补拍完成。截图只存盘在 `docs/debug_shots/nameplate` 下（不进提交，
仓库里 `docs/debug_shots` 历来不入库），量出来的数字全部写在这里。

### 关键结论：名牌是画出来的，上一轮「看不见」没有被复现

上一轮（07:52 那台客户端）出现过 `01` / `02` 逐字节相同、差分 0 像素、裁剪空间探针三块全 0 像素的情况，
而同一帧日志却在报「本帧画 3 块」。为了把「算错」和「画了看不见」分开，这一轮加了逐阶段色带探针
（同一段代码里同时用**自建 RenderType** 和**原版 `RenderType.debugQuads()`** 各画一条，并排比对），
在新起的同代码客户端上跑，结论是**渲染链路一切正常**：

1. 六个阶段逐条打印 `GL错误=0 绑定FBO=1 主FBO=1 主尺寸=854x480 视口=[0, 0, 854, 480]`。
   → 画的就是主帧缓冲，`GL_INVALID_*` 一个没有，不存在「画到别的 FBO」或「缓冲路径失效」。
2. 截图里六条色带**全部出现**，自建类型与 `debugQuads` 两条都在：
   自建在左半（屏幕 x 448..618）、原版在右半（x 662..832），每条高 52 屏幕像素（对应 0.22 NDC），
   AFTER_SKY 白 y 20..72 / AFTER_ENTITIES 红 y 91..143 / AFTER_BLOCK_ENTITIES 绿 y 163..215 /
   AFTER_PARTICLES 蓝 y 235..287 / AFTER_WEATHER 品红 y 307..359 / AFTER_LEVEL 黄 y 379..431。
   → **AFTER_LEVEL 这一段的绘制能进画面，自建 RenderType 也正常出像素**，两条待查假设（画到别处 /
   帧尾被覆盖 / 自建类型不出像素）一次性排除。
3. 同一客户端重拍 01/02：`01-fresh-3city-labels-on.png` md5 `077c714408a1`、
   `02-fresh-3city-labels-off.png` md5 `b976d8bdf1b0`，逐像素差分（阈值 8）**27568 像素**，
   连通域正好三块：185×51 @ (535,13)、185×51 @ (233,184)、185×52 @ (535,414)，宽高比 3.63 ≈ 148:40。
   → 三座城的牌子都在，尺寸也对得上 148×40×1.25。
   牌内城名区（牌面局部 x 26..106、y 2..21）亮像素行高 15~17 屏幕像素。

所以：**名牌本身没有渲染缺陷**，上一轮那台客户端「逐字节相同 + 探针 0 像素」的现象，本轮同代码
新客户端上不复现，也再没出现过；旧的观察记为历史记录，不再作为缺陷追。上一轮花在排查上的时间
换来的是这套「逐阶段 + 自建/原版对照」的探针方法（探针代码已删净，构树回归通过）。

### 拍到的图（854×480，正交俯瞰，seed 12345 三城）

| 文件 | 内容 | 实测 |
| ---- | ---- | ---- |
| `01-fresh-3city-labels-on.png` | 三城，名牌开 | md5 `077c714408a1`；三块牌 185×51/51/52 |
| `02-fresh-3city-labels-off.png` | 同一机位，名牌关 | md5 `b976d8bdf1b0`；与 01 差分 27568 像素 |
| `03-many-cities-labels-on.png` | 5×5 共 27 块牌（三城 + 25 座新城），名牌开 | 日志 `牌子 27 块 → 候选 27 块 → 本帧画 11 块…重叠避让：移动 7 块，丢弃 16 块`：27 块挤在一屏时按优先级错开 7 块、放不下丢 16 块，屏幕上限 120 块里这一帧实际落 11 块 |
| `04-perspective-near.png` | 城边近景，透视，名牌开 | 日志 `投影 PERSPECTIVE weight=0.00 halfHeight=38.95 pitch=45.0 yaw=135.0 active=true`、`名牌诊断: 模式 PERSPECTIVE，牌子 3 块 → 候选 1 块 → 本帧画 1 块`（远处两块按既有距离规则不收，只画最近一块）；牌子实测 186×52、放大比例 1.26×1.30，城名区亮像素 2096、亮行高 26 屏幕像素 |
| `04c-perspective-near-labels-off.png` / `04d-perspective-near-labels-on.png` | 同机位关/开对照 | 逐像素差分（阈值 8）**5957 像素**，最大连通域即那块 186×52 的牌（@x334,y183） |

### 透视近景（04）补拍：`view force` 之前一直没生效，原因是发错命令通道

第一次拍 04 时 `/worldbox view force near` 连发数次全报 `Incorrect argument for command`。根因不是
视角状态机：`ViewCommands` 注册在 `RegisterClientCommandsEvent`（`ViewCommands.java:33`），`view` 是
**纯客户端命令树**；当时用 `mcadb call mc.runCommand` 发，命令走的是**服务端**命令派发器，服务端那棵
`/worldbox` 根本没有 `view` 子节点，所以在解析 `view` 后面就报了「参数不对」，状态机一次都没收到。

正确发法是走客户端的命令通道：

```bash
mcadb -s Dev call client.command '{"command":"/worldbox view force near"}'
# → {"ok":true,"executed":"client","command":"worldbox view force near"}
```

补拍时用这条命令一次成功，日志立刻出现 `视角状态：NEAR（progress=0.000，静止）… force=near` 与
`投影 PERSPECTIVE weight=0.00 halfHeight=38.95 pitch=45.0 yaw=135.0 active=true`，随后的 `名牌诊断`
从 `模式 ORTHO` 切成 `模式 PERSPECTIVE`。相机位：`tp 795.5 120 619.5 135 45`。
因此上一版记录里「`view force near` 不生效、`orthoWeight` 降不下来」的猜测**不成立**，视角状态机
没有缺陷，是调试脚本用错了命令通道。

