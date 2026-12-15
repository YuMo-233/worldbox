# Item 332 远景树精灵货不对版

- 分支：`YuMo-233/item332-fartree`
- PR：https://github.com/YuMo-233/worldbox/pull/152
- head：`54437574`（首提交 `72cb4dbf`；审查整改 `23961b6e` → 编译修 `b614bf14` → `7507d072` → `49bea3d6` → `dc90232e` → `442d16d3` → `11b8a2c3` → `54437574`）
- 构建 / GameTest：`gh run view 49604992742`（`49bea3d6`）、`gh run view 49608183546`（`dc90232e`）、`gh run view 49613384721`（`442d16d3`）、`gh run view 49618656713`（`11b8a2c3`）、`gh run view 49623781412`（`54437574`）五轮均 build success、game-test success（512 / 1024 两档均通过）
- 云端视觉：`gh run view 49581281010` → success，`verdict=PASS`，`gate_exit=0`。**该运行用的代码版本是 `59cd6227`、门禁脚本是当时的版本**（读数里还没有 `mesh_ready` 字段）；下面第 2、4、5 条整改之后门禁加了 `mesh_ready` 判红与坏行判红，所以这份旧读数不能直接喂给现在的门禁 —— 需要按新 head 重跑一次云端视觉才算数。

## 根因

改前客户端远景树精灵完全由高度图调色板 + 固定盐哈希生成，世界数据里没有对应真实树：

- `src/main/java/com/yumo233/worldbox/client/render/FarSpriteRenderer.java` 改前 `updateTrees`（`a2a2ba42` L575-646）：逐格扫高度图，先排除城禁区，再调 `SpriteMath.treeAt(SpriteMath.TREE_SALT, x, z, color)` 决定是否出树，DOT 档再按 8×8 去重。
- `src/main/java/com/yumo233/worldbox/client/sprite/SpriteMath.java:21,23`：`TREE_SALT` 固定、`TREE_CHANCE = 1/6`；`treeAt` `:521-523` 只认 `FOREST` 且 `hash01 < 1/6`。
- 高度图色号来自 `TerrainPalette.colorIndex`（`sandbox/TerrainPalette.java:86-107`）；服务端 `far/SandboxHeightmapSender.java:493-495` 调 `TerrainPalette.colorIndex(top+1, seaLevel, patchNoise(x,z))`。
- 服务端没有自建种树；沙盘维度 `data/worldbox/dimension/sandbox.json` 固定 `minecraft:plains`，真实树只来自原版 `trees_plains`（`count` 权重 `{0:19,1:1}`，约每 20 区块 1 棵）。1024² 期望约 205 棵，旧客户端日志读数 `69972` 棵树四边形 / `9377` 个树点（历史运行日志），约高 45 倍且与树真实位置无关。

## 改法

服务端登记真实树干列，客户端只画表里的树点；不自建种树、不改 biome、不覆盖原版树。

- `src/main/java/com/yumo233/worldbox/sandbox/SandboxTreeIndex.java:33-189`：区块加载后排队（`:46`），tick 中每轮最多 64 区块等 `ChunkStatus.FULL` 扫描（`:61`）；`columnHasTree` `:163` 从 `WORLD_SURFACE` 向下 24 格找 `BlockTags.LOGS` 并核 ±2 / dy -2..5 的 `BlockTags.LEAVES`；扫完增量广播 `send` `:123`，新玩家进服 `sendAll` `:96` 发整表。
- `src/main/java/com/yumo233/worldbox/net/TreeSitesPayload.java`、`net/TreeSitesInbox.java`、`far/WorldBoxNetwork.java:35,51,85-87`：新增 `worldbox:tree_sites` 包（协议版本 `"6"`），载荷是`(reset, chunkX, chunkZ, sites)`的**区块整替**——扫完一个区块就把该区块的完整结果发出去，空结果也发；客户端收到 `reset=false` 时先删该区块旧站点再写入，砍树因此能同步消失。
- `src/main/java/com/yumo233/worldbox/sandbox/SandboxChunkManager.java:120-193`：棋盘内区块全部登记扫树，不限于边缘镶边；`reset()` 同步清树表。方块被拆（`BlockEvent.BreakEvent`，木头/树叶）只登记脏区块，主线程 tick 里连同四邻排队重扫。
- `src/main/java/com/yumo233/worldbox/sandbox/SandboxTreeIndex.java:75-82`：扫之前先 `hasChunk` 判在不在内存里，没加载的跳过（`getChunk` 会同步生成加载，拆城时会把上千个邻区块硬拉进来卡死主线程）。
- `src/main/java/com/yumo233/worldbox/client/render/TreeSiteStore.java`：客户端按 `reset` 重建位置表并递增 `version`。
- `src/main/java/com/yumo233/worldbox/client/render/FarSpriteRenderer.java:346,577-639`：`frame` 开头 `TreeSiteStore.poll()`，`updateTrees` 按版本重建，遍历真实树点坐标出四边形 / DOT 树点；不再按调色板哈希撒树。
- `src/main/java/com/yumo233/worldbox/sandbox/TreeRegions.java:11-97`：按高度图色号选 forest / open / city 三个 160×160 取样窗。
- `src/main/java/com/yumo233/worldbox/command/TreeCommands.java:60,83,100`：`/worldbox trees region|count|total`；`client/ViewCommands.java:135-152`：`/worldbox view trees count`。读数分别落日志 `[trees-region]`、`[trees-real]`、`[trees-index]`、`[trees-sprite]`。
- 门禁与场景：`tools/item332_gate.py`、`tools/item332_fixture.py`、`ci/visual/scenario/worldbox/item332.sh`、`ci/visual/scenario/worldbox/item332-gate.sh`。

