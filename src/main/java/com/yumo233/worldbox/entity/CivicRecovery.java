package com.yumo233.worldbox.entity;

import java.util.HashSet;
import java.util.Set;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;

/** 服务端主线程核对读档在途货物，并在居民到仓后入账。 */
final class CivicRecovery {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int ORE_CAPACITY = 16;
    private static final String RECOVERY_PREFIX = "读档核验：";

    enum Verification { VERIFIED, WAITING, INVALID }

    private CivicRecovery() {}

    static Verification reconcile(ServerLevel level, SimControl sim, CivicJob job) {
        if (job.stage == CivicJob.Stage.DONE || !job.hasCargo()) return Verification.VERIFIED;
        if (level == null || !SandboxDimension.isSandbox(level) || !job.active()) {
            return unverified(job, Verification.INVALID, "当前工单无法核对在途货物。");
        }
        if (!itemMatchesJob(job) || job.sourceBlocks == null || job.sourceBlocks.length == 0) {
            return unverified(job, Verification.INVALID, "缺少对应物资的来源格记录。");
        }
        if (!Double.isFinite(job.lastX) || !Double.isFinite(job.lastY) || !Double.isFinite(job.lastZ)) {
            return unverified(job, Verification.INVALID, "缺少搬运居民的有效位置记录。");
        }
        Set<Long> seen = new HashSet<>();
        Set<Long> replanted = new HashSet<>();
        for (long source : job.replantedBlocks) {
            if (job.kind != CivicJob.Kind.FARM || !replanted.add(source)) {
                return unverified(job, Verification.INVALID, "复种凭据的物资类型不符或田格重复。");
            }
        }
        for (long source : job.sourceBlocks) {
            BlockPos pos = BlockPos.of(source);
            if (!seen.add(source) || level.isOutsideBuildHeight(pos)) {
                return unverified(job, Verification.INVALID, "来源格记录重复或超出世界高度。");
            }
        }
        if (!seen.containsAll(replanted)) {
            return unverified(job, Verification.INVALID, "复种凭据包含未采收的田格。");
        }
        boolean farm = job.kind == CivicJob.Kind.FARM;
        long provenYield = farm ? FarmProduction.harvestYield(seen.size(), job.researchedHarvest) : seen.size();
        if ((long) job.amount + job.delivered > provenYield) {
            return unverified(job, Verification.INVALID, "在途数量超过来源格能够证明的产量。");
        }

        String waiting = null;
        for (long source : job.sourceBlocks) {
            BlockPos pos = BlockPos.of(source);
            var state = HarvestSite.state(level, pos);
            if (state == null) {
                if (waiting == null) waiting = "来源区块尚未加载，等待核对。采集格 " + pos.toShortString() + "。";
                continue;
            }
            if (farm && !CityBuilder.ownsFarmCrop(level.getServer(), job.cityId, pos)) {
                return unverified(job, Verification.INVALID, "来源田格权属已变化。采集格 " + pos.toShortString() + "。");
            }
            if (farm && !matchesFarmSource(state, replanted.contains(source))) {
                return unverified(job, Verification.INVALID, "来源田格与采后状态不符。采集格 " + pos.toShortString() + "。");
            }
            if (!farm && (job.kind == CivicJob.Kind.ORE ? !state.is(Blocks.STONE) : !state.isAir()) && waiting == null) {
                waiting = "来源格与采后状态不符。采集格 " + pos.toShortString() + "。";
            }
        }
        if (waiting != null) return unverified(job, Verification.WAITING, waiting);
        if (job.reason.startsWith(RECOVERY_PREFIX)) {
            job.reason = "";
            job.revision++;
        }
        LOGGER.info("[worldbox] 民生读档核验通过 工单={} 城={} 国={} 居民={} 物资={} 在途={} 来源格={} 位置=({},{},{}) 试玩刻={}",
                job.id, job.cityId, job.owner, job.worker, job.item, job.amount, seen.size(),
                job.lastX, job.lastY, job.lastZ, sim.trialTime());
        return Verification.VERIFIED;
    }

    static boolean matchesFarmSource(BlockState state, boolean replanted) {
        return state.isAir() || state.is(Blocks.WHEAT) && (replanted || !((CropBlock) Blocks.WHEAT).isMaxAge(state));
    }

    private static Verification unverified(CivicJob job, Verification result, String reason) {
        String message = RECOVERY_PREFIX + reason;
        if (!message.equals(job.reason)) {
            job.reason = message;
            job.revision++;
            LOGGER.warn("[worldbox] 民生读档核验待处理 工单={} 城={} 国={} 居民={} 物资={} 在途={} 原因={}",
                    job.id, job.cityId, job.owner, job.worker, job.item, job.amount, reason);
        }
        return result;
    }

