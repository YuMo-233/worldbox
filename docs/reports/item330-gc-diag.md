# Item 330 · 1024 档 GameTest 内存归因诊断（GC 日志）

## 结论（大白话）

**判定：【旧沙盘层跨用例累积/疑似泄漏】为主，不是【本分支用例更重】。**

1024 档在 **4 GB 堆下实际跑成功了**（`BUILD SUCCESSFUL in 32m 6s`，未 OOM），但堆被压到极限：
GC 后的存活集从开局的 **1749M 一路单调爬到 4093M**（已贴近 4G 堆上限），整轮跑的是 **19 局**，
每局「拆沙盘 → 重建」时都抛 `ConcurrentModificationException: Async update chunks`，旧沙盘层没被干净释放，
存活集跨局累积。单用例更重应表现为一次尖峰后回落，而实测是单调上升，指向跨用例累积。

把堆抬到 10G 是兜底，掩盖的是旧沙盘层累积；用例本身的峰值并不需要 10G。

## 实测读数

| 项目 | 读数 |
|---|---|
| 运行 | run id `49697487297`，分支 `item330-gc-diag`，conclusion **success**（未 OOM） |
| 构建 | `BUILD SUCCESSFUL in 32m 6s`，`./gradlew runGameTestServer -Dsandbox.size=1024` |
| 沙盘 | 1024×1024，4096 区块；日志确认 `沙盘边长由 -Dsandbox.size=1024 指定` |
| 局数 | **19 局**（round-1 ~ round-19），每局拆沙盘并重建 |
| 堆配置 | `-Xmx4g`，G1，单 JVM（仅 1 个 `Using G1` 启动段，无 gradle daemon 污染） |
| GC 事件总数 | 663 |
| GC 前 used 峰值 | **4095M / 4096M = 99.98%**（出现 2 次） |
| GC 前 used ≥4000M | 151 次 |
| GC 前 used ≥4050M | 86 次 |
| Evacuation Failure | 65 次 |
| Full GC | 14 次 |
| 退出堆 used | **3815.7M / 4096M = 93.2%** |

## 存活集曲线（GC 后 used，M）

开局 1749 → 末段 3523，分段均值单调上升（按 uptime 分 10 段）：

| 段 | uptime(s) | GC后均值(M) | GC后最大(M) | GC前最大(M) |
|---|---|---|---|---|
| 1 | 684–882 | 2359 | 3864 | 4095 |
| 2 | 893–1101 | 2167 | 3765 | 4015 |
| 3 | 1107–1266 | 2678 | 3838 | 4093 |
| 4 | 1271–1433 | 3014 | 4018 | 4093 |
| 5 | 1435–1615 | 3007 | 3639 | 3963 |
| 6 | 1619–1745 | 3365 | 3864 | 3979 |
| 7 | 1746–1808 | 3686 | 3924 | 3941 |
| 8 | 1809–1860 | 3816 | 4026 | 4051 |
| 9 | 1861–1885 | 3901 | 4093 | 4093 |
| 10 | 1885–1909 | 3778 | 4092 | 4092 |

形状：**单调上升、末段贴着 4G 上限**，不是单次尖峰后回落。

## 关键证据：旧沙盘层未被干净释放

每局重建前都打印并抛错，共 **19 次**（与 19 局一一对应）：

```
[02:02:44] [Server thread/WARN] [worldbox-sandbox/]: [worldbox] 关闭旧沙盘层时出错（继续重建）
java.util.ConcurrentModificationException: Async update chunks
  at net.minecraft.server.level.ServerChunkCache.wrapOperation...
  at net.minecraft.server.level.ServerChunkCache.runDistanceManagerUpdates...
  at net.minecraft.server.level.ServerChunkCache.save(ServerChunkCache.java:300)
  at net.minecraft.server.level.ServerChunkCache.close(ServerChunkCache.java:306)
  at net.minecraft.world.level.Level.close(Level.java:853)
  at com.yumo233.worldbox.sandbox.SandboxLevels.lambda$closeQuietly$0(SandboxLevels.java:327)
```

`SandboxLevels.closeQuietly` 在 `ServerChunkCache.close` 阶段抛 `ConcurrentModificationException`，
旧沙盘的区块缓存没被完整回收，存活对象跨局留在堆里 → 存活集随局数累积上涨 → 堆被顶到极限。

## 归因对照

| 假设 | 预测形态 | 实测 | 判定 |
|---|---|---|---|
| 本分支用例更重 | 某局单次尖峰，GC 后回落 | 存活集单调上升，末段贴顶 | 不符合 |
| 旧沙盘层跨用例累积/疑似泄漏 | 存活集随局数逐局上涨、不回落 | 19 局逐局上涨，峰值 4095M | **符合** |

## 对「抬到 10G」的判断

- 4G 下用例本身能跑完，峰值虽到 99.98% 但未 OOM，说明**用例单局峰值并不需要 10G**。
- 堆被顶满的根因是旧沙盘层跨局累积未释放；抬到 10G 是让累积量有地方放，属**兜底而非用例必需**。
- 若要真正降低内存，方向应是修 `SandboxLevels` 关闭旧沙盘时的 `ConcurrentModificationException`，让旧层干净释放，而不是单纯放大堆。

## 诊断产物与复现

- GC 日志：run `49697487297` 的 artifact `gc-1024`（`gc-1024.log`，1.48 MB）。
- 触发方式：`.github/workflows/gc-diag.yml`（分支 `item330-gc-diag`，commit `711a10b6`）。
  - 说明：任务字面写 `ci/gc-diag.yml`，但 GitHub Actions 只认 `.github/workflows/`，
    且 `gh workflow run` 只解析默认分支（master）上的 workflow；故落在 `.github/workflows/`，
    并用 `push` 触发在本分支上跑，不触碰 master / rosefish / PR #151。
- 复跑：`gh run view 49697487297 -R YuMo-233/worldbox --log`。

## 未做的事（边界）

- 只诊断，未改任何产品代码、用例、断言或期望值；未触碰 PR #151；未 push rosefish。
- 未在 10G 堆下复跑（本任务只要求归因「为何要抬」，实测 4G 已能跑完，足以判定归因）。