## 审查整改（PR #152 九条线程 + 二轮八条）

PR #152 共 17 条 review 线程，现已全部 resolved=true。下面九条是首轮整理的整改，再往下是二轮八条（首轮漏掉的 5 条 + 二轮随整改新引出的 3 条）：

九条 review 线程都落在同一批缺口上，改动按「同一事实一处定义」收敛：

- **树变更失效**：原来只在区块加载时排队，树在区块常驻期间被砍/烧/拆掉，站点留在索引里，`sendAll` 还会再发一遍旧站点。现在监听 `BlockEvent.BreakEvent`（木头/树叶）登记脏区块，主线程 tick 连同四邻重扫。
- **删除传播**：载荷从「只发新增的坐标」改成「区块整替」，空结果也发；`TreeSiteStore` 收到 `reset=false` 先删该区块旧站点。协议版本随之升到 `"6"`（旧客户端会被 NeoForge 的版本校验挡在门外，不会半通半不通）。
- **跨区块叶子判定**：`isLeafAt` 按 `x>>4` / `z>>4` 找到拥有该叶子的区块再读，未加载算无叶；`countIn` 用 `topLog` 取锚点，和索引扫描同一套锚点。
- **扫描矩形限界**：`TreeCommands.count` 加 `MAX_SCAN_COLUMNS = 65536`，归一化后越界 `sendFailure` 返回 0。
- **城市排除**：`TreeRegions` 改成东/西/南/北四个候选，每个先 clamp 进棋盘再 `nearCity` 复核。
- **sprites 读数口径**：`ViewCommands.trees()` 改用 `FarSpriteRenderer.builtTreeCountIn(...)` —— 表里有几个站点不等于屏幕上真画出来几个，网格没重建完/被视锥裁掉时两者会分叉；日志新增 `mesh_ready`。
- **棋盘尺寸**：`treesAll` 取 `FarTerrainClient.boardSize()`，≤0 时回退 `SandboxParams.get().size()`，不写死 1024。
- **门禁严格解析**：`tools/item332_gate.py` 用 `_ints()` 强解，缺任一字段该行按缺失判红；新增 `mesh_ready != 1` 判红（避免「树没画出来但读数碰巧对得上」）。

**一次走错的弯路（已回退）**：先用「扫描结果和旧索引不同就补扫一次」推断失效，结果 `BY_CHUNK` 首扫为空，任何区块第一次扫都判成「变了」，等于全盘扫两遍；同时脏区块的四邻里有大量未加载区块，`getChunk` 会把它们同步生成加载，拆一座城瞬间拉进上千区块，1024 盘 GameTest 被 20 分钟上限掐掉（run 49595762573，线程栈卡在 `ServerChunkCache.getChunk`）。改成只听真实事件 + `hasChunk` 预判后正常（run 49604992742）。

门禁自测（`python tools/item332_gate.py --selftest`，退出码 0）：legacy 判红、fixed 判绿，与上方读数一致。

### 首轮剩 5 条（首轮整改漏掉）

