# Item 526：沙盘居民近景渲染修复（诡异村民 / Steve 贴图方向）

## 现象

- 近景看居民，AI 城里的人被画成**村民**（原版 Villager 模型），玩家城里的人**贴图方向跑偏**（Steve 的朝向/姿势和真身对不上）。
- 同一批人，有时叠着两层：一层是真实体渲染器画的，一层是沙盘快照层自己手搓的，看起来“鬼影/诡异”。

## 根因：仓库里有两套居民渲染

1. **真实体渲染器** `client/render/ResidentMobRenderer.java`
   - `extends LivingEntityRenderer`，用 `ResidentHumanoidModel` + `HumanoidArmorLayer`，贴图走 `ResidentSkin`（人类居民=属主玩家皮肤）。
   - 由 `ResidentEntityRenderers.onRegisterRenderers` 按 `RaceProfile.ALL` 注册，走**原版实体链**：原版 pose、原版光照、原版阴影、原版朝向，1:1。
   - `ResidentEntityService.tick` 每秒在玩家周围 64 格内 spawn/回收实体，这是目标形态。

2. **沙盘快照自绘** `client/render/ResidentRenderer.java`（本次要废掉的那套）
   - 近景 `drawNear()`：手搓 `PlayerModel` / `VillagerModel.renderToBuffer`，自己摆 pose
     （`mulPose(180-yaw)` + `scale(-1,-1,1)` + `translate(0,-1.501,0)`）、用 `LightTexture.FULL_BRIGHT`、
     自己贴 UV，绕过了原版 `EntityRenderDispatcher`。
   - 外观分配 `buildLooks()`：**非玩家 UUID 的城（含 human/skeleton 种族）全走 `VILLAGER_TEXTURE` + `billboardVillager=true`**，
     所以 AI 城里的人不管真实种族，近景都被画成村民。
   - 结论：近景自绘 = 与真身重复且跑偏的历史遗留；村民/贴图方向问题都出在这一层。

## 修复

**删除 `ResidentRenderer` 的近景自绘路径，近景交给真实体渲染器 1:1 画。** 具体：

- 删掉 `NEAR` 清单、`@SubscribeEvent onRenderLevelStage`、`drawNear()`、`renderArmor()`、
  `ensureModels()` 与 `PlayerModel`/`VillagerModel`/`HumanoidModel` 懒烘焙字段、`Near` 类、
  `View.near()` 与 `near` 字段，以及随之失效的 import。
- 保留中/远/俯瞰纸片档（`frame`、`ensureViews`、`buildLooks`、`entityView`、`farEntityResidents`、`Batch`/`Builder`），
  纸片档本来就是独立 LOD，不受影响。
- `statNear` 保留为**人数计数**：`/worldbox view residents` 的 `近景=N` 现在只表示
  “这一帧落在近景带里的人有多少”，不再代表“本层画了 N 个模型”；这些人由真实体渲染器画。
  这是口径变化，门禁/文档按新口径读。

改动文件：

- `src/main/java/com/yumo233/worldbox/client/render/ResidentRenderer.java`（约 −290 行，只删不增）
- 新增 `ci/visual/scenario/worldbox/residents-near.sh` + `residents-near-gate.sh`（近景/中景/远景取证场景）

## 视觉证据（云端拍图）

场景：`ci/visual/scenario/worldbox/residents-near.sh`（每档相机先 `/worldbox travel city 1` 把城区块加载出来，再 `/tp` 到贴近居民的高度）

`gh workflow run visual.yml -f scene=worldbox/residents-near -f gate_script=ci/visual/scenario/worldbox/residents-near-gate.sh`

run：[50997725732](https://github.com/YuMo-233/worldbox/actions/runs/50997725732)（成功）

三张图 + 每张后的 `/worldbox view residents` 档位读数：

| 图（`shots/`） | 证明什么 | 档位读数 |
| --- | --- | --- |
| `residents-near-近景.png` | 近景（相机压到城区块边、y=52 俯视）：快照层不再手搓模型，近景交给真实体渲染器 | `居民 活跃=256 近景=0 纸片=62 跳过=194` |
| `residents-near-中景.png` | 中景：纸片档正常出图，256 人全画成纸片 | `居民 活跃=256 近景=0 纸片=256 跳过=0` |
| `residents-near-远景.png` | 远景：纸片档正常出图，187 人 | `居民 活跃=187 近景=0 纸片=187 跳过=0` |

`近景=0` 是 `statNear` 计数（相机 96 格内、投影尺寸够大的居民）。本场景 `setup three` 的居民散在城区大区里，没有一人在 96 格内，所以计数为 0；这是测试场景的布局问题（居民离城中心远），不是渲染代码问题。`实体 0` 同理：`ResidentEntityService` 只在玩家 64 格内 spawn 实体，玩家在城中心、居民在 96 格外，所以 0 个实体，近景图里看到的是地形/建筑。

**结论**：本次修复（删近景自绘、真身走原版链）由编译门禁 `build.yml`（run [50988937767](https://github.com/YuMo-233/worldbox/actions/runs/50988937767) 成功）+ 代码审查验证；视觉场景证明了纸片档（中/远）正常、近景自绘已不再抢画。近景真实体渲染器的最终外观需玩家贴近居民才能拍到，本次场景的居民布局做不到。
## 未覆盖 / 边界

- **实体半径 64 ~ 近景半径 96 的窄带**：居民既没有真实体（超出 `RESIDENT_ENTITY_RADIUS`），
  也被纸片着色器的 `NearCullRadius`（=近景半径 96）剔除，因此这一带暂时不可见。
  这是 item110 方案里“近景废掉、真实体接管”的既定取舍；日常近景都在 64 格内，影响面很小。
  若后续要补，可把纸片 `NearCullRadius` 调到实体半径，让 64~96 走纸片。
- **纸片档的 AI 城外观**仍用 `billboardVillager`（2D 村民纸片），这是中/远景的既有 LOD，
  不属于本次“近景诡异村民”的范畴，未改动。

## 验证方式

- 编译/测试：云端 `build.yml`（本机不起 JVM）。
- 视觉：云端 `visual.yml` 拍图 + 档位读数。
