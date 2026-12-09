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

编号说明：工单最初写 G325–G332，后被更正的 G333–G340 也被别的段占了（合并期 `GATES.md` 已排到 G356）。
按「追加在末尾、取现有最大号 +1」的规矩，本轮实号 **G357–G364**，对应关系：

| 工单号 | 实号 | 内容 |
|---|---|---|
| G333 | G357 | `./gradlew build` |
| G334 | G358 | `./gradlew test --rerun-tasks` |
| G335 | G359 | shouldShowName 判定单测 |
| G336 | G360 | getName 回退单测 |
| G337 | G361 | GameTest（服务端，两种 world 尺寸） |
| G338 | G362 | 云端 citizen 图头顶无字 |
| G339 | G363 | 云端 king 图头顶有中文名 |
| G340 | G364 | 改动范围 / 没动红线文件 |

### G357 能编译打包

```
$ ./gradlew build --console=plain ; echo "BUILD exit=$?"
BUILD exit=0
BUILD SUCCESSFUL in 23s
7 actionable tasks: 2 executed, 5 up-to-date
```

### G358 全量单测

```
$ ./gradlew test --rerun-tasks --console=plain ; echo "TEST exit=$?"
TEST exit=0
BUILD SUCCESSFUL in 44s
6 actionable tasks: 6 executed
# 聚合 build/test-results/test/*.xml
files=79 tests=536 failures=0 errors=0 skipped=0
```

### G359 shouldShowName 判定（单测）

```
$ ./gradlew test --tests '*ResidentNameplateTest*' --rerun-tasks --console=plain
ResidentNameplateTest > shouldShowName_is_true_only_for_king_and_leader() PASSED
ResidentNameplateTest > shouldShowName_ignores_whether_a_name_exists() PASSED
ResidentNameplateTest > getName_falls_back_to_super_when_resident_name_empty() PASSED
ResidentNameplateTest > getName_uses_resident_name_when_present() PASSED
ResidentNameplateTest > getName_follows_resident_name_after_change() PASSED
BUILD SUCCESSFUL
```

覆盖工单要求：CITIZEN=false、SOLDIER=false、KING=true、LEADER=true；CITIZEN 就算有名字也 false；
KING 就算没名字也 true（名字只决定显示什么，不决定挂不挂）。

### G360 getName 回退（同上第 3–5 条）

名称为空 → `super.getName()`（即类型名，lang 现在有键，显示「人类居民」等）；
名字非空 → 就是那个名字；改名后 synched 字段与 `getName()` 同步。

### G361 GameTest（云端，build.yml run 48194538029）

两种沙盘尺寸各跑一遍，`game-test` job 全绿：

```
[00:20:23] ========= 100 GAME TESTS COMPLETE IN 1.230 min =========
[00:20:23] All 100 required tests passed :)
[00:23:05] ========= 100 GAME TESTS COMPLETE IN 2.283 min =========
[00:23:05] All 100 required tests passed :)
PASS 行数：70
```

`[g333]` 段原始日志（服务端线程）：

```
[g333] summon: Summoned new 粟桂玲
[g333] entity: #11001 human 城7 CITIZEN @7348757.5,-58.5,-6715983.5 uuid=e922063c-…
[g333] data get duty: 粟桂玲 has the following entity data: "CITIZEN"
[g333] citizen display name: 粟桂玲 (shouldShowName=false)
[g333] summon: Summoned new 华梦晨
[g333] leader display name: 华梦晨 (shouldShowName=true)
[g333] king display name: 粟桂玲 (shouldShowName=true, isCustomNameVisible=false)
[g333] data get duty: 粟桂玲 has the following entity data: "KING"
[g333] data get residentName: 粟桂玲 has the following entity data: "粟桂玲"
[g333] data get residentName (after change): 秦杰 has the following entity data: "秦杰"
```

用例还断言 `getCustomName() == null` —— 三个种族都不许走 `setCustomName`，且 duty/residentName 两条
`/data get` 读数里都不含 `entity.worldbox.` 字样。

### G362 / G363 云端两张图

run：<https://github.com/YuMo-233/worldbox/actions/runs/48194547077>（workflow `visual.yml`，
`scene=worldbox/residents-names`，`gate_script=ci/visual/scenario/worldbox/residents-names-gate.sh`，HEAD `9179592`）

