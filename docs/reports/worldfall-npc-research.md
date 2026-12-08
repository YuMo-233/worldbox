# Worldfall（WorldBox 社区 3D 模组）NPC 调研 · 结论：参考过，不采用

- 状态：调研完成
- 配套：`item110-real-entities-plan.md`（真正的落地方案）

---

## 0. 取证说明

| 来源 | 拿到什么 | 可信度 |
|---|---|---|
| 官网 <https://worldfall3d.com/> | 玩法、按键、图形设置默认值 | 官方 |
| `Worldfall.zip`（beta-0.9.2，48,885,312 字节） | `Worldfall.dll`（100,903,936 字节）、`HOW TO INSTALL.txt`、`LICENSE.txt` | 一手 |
| 反编译 | ILSpy 9.0.0.7889（`ilspycmd` 的 `tools/net8.0/any/ilspycmd.dll`），`FirstPerson` 程序集，1392 个 TypeDef | 一手 |
| `docs/reports/units-research.md` | WorldBox 原版 `Actor` 的血量/死亡/移除流程（`Actor.cs:6863` / `:6944` / `:6985`） | 一手（已有报告） |

许可证原文：`this copy is for you to play. Don't share it, change it, or use its code or models in other mods without asking first.` —— 本文只做行为层面调研，不复制其代码或模型资产。

---

## 1. 一句话结论

**Worldfall 是「WorldBox 原版 Actor 已经是完整实体（有血量、有死亡、有 AI），模组只把 2D 精灵换成 3D 网格」的表现层模组；我们的问题恰恰相反——模拟层的 `Resident` 根本不是实体，所以 Worldfall 没有可搬的实体实现，只有「近处真模型、远处降级」这条距离策略值得对照。**

---

## 2. 查到了什么

### 2.1 它不建实体，只建渲染批次

`FirstPerson.Creatures` / `FirstPerson.People` 都是 `Dictionary<Actor, State>` 结构，每个 WorldBox 原版 `Actor` 挂一份渲染状态（`MeshInstance Mesh`、`string Family`、`uint[] Palette`、`float Heading`、`bool Fallen`）。没有 `new GameObject`，没有自己的血量字段。

**死亡检测 100% 交给原版**：

```csharp
// FirstPerson.People.Tick() / FirstPerson.Creatures.Tick()
bool flag = figure.Key != null && ((NanoObject)figure.Key).isAlive();
if (!flag) {
    value.Fallen = true;
    Corpses.Fall(value.Mesh, value.Rig, value.Weapon, value.Away, seed);
}
```

**这直接证明：血量/死亡/AI 都不是模组做的。** WorldBox 原版 `Actor` 已经是完整实体，模组只是换了个画法。

### 2.2 距离分级（唯一值得对照的部分）

| 距离 | 做法 | 出处 |
|---|---|---|
| < 26 格 | 体素模型 | `SceneCollector.cs:595` `CreatureVoxelRange = 26f` |
| < 70 格 | 网格模型 | `SceneCollector.cs:597` `CreatureModelRange = 70f` |
| 11 / 30 / 60 格 | 同一模型的 `""` / `"_m"` / `"_f"` 三档细节 | `Models.cs` `NearDetail=11f`、`MiddleDetail=30f`、`DistantDetail=60f` |
| > 60 格 | 退化成 `"_x"` 方块盒 | `Models.DetailedCreature(...)` → `MeshBoxes.Boxes(model, name+"_x")` |
| 超视距 | 平均色矩形片 | `SceneCollector.cs:5055` `AddFarActor(...)`，`Color = AverageColor(spriteImage)` |
| 超远 | 不画 | `FarActorRange`（`WorldBoxMod.cs:5285`） |

设置默认值：`Settings.DrawDistance = 270f`、`Settings.CreatureDistance = 200f`、`Renderer.MaxDistance = 60f`、`Renderer.BillboardDistance = 40f`。

**对我们的意义：它用「近处真模型、远处平均色矩形」扛住了上万个单位；我们选「64 格内真实体、64~视距纸片、更远不画」，量级一致。**

