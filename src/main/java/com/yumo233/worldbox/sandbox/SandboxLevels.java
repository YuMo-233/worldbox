package com.yumo233.worldbox.sandbox;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.Util;
import net.minecraft.world.RandomSequences;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.ChunkProgressListener;
import net.minecraft.server.level.progress.LoggerChunkProgressListener;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.CustomSpawner;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.entity.EntityPersistentStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.ServerLevelData;

import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

/**
 * 沙盘那一层的「拆了重建」工具。
 *
 * <p>为什么要重建整个 {@code ServerLevel}，而不是换个种子接着用：区块的噪波状态
 * （{@code ChunkMap.randomState}）是 {@code final} 字段，且是拿 {@code level.getSeed()}
 * 建的；原版 {@code ServerLevel.getSeed()} 只往回主世界的世界种子，跟层没有关系。
 * 要让它跟对局种子走，就得用 {@link SandboxServerLevel}（构造时把种子经线程局部量传进去、
 * 覆写 {@code getSeed()}）——否则「原地换种子」在原版里没有接口。唯一干净的做法是丢掉整层、
 * 按新种子重新 new 一层，顺便让所有已加载区块全部作废 —— 下一局的地形才不会和被缓存/
 * 落盘的旧区块混着用。</p>
 *
 * <p>重建流程：把旧层从 {@code server.forgeGetWorldMap()} 里摘掉 → {@code close()} 放掉
 * 区块与区域文件句柄 → 删掉这一维度的存档目录 → 按新的 {@link LevelStem} 建层 → 让生成器
 * 钉上本局地形种子 → 挂回世界表。</p>
 *
 * <p>存档目录优先复用服务器自己的 {@code LevelStorageAccess}（不重开、不抢
 * {@code session.lock}，沙盘照旧跟着存档走）；万一拿不到，就退到
 * {@code <存档目录同级>/worldbox-sandbox} 这种独立目录，行为等价，只是不跟存档一起搬家。</p>
 */
public final class SandboxLevels {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-sandbox");

    /** 拿不到服务器 storageSource 时自己开的那份 access，按服务器记着（ile 也要跟着关）。 */
    private static final Map<MinecraftServer, LevelStorageSource.LevelStorageAccess> OWN_ACCESS =
            new IdentityHashMap<>();

    /** 自建的沙盘存档根目录（每局一个 round-N 子目录），按服务器记着。 */
    private static final Map<MinecraftServer, Path> OWN_ROOT = new IdentityHashMap<>();

    /** 每重建一次就换一个存档子目录，N 从这里递增。 */
    private static final Map<MinecraftServer, Integer> ROUNDS = new IdentityHashMap<>();

    /** 已经废弃的旧存档目录，等下一次重建时统一删（那时候它对应的层早就关干净了）。 */
    private static final Map<MinecraftServer, List<Path>> STALE = new IdentityHashMap<>();

    /** 场上这层是用哪个地形种子建的；没有记录（= 从来没重建过）就是世界种子。 */
    private static final Map<MinecraftServer, Long> BUILT = new IdentityHashMap<>();

    /** 反射找 {@code MinecraftServer.storageSource} 用的缓存：找不到就一直是 null，只探一次。 */
    private static Field storageSourceField;
    private static boolean storageSourceProbed;

    /** 反射找 {@code ServerLevel.entityManager} 用的缓存（按类型找，字段名换映射也不失效）。 */
    private static Field entityManagerField;
    private static boolean entityManagerProbed;

    /** 反射找 {@code PersistentEntitySectionManager.permanentStorage} 用的缓存（同上，按类型找）。 */
    private static Field entityStorageField;
    private static boolean entityStorageProbed;

    /**
     * 关旧层最多等多久（毫秒）；超时就认定这条关层卡死了，记一笔继续重建。
     *
     * <p>可用 {@code -Dworldbox.sandbox.closeTimeoutMs=...} 调。正常关一局是毫秒级的，
     * 5 秒已经宽松到不会误伤；同时 3 次重建全卡死也只有 15 秒，压得住门禁「512 档 2 分钟内」。</p>
     */
    private static final long CLOSE_BUDGET_MS = Long.getLong("worldbox.sandbox.closeTimeoutMs", 5_000L);

