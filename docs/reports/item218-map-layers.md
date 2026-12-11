# Item 218 地图图层：联盟与战争的独立着色

## 1. 背景

地图上只有王国色疆域。谁和谁是盟友、哪两块正在打，在图上完全看不出来，玩家只能靠记忆和事件日志。

## 2. 交付物

| 类型 | 路径 | 说明 |
| --- | --- | --- |
| 新增 | `src/main/java/com/yumo233/worldbox/client/ui/MapLayerMode.java` | 三档图层枚举（KINGDOM / ALLIANCE / WAR）+ 进程内当前档 |
| 新增 | `src/main/java/com/yumo233/worldbox/client/ui/MapLayerColors.java` | 图层取色表 + 诊断行（纯数据，无 MC / GL 依赖） |
| 新增 | `src/test/java/com/yumo233/worldbox/client/ui/MapLayerColorsTest.java` | 单测（6 条） |
| 改动 | `src/main/java/com/yumo233/worldbox/client/ui/TerritoryClaim.java` | `build` 增加图层重载（`colors == null` 走老口径） |
| 改动 | `src/main/java/com/yumo233/worldbox/client/ui/TerritoryOverlayRenderer.java` | 近景兜底路径接图层 + 诊断行 |
| 改动 | `src/main/java/com/yumo233/worldbox/client/pixel/TerritoryArtLayer.java` | 艺术填充路径接图层 + 诊断行 |
| 改动 | `src/main/java/com/yumo233/worldbox/client/ViewCommands.java` | `/worldbox view maplayer [kingdom\|alliance\|war\|cycle]` |
| 改动 | `src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java` | `/worldbox sim stance`、`/worldbox sim polity new` |
| 新增 | `ci/visual/scenario/worldbox/prep-item218-layers.sh` | 运行前准备（依赖 + options 核对） |
| 新增 | `ci/visual/scenario/worldbox/item218-layers.sh` | 场景脚本（造局 + 两对四帧） |
| 新增 | `ci/visual/scenario/worldbox/item218-layers-gate.sh` | 判据薄壳 |
| 新增 | `tools/item218_layers.py` | 判据工具（日志对账 + 像素掩膜 + 改前对照） |

分支 `YuMo-233/item218-map-layers`，PR #97。

## 3. 设计

### 3.1 三档取色口径（纯数据，可单测）

- **KINGDOM（默认）**：`snapshot.polityColor(id)`，与加图层之前逐格一致。
- **ALLIANCE**：按 `PolityInfo.allyPolityIds` 做并查集连成连通块（一个联盟一块），
  块按最小成员 id 升序取 `ALLIANCE_COLORS`；落单政体保留自己的旗色。
- **WAR**：`snapshot.wars()` 里第一场牵涉它的战争，a 侧取槽 2i、b 侧取槽 2i+1；
  没在打的政体保留旗色。

### 3.2 色板与间距

联盟色 `#2A6BFF / #9CFF00 / #00FFC8`，战争色 `#FF2000 / #7000FF`。
与王国色 `PolityPalette.COLORS`（7 色）逐通道绝对差之和最小 **134**（宝蓝 vs 王国紫 `#B06BFF`），
下限钉在 `MIN_PALETTE_DISTANCE = 120`，由单测钉住。理由：疆域填充 alpha 只有 0.55
（`TerritoryClaim.ART_ALPHA`），混过地形后色差按 0.55 缩水，间距定低了「异色」在画面上不成立。

### 3.3 切换入口

`/worldbox view maplayer [kingdom|alliance|war|cycle]`：客户端命令树，
与 `view ortho` / `view war` / `debug skin` 同一套（`ViewCommands`）。
图层位进疆域几何的**重建签名**，切档后下一帧重建；重建时打一行
`[map-layer] mode=… groups=… colors=… wars=…` 诊断行。

### 3.4 造局口子（新增命令）

云端场景一台客户端分饰不了两角（外交正路是发信等对方答复），所以加两条薄包装
（`SandboxSim.setStance` 本来就写着「调试指令 / 测试」用途）：
`/worldbox sim stance <a> <b> <stance>`、`/worldbox sim polity new <name>`，
门槛与 `sim` 其余节点一致：op / god。

### 3.5 为什么不进存档

图层是纯观感偏好，不改变任何模拟结果、也不影响他人世界，所以不进 `SimSnapshot.flags`，
不需要版本号升级。