- **`treeMeshReady` 不看着色器**：原来只判 `!disabled() && lastTreeQuads > 0`。着色器编译失败时 `frame()` 在 `!ready` 分支直接返回不画，上一帧留下的 quad 数还是正的，`mesh_ready` 照样报 1，门禁会在「树压根没上屏」时判绿。改为新增 `lastFrameDrewTrees`：每条提前返回的路径（着色器不可用、quad 全空）都清掉，真正 draw 完才置位（`TREES.quads > 0 || TREE_DOTS.count > 0`，DOT 档退成点也算画上了），就绪判定连 `SpriteShaders.shader() != null` 一起看。见 `FarSpriteRenderer.java:673`。
- **索引扩散到未加载区块**：脏区块冲刷现在只排**已加载**的邻区块（`SandboxChunkManager.java:178-205`）；区块首次进表时只刷新「已加载且已在表里」的邻区块（`refreshIndexedNeighbors`，`SandboxTreeIndex.java:119-153`）。碰未加载的会被 `getChunk` 硬拉进内存，碰未索引的会让索引一圈圈往外扩，每圈都拖着一次区块加载。
- **未 FULL 区块每 tick 反复 `getChunk`**：配额原本只让扫成功的区块占，一堆还没升到 FULL 的区块会被每 tick 重新请求。改为配额按「本 tick 处理过的区块数」算，跳过的和重新排队的都占（`SandboxTreeIndex.java:72-82`）。
- **门禁保留前一条好行**：同一区先来一条完整行、后跟一条缺字段的坏行时，只丢坏行会让 evaluate 拿着前一条照样判绿，坏行等于没看见。现在 `parse()` 把坏行记进 `broken`，`evaluate()` 直接判红；自测加了「坏行盖住好行」用例（`tools/item332_gate.py`，`--selftest` 退出码 0，broken 段 verdict=FAIL）。
- **报告版本与 sprites 口径**：报告补上那次视觉运行用的是 `59cd6227`、门禁是当时的版本（旧读数没有 `mesh_ready`，不能直接喂现在的门禁）；并写清 `sprites` 是**树网格里的站点数**、不查视锥，能证明「画的就是真树」但不能证明「树在画面上」。

### 二轮新引出的 3 条

- **最远段跳过 `frame()` 时标志残留**：`Band.FAR` 下 `PixelBand.spritesVisible` 为假，`SandboxPixelRenderer` 走不画精灵的分支，`FarSpriteRenderer.frame` 压根没被调用，`frame()` 里那些清标志的路径全都走不到，`lastFrameDrewTrees` 一直停在上一帧的 true。新增 `FarSpriteRenderer.markTreeFrameSkipped()`，由调用方在不画精灵的分支里显式清掉（`SandboxPixelRenderer.java:353`）。FAR 档不画精灵的行为不变。
- **区块重载不刷新邻区块**：`BY_CHUNK` 的条目在区块卸载时是留着的（重进视野不用重扫），所以 B 重载时 `firstIndex` 是 false，A 当初扫描时 B 不在内存、那片叶子没算上，A 的真树就永久缺席。新增 `LOAD_QUEUED` 单独记录「加载触发的扫描」（只有 `ChunkEvent.Load` 调的 `queueChunk(..., fromLoad=true)` 会打标记），扫完照样走 `refreshIndexedNeighbors`；被刷新的邻区块是普通排队、不进 `LOAD_QUEUED`，刷新链不会顺着传下去跑遍全盘；没扫成的区块连标记一起丢掉，等真加载时重新打（`SandboxTreeIndex.java:49,60-70,110-116`）。
- **对角邻区块漏排**：找叶子是 `leavesNear` 在 x/z 上各搜 ±2 格，所以对角区块里的叶子同样能决定本区块某列算不算树。`refreshIndexedNeighbors` 和 `flushDirtyTreeChunks` 原来只排上下左右，都改成八邻（含自身 0,0）。已加载/已索引的保护条件不变。

## 判据与本地自测

判据常量在 `tools/item332_gate.py`：三个取样区都有 region / real / sprite 读数且矩形一致；每区 `abs(sprites - trunks) / max(1, trunks) <= 0.10`；open 区 `sprites <= max(5, 0.5 * forest sprites)`；缺行或解析失败判红。

自测夹具复刻改前客户端判定链（`TerrainPalette.colorIndex` + `SpriteMath.treeAt` 固定盐 / 1/6）并配合成高度场，真实树按原版平原密度 1/5000 格确定性生成；legacy 模式用旧算法出树点数，fixed 模式令客户端精灵数等于真实树干列数。原始输出（`python tools/item332_gate.py --selftest`，退出码 0）：

