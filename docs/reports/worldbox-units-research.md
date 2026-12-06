# WorldBox 原版「居民 / 军队个体」实现调研（2026-12-06）

> **取证说明（先看这段）**
> 证据全部来自反编译源码仓库 `KhromeHearts/MainModdingWorkspacee`，目录前缀 `Worldbox_code/Assembly-CSharp/`，快照 commit `f662fbc3cd94aa6f7de9f5df1b4223d6d60eb618`（2026-10-11）。下文行号都按这个快照。
> 只把代码当证据；官方 Wiki/论坛的说法没有拿来当结论。代码里查不到的，直接写「查不到」，不补脑。
> 本文只回答「原版怎么做的」，不评价我们现有实现；对我们文档的修正点集中在 §7，落地建议在 §8。

---

## 0. 一句话结论

原版 WorldBox 的居民/士兵**不是聚合数字，而是真正的个体对象**：每个单位都是一个 `Actor`，有独立 id、坐标、属性、AI、背包、寿命和死亡流程；城市人口就是「当前活着的、`city == 本城` 的 Actor 列表」的长度，出生就新建 Actor，死亡先标记、播完死亡动画再从容器里移除。

军队、战争、城市只是把这些 Actor 编组的 meta 对象；战斗按每个 Actor 各自的攻击动作、伤害区间、目标逐个结算，不是「军队 × 军队」一次性掷骰。国王/领袖/战士也不是特殊类，而是同一个 `Actor` 换个 `UnitProfession`；模组做的「英雄」是克隆一个 `ActorAsset`、改 `base_stats`、加 trait，仍然是普通 Actor。

渲染上每个可见 Actor 画一张 sprite；镜头外的 zone 不画；拉远进入低分辨率模式后，普通单位层整体不画，只保留国王/领袖/队长/船这类地图图标。模拟侧没有按距离降频：所有 Actor 都进更新管线，靠 256 个一批的批处理、部分 Job 随机跳帧、渲染裁剪来扛。

---

## 1. 个体还是聚合

### 结论

**是个体。** 一个村民/士兵就是一个 `Actor` 实例，id 由全局 `map_stats` 发号，坐标、状态、AI、生命周期都在对象上。城市人口不是独立计数器，而是每次 dirty 时从「所有活着的 Actor」里重建出来的 `City.units` 列表长度。

### 证据

**1）每个 Actor 都有独立 id 和创建时间。**

`SystemManager.newObject()`（`SystemManager.cs:106-109`）：

```csharp
protected TObject newObject()
{
    long tId = World.world.map_stats.getNextId(this.type_id);
    return this.newObjectFromID(tId);
}
```

`SystemManager.newObjectFromID(long pID)`（`SystemManager.cs:114-126`）：

```csharp
TData tdata = Activator.CreateInstance<TData>();
tdata.id = pID;
tdata.created_time = World.world.getCurWorldTime();
...
TObject tNewObject = this.getNextObject();
tNewObject.setData(tData);
...
this.addObject(tNewObject);
```

`ActorData : BaseObjectData` 带 `id`、`name`、`created_time`、`died_time`、`asset_id`、`cityID` 等字段（`ActorData.cs:9` 起）。`BaseObjectData` 的 `id` 就是发号器给的唯一 id。

**2）出生 = 新建一个 Actor，不是给城市人口 +1。**

`BabyMaker.makeBaby(...)`（`BabyMaker.cs:172` 起）：

```csharp
ActorData tNewBabyData = new ActorData();
tNewBabyData.created_time = World.world.getCurWorldTime();
tNewBabyData.id = World.world.map_stats.getNextId("unit");
tNewBabyData.asset_id = tActorAsset.id;
...
Actor tNewActorBaby = World.world.units.createBabyActorFromData(tNewBabyData, tTargetTile, tCity);
```

`ActorManager.createBabyActorFromData(ActorData pData, WorldTile pTile, City pCity)`（`ActorManager.cs:711-718`）：

```csharp
ActorAsset tStats = AssetManager.actor_library.get(pData.asset_id);
Actor tActor = base.loadObject(pData);
tActor.setData(pData);
tActor.created_time_unscaled = (double)Time.time;
this.finalizeActor(tStats.id, tActor, pTile, 0f);
```

也就是说：先造 `ActorData`（带 id），再 `loadObject` 造 `Actor`，最后 `finalizeActor` 注册进 `ActorManager`。孩子出生就是一个新的独立个体。

**3）人口就是 Actor 数量，而且是重建出来的。**

`MetaObject<TData>`（`MetaObject.cs:20`）：

```csharp
public List<Actor> units { get; } = new List<Actor>();
```

`MetaObject.countUnits()`（`MetaObject.cs:211`）：

```csharp
public virtual int countUnits()
{
    return this.units.Count;
}
```

`City.getPopulationPeople()`（`City.cs:2350-2353`）：

```csharp
public override int getPopulationPeople()
{
    return this.countUnits();
}
```

`City.updateCityStatus()` 里再把当前人口抄进状态缓存（`City.cs:818`）：

```csharp
this.status.population = this.getPopulationPeople();
```

关键在 `CityManager.updateDirtyUnits()`（`CityManager.cs:96-108`）：

```csharp
protected override void updateDirtyUnits()
{
    List<Actor> tActorList = World.world.units.units_only_alive;
    for (int i = 0; i < tActorList.Count; i++)
    {
        Actor tUnit = tActorList[i];
        City tCity = tUnit.city;
        if (tCity != null && tCity.isDirtyUnits())
        {
            tCity.listUnit(tUnit);
        }
    }
}
```

配合 `MetaSystemManager.beginChecksUnits()`（`MetaSystemManager.cs:55-60`）：

```csharp
public void beginChecksUnits()
{
    if (this._dirty_units)
    {
        this.clearAllUnitLists();
        this.updateDirtyUnits();
        this.finishDirtyUnits();
    }
}
```

