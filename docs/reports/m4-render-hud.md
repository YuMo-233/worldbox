# REPORT — M4 沙盘呈现与 HUD

分支 `YuMo/sanddab-m4-hud`（基线 `master` = `ebdc12c`）。本单不开 PR、不合 master。

## 1. 做了什么

### 数据链路（服务端 → 客户端）

- `com.yumo233.worldbox.net.SimSnapshot`：不可变值类，用定长 `ByteBuf` 编码（varint 长度前缀的短字符串），
  带防御上限（城 ≤ 4096、军 ≤ 4096，超了抛异常拒绝解包），带 `signature()` 让客户端只在真变了才重建画面。
  字段按工单：`day / speed / size / nextTickInMillis / polities[] / cities[] / armies[] / selectedKind / selectedId /
  hud / labels / territory / armiesOn`。
- `SimSnapshotPayload` + `SimSnapshotInbox` + `SimSelectPayload`：包注册与网络线程 → 渲染线程的交接。
- `com.yumo233.worldbox.sim.SimSyncService`：`ServerTickEvent.Post` 里 50 ms 节流 + 按玩家的发包签名去重；玩家登出、切换维度进出沙盘，或执行 `/worldbox enter` / `/worldbox leave` 完成传送时，只清该玩家的发包签名，不动个人设置与模拟状态。玩家首进、重进或重连后回到沙盘时，首轮同步即使状态没变也会发一份快照；改开关 / 改选中走 `pushNow` 跳过节流。组装一律走 `SimHost.view(server)` 深拷贝。
- `WorldBoxNetwork.VERSION` `"1"` → **`"2"`**。
- `client/ui/SimClientState`：渲染线程只读的快照缓存，持有当前 + 上一份（插值用），本地乐观选中。

### 四样画面

1. **疆域染色** `client/ui/TerritoryClaim`（纯 Java，无 `net.minecraft`）+ `TerritoryOverlayRenderer`（只负责重建 / 上传 / 画）。
   按世界盒子原版「按格宣称」：
   - 采样格 `TERRITORY_CELL = 2`（1024 沙盘 = 512×512 采样格）。
   - 每格找平面最近城，距离 ≤ `territoryRadius × (1 + 值噪声)` 才归属；噪声种子 = `polityId`，晶格 4 采样格（8 方块），幅度 ±18%。
   - 地表 ≤ 海平面（`FarTerrainClient.seaLevel()`，有高度图听高度图的）→ 不宣称。
   - 陡坡阻断：4 格步长走到最近城，任一步高差 > 3 即该格不宣称。
   - 同王国深浅两档：`Math.floorMod(cellX*13 + cellZ*29, 5) != 0` 判同化，未同化 ×1.15 提亮（约 1/5 浅色，亮度差 15%）。
   - 每格 ±4% 亮度抖动，哈希源 `cellX*31 + cellZ*17 + polityId`。
   - 王国边界（含「有主 vs 无主」）沿公共边画 0.6 格宽提亮窄条，alpha 140；填充 alpha 77（≈0.30）。
   - 四顶点高度取客户端高度图角点共用（防裂缝），整体抬 0.08 格；`RenderType.debugQuads()` + 自补混合、不写深度。
   - 三种画法 `/worldbox ui territory mode fill|outline|off`，默认 `fill`；**相机离海平面 > 600 格自动降为 outline**
     （`TerritoryOverlayRenderer.OUTLINE_DISTANCE`），远视距下只留边界线，省顶点也防逐格四边形闪成一片。
   - 以上是 M4 的世界层画法。沙盘内启用 Iris 光影包时，`IrisTerritoryOverlay` 默认改用 GUI shader，以主帧深度判遮挡；俯瞰画填色和边界，近景只画边界，不走上述世界层模式与高度分流。设 `client.irisTerritoryScreenSpace=false` 可交回旧世界层。见 [光影领土屏幕层](item384-phase-d.md)。
2. **城市人口名牌** `client/ui/CityLabelRenderer`：城名 · 人口，tier ≥ 2 且 < 800 格再补一行「兵力 N」；
   投影自己算（`ScreenProjector`），> 1500 格 / 背后 / 视口外剔除；同屏 ≤ 120 个，撞了往下错行（最多 6 行）。
3. **军队旗帜** `client/ui/ArmyMarkerRenderer`：6 格旗杆 + 3×2 billboard 旗（王国色）+ 地面半径 4 圆圈；
   位置用 `SimClientState.armyX/armyZ` 在前后两份快照之间按 `interpFraction()` 线性插值，行军是滑的。
4. **HUD** `client/ui/SandboxHud`（`RegisterGuiLayersEvent.registerAboveAll`）：顶栏
   `第 N 天 · 速度 x2 · 城 5 座 · 在外军队 2 支 · 下次推进 0.8s`（暂停显示「已暂停」、不显示倒计时）；
   左上选中面板：城 11 行（名/王国/人口/粮食/兵力/幸福/科技/等级/城墙/疆域半径/坐标）、
   军 7 行（编号/王国/兵力/出发城/目标城/行军/坐标）。名牌先画、顶栏与面板后画（面板压住名牌）。

