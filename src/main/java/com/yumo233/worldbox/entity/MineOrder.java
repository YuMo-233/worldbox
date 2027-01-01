package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.FieldOrder;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.internal.FieldDestinations;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.worldgen.NaturalOreRegrowth;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Ore;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Position;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;

/** Offers a natural ore vein to the existing field garrison system. */
public final class MineOrder {
    private record Vein(Ore ore, List<Position> footprint, List<BlockPos> exposed) {
        boolean contains(int x, int z) {
            return footprint.stream().anyMatch(pos -> pos.x() == x && pos.z() == z);
        }
    }

    private record Site(Ore ore, BlockPos position) {}

    private MineOrder() {}

    /** Run on the server thread after the caller has authorized the source city. */
    public static String run(ServerLevel level, SimControl sim, City city) {
        if (level == null || !SandboxDimension.isSandbox(level) || !(sim instanceof SandboxSim sandbox)
                || !(level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator)
                || generator.boardTerrain() == null) {
            throw new IllegalArgumentException("这里没有可驻守的棋盘矿点。请进入沙盘后再下令。");
        }
        if (city == null || sim.city(city.id) != city) {
            throw new IllegalArgumentException("当前对局里找不到出发城，请重新选择本国城市。");
        }
        City home = city;
        if (sim.ending() != null) throw new IllegalArgumentException("这局已经结束，请开启新对局后再下令。");

        List<Vein> veins = survey(level, generator.boardTerrain(), home, FieldDestinations.range(sandbox, home));
        var reachable = FieldDestinations.reachable(sandbox, home);
        List<Site> choices = new ArrayList<>();
        for (Vein vein : veins) {
            // A foreign team stationed on this vein or already heading to it makes the vein contested.
            if (sim.armies().stream().anyMatch(army -> army.polityId != home.polityId && contests(army, vein))) continue;
            var existing = sim.armies().stream()
                    .filter(army -> army.polityId == home.polityId && garrisonFor(army, vein))
                    .filter(army -> FieldDestinations.open(sandbox, home.polityId,
                            army.fieldOrder.targetX(), army.fieldOrder.targetZ()))
                    .min(Comparator.comparingInt(army -> army.id));
            if (existing.isPresent()) {
                Army army = existing.get();
                return report(sim, army, vein.ore(), !vein.exposed().isEmpty());
            }
            vein.exposed().stream().filter(pos -> reachable.contains(pos.getX(), pos.getZ()))
                    .map(pos -> new Site(vein.ore(), pos)).forEach(choices::add);
        }
        var nearest = choices.stream().min(Comparator.<Site>comparingLong(site -> distance(home, site.position()))
                .thenComparingInt(site -> site.position().getX()).thenComparingInt(site -> site.position().getZ()));
        if (nearest.isEmpty()) {
            throw new IllegalArgumentException(home.name + "附近暂时没有确认能走到、无人争夺的露天矿点。"
                    + "可以等附近地形加载完再试，或换一座本国城市出发。");
        }

        Site mine = nearest.get();
        try {
            // One soldier is enough to hold an unoccupied site. Dispatch enforces the home reserve.
            var sent = sim.dispatchField(home.polityId, home.id, FieldOrder.Mode.GARRISON,
                    mine.position().getX(), mine.position().getZ(), 1);
            return "已从" + home.name + "派出小队 #" + sent.armyId() + "前往" + oreName(mine.ore()) + "矿点 "
                    + sent.order().targetX() + "," + sent.order().targetZ() + "。" + waiting(sim);
        } catch (IllegalArgumentException blocked) {
            throw new IllegalArgumentException(blocked.getMessage() + "。可等驻军恢复、空出小队名额，或换一座本国城市出发。");
        }
    }

    private static List<Vein> survey(ServerLevel level, SandboxBoardTerrain terrain, City home, int radius) {
        List<Vein> found = new ArrayList<>();
        int maxX = Math.min(terrain.size() - 1, home.x + radius) >> 4;
        int maxZ = Math.min(terrain.size() - 1, home.z + radius) >> 4;
        for (int cx = Math.max(0, home.x - radius) >> 4; cx <= maxX; cx++) {
            for (int cz = Math.max(0, home.z - radius) >> 4; cz <= maxZ; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                var generated = NaturalOreRegrowth.veinInLoadedChunk(level, cx, cz);
                if (generated.isPresent()) {
                    var vein = generated.get();
                    found.add(inspect(level, chunk, vein.ore(), vein.blocks()));
                } else {
                    SandboxSurfaceOres.candidateInChunk(terrain, cx, cz).ifPresent(vein ->
                            found.add(inspect(level, chunk, vein.ore(), vein.blocks())));
                }
            }
        }
        return found;
    }