    private SandboxLevels() {
    }

    /** 一局重建的结果。 */
    public record Result(boolean ok, String message) {
        public static Result ok(String message) {
            return new Result(true, message);
        }

        public static Result fail(String message) {
            return new Result(false, message);
        }
    }

    /** 沙盘那一层；没建过返回 null。 */
    public static ServerLevel level(MinecraftServer server) {
        return server == null ? null : server.getLevel(SandboxDimension.KEY);
    }

    /**
     * 场上这层的地形种子。
     *
     * <p>没重建过的话就是服务器世界种子（原版行为）；重建过就是我们钉的那个。</p>
     */
    public static long builtSeed(MinecraftServer server) {
        if (server == null) {
            return 0L;
        }
        Long built = BUILT.get(server);
        if (built != null) {
            return built;
        }
        ServerLevel level = level(server);
        return level == null ? 0L : level.getSeed();
    }

    /** 沙盘维度落盘目录；沙盘层还没建过也能算出来。 */
    public static Path directory(MinecraftServer server) {
        if (server == null) {
            return null;
        }
        LevelStorageSource.LevelStorageAccess own = OWN_ACCESS.get(server);
        if (own != null) {
            return own.getDimensionPath(SandboxDimension.KEY);
        }
        LevelStorageSource.LevelStorageAccess shared = sharedAccess(server);
        return shared == null ? null : shared.getDimensionPath(SandboxDimension.KEY);
    }