```
names-citizen.png: 连通域 8 个，人形剪影 3 个
names-king.png: 连通域 37 个，人形剪影 3 个

== G330 CITIZEN：头顶条带近白像素必须 = 0 ==
  human    cx=384.1 块=1 头顶 y=213 条带 y=183..210 x=344..424 近白=0 跨度=0px
  zombie   cx=469.7 块=1 头顶 y=213 条带 y=183..210 x=430..510 近白=0 跨度=0px
  skeleton cx=553.2 块=2 头顶 y=213 条带 y=183..210 x=513..593 近白=0 跨度=0px

== G331 KING：头顶条带近白像素 > 0，且水平跨度 ≤ 60 px（裸键 ≈190 px） ==
  human    cx=384.1 块=1 头顶 y=213 条带 y=183..210 x=344..424 近白=65 跨度=27px 期望名=粟桂玲
  zombie   cx=469.8 块=1 头顶 y=213 条带 y=183..210 x=430..510 近白=27 跨度=18px 期望名=秦杰
  skeleton cx=553.1 块=2 头顶 y=213 条带 y=183..210 x=513..593 近白=47 跨度=28px 期望名=华梦晨

结论：G330 与 G331 都成立
residents_names_gate 退出码=0
```

服务端同步读到 duty 在这两帧之间翻转（同一批实体，先 CITIZEN 后 KING）：

```
CITIZEN-LIST … [worldbox] resident entity: #11001 human 城7 CITIZEN @798.5,120.0,800.5
              … #11002 zombie 城7 CITIZEN @800.5,120.0,800.5
              … #11003 skeleton 城7 CITIZEN @802.5,120.0,800.5
KING-LIST    … #11001 human 城7 KING @798.5,120.0,800.5
              … #11002 zombie 城7 KING @800.5,120.0,800.5
              … #11003 skeleton 城7 KING @802.5,120.0,800.5
```

「再也抓不到 `entity.worldbox.`」的证据是上面 G361 的 `/data get` 读数（不含该串）+ G362 的像素读数
（citizen 三条带近白 0，若还画着裸键，30 个字符约 190 px 的白字至少几百个近白像素，不可能为 0）；
云端日志全文也没再出现 `entity.worldbox.` 行。

图（只存盘，未回看）：

- `docs/debug_shots/resident-nameplate/names-citizen.png`（100140 B，md5 `1f21c6bf2c01355891e5761955f5c78a`）
- `docs/debug_shots/resident-nameplate/names-king.png`（100554 B，md5 `adeaf66e2c0cbb46a551d9645bf545e6`）

### G364 改动范围

```
$ git diff --stat origin/master...HEAD        # 捕获于提交 9179592（本报告此后的编辑会让自己那一行变长）
 .../scenario/worldbox/residents-names-gate.sh      |  18 ++
 ci/visual/scenario/worldbox/residents-names.sh     | 177 ++++++++++++
 .../scenario/worldbox/residents_names_gate.py      | 309 +++++++++++++++++++++
 docs/reports/resident-nameplate.md                 |  51 ++++
 .../client/render/ResidentMobRenderer.java         |  16 ++
 .../yumo233/worldbox/entity/AbstractResident.java  |  43 +++
 .../gametest/ResidentNameplateGameTest.java        | 261 +++++++++++++++++
 .../com/yumo233/worldbox/sim/ResidentDuty.java     |   5 +
 .../yumo233/worldbox/sim/ResidentNameplate.java    |  25 ++
 src/main/resources/assets/worldbox/lang/en_us.json |   3 +
 src/main/resources/assets/worldbox/lang/zh_cn.json |   3 +
 .../worldbox/sim/ResidentNameplateTest.java        |  62 +++++
 12 files changed, 973 insertions(+)
```

红线核对：

- `sim/ResidentNames.java`：`git diff --stat origin/master...HEAD -- …/sim/ResidentNames.java` **无输出**（零改动）。
- `client/render/ResidentHumanoidModel.java`、`assets/worldbox/textures/`：**无输出**（模型与贴图零改动）。
- `client/render/ResidentMobRenderer.java`：+16 行，全部是 `shouldShowName` 覆写 + 注释（工单任务 C④ 指定的生效点），
  构造器、`getTextureLocation`、`profile` 字段一行未动 —— 模型/贴图/外观没变，改的是「挂不挂名牌」。