    private static Vein inspect(ServerLevel level, LevelChunk chunk, Ore ore, List<Position> footprint) {
        var expected = switch (ore) {
            case COAL -> Blocks.COAL_ORE;
            case IRON -> Blocks.IRON_ORE;
            case DIAMOND -> Blocks.DIAMOND_ORE;
        };
        List<BlockPos> exposed = footprint.stream().map(pos -> new BlockPos(pos.x(), pos.y(), pos.z()))
                .filter(pos -> HarvestSite.inside(level, pos) && !CityBuilder.ownsBlock(level.getServer(), pos))
                .filter(pos -> chunk.getBlockState(pos).is(expected) && HarvestSite.standable(level, pos.above()))
                .toList();
        return new Vein(ore, footprint, exposed);
    }

    private static boolean contests(Army army, Vein vein) {
        return garrisonFor(army, vein) || army.strength > 0 && vein.contains(army.x, army.z);
    }

    private static boolean garrisonFor(Army army, Vein vein) {
        FieldOrder order = army.fieldOrder;
        return army.strength > 0 && order != null && order.mode() == FieldOrder.Mode.GARRISON
                && (order.state() == FieldOrder.State.OUTBOUND || order.state() == FieldOrder.State.GARRISONED)
                && vein.contains(order.targetX(), order.targetZ());
    }

    private static long distance(City home, BlockPos pos) {
        long dx = (long) home.x - pos.getX();
        long dz = (long) home.z - pos.getZ();
        return dx * dx + dz * dz;
    }

    private static String report(SimControl sim, Army army, Ore ore, boolean exposed) {
        FieldOrder order = army.fieldOrder;
        String mine = oreName(ore) + "矿点 " + order.targetX() + "," + order.targetZ();
        if (order.state() == FieldOrder.State.GARRISONED && !army.marching
                && army.x == order.targetX() && army.z == order.targetZ()) {
            return "小队 #" + army.id + "已抵达并驻守" + mine + "，现有 " + army.strength + " 人。"
                    + (exposed ? "" : "现场暂未确认有露出的矿石。");
        }
        if (!army.marching) {
            throw new IllegalArgumentException(sim.fieldReport(army.polityId, army.id)
                    + "请等陆路恢复，或撤回小队后换一座本国城市出发。");
        }
        return "小队 #" + army.id + "正在前往" + mine + "。" + waiting(sim);
    }

    /** 只读核对。只描述已经派出的队伍，从不借查询再次发兵。 */
    public static String report(SimControl sim, int self) {
        var lines = new ArrayList<String>();
        for (Army army : sim.armies()) {
            var order = army.fieldOrder;
            if (army.polityId != self || army.strength <= 0 || order == null
                    || order.mode() != FieldOrder.Mode.GARRISON) continue;
            String site = "（" + order.targetX() + "，" + order.targetZ() + "）";
            if (order.state() == FieldOrder.State.GARRISONED && !army.marching
                    && army.x == order.targetX() && army.z == order.targetZ())
                lines.add(site + "已有 " + army.strength + " 人到达并驻守。");
            else if (order.state() == FieldOrder.State.OUTBOUND) lines.add("前往" + site + "的驻守队还没到。");
        }
        return lines.isEmpty() ? "当前没有查到外出驻守的小队。" : "本国外派驻守情况：" + String.join("", lines)
                + "驻守能守住位置，开采另算。";
    }

    private static String waiting(SimControl sim) {
        return sim.speed() == 0 ? "对局现在暂停，恢复时间后小队才会继续走。" : "等小队到达后才算占住。";
    }

    private static String oreName(Ore ore) {
        return switch (ore) {
            case COAL -> "煤";
            case IRON -> "铁";
            case DIAMOND -> "钻石";
        };
    }
}
