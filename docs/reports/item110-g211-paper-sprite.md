# Item 110 遗留：俯瞰段居民皮肤纸片（G211 纸片档）

## 0. 一句话结论

俯瞰段的居民绘制路径在实体化之后**断成两截**：`ResidentRenderer` 只画
`SimClientState.snapshot().residents()`（模拟快照名册），而俯瞰段又整段跳过不画
（`statSkipped = statActive`）。居民实体化后，实体不进快照名册，于是「镜头拉到俯瞰」时
一个居民纸片都没有。本任务把「相机附近的 `AbstractResident` 实体」接进纸片层，并用顶点着色器
把纸片按 `MinSpritePixels` 放大到看得见；同时新增云端门禁 `worldbox/residents-paper`
（三族实体 + off/on 差分 + 高度/颜色/阴性对照），把这条路径钉死。

**云端已跑绿**：run [48229068309](https://github.com/YuMo-233/worldbox/actions/runs/48229068309)（head `2e1b2c6`），
判据 9 条全成立，off→on 差分恰好 3 块连通域（112 / 96 / 80 px）落在三族居民的预测位置上，
高度 16 px = 预测值，头带色分别是 Steve 肤色 / 僵尸绿 / 骷髅灰，阴性对照 0 px 差异。

## 1. 现状：纸片层从哪拿数据（改动前，commit 813f319）

| 事实 | 代码位置 |
|---|---|
| 数据源 = 快照名册，不是实体层 | `src/main/java/com/yumo233/worldbox/client/render/ResidentRenderer.java:214` `List<SimSnapshot.ResidentInfo> residents = snapshot.residents();`，真正建视图在 `:398` `for (SimSnapshot.ResidentInfo resident : snapshot.residents())` |
| 实体化后这条路径没有跟着改 | 改动前 `ResidentRenderer.java` 全文 0 处 `AbstractResident` 引用（`git show 813f319:... | grep -c AbstractResident` = 0） |
| 俯瞰分支整段跳过 | 同文件 `:229` `boolean overview = view.progress() >= 1.0f;` → `:238` `if (!overview) { ... } else {` → `:259` `statSkipped = statActive;`，注释原文「正交俯瞰段不画普通居民（人只有一两个艺术像素，画出来是脏点）」 |
| 纸片顶点只在快照/高度图变化时重建 | 改动前 `ensureViews` / `rebuildBatches` 只吃快照与高度图，实体位置变化完全无感 |
| 共享着色器 | `src/main/resources/assets/worldbox/shaders/core/sprite.vsh`（建筑精灵与居民纸片共用一套顶点格式） |

**结论**：这不是「只补证据」，是「补代码」——实体化之后俯瞰段根本没有实体来源，
且即使把实体塞进去，1.8 格高的人在俯瞰正交投影下只有 ~1.2 艺术像素高（≈5 PNG 像素），
不放大就是「脏点」。两件事必须一起做。

## 2. 改了什么（commit c11b4d9）

1. `src/main/resources/assets/worldbox/shaders/core/sprite.vsh` 新增 `uniform float MinSpritePixels`：
   剔除判定之后 `if (MinSpritePixels > 0.0 && px < MinSpritePixels) { local *= MinSpritePixels / max(px, 1.0e-4); }`
   —— 只放大「贴地 XZ 平面」这块 decal 的局部坐标，`Anchor.y` 不动，**脚底锚点保持不动**。
2. `src/main/resources/assets/worldbox/shaders/core/sprite.json` 的 `uniforms` 补 `MinSpritePixels`
   条目（缺了它 `safeGetUniform` 拿到 dummy uniform，放大静默失效——本任务最容易漏的一处）。
3. `src/main/java/com/yumo233/worldbox/client/render/ResidentRenderer.java`：
   - `:491` `refreshEntityScan(...)`：俯瞰段扫相机附近 96 格内的 `AbstractResident`（250ms 节流，
     位置量化 0.25 格做指纹）；
   - `:443-471` 视图集合 = 快照名册 ∪ 实体扫描结果（按 `residentId` 去重，快照优先）；
   - `:305-335` `drawBillboards(..., boolean overview)`：俯瞰时 `MinPixels=0`、`NearCullRadius=-1`、
     `MinSpritePixels=OVERVIEW_MIN_PIXELS`（`:104` 起 `= 8.0f`）；
   - `:519-532` `entityView(...)`：外观走 `resident.getRaceProfile()` + `ResidentSkin.texture(ownerUuid)`，
     与真身渲染器同源；`feetY = getY() + LIFT`（`LIFT = 0.03`，`:121`）。
4. `src/main/java/com/yumo233/worldbox/client/render/FarSpriteRenderer.java:907` 显式
   `shader.safeGetUniform("MinSpritePixels").set(0.0f);`（同帧先画远景精灵，防上一帧残留把树/房一起放大）。

## 3. 本地读数（真实输出，日志 `build/gametest-paper2.log`）

```
./gradlew build --console=plain                 → BUILD SUCCESSFUL in 2m 20s
./gradlew runGameTestServer                     → All 105 required tests passed :)
                                                → [g211] tick budget: samples=100 mean=2.30ms max=3.74ms entities=64 limit=30ms
python -m py_compile residents_paper_gate.py    → PY-OK
bash -n residents-paper.sh residents-paper-gate.sh → SH-OK / GATE-SH-OK
```

## 4. 云端门禁

- 场景：`ci/visual/scenario/worldbox/residents-paper.sh`
- 判据：`ci/visual/scenario/worldbox/residents-paper-gate.sh` → `residents_paper_gate.py`
- 触发：

```
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/Residents-G211 \
  -f scene=worldbox/residents-paper \
  -f gate_script=ci/visual/scenario/worldbox/residents-paper-gate.sh
```

### 4.0 两次云端跑

| run | 结果 | 说明 |
|---|---|---|
| 48227604304 | 场景 / 拍图 success，判据步**红** | 判据脚本的 pip 依赖冲突，不是画面问题（见 §4.4） |
| 48229068309 | **success（绿）** | head `2e1b2c6`；判据 S0/S1/S2/S3 + P1–P5 全成立，读数见 §4.2 |

### 4.1 机位与几何（为什么人悬在 y=130）

| 约束 | 取值 | 为什么 |
|---|---|---|
| 俯瞰段判据 | 相机 y=190（海平面 66 → 相对 124 > 120） | `ViewState` 的 OVERVIEW 阈值是 `cameraY - sea > 120` |
| 实体回收半径 | 实体悬空 y=130，离相机约 62 格 | `ResidentEntityService` 每 20 tick 按「玩家与实体 3D 距离 > 64+4」回收，站地面（y≈70）离相机 120 格必被回收（首跑实测 `实体回收 residentId=12001/12002/12003 reason=despawn`） |
| 只留纸片 | `Invisible:1b` + `NoGravity:1b` | 关帧里连真身都没有，off/on 差分只剩纸片 |
| 正交俯视 | `pitch=90 yaw=0` | 屏幕位置只由 XZ 决定，悬空不影响投影 |

### 4.2 实测读数（run 48229068309，Xvfb + llvmpipe 软件渲染，854×480）

结构（`g211-struct.txt`，全部是命令回显，不是估算）：

| 读数 | 值 |
|---|---|
| `CAMERA-POS` | `799.5 / 190.0 / 807.5`（`/data get entity @a[limit=1] Pos`） |
| `VIEW-STATE` | `OVERVIEW（progress=1.000，静止）… 像素 scale=4 量化=1.000 … 真方块层隐藏（cancel 5425）｜force=overview` |
| `VIEW-PROJ` | `ORTHO weight=1.00 halfHeight=99.92 pitch=90.0 yaw=0.0 fov=77.00` |
| `VIEW-CTRL` | `视角段=OVERVIEW 相机高度=191.62 离海平面=125.62` |
| `POS-human/zombie/skeleton` | `787.5 / 799.5 / 811.5`，y 全是 `130.0` |
| `RESSTAT` | `居民 活跃=3 近景=0 纸片=3 跳过=0 皮肤=玩家x1/默认x2` |

`RESIDENTS` 这一行是 `<MISSING>` 且**判据不断言它**：`/worldbox residents list` 的输出写在**服务端**日志
（`WorldBoxCommands` 的 `LOGGER.info("[worldbox] resident entity: …")`），这份 struct 是抓客户端日志，
天生抓不到；实体确实在的证据是上面三条 `POS-*`。

像素（`g211-paper-report.txt`，单位都是 PNG 像素）：

| 判据 | 实测 |
|---|---|
| P1 连通域 | **3 块**，面积 `112 / 96 / 80`（x 由大到小 = human / zombie / skeleton），bbox `(451,224,458,239)` / `(423,224,430,239)` / `(395,224,402,239)` |
| P1 位置 | 质心 x `455.2 / 426.2 / 397.3` vs 预测 `457.0 / 428.2 / 399.4`（差 1.8 / 2.0 / 2.1 px）；bbox 底 y `239` vs 锚点 `241` |
| P2 高度 | 三块全是 **16 px**，预测 `16.0 / 15.7 / 16.0`（±45% 内） |
| P3 头带色 | human `(170,114,89)`（R−G=56）、zombie `(105,135,86)`（G−R=30）、skeleton `(211,211,211)` |
| P4 与关帧同位置色差 | 最大通道差 `81 / 76 / 94`（如 skeleton 开 `(176,175,176)` vs 关 `(130,181,82)`） |
| P5 阴性对照（on vs on2） | **0 px**（0.0000%），无 ≥40 px 连通域 |
| 结论 | **PASS**，退出码 0 |

两点读法：

- 面积 112/96/80 都小于 bbox 的 8×16=128，是因为**贴图本身有透明区**（骷髅骨头之间是空的、
  僵尸贴图有破洞），不是漏画；bbox 高 16 px 才是「画出来多大」的口径。
- 三块横向间距 28.0 / 28.9 px ↔ 居民间距 12 格 × `ppb=2.4019` = 28.8 px，与几何自洽。

### 4.3 图

- `docs/debug_shots/residents-paper/paper-off.png`（纸片关）
- `docs/debug_shots/residents-paper/paper-on.png`（纸片开）
- `docs/debug_shots/residents-paper/paper-on2.png`（阴性对照）

（`docs/debug_shots/` 已 gitignore，不入库；报告只写路径不贴图。）

### 4.4 云端首跑为什么红：装包环境，不是画面

run 48227604304 的「跑场景」「画面统计」两步都是 success（三张图都出了，`nonblack=1.0000`），
红的是「判据脚本（调用方）」，报错链完整可查：

```
ERROR: Cannot install numpy==2.5.5 and scipy==1.13.1 because these package versions have conflicting dependencies.
ERROR: ResolutionImpossible: for help visit https://pip.pypa.io/en/latest/topics/dependency-resolution/
【警告】pip 装包有失败，继续
  File "residents_paper_gate.py", line 74, in load_img
    from PIL import Image
ModuleNotFoundError: No module named 'PIL'
residents_paper_gate 退出码=1
```

根因：`residents-paper-gate.sh` 照隔壁 `residents-gate.sh` / `g167-gate.sh` 抄了
`'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.13.1'`，而 scipy 1.13.1 要求 `numpy<2.3` ——
pip 解冲突失败后**整行一个都不装**，pillow 也跟着没了。本判据的连通域是纯 python 写的，
只用 Pillow，根本不需要 numpy/scipy。

修法（commit `2e1b2c6`）：只钉 `'pillow==13.0.0'`；并在装不上时 `exit 3` 并打印
「这是环境问题，不是画面不达标」，把「环境坏」和「判据不成立」用退出码分开，
免得以后有人把装包故障当成画面回退去调阈值。

**教训**：抄隔壁门禁的 pip 钉子之前，先 grep 自己脚本真正 import 了什么库。

## 5. 判据设计（防止以后改实体层时静默回退）

结构断言（读 `/worldbox` 命令的真实回显，不靠猜）：

- **S0 机位**：`/data get entity @a[limit=1] Pos` 实测坐标与 `(799,190,807)` 最大差 ≤ 2 格；
  投影行必须 `ORTHO weight≥0.99 pitch≥89.5 |yaw|≤2`。
- **S1 三族实体**：三条 `/data get` 的 Pos 分别落在 `(787/799/811, 130.03, 807)` ±0.6 格。
- **S2 纸片统计**：`/worldbox view residents` 回显 `纸片=3`——**这一条直接证明纸片来自实体层**
  （相机离城中心 411 格 > `ACTIVE_RADIUS=96`，快照名册为空，纸片只可能是实体扫描那一路）。
- **S3 俯瞰段**：用投影行 `halfHeight` 反解 `eyeY - 海平面 = halfHeight / tan(fov/2) = 125.6`，
  必须 > 120（`ViewState` 的 OVERVIEW 阈值），证明「确实在俯瞰档」。

像素断言（854×480，读数为 PNG 像素）：

- **P1 位置+规模**：off→on 差分必须有 **3 块**面积 ≥ 20 px 的连通域，质心 x 与 bbox 底 y
  距理论屏幕位置 ≤ 10 px。理论位置按 `yaw` 与 `halfHeight` 现算（不写死）：
  `sx = W/2 + (Δ·right)·ppb`，`sy = H/2 − (Δ·forward)·ppb`，`ppb = (H/2)/halfHeight`。
- **P2 高度**：每块高度必须 ≈ `MinSpritePixels × dist / (eyeY − 海平面) × scale`，容差 ±45%。
  **这是「以后有人把放大删掉」的报警器**：删掉后高度会从 ~16 px 缩回 ~5 px，P2 立刻红。
- **P3 头带分族**：每块纸片顶部 28%（纸片头部的几何占比 `(1.80−1.30)/1.8 = 27.8%`）的均值色，
  human `R−G≥15 且 R≥80`（Steve 脸 155/99/73）、zombie `G−R≥20`（僵尸脸 105/135/86）、
  skeleton `max−min≤25 且 max≥140`（骷髅脸 188/188/188）。**必须用头带而不是整块均值**：
  整块均值 human(59,119,117) vs zombie(38,134,119) 只差 26，分不开。
- **P4 与地形色差**：纸片区域「开帧均值」与「关帧同位置均值」最大通道差 ≥ 30。
- **P5 阴性对照**：同一机位、什么都不改、连拍两张，差异像素 ≤ 0.05% 且无 ≥ 40 px 连通域。

失败即 `exit 1`；读数写 `g211-paper-report.txt` + `g211-paper-summary.md`（含每个连通域的面积与 bbox、
每块纸片的实测高度与头带色、阴性对照差异像素数）。

## 6. 以后有人改实体层，这条门禁怎么报警

| 改动 | 门禁哪一条会红 | 现场读数长什么样 |
|---|---|---|
| 不生成 / 提前回收居民实体（回收半径缩小、生成条件收紧） | S1 先红（`/data get` 读不到或坐标不符），S2 随后 `纸片=0` | `POS-human <MISSING>`；`居民 活跃=0 … 纸片=0` |
| 俯瞰段不再扫实体（退回只画快照名册） | S2 `纸片=0` + P1 连通域 0 块 | 差分全图 0 块、`纸片=0` |
| 删掉 `MinSpritePixels` / 忘加 uniform / FarSpriteRenderer 不归零 | P2 高度掉回 ~5 px（或树房被放大导致 P5 阴性对照红） | `纸片高 5 px 不在期望 16.0±45%` |
| 实体外观映射改错（比如都落村民贴图） | P3 头带分族红 | `human 头带色 (…) 不满足 R−G≥15` |
| 纸片世界坐标/锚点算错（XZ 或 feetY 弄反） | P1 位置匹配红 | `质心x=… 期望 …`、`底 y=… 期望 …` |
| 纸片被地形/深度遮挡、或没画进 sprite target | P1/P4 红（连通域缺失或颜色差 < 30） | `P1 只有 0 块纸片匹配到三族` |
| 共用着色器把 `MinSpritePixels` 泄漏给远景精灵 | P5 阴性对照红（树/房被放大） | `阴性对照差异 … px`、大连通域 N 块 |

补充：本门禁**刻意**把相机放在离城中心 411 格处，快照名册为空——它只测「实体层 → 纸片」这一路；
「快照名册 → 纸片」那一路由 `ci/visual/scenario/worldbox/residents.sh`（G211-3）覆盖。两条一起才是完整覆盖。

## 7. 已知边界与取舍

- **ADR 0018 自相矛盾**：`docs/adr/0018-resident-individuals.md:9` 主人原话是「沙盒俯瞰时显示成同一批人的皮肤纸片」，
  而同文件 `:21` 的决定却写「最低档（俯瞰全景）：普通单位不画，只画国王/领袖的小图标」。
  本任务按验收标准（`Item 110`）与 `:9` 的原话做，即俯瞰段**画**皮肤纸片；`:21` 那条按过时处理，
  未改 ADR（改 ADR 需要主人拍板）。
- **G210-6 / G210-7 的旧读数作废**：`D:/app/小游戏mod/GATES.md` 里 G210-6/G210-7 把「俯瞰不画人」
  当正确行为（旧读数 `居民 活跃=256 近景=0 纸片=0 跳过=256`）。既有条目按纪律不改勾选，
  本任务只新增门禁；以后以新门禁的 `纸片=3` 为准，旧条目的读数不再是期望值。
- 判据里的 `MIN_SPRITE_PIXELS=8.0` 与 `ResidentRenderer.OVERVIEW_MIN_PIXELS` 是**硬编码对齐**的
  （不是从 struct 读），改常量必须同步改两边，否则 P2 误红。
- 实体回收余量只有 6 格（62 vs 68）：如果以后把 `RECYCLE_MARGIN` 或 `RESIDENT_ENTITY_RADIUS` 改小，
  三只悬空实体会被回收，S1/S2 先红；那是实体回收策略变了，不是纸片坏了，看日志里的
  `实体回收 residentId=… reason=despawn` 即可区分。
- 判据只依赖 Pillow（`from PIL import Image`），不要再照抄隔壁门禁的 numpy/scipy 钉子：
  版本抄错会让 pip 整行解冲突失败、连 Pillow 都不装（run 48227604304 的实际死法，见 §4.4）。