```text
== selftest legacy（期望 FAIL）==
PASS forest: 三个读数矩形一致 x0/z0/x1/z1
FAIL forest: sprites=3341 trunks=4 相对误差=834.2500（要求 <= 0.10）
PASS open: 三个读数矩形一致 x0/z0/x1/z1
FAIL open: sprites=1826 trunks=3 相对误差=607.6667（要求 <= 0.10）
PASS city: 三个读数矩形一致 x0/z0/x1/z1
FAIL city: sprites=2852 trunks=4 相对误差=712.0000（要求 <= 0.10）
FAIL open 稀疏：sprites=1826 <= 1670（森林区 3341 的 50%，至少 5）
verdict=FAIL
== selftest fixed（期望 PASS）==
PASS forest: 三个读数矩形一致 x0/z0/x1/z1
PASS forest: sprites=4 trunks=4 相对误差=0.0000（要求 <= 0.10）
PASS open: 三个读数矩形一致 x0/z0/x1/z1
PASS open: sprites=3 trunks=3 相对误差=0.0000（要求 <= 0.10）
PASS city: 三个读数矩形一致 x0/z0/x1/z1
PASS city: sprites=4 trunks=4 相对误差=0.0000（要求 <= 0.10）
PASS open 稀疏：sprites=3 <= 5（森林区 4 的 50%，至少 5）
verdict=PASS
```

## 云端实测读数与门禁

场景 `worldbox/item332`（种子 20261206，`gh workflow run visual.yml --ref YuMo-233/item332-fartree -f scene=worldbox/item332 -f seed=20261206 -f scaffold_ref=visual-v4 -f gate_script=ci/visual/scenario/worldbox/item332-gate.sh -f timeout_minutes=45`）原始读数：

```text
[worldbox] [trees-region] kind=forest x0=488 z0=488 x1=647 z1=647 window=160
[worldbox] [trees-region] kind=open x0=8 z0=200 x1=167 z1=359 window=160
[worldbox] [trees-region] kind=city x0=552 z0=688 x1=711 z1=847 window=160
[worldbox] [trees-real] tag=forest x0=488 z0=488 x1=647 z1=647 trunks=31 logs=66 leaves=867
[worldbox] [trees-sprite] tag=forest x0=488 z0=488 x1=647 z1=647 sprites=32 sites=158 version=22
[worldbox] [trees-real] tag=open x0=8 z0=200 x1=167 z1=359 trunks=2 logs=8 leaves=121
[worldbox] [trees-sprite] tag=open x0=8 z0=200 x1=167 z1=359 sprites=2 sites=192 version=37
[worldbox] [trees-real] tag=city x0=552 z0=688 x1=711 z1=847 trunks=4 logs=19 leaves=239
[worldbox] [trees-sprite] tag=city x0=552 z0=688 x1=711 z1=847 sprites=4 sites=263 version=76
[worldbox] [trees-index] tag=all sites=263 chunks=2092
[worldbox] [trees-sprite] tag=all x0=0 z0=0 x1=1023 z1=1023 sprites=263 sites=263 version=76
```

门禁原始输出（`[trees-sprite]` 行来自客户端 Chat / ViewCommands，`[trees-real]` / `[trees-index]` 来自服务端日志）：

```text
== Item 332 判据：读 /home/runner/work/worldbox/worldbox/ci-visual-out/worldbox/item332/item332-readings.txt ==
PASS forest: 三个读数矩形一致 x0/z0/x1/z1
PASS forest: sprites=32 trunks=31 相对误差=0.0323（要求 <= 0.10）
PASS open: 三个读数矩形一致 x0/z0/x1/z1
PASS open: sprites=2 trunks=2 相对误差=0.0000（要求 <= 0.10）
PASS city: 三个读数矩形一致 x0/z0/x1/z1
PASS city: sprites=4 trunks=4 相对误差=0.0000（要求 <= 0.10）
PASS open 稀疏：sprites=2 <= 16（森林区 32 的 50%，至少 5）
verdict=PASS
gate_exit=0
```

补充：客户端实际渲染重建日志 `像素精灵：树网格重建（真实树点 241→263 棵 / 城 3 座）`，最终表内 263 棵与已扫描 2092 个区块服务端表 263 棵一致；森林区读数 32 vs 31 差 1 在 10% 容差内，总表与客户端全盘计数完全一致。截图只存盘于云端产物 `ci-visual-out/worldbox/item332/shots`，报告不贴图。

**sprites 这个读数的准确含义**：它是**树网格里摆进去的树干站点数**（`FarSpriteRenderer.builtTreeCountIn` 遍历已建好的网格顶点），**不是屏幕上的可见树数** —— 它不查视锥，树被近景剔除或出了画面照样算数；`mesh_ready` 也只回答「树网格这一帧有没有真的画上屏」（含着色器是否可用），不回答「树在不在画面中央」。所以这组读数能证明「精灵层画的就是世界里真有的树」，不能单独证明「树上到了屏幕某处」—— 画面部分靠云端截图人工过眼。
