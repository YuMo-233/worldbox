# Item 330：拆沙盘时旧沙盘层释放不干净（根因与修复）

## 结论

**旧沙盘层的区块系统和实体存储都没关干净，原因是关层整段跑在了服务器线程之外。**

- 基线（master）：`SandboxLevels.closeQuietly` 在 `worldbox-sandbox-close` 守护线程里直接调 `level.close()`，
  一路 `Level.close → ServerChunkCache.close → save → runDistanceManagerUpdates`，撞上 C2ME 的
  `wrapOperation` 线程检查，抛 `ConcurrentModificationException: Async update chunks`，**区块系统整段没关**；
  随后 `PersistentEntitySectionManager.close() → saveAll() → processPendingLoads() → ChunkMap.addEntity`
  同样被 C2ME 的线程检查拦住（`Async entity load`），**实体存储也没关**。两层都没释放，堆按用例起点单调涨到贴顶。
- 修复：**先把区块系统在调用 `rebuild` 的服务器线程上关干净**（C2ME 只在非主线程抛 CME，主线程上即修根因）；
  实体存储丢到守护线程上关，并**跳过 `saveAll()`**（沙盘层连目录一起删，实体数据本来不落盘），直接关掉
  `permanentStorage`。关层路径仍保留 5 s 预算，超时打线程栈继续重建，新层用新的 round-N 目录、不依赖旧层。
- 云端复跑：CME 38 → **0**，末次 GC 后存活集 3523M → **1692M**，139 个用例全过。

## 根因（master 行号，已从 git 确认）

- `src/main/java/com/yumo233/worldbox/sandbox/SandboxLevels.java:322` `private static boolean closeQuietly(ServerLevel level)`
- `src/main/java/com/yumo233/worldbox/sandbox/SandboxLevels.java:327` —— `level.close();` 写在守护线程 `worldbox-sandbox-close` 里。

基线日志实测的抛错链（run 49697487297，commit `711a10b6`）：

```
java.util.ConcurrentModificationException: Async update chunks
    at ServerChunkCache.wrapOperation$zea000$c2me_rewrites_chunk_system
    at ServerChunkCache.mixinextras$bridge$wrapOperation$zea000$c2me_re...
    at ServerChunkCache.wrapOperation$zep000$c2me_base$consolidatePrior...
    at ServerChunkCache.runDistanceManagerUpdates(ServerChunkCache.java)
    at ServerChunkCache.save(ServerChunkCache.java:300)
    at ServerChunkCache.close(ServerChunkCache.java:306)
    at Level.close(Level.java:853)
```

同一路径上的第二条：`saveAll()` 在支线线程跑时，`processPendingLoads() → ChunkMap.addEntity → C2ME preventAsyncEntityLoad`
抛 `ConcurrentModificationException: Async entity load`，后面的 `permanentStorage.close()` 因此永远执行不到。

## 改动（只这一处释放路径）

`src/main/java/com/yumo233/worldbox/sandbox/SandboxLevels.java`：

1. **`closeQuietly`（现 343–369 行）**：把 `level.getChunkSource().close()`（`ServerChunkCache.close()`）提到调用方服务器线程上先执行，
   不再塞进支线线程；异常只记日志、继续关实体存储。
2. **`closeQuietly`**：支线线程 `worldbox-sandbox-close` 只负责实体存储，仍 `join(CLOSE_BUDGET_MS)`，超时打印卡住的线程栈。
3. **`closeEntityStorage`（现 394 行）**：不再调 `manager.close()`（它会先 `saveAll()`），改为按类型反射拿
   `PersistentEntitySectionManager.permanentStorage` 直接 `close()`；沙盘层删除前不需要把实体数据落盘。
4. **新增 `entityStorage`（现 413 行）**：反射取存储字段，字段名换映射也不失效（与既有 `entityManager` 取法一致）。

没有改用例、没有改判据与期望值、没有动 512 档堆、没有动无关代码。

## 云端验证（`item330-gc-diag` 做法：1024 档 GameTest + `-Xlog:gc*`）

