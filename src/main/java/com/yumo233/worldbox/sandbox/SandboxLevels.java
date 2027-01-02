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
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.CustomSpawner;
import net.minecraft.world.level.Level;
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
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.far.OverlayRefreshQueue;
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
 * <p>先按种子和尺寸打开候选层。打开成功后再摘掉旧层、释放旧句柄、挂上候选层。
 * 旧棋盘目录保留在磁盘上。</p>
 *
 * <p>每局在主存档下拥有独立的区块目录。关服只释放这把锁，重进同局读回原区块，
 * 下一局使用新目录，避免复用已经关闭的 C2ME 存储线程。</p>
 */
public final class SandboxLevels {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-sandbox");

    /** 按服务器保存本局的独立目录锁。 */
    private static final Map<MinecraftServer, LevelStorageSource.LevelStorageAccess> OWN_ACCESS =
            new IdentityHashMap<>();

    /** 自建的沙盘存档根目录（每局一个独立的 round- 子目录），按服务器记着。 */
    private static final Map<MinecraftServer, Path> OWN_ROOT = new IdentityHashMap<>();

    /** 场上这层是用哪个地形种子建的；没有记录（= 从来没重建过）就是世界种子。 */
    private static final Map<MinecraftServer, Long> BUILT = new IdentityHashMap<>();

    private record ParkedBoard(ServerLevel level, LevelStorageSource.LevelStorageAccess access,
                               Long seed, int chunksPerSide) {}