`clearAllUnitLists()` 会调用每个 meta 的 `clearListUnits()`（`MetaSystemManager.cs:166` 起），`MetaObject.clearListUnits()` 里 `this.units.Clear()`（`MetaObject.cs:43-46`）。`City.listUnit(Actor pActor)`（`City.cs:225-233`）只是把 actor 加进 `base.units`；船则进 `_boats`：

```csharp
public override void listUnit(Actor pActor)
{
    if (pActor.asset.is_boat)
    {
        this._boats.Add(pActor);
        return;
    }
    base.units.Add(pActor);
}
```

所以运行期的人口权威集合是 `City.units`，`City.status.population` 只是派生缓存；**人口不是另一个独立变量，不能绕过 Actor 集合单独改**。

**4）入城/离城就是改 `Actor.city`，然后标脏重建。**

`Actor.setCity(City pCity)`（`Actor.cs:7603-7620`）：

```csharp
internal void setCity(City pCity)
{
    if (this.city == pCity)
    {
        return;
    }
    if (this.city != null)
    {
        this.city.eventUnitRemoved(this.a);
    }
    World.world.cities.setDirtyUnits(this.city);
    this.city = pCity;
    if (this.city != null)
    {
        this.city.eventUnitAdded(this.a);
        this.setKingdom(this.city.kingdom);
    }
    World.world.cities.unitAdded(this.city);
    this.setStatsDirty();
}
```

`World.world.cities.setDirtyUnits(...)` 把城市标脏，下一轮 `beginChecksUnits()` 从 `units_only_alive` 重建。**人口增长/减少改的是「Actor 的 `city` 归属 + 存活状态」，不是某个 `population += 1`。**

**5）生命周期有明确的「活/死」字段和死亡时间。**

`Actor.setAlive(bool pValue)`（`Actor.cs:2349` 起）：

```csharp
public override void setAlive(bool pValue)
{
    this._alive = pValue;
    if (!pValue && this.data.died_time == 0.0)
    {
        this.data.died_time = World.world.getCurWorldTime();
    }
    if (!pValue)
    {
        World.world.units.somethingChanged();
    }
}
```

`Actor.die(...)` 里 `setAlive(false)`（`Actor.cs:6944`），并把 `pDestroy` 交给 `World.world.units.scheduleDestroyOnPlay(this)`（`Actor.cs:6985`）。`ActorManager.destroyObject(Actor pActor)`（`ActorManager.cs:380` 起）再真正移除：

```csharp
base.destroyObject(pActor);
...
pActor.asset.units.Remove(pActor);
this.removeObject(pActor);
this._job_manager.removeObject(pActor, pActor.batch);
...
if (pActor.avatar != null)
{
    Object.Destroy(pActor.avatar);
}
```

**结论补充：** 城市人口不含船（船进 `_boats`），`getPopulationTotal()` 才是 `countUnits() + countBoats()`（`City.cs:2373`）。平时说的「人口」是 `getPopulationPeople()`，只数陆上单位。

---

## 2. 战斗结算

### 结论

**按个体逐个结算，不是军队 × 军队一次性。** 每次近战是一条 `AttackData`，由攻击者对一个具体目标调用 `MapBox.newAttack`；`applyAttack` 用攻击者自己的 `damage_range`、`damage`、暴击倍率算伤害，再打到目标身上。军队/战争只是把 Actor 编组和记伤亡的 meta 容器，不替代个体结算。

### 证据

**1）近战入口是单个攻击者对单个目标。**

`CombatActionLibrary.attackMeleeAction(AttackData pData)`（`CombatActionLibrary.cs:368` 起）：

```csharp
if (!pData.target.isAlive())
{
    return;
}
...
MapBox.newAttack(pData);
```

`MapBox.newAttack(AttackData pData)`（`MapBox.cs:460` 起）先检查主目标（`MapBox.cs:470`），再遍历附近敌人（`MapBox.cs:505`）：

```csharp
AttackDataResult tAttackResult = MapBox.checkAttackFor(pData, pData.target);
...
foreach (BaseSimObject tObject in EnemiesFinder.findEnemiesFrom(pData.hit_tile, pData.kingdom, 0).list)
{
    if (tObject == pData.target)
    {
        continue;
    }
    tAttackResult = MapBox.checkAttackFor(pData, tObject);
    ...
}
```

**2）伤害用攻击者自己的数值区间算，每个目标分别算。**

`MapBox.applyAttack(...)`（`MapBox.cs:571` 起）里（`MapBox.cs:606-620`）：

```csharp
int tDamage = (int)Randy.randomFloat(pData.damage_range * (float)pData.damage, (float)pData.damage);
...
if (Randy.randomChance(pData.critical_chance))
{
    tDamage *= pData.critical_damage_multiplier;
}
...
pTargetToCheck.getHit(pDamage, pFlash, attack_type, initiator, pData.skip_shake, metallic_weapon, true);
```

这里没有「军队总攻/总防」的聚合公式；每次 `getHit` 都是一个具体目标扣血。

**3）死亡是移除个体，不是从军队数字里减一。**

`Actor.checkDeath()`（`Actor.cs:6863` 起）在血量为空且仍活着时走：

```csharp
if (this._last_attack_type == AttackType.Weapon &&
    (base.isKingdomCiv() || (!tAttackerUnit.isRekt() && tAttackerUnit.isKingdomCiv())))
{
    BattleKeeperManager.addUnitKilled(this);
}
...
die(false, _last_attack_type, true, true);
```

`BattleKeeperManager.addUnitKilled(Actor pActor)`（`BattleKeeperManager.cs:79` 起）只是把死亡点塞进半径 40 格的 `BattleContainer`（`SquaredDistTile < 1600f`）做刀光/烟尘，**不是军队级结算**；非智慧生物且附近没有现成容器时直接 return：

```csharp
if (tCont == null)
{
    tCont = this.newBattleContainer(pActor.current_position);
}
tCont.increaseDeaths(pActor);
tCont.timer = 1.2f;
```

真正的移除是 `die` → `scheduleDestroyOnPlay` → 下一帧 `SimSystemManager.checkObjectsToDestroy()` 调 `ActorManager.destroyObject`。死亡不是「人口数字 -1」，而是「Actor 标记死亡 → 退出城市/王国 → 播死亡动画 → 从容器里删除」。

