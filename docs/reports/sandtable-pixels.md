# 沙盘像素图层验收

本机普通渲染，英文界面，854 × 480，GUI 缩放 2。下面的像素范围只适用于这份画面。没有加载 Iris 光影包，也没有运行云端截图任务。

## 同机位对照

本机在已有的独立三城测试世界中运行以下命令。复用模式会在测试世界放置矿石和生物。客户端位于沙盘维度，游戏时间固定在 6000，模拟暂停。

```bash
VB_RUN_LOG=run/logs/latest.log VB_PORT=25743 VB_REUSE_WORLD=1 VB_SHOT_DIR="docs/debug_shots/sandtable-pixels/scene" bash ci/visual/scenario/worldbox/sandtable-pixels.sh en_us
```

- 8 张画面均首次取样成功。下述范围按窗口像素计算，右边界和下边界不计入。
- 对比 `residents-1.png` 到 `residents-5.png`，右城重叠区 `(700,310)–(789,398)` 相对首帧变化 0、0、0、0 像素。`without-residents.png` 的同一区域变化 2,886 像素。移动中的居民会正常换位置。
- 在 `(300,140)–(600,260)` 内统计每个图块独有的非透明 RGB。首帧六种生物和八种矿石均命中。移除并恢复 `(503,120,478)` 的钻石矿后，首帧、`mined.png`、`restored.png` 的钻石专色分别为 30、0、30 像素，其他七矿的计数各自不变。

## 点选与缩放

截图目录为 `docs/debug_shots/sandtable-pixels/`。

- `merged-ore.png` 直接点到煤矿，卡片显示 Coal Ore 和坐标 491、518。再次点击后 `selfollow visible=false`。
- `merged-boar.png` 和 `merged-far.png` 显示 Wild Boar、Resting、16 / 16。镜头由高度 155 拉到 699 再返回，面板锚点依次为 `(482.3,280.5)`、`(434.9,315.3)`、`(482.3,280.5)`，再点原目标后面板收起。
- `merged-resident-check.png` 的居民卡片显示姓名、种族、城市、职业、行动和生命值。回到高度 104 的自动近景，日志读数为 `居民 活跃=25 近景=25 纸片=0`。

## 专项回归

33 个测试类中选中的 221 项通过。以下为复跑筛选范围。本机在含中文的路径下另用临时 Gradle 初始化脚本把测试类路径映射到同一检出的 ASCII 目录联接。

```bash
./gradlew.bat --offline --console=plain test --tests '*.MapSpritesTest' --tests '*.ResidentPresentationTest' --tests '*.ResidentSpriteArtTest' --tests '*.SpriteMotionTest' --tests '*.ResidentSpriteGroundTest' --tests '*.ResidentWorkPoseTest' --tests '*.CreaturePixelLayerBuildTest' --tests '*.FarSpriteHandoffTest' --tests '*.IndividualSelectionTest' --tests '*.InspectionPickingTest' --tests '*.InspectionCardTest' --tests '*.LandInspectionTest' --tests '*.TreeSiteStoreTest' --tests '*.BoardPacketTest' --tests '*.LangKeysTest' --tests '*.SimSnapshotCacheTest' --tests '*.SimSnapshotTest' --tests '*.ResidentAppearanceSnapshotTest' --tests '*.SimClientStateQueuedTest' --tests '*.PlayerViewSettingsTest' --tests '*.CreatureLedgerTest' --tests '*.WildlifeEcologyTest' --tests '*.ResidentBehaviourTest' --tests '*.NearbyActorsTest' --tests '*.PixelPostFxWiringTest' --tests '*.IrisCompatTest.standardWorldLayersSubmitBeforeThePackFinalizes' --tests '*.IrisSceneRendererTest' --tests '*.ResidentSceneIdentityTest' --tests '*.ResidentMotionTest' --tests '*.PixelDotLayerTest' --tests '*.FarSpriteGroundTest' --tests '*.PixelBandTest' --tests '*.SelectionPlacementTest' --tests '*.SimClientStateTest' --no-configuration-cache
```
