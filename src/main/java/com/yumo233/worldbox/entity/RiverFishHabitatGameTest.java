package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.gametest.SandboxLevelFixture;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Salmon;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("realm_fishing")
@PrefixGameTestTemplate(false)
public final class RiverFishHabitatGameTest {
    private static final RealmMapPreset MAP = RealmMapPreset.RIVER_LAKES;
    private static final int WATER_Y = SandboxParams.SEA_LEVEL - 1;
    private static final ChunkPos HOME = new ChunkPos(379 >> 4, 501 >> 4);
    private static final ChunkPos UNLOADED = new ChunkPos(60, 60);
    static final net.minecraft.server.level.TicketType<ChunkPos> FISH_TICKET =
            net.minecraft.server.level.TicketType.create("worldbox_fish_test", java.util.Comparator.comparingLong(ChunkPos::toLong));

    @GameTest(template = "empty", batch = "realm_fishing_habitat", timeoutTicks = 1600)
    public static void river_lakes_replenishes_live_fish_and_saves_recovery(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        helper.assertTrue(server instanceof GameTestServer, "只在独立 GameTest 服务端重建棋盘");
        var scene = new Scene(helper, server);
        scene.checked(scene::open);
    }

    private static final class Scene {
        private final GameTestHelper helper;
        private final MinecraftServer server;
        private final SandboxParams previousParams = SandboxParams.get();
        private final List<ChunkPos> riverChunks = new ArrayList<>();
        private final List<ChunkPos> forced = new ArrayList<>();
        private ServerLevel previousLevel;
        private RiverFish.Population previousStock;
        private ServerLevel level;
        private SimControl sim;
        private SandboxChunkGenerator generator;
        private boolean previewOpened;
        private net.neoforged.neoforge.common.util.FakePlayer observer;
        private boolean cleaned;

        Scene(GameTestHelper helper, MinecraftServer server) {
            this.helper = helper;
            this.server = server;
        }

        void open() {
            previousLevel = SandboxLevelFixture.get(server);
            helper.assertTrue(previousLevel != null, "应能保留测试开始时的沙盘");
            previousStock = RiverFish.Population.get(previousLevel);
            // 先让服务器在原层初始化既有模拟，免得自动调度把临时河湖当作原盘。
            SimHost.get(server);
            SandboxParams.set(new SandboxParams(MAP.size()));
            var rebuilt = SandboxLevels.previewBoard(server, MAP.seed(), previousParams.chunksPerSide());
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            previewOpened = true;
            level = SandboxLevels.level(server);
            helper.assertTrue(level != null && level.getSeed() == MAP.seed(), "应实际打开河湖固定种子棋盘");
            helper.assertTrue(level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator,
                    "应使用正式沙盘区块生成器");
            generator = (SandboxChunkGenerator) level.getChunkSource().getGenerator();
            var terrain = generator.boardTerrain();
            helper.assertTrue(terrain != null && terrain.size() == 1024 && terrain.seed() == MAP.seed(),
                    "应由实际区块生成器生成 1024 河湖地形");
            // 补鱼从实际区块和生成器取地形，模拟参数只提供边长和开关。
            sim = SimHost.detachedSandbox(terrain.seed(), terrain.size());
            // 强载票只能保证区块存在。还需把真实玩家加入该层，令原版推进水里的鱼。
            observer = new net.neoforged.neoforge.common.util.FakePlayer(level,
                    new com.mojang.authlib.GameProfile(UUID.randomUUID(), "FishWatch"));
            observer.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
            observer.setNoGravity(true);
            observer.moveTo(379.5, WATER_Y + 12, 501.5, 0, 0);
            level.getChunkSource().addRegionTicket(FISH_TICKET, HOME, 3, HOME);
            for (int z = HOME.z - 1; z <= HOME.z + 1; z++) {
                for (int x = HOME.x - 1; x <= HOME.x + 1; x++) {
                    var chunk = new ChunkPos(x, z);
                    riverChunks.add(chunk);
                    if (level.setChunkForced(x, z, true)) forced.add(chunk);
                    level.getChunk(x, z);
                }
            }
            level.addNewPlayer(observer);
            helper.runAfterDelay(1, () -> checked(() -> waitForChunks(1200)));
        }