    /**
     * 把沙盘整个拆了重建：新的地形种子、空的区块、空的存档目录。
     *
     * <p>调用前请先把玩家传送走（这一层会被 close，玩家的层引用就悬空了）。</p>
     *
     * @param seed 本局地形种子；0 表示「跟服务器世界种子一致」（GameTest 的世界种子就是 0）
     */
    public static Result rebuild(MinecraftServer server, long seed) {
        if (server == null) {
            return Result.fail("没有服务器实例");
        }

        ServerLevel old = server.getLevel(SandboxDimension.KEY);
        if (old != null) {
            // 先摘表再关：关的时候还挂着的话，别的线程/事件还会拿到一个已经死掉的层。
            server.forgeGetWorldMap().remove(SandboxDimension.KEY);
            // 镶边队列/层引用是 static 的，手动 close 不会走 LevelEvent.Unload 自己清；
            // 不清的话下一 tick 会往已关闭的层里 setBlock，C2ME 那边直接抛 CancellationException。
            SandboxChunkManager.onLevelReplaced();
            int discarded = discard(old);
            LOGGER.info("[worldbox] 拆沙盘：{} 个区块按丢弃处理（不落盘）", discarded);
            closeQuietly(old);
            // 数据包声明的那条老路径（world/dimensions/worldbox/sandbox）也一并弃用：
            // 以后沙盘都住 worldbox-sandbox/round-N，留着老目录只会让下次启动读到过期地形。
            LevelStorageSource.LevelStorageAccess shared = sharedAccess(server);
            if (shared != null) {
                stale(server).add(shared.getDimensionPath(SandboxDimension.KEY));
            }
        }

        // 上一局自己开的那份 access 也要关（只放 session.lock），它的目录进待删队列。
        LevelStorageSource.LevelStorageAccess previous = OWN_ACCESS.remove(server);
        if (previous != null) {
            Path prevDir = previous.getDimensionPath(SandboxDimension.KEY);
            try {
                previous.close();
            } catch (Throwable ignored) {
                // 关不掉也就是锁多挂一会儿，下次重启自然清掉。
            }
            stale(server).add(prevDir);
        }

        // 每局换一个全新的存档目录：C2ME 的存储线程是按目录缓存的，同一个目录的层关过一次
        // 之后线程会被取消，新层再从这个目录读区块就永远等不到结果（读线程抛
        // CancellationException，区块 future 不完成，主线程 managedBlock 死等）。
        // 换目录 = 换一条新存储线程，从根上绕开这个坑；反正沙盘每局本来就要重生成。
        LevelStorageSource.LevelStorageAccess access = openAccess(server);
        if (access == null) {
            return Result.fail("拿不到存档访问句柄，重建不了沙盘");
        }
        Path dir = access.getDimensionPath(SandboxDimension.KEY);

        try {
            LevelStem stem = stem(server);
            if (stem == null) {
                return Result.fail("注册表里缺沙盘维度类型或噪声配置");
            }
            ServerLevelData worldData =
                    new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData());
            SandboxServerLevel.armSeed(seed);
            SandboxServerLevel level;
            try {
                level = new SandboxServerLevel(
                    server,
                    // 必须是真正的线程池：MinecraftServer 自己是 BlockableEventLoop，
                    // 往它身上提交的区块任务只有主线程轮询才会跑，而主线程这时候正卡在
                    // managedBlock 等区块 —— 会活锁。原版 createLevels 用的也是这个。
                    Util.backgroundExecutor(),
                    access,
                    worldData,
                    SandboxDimension.KEY,
                    stem,
                    LoggerChunkProgressListener.createCompleted(),
                    false,
                    BiomeManager.obfuscateSeed(server.getWorldData().worldGenOptions().seed()),
                    List.of(),
                    false,
                    null,
                    seed);
            } finally {
                SandboxServerLevel.disarmSeed();
            }

            // 生成器上也钉一份：带 RandomState 参数的入口（区块填充、地表、高度查询）
            // 统一换成这份，和上面层的种子指向同一个对局种子，走到哪边都一致。
            if (level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator) {
                generator.setGameSeed(seed, server.registryAccess());
            } else {
                LOGGER.warn("[worldbox] 沙盘生成器不是 SandboxChunkGenerator，地形种子注入失败");
            }

            server.forgeGetWorldMap().put(SandboxDimension.KEY, level);
            server.markWorldsDirty();
            BUILT.put(server, seed);
            // 换了一层新地形：高度图缓存只按边长/海平面记，不认种子，不清就会把上一张图的
            // 高度当成这一张（远景网格、模拟地形、建城点全跟着错）。缓存只在服务启动时清过，
            // 重建这条路必须自己清。
            SandboxHeightmapSender.invalidateCache();
            LOGGER.info("[worldbox] 沙盘已重建：种子 {}，目录 {}", seed, dir);
            wipeStale(server);
            return Result.ok("沙盘已重建（种子 " + seed + "）");
        } catch (Throwable t) {
            LOGGER.error("[worldbox] 重建沙盘层失败", t);
            return Result.fail("重建沙盘层失败：" + t);
        }
    }

    /** 让场上这层的生成器跟当前的种子对齐（服务器启动读档、或种子被外部改过时用）。 */
    public static void syncGeneratorSeed(MinecraftServer server, long seed) {
        ServerLevel level = level(server);
        if (level == null) {
            return;
        }
        if (level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator) {
            generator.setGameSeed(seed, server.registryAccess());
        }
    }

    /**
     * 关层前把整块棋盘上的区块标成「干净」，让 {@code close()} 里的
     * {@code saveAllChunks(true)} 变成空转。
     *
     * <p>这一层马上连目录一起删掉，落盘是纯浪费：一局 1024×1024 是 4096 个区块，
     * 建城、铺方块、跑模拟之后基本全是脏的，close 会老老实实把它们序列化 + 写区域文件。
     * 实测在带 C2ME 的运行时里，这条异步刷盘路径会卡死在
     * {@code C2MEStorageThread.flush0 → RegionFile.flush → FileChannel.force}
     * 上（磁盘本身没问题，同一时刻手工 fsync 64MB 只要 61ms），服务器主线程就跟着
     * 堵在 {@code CompletableFuture.join()} 里，next 永远返回不了。</p>
     *
     * <p>只清 LevelChunk（完整区块）。半成品区块留给原版逻辑自己判断，它们本来
     * 也不会被写。</p>
     *
     * @return 被标干净（原本是脏的）的区块数
     */
    private static int discard(ServerLevel level) {
        level.noSave = true;
        ServerChunkCache cache = level.getChunkSource();
        int side = SandboxParams.get().chunksPerSide();
        // 棋盘外还挂着视距/建城越界的零星区块，多扫一圈边。
        int margin = 8;
        int cleared = 0;
        for (int cx = -margin; cx < side + margin; cx++) {
            for (int cz = -margin; cz < side + margin; cz++) {
                LevelChunk chunk = cache.getChunkNow(cx, cz);
                if (chunk != null && chunk.isUnsaved()) {
                    chunk.setUnsaved(false);
                    cleared++;
                }
            }
        }
        return cleared;
    }

    /**
     * 关掉旧沙盘层：先在服务器线程上停区块系统，再在支线线程上关实体存储。
     *
     * <p><b>顺序不能反</b>：{@code ServerChunkCache.close()} 的第一步就是
     * {@code runDistanceManagerUpdates()}，C2ME 的 {@code MixinServerChunkManager} 要求它跑在
     * 服务器线程上，否则抛 {@code ConcurrentModificationException: Async update chunks}；
     * 一抛，后面的 {@code saveAllChunks} / {@code lightEngine.close()} / {@code chunkMap.close()}
     * 全都不执行，旧层的区块系统（含 C2ME 的存储线程）就漏在堆里，跨局累积。
     * {@link #discard(ServerLevel)} 已经把区块标干净、{@code noSave=true}，所以这一步不落盘，
     * 只是停系统、放结构，毫秒级。</p>
     *
     * <p>为什么实体存储不能直接在主线程关：关它的最后一步必然走到
     * {@code PersistentEntitySectionManager.saveAll() → EntityStorage.flush() →
     * SimpleRegionStorage.synchronize() → C2ME 的 C2MEStorageThread.flush0() →
     * RegionFileStorage.flush() → RegionFile.flush() → FileChannel.force(true)}。
     * C2ME 的 {@code C2MEStorageVanillaInterface.synchronize(boolean)} 压根不看传进来的
     * sync 参数，一律 {@code backend.flush(true)}，所以连 {@code flush(false)} 也会 force；
     * 而实体存储是三个存储里唯一用 DSYNC 打开区域文件的（vanilla 在
     * {@code ServerLevel} 构造 EntityStorage 时写死 sync=true，区块和 POI 都是 false）。
     * 这条 force 在 GitHub Actions 的 Linux runner 上从不返回（run 47632012687 卡在 g88 /
     * g125，run 47635635158 卡在 1024 档重建），本机把 C2ME 并行度压到 2 也复现过
     * （间歇性，同一份代码换个进程再跑可能就绿了，命中率大约一半）：
     * 主线程停在 {@code CompletableFuture.join()}，C2ME 存储线程停在内核态
     * {@code FileDispatcherImpl.force0}（实测线程在内核态持续烧 CPU，磁盘同期 fsync 只要
     * 零点几毫秒，所以不是盘的问题，是这个句柄上的那次 force 回不来）。</p>
     *
     * <p>沙盘这一层马上连目录一起删掉、实体数据本来也不打算落盘，所以这里不值得陪它耗：
     * 实体存储丢到守护线程上，最多等 {@link #CLOSE_BUDGET_MS}。超时就把卡住的线程栈打进日志
     * （CI 上只能看日志，这一条很关键），然后继续重建 —— 新层用的是全新的 round-N 目录，
     * 不依赖旧层是否关干净；旧层已经从世界表里摘掉，也没人再引用它。真卡死的那条守护线程
     * 不会挡住服务器退出。区块系统上面已经在服务器线程关干净，所以即使实体那条卡住，
     * 旧层的大头也已经释放。</p>
     *
     * @return 是否在预算内关完（关层抛异常也算关完，异常只记日志）
     */
    private static boolean closeQuietly(ServerLevel level) {
        // 1) 停异步区块更新：必须在调用 rebuild 的服务器线程上做，不能放进下面的支线线程。
        try {
            level.getChunkSource().close();
        } catch (Throwable t) {
            LOGGER.warn("[worldbox] 关闭旧沙盘区块系统时出错（继续关实体存储）", t);
        }

        java.util.concurrent.atomic.AtomicReference<Throwable> failure =
                new java.util.concurrent.atomic.AtomicReference<>();
        Thread closer = new Thread(() -> {
            try {
                closeEntityStorage(level);
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            }
        }, "worldbox-sandbox-close");
        closer.setDaemon(true);
        closer.start();
        try {
            closer.join(CLOSE_BUDGET_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (closer.isAlive()) {
            LOGGER.warn("[worldbox] 关旧沙盘层超时（等了 {} ms 还没回来），继续重建。卡住的栈：{}",
                    CLOSE_BUDGET_MS, stuckStacks(closer));
            return false;
        }
        Throwable error = failure.get();
        if (error != null) {
            LOGGER.warn("[worldbox] 关闭旧沙盘层时出错（继续重建）", error);
        }
        return true;
    }

    /**
     * 只关实体存储（{@code ServerLevel.entityManager}）。
     *
     * <p>不能调 {@code level.close()}：它会再关一次区块系统，而区块系统已经在
     * {@link #closeQuietly(ServerLevel)} 里、在服务器线程上关过了，支线线程再关会再撞 C2ME 的
     * “Async update chunks”。实体管理器是 {@code ServerLevel} 的私有字段、原版没有公开访问器，
     * 这里按类型反射拿（同 {@link #sharedAccess(MinecraftServer)} 的取法，字段名换映射也不失效）。</p>
     *
     * <p><b>也不能调 {@code manager.close()}</b>：它的第一步是 {@code saveAll()}，而 {@code saveAll()}
     * 会先 {@code processPendingLoads()}，把待加载实体走 {@code ChunkMap.addEntity} 挂进追踪表；
     * C2ME 的 {@code preventAsyncEntityLoad} 同样要求跑在服务器线程上，支线线程一调就抛
     * {@code ConcurrentModificationException: Async entity load}，后面的
     * {@code permanentStorage.close()} 也就没执行，实体存储（含它的 IOWorker 线程与区域文件句柄）
     * 仍旧漏在堆里。沙盘这一层马上连目录一起删掉，实体数据本来就不需要落盘，所以这里跳过
     * {@code saveAll()}，直接反射取 {@code permanentStorage} 关掉它（{@code EntityStorage.close()}
     * → {@code SimpleRegionStorage.close()} → {@code IOWorker.close()}，会停掉它自己的写线程）。</p>
     */
    private static void closeEntityStorage(ServerLevel level) throws IOException {
        PersistentEntitySectionManager<?> manager = entityManager(level);
        if (manager == null) {
            LOGGER.warn("[worldbox] 拿不到旧沙盘层的实体管理器，实体存储交给进程退出回收");
            return;
        }
        EntityPersistentStorage<?> storage = entityStorage(manager);
        if (storage == null) {
            LOGGER.warn("[worldbox] 拿不到旧沙盘层的实体存储，实体存储交给进程退出回收");
            return;
        }
        storage.close();
    }

    /**
     * 反射拿 {@code PersistentEntitySectionManager.permanentStorage}。
     *
     * <p>同 {@link #entityManager(ServerLevel)}：字段名换映射也不失效，按类型找。找不到就返回 null。</p>
     */
    private static EntityPersistentStorage<?> entityStorage(PersistentEntitySectionManager<?> manager) {
        if (!entityStorageProbed) {
            entityStorageProbed = true;
            for (Field field : PersistentEntitySectionManager.class.getDeclaredFields()) {
                if (field.getType() == EntityPersistentStorage.class) {
                    try {
                        field.setAccessible(true);
                        entityStorageField = field;
                    } catch (Throwable t) {
                        LOGGER.warn("[worldbox] 拿不到实体管理器的存储字段（{}）", t.toString());
                    }
                    break;
                }
            }
        }
        if (entityStorageField == null) {
            return null;
        }
        try {
            return (EntityPersistentStorage<?>) entityStorageField.get(manager);
        } catch (Throwable t) {
            return null;
        }
    }

    private static PersistentEntitySectionManager<?> entityManager(ServerLevel level) {
        if (!entityManagerProbed) {
            entityManagerProbed = true;
            for (Field field : ServerLevel.class.getDeclaredFields()) {
                if (field.getType() == PersistentEntitySectionManager.class) {
                    try {
                        field.setAccessible(true);
                        entityManagerField = field;
                    } catch (Throwable t) {
                        LOGGER.warn("[worldbox] 拿不到 ServerLevel 的实体管理器字段（{}）", t.toString());
                    }
                    break;
                }
            }
        }
        if (entityManagerField == null) {
            return null;
        }
        try {
            return (PersistentEntitySectionManager<?>) entityManagerField.get(level);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 打一份「谁在卡着」的栈：关层线程本身，加上所有还停在文件 I/O 里的线程。
     *
     * <p>只挑有用的，不然日志会被一堆空闲的 C2ME 存储线程撑爆：栈里出现
     * {@code RegionFile} / {@code FileDispatcherImpl} / {@code FileChannelImpl} 的线程才打，
     * 每个线程最多 24 帧。</p>
     */
    private static String stuckStacks(Thread closer) {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
            Thread thread = entry.getKey();
            StackTraceElement[] stack = entry.getValue();
            if (thread != closer && !touchesFileIo(stack)) {
                continue;
            }
            out.append("\n  \"").append(thread.getName()).append("\" ").append(thread.getState());
            int frames = 0;
            for (StackTraceElement frame : stack) {
                if (frames++ >= 24) {
                    out.append("\n    ...");
                    break;
                }
                out.append("\n    at ").append(frame);
            }
        }
        return out.length() == 0 ? "（没有线程停在文件 I/O 上）" : out.toString();
    }

    /** 栈里有没有落到区域文件 I/O 上。 */
    private static boolean touchesFileIo(StackTraceElement[] stack) {
        for (StackTraceElement frame : stack) {
            String cls = frame.getClassName();
            if (cls.startsWith("net.minecraft.world.level.chunk.storage.")
                    || cls.startsWith("sun.nio.ch.")) {
                return true;
            }
        }
        return false;
    }

    private static LevelStem stem(MinecraftServer server) {
        Holder<Biome> plains = server.registryAccess()
                .registryOrThrow(Registries.BIOME)
                .getHolderOrThrow(Biomes.PLAINS);
        Holder<DimensionType> dimensionType =
                server.registryAccess().registryOrThrow(Registries.DIMENSION_TYPE)
                        .getHolder(SandboxDimension.ID).orElse(null);
        Holder<NoiseGeneratorSettings> noiseSettings =
                server.registryAccess().registryOrThrow(Registries.NOISE_SETTINGS)
                        .getHolder(SandboxDimension.ID).orElse(null);
        if (dimensionType == null || noiseSettings == null) {
            return null;
        }
        return new LevelStem(dimensionType,
                new SandboxChunkGenerator(new FixedBiomeSource(plains), noiseSettings));
    }

    /**
     * 给这一局开一份全新的沙盘存档目录（{@code <世界目录>/worldbox-sandbox/round-N}）。
     *
     * <p>不用服务器自己的 storageSource：那是给主世界那把 session.lock 用的，而且沙盘每局
     * 都要换目录，自己开最省事。目录名带序号，保证每局都是没被任何人打开过的新目录。</p>
     */
    private static LevelStorageSource.LevelStorageAccess openAccess(MinecraftServer server) {
        try {
            Path root = OWN_ROOT.computeIfAbsent(server, s -> s
                    .getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                    .resolve("worldbox-sandbox"));
            Files.createDirectories(root);
            int round = ROUNDS.merge(server, 1, Integer::sum);
            Path dir = root.resolve("round-" + round);
            Files.createDirectories(dir);
            LevelStorageSource source = LevelStorageSource.createDefault(root);
            LevelStorageSource.LevelStorageAccess created =
                    source.createAccess(dir.getFileName().toString());
            OWN_ACCESS.put(server, created);
            LOGGER.info("[worldbox] 沙盘本局存档目录：{}", dir);
            return created;
        } catch (Throwable t) {
            LOGGER.error("[worldbox] 打不开沙盘的存档目录", t);
            return null;
        }
    }

    /** 待删的旧目录清单。 */
    private static List<Path> stale(MinecraftServer server) {
        return STALE.computeIfAbsent(server, s -> new java.util.ArrayList<>());
    }

    /** 把攒下来的旧目录删掉（best effort；删不掉就留着下次再试）。 */
    private static void wipeStale(MinecraftServer server) {
        List<Path> dirs = STALE.get(server);
        if (dirs == null || dirs.isEmpty()) {
            return;
        }
        for (int i = dirs.size() - 1; i >= 0; i--) {
            Path dir = dirs.get(i);
            if (wipe(dir)) {
                dirs.remove(i);
            }
        }
    }

    /**
     * 反射挖出 {@code MinecraftServer.storageSource}。
     *
     * <p>不用 AccessTransformer 是因为字段名在映射之间会变（SRG / mojmap 都有可能），
     * 按类型找最稳：{@code MinecraftServer} 里类型正好是该内部类的字段只有一个。</p>
     */
    private static LevelStorageSource.LevelStorageAccess sharedAccess(MinecraftServer server) {
        if (!storageSourceProbed) {
            storageSourceProbed = true;
            for (Field field : MinecraftServer.class.getDeclaredFields()) {
                if (field.getType() == LevelStorageSource.LevelStorageAccess.class) {
                    try {
                        field.setAccessible(true);
                        storageSourceField = field;
                    } catch (Throwable t) {
                        LOGGER.warn("[worldbox] 拿不到 MinecraftServer 的存档句柄字段（{}）", t.toString());
                    }
                    break;
                }
            }
        }
        if (storageSourceField == null) {
            return null;
        }
        try {
            return (LevelStorageSource.LevelStorageAccess) storageSourceField.get(server);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 递归删目录；不存在也算成功。 */
    public static boolean wipe(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return true;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    LOGGER.warn("[worldbox] 删不掉 {}：{}", path, e.toString());
                }
            });
        } catch (IOException e) {
            LOGGER.warn("[worldbox] 清理目录 {} 失败：{}", dir, e.toString());
        }
        return !Files.exists(dir) || isEmptyQuietly(dir);
    }

    private static boolean isEmptyQuietly(Path dir) {
        try (Stream<Path> children = Files.list(dir)) {
            return children.findAny().isEmpty();
        } catch (IOException e) {
            return false;
        }
    }

    /** 服务器停了就把自建的 access 和沙盘存档目录一起清掉。 */
    public static void clear(MinecraftServer server) {
        BUILT.remove(server);
        LevelStorageSource.LevelStorageAccess own = OWN_ACCESS.remove(server);
        if (own != null) {
            try {
                own.close();
            } catch (Throwable ignored) {
                // 关不掉也没别的办法，下次启动会重建这把锁。
            }
        }
        Path root = OWN_ROOT.remove(server);
        if (root != null) {
            wipe(root);
        }
        STALE.remove(server);
        ROUNDS.remove(server);
    }

    /**
     * 沙盘层：把这一层的「世界种子」读成对局种子。
     *
     * <p>{@code ChunkMap} 的 {@code RandomState} 是层创建时拿 {@code level.getSeed()} 建的，
     * 而原版 {@code ServerLevel.getSeed()} 只往回主世界的世界种子。C2ME 的区块系统会绕开
     * 生成器上替换噪波状态的入口、仍按 {@code ChunkMap} 这份算，所以必须让层本身
     * {@code getSeed()} 就返回对局种子。构造期间用线程局部量把种子递进去
     * （{@code getSeed()} 在 {@code super()} 里就被调用了，字段这时还没赋上）。</p>
     */
    public static final class SandboxServerLevel extends ServerLevel {
        private static final ThreadLocal<Long> PENDING_SEED = new ThreadLocal<>();
        private long gameSeed;

        SandboxServerLevel(
                MinecraftServer server,
                Executor dispatcher,
                LevelStorageSource.LevelStorageAccess access,
                ServerLevelData data,
                ResourceKey<Level> dimension,
                LevelStem stem,
                ChunkProgressListener progressListener,
                boolean isDebug,
                long biomeZoomSeed,
                List<CustomSpawner> customSpawners,
                boolean tickTime,
                RandomSequences randomSequences,
                long gameSeed) {
            super(server, dispatcher, access, data, dimension, stem, progressListener, isDebug,
                    biomeZoomSeed, customSpawners, tickTime, randomSequences);
            this.gameSeed = gameSeed;
        }

        static void armSeed(long seed) {
            PENDING_SEED.set(seed);
        }

        static void disarmSeed() {
            PENDING_SEED.remove();
        }

        @Override
        public long getSeed() {
            Long pending = PENDING_SEED.get();
            return pending != null ? pending : this.gameSeed;
        }
    }
}