**4）死亡动画放完才真正删。**

`Actor.u4_deadCheck(float pElapsed)`（`Actor.cs:9754` 起）：

```csharp
if (!base.isAlive())
{
    this.updateDeadAnimation(pElapsed);
    this.skipUpdates();
    return;
}
```

`Actor.updateDeadAnimation(float pElapsed)`（`Actor.cs:4618` 起）在最低画质下直接删（`Actor.cs:4620` 附近）：

```csharp
if (World.world.quality_changer.isFullLowRes())
{
    this.die(true, AttackType.None, false, true);
    return;
}
```

否则播 `updateDeadBlackAnimation`；`updateDeadBlackAnimation`（`Actor.cs:2133` 起）在 `_death_timer_alpha_stage_2 <= 0f` 时：

```csharp
this.die(true, AttackType.None, false, true);
```

`die(true, ...)` 把 `pDestroy` 传下去，`Actor.cs:6985` 的 `scheduleDestroyOnPlay` 就是移除路径。

**5）`War` 和 `Army` 是 meta 容器，不是结算单位。**

`War : MetaObject<WarData>`（`War.cs:9`）记 `dead_attackers` / `dead_defenders`（`War.cs:175-176` 附近自增）；`Army : MetaObject<ArmyData>`（`Army.cs:6`）。`BehCheckCityActorArmyGroup` 里的 `city.army.isGroupInCityAndHaveLeader()` 会把 actor `setArmy(tArmy)`（`BehCheckCityActorArmyGroup.cs`），但个体仍然各自找目标、各自 `newAttack`。军队只负责「编组、队长、旗帜、目标」，不负责「一次性算战果」。

**结论补充：** 战争层面的死亡统计是有的（`War.getDeadAttackers()`，`War.cs:796` 附近），但那是账本，不是伤害结算路径。`BattleKeeperManager` 的 `BattleContainer` 是视觉聚合器，不是战斗单位。

---

## 3. 英雄 / 国王 / 模组英雄

### 结论

**国王、城邦领袖、战士都是同一种 `Actor`，只是 `UnitProfession` 不同。** 原版没有独立的 `Hero` 类或 `UnitProfession.Hero`；模组做「英雄单位」靠的是克隆 `ActorAsset`、改 `base_stats`、加 trait，得到的仍然是普通 Actor。这反证了个体是一等公民：特殊身份是「同一个个体上的职业/资产/属性」，不是另一种对象。

### 证据

**1）职业枚举只有这几种。**

`UnitProfession.cs`：

```csharp
public enum UnitProfession
{
    Nothing,
    [Obsolete("Baby not a city job anymore", true)]
    Baby,
    Unit,
    King,
    Leader,
    Warrior
}
```

没有 `Hero`。

**2）国王 = 某个 Actor 的 profession 改成 King。**

`Kingdom.setKing(Actor pActor, bool pFromLoad = false)`（`Kingdom.cs:655` 起）：

```csharp
this.king = pActor;
this.king.setProfession(UnitProfession.King, true);
if (!pFromLoad)
{
    this.data.total_kings++;
    this.addRuler(pActor);
    this.king.changeHappiness("become_king", 0);
}
```

`Kingdom.removeKing()`（`Kingdom.cs:703` 起）：

```csharp
this.king.setProfession(UnitProfession.Unit, true);
this.king = null;
this.data.timer_new_king = Randy.randomFloat(5f, 20f);
```

`Actor.isKing()`（`Actor.cs:2442` 起）：

```csharp
return base.hasKingdom() && this.kingdom.king == this;
```

**3）城邦领袖 = 同一个 Actor 的 profession 改成 Leader。**

`City.setLeader(Actor pActor, bool pNew)`（`City.cs:2509` 起）：

```csharp
this.leader = pActor;
this.leader.setProfession(UnitProfession.Leader, true);
```

**4）战士 = 同一个 Actor 的 profession 改成 Warrior。**

`City` 里招战士（`City.cs:1829` 附近）：

```csharp
pActor.setProfession(UnitProfession.Warrior, true);
```

`City.updateCityStatus()` 里 `this.status.warriors_current = this.countProfession(UnitProfession.Warrior);`（`City.cs:877` 附近），战士数也是从职业列表数出来的。

**5）模组「英雄」= 克隆 ActorAsset + 改数值 + 加 trait。**

`Mods/ShinobiBox/Code/ShinobiActors.cs` 里（`ShinobiActors.cs:73` 起）：

```csharp
ActorAsset hashirama = AssetManager.actor_library.clone(HashiramaActorId, "$mob$");
...
hashirama.texture_asset = new ActorTextureSubAsset("actors/hashirama/", hashirama.has_advanced_textures);
...
hashirama.can_level_up = true;
hashirama.base_stats["lifespan"] = 125f;
hashirama.base_stats["health"] = 1200f;
hashirama.base_stats["damage"] = 10f;
hashirama.base_stats["speed"] = 25f;
...
hashirama.addTrait("immortal");
hashirama.addTrait("fire_proof");
hashirama.addTrait("senju_clan");
...
```

`EnsureRequiredTraits(Actor actor)`（`ShinobiActors.cs:49-56`）：

```csharp
if (!actor.hasTrait(traitId))
{
    actor.addTrait(traitId);
}
```

这说明模组英雄不是新类型，而是「新 `ActorAsset` + 一套 trait + 高数值」的普通 Actor。资产层允许 `clone`（`ActorAssetLibrary.clone(...)`），所以每个英雄单位仍然走 `ActorManager.createNewUnit` / `createBabyActorFromData` 的同一个个体创建流程。

**6）`can_level_up` 也是 ActorAsset 字段，不是 Hero 专属。**

`ActorAsset.cs:1196`：

```csharp
public bool can_level_up = true;
```

`Actor.addExperience(int pValue)`（`Actor.cs:879` 起）里直接读这个字段（`Actor.cs:885`）：