    /** 采前保留同城同类物资已经占用的仓位。 */
    static int availableForHarvest(SimControl sim, City city, CivicJob job, String item) {
        long incoming = 0;
        for (CivicJob other : sim.civic().jobs()) {
            if (other != job && other.cityId == city.id && other.owner == city.polityId
                    && other.active() && other.hasCargo() && item.equals(other.item)) {
                incoming += other.amount;
            }
        }
        return (int) Math.max(0, receivable(sim.civic(), city, job, item) - incoming);
    }

    private static int receivable(CivicBook book, City city, CivicJob job, String item) {
        CivicBook.Town town = book.town(city.id);
        int receipts = town != null && (town.owner == city.polityId || town.owner == 0)
                ? received(town, item) : 0;
        int capacity = switch (item) {
            case "WOOD", "STONE" -> GatherTrip.MATERIAL_CAPACITY;
            case "GRAIN" -> Integer.MAX_VALUE;
            default -> ORE_CAPACITY;
        };
        return Math.min(capacity - Math.max(0, stock(city, item)),
                Integer.MAX_VALUE - Math.max(receipts, job.delivered));
    }

    /** 到仓由调用方确认。余额留给工人，结单由调用方负责。 */
    static int deposit(SimControl sim, City city, CivicJob job) {
        if (city == null || sim.city(city.id) != city || job.cityId != city.id || job.owner != city.polityId
                || job.stage != CivicJob.Stage.RETURNING || !job.hasCargo() || !itemMatchesJob(job) || job.verifySource
                || job.worker <= 0) return 0;
        CivicBook book = sim.civic();
        var resident = sim.resident(job.worker);
        if (resident == null || resident.cityId != city.id || book.worker(job.worker) != job) return 0;

        int stock = Math.max(0, stock(city, job.item));
        int quantity = Math.min(job.amount, receivable(book, city, job, job.item));
        if (quantity <= 0) return 0;

        if ("GRAIN".equals(job.item)) {
            if (!sim.deliverFood(city.id, quantity, false)) return 0;
            quantity = city.food - stock;
            if (quantity <= 0) return 0;
        }
        CivicBook.Town town = book.manage(city);
        switch (job.item) {
            case "WOOD" -> { city.wood = stock + quantity; town.wood += quantity; }
            case "STONE" -> { city.stone = stock + quantity; town.stone += quantity; }
            case "COAL" -> { city.coal = stock + quantity; town.coal += quantity; }
            case "IRON" -> { city.iron = stock + quantity; town.iron += quantity; }
            case "DIAMOND" -> { city.diamond = stock + quantity; town.diamond += quantity; }
            case "GRAIN" -> town.grain += quantity;
        }
        job.amount -= quantity;
        job.delivered += quantity;
        job.revision++;
        LOGGER.info("[worldbox] 民生实际入库 工单={} 城={} 国={} 居民={} 物资={} 本次={} 库存前={} 库存后={} 城累计={} 工单累计={} 仍在途={} 日={} 试玩刻={}",
                job.id, city.id, job.owner, job.worker, job.item, quantity, stock, stock(city, job.item),
                received(town, job.item), job.delivered, job.amount, sim.day(), sim.trialTime());
        return quantity;
    }

    private static boolean itemMatchesJob(CivicJob job) {
        if (job.kind == null || job.item == null) return false;
        return switch (job.kind) {
            case WOOD -> job.item.equals("WOOD");
            case STONE -> job.item.equals("STONE");
            case FARM -> job.item.equals("GRAIN");
            case ORE -> job.item.equals("COAL") || job.item.equals("IRON") || job.item.equals("DIAMOND");
        };
    }

    private static int stock(City city, String item) {
        return switch (item) {
            case "WOOD" -> city.wood;
            case "STONE" -> city.stone;
            case "COAL" -> city.coal;
            case "IRON" -> city.iron;
            case "DIAMOND" -> city.diamond;
            case "GRAIN" -> city.food;
            default -> throw new IllegalArgumentException(item);
        };
    }

    private static int received(CivicBook.Town town, String item) {
        return switch (item) {
            case "WOOD" -> town.wood;
            case "STONE" -> town.stone;
            case "COAL" -> town.coal;
            case "IRON" -> town.iron;
            case "DIAMOND" -> town.diamond;
            case "GRAIN" -> town.grain;
            default -> throw new IllegalArgumentException(item);
        };
    }
}