| 轮次 | 云端 run id | commit | job id | 状态 |
|---|---|---|---|---|
| 基线（master） | 49697487297 | `711a10b6` | — | completed / success |
| 只修区块系统 | 49733281377 | `f011a18d` | 153204225536 | completed / success |
| 加上实体存储修复 | 49738026868 | `1b070651` | — | completed / success |

### G1：G1 作业日志 `ConcurrentModificationException` 次数 = 0（修复前 38）

```
$ grep -c 'ConcurrentModificationException' <run-log>        # 49738026868
0
$ grep -o 'ConcurrentModificationException: .*' <run-log> | sort | uniq -c   # 空输出
```

对照：基线 `grep -c` = **38**，全部为 `Async update chunks`；首轮修复（`f011a18d`）= **10**，全部为 `Async entity load`。
本轮两处告警也归零：`关闭旧沙盘区块系统时出错` 0 次、`关旧沙盘层超时` 0 次、`关闭旧沙盘层时出错` 0 次，重建 22 次全部成功。

### G2：post-GC 存活堆按用例起点对齐，不再单调累积到贴顶（修复前 1749M→4093M）

解析口径：取 `-Xlog:gc*` 里 `[gc] GC(n) Pause ... X M->Y M(Z M)` 的 `Y` 为 post-GC 存活集，
用 GameTest `Running test batch` 的 MC 时间戳对齐；脚本 `%TEMP%\g2_stats.py`（临时产物，不入库）。

| 轮次 | GC 事件 | Full GC | Evacuation Failure | 末次 GC 后存活集 | 最大 post-GC |
|---|---|---|---|---|---|
| 基线 | 705 | 14 | 65 | **3523M**（86.0%） | 4093M |
| 首轮修复 | 375 | 0 | 5 | 2145M（53.1%） | 2355M |
| 本轮修复 | 443 | 1 | 27 | **1692M**（41.3%） | 4093M（瞬时，见下） |

按用例起点对齐的存活集（每 10 个批次抽一行 + 首末）：

| 起点序 | 基线 post-GC(M) | 修复后 post-GC(M) |
|---|---|---|
| #1 起点 | 437 | 454 |
| #10 | 1688 | 1256 |
| #20 | 1920 | 1815 |
| #30 | 2043 | 1471 |
| #40 | 2107 | 1422 |
| #50 | 2107 | 1422 |
| #60 | 2867 | 3114 |
| #70 | 3138 | 2677 |
| #80 | 2667 | 1797 |
| #90 | 2848 | 1511 |
| #98（末） | **3523** | **1692** |

10 段均值（uptime 等分，M）：基线 623 → 3767 单调抬升；修复后 615 → 2848，且末段出现回落，
中段从 #60 的 3114M 一路回落到 1422M / 1511M，不再一路贴顶。

需要如实说明的一处：修复后仍出现过 **1 次 post-GC 4093M**，但它在 `07:14:24`（GC(562) Evacuation Failure，4093M->4093M），
紧接着 GC(563) Full GC `4093M->1598M`，随后末次 GC 为 `3875M->1692M` —— 是单次 evacuation failure 的瞬时尖峰被下一轮收回，
不是累积贴顶；末次 GC 后存活集 1692M 与基线 3523M 同档对比已回到低水位。

### G3：全部 139 个用例通过

```
$ grep -o 'All [0-9]* required tests passed' <run-log>   # 49738026868
All 139 required tests passed
$ grep -o 'BUILD SUCCESSFUL in .*' <run-log> | tail -2
BUILD SUCCESSFUL in 20s        # 构建 yumoai 并发布到本地 Maven 仓库
BUILD SUCCESSFUL in 25m 37s    # GameTest 1024 -Xmx4g + GC 日志
```

## 结论读数

PR：https://github.com/YuMo-233/worldbox/pull/158

- G1：**0**（基线 38）
- G2：末次 GC 后存活集 **1692M**，按用例起点 454 → 1692（基线 437 → 3523），曲线回落不再单调贴顶
- G3：**All 139 required tests passed**，`BUILD SUCCESSFUL in 25m 37s`

## 附注

- 临时产物（GC 日志、统计脚本、`.tmp_gc/`）不入库。
- 本项只验证了云端 1024 档；512 档用例未改动，未单独复跑。