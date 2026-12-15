# Item 332 远景树精灵货不对版

- 分支：`YuMo-233/item332-fartree`
- PR：https://github.com/YuMo-233/worldbox/pull/152
- head：`59cd6227b7146daad942f4bc47329922a0fa4730`（首提交 `72cb4dbf`，补括号修复 `59cd6227`）
- 构建 / GameTest：`gh run view 49579288715` → build success，game-test success（512 / 1024 两档均通过）
- 云端视觉：`gh run view 49581281010` → success，`verdict=PASS`，`gate_exit=0`

## 根因

改前客户端远景树精灵完全由高度图调色板 + 固定盐哈希生成，世界数据里没有对应真实树：

- `src/main/java/com/yumo233/worldbox/client/render/FarSpriteRenderer.java` 改前 `updateTrees`（`a2a2ba42` L575-646）：逐格扫高度图，先排除城禁区，再调 `SpriteMath.treeAt(SpriteMath.TREE_SALT, x, z, color)` 决定是否出树，DOT 档再按 8×8 去重。
- `src/main/java/com/yumo233/worldbox/client/sprite/SpriteMath.java:21,23`：`TREE_SALT` 固定、`TREE_CHANCE = 1/6`；`treeAt` `:521-523` 只认 `FOREST` 且 `hash01 < 1/6`。
- 高度图色号来自 `TerrainPalette.colorIndex`（`sandbox/TerrainPalette.java:86-107`）；服务端 `far/SandboxHeightmapSender.java:493-495` 调 `TerrainPalette.colorIndex(top+1, seaLevel, patchNoise(x,z))`。
- 服务端没有自建种树；沙盘维度 `data/worldbox/dimension/sandbox.json` 固定 `minecraft:plains`，真实树只来自原版 `trees_plains`（`count` 权重 `{0:19,1:1}`，约每 20 区块 1 棵）。1024² 期望约 205 棵，旧客户端日志读数 `69972` 棵树四边形 / `9377` 个树点（历史运行日志），约高 45 倍且与树真实位置无关。

## 改法

服务端登记真实树干列，客户端只画表里的树点；不自建种树、不改 biome、不覆盖原版树。

- `src/main/java/com/yumo233/worldbox/sandbox/SandboxTreeIndex.java:33-189`：区块加载后排队（`:46`），tick 中每轮最多 64 区块等 `ChunkStatus.FULL` 扫描（`:61`）；`columnHasTree` `:163` 从 `WORLD_SURFACE` 向下 24 格找 `BlockTags.LOGS` 并核 ±2 / dy -2..5 的 `BlockTags.LEAVES`；扫完增量广播 `send` `:123`，新玩家进服 `sendAll` `:96` 发整表。
- `src/main/java/com/yumo233/worldbox/net/TreeSitesPayload.java`、`net/TreeSitesInbox.java`、`far/WorldBoxNetwork.java:35,51,85-87`：新增 `worldbox:tree_sites` 包（协议版本 `"5"`），主线程交给入站队列。
- `src/main/java/com/yumo233/worldbox/sandbox/SandboxChunkManager.java:121-151`：棋盘内区块全部登记扫树，不限于边缘镶边；`reset()` 同步清树表。
- `src/main/java/com/yumo233/worldbox/client/render/TreeSiteStore.java`：客户端按 `reset` 重建位置表并递增 `version`。
- `src/main/java/com/yumo233/worldbox/client/render/FarSpriteRenderer.java:346,577-639`：`frame` 开头 `TreeSiteStore.poll()`，`updateTrees` 按版本重建，遍历真实树点坐标出四边形 / DOT 树点；不再按调色板哈希撒树。
- `src/main/java/com/yumo233/worldbox/sandbox/TreeRegions.java:11-97`：按高度图色号选 forest / open / city 三个 160×160 取样窗。
- `src/main/java/com/yumo233/worldbox/command/TreeCommands.java:60,83,100`：`/worldbox trees region|count|total`；`client/ViewCommands.java:135-152`：`/worldbox view trees count`。读数分别落日志 `[trees-region]`、`[trees-real]`、`[trees-index]`、`[trees-sprite]`。
- 门禁与场景：`tools/item332_gate.py`、`tools/item332_fixture.py`、`ci/visual/scenario/worldbox/item332.sh`、`ci/visual/scenario/worldbox/item332-gate.sh`。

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
