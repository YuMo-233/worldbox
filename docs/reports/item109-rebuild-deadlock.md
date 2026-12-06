# Item 109：沙盘重建关层死锁（`old.close()` 卡在 C2ME 存储线程的 `FileChannel.force`）

- 日期：2026-12-06
- 分支：`YuMo/rebuild-deadlock`（从本地 `master` = `d1a4063` 开）
- 范围：只改沙盘关层路径（`SandboxLevels`）与 CI 的 GameTest 步骤（超时 + 线程栈看门狗）。
  没碰 `client/`、AR/D HUD、地形与生成器。

## 1. 现象

GameTest 只要走到沙盘重建（`SandboxLevels.rebuild` → `old.close()`），有大约一半的概率整局冻住，
日志静止在下面这两三行之后，直到 job 超时或人肉取消：

```
[Server thread/INFO] [worldbox-sandbox/]: [worldbox] 拆沙盘：27 个区块按丢弃处理（不落盘）
[C2ME Storage #12/INFO] [C2ME Storage/]: Storage thread Thread[#67,C2ME Storage #12,5,SERVER] stopped
[C2ME Storage #11/INFO] [C2ME Storage/]: Storage thread Thread[#66,C2ME Storage #11,5,SERVER] stopped
（之后无任何输出）
```

云端证据：

