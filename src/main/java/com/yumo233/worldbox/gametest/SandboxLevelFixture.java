package com.yumo233.worldbox.gametest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.LoggerChunkProgressListener;
import net.minecraft.Util;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.ServerLevelData;

import com.yumo233.worldbox.build.CityPlateOverlay;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

/**
 * GameTest 专用：给测试环境补建沙盘维度那一层。
 *
 * <p>正常进游戏时维度来自数据包（{@code data/worldbox/dimension/sandbox.json}），
 * 服务端启动流程会照着它建层。但 {@code GameTestServer} 是另一条启动路径 —— 它只拿 FLAT
 * 世界预设烘一个世界，数据包里注册的 {@code LEVEL_STEM} 会被直接丢掉，于是
 * {@code server.getLevel(worldbox:sandbox)} 永远是 {@code null}。</p>
 *
 * <p>所以这里手工补一层：先从注册表里取出 {@code worldbox:sandbox} 的维度类型和噪声配置
 * （worldgen 层 {@code GameTestServer} 是加载了的，缺的只是 {@code LEVEL_STEM}），拼出
 * {@link LevelStem}，按 {@code MinecraftServer#createLevels} 里同样的姿势建一个
 * {@link ServerLevel}，挂进服务器的世界表里。</p>
 *
 * <p>建出来的这层是纯内存世界（{@code noSave}），落盘目录独立成
 * {@code <存档目录>-worldbox-gametest-sandbox}，不会污染主存档。</p>
 */
public final class SandboxLevelFixture {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 测试期间靠这个强引用留住沙盘那层，别让 GC 给回收了。 */
    private static volatile ServerLevel sandboxLevel;

    private SandboxLevelFixture() {
    }

    /**
     * 拿沙盘维度。第一次调用会补建一层，之后直接复用。
     *
     * @return 沙盘 {@link ServerLevel}；注册表里缺东西时返回 {@code null}（由调用方判定失败）
     */
    public static ServerLevel get(MinecraftServer server) {
        ServerLevel existing = server.getLevel(SandboxDimension.KEY);
        if (existing != null) {
            sandboxLevel = existing;
            return existing;
        }
        ServerLevel created = create(server);
        if (created == null) {
            return null;
        }
        // 可能别的测试批次抢先建过了，那就用别人的。
        ServerLevel raced = server.getLevel(SandboxDimension.KEY);
        if (raced != null && raced != created) {
            return raced;
        }
        sandboxLevel = created;
        return created;
    }

    /**
     * 前置：把沙盘恢复成「刚生成」的干净状态。
     *
     * <p>必须排在拿 {@code ServerLevel} 之前调用：重建会关掉旧层，之后还拿旧引用写方块，
     * 等于往已经死掉的层里写。</p>
     *
     * <p>为什么不能只清服务状态就当作干净：{@code SculptService.reset} 只清内存里的按列覆盖表，
     * 真实方块已经在板子里了。不重建就会出现「高度图按原始噪声算、真方块是上一条用例捏过的」，
     * 之后所有「高度图 vs 真方块」的判据都会天然对不上。</p>
     *
     * <p>重建之后还必须把挂在高度图上的两类覆盖层一起清掉：按列雕塑覆盖与城市地坪。
     * 这两层都只管「这一列该报多高」，不参与方块落位；上一条用例留下的旧值会盖在刚重建的
     * 地形读数上，高度图就会报旧地形、真方块是新地形，两侧口径各说各话。</p>
     */
    public static void resetTerrain(MinecraftServer server) {
        // 前置：按世界种子重建，别沿用 builtSeed。自动开局那几轮会把对局种子换成随机值，
        // builtSeed 于是成了「上一轮的随机地形」，后面每个用例拿到的「干净地形」各不相同，
        // 造平地/建城/高度图判据随轮次漂。世界种子才是「刚生成的状态」。
        SandboxLevels.rebuild(server, server.getWorldData().worldGenOptions().seed());
        SculptService.reset(server);
        // 前置：注册是全局单例，别的用例把雕塑覆盖换成空实现后不会自己还原
        // （EnterHeightmapGameTest 就换过），这里把它接回去，免得雕塑改过的地形在高度图上读不到。
        SculptService.installHeightmapOverride();
        CityPlateOverlay.clearAll();
    }

