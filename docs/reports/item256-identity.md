# 世界里的身份分不清（item 256）交付报告

## 结论

四条验收全部满足。PR #130（`YuMo-233/item256-identity`）HEAD `dd43bfab`，Actions run `49215343535`：
`build` 通过（44s）、`game-test` 通过（15m8s）。`AlliancePalette.COLORS` 一字未动（G4 归 item 248）。

## 实现落点（代码里能读到，这里只给指针）

| 验收 | 落点 |
| --- | --- |
| 1. 色板 7 → 16 槽 | `sim/PolityPalette.COLORS`；选色仍走 `polityId % COLORS.length` |
| 2. 单一色源随图层 | `client/ui/MapLayerColors.nameplateColor` / `legendColor` → `colorUnderCurrentLayer`，名牌主体 / 顶栏 / 圆盘 / 图例 / 地面填充共用 |
| 3. 战争 6 槽 + 配对 | `MapLayerColors.WAR_COLORS`、`warColorFor(int warIndex, boolean secondSide)`，图例 `MapLayerLegend.warRows` 出「战争 n：甲国 vs 乙国」 |
| 4. 军牌兵力与 +N 角标 | `NameplateTextLayout.countText`（军 = troops）、`NameplateOverlay.publish(next, culledCount)`、`NameplateRenderer` 传 `lastPlates − lastDrawn` |

## 门槛结论（G260–G263）

四道门槛都在 `build` 作业的 `./gradlew build` 里以 JUnit 执行，逐条 PASSED（原文照抄）：

```
PolityPaletteTest > paletteHasSixteenSlotsAndKeepsTheOldTealInSlotOne() PASSED
PolityPaletteTest > kingdomColorsAreFarEnoughApartFromEachOther() PASSED
PolityPaletteTest > hueGapsStayWide() PASSED
PolityPaletteTest > warColorsDoNotOverlapTheKingdomPalette() PASSED
MapLayerIdentityTest > allThreeOutletsAgreeOnTheSameLayer() PASSED
MapLayerIdentityTest > defaultLayerKeepsTheKingdomColor() PASSED
MapLayerIdentityTest > warPaletteHasSixDistinctSlots() PASSED
MapLayerIdentityTest > warPairingsDoNotOverlap() PASSED
MapLayerIdentityTest > switchingLayerActuallyChangesTheColor() PASSED
MapLayerIdentityTest > warLegendListsEachWarWithBothSides() PASSED
MapLayerColorsTest > warPaletteDoesNotCollide() PASSED
AlliancePaletteTest > paletteAvoidsKingdomAndWarColors() PASSED
AlliancePaletteTest > paletteColorsAreDistinctFromEachOther() PASSED
Item256ArmyTroopCountTest > countTextTakesTroopsForArmy() PASSED
Item256ArmyTroopCountTest > armyPlateLeavesRoomForTheTroopCount() PASSED
Item256ArmyTroopCountTest > troopCountStillUsesPopulationForCity() PASSED
```

- **G260** 色板 16 槽、槽 1 仍是 `#00A693`、两两分得开、不与战争色撞 —— 通过。
- **G261** 三种图层出口给出同一枚 ARGB、默认层王国色不变 —— 通过。
- **G262** 战争 6 槽、配对不重叠 —— 通过。
- **G263** 军牌文字含兵力数字 —— 通过（假兵力 1234 走 Entry 渲染路径）。

## 色板选色的硬约束（不写会踩坑）

同一份色板在仓库里被**两套度量**同时考察，且二者不可互推：

- `MapLayerColorsTest.distance()` 与 `AlliancePaletteTest.MIN_DISTANCE` 是**逐通道 L1**（|Δr|+|Δg|+|Δb|，上限 765），门槛 **120**；
- `PolityPaletteTest.MIN_DISTANCE = 60.0` 是**逐通道欧氏**。

L1 ≥ 120 蕴含欧氏 ≥ 69.3，反之不成立 —— 只按欧氏「看起来很远」挑色，会在 L1 门槛上假过。本次两组违例正是这么来的：
`#788820` 对战争色 `#AD4E1F` L1 只有 112、`#700070` 对 `#CC0058` 只有 116（欧氏 78.6 / 95.0，都过线）。

改后九个新槽：`#33FF00 #7DF368 #006600 #E3F2EA #C8FF41 #0D47A1 #A0BEFF #F906E0 #CDFF91`。
实测余量：16 色最小欧氏 **77.6**（门槛 60）、对 6 枚战争色最小 L1 **132**、对 6 枚联盟色最小 L1 **134**、新增色与原 7 色最小色相差 **25.1°**（门槛 25°）。
可用色相窗口只剩绿 68°–149°、蓝 208°–250°、品红 300°–308° —— 原 7 色的 ±25° 排他带把橙/红/黄全封死，新槽只能堆在这三带上靠明度拉开。

## 视觉证据

云端 `visual.yml` run `49216203674`（scene `worldbox/three-cities`、seed `20261206`、分支 `YuMo-233/item256-identity`）success，同机位默认图层：

- `docs/debug_shots/item256-01-city-army-default-layer.png`（透视干净帧）
- `docs/debug_shots/item256-01-city-army-default-layer-full.png`（带 HUD 全景）
- `docs/debug_shots/item256-02-city-army-ortho-default-layer.png`（正交）

场景脚本**不切图层**，联盟 / 战争两张同机位图取不到；这两层的配色与配对改由 `MapLayerColorsTest` / `MapLayerIdentityTest` / `AlliancePaletteTest` 的断言覆盖（按 G258 的口径：颜色类判据走断言，不走像素）。

## 不改的东西

- `AlliancePalette.COLORS`（6 槽）与 `AlliancePaletteTest` 原样保留；色板冲突时王国色板让路。