```csharp
if (!this.asset.can_level_up)
{
    return;
}
```

国王/英雄能升级，是资产字段和属性系统的事，不是另一种实体。

**结论补充：** 原版代码里没有 `Hero` 单位类；全仓搜 `hero` 只命中本地化文本、选项、Mod 文档等，不是 `Actor` 类型。我们文档里如果用「英雄」这个词，最好明确它是「关键个体」的称呼，不是原版类型。

---

## 4. 渲染与 LOD

### 结论

**每个可见 Actor 画一张 sprite；不是整城一张图。** 画之前先按「actor 所在 TileZone 是否在相机视口内」裁一遍；再往上还有一层全局低分辨率模式：拉远后普通单位层整体不画，只留国王/领袖/队长/船的地图图标。

单位名字不是世界空间常驻名牌；原版的名牌系统是给城市/王国/军队这些 meta 用的。血条默认不画，只在选中单位或按住 Alt 时画。

### 证据

**1）每个可见 Actor 一个 sprite。**

`QuantumSpriteLibrary.drawUnits(QuantumSpriteAsset pAsset)`（`QuantumSpriteLibrary.cs:2161` 起）取 `World.world.units.render_data` 和 `visible_units_count`，先过滤出 `has_normal_render` 的，再逐个设 sprite：

```csharp
int tLen = QuantumSpriteLibrary.visible_units_count;
...
for (int i = 0; i < tLen; i++)
{
    ...
    sprite_renderer.sprite = ...;
    transform.position = ...;
    transform.localScale = ...;
    transform.eulerAngles = ...;
    sprite_renderer.color = ...;
}
```

`sprite_renderer` 是池化的 `QuantumSprite`，但「一个 actor 对应一个 sprite renderer 实例」这件事没变；不是把整城单位烘成一张图。

**2）先按相机可见 zone 裁。**

`ZoneCamera.calculateBounds(...)` 用相机视口四角 `ViewportToWorldPoint` 算可见范围，`fillVisibleZones(...)` 给范围内 `tileZone.visible = true`，主视区再置 `visible_main_centered = true`；`clear()` 置 false（`ZoneCamera.cs:119-156`、`219-232`）。`TileZone` 上就是两个 bool：

```csharp
public bool visible;                 // TileZone.cs:1006
public bool visible_main_centered;   // TileZone.cs:1009
```

`ActorManager.fillVisibleObjects()`（`ActorManager.cs:252` 起）的入选条件（`ActorManager.cs:283`）：

```csharp
if (tZone.visible && tRenderNormalUnits && tActor.is_visible)
{
    tVisible[tCountVisible++] = tActor;
    ...
}
```

`tRenderNormalUnits` 来自 `MapBox.isRenderGameplay()`（`ActorManager.cs:257`）。**镜头外的单位连渲染列表都进不去**，更不用说画。

**3）拉远后普通单位层整体不画，只剩地图图标。**

`MapBox`（`MapBox.cs:2513-2523`）：

```csharp
public static bool isRenderMiniMap()
{
    return MapBox.instance.quality_changer.isLowRes();
}

public static bool isRenderGameplay()
{
    return !MapBox.instance.quality_changer.isLowRes();
}
```

`BatchActors.updateVisibility()`（`BatchActors.cs:60-98`）在低分辨率时把 `is_visible` 改成「资产允许在小地图显示」：

```csharp
bool tRenderActors = MapBox.isRenderGameplay();
...
else if (tRenderActors)
{
    tActor.is_visible = tActor.current_tile.zone.visible;
}
else if (tActor.asset.visible_on_minimap)
{
    tActor.is_visible = true;
}
else
{
    tActor.is_visible = false;
}
```

但注意：`fillVisibleObjects` 仍然要求 `tRenderNormalUnits` 为真才把 actor 放进 `visible_units`；所以低分辨率下普通单位 sprite 列表是空的。国王/领袖/队长另有独立的地图图标绘制：

- `QuantumSpriteLibrary` 的 `kings` 资产 `render_map = true`，`draw_call = drawKings`（`QuantumSpriteLibrary.cs:489-499` 附近）；
- `drawKings(QuantumSpriteAsset pAsset)`（`QuantumSpriteLibrary.cs:3351` 起）在 `map_kings_leaders` 选项开启时遍历 `World.world.kingdoms`，只画有 `king` 且 `current_zone.visible` 的国王，用 `minimap_king_*` 图标；每帧最多新增 3 个（`tShownNew > 2` 就 break，已在 active index 里的不算新增）；
- `drawLeaders`（`QuantumSpriteLibrary.cs:3398` 起）同理画城邦领袖，也有每帧上限；
- 军队队长、船也有各自的地图图标（`drawCaptain` / `boats_*` 相关资产）。

**4）名字：世界空间的常驻名牌是给 meta 的，不是每个单位。**

`NameplateManager : MonoBehaviour`（`NameplateManager.cs:7` 起）按 `MetaType` 取 `nameplates_library.map_modes_nameplates[tMetaType]`（`NameplateManager.cs:39-45`），模式来自 `getCurrentMode()`（`NameplateManager.cs:240` 起，城市/王国/军队等）。`NameplateText` 里显示城市人口用的是 `pMetaObject.getPopulationPeople()` / `units.Count`，不是每个居民的头牌。单位名字在选中面板/提示里看，原版没有给每个 Actor 挂一个常驻世界名牌。

**5）血条：默认不画，选中或按 Alt 才画。**

`drawHealthbars`（`QuantumSpriteLibrary.cs:2102` 起）：

```csharp
bool tShowForSelectedUnits = SelectedUnit.isSet();
bool tShowForAllUnits = HotkeyLibrary.isHoldingAlt();
if (!tShowForAllUnits && !tShowForSelectedUnits)
{
    return;
}
```

只有 `visible_units_alive` 里 `getHealthRatio() < 1f` 的单位才画一条像素血条。平时战斗不会满屏血条，只有选中/按住 Alt 才看得到。

**6）状态图标、吃饭、社交、 favourite 星标是另外的可见列表。**

