# 居民名牌：只给 KING/LEADER 挂，且挂中文名

**性质**：缺陷修复（工单 `specs/worldbox-resident-nameplate.md`）。
**分支/PR**：`YuMo-233/resident-nameplate`，PR #48。
**日期**：2026-12-09。

## 1. 谁让它显示的（结论 + 证据）

**结论：原版 `LivingEntityRenderer` 覆写了自己的 `shouldShowName(T)`，判据里根本没有「有没有自定义名」这一项；
64 格内任何活体都会被画名牌，名牌内容取 `getName()`，无自定义名时就是 `getTypeName()` = 裸翻译键。**

不是插桩猜的，是逐层读反编译源码核出来的（`neoforge-21.1.268-sources.jar`，MC + NeoForge 全量源码）：

| # | 位置 | 原文（关键行） | 说明 |
|---|---|---|---|
| 1 | `net/minecraft/client/renderer/entity/LivingEntityRenderer.java:238-268` | `protected boolean shouldShowName(T entity) { double d0 = this.entityRenderDispatcher.distanceToSqr(entity); float f = entity.isDiscrete() ? 32.0F : 64.0F; if (d0 >= (double)(f * f)) return false; ... return Minecraft.renderNames() && entity != minecraft.getCameraEntity() && flag && !entity.isVehicle(); }` | **真凶**。`flag` 只含「对本地玩家是否隐藏」，队伍可见性 switch 优先；**不看 `hasCustomName()`、不看 `isCustomNameVisible()`** |
| 2 | `net/minecraft/client/renderer/entity/EntityRenderer.java:98-102` | `var event = new RenderNameTagEvent(p_entity, p_entity.getDisplayName(), this, ...); NeoForge.EVENT_BUS.post(event); if (event.canRender().isTrue() \|\| event.canRender().isDefault() && this.shouldShowName(p_entity)) { this.renderNameTag(p_entity, event.getContent(), ...); }` | 事件默认 `TriState.DEFAULT`，没人改就落回第 1 条的渲染器覆写 |
| 3 | `net/minecraft/client/renderer/entity/EntityRenderer.java:175-177` | `protected boolean shouldShowName(T entity) { return entity.shouldShowName() \|\| entity.hasCustomName() && entity == this.entityRenderDispatcher.crosshairPickEntity; }` | 基类这版才看 `isCustomNameVisible()`，但被 `LivingEntityRenderer` 覆写盖掉了 |
| 4 | `net/minecraft/world/entity/Entity.java:2606` `getName()` | `return this.getCustomName() != null ? ... : this.getTypeName();` | 无自定义名 → 类型描述 → `entity.worldbox.<race>_resident` |
| 5 | 全量源码 `setCustomNameVisible(` 调用点 | 仅 `SpawnArmorTrimsCommand.java:152`、`Tadpole.java:240`、`MushroomCow.java:182`、`Pig.java:221`、`Mob.java:1344`（且要求 `hasCustomName()`）、`Villager.java:830` | 对居民一条都不适用；三仓库 grep `setCustomNameVisible` / `shouldShowName` / `RenderNameTagEvent` 同样零命中 → **不是外部 mod，也不是我们设的** |
| 6 | `EntityRenderer.renderNameTag` + `EntityAttachment.NAME_TAG` | `poseStack.translate(vec3.x, vec3.y + 0.5, vec3.z); poseStack.scale(0.025F, -0.025F, 0.025F); font.drawInBatch(..., -1, ...)` | 名牌在 bbHeight + 0.5 格、纯白字（`-1`），这也决定了 G330/G331 的条带位置与「近白像素」判据 |

由此推出**修法只能落在渲染器层**：`AbstractResident#shouldShowName()`（实体层）对 `LivingEntityRenderer` 不生效，
必须覆写 `ResidentMobRenderer#shouldShowName(AbstractResident)`。实体层那层覆写仍保留，给 `/data`、GameTest 与将来的渲染器变更兜底。

> 为什么 lang 补键只是断根不是修复：补了键，名牌会显示「人类居民」而不是裸键，但**普通居民照样挂名字**，
> 与「普通角色一个字都不挂」的要求相反。所以 lang 补键与「只给 KING/LEADER 挂」两件事都要做。

## 2. 改动

| 文件 | 改动 |
|---|---|
| `src/main/java/com/yumo233/worldbox/sim/ResidentDuty.java` | 新增 `public boolean isNameplateWorthy() { return this == KING \|\| this == LEADER; }` |
| `src/main/java/com/yumo233/worldbox/sim/ResidentNameplate.java` | 新增纯 Java 判定：`shouldShowName(ResidentDuty)`、`hasName(String)`。放 `sim` 而不是 `entity` 是因为 `src/test` 的类路径**不带 Minecraft**，单测不能碰实体类 |
| `src/main/java/com/yumo233/worldbox/entity/AbstractResident.java` | 新增 `TAG_RESIDENT_NAME = "residentName"`、synched `DATA_RESIDENT_NAME`（`EntityDataSerializers.STRING`，默认 `""`）、`getResidentName()/setResidentName()`；`getName()` 有名取字面量否则 `super.getName()`；`shouldShowName()` 走 `ResidentNameplate` |
| `src/main/java/com/yumo233/worldbox/client/render/ResidentMobRenderer.java` | **生效点**：`@Override protected boolean shouldShowName(AbstractResident entity) { return ResidentNameplate.shouldShowName(entity.getDuty()) && super.shouldShowName(entity); }` |
| `assets/worldbox/lang/{zh_cn,en_us}.json` | 补 `entity.worldbox.{human,zombie,skeleton}_resident`（人类居民 / 僵尸居民 / 骷髅居民 / Human·Zombie·Skeleton Resident） |

名字来源：`sim/ResidentNames.name(long worldSeed, int cityId, int serial)`，确定性、永不为 null；
**没有改动它的姓氏表/名字表内容与顺序**（只读不改）。实算 20261206 种子、城 7、serial 11001/11002/11003：
`粟桂玲` / `秦杰` / `华梦晨`。

不做的事（工单红线，逐条对齐）：

- 不给普通角色 `setCustomName`：显示名玩家可改，会污染存档（`docs/reports/item110-real-entities-plan.md:85`）。
- 不动 `ResidentMobRenderer` / `ResidentHumanoidModel` 的模型与贴图（G211-3 已验收外观）。
- 不动 `sim/ResidentNames.java` 的表格内容与顺序。

## 3. 门禁读数

（本节只贴真实命令与真实输出；G338/G339/G340 见第 4 节云端与 diff。）
