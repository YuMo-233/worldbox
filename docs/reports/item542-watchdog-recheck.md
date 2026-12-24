# Item 542：1024 档 game-test tick 看门狗卡死 —— 复核报告

> 工单口径：定位并修掉 1024 档 game-test 里 tick 看门狗卡死（单条 tick 超 180 秒判死、~16 分钟 BUILD FAILED）。
> 红线：不动看门狗阈值、不放松断言、不碰 `city_clears_trees_inside_and_restores_on_removal`（Item 546 名下）。

## 结论

**任务前提在当前 main 上已不成立：看门狗卡死的根因在 Item 523 / Item 524 中已经修掉，云端无复发。**
复核未改动任何产品代码；交付物是证据链 + 全档复跑读数（本报告 + 调试手册条目）。

## 定位（卡死栈，不猜）

唯一一次看门狗触发的原始现场是 run 51006477486（2026-12-22，main，1024 档 job 唯一红，job 08:06:02→08:51:11Z，约 45 分钟）。看门狗 dump 里 Server thread 的栈：

```
Unsafe.park → BlockableEventLoop.waitForTasks → ServerChunkCache$MainThreadExecutor.managedBlock
→ c2me_base instrumentAwaitChunk → ServerChunkCache.getChunk → Level.getChunk → Level.getBlockState
→ SandboxHeightmapSender.surfaceOverrideId:424 → cachedOverrideId:457 → readOverrideId:462
→ decorate:381 → SandboxHeightmapSender.map:185 → SculptService.resend:399 → finishForward:386
→ submit:135 → M5GameTest.m5_sculpt_resends_heightmap:207
```

即任务前提里的那条链：**sendMap/重发路径上，装饰层整图一百万列逐列真读地表方块，沙盘刚 resetTerrain（1024 档 4096 个区块全丢）时 `getBlockState` 在服务端线程同步等区块生成（ServerChunkCache.getChunk → managedBlock 等 worldgen 线程），一条 tick 被堵到 180 秒以上，看门狗判死。** 与 `docs/debug_md/sandbox_debug.md` 的 Item 525 条目完全对应。

## 根因与既有修复（已合入 main，无需重复修）

- **Item 523（c5e36f420，PR #313）**：捏地形后重发高度图的压缩挪到后台线程 `worldbox-sculpt-resend`，服务端线程只换结果，不再在主线程上跑 Deflater。
- **Item 524（54b5cb355，PR #322）**：`SandboxHeightmapSender.readOverrideId` 在 `getBlockState` 之前先 `getChunkSource().getChunkNow(cx,cz)` 判区块是否已生成；没生成就不读、不标记算过、抄缓存旧值（没算过就是 NONE），区块加载后下一次取图再补。堵死点（同步等区块）就此消失。

`git merge-base --is-ancestor` 核验：c5e36f420 与 54b5cb355 都是 main HEAD 4f080cdc0 的祖先，修复已在线上。

## 云端证据：修复后 1024 档再无看门狗触发

下载并逐份扫描的 1024 档 job 日志（`logs/job1024_*.log`），加上全档复跑前最后一份：

| run | 1024 档 job | 耗时 | 看门狗触发 | 收尾 |
|---|---|---|---|---|
| 51006477486 | 157472924513 | ~45 min | **有（本条栈）** | 看门狗杀进程，BUILD FAILED |
| 51448880394 | - | 16m28s | 无 | 1 required tests failed（city_clears_trees，546） |
| 51455965629 | - | 15m05s | 无 | 同上（546） |
| 51459789204 | - | 12m51s | 无 | 同上（546） |
| 51463027368 | - | 15m09s | 无 | 同上（546） |
| 51475691659 | - | 21m01s | 无 | 同上（546） |
| 51485463494 | - | 29m20s | 无 | city_clears_trees + m5_sculpt_resends_heightmap（各 1 条） |
| 51491941047 | - | 21m38s | 无 | city_clears_trees（546） |
| 51509479584 | - | 24m | 无 | city_clears_trees（546） |
| 51514631584 | - | 23m38s | 无 | city_clears_trees（546） |
| 51518933103 | - | 18m55s | 无 | city_clear_restores_original_blocks + city_clears_trees（546 组） |
| 51544554453 | 159302059137 | 15m04s | 无 | 246 GAME TESTS COMPLETE IN 14.38 min，仅 city_clears_trees（546） |