## 4. 验收

### 4.1 单测（`./gradlew build` 的 build job）

- run **48707023248**（`gh workflow run build.yml -R YuMo-233/worldbox --ref YuMo-233/item218-map-layers`，
  HEAD `493795a`）：`build` job **success**（编译 + 709 条单测 + 打包）。
  早前同一条 PR 上的 run **48684859501**（sha `590bd36`）`build` **success**、`game-test` **success**，
  那一轮的 Java 代码与 HEAD 完全一致（此后只动过 CI 脚本与文档）。
  其中 `MapLayerColorsTest` 新增用例：

| 测试 | 断言 |
| --- | --- |
| `allianceLayerPaintsAlliesTheSameAndStrangersApart` | A=B 同色；A≠C、A≠D；C≠D（两个落单国各自保留旗色）；落单国不借用联盟色；只有一个分组且成员是 A、B |
| `warLayerSeparatesTheTwoSidesAndDoesNotBorrowAllianceColors` | C≠D；战争色不等于任何联盟色；A、B 保留旗色；有一场战争 |
| `kingdomLayerKeepsKingdomColors` | 逐政体等于 `snapshot.polityColor`；无联盟分组 |
| `kingdomLayerClaimIsCellForCellIdenticalToLegacyBuild` | 王国色图层的疆域宣称图与改前老口径**逐格同色**（「默认观感不变」的可执行证据） |
| `allianceAndWarLayersActuallyChangeTheClaimColors` | 切联盟图层后确实有格子换了颜色 |
| `palettesDoNotCollide` | 联盟色 / 战争色 / 王国色三套之间、以及各自内部的距离都 ≥ 120 |
| `diagnosticLineCarriesMachineReadableColors` / `emptySnapshotIsSafe` | 诊断行格式与空快照兜底 |

（`diagnosticLine…` 与 `emptySnapshotIsSafe` 两条算在 6 条之外的同文件用例里，合计 8 条。）

### 4.2 云端画面（`visual.yml` 场景 `worldbox/item218-layers`）

- run **48706068599**（`gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item218-map-layers`，
  `scene=worldbox/item218-layers`，`seed=20261206`，`prep_script=…/prep-item218-layers.sh`，
  `gate_script=…/item218-layers-gate.sh`，`timeout_minutes=90`）：job `shot / visual-shot` **success**，
  判据 **`verdict=GREEN`**，退出码 0。前一轮同一条场景是 run **48703777131**（`verdict=GREEN`，
  设计相同、只少了判据 3b）。

逐条读数（判据输出原文摘要）：

```
== 判据 0：图层诊断行（读客户端日志，不读像素） ==
  联盟分组 #1,#2 的颜色：#2A6BFF, #2A6BFF
  交战对 #3-#4 的颜色：#FF2000 / #7000FF
  默认档逐政体颜色：{1: '#FF6B4A', 2: '#00A693', 3: '#B06BFF', 4: '#FFC94A'}
  诊断行判据全过
== 判据 1：两套图层都重涂了成片的疆域 ==
  联盟那一对的重涂掩膜 30931 像素 / 交战那一对的重涂掩膜 27252 像素（下限 2000）
  联盟掩膜连通块 6 个（最大 [14968, 11223, 1474, 398]），战争掩膜连通块 9 个（最大 [11757, 4668, 3178, 1721]）
  联盟掩膜左 14647 / 右 16284 像素；战争掩膜左 15491 / 右 11761 像素
== 判据 2：联盟帧里那两块地同色 ==
  联盟块间色差：色差   31.5（≤ 40）PASS
== 判据 3：联盟帧里两块地都真的被重涂了 ==
  左侧位移  106.3 / 右侧位移  199.4 PASS
== 判据 4：战争帧里交战两块地不同色 ==
  交战块间色差：色差  225.3（≥ 55）PASS
== 判据 3b：战争帧里交战两块地各自相对默认帧的位移 ≥ 55 ==
  左侧位移  277.8 / 右侧位移  217.2 PASS
== 对照（改前产物）：把默认帧当联盟帧喂判据 2，必须判红 ==
  默认帧上这两块地的色差  193.5（同色需 ≤ 40）FAIL
  对照判红（符合预期：改前只有王国色，这两块地本来就不同色）
== 对照（改前产物）：把默认帧当战争帧喂判据 3b，必须判红（位移应为 0） ==
  左    0.0 / 右    0.0（需 ≥ 55）FAIL
  对照判红（符合预期：改前没有图层，位移只能是 0）
verdict=GREEN
```