### 2.3 尸体时序（硬数据）

`FirstPerson.Corpses`：

| 常量 | 值 |
|---|---|
| `Max` | 48（超出移除最旧） |
| `FallSeconds` | 0.6 |
| `LieSeconds` | 7 |
| `SinkSeconds` | 1.6 |
| 总存活 | 9.2 秒 |
| 倒下角度 | 88° |
| 软瘫姿态 | `PersonRig.Limp(mesh, clamp01(Age/0.54), seed)` |
| 亮度 | `255 - 70*clamp01(Age/3)` 渐暗 |

**我们不需要抄这个**：MC 原版 `LivingEntity` 死亡时自带 `deathTime` 倒地动画，20 tick 后实体移除，尸体表现白送。

### 2.4 皮肤

- `People.GameSkin(Actor)` 读 `a.data.phenotype_index` → `AssetManager.phenotype_library.getAssetByPhenotypeIndex(...).colors` → 按 `a.data.phenotype_shade` 取一档 → 返回**单个 uint 颜色**，不是贴图
- `FirstPerson.Skin`（1671 行）是 **UI 皮肤**（`WoodTile`、`PaperTile`、`Cream`、`Gold`、`Ink` 等 `Texture2D` / `GUIStyle`），与角色皮肤无关
- **Worldfall 没有「玩家皮肤」概念**（WorldBox 本体没有玩家实体），所以这一条我们查不到可借鉴实现

### 2.5 沙盘 AI 与 3D AI 的区分

**有区分，但只在附身/第一人称模式下。**

```csharp
// SceneCollector.CollectUnits()
bool flag3 = PossessionHooks.Active && !world.isPaused() && val != host && num7 < 1296f && Walks(val);
if (flag3 && Steering.Steer(val, dt)) { /* 3D 层接管移动 */ }
```

- **沙盘 AI**（`world.units` 的 `Actor.ai`、`ActorJob`、`BehaviourTaskActor`）负责所有决策
- **3D AI**（`FirstPerson.Steering`）只在玩家附身时接管 36 格半径内的移动（`Steering.Range = 36f`，`Half = 42` 的 84×84 网格避障），带 `StuckSeconds = 2.2f` 的卡死检测
- 平时 3D 层只读原版状态：`a.has_attack_target`、`a.attack_target.isAlive()`、`a.ai.task.force_hand_tool`、`a.beh_building_target`

**这印证了我们方案 §4 的分工：决策归模拟层，表现层只管「走过去、打、跑」。**

---

## 3. 为什么不采用

| 维度 | Worldfall | 我们 | 结论 |
|---|---|---|---|
| 实体来源 | WorldBox 原版 `Actor`（已是实体） | 模拟层 `Resident`（只有 id/cityId/name/duty/bornDay） | **方向相反，无可搬实体实现** |
| 运行环境 | Unity/C#，`MeshInstance` 渲染批次 | NeoForge/Java，`Entity` + `EntityRenderer` | 架构不同 |
| 模型来源 | 内嵌 `FirstPerson.models.bin` + 种族分包 | 直接 bake 原版 `ModelLayers` | 我们更简单 |
| 死亡 | 读 `Actor.isAlive()` | 原版伤害系统 + `LivingDeathEvent` | 我们免费 |
| 皮肤 | phenotype 调色板单色 | `PlayerSkin` 贴图 | 我们更强 |

**一句话：Worldfall 解决的是「2D 世界怎么看起来立体」，我们解决的是「抽象数据怎么变成活物」，不是同一个问题。**

---

## 4. 查不到的地方

1. Worldfall 是否有服务端权威实体（答案基本是没有，但反编译只看了 `FirstPerson` 命名空间的类）
2. 官方 Discord / Reddit 上作者对实体数量的实测读数
3. `FirstPerson.Gpu`（13 个 TypeDef）的 GPU 实例化细节——与本方案无关，未深挖
4. `Pillager` 这类非人形生物在 Worldfall 里的模型处理——未查证