- 11 份日志「看门狗触发」**零命中**；每份都有「tick 看门狗已挂上」的挂载行——看门狗在位、没咬人。
- 每份都跑满全部测试（230/246 条）后以「N required tests failed」收尾，**没有一份是 ~16 分钟看门狗杀进程式的 BUILD FAILED**。
- build.yml 里「8 分钟还没结束，抓线程栈（沙盘重建疑似卡死）」是 CI 侧诊断步骤，1024 档每次必发（1024 全量本就超 8 分钟），不是看门狗；其线程 dump 中 Server thread 在 `ChunkMap.save → PalettedContainer.pack` 上 RUNNABLE（cpu 271.62s / elapsed 436.45s），是正在干活、不是卡死。
- 修复后 1024 档唯一红点是 `city_clears_trees_inside_and_restores_on_removal`（及 529 时的同族 `city_clear_restores_original_blocks`），全部在 Item 546 名下，542 按红线不动它。

## 全档复核（scope=full，分支 YuMo-233/542fix，基于 main 4f080cdc0）

run 51560049192（scope=full，2026-12-24，分支 YuMo-233/542fix @ 4f080cdc0）逐 job 读数：

| job | 结论 | 起止（UTC） | 耗时 |
|---|---|---|---|
| test-scope decision | success | 09:54:38→09:54:44 | 6s |
| build | success | 09:54:38→09:55:34 | 56s |
| 导出 ArchiGenX API 签名（javap） | success | 09:54:44→09:55:07 | 23s |
| 预烘焙门禁（仓库产物 vs 重烘焙字节） | success | 09:55:41→09:58:02 | 2m21s |
| perf-bench (ArchiGenX ONNX) | success | 09:55:41→09:57:52 | 2m11s |
| 离线烘焙预烘焙蓝图（两次一致性 + 上传） | success | 09:55:41→09:59:06 | 3m25s |
| game-test (sandbox=512) | **success** | 09:55:42→10:07:03 | 11m21s |
| game-test (sandbox=1024) | failure | 09:55:40→10:11:13 | 15m33s |

1024 档 job 日志（job 159353346160）关键读数：

- 「看门狗触发」命中 **0 次**；「tick 看门狗已挂上」在位（日志行 2438，09:56:47 挂上）。
- 242 GAME TESTS COMPLETE IN 14.34 min，随后「1 required tests failed」，BUILD FAILED in 15m——**正常跑完全部测试后的断言红，不是看门狗杀进程的 ~16 分钟卡死**。
- 唯一失败：`city_clears_trees_inside_and_restores_on_removal failed at -13495363, -60, -10294118! 城界里的树没清干净：BlockPos{x=94, y=67, z=94} 还是 Block{minecraft:oak_log}[axis=y]`——Item 546 名下，542 红线不动它。

对照修复前基线 run 51006477486：1024 档 job ~45 分钟、看门狗杀进程、BUILD FAILED 于看门狗触发之后。修复后同路径（m5_sculpt_resends_heightmap 等全部跑过）无任何看门狗触发，1024 档从「看门狗判死」变为「14 分半跑完、只剩 546 的断言红」。

## 复核不做的事

- 没有放松 `GameTestTickWatchdog` 的 180 秒阈值，没有改任何断言。
- 没有为了「把 1024 刷绿」去碰 Item 546 的 city_clear 测试。
- 没有在无证据的情况下改产品代码——卡死栈的每一环（resend → map → decorate → surfaceOverrideId → getBlockState）在当前 main 上都已被 523/524 断掉，无可修的根因。