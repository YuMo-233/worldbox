package com.yumo233.worldbox.build;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.yumo233.worldbox.entity.CivicWork;
import com.yumo233.worldbox.entity.MineLabour;
import com.yumo233.worldbox.entity.MineSurvey;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicSites.Mine;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.phys.AABB;

/** 已确认的矿棚按格施工，完工后接入民生采矿工单。 */
public final class MineWorks {
    public static final int WOOD_COST = 4;
    public static final int STONE_COST = 3;
    private static final int BUILD_GAP = 6;
    private static final int MINE_RETRY = 40;
    private static final Map<Mine, Work> WORK = new WeakHashMap<>();

    private static final class Work {
        final List<Map.Entry<BlockPos, BlockState>> blocks;
        final MineLabour labour = new MineLabour();
        long nextOreCheck;
        long lastPlacement = Long.MIN_VALUE;
        long lastTick = Long.MIN_VALUE;

        Work(Mine mine) {
            blocks = List.copyOf(MineBlueprint.blocks(mine.baseX, mine.baseY, mine.baseZ, mine.turn).entrySet());
        }
    }

    private MineWorks() {}

    public static CivicWork.Result request(ServerLevel level, SimControl sim, City city, int x, int z) {
        if (!sim.usesPhysicalFood() || !SandboxDimension.isSandbox(level) || !MineLabour.validCity(sim, city)) {
            return CivicWork.Result.blocked("需要选择本局有居民的出发城。");
        }
        var site = MineSurvey.inspect(level, sim, city, x, z, true);
        if (!site.ok()) return CivicWork.Result.blocked(site.message());
        Mine mine;
        try {
            mine = sim.civic().sites.addMine(city.id, city.polityId, site.x(), site.z(),
                    site.baseX(), site.baseY(), site.baseZ(), site.turn());
        } catch (IllegalArgumentException unavailable) {
            return CivicWork.Result.blocked(unavailable.getMessage());
        }
        sim.civic().manage(city);
        mine.issue = city.wood < WOOD_COST || city.stone < STONE_COST ? supplies(city) : "已登记，等待有空的居民到场。";
        return CivicWork.Result.accepted("矿场 #" + mine.id + " 已登记，绑定露头（" + mine.x + "，"
                + mine.z + "）。施工用 4 木材和 3 石料。" + mine.issue);
    }

    public static void pause(SimControl sim) {
        for (Mine mine : sim.civic().sites.mines()) {
            Work work = WORK.get(mine);
            if (work != null) work.labour.release(sim);
        }
    }

    public static void tick(ServerLevel level, SimControl sim) {
        if (!sim.usesPhysicalFood() || !SandboxDimension.isSandbox(level)) return;
        boolean running = sim.speed() > 0 && sim.ending() == null;
        long now = level.getGameTime();
        for (Mine mine : sim.civic().sites.mines()) {
            City city = sim.city(mine.cityId);
            Work existing = WORK.get(mine);
            if (!running || mine.stopped || !MineLabour.validCity(sim, city) || city.polityId != mine.owner) {
                if (existing != null) existing.labour.release(sim);
                if (mine.stopped) MineLabour.stopBoundJob(level, sim, mine);
                continue;
            }
            Work work = WORK.computeIfAbsent(mine, Work::new);
            if (work.lastTick == now) continue;
            work.lastTick = now;
            if (mine.complete) {
                work.labour.release(sim);
                if (now >= work.nextOreCheck) {
                    work.nextOreCheck = now + MINE_RETRY;
                    int previousJob = mine.jobId;
                    MineLabour.dispatchOre(level, sim, city, mine);
                    if (previousJob != 0 && previousJob != mine.jobId) {
                        work.nextOreCheck = now + MINE_RETRY * 2;
                    }
                }
                continue;
            }
            build(level, sim, city, mine, work, now);
        }
    }

    private static void build(ServerLevel level, SimControl sim, City city, Mine mine, Work work, long now) {
        if (!mine.paid && (city.wood < WOOD_COST || city.stone < STONE_COST)) {
            mine.issue = supplies(city);
            work.labour.release(sim);
            if (Math.floorMod(now + mine.id, 20L) == 0) {
                MineLabour.requestMaterials(level, sim, city, city.wood < WOOD_COST, city.stone < STONE_COST);
            }
            return;
        }
        if (mine.paid && mine.progress == work.blocks.size()) {
            complete(sim, mine, work);
            return;
        }
        if (mine.progress < 0 || mine.progress >= work.blocks.size()) {
            mine.issue = "施工记录和工棚蓝图不符。";
            work.labour.release(sim);
            return;
        }
        BlockPos base = new BlockPos(mine.baseX, mine.baseY, mine.baseZ);
        MineLabour.loadSite(level, city, base);
        var step = work.blocks.get(mine.progress);
        BlockPos target = step.getKey();
        BlockState expected = step.getValue();
        String issue = MineLabour.checkSite(level, sim, city, mine, base, target);
        if (!issue.isEmpty()) {
            mine.issue = issue;
            work.labour.release(sim);
            return;
        }
        BlockState current = level.getBlockState(target);
        boolean alreadyPlaced = mine.paid && current.equals(expected);
        if (!current.getFluidState().isEmpty() || NodeEvaluator.isBurningBlock(current)
                || !current.isAir() && !current.canBeReplaced() && !alreadyPlaced) {
            mine.issue = "工棚施工格被其他方块占用，等待清理。";
            work.labour.release(sim);
            return;
        }
        if (alreadyPlaced) {
            advance(sim, mine, work, now);
            return;
        }
        if (!work.labour.ready(level, sim, city, mine, base, target, expected)) {
            mine.issue = "等待有空的居民到场施工。";
            return;
        }
        mine.issue = "居民正在施工。";
        if (work.lastPlacement != Long.MIN_VALUE && now - work.lastPlacement < BUILD_GAP) return;
        if (!expected.getCollisionShape(level, target).isEmpty()
                && !level.getEntitiesOfClass(LivingEntity.class, new AABB(target).deflate(0.01)).isEmpty()) return;
        boolean first = !mine.paid;
        if (first && !city.consumeConstructionResources(WOOD_COST, STONE_COST)) return;
        if (!level.setBlock(target, expected, Block.UPDATE_ALL)) {
            if (first) {
                city.wood += WOOD_COST;
                city.stone += STONE_COST;
            }
            return;
        }
        mine.paid = true;
        work.labour.placed(level, city, mine, target, expected);
        advance(sim, mine, work, now);
    }

    private static void advance(SimControl sim, Mine mine, Work work, long now) {
        work.lastPlacement = now;
        mine.progress++;
        if (mine.progress == work.blocks.size()) complete(sim, mine, work);
    }

    private static void complete(SimControl sim, Mine mine, Work work) {
        mine.complete = true;
        mine.issue = "工棚完工，等待矿工。";
        work.labour.release(sim);
    }

    private static String supplies(City city) {
        return "等候施工材料入库，还缺 " + Math.max(0, WOOD_COST - city.wood) + " 木材和 "
                + Math.max(0, STONE_COST - city.stone) + " 石料。";
    }
}
