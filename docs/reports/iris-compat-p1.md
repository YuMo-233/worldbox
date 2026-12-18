# Item 384 P1：Iris 光影兼容实现报告

日期：2026-12-18。范围：Plan A（光影在用时自绘层退回原版渲染），不含 P2 的「把远景接入 Iris 管线」与 P3 本机实拍验收。

## 1. 做了什么

| 文件 | 守卫位置（当前行号） | 光影启用时的行为 |
| --- | --- | --- |
| `src/main/java/com/yumo233/worldbox/client/IrisCompat.java` | `active()` / `refresh()` / `noteTerrainPassThrough()` | `ModList.get().isLoaded("iris")` 守卫 + `IrisApi.getInstance().isShaderPackInUse()`；`ClientTickEvent.Post` 每 20 tick 刷新；所有探测异常（含 `Throwable`）回落 false；状态变化打 `[iris-compat] irisLoaded=... shaderPackInUse=... active=...`；地形放行首次与每 2000 次打 `[iris-compat] terrain pass-through layers=...` |
| `src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java` | `disabled()` line 77 | 返回 true → 像素风路径退回旧直画路径；后续自绘层由各自守卫挡掉 |
| `src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java` | `draw()` line 477、`drawMeshesWith()` line 532 | 不画远景网格 / 海面 / 棋盘地形（`drawMeshes` / `drawBoardTerrain` / `drawOceanOnly` 都汇聚到 `drawMeshesWith`） |
| `src/main/java/com/yumo233/worldbox/client/render/FarSpriteRenderer.java` | `frame(...)` line 357 | 不画精灵；`lastFrameDrewTrees=false`、`FarDebugStats.spriteHasMesh=false`，避免残留旧画面 |
| `src/main/java/com/yumo233/worldbox/client/render/ResidentRenderer.java` | `frame(...)` line 503 | 只挡中档纸片层 `drawBillboards`；原版实体 / 近景模型照常更新与渲染 |
| `src/main/java/com/yumo233/worldbox/client/render/BuildGrowthLayer.java` | `onRenderLevelStage(...)` line 66 | 不画生长动画；若沙盘 / 几何 / 旗帜有残留，释放 geometry / banners 并 `BuildGrowthClient.reset()` |
| `src/main/java/com/yumo233/worldbox/client/pixel/PixelDotLayer.java` | `render(...)` line 62 | 返回 `Result.EMPTY`，居民 / 城市点不画 |
| `src/main/java/com/yumo233/worldbox/client/render/ViewTransition.java` | `onLevelChanging` line 111、`beginView` line 146、`onFrameEnd` line 170、`draw` line 307 | 不捕获旧帧、不起过渡状态机；已在跑的过渡用 `end("Iris 兼容模式")` 收掉，下一遍不画全屏 fade shader |
| `src/main/java/com/yumo233/worldbox/mixin/LevelRendererMixin.java` | `renderSectionLayer` HEAD line 39，留痕 line 41 | 放行原版地形层（不 cancel），`HIDE_REAL_BLOCKS` 在该分支不生效；地形层调用 `noteTerrainPassThrough()`。注意总开关 `ViewState.MIXIN_ENABLED` 仍先判 |
| `build.gradle` | `compileOnly "maven.modrinth:iris:1.8.14-beta.1+1.21.1-neoforge"` | 仅编译期 API，运行期不硬依赖 Iris |

行为总结：光影包在用时，本模组不画远景 LOD / 像素 / 过渡 / 自绘精灵 / 纸片 / 点 / 生长动画，沙盘俯瞰放行原版方块地形交给 Iris 受光与投影；关掉光影包后下一次 20 tick 刷新即恢复，不需要重启。`allowUnknownShaders` 不参与本方案。

## 2. 单测

`src/test/java/com/yumo233/worldbox/client/IrisCompatTest.java`（纯 JUnit，不加载 Minecraft / NeoForge / Iris）：

- 未装 Iris：不调用 pack API，`active() == false`；
- `isShaderPackInUse()` 抛 `RuntimeException` / `NoClassDefFoundError`：回落 `false`；
- pack 返回 true：`active() == true`；
- 缓存：20 tick 内不重查探针，到点才刷新；
- 源码钉死 `ModList` / `IrisApi` / `catch (Throwable)` / 日志关键字，以及 `LevelRendererMixin` 调 `IrisCompat.noteTerrainPassThrough()`。

本机零 JVM：上述单测与三档 game-test 均由云端 CI 执行，本地未跑 gradle / compile / test / game-test。

## 3. 云端 visual 链路

新增：