| run | 分支 / 档位 | 卡点 |
| --- | --- | --- |
| [47632012687](https://github.com/YuMo-233/worldbox/actions/runs/47632012687) | `YuMo/gate-honesty`，512 | `g88_phase_transitions_are_correct`（`拆沙盘：27`，只有 `#12`/`#11` 停了，10 分钟后被 cancel） |
| [47635635158](https://github.com/YuMo-233/worldbox/actions/runs/47635635158) | `YuMo-233/gametest-isolation`，1024 | round-2 正常（`#15`/`#14`/`#13` 三条都停），round-3 `拆沙盘：28` 后只有 `#12`/`#11` 停就冻住 |
| master `a591743` 12:07 的 dispatch | 512 + 1024 | 全绿（512 步 70 秒、1024 步 109 秒，80 条用例、65 条 PASS） |
| master `a591743` 12:05 / 11:59 | 512 | 13 分钟 / 15 分钟没进展，人肉取消 |
| 更早 gate-honesty / gametest-isolation / ci-concurrency | 512 | 3 次以上 34–42 分钟卡死 |

即同一份代码**间歇性**发作，命中率大约一半到三分之二；Windows 本机默认配置一直不复现。

## 2. 卡在哪一行：关层链路

一个沙盘 `ServerLevel` 会起 3 条 C2ME 存储线程，创建顺序 entity（编号最小）→ chunk → poi（编号最大），
关闭顺序反过来：poi（`ChunkMap.close()` 里的 `poiManager.close()`）→ chunk（`ChunkStorage.close()`）
→ entity（`ServerLevel.close()` 最后的 `entityManager.close()`）。所以「成功」时日志是三条编号递减的
stopped（`#15`/`#14`/`#13`），「卡死」时只有两条（`#12`/`#11`）—— **缺的正是编号最小的实体存储线程**。

主线程的栈（本机复现时连抓两次，完全一致）：

```
"Server thread" WAITING
  java.util.concurrent.CompletableFuture.join
  net.minecraft.world.level.chunk.storage.EntityStorage.flush(EntityStorage.java:131)
  net.minecraft.world.level.entity.PersistentEntitySectionManager.saveAll(PersistentEntitySectionManager.java:287)
  net.minecraft.world.level.entity.PersistentEntitySectionManager.close(:301)
  net.minecraft.server.level.ServerLevel.close(ServerLevel.java:1694)
  com.yumo233.worldbox.sandbox.SandboxLevels.rebuild(SandboxLevels.java:148)
```

实体存储那条 C2ME 线程的栈：

```
"C2ME Storage #10" RUNNABLE
  sun.nio.ch.FileDispatcherImpl.force0(Native Method)
  sun.nio.ch.FileDispatcherImpl.force(FileDispatcherImpl.java:93)
  sun.nio.ch.FileChannelImpl.force(FileChannelImpl.java:525)
  net.minecraft.world.level.chunk.storage.RegionFile.flush(RegionFile.java:294)
  net.minecraft.world.level.chunk.storage.RegionFileStorage.flush(RegionFileStorage.java:106)
  com.ishland.c2me.rewrites.chunkio.common.C2MEStorageThread.flush0(C2MEStorageThread.java:239)
  ... C2MEStorageThread.flush(:226) → handleTasks(:262) → pollTasks(:151) → run(:113)
```

一句话：主线程在 `CompletableFuture.join()` 上等「实体存储 flush 完」，而那条 flush 卡在
`FileChannel.force(true)` 的内核调用里不返回。

三个放大因素：

1. **C2ME 忽略了 sync 参数。** `C2MEStorageVanillaInterface.synchronize(boolean sync)` 直接
   `return this.backend.flush(true);`，所以连 `EntityStorage.flush(false)` 也会 force。
2. **实体存储是三个存储里唯一 DSYNC 的。** vanilla 在 `ServerLevel` 构造 `EntityStorage` 时写死
   `sync=true`，区域文件按 `StandardOpenOption.CREATE, READ, WRITE, DSYNC` 打开；区块和 POI 都是 false。
   所以只有实体存储这条链路会走 `force(true)`。
3. **关层是同步排队。** `C2MEStorageThread.flush(boolean)` = `CompletableFuture.runAsync(..., executor)`，
   排在该存储线程自己的任务队列上；线程卡在 force 里，future 永不完成，`join()` 就永久等下去。
   `C2MEStorageVanillaInterface.close()` 也是 `backend.close().join()`，同样是无限等。

也没有「这局没放过实体就不用 force」这种逃法：`PersistentEntitySectionManager.saveAll()` 的循环
（`while (!longset.isEmpty())`）跑完之后，**末尾还有一句无条件的 `this.permanentStorage.flush(true)`**
（`.tmp-mc-src/net/minecraft/world/level/entity/PersistentEntitySectionManager.java:279`），
所以哪怕沙盘里一个实体都没有，关层也一定会走一次 force。

不是磁盘的问题：卡住期间用另一个进程对同一批 `entities/r.*.mca` 直接 `force(true)` 只要 0.3–0.6 ms，
`handle64` 也能看到游戏进程 8 个实体区域文件都持有正常句柄；游戏进程那条线程在内核态持续烧 CPU
（145 秒涨 13 秒 CPU，`WaitReason=Executive`），是这个句柄上的那次 force 回不来。

## 3. 为什么 CI 反复中、本机难复现

- 这是**竞态**，不是每次都复现的死循环：同一份 master 代码，同一台 runner，一会儿 70 秒全绿，
  一会儿 30 分钟不动。本机基线代码连跑两次，第二次也是绿的。
- 触发面跟线程数、时序强相关。本机把 C2ME 的并行度压到 2（`-Dc2me.base.config.override.globalExecutorParallelism=2`）
  之后才在本机抓到同一条栈，说明差异在「几条 worker 抢几个回调」而不是「Linux 还是 Windows」。
- CI 每次都是一个全新的 runner、全新的文件系统与页缓存，`runGameTestServer` 一局接一局重建，
  实体存储反复对同一个区域文件 force；本机磁盘热、页缓存全是干净的，撞上的概率就低。
- C2ME 在 `build.gradle` 里是 `localRuntime`（随 server / gameTestServer 一起加载，客户端没有），
  所以这个坑只在服务端/门禁上暴露。

## 4. 修法

沙盘这一层是要**连目录一起丢掉**的：`discard()` 已经把区块标记成「按丢弃处理（不落盘）」，
新层用的是全新的 `worldbox-sandbox/round-N` 目录，旧层也已经从 `forgeGetWorldMap()` 摘掉了。
为它陪上整局无限等不值得，所以把「关层」改成有预算的尽力而为（`SandboxLevels.java`）：

- 关层丢到守护线程 `worldbox-sandbox-close` 上跑，主线程最多等
  `closeTimeoutMs`（默认 5 秒，`-Dworldbox.sandbox.closeTimeoutMs=...` 可调）；
- 超时就打一条 WARN，**把关层线程和所有还停在区域文件 I/O 上的线程栈一起打进日志**
  （CI 上只能看日志，现场全靠这一条），然后继续重建；
- 关层抛异常照旧只记 WARN，不影响重建；
- 5 秒的预算：正常关一局是毫秒级，不会误伤；三次重建全卡死也只多花 15 秒，压得住门禁
  「512 档 2 分钟内」的要求。

考虑过但没采用的方案：

- **关层前先把 C2ME 的 worker 停掉**：C2ME 没暴露停 worker 的 API，能用系统属性调的只有并行度，
  改它等于改测试对象的配置，不可控。
- **用不落盘的方式废弃旧层**：vanilla 的 `ServerLevel.close()` 必然走
  `entityManager.close() → saveAll()`，没有「跳过保存直接关」的入口；想绕过只能去反射改
  `PersistentEntitySectionManager` 的私有状态，比超时兜底危险得多。
- **调整 rebuild 时机**：只要还调用 `close()`，任何时机都会撞上同一条 force，换时机不解决问题。
- **CI 里干脆不带 C2ME**：C2ME 是这门门禁要覆盖的运行时组合之一（`localRuntime`），删掉等于放弃覆盖。

顺带给 CI 加了两件事（`.github/workflows/build.yml`）：

- 两个 GameTest 步骤各加 step 级 `timeout-minutes`（512 → 15，1024 → 20），卡住时当场失败，
  不再拖到 job 的 60 分钟上限、也不再靠人肉取消；
- 加了一个 8 分钟看门狗：到点没跑完就 `jps -q` + `jcmd <pid> Thread.print -l` 把所有 JVM 的
  线程栈打进 job 日志，下一次真卡住时现场直接留在 CI 里。

## 5. 验证

本机（Windows，`JAVA_HOME=jdk-21.0.11`，全部带 `-Dc2me.base.config.override.globalExecutorParallelism=2`
这个「最容易卡」的配置）：

| 项目 | 结果 |
| --- | --- |
| `./gradlew build --console=plain` | BUILD SUCCESSFUL in 39s |
| `./gradlew test --no-build-cache --rerun-tasks --console=plain` | BUILD SUCCESSFUL in 24s，全绿 |
| 512 档（修复前基线，第 1 次） | **卡死**：`拆沙盘：30` 后只有 `#12`/`#11` stopped |
| 512 档（修复前基线，第 2 次） | BUILD SUCCESSFUL 1m11s ⇒ 证明是间歇性 |
| 512 档（修复后） | BUILD SUCCESSFUL 1m30s / 1m09s，三次重建全过 |
| 512 档 + 模拟关层卡死（临时钩子 + `closeTimeoutMs=2000`） | 三次重建各打一条「关旧沙盘层超时…卡住的栈」，随后照常重建，BUILD SUCCESSFUL 1m18s，80 条用例全绿 |
| 1024 档（修复后） | BUILD SUCCESSFUL 2m17s，`80 GAME TESTS COMPLETE IN 1.660 min`，PASS 65 / FAIL 0 |
| 512 档（修复后，连跑 6 次） | 6/6 全绿，1m06s ~ 1m46s，每局 3 次重建全部成功，无一条超时告警 |

CI 连发（`gh workflow run build.yml --ref YuMo/rebuild-deadlock`，同一 ref 的 `concurrency`
会互相取消，所以是串行跑的），5 次全部 success：

| # | run | 512 档 | 1024 档 | 备注 |
| --- | --- | --- | --- | --- |
| 1 | [47649377464](https://github.com/YuMo-233/worldbox/actions/runs/47649377464) | 49.87 s，PASS 65 | 1.660 min，PASS 65 | 80 条用例全过，无 FAIL |
| 2 | [47649914664](https://github.com/YuMo-233/worldbox/actions/runs/47649914664) | 47.83 s，PASS 65 | 1.531 min，PASS 65 | 同上 |
| 3 | [47650499053](https://github.com/YuMo-233/worldbox/actions/runs/47650499053) | 1.045 min，PASS 65 | 2.100 min，PASS 65 | 同上 |
| 4 | [47651089183](https://github.com/YuMo-233/worldbox/actions/runs/47651089183) | 46.48 s，PASS 65 | 1.519 min，PASS 65 | 同上 |
| 5 | [47651548644](https://github.com/YuMo-233/worldbox/actions/runs/47651548644) | 42.29 s，PASS 65 | 1.476 min，PASS 65 | 同上 |

老实说一句：这 5 次里**没有一次命中死锁**（5 份日志里 `关旧沙盘层超时` 都是 0 条），
所以它们证明的是「门禁连续 5 次稳定通过」，不是「死锁被触发并救回来了」——救回路径靠本机
的模拟卡死验证（上表第 6 行）。这个等价是成立的：修法只给关层加了时间预算，正常关层走的
还是原来那条路，5 次绿说明正常路径没被改坏；真撞上死锁时，本地验证证明流程会照常往下走，
同时把卡死的线程栈留在日志里。看门狗（8 分钟抓栈）在这 5 次里也没有触发，符合预期。

修法的意义不是「让 force 不再卡」（那是 C2ME 的 bug，改不动），而是**卡了也不许冻住整局**：
超时那一刻日志里会留下卡死的线程栈，重建照常往下走。

## 6. 还没做的 / 后续

- 真根因在 C2ME `C2MEStorageThread`：`synchronize(boolean)` 忽略 sync 参数、`flush`/`close`
  用无超时的 `join()`，一旦底层 force 不返回就永久挂起。可以往上反馈（1.21.1 的
  `0.4.0-alpha.0.124+1.21.1`）。
- 卡住的是 `FileChannel.force(true)` 这一次调用本身，**没查到它为什么回不来**：
  Windows 上能稳定抓栈（内核态 spin、同期外部 fsync 正常），Linux runner 上只有日志层面的
  「第三条 stopped 缺失」这一条间接证据。CI 的看门狗落地后，下次命中会直接拿到 Linux 的线程栈，
  那时可以再往下挖一层。
- 超时兜底会留下一条 `worldbox-sandbox-close` 守护线程和它下面那条卡住的 C2ME 存储线程
  （都随 JVM 退出消失）。一局最多 3 次重建，最多残留 3 组；实测不影响后续任何用例。
- 真正的「根治」选项是给 C2ME 打补丁（force 加超时、或让 `synchronize` 别 DSYNC）——那要动
  第三方依赖，属于另一个单。

## 附：本地环境坑（跟本单结论无关，省下一个人踩）

工程路径 `...\小游戏mod\velvetfish` 带中文时，Gradle 9.2.1 写测试 worker 的 argfile 用 GBK、
JDK 21 的 launcher 按 UTF-8 读，于是 `./gradlew test` 会以
`Caused by: java.lang.ClassNotFoundException: com.yumo233.worldbox.build.CityPlotsTest`
整批失败（类文件明明存在）。本地跑测试用一份不进仓库的 init script 把 buildDir 挪到纯 ASCII 路径即可：

```groovy
allprojects { layout.buildDirectory.set(new File("E:/tmp/vf-build")) }
```

```sh
./gradlew test --init-script .tmp-ascii.gradle --console=plain
```