        void waitForChunks(int remaining) {
            var pending = riverChunks.stream().filter(chunk -> !chunkReady(chunk)).toList();
            if (pending.isEmpty()) {
                establishStock();
                return;
            }
            helper.assertTrue(remaining > 0, "河段地形未就绪或鱼巢未运行实体 tick " + pending.stream().map(chunk -> {
                var blocks = level.getChunkSource().getChunkNow(chunk.x, chunk.z);
                return chunk + " status=" + (blocks == null ? "unloaded" : blocks.getFullStatus())
                        + " entitiesLoaded=" + level.areEntitiesLoaded(chunk.toLong())
                        + " section=" + level.isNaturalSpawningAllowed(chunk) + " player=" + level.players().contains(observer)
                        + " ticking=" + level.isPositionEntityTicking(riverWaterPosition(chunk));
            }).toList());
            helper.runAfterDelay(1, () -> checked(() -> waitForChunks(remaining - 1)));
        }

        private boolean chunkReady(ChunkPos chunk) {
            return level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null
                    && level.areEntitiesLoaded(chunk.toLong())
                    // 周边八块供岸线与水深勘察，只有鱼巢本块会生成鱼，必须实际推进实体。
                    && (!HOME.equals(chunk) || level.isPositionEntityTicking(riverWaterPosition(chunk)));
        }

        private static BlockPos riverWaterPosition(ChunkPos chunk) {
            return new BlockPos(chunk.getMinBlockX(), WATER_Y, chunk.getMinBlockZ());
        }

        void establishStock() {
            var population = RiverFish.Population.get(level);
            long now = level.getGameTime();
            RiverFish.tick(level, sim);
            helper.assertTrue(population.size() == 0 && fishInHome().isEmpty(), "GameTest 的正式自动刷鱼应关闭");
            helper.assertTrue(level.getChunkSource().getChunkNow(UNLOADED.x, UNLOADED.z) == null,
                    "远端对照区块应未加载");
            replenish(UNLOADED, population, now);
            helper.assertTrue(level.getChunkSource().getChunkNow(UNLOADED.x, UNLOADED.z) == null
                    && population.size() == 0, "补鱼不能加载远端区块或预占名额");

            replenish(HOME, population, now);
            var fish = fishInHome();
            helper.assertTrue(!fish.isEmpty() && fish.size() <= 3 && fish.size() == population.size(),
                    "天然河段应按栖息地容量补入原版活鱼");
            for (Salmon salmon : fish) {
                var pos = salmon.blockPosition();
                helper.assertTrue(pos.getY() == WATER_Y && level.getBlockState(pos).is(Blocks.WATER)
                                && level.getBlockState(pos.above()).isAir(), "活鱼应出现在天然水面 " + pos);
                helper.assertTrue(RiverFish.edible(salmon) && !salmon.isNoAi() && salmon.isPersistenceRequired(),
                        "鱼应有原版 AI，可捕捉且会持久保存");
            }
            checkUnregisteredFish(fish.getFirst());
            replenish(HOME, population, now + 20);
            helper.assertTrue(population.size() == fish.size() && fishInHome().size() == fish.size(),
                    "满员河段再次扫描不能重复补鱼");
            var restored = readSavedStock();
            helper.assertTrue(restored.size() == fish.size()
                            && fish.stream().allMatch(salmon -> restored.contains(salmon.getUUID(), HOME.toLong()))
                            && restored.available(HOME.toLong(), fish.size(), now) == 0,
                    "磁盘鱼册恢复后应保留原鱼的 UUID 和已占用的河段名额");
            awaitSwimming(fish, 60);
        }

        private void awaitSwimming(List<Salmon> fish, int remaining) {
            if (fish.stream().allMatch(f -> f.isAlive() && f.tickCount > 0 && f.isInWater())) {
                checkRecovery(fish);
            } else {
                helper.assertTrue(remaining > 0, "原版活鱼应在水中实际运行实体 tick "
                        + fish.stream().map(f -> f.position() + " tick=" + f.tickCount + " wet=" + f.isInWater()
                                + " ticking=" + level.isPositionEntityTicking(f.blockPosition())
                                + " removed=" + f.getRemovalReason()).toList());
                helper.runAfterDelay(1, () -> checked(() -> awaitSwimming(fish, remaining - 1)));
            }
        }

