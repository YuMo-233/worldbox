# ADR 0010 · 远景里的建筑和树用像素精灵，不进地图取色

- 状态：已采纳（2026-12-05 主人拍板）
- 相关：ADR 0009（本条改写其 §6「城的体量进远景」）、ADR 0006（城市名牌也走 Twemoji PNG 贴图）、工单 `specs/worldbox-pixel-sprites.md`
- 涉及代码：`client/FarTerrainClient.java`、`far/FarTerrainMap.java`、`build/CityLayout.java`、`client/ui/CityLabelRenderer.java`

## 背景

原计划（ADR 0009 §6 + `specs/worldbox-voxel-far.md` 交付 B）是把城市建筑顶部方块的 MapColor 混进远景高度图，交付 A 还程序化放体素树。

主人看了世界盒子原版后改主意：**地图本体只保留地形；建筑和树不进地图取色**，改用像素版 emoji 图标来撑画面——城堡一个比较大的城堡 emoji、房屋就是房子、树就是树。

查世界盒子反编译源码（`KhromeHearts/MainModdingWorkspacee`，`Worldbox_code/Assembly-CSharp/`）确认：

- `BuildingMapIcon.cs` / `Building.cs:1326` 的彩色建筑图标是**小地图**用的（`pTile.minimap_building_x/y`），不是主画面。
- 主画面（`BuildingManager.fillVisibleObjects`）是每栋建筑各画自己的 sprite，没有「合成一个城图标」。
- `QualityChanger.update()`：`isLowRes()` 且 `_tween_buildings < 0.3f` 时 `_render_buildings = false`——**缩到很远时建筑整体淡出不画**，主画面只剩地形和名牌。

## 决定

1. **地形只画地形。** 远景高度图只包含生成器地形 + 城市地坪整平后的高度；建筑体积一律不进高度图、不取 MapColor。ADR 0009 §6 的「城那几列取最顶方块 MapColor」作废。
2. **建筑和树单独一层「像素精灵」**：四边形平铺贴在地表（不竖 billboard），随相机偏航旋转，让画面里始终是正的；不写进体素网格、不参与面光三档。
3. **图标来源 = Twemoji PNG 最近邻缩成像素图**：房子 / 树 16×16，城堡 32×32；CC-BY 4.0 署名。与城市名牌、HUD 用同一套资产目录。
4. **城的 LOD（照世界盒子的主画面行为，加上主人要的「远了能看见城」）**：
   - 屏幕投影直径 < 48 px：画**一个城图标**——首都或 `tier >= 3` 用城堡，其余用房子；
   - ≥ 48 px：在城建范围内按等级/人口撒**房子精灵**，每城上限 48 个，位置用 `cityId` 的确定性 hash，不依赖服务端布局种子。
5. **树**：按现有程序化树落点（FOREST 格 hash）放树精灵；屏幕上小于 2 px 不画。
6. **城墙 / 塔楼**：v1 由城堡图标代表，不做单独墙段；以后要细化再单开。

## 否决的备选

- **体素房子**：几何量太大，且方块搭出来的房子不像世界盒子的扁平观感。
- **竖 billboard**：正交 90° 正俯时牌面转到水平，看不见。
- **每栋真房子精确复现**：要城市布局种子，收益不值——精灵层是风格化重建，不要求与真方块一一对应。
- **完全照世界盒子「缩远建筑全消失」**：咱们需要俯瞰时能看见城的位置，所以保留城图标 LOD 这一层。

## 后果

- `specs/worldbox-voxel-far.md` 交付 B（房子/城墙/塔楼进体素）**作废**；交付 A 的体素树取消，改由本条精灵层实现。
- `SimSnapshot` **不需要加种子字段**：`CityInfo` 已有 id / x / z / population / tier / walls / territoryRadius，`PolityInfo` 已有 capitalCityId，够用。
- 服务端高度图仍负责把城市地坪整平后的高度写进去（那是地形），但不得写建筑顶面。
- 精灵层是一条独立渲染通道（贴图四边形），不是 AUI `WorldWindow`，也不是原版 `TextDisplay` 实体。