### 交互与指令

- `client/ui/SandboxInputHandler`：左键（`InputEvent.MouseButton.Pre`，仅 `screen == null` 且沙盘维度）取屏幕 40 像素内
  最近的城或军队，切本地选中并发 `SimSelectPayload`；Tab 按 id 循环切城。
- `command/SandboxUiCommands.node()`：`ui hud|labels|territory|armies on|off`、`ui territory mode fill|outline|off`、
  `ui select <none|city:N|army:N|裸数字>`、`ui status`。
- `WorldBoxCommands.onRegisterCommands` 链上**只加一行** `.then(SandboxUiCommands.node())`（`build` 段之后），
  `pixel` / `sim` / `build` 三段未动。

## 2. 门禁实测

（见 `GATES.md` 末尾 `## M4 门禁` 一节，原文照抄。）

## 3. 没做到的 / 已知限制

- **鼠标点选（M4-7 的左键那一半）没法自动化验证**。aiscaffold 的 `client.tap` 走 `InputInjector.worldClick`，
  合成不出 NeoForge 的 `InputEvent.MouseButton.Pre`（`InjectionHooks.register` 在 jar 里没有调用者），
  实跑里 `client.tap` 后 `selected` 也不会变。所以门禁里那一项只能拆成两半：
  键盘 Tab 循环切城（实测通过，`selected=none → city:1 → city:2`，面板跟着换）、
  以及 `/worldbox ui select "city:N"|"army:N"` 命令（实测通过）。
  鼠标路径本身（40 像素内最近者胜）由 `ScreenProjector.pickNearest` 的 JUnit 用例覆盖，缺的是真机端到端。
- **相机超过 600 格自动降 outline 这件事没截到对比图**。代码路径是
  `TerritoryOverlayRenderer` 里 `cameraPos.y - seaLevel > OUTLINE_DISTANCE` 或工单开关任一命中就走
  `claim.outlineGeometry()`，`/worldbox ui territory mode outline` 的实拍对比已经证明 outline 几何本身能画
  （同机位 `m45-hero.png` 填充 vs `m45-outline.png` 轮廓，`diff>8 = 92114` 像素），
  但「相机升到 700 格自动切」这一步没单独拍。静态逻辑一眼可查，实拍没做。
- **深浅两档（同王国浅/深）已撤回**（提交 `5435ce6`）。它和「每格 ±4% 抖动」在画面上叠起来分不清，
  而且 `TerritoryClaimTest` 里那条断言让疆域看起来像补丁布，评审后按"先回到单色 + 抖动"处理。
  代价是工单里"约 1/5 浅色"那条现在不成立，测试里的 (c) 数字只作历史记录保留。
- **军队旗帜的尺寸/朝向在远机位几乎看不见**。旗面 3×2 格、旗杆 6 格，一旦相机离到 100 格以上就只有几个像素；
  排查时多次误判成"没画"，最后是靠 canary 实验（在相机正前方 15 格硬塞一个青色四边形）
  证明渲染通道没问题，再把人贴到 20 格内才拍清楚。要不要给远处旗帜加一个最小屏幕尺寸，
  是下一轮的事（工单没要求，没动）。
- 沙盘里 `mc.getBlock` / `data get block` 都读不到方块（`chunk not loaded` / "not a block entity"），
  所以旗帜的地面高度只能靠客户端自己的高度图（`FarTerrainClient.surfaceYAt`）；军队服务端模型没有 y 字段，
  垂直位置 100% 是客户端推算的。地形改动后高度图没刷新时，旗帜可能浮空/埋地。

## 4. 下一步建议

- **给旗帜加最小屏幕尺寸下限**：屏幕投影后小于 8 px 的，按 8 px 反向撑大（或干脆换成图标），
  否则大地图行军看不出谁在动。
- **补真机鼠标点选**：NeoForge 侧可以监听 `ScreenEvent.MouseButtonPressed` 之外的 GLFW raw 事件，
  或者给 aiscaffold 提一个用 GLFW `glfwSetMouseButtonCallback` 注入的路径；再不然本机用
  `robot.js`/AutoHotkey 发系统级鼠标事件也能验（绕开 aiscaffold）。
- **相机高度切 outline 的实拍补一张**：`tp` 到 y≥700 俯拍，与 y=150 同角度对比。
- M4 的世界层疆域用 `debugQuads`，每格 4 顶点，112 城时 102 万顶点 / 232 ms 重建；等城数再翻倍前
  应该考虑把每格四边形合批成一张纹理或改成实例化，否则单次重建会摸到一帧的预算。
- `SimSnapshot` 的 `signature()` 已经把每城的 tier/radius/王国色都混进去了，疆域重建是"任意一城变了就全量重建"。
  城多起来以后可以按王国分块重建（只有该王国的城变了才重建该块）。