`fillVisibleObjects` 还维护 `visible_units_with_status`、`visible_units_just_ate`、`visible_units_socialize`、`visible_units_with_favorite`、`visible_units_with_banner`（`ActorManager.cs:274-332`）。这些是「头顶小图标/旗帜/星标」，不是血条，也不是名字牌。

**结论补充：** 现有报告里「单位永远画，再远也画成几个像素的点」需要改。准确说法是：**近景/正常画质下，每个可见 zone 里的单位逐个体画 sprite；拉远切到低分辨率后，普通单位层不画，只保留国王/领袖/队长/船的地图图标。** 这跟建筑 `isLowRes()` 整体不画是同一套画质开关，不是单位永远画。

---

## 5. 性能手法

### 结论

原版没有「远离相机就不模拟」的 AI 降频；所有 Actor 都在同一条更新管线里。它靠的是：

1. 256 个 Actor 一批的批处理；
2. 部分更新步骤走 Unity Job 的 Parallel，部分走 Post；
3. 少数低频 Job 随机跳帧（目标搜索、自然死亡、强化效果）；
4. 渲染侧按相机 zone 裁，拉远后普通单位层整体不画；
5. 每个 Actor 自带行为计时器/决策冷却，AI 不是每帧都做重决策。

查不到明确的「单位数硬上限」或「目标帧率」常量；至少反编译代码里没有 `max_units` 之类的全局 cap。

### 证据

**1）Actor 更新是统一的 Job 管线。**

`ActorManager.update(float pElapsed)`（`ActorManager.cs:338` 起）：

```csharp
public override void update(float pElapsed)
{
    base.update(pElapsed);
    this._job_manager.updateBase(pElapsed);
}
```

`BatchActors.createJobs()`（`BatchActors.cs:10-40`）把单位更新拆成很多 Job，例如：

```csharp
base.createJob(out this.c_main, new JobUpdater(this.updateParallelChecks), JobType.Parallel, "update_timers", 0);
base.addJob(this.c_main, new JobUpdater(this.updateVisibility), JobType.Parallel, "update_visibility", 0);
base.createJob(out this.c_stats_dirty, new JobUpdater(this.updateStats), JobType.Parallel, "update_stats", 0);
...
base.addJob(this.c_main, new JobUpdater(this.b3_findEnemyTarget), JobType.Post, "b3_findEnemyTarget", 5);
...
base.createJob(out this.c_make_decision, new JobUpdater(this.b6_0_updateDecision), JobType.Post, "b6_0_update_decision", 0);
base.addJob(this.c_main, new JobUpdater(this.b6_updateAI), JobType.Post, "b6_update_ai", 0);
```

`update_timers`、`update_visibility`、`update_stats` 是 Parallel；AI、决策、寻路推进、死亡检查等是 Post。AI 本身没有「远离相机就跳过」的分支。

**2）每 256 个 Actor 一个 Batch。**

`JobConst.cs`：

```csharp
public static class JobConst
{
    public static int MAX_ELEMENTS = 256;
}
```

`JobManagerBase.addNewObject(T pObject)`（`JobManagerBase.cs:186-196`）：

```csharp
TBatch tBatch = this.getBatch();
tBatch.add(pObject);
tBatch.main.checkAddRemove();
if (tBatch.main.Count >= JobConst.MAX_ELEMENTS)
{
    tBatch.free_slots = false;
    this._batches_free.Pop();
}
```

`getBatch()`（`JobManagerBase.cs:199-211`）没有空闲 batch 就新建。几千个 Actor 就是几十个 batch，不是一个巨型数组。

**3）随机跳帧只给少数低频 Job。**

`Batch.runUpdater(Job<T> pObj)`（`Batch.cs:72-79`）：

```csharp
pObj.job_updater();
if (pObj.random_tick_skips > 0)
{
    pObj.current_skips = Randy.randomInt(0, pObj.random_tick_skips);
}
```

`createJobs` 里带非零跳帧参数的有：

- `b3_findEnemyTarget`：5（平均跳过 2.5 帧）
- `b55_updateNaturalDeaths`：20（平均跳过 10 帧）
- `u7_checkAugmentationEffects`：20（平均跳过 10 帧）

`b6_0_updateDecision`、`b6_updateAI`、`b5_checkPathMovement` 的跳帧参数都是 0，**AI 决策和移动推进每帧都跑**（是否做重活由行为计时器/`_beh_skip` 等门禁决定）。

**4）AI 有行为门禁，但不是「按距离」降频。**

`Actor.b6_0_updateDecision(float pElapsed)`（`Actor.cs:10076` 起）和 `Actor.b6_updateAI(float pElapsed)`（`Actor.cs:10108` 起）都只检查：

- `_update_done`
- `_beh_skip`
- `is_unconscious`
- `_has_status_possessed`
- `!asset.has_ai_system`

没有 `current_tile.zone.visible` 或距离判断。`ActorAsset.has_ai_system`（`ActorAsset.cs:1034`）是资产级开关，不是按镜头距离动态开关。

**5）渲染是另一条独立的裁剪路径。**

见 §4：`fillVisibleObjects` 只收相机可见 zone 的单位；低分辨率下普通单位层整体不画。所以「几千个单位」的运行时开销里，模拟侧是全量的，渲染侧才是按镜头裁剪的。

**6）查不到的：**

- 没有找到全局「最多多少单位」的常量或 world law；
- 没有找到按距离降低 AI tick 的代码；
- 没有找到「只在活跃区更新」的模拟分区；
- 没有找到明确的帧率目标值（画面/质量设置里有缩放和低分辨率开关，但没有 `target_fps` 这类常量）。

---

## 6. 寻路

### 结论

**默认是网格 A\*，不是纯直线趋近；但有直线快路径。** 单位移动时会先尝试「从当前位置到目标拉一条射线」，如果整条线可走就直接设目标；否则走 A\*。跨岛/跨区域再用区域级全局路径找下一个目标区域。路径存在每个 Actor 自己的 `current_path` 里，移动时逐格推进；没有找到全服共享的路径缓存。