三个位移读数（主人点名要的那三个）：**联盟-位移 106.3 / 199.4**、**战争-位移 277.8 / 217.2**、
**对照-位移 0.0 / 0.0**。

### 4.2b 为什么要有判据 3b

「交战两块地不同色 ≥ 55」这条在**没做图层时也成立** —— 默认王国色本来就是两块不同色。
真正证明「战争图层生效」的是「交战两块地各自相对默认帧都被重涂过」（位移 ≥ 55），
和联盟那一对用的是同一套算法、同一个阈值，没有放宽。
对照同理：把只有王国色的帧同时当 before / after，位移必然是 0 → 判红。

### 4.3 对照（改前产物必须判红）—— 已做，两条

判据内建两条对照，都把「默认图层帧」（就是改前产物能画出的唯一形态：只有王国色）当成图层帧喂进去：

1. **判据 2 的对照**（两块地同色 ≤ 40）：默认帧读数 **193.5**（远超 40）→ 判红；
   同一轮 `02-alliance-layer` 是 **31.5**（≤ 40）→ 判绿。
2. **判据 3b 的对照**（两块地各自位移 ≥ 55）：默认帧读数 **0.0 / 0.0** → 判红；
   同一轮 `04-war-layer` 是 **277.8 / 217.2** → 判绿。

也就是说：这两条判据在改前产物上必红、在改后产物上必绿，不是「怎么都绿」。

### 4.4 截图存盘路径

云端产物 artifact **`visual-worldbox-318`**（run 48706068599；上一轮是 `visual-worldbox-316`），解包后：

```
worldbox/item218-layers/shots/01-alliance-kingdom.png   联盟那一对，默认图层（王国色）
worldbox/item218-layers/shots/02-alliance-layer.png     联盟那一对，联盟图层
worldbox/item218-layers/shots/03-war-kingdom.png        交战那一对，默认图层
worldbox/item218-layers/shots/04-war-layer.png          交战那一对，战争图层
worldbox/item218-layers/shots/item218-calib.txt         坐标留档（城位 / 机位）
worldbox/item218-layers/item218-gate.txt                判据全文
worldbox/item218-layers/item218-readings.json           判据读数 JSON
```

图只存盘，未在本机 Read 回看（按工单要求，人眼核图由主人做）。

## 5. 云端踩过的坑（给下一个人）

1. **`/worldbox view picktest` 吃的是 GUI 缩放坐标**，不是窗口物理像素。按 854×480 传参时
   标定照样能算出来，但整张图偏半屏，采样点全落到无主荒野（读数全是草地色）。
2. **像素艺术层的画面与相机投影有系统性偏移，而且棋盘边缘会把视野裁掉一半**。
   相机贴北缘时那一对疆域只剩 400 来像素；贴南缘时整块跑到画面外。
   棋盘 1024 格、俯瞰视野约 1006×564 格 ⇒ 相机必须落在 `x≈512、z∈[282,742]` 这条带里。
   最终场景就是按这条带布的两对（z=350 / z=700）。
3. **`picktest` 的读数在日志里出现两次**（聊天栏回显 + ViewCommands 日志行），
   靠 `tail -3` 取点会拿到重复点、仿射欠定。
4. **`setup three` 会超 scaffold 的 30 秒命令回执窗口**（回包 `{"ok":false,"error":"timeout"}`，
   但命令在服务端已跑完），所以不能看回包，要轮询城数。
5. **同一坐标建第二座城会被 `settleMinDistance` / 地形拒**，要一串候选点逐个试并复核。
6. **一块疆域会被地形（河流 / 山脊 / 城址）切成好几片**，判据别用「两个最大连通块」认两块地，
   按画面竖直中线分左右两半取平均才稳（第 12 轮实测把交战两侧判成同色 4.2）。
7. **`set -u` 撞未定义变量会让场景脚本静默结束**（日志里只有一行 unbound variable），
   已加 `trap ERR` 打行号。

## 6. 不做

- 附庸不画额外着色（归 Item 188 v4 的名牌纹章格 + 边条）。
- 名牌「+N 点不开名单」那块（原单另一半，已拆成 Item 219）。
- Item 104 已有的战争可视化（血迹 / 战线）不动。