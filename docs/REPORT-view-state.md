# 交付 B：视角状态机（Item 68）实测报告

分支 `YuMo/view-state`（基点 master `87e7f3b`）。提交：`5789375` 骨架 → `4755ff7` → `a62e860` 城地坪 →
`78df778` view info 落日志 → `80b6bc7` 门禁与取证。

## 改了什么

- 新增 `src/main/java/com/yumo233/worldbox/client/ViewState.java`（两个状态 + 400 ms 停留 + 300 ms 渐变，纯 Java，
  所有档位从同一个 `progress` 派生）、`client/ViewStateClient.java`（每帧喂相机高度）、
  `mixin/LevelRendererMixin.java`（`renderSectionLayer` HEAD cancel，priority 1500，只认实心/挖洞/剪影/半透明/绊线五档）、
  `worldbox.mixins.json`、`client/ViewCommands.java`（`/worldbox view info|force overview|near|auto|mixin on|off`）。
- 改 `far/VoxelLod.java`（删 `byCameraHeight`/`byBlocksPerPixel`，格宽改由状态给）、`far/FarTerrainClient.java`、
  `far/FarDebugStats.java`（`远景 LOD：…` 行）、`far/VoxelSurface.java`（128 格对齐）、`client/SandboxPixelRenderer.java`
  （scale / quantize 跟状态走）、`shaders/sandbox_post.fsh/.json`（Quantize uniform）、`client/VanillaMeshUploader.java`（崩溃修复）。
- 新增城地坪链路：`sandbox/HeightmapOverlay.java`、`build/CityPlateOverlay.java`、`build/CityPlateRefresher.java`；
  改 `far/SandboxHeightmapSender.java`（decorate 两段有序链 + `refreshColumns` 增量）、`build/CityBuilder.java`。
- 新增测试：`src/test/java/com/yumo233/worldbox/client/ViewStateTest.java`（11 条）、
  `sandbox/CityPlateTest.java`（8 条）、`gametest/CityPlateGameTest.java`（3 条）、`gametest/ViewStateGameTest.java`（2 条）。
- 新增工具：`tools/view_shots.sh`、`tools/g48_check.py`。

## 数字

- `./gradlew test`：120 tests / 0 failures。
- `runGameTestServer` 512：`32 GAME TESTS COMPLETE IN 22.89 s`，`All 32 required tests passed`。
- `runGameTestServer` 1024：`32 GAME TESTS COMPLETE IN 41.89 s`，`All 32 required tests passed`。
- `./gradlew build`：`build/libs/worldbox-1.0.0.jar` 481523 B；`META-INF/jarjar/` 计数 0；jar 内有 `worldbox.mixins.json`、无 refmap。
- G42（真客户端 cancel 计数）：俯瞰 `230710 → 232305 delta=1595`；近景 `233040 → 233040 delta=0`。
- G44（LOD）：俯瞰 `V=4（状态 OVERVIEW 给的格宽，目标 4）… 细层 1024×1024 @ (0,0)（原点 0 格对齐）`；
  近景 `V=1 … 细层 512×512 @ (256,256)（原点 128 格对齐）`；force 后 0.4 s 目标已变；`grep byCameraHeight|byBlocksPerPixel` 0 命中。
- G45（接缝）：近景 `SeamStart=115.20 SinkDepth=0.150（半径 192.0）`（=0.6R）；俯瞰 `SeamStart=-1000000.00 SinkDepth=0.000`。
- G41：游戏内 `ViewStateGameTest` 打出的两行与真客户端 `/worldbox view info` 逐字一致（见上两条）。
- G46：`城市地坪高度图重发 #1/#2/#3：1024×1024，间隔 7451 / 5411 ms，重算 0/2/5 ms`；`高度图 vs 真方块比对 12 个点，最大差 1 格`。
- G48：`.tmp-g48/` 32 帧，最低远景占比 88.49%，最大帧间跳变 2.09× 中位数 → 通过。
- 截图（`docs/debug_shots/`，字节）：`view-overview-1.png` 88420、`view-overview-2.png` 88346、`view-near-1.png` 464948、
  `view-transition-down-1.png` 212438、`view-transition-up-1.png` 218913、`view-seam-1.png` 455509、
  `view-city-far-1.png` 102575、`view-redcircle-1.png` 94458、`view-redcircle-before.png` 88336。

## 没做完 / 只能人工看

- G43 / G47 的观感判读（近景与 `voxel-far-3.png` 是否一致、红圈机位前后差别、地面有没有低分辨率绿斑）需要监工看图；
  机器侧证据已备：近景 `shouldHideRealBlocks()==false` + 沙盘里箱子/告示牌方块实体与掉落物都在（`ViewStateGameTest`，两尺寸均绿）。
- 工单 §10 已知不能自动验的两项（300 ms 渐变观感、麻点密度与 0.15 格下压观感）同样留给人工。