### 证据

**1）`ActorMove.goTo(...)` 是统一入口。**

`ActorMove.goTo(Actor pActor, WorldTile pTileTarget, bool pPathOnLiquid = false, bool pWalkOnBlocks = false, bool pPathOnLava = false, int pLimitPathfindingRegions = 0)`（`ActorMove.cs:11` 起）：

```csharp
pActor.clearOldPath();
...
if (!DebugConfig.isOn(DebugOption.SystemUnitPathfinding))
{
    pActor.current_path.Add(pTileTarget);
    return ExecuteEvent.True;
}
...
if (pActor.isFlying())
{
    pActor.current_path.Add(pTileTarget);
    return ExecuteEvent.True;
}
```

调试开关关掉或飞行单位才直接走直线；正式游戏默认 `DebugConfig.setOption(DebugOption.SystemUnitPathfinding, true, true)`（`DebugConfig.cs:41`），所以走寻路分支。

**2）先射线快路径，再 A\*。**

`PathfinderTools.tryToGetSimplePath(...)`（`PathfinderTools.cs:72` 起）：

```csharp
public static bool tryToGetSimplePath(WorldTile pFrom, WorldTile pTargetTile, List<WorldTile> pPathToFill, ActorAsset pAsset, AStarParam pParam, int pTileLimit = 0)
{
    PathfinderTools.raycast(pFrom, pTargetTile, 0.99f);
    ...
    while (i < tLenTiles)
    {
        WorldTile tTile = tResults[i];
        if (!pParam.block && tTile.Type.block) return false;
        if (!pParam.lava && tTile.Type.lava) return false;
        if (!pParam.fire && tTile.isOnFire()) return false;
        if (!pParam.ocean && tTile.Type.ocean) return false;
        if (!pParam.ground && tTile.Type.ground) return false;
        ...
    }
    ...
    pPathToFill.Add(pTargetTile);
```

`raycast` 用 0.99 的容差，能直线走到就直接把终点塞进路径；否则回退到 A\*。

**3）A\* 的参数。**

`MapBox.calcPath(WorldTile pFrom, WorldTile pTileTarget, List<WorldTile> pSavePath)`（`MapBox.cs:183` 起）：

```csharp
pSavePath.Clear();
StaticGrid tGrid = this._search_grid_ground;
HeuristicMode tHeuristicMode = HeuristicMode.MANHATTAN;
float tWeight = 2f;
...
tGrid.Reset();
...
GridPos tStartPos = new GridPos(pFrom.pos.x, pFrom.pos.y);
GridPos tEndPos = new GridPos(pTargetTile.pos.x, pTargetTile.pos.y);
this.pathfinding_param.setGrid(tGrid, tStartPos, tEndPos);
...
AStarFinder.FindPath(this.pathfinding_param, pSavePath);
```

海洋用 `DiagonalMovement.OnlyWhenNoObstacles`，道路用 `DiagonalMovement.Never` + `HeuristicMode.EUCLIDEAN`；普通地面 `DiagonalMovement.Always`、`MANHATTAN`、权重 2。

**4）跨岛用区域级全局路径。**

`ActorMove.goTo` 里（`ActorMove.cs:112-160` 附近）：

```csharp
if (tUseRegionSearchLock)
{
    PathFinderResult tResult = World.world.region_path_finder.getGlobalPath(tCurrentTile, pTileTarget, tIsBoat);
    ...
    if (World.world.region_path_finder.last_globalPath != null)
    {
        pActor.current_path_global = World.world.region_path_finder.last_globalPath;
        ActorMove.lockRegionsForAStarSearch(pActor, pLimitPathfindingRegions);
    }
}
...
WorldTile tAstarTarget = pTileTarget;
if (tUseRegionSearchLock && pActor.current_path_global != null && pActor.current_path_global.Count > 4)
{
    int tIndex = 4;
    tAstarTarget = pActor.current_path_global[tIndex].getRandomTile();
}
World.world.calcPath(tCurrentTile, tAstarTarget, pActor.current_path);
```

`current_path_global` 是 `List<MapRegion>`，只存到「第 4 个区域」，然后在该区域随机取 tile 作为 A\* 目标，避免一次算穿整个地图。

**5）路径是每个 Actor 自己的缓存。**

`Actor.cs`：

```csharp
public int current_path_index;                                  // 10386
public readonly List<WorldTile> current_path = new List<WorldTile>();  // 10389
public List<MapRegion> current_path_global;                     // 10392
```

`Actor.moveTo(WorldTile pTileTarget)`（`Actor.cs:8621` 起）算 `next_step_position`，`Actor.b5_checkPathMovement(float pElapsed)`（`Actor.cs:10058` 起）每帧推进，`Actor.clearOldPath()`（`Actor.cs:8448` 起）清空。`ActorMove.goTo` 一开始就 `clearOldPath()`，所以每次新目标重算路径；同一次移动中途复用 `current_path`，不是每帧重算 A\*。

**6）查不到的：**

- 没有找到跨 Actor 共享的路径缓存（例如「同城所有人共用一条到战场的路径」）；
- 没有找到流场/导航网格；A\* 直接跑在 `_search_grid_ground` 的 `StaticGrid` 上。

---

## 7. 对我们现有文档的修正点

> 只点名，不改 ADR / 不改已有报告结论。ADR 由主人审完再定。

1. **`docs/reports/worldbox-visuals-research.md:13`（以及 `:34`）说「单位永远画，再远也画成几个像素的点」「单位在任何缩放下都画，只是变成点」——需要加限定。**
   代码里拉远进入低分辨率后，`MapBox.isRenderGameplay()` 为 false，普通单位不进入 `visible_units`（`ActorManager.fillVisibleObjects` 的 `tRenderNormalUnits` 条件），普通单位 sprite 层整体不画；仍画的是国王/领袖/队长/船的地图图标（`drawKings` / `drawLeaders` 等，`render_map = true`）。所以准确说法是「正常画质下，可见 zone 内每个单位都画；低分辨率下普通单位不画，只留关键单位图标」。

