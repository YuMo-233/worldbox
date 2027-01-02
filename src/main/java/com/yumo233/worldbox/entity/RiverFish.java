package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.WeakHashMap;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;

/** 沙盘淡水鱼群。实际水深决定栖息地，鱼以原版实体和世界存档跨区块保存。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID)
public final class RiverFish {
    static final int WORLD_CAP = 96;
    static final long RECOVERY_TICKS = 3L * 24_000;
    private static final int SCAN_PERIOD = 20;
    private static final int CHUNKS_PER_SCAN = 12;
    private static final int CHUNK_SIZE = 16;
    private static final int CHUNK_CAP = 3;
    static final int MARGIN = CHUNK_SIZE;
    static final int WIDTH = CHUNK_SIZE + 2 * MARGIN;
    private static final String HOME = "worldbox_river_fish_home";
    private static final Map<ServerLevel, LinkedHashSet<Long>> LOADED = new WeakHashMap<>();
    private static final Set<ServerLevel> GAMETEST_REPLENISHMENT = Collections.newSetFromMap(new WeakHashMap<>());

    private RiverFish() {}

    /** 长测可按棋盘启用正式鱼群轮询，仍沿用运行规则、区块与鱼巢的全部检查。 */
    public static void enableGameTestReplenishment(ServerLevel level, boolean enabled) {
        if (!(level.getServer() instanceof GameTestServer) || !SandboxDimension.isSandbox(level)) {
            throw new IllegalArgumentException("仅允许为独立 GameTest 的沙盘启用鱼群长测");
        }
        if (enabled) GAMETEST_REPLENISHMENT.add(level);
        else GAMETEST_REPLENISHMENT.remove(level);
    }

    public static boolean edible(Entity entity) {
        return entity != null && foodFish(entity) && entity.isAlive() && !entity.hasCustomName()
                && entity.level() instanceof ServerLevel level && SandboxDimension.isSandbox(level)
                && entity.getPersistentData().contains(HOME, Tag.TAG_LONG)
                && Population.get(level).contains(entity.getUUID(), entity.getPersistentData().getLong(HOME));
    }

    /** 为独立游戏测试里的人工鱼安排名额。须在实体成功入场后调用。 */
    static void registerTestFish(Entity fish) {
        if (!(fish.level() instanceof ServerLevel level) || !(level.getServer() instanceof GameTestServer)
                || !SandboxDimension.isSandbox(level) || !foodFish(fish) || !fish.isAlive()
                || level.getEntity(fish.getUUID()) != fish) {
            throw new IllegalArgumentException("只能登记独立 GameTest 沙盘中已入场的活鱼");
        }
        long home = fish.chunkPosition().toLong();
        fish.getPersistentData().putLong(HOME, home);
        Population.get(level).remember(fish.getUUID(), home);
    }

    private static boolean foodFish(Entity entity) {
        return entity.getType() == EntityType.SALMON || entity.getType() == EntityType.COD;
    }

    @SubscribeEvent
    public static void chunkLoaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && SandboxDimension.isSandbox(level)
                && event.getChunk() instanceof LevelChunk) {
            LOADED.computeIfAbsent(level, ignored -> new LinkedHashSet<>()).add(event.getChunk().getPos().toLong());
        }
    }

    @SubscribeEvent
    public static void chunkUnloaded(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var loaded = LOADED.get(level);
        if (loaded != null) loaded.remove(event.getChunk().getPos().toLong());
    }

    /** 统一由下列鱼群规则补充，防止原版在玩家身边另行补满。 */
    @SubscribeEvent
    public static void naturalSpawn(MobSpawnEvent.PositionCheck event) {
        if (event.getSpawnType() == MobSpawnType.NATURAL && foodFish(event.getEntity())
                && SandboxDimension.isSandbox(event.getEntity().level())) {
            event.setResult(MobSpawnEvent.PositionCheck.Result.FAIL);
        }
    }

    @SubscribeEvent
    public static void fishRemoved(EntityLeaveLevelEvent event) {
        Entity fish = event.getEntity();
        var reason = fish.getRemovalReason();
        if (reason != null && reason.shouldDestroy() && foodFish(fish)
                && event.getLevel() instanceof ServerLevel level && SandboxDimension.isSandbox(level)
                && fish.getPersistentData().contains(HOME, Tag.TAG_LONG)) {
            var population = Population.get(level);
            if (population.contains(fish.getUUID(), fish.getPersistentData().getLong(HOME))) {
                population.lost(fish.getUUID(), level.getGameTime());
            }
        }
    }

    public static void tick(ServerLevel level, SimControl sim) {
        long now = level.getGameTime();
        if (!SandboxDimension.isSandbox(level)
                || (level.getServer() instanceof GameTestServer && !GAMETEST_REPLENISHMENT.contains(level))
                || sim.creatureRosterCap() == 0
                || Config.SIM_CREATURE_RESPAWN_PER_DAY.getAsInt() == 0
                || !level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                || !(level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator)) return;
        var loaded = LOADED.get(level);
        if (loaded == null || loaded.isEmpty()) return;
        var population = Population.get(level);
        if (now < population.nextScan) return;
        population.nextScan = now + SCAN_PERIOD;
        int budget = Math.min(CHUNKS_PER_SCAN, loaded.size());
        for (int i = 0; i < budget && population.size() < WORLD_CAP; i++) {
            long home = loaded.removeFirst();
            ChunkPos chunk = new ChunkPos(home);
            if (chunk.x < 0 || chunk.z < 0 || chunk.getMinBlockX() >= sim.size()
                    || chunk.getMinBlockZ() >= sim.size()) continue;
            loaded.addLast(home);
            replenishHome(level, generator, sim.size(), chunk, population, now);
        }
    }

    private static boolean hasWaterSurface(LevelChunk chunk, int y) {
        var pos = new BlockPos.MutableBlockPos();
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        for (int z = z0; z < z0 + CHUNK_SIZE; z++) {
            for (int x = x0; x < x0 + CHUNK_SIZE; x++) {
                if (sourceWater(chunk.getBlockState(pos.set(x, y, z)))) return true;
            }
        }
        return false;
    }

    /** 单次栖息区补充。调用方负责停刷规则和轮询调度。 */
    static void replenishHome(ServerLevel level, SandboxChunkGenerator generator, int boardSize, ChunkPos home,
                              Population population, long now) {
        long homeKey = home.toLong();
        if (!level.areEntitiesLoaded(homeKey) || population.available(homeKey, CHUNK_CAP, now) == 0) return;
        int y = generator.getSeaLevel() - 1;
        // 完整区块和已加载的鱼册并不代表原版会运行这一列里的实体。
        if (!level.isPositionEntityTicking(new BlockPos(home.getMinBlockX(), y, home.getMinBlockZ()))) return;
        LevelChunk blockChunk = level.getChunkSource().getChunkNow(home.x, home.z);
        if (blockChunk == null || !hasWaterSurface(blockChunk, y)) return;
        int x0 = home.getMinBlockX() - MARGIN;
        int z0 = home.getMinBlockZ() - MARGIN;
        byte[] depth = survey(level, generator, boardSize, home, x0, y, z0);
        Habitat habitat = habitat(depth);
        int count = population.available(homeKey, habitat.capacity(), now);
        if (count == 0) return;
        List<Integer> sites = new ArrayList<>(habitat.sites());
        var random = new SplittableRandom(level.getSeed() ^ homeKey ^ now / RECOVERY_TICKS);
        for (int i = 0; i < count && !sites.isEmpty(); i++) {
            int site = sites.remove(random.nextInt(sites.size()));
            var fish = EntityType.SALMON.create(level);
            if (fish == null) return;
            fish.moveTo(x0 + site % WIDTH + 0.5, y + 0.12, z0 + site / WIDTH + 0.5);
            fish.setPersistenceRequired();
            fish.getPersistentData().putLong(HOME, homeKey);
            if (level.addFreshEntity(fish)) population.spawned(fish.getUUID(), homeKey, now);
        }
    }

    private static byte[] survey(ServerLevel level, SandboxChunkGenerator generator, int boardSize, ChunkPos home,
                                 int x0, int y, int z0) {
        var result = new byte[WIDTH * WIDTH];
        var chunks = new LevelChunk[3][3];
        for (int z = 0; z < 3; z++) {
            for (int x = 0; x < 3; x++) {
                int cx = home.x + x - 1;
                int cz = home.z + z - 1;
                if (cx >= 0 && cz >= 0 && cx * CHUNK_SIZE < boardSize && cz * CHUNK_SIZE < boardSize) {
                    chunks[z][x] = level.getChunkSource().getChunkNow(cx, cz);
                }
            }
        }
        var natural = generator.boardTerrain();
        var pos = new BlockPos.MutableBlockPos();
        for (int z = 0; z < WIDTH; z++) {
            for (int x = 0; x < WIDTH; x++) {
                int worldX = x0 + x;
                int worldZ = z0 + z;
                if (worldX <= 0 || worldZ <= 0 || worldX >= boardSize - 1 || worldZ >= boardSize - 1) continue;
                LevelChunk chunk = chunks[((worldZ >> 4) - home.z) + 1][((worldX >> 4) - home.x) + 1];
                if (chunk == null) continue;
                BlockState surface = chunk.getBlockState(pos.set(worldX, y, worldZ));
                BlockState above = chunk.getBlockState(pos.setY(y + 1));
                if (drySolid(surface)) {
                    boolean lowBank = above.isAir() && chunk.getBlockState(pos.setY(y + 2)).isAir();
                    boolean terracedBank = drySolid(above) && chunk.getBlockState(pos.setY(y + 2)).isAir()
                            && chunk.getBlockState(pos.setY(y + 3)).isAir();
                    if (lowBank || terracedBank) result[z * WIDTH + x] = -1;
                } else if (sourceWater(surface) && above.isAir()) {
                    BlockState floor = chunk.getBlockState(pos.setY(y - 1));
                    int originalDepth;
                    if (natural != null) {
                        originalDepth = y - natural.topSolidAt(worldX, worldZ);
                    } else {
                        var original = generator.getBaseColumn(worldX, worldZ, level, level.getChunkSource().randomState());
                        originalDepth = !sourceWater(original.getBlock(y)) ? 0
                                : sourceWater(original.getBlock(y - 1)) ? 2 : 1;
                    }
                    if (originalDepth >= 2 && sourceWater(floor)) {
                        BlockState below = chunk.getBlockState(pos.setY(y - 2));
                        if (sourceWater(below) || drySolid(below) && !below.is(Blocks.FARMLAND)) {
                            result[z * WIDTH + x] = 2;
                        }
                    } else if (originalDepth >= 1 && drySolid(floor) && !floor.is(Blocks.FARMLAND)) {
                        result[z * WIDTH + x] = 1;
                    }
                }
            }
        }
        return result;
    }

    private static boolean sourceWater(BlockState block) {
        return block.is(Blocks.WATER) && block.getFluidState().isSource();
    }

    private static boolean drySolid(BlockState block) {
        return block.blocksMotion() && block.getFluidState().isEmpty() && !block.is(BlockTags.ICE);
    }

    record Habitat(int capacity, List<Integer> sites) {}

    /** 连通水域须含至少一片 2×3 的双层源水。只在巢区内选鱼位，优先选择靠岸浅水。 */
    static Habitat habitat(byte[] depth) {
        var shore = new ArrayList<Integer>();
        var open = new ArrayList<Integer>();
        var used = new boolean[depth.length];
        var queue = new int[depth.length];
        int carryingArea = 0;
        for (int site = 0; site < depth.length; site++) {
            if (depth[site] <= 0 || used[site]) continue;
            used[site] = true;
            queue[0] = site;
            int length = 1;
            boolean wide = false;
            for (int i = 0; i < length; i++) {
                int at = queue[i];
                int x = at % WIDTH;
                int z = at / WIDTH;
                wide |= deepRectangle(depth, x, z, 2, 3) || deepRectangle(depth, x, z, 3, 2);
                if (x > 0) length = enqueue(depth, used, queue, length, at - 1);
                if (x + 1 < WIDTH) length = enqueue(depth, used, queue, length, at + 1);
                if (z > 0) length = enqueue(depth, used, queue, length, at - WIDTH);
                if (z + 1 < WIDTH) length = enqueue(depth, used, queue, length, at + WIDTH);
            }
            if (!wide) continue;
            for (int i = 0; i < length; i++) {
                int at = queue[i];
                int x = at % WIDTH;
                int z = at / WIDTH;
                if (x < MARGIN || z < MARGIN || x >= WIDTH - MARGIN || z >= WIDTH - MARGIN) continue;
                if (depth[at] == 2) {
                    open.add(at);
                    carryingArea += 2;
                } else {
                    carryingArea++;
                    if (depth[at - 1] == -1 || depth[at + 1] == -1
                            || depth[at - WIDTH] == -1 || depth[at + WIDTH] == -1) shore.add(at);
                }
            }
        }
        List<Integer> sites = shore.isEmpty() ? open : shore;
        int capacity = Math.min(sites.size(), shore.isEmpty() ? 1 : Math.min(CHUNK_CAP, 1 + carryingArea / 90));
        return new Habitat(capacity, sites);
    }

    private static int enqueue(byte[] depth, boolean[] used, int[] queue, int length, int site) {
        if (depth[site] <= 0 || used[site]) return length;
        used[site] = true;
        queue[length] = site;
        return length + 1;
    }

    private static boolean deepRectangle(byte[] depth, int x, int z, int width, int height) {
        if (x + width > WIDTH || z + height > WIDTH) return false;
        for (int dz = 0; dz < height; dz++) {
            for (int dx = 0; dx < width; dx++) {
                if (depth[(z + dz) * WIDTH + x + dx] != 2) return false;
            }
        }
        return true;
    }

    /** UUID 保留到鱼被捕或死亡。实体跨区块游动、区块卸载及重新进档都不腾出名额。 */
    static final class Population extends SavedData {
        static final String DATA_ID = "worldbox_river_fish";
        private final Map<UUID, Long> fish = new HashMap<>();
        private final Map<Long, Integer> byHome = new HashMap<>();
        private final Map<Long, Long> readyAt = new HashMap<>();
        private long nextScan;

        static Population get(ServerLevel level) {
            return get(level.getDataStorage());
        }

        static Population get(DimensionDataStorage storage) {
            return storage.computeIfAbsent(new Factory<>(Population::new, Population::load), DATA_ID);
        }

        static Population load(CompoundTag tag, HolderLookup.Provider registries) {
            var population = new Population();
            var fish = tag.getList("fish", Tag.TAG_COMPOUND);
            for (int i = 0; i < fish.size(); i++) {
                var entry = fish.getCompound(i);
                if (entry.hasUUID("id")) population.remember(entry.getUUID("id"), entry.getLong("home"));
            }
            var recovery = tag.getList("recovery", Tag.TAG_COMPOUND);
            for (int i = 0; i < recovery.size(); i++) {
                var entry = recovery.getCompound(i);
                population.readyAt.put(entry.getLong("home"), entry.getLong("time"));
            }
            return population;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            var stock = new ListTag();
            fish.forEach((id, home) -> {
                var entry = new CompoundTag();
                entry.putUUID("id", id);
                entry.putLong("home", home);
                stock.add(entry);
            });
            var recovery = new ListTag();
            readyAt.forEach((home, time) -> {
                var entry = new CompoundTag();
                entry.putLong("home", home);
                entry.putLong("time", time);
                recovery.add(entry);
            });
            tag.put("fish", stock);
            tag.put("recovery", recovery);
            return tag;
        }

        int size() {
            return fish.size();
        }

        boolean contains(UUID id, long home) {
            Long savedHome = fish.get(id);
            return savedHome != null && savedHome == home;
        }

        int available(long home, int capacity, long now) {
            long ready = readyAt.getOrDefault(home, 0L);
            if (now < ready) return 0;
            int room = Math.min(capacity - byHome.getOrDefault(home, 0), WORLD_CAP - size());
            return Math.max(0, ready == 0 ? room : Math.min(room, 1));
        }

        void remember(UUID id, long home) {
            if (fish.putIfAbsent(id, home) != null) return;
            byHome.merge(home, 1, Integer::sum);
            setDirty();
        }

        void spawned(UUID id, long home, long now) {
            remember(id, home);
            if (readyAt.containsKey(home)) readyAt.put(home, now + RECOVERY_TICKS);
        }

        void lost(UUID id, long now) {
            Long home = fish.remove(id);
            if (home == null) return;
            byHome.computeIfPresent(home, (key, count) -> count == 1 ? null : count - 1);
            readyAt.put(home, now + RECOVERY_TICKS);
            setDirty();
        }
    }
}