    private static ServerLevel create(MinecraftServer server) {
        try {
            Holder<Biome> plains = server.registryAccess()
                    .registryOrThrow(Registries.BIOME)
                    .getHolderOrThrow(Biomes.PLAINS);

            // 维度类型 + 噪声配置都是数据包注册的，worldgen 层在 GameTestServer 里是齐的。
            Holder<DimensionType> dimensionType =
                    holder(server, Registries.DIMENSION_TYPE, SandboxDimension.ID, "维度类型");
            Holder<NoiseGeneratorSettings> noiseSettings =
                    holder(server, Registries.NOISE_SETTINGS, SandboxDimension.ID, "噪声配置");
            if (dimensionType == null || noiseSettings == null) {
                return null;
            }

            SandboxChunkGenerator generator =
                    new SandboxChunkGenerator(new FixedBiomeSource(plains), noiseSettings);
            LevelStem stem = new LevelStem(dimensionType, generator);

            Path levelDir = server.getWorldPath(LevelResource.ROOT)
                    .resolveSibling("worldbox-gametest-sandbox");
            // 每次测试都从零开始：上一次跑剩的区块存档会让地形「看起来没变」，
            // 调完 worldgen 参数还以为没生效。
            wipe(levelDir);
            Files.createDirectories(levelDir);
            LevelStorageSource source = LevelStorageSource.createDefault(levelDir.getParent());
            LevelStorageSource.LevelStorageAccess access =
                    source.createAccess(levelDir.getFileName().toString());

            // 照抄 MinecraftServer#createLevels 给非主世界那一层的姿势：
            // 派生自主世界存档数据的 DerivedLevelData + 空 CustomSpawner + 不计时 + 无随机序列。
            ServerLevelData worldData =
                    new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData());
            ServerLevel level = new ServerLevel(
                    server,
                    // dispatcher 必须是真正的线程池，不能传 server 本身：
                    // MinecraftServer 是 BlockableEventLoop，往它身上提交的任务只有主线程轮询才会跑，
                    // 而测试主线程正卡在 ServerChunkCache 的 managedBlock 里等区块 —— 会活锁。
                    // 原版 createLevels 这里用的也是 Util.backgroundExecutor()。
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
                    null);
            level.noSave = true;

            server.forgeGetWorldMap().put(SandboxDimension.KEY, level);
            server.markWorldsDirty();

            LOGGER.info("[worldbox-gametest] 已补建沙盘维度 {}（{}×{}，{} 个区块），noSave=true",
                    SandboxDimension.ID, SandboxParams.get().size(), SandboxParams.get().size(),
                    SandboxParams.get().totalChunks());
            return level;
        } catch (Throwable t) {
            LOGGER.error("[worldbox-gametest] 补建沙盘维度失败", t);
            return null;
        }
    }

    /** 递归删掉测试用的临时存档目录；不存在就什么都不做。 */
    private static void wipe(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static <T> Holder<T> holder(MinecraftServer server,
            ResourceKey<? extends Registry<T>> registryKey, ResourceLocation id, String what) {
        try {
            Registry<T> registry = server.registryAccess().registryOrThrow(registryKey);
            Holder<T> holder = registry.getHolder(ResourceKey.create(registryKey, id)).orElse(null);
            if (holder == null) {
                LOGGER.error("[worldbox-gametest] 注册表 {} 里没有 {}（{}）", registryKey.location(), id, what);
                return null;
            }
            return holder;
        } catch (Throwable t) {
            LOGGER.error("[worldbox-gametest] 取 {} {} 失败（{}）", registryKey.location(), id, what, t);
            return null;
        }
    }
}