2. **`docs/reports/worldbox-mechanics-research.md:17` 说「单位是真个体」——这条是对的，但后半句「1 个王国 ≤ 3 个真状态关键个体（王/英雄）+ 其余表现层假人」是我们的取舍，不是原版做法。**
   原版是全量 Actor：城市人口就是 Actor 列表长度（§1），战斗按个体结算（§2），模组英雄也是普通 Actor（§3）。如果主人要「按世界盒子原版」，就不能把「其余表现层假人」说成原版；它是我们为了性能做的降级，需要在 ADR/spec 里明确标注为偏离。

3. **`docs/reports/worldbox-mechanics-research.md:68` 说单位「头顶名字牌」——不准确。**
   `NameplateManager` 是按 `MetaType` 给城市/王国/军队等 meta 挂名牌（`NameplateManager.cs:39-45`、`getCurrentMode()` 240 起），不是每个 Actor 一个常驻世界名牌。单位名字的展示不在世界名牌系统里（选中面板/提示由 UI 层负责，本次未逐行取证）。

4. **`docs/reports/worldbox-mechanics-research.md:81` 说交战时「血条、飘字」——血条默认不画。**
   `drawHealthbars`（`QuantumSpriteLibrary.cs:2102` 起）只在 `SelectedUnit.isSet()` 或 `HotkeyLibrary.isHoldingAlt()` 时执行；普通战斗画面没有满屏血条。飘字/伤害数字是另一套特效，不能和血条混为一谈。

5. **`docs/reports/worldbox-visuals-research.md:92` 说「原版单位没有头顶血条，靠角色变红 + 状态图标」——这条与代码一致，保留。**
   补充：选中/按 Alt 时是有血条的；状态图标走 `visible_units_with_status`，favourite 星标走 `visible_units_with_favorite`（`ActorManager.cs:274-332`）。

6. **`docs/adr/0002-one-world-two-look.md:66` 说最远档「个体全无」——如果我们要在远景画「纸片居民」，这句需要重新措辞。**
   原版最远档确实不画普通个体（§4），但会画国王/领袖/队长图标；我们如果加「纸片」，那是表现层的聚合小人，不是模拟个体。建议在 ADR 里把「个体全无」改成「无模拟个体；可有表现层纸片/关键图标」这类区分，避免「纸片」和「个体」两个词打架。**本单不改 ADR，只记录。**

7. **`CONTEXT.md:46`「不控制单个居民」与代码不冲突，保留。**
   原版有 `ControllableUnit`（`fillVisibleObjects` 里 `ControllableUnit.isControllingUnit(tActor)` 会排除 favourite 图标），说明原版确实可以附身控制单个单位；我们 v1 不做，是产品取舍，不是原版没有。

8. **`docs/adr/0008-population-capacity.md:13-14` 和 `:44-45` 把人口写成 `population` 标量并按 logistic 增长/回落——这是聚合模型，不是原版做法。**
   原版的人口是 `City.units` 的 Actor 列表长度（§1），出生/死亡改的是个体。若采用路线 A，ADR 0008 需要改成「人口 = 居民名册长度；logistic 只作为出生率/承载上限的参数」，否则 `population` 标量和名册会成两套真相。**本单不改 ADR。**

9. **`docs/adr/0010-pixel-sprites-for-buildings-and-trees.md:40` 说 `SimSnapshot` 不需要加种子字段，`CityInfo` 已有 population 等就够用——这条只覆盖建筑精灵层，不代表单位层够用。**
   如果镜头附近要生成真实个体，客户端还需要单位名册/位置/皮肤/装备，`SimSnapshot` 或单独通道必须补这类字段。原版客户端画每个 Actor 的 sprite（§4），不是只按城市人口摆房子。路线 B 可以继续只靠 population；路线 A 必须让客户端知道个体。**本单不改 ADR。**

---

## 8. 对我们的落地建议

> 前提：主人已经定了「只有镜头附近才真生成个体，其余只画纸片」。下面两条路线都按这个前提比较。

### 路线 A：服务端为每座城维护个体列表，客户端只决定画实体还是纸片

**做法**

- 模拟核心给每座城维护一份 `Resident` 列表：`id`、名字、种族/皮肤、职业、HP、家、粗略位置、状态（在城/行军/死亡）。这份列表就是人口的权威来源，和原版 `City.units` 同构。
- 镜头附近的居民「升级」为完整个体：服务端跑移动、寻路、AI、逐个战斗结算；客户端生成真实体（3D 模型/皮肤/盔甲）。
- 镜头外的居民保留记录，但不跑逐帧移动/AI；战斗按「同一战场内的活跃个体逐个算，非活跃单位按统计结算」的混合方式，避免全图 A\*。
- 客户端按「是否在镜头附近」决定画实体还是纸片；纸片只是这份个体列表的视觉投影，点选/统计仍能对上 id。

**工作量**

- 大。要新增居民数据模型、城市花名册、个体与城市的归属/迁移、个体战斗、个体寻路/移动、存档 schema、网络同步（至少同步镜头附近个体）、LOD 升降级（生成/回收实体）。
- 如果要做「原版级」的全量个体 AI，服务端 tick 压力会很大；必须加活跃集/分帧，否则 MC 服务器扛不住几千个 A\*。

**存档 / 网络**

- 存档：每个居民一条记录，O(人口) 增长；可以只存「花名册 + 关键个体精确状态」，普通居民的位置/路径不存，读档后重新落位。
- 网络：只同步镜头附近个体的位置/血量/动作；远处只同步城市人口汇总。需要处理玩家移动导致的实体生成/销毁，避免边界抖动。

**跟「只有镜头附近才真生成个体」的契合度**

- **高**，但要说清楚：所有居民在服务端都有记录（都是「真个体」），只有镜头附近的才跑完整模拟/生成实体。这正是「原版个体 + 我们的 LOD」的组合。
- 这里的「记录」可以不是完整 `Actor` 对象：远处只存 id、名字、职业、HP、归属等轻量字段；镜头附近才实例化完整 Actor。这样既满足「只有镜头附近才真生成个体」，又保留个体身份，不会退化成路线 B 的数字投影。
- 风险是「活跃集」边界要按玩家镜头/距离稳定划分，否则单位会在边界反复生成/销毁；需要滞回（进入半径/离开半径不同）。