- `ci/visual/scenario/worldbox/prep-iris.sh`：在 `prep-yumoai.sh` 基础上把 Iris jar 放进 `$VB_RUN_DIR/mods`，把 MakeUp zip 放进 `$VB_RUN_DIR/shaderpacks`，写 `config/iris.properties`（`enableShaders=true`、`shaderPack=MakeUp-UltraFast-9.6b.zip`，不写 `allowUnknownShaders`），并把 `run/options.txt` 的 `renderDistance` 提到 20、`simulationDistance` 保持 12。
- `tools/iris_scene.py`：等客户端 → 新建 `iris-compat` 世界（seed 20261218）→ `worldbox enter` / `setup go` / 冻结模拟、时间、天气、清 HUD 与面板 → 等 `[iris-compat] ... active=true` → 拍 `iris-overview.png`（Y=230 俯瞰，靠 `renderDistance:20` 保证中心地面落在原版区块与雾内）与 `iris-near.png`（Y=120 近景）→ 写 `readings.json`（含日志证据与两张图统计）。俯瞰等待从 12s 提到 20s，近景从 10s 提到 12s。
- `ci/visual/scenario/worldbox/iris.sh`：调 `tools/iris_scene.py`，输出 `scene-run.txt` / `timing.txt`。
- `ci/visual/scenario/worldbox/iris-gate.sh` + `iris_gate.py`：判据 —— 日志有 `[iris-compat] ... active=true`、有 `Using shaderpack: ... MakeUp`、有 `terrain pass-through`、无 `Failed to create shader rendering pipeline` / `disabling shaders` / 崩溃标记；两张图存在且 `non_black >= 0.5`、`mean_lum >= 20`（与 far-tint-gate 同口径）；再加语义判据：overview 必须真的看见地形（`terrain_frac >= 0.15`、`edge_density >= 0.02`、`terrain_lum_std >= 10`），near 必须有可测出的明暗/阴影对比（`terrain_frac >= 0.15`、`edge_density >= 0.03`、`shadow_frac >= 0.03`、`bright_frac >= 0.02`）；输出 `iris-gate.txt` 与 `verdict=PASS/FAIL`。

调用参数与最终结果：

```
gh workflow run visual.yml --ref feat/item384-iris-compat \
  -f scene=worldbox/iris \
  -f prep_script=ci/visual/scenario/worldbox/prep-iris.sh \
  -f gate_script=ci/visual/scenario/worldbox/iris-gate.sh \
  -f timeout_minutes=90
```

- Iris visual：run [50355472246](https://github.com/YuMo-233/worldbox/actions/runs/50355472246)，artifact `visual-worldbox-900`，`verdict=PASS`。
- far-tint 回归：run [50355479053](https://github.com/YuMo-233/worldbox/actions/runs/50355479053)，artifact `visual-worldbox-901`，`success`。
- Build & GameTest：run [50355482912](https://github.com/YuMo-233/worldbox/actions/runs/50355482912)，`build` / `game-test (sandbox=512)` / `game-test (sandbox=1024)` 三 job 全绿。

产物路径（云端 artifact）：`visual-worldbox-900/worldbox/iris/shots/iris-overview.png`、`visual-worldbox-900/worldbox/iris/shots/iris-near.png`、`visual-worldbox-900/worldbox/iris/readings.json`、`visual-worldbox-900/worldbox/iris/iris-gate.txt`。

## 4. 已知边界

- Plan A 只保证「光影能看、不崩、有原版地形 / 实体受光」；光影下不再有自有 LOD / 像素风 / 精灵层，也没有自绘几何的阴影。P2 未做。
- CI 仅用 MakeUp-UltraFast-9.6b（LGPL-3.0）做 llvmpipe 结构烟测；其他光影包 / 真实显卡观感需本机另行验收。
- jar 与 zip 不入库：prep 脚本在云端运行时从 Modrinth CDN 下载；`allowUnknownShaders` 未启用。
- 本 PR 仅开分支提交，**不合并**；由监工在 CI 绿后合并。

## 5. 返工后的云端读数

- 俯瞰图 `visual-worldbox-900/worldbox/iris/shots/iris-overview.png`：854×480，`non_black=0.9875`，`mean_lum=124.51`；语义读数 `terrain_frac=0.3211`、`edge_density=0.0251`、`terrain_lum_std=15.95`。Y=230 机位 + `renderDistance:20` 后，中心地面距相机约 160 格，落在 20×16=320 格渲染半径与约 240 格雾起始之内。
- 近景图 `visual-worldbox-900/worldbox/iris/shots/iris-near.png`：854×480，`non_black=0.9909`，`mean_lum=98.64`；语义读数 `terrain_frac=0.9244`、`edge_density=0.1299`、`terrain_lum_std=28.78`、`shadow_frac=0.0920`、`bright_frac=0.0521`。光影下的明暗/阴影区域可测出。
- 旧空图对照：上一版 `iris-overview.png` 虽然 `non_black=0.9897`、`mean_lum=132.16`，但 `terrain_frac=0.0151`、`edge_density=0.0116`，新语义判据直接 FAIL；新图同一判据 PASS。
- 近景右侧纯黑斜带：旧图 `lum<5` 最大连通块 3558 px，bbox x657-833、y84-198；最终图同阈值最大连通块仅 142 px，bbox x371-393、y238-260。黑带随 `renderDistance` 12→20 消失，定性为视野边缘区块覆盖不足的空带，不是 MakeUp 阴影痤疮。
- Plan A 远景边界：光影在用时本模组不画自有远景 LOD，俯瞰能看到多远受原版 `renderDistance` 与雾约束；本次用 Y=230 + `renderDistance:20` 覆盖中心沙盘，更高机位或更大地形仍会进入雾/天空。