        void checkUnregisteredFish(Salmon managed) {
            var introduced = EntityType.SALMON.create(level);
            helper.assertTrue(introduced != null, "应能创建原版鱼作为外来鱼对照");
            introduced.setPos(managed.position());
            helper.assertTrue(level.addFreshEntity(introduced), "应能将外来鱼放入同一片水域");
            try {
                helper.assertTrue(!RiverFish.edible(introduced), "外来活鱼不能成为捕鱼粮食");
                introduced.setFromBucket(true);
                introduced.getPersistentData().merge(managed.getPersistentData());
                helper.assertTrue(!RiverFish.edible(introduced), "有巢区标记却未登记的桶装鱼也不能成为粮食");
            } finally {
                introduced.discard();
            }
        }

        void checkRecovery(List<Salmon> fish) {
            long caughtAt = level.getGameTime();
            fish.forEach(Salmon::discard);
            var restored = readSavedStock();
            helper.assertTrue(restored.size() == 0, "实体离场应从持久鱼册扣掉原有活鱼");
            level.getDataStorage().set(RiverFish.Population.DATA_ID, restored);

            long readyAt = caughtAt + RiverFish.RECOVERY_TICKS;
            replenish(HOME, restored, readyAt - 1);
            helper.assertTrue(restored.size() == 0 && fishInHome().isEmpty(), "重新读盘后仍须等完三天冷却");

            // 鱼册中的其他河段名额代表当前未加载的鱼，直接填充以避免为测试生成整张地图。
            for (int i = 0; i < RiverFish.WORLD_CAP; i++) {
                restored.remember(new UUID(1, i), ChunkPos.asLong(i % 32, i / 32));
            }
            replenish(HOME, restored, readyAt);
            helper.assertTrue(restored.size() == RiverFish.WORLD_CAP && fishInHome().isEmpty(),
                    "即使河段已过冷却，未加载鱼占满全图名额时也不能补鱼");
            restored.lost(new UUID(1, 0), readyAt);
            replenish(HOME, restored, readyAt);
            var newFish = fishInHome();
            helper.assertTrue(restored.size() == RiverFish.WORLD_CAP && newFish.size() == 1
                    && RiverFish.edible(newFish.getFirst()), "满三天且全图有空位时应补进一条新的原版活鱼");
            restored.lost(new UUID(1, 1), readyAt);
            helper.assertTrue(readSavedStock().available(HOME.toLong(), 3, readyAt + 1) == 0,
                    "补进一条后，下一次恢复时间也应保存");
            newFish.getFirst().discard();

            cleanup();
            helper.assertTrue(SandboxLevels.level(server) == previousLevel
                            && RiverFish.Population.get(previousLevel) == previousStock,
                    "回到原棋盘后应恢复原有鱼册");
            helper.succeed();
        }

        private void replenish(ChunkPos home, RiverFish.Population population, long now) {
            RiverFish.replenishHome(level, generator, sim.size(), home, population, now);
        }

        private List<Salmon> fishInHome() {
            var water = new AABB(HOME.getMinBlockX(), WATER_Y - 4, HOME.getMinBlockZ(),
                    HOME.getMaxBlockX() + 1, WATER_Y + 3, HOME.getMaxBlockZ() + 1);
            return level.getEntitiesOfClass(Salmon.class, water);
        }

        private RiverFish.Population readSavedStock() {
            level.getDataStorage().save();
            IOUtilities.waitUntilIOWorkerComplete();
            var dataPath = SandboxLevels.directory(server).resolve("data");
            var storage = new DimensionDataStorage(dataPath.toFile(), server.getFixerUpper(), level.registryAccess());
            return RiverFish.Population.get(storage);
        }

        void checked(Runnable action) {
            try {
                action.run();
            } catch (RuntimeException | Error failure) {
                try {
                    cleanup();
                } catch (RuntimeException | Error cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
                throw failure;
            }
        }

        private void cleanup() {
            if (cleaned) return;
            cleaned = true;
            try {
                if (observer != null && !observer.isRemoved()) {
                    level.removePlayerImmediately(observer, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
                }
                level.getChunkSource().removeRegionTicket(FISH_TICKET, HOME, 3, HOME);
                forced.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
            } finally {
                try {
                    if (previewOpened) SandboxLevels.restorePreview(server);
                } finally {
                    SandboxParams.set(previousParams);
                }
            }
        }
    }
}