### 路线 B：客户端按人口/兵力确定性摆个体，服务端仍按数字结算

**做法**

- 服务端继续只维护人口/兵力数字（或者极少量关键个体：王/领袖）。城市有多少人、军队有多少兵，都是数字。
- 客户端按「城市人口 + 种子」确定性地在城内外摆出相应数量的纸片/小人；镜头附近可以把纸片换成实体模型，但这些实体没有服务端 id、没有独立 HP、不参与结算。
- 战斗仍然按现有数字模型一次性/分回合算，客户端只播动画。

**工作量**

- 小。服务端几乎不用改；客户端做「按人口生成视觉单位 + 确定性摆放 + 镜头 LOD 切换」即可。
- 不需要个体存档、不需要个体网络同步；纸片/实体都是表现层，丢了可以重建。

**存档 / 网络**

- 存档：几乎不增加；最多存人口/兵力数字和种子。
- 网络：几乎不增加；客户端自己按数字摆人，最多同步「这一战死了多少人」用于动画。

**跟「只有镜头附近才真生成个体」的契合度**

- **表面上最高**：镜头附近生成实体、远处纸片，实现最简单。
- 但「真生成个体」只是视觉上的真，服务端没有这些个体；不能选中某个人、不能给他命名、不能让他单独受伤/升级、不能做「模组英雄」这种持久个体。它和原版「每个居民都是一等公民」是相反的。

### 对比表

| 维度 | 路线 A：服务端个体列表 + 客户端 LOD | 路线 B：客户端按数字摆人 |
|---|---|---|
| 与原版一致度 | 高：居民是 Actor，有 id/属性/战斗/生命周期 | 低：居民是数字的视觉投影，不是模拟对象 |
| 服务端工作量 | 大：个体模型、归属、战斗、寻路、存档、同步 | 小：基本沿用现有人口/兵力数字 |
| 客户端工作量 | 中：实体/纸片切换、实体池、动画 | 中：确定性摆放、纸片/实体切换、动画 |
| 存档影响 | O(居民数)；可优化成花名册 + 关键个体精确状态 | O(1)，只存数字/种子 |
| 网络影响 | 需同步镜头附近个体；远处只同步汇总 | 基本不需要同步个体 |
| 与「镜头附近才真生成个体」契合 | 高（活跃集跑完整模拟，远处保留记录） | 表面高（近处实体只是视觉假人） |
| 能否做命名/英雄/单兵战功 | 能 | 很难；除非给关键个体开特例 |
| 性能风险 | 全量 AI/A\* 会压垮服务端，必须做活跃集/分帧 | 低；但视觉与模拟可能对不上（比如数字说死 10 人，画面不知道死哪 10 个） |

### 推荐

**推荐路线 A，但按「花名册 + 活跃集」实现，不做全图全量 AI。**

理由：

1. 主人要的是「按世界盒子原版」。原版的个体是一等公民：有 id、有城市归属、有独立战斗和死亡（§1–§3）。路线 B 把居民降成数字投影，做不了命名个体、单兵战功、模组英雄，和原版的核心体验相反。
2. 主人同时选了「只有镜头附近才真生成个体」。路线 A 可以把「所有居民都有记录」和「只有活跃集跑完整模拟/生成实体」分开：记录层保证个体是持久的，活跃层保证性能。这比 B 更贴合「原版 + LOD」的组合。
3. 路线 A 的代价是工作量，但可以分阶段：
   - **A1**：城市花名册 + 关键个体（王/领袖/英雄）持久化，普通居民先只存汇总；这一步就能支持命名、王位继承、英雄单位。
   - **A2**：镜头附近居民升级为完整个体（移动/AI/寻路），远处保留记录、不跑逐帧。
   - **A3**：活跃个体的逐个战斗结算；非活跃战斗先用统计结算，后续再扩大活跃集。
4. 如果预算只够做画面，路线 B 可以作为「纯视觉临时方案」，但要在 ADR/spec 里明确写「这是表现层假人，不是原版个体」，避免以后把「纸片」误当成「居民」。

**一句话：要做原版的「人」，选 A；只做原版的「像」，选 B。主人要的是前者，所以推荐 A，但用活跃集把成本压住。**

---

## 附：证据文件索引

| 主题 | 文件 |
|---|---|
| Actor 创建 / id / 生命周期 | `SystemManager.cs`、`ActorManager.cs`、`ActorData.cs`、`BabyMaker.cs`、`Actor.cs` |
| 城市人口 / 归属 | `City.cs`、`CityManager.cs`、`MetaSystemManager.cs`、`MetaObject.cs` |
| 战斗 / 死亡 | `MapBox.cs`、`CombatActionLibrary.cs`、`BattleKeeperManager.cs`、`War.cs`、`Army.cs` |
| 职业 / 国王 / 领袖 | `UnitProfession.cs`、`Kingdom.cs`、`City.cs`、`Actor.cs` |
| 模组英雄 | `Mods/ShinobiBox/Code/ShinobiActors.cs`、`ActorAsset.cs`、`ActorAssetLibrary.cs` |
| 渲染 / LOD / 血条 | `ActorManager.cs`、`BatchActors.cs`、`QuantumSpriteLibrary.cs`、`MapBox.cs`、`QualityChanger.cs`、`NameplateManager.cs`、`TileZone.cs`、`ZoneCamera.cs` |
| 性能 / 批处理 | `JobConst.cs`、`JobManagerBase.cs`、`Batch.cs`、`BatchActors.cs` |
| 寻路 | `ActorMove.cs`、`PathfinderTools.cs`、`MapBox.cs`、`Actor.cs` |

> 所有路径都相对 `Worldbox_code/Assembly-CSharp/`（模组文件相对仓库根）。
