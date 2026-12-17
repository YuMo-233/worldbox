# Item 372 P2：建城网格浮现 + 建筑拔起 + 旗帜摆动

## 结论

- 三件都落在「纯视觉插值」层：服务端只读 `CityBuilder` 账本推一份小快照，客户端按时间演，**不改铺块节奏、不碰 `tickBudgetMillis`、不改 sim 逻辑**。
- 旧模拟/建造数据直接读：`CityBuilder.growthReport(server)` 只读 `rec.plan` / `rec.placed`（`placed` 是已铺记录表，不是队列），编码成 `BuildGrowth.Report`，走 `worldbox:build_growth` 包。
- 画面：`BuildGrowthLayer` 在 `AFTER_LEVEL` 用 `FarGeometry + VanillaMeshUploader + RenderType.debugQuads()` 画覆盖层，顺序 网格 → 道路 → 围墙 → 房屋 → 旗。
- 旗帜摆动是新的 core shader `worldbox:banner`（`BannerShaders` 照 `SpriteShaders` 范式注册）：`UV0.x` 当摆动权重，`GameTime` 驱动，旗杆端不动。

## 客户端时间线（固定常量，见 `BuildGrowthClient`）

| 阶段 | 起点 | 时长 | 说明 |
|---|---|---|---|
| 落城网格 | 0 ms | 2600 ms 由内向外显形，再留 9500 ms 淡出 2500 ms | 步长 8 格贴地细条 |
| 道路 | 1800 ms | 追 1200 ms 常数 ≈ 4.7 s 到满 | 2×2 地块块 |
| 围墙 | 3800 ms | 追 1400 ms 常数 | 方环从西北角顺时针，段高随进度 |
| 房屋 | 5600 ms | 逐栋追各自已铺占比 | 从 floorY 往上长 |

真实建城（tier2，几百~几千格）在云端 1~2 秒铺完，画面顺序靠客户端时间线保证「看得清」。

## 判据读数（日志一行，可机读）

`[worldbox] build-growth 判据 城#N 已铺=a/b 帧龄=..ms 显示网格=.. 显示道路=.. 显示围墙=.. 显示房屋=.. 目标道路=.. 目标围墙=.. 目标房屋=..`

每 ~350 ms 打一条（`BuildGrowthClient.maybeLog`）。

## 验收入口

```
gh workflow run visual.yml -f scene=worldbox/build-grow \
  -f gate_script=ci/visual/scenario/worldbox/build-grow-gate.sh -f seed=20261217
gh workflow run visual.yml -f scene=worldbox/game-test-512 -f gate_script=... (云 game-test 两档)
```

- 场景：`ci/visual/scenario/worldbox/build-grow.sh` → `tools/build_grow_scene.py`（新建世界 → setup three → `sim city found x z polity 150` → 近景机位连拍到生长完成：最多 30 s，读数出现「已铺=总量 且 显示房屋≥0.99」再补 1.5 s 收尾，图只落盘）。上限 30 s 是给重规划丢旧队列后等下一轮对账补铺留的时间（实测城#4 曾停在 1768/2984 约 9 秒才补齐）。
- 判据：`build-grow-gate.py` 逐帧解析客户端读数，明确打印：网格起势/完整帧、中间帧、起势顺序（网格<道路<围墙<房屋）、各分项长满帧、生长完成帧（已铺=总量 且 房屋显示满），另附 `build status` 账本行。
- 新 GameTest：`CityBuildGameTest.city_build_total_matches_status_ledger`（cloud 512 / 1024 两档都跑）——铺完 tier2 城后断言：队列清零、单 tick ≤ 6000、已规划总量 ≥ 本城规划、本城等式 `已铺 + 让出 + 失败 == 规划 + 双格植物伙伴格`、生长快照逐城规划合计 == `build status` 已规划总量、快照座数 ∈ [1, 跟踪城数]、快照逐城已铺合计 ≥ 本城已铺。世界逐格对账只打读数不做断言（别的城重规划/重力/植物更新会让已铺格变化，硬断言会假红）。两个坑：① 双格植物（`rememberPlantPartner`）会往 `rec.placed` 多记一条伙伴格，这些格不在 `plan.blockCount()` 里（512 档曾差 40 格）；② 账本里刚登记、还没轮到对账的城 `plan` 为空，不进生长快照，所以座数只能断言 ≤ 跟踪城数（1024 档曾 3 ≠ 4 假红）。

## 已知取舍

- 网格半径用 `CityLayout.buildRadius(tier)` 上限 160 格，步长 8 格；向外按切比雪夫半径显形，分界是方块条而非逐格。
- 旗帜四角插在最外一圈围墙角上（无墙城插在城心外 7 格），高度 3.2 格、旗面 1.8×1.86 格。
- 推送节流：`pushGrowth` 忙时挂 `growthPending`，闲下来补推最后一帧「铺完」快照——不然 3 tick 节流会把末帧吃掉，客户端读数一直停在「已铺 1590/2984」。
- 场景只认日志成功行（`sim city found: 建城成功：#N … @x,z`）：命令被拒只回玩家聊天，进不了日志。

## 验收读数（云端 visual.yml run 50007664086，分支头 6c49dc75）

- 新城：`建城成功：#4 苍岭镇6 国1 @751,296 人口150 等级2`（tier2，有围墙）；拍 104 帧。
- 判据[1] 网格显形：帧 21（显示网格=0.139）→ 帧 33（显示网格=1.000）；判据[3] 起势顺序 网格→道路→围墙→房屋 = 帧 21 / 30 / 39 / 50。
- 判据[5] 道路长满帧 98（0.982）；判据[6] 围墙长满帧 104（0.984）；判据[7] 房屋冒顶帧 95（0.983）；判据[8] 生长完成帧 95（已铺=2984/2984）；判据[9] 末帧 已铺=2984/2984；判据[10] 目标围墙=1.000。
- 门禁结论：【通过】网格浮现→道路→围墙→房屋 顺序与完成帧全部可读。
- 同一分支头的 `Build & GameTest`：build 过、game-test 512 过（8m52s）、game-test 1024 过（37m19s），run 49999526480（头 8a165c15，Java 与此头一致）。