    private static final Map<MinecraftServer, ParkedBoard> PARKED = new IdentityHashMap<>();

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
        return replace(server, seed, "", 0);
    }

    /** 新图准备期间保留旧层及其目录锁。调用方先保存旧局并转移层内玩家。 */
    public static Result previewBoard(MinecraftServer server, long seed, int oldChunksPerSide) {
        if (PARKED.containsKey(server)) return Result.fail("已有一张新图正在准备");
        return replace(server, seed, "", oldChunksPerSide);
    }

    /** 调用方先转移准备大厅内的玩家，并在回来后恢复旧盘参数和模拟。 */
    public static void restorePreview(MinecraftServer server) {
        ParkedBoard old = PARKED.remove(server);
        if (old == null) return;
        ServerLevel preview = server.forgeGetWorldMap().put(SandboxDimension.KEY, old.level());
        SandboxChunkManager.onLevelReplaced();
        if (preview != null) {
            discard(preview);
            closeQuietly(preview);
        }
        closeAccess(OWN_ACCESS.remove(server));
        if (old.access() != null) OWN_ACCESS.put(server, old.access());
        if (old.seed() == null) BUILT.remove(server);
        else BUILT.put(server, old.seed());
        invalidateBoardViews(server, true);
    }

    public static void acceptPreview(MinecraftServer server) {
        ParkedBoard old = PARKED.remove(server);
        if (old == null) return;
        discard(old.level(), old.chunksPerSide());
        closeQuietly(old.level());
        closeAccess(old.access());
    }

    /** 仅在新服务进程首次加载时重新打开已保存的本局目录。 */
    public static Result resumeBoard(MinecraftServer server, long seed, String folder) {
        if (folder == null || folder.isEmpty()) return Result.fail("缺少本局棋盘目录");
        if (OWN_ACCESS.containsKey(server)) return Result.fail("沙盘已打开，不能重复加载");
        return replace(server, seed, folder, 0);
    }

    public static String boardFolder(MinecraftServer server) {
        var access = OWN_ACCESS.get(server);
        return access == null ? "" : access.getLevelId();
    }

    public static boolean hasRiverBoard(MinecraftServer server) {
        ServerLevel current = level(server);
        return current != null && current.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator
                && generator.boardTerrain() != null;
    }

    private static Result replace(MinecraftServer server, long seed, String folder, int oldChunksPerSide) {
        if (server == null) {
            return Result.fail("没有服务器实例");
        }
        long terrainSeed = seed == 0L ? server.getWorldData().worldGenOptions().seed() : seed;

        // 新局独立分配目录，重进只使用此存档上次记录的那一个。
        LevelStorageSource.LevelStorageAccess access = openAccess(server, folder);
        if (access == null) {
            return Result.fail("拿不到存档访问句柄，重建不了沙盘");
        }

        SandboxServerLevel level;
        try {
            LevelStem stem = stem(server, terrainSeed, SandboxParams.get().size());
            if (stem == null) {
                closeAccess(access);
                return Result.fail("注册表里缺沙盘维度类型或噪声配置");
            }
            ServerLevelData worldData =
                    new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData());
            SandboxServerLevel.armSeed(terrainSeed);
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
                    BiomeManager.obfuscateSeed(terrainSeed),
                    List.of(),
                    false,
                    null,
                    terrainSeed);
            } finally {
                SandboxServerLevel.disarmSeed();
            }
        } catch (Throwable t) {
            closeAccess(access);
            LOGGER.error("[worldbox] 重建沙盘层失败", t);
            return Result.fail("重建沙盘层失败：" + t);
        }

        ServerLevel old = server.forgeGetWorldMap().remove(SandboxDimension.KEY);
        var oldAccess = OWN_ACCESS.get(server);
        SandboxChunkManager.onLevelReplaced();
        if (old != null && oldChunksPerSide > 0) {
            PARKED.put(server, new ParkedBoard(old, oldAccess, BUILT.get(server), oldChunksPerSide));
        } else {
            if (old != null) {
                int discarded = discard(old);
                LOGGER.info("[worldbox] 切换沙盘：跳过旧层 {} 个未保存区块的刷盘", discarded);
                closeQuietly(old);
            }
            closeAccess(oldAccess);
        }
        OWN_ACCESS.put(server, access);
        server.forgeGetWorldMap().put(SandboxDimension.KEY, level);
        BUILT.put(server, terrainSeed);
        invalidateBoardViews(server, !folder.isEmpty());
        LOGGER.info("[worldbox] 沙盘已重建：种子 {}，目录 {}", terrainSeed, access.getDimensionPath(SandboxDimension.KEY));
        return Result.ok("沙盘已重建（种子 " + terrainSeed + "）");
    }

    private static void invalidateBoardViews(MinecraftServer server, boolean restored) {
        server.markWorldsDirty();
        CityBuilder.onLevelReplaced(server, restored);
        OverlayRefreshQueue.reset();
        SandboxHeightmapSender.invalidateCache();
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
     * <p>换局时保留旧区块的上次落盘内容，跳过关闭时的同步刷盘。
     * 一局 1024×1024 是 4096 个区块，建城、铺方块、跑模拟之后基本全是脏的。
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
        return discard(level, SandboxParams.get().chunksPerSide());
    }

    private static int discard(ServerLevel level, int side) {
        level.noSave = true;
        ServerChunkCache cache = level.getChunkSource();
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
     * <p>换局保留上次存下的实体数据，跳过关闭时的同步保存：
     * 实体存储丢到守护线程上，最多等 {@link #CLOSE_BUDGET_MS}。超时就把卡住的线程栈打进日志
     * （CI 上只能看日志，这一条很关键），然后继续重建 —— 新层用的是本局的独立目录，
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
     * 仍旧漏在堆里。换局保留上次存下的实体数据，所以这里跳过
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

    private static LevelStem stem(MinecraftServer server, long seed, int size) {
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
                SandboxChunkGenerator.forNewBoard(seed, size, server.registryAccess(), noiseSettings));
    }

    /** 只允许重开本存档下由 createTempDirectory 分配的棋盘目录。 */
    private static LevelStorageSource.LevelStorageAccess openAccess(MinecraftServer server, String folder) {
        try {
            Path root = OWN_ROOT.computeIfAbsent(server, s -> s
                    .getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                    .resolve("worldbox-sandbox"));
            Files.createDirectories(root);
            Path dir;
            if (folder.isEmpty()) {
                dir = Files.createTempDirectory(root, "round-");
            } else {
                if (!folder.matches("round-[0-9]{1,20}")) throw new IOException("棋盘目录名无效");
                dir = root.resolve(folder);
                if (!Files.isDirectory(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("找不到本局棋盘目录 " + dir);
                }
            }
            LevelStorageSource source = LevelStorageSource.createDefault(root);
            var created = source.validateAndCreateAccess(dir.getFileName().toString());
            LOGGER.info("[worldbox] 沙盘本局存档目录：{}", dir);
            return created;
        } catch (Throwable t) {
            LOGGER.error("[worldbox] 打不开沙盘的存档目录", t);
            return null;
        }
    }

    private static void closeAccess(LevelStorageSource.LevelStorageAccess access) {
        if (access == null) return;
        try {
            access.close();
        } catch (Exception failure) {
            LOGGER.warn("[worldbox] 释放沙盘目录锁失败", failure);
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

    /** 停服只关锁，保留当前局的区块。 */
    public static void clear(MinecraftServer server) {
        acceptPreview(server);
        BUILT.remove(server);
        closeAccess(OWN_ACCESS.remove(server));
        OWN_ROOT.remove(server);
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
