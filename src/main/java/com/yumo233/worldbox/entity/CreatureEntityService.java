package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureLedger;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 野兽真身的生成 / 回收（ADR 0024 第 4 节的近景活跃集）。
 *
 * <p>野兽表是<b>全量</b>的（{@code sim.creatureRosterCap} 上限内全在算），但世界里一次只让
 * {@code sim.creatureEntityCap} 个真身存在，且只在玩家 {@code sim.creatureEntityRadius} 格内。
 * 每 {@value #SCAN_INTERVAL_TICKS} tick 扫一次（1 秒），四件事：<b>回收</b>出半径的、
 * <b>压上限</b>、<b>补生成</b>活跃集里还没有真身的、<b>把真身摆到模拟层的位置上</b>。</p>
 *
 * <p>几条定死的取舍（与 {@code ResidentEntityService} 同一套语义）：</p>
 * <ul>
 *   <li><b>不在没加载的区块刷</b>：{@link ServerLevel#hasChunk} 为假就跳过，免得一趟扫描拉起整片地图；</li>
 *   <li><b>半径带 4 格滞回</b>：生成用 {@code radius}、回收用 {@code radius + 4}，否则站在边界的野兽每秒生灭一次；</li>
 *   <li><b>回收优先远的、再压上限</b>：超上限时按「离最近玩家的距离」从远到近丢，同距离按编号升序；</li>
 *   <li><b>被回收 ≠ 死亡</b>：{@code discard()} 不触发死亡事件，野兽表一条都不删，走回来重新生成。</li>
 * </ul>
 */
public final class CreatureEntityService {

    /** 扫描间隔（tick）。1 秒一次。 */
    static final int SCAN_INTERVAL_TICKS = 20;

    /** 回收半径比生成半径多出来的格数（滞回）。 */
    static final double RECYCLE_MARGIN = 4.0d;

    /** 真身与模拟坐标差超过这么多格才挪（省掉每轮无意义的 moveTo）。 */
    static final double POSITION_EPSILON = 0.05d;

    private CreatureEntityService() {}

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % SCAN_INTERVAL_TICKS != 0) {
            return;
        }
        ServerLevel level = server.getLevel(SandboxDimension.KEY);
        if (level == null) {
            return;
        }
        tick(level);
    }

    /** 一轮扫描。拆出来是为了让 GameTest 能直接调，不用等 tick 数对齐。 */
    static void tick(ServerLevel level) {
        int cap = Config.SIM_CREATURE_ENTITY_CAP.getAsInt();
        if (cap <= 0) {
            for (CreatureEntity creature : creaturesIn(level)) {
                recycle(creature, "cap0");
            }
            return;
        }

        double radius = Config.SIM_CREATURE_ENTITY_RADIUS.getAsDouble();
        double keepSq = sq(radius + RECYCLE_MARGIN);

        // ① 回收：出半径 / 没玩家
        for (CreatureEntity creature : creaturesIn(level)) {
            if (nearestPlayerDistSq(level, creature) > keepSq) {
                recycle(creature, "despawn");
            }
        }

        // ② 压上限（超了先丢最远的）
        enforceCap(level, cap);

        // ③ 补生成 + ④ 摆位置
        SandboxSim sim = SimHost.peek(level.getServer());
        if (sim == null) {
            return;
        }
        CreatureLedger ledger = sim.creatures();
        // 先按模拟坐标把已经存在的真身摆正（野兽死了就回收真身：它已不在表里）
        for (CreatureEntity entity : creaturesIn(level)) {
            Creature source = ledger.byId(entity.getCreatureId());
            if (source == null) {
                // 表里没有了 = 真的死了（被咬死 / 被守军打死）。这里只回收真身，不记账。
                recycle(entity, "gone");
                continue;
            }
            entity.setStateName(source.state.name());
            snapTo(level, entity, source.x, source.z);
        }

        if (level.players().isEmpty()) {
            return;
        }
        Set<Integer> present = creatureIds(level);
        int budget = cap - present.size();
        if (budget <= 0) {
            return;
        }
        List<SandboxSim.Spot> centers = new ArrayList<>(level.players().size());
        for (ServerPlayer player : level.players()) {
            centers.add(new SandboxSim.Spot(player.getX(), player.getZ()));
        }
        List<CreatureLedger.CreatureSpot> targets = ledger.activeSpots(centers, radius, budget + present.size());
        int spawned = 0;
        for (CreatureLedger.CreatureSpot spot : targets) {
            if (spawned >= budget) {
                break;
            }
            if (present.contains(spot.creature().id)) {
                continue;
            }
            if (spawn(level, spot)) {
                spawned++;
            }
        }
    }

    /**
     * 只留 {@code cap} 个真身，超出的按「离最近玩家从远到近」丢掉。返回丢掉了几个。
     *
     * <p>公开给 GameTest 直接用：不用把玩家挪来挪去，也能验证上限这条判据。</p>
     */
    public static int enforceCap(ServerLevel level, int cap) {
        if (cap < 0) {
            return 0;
        }
        List<CreatureEntity> all = creaturesIn(level);
        int excess = all.size() - cap;
        if (excess <= 0) {
            return 0;
        }
        all.sort(Comparator
                .comparingDouble((CreatureEntity creature) -> nearestPlayerDistSq(level, creature))
                .reversed()
                .thenComparingInt(CreatureEntity::getCreatureId));
        for (int i = 0; i < excess; i++) {
            recycle(all.get(i), "cap");
        }
        return excess;
    }

    /** 这个世界里所有野兽真身。{@code getAllEntities} 只看已加载的区块，正好是实体层关心的范围。 */
    public static List<CreatureEntity> creaturesIn(ServerLevel level) {
        List<CreatureEntity> out = new ArrayList<>();
        for (var entity : level.getAllEntities()) {
            if (entity instanceof CreatureEntity creature) {
                out.add(creature);
            }
        }
        return out;
    }

    /** 世界里已有的野兽编号集合（给「别重复生成同一头」用）。 */
    private static Set<Integer> creatureIds(ServerLevel level) {
        Set<Integer> ids = new HashSet<>();
        for (CreatureEntity creature : creaturesIn(level)) {
            ids.add(creature.getCreatureId());
        }
        return ids;
    }

    /** 生成一个野兽真身；位置来自模拟层算好的活跃集坐标。 */
    private static boolean spawn(ServerLevel level, CreatureLedger.CreatureSpot spot) {
        Creature source = spot.creature();
        int bx = Mth.floor(spot.x());
        int bz = Mth.floor(spot.z());
        if (!level.hasChunk(bx >> 4, bz >> 4)) {
            return false;
        }
        int by = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
        if (by <= level.getMinBuildHeight() + 1) {
            return false;
        }

        EntityType<? extends CreatureEntity> type = CreatureEntityTypes.typeFor(source.species.key());
        CreatureEntity entity = type.create(level);
        if (entity == null) {
            return false;
        }
        entity.moveTo(bx + 0.5d, by, bz + 0.5d, level.getRandom().nextFloat() * 360.0f, 0.0f);
        entity.setCreatureId(source.id);
        entity.setSpeciesKey(source.species.key());
        entity.setStateName(source.state.name());
        if (!level.addFreshEntity(entity)) {
            return false;
        }
        WorldBoxMod.LOGGER.debug("[worldbox] 野兽真身生成 creatureId={} species={} @{},{}",
                source.id, source.species.key(), bx, bz);
        return true;
    }

    /** 把真身摆到模拟坐标上：模拟层是权威，实体层只是跟着站。 */
    private static void snapTo(ServerLevel level, CreatureEntity entity, double x, double z) {
        if (Math.abs(entity.getX() - x) < POSITION_EPSILON && Math.abs(entity.getZ() - z) < POSITION_EPSILON) {
            return;
        }
        int bx = Mth.floor(x);
        int bz = Mth.floor(z);
        if (!level.hasChunk(bx >> 4, bz >> 4)) {
            return;
        }
        int by = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
        entity.moveTo(x, Math.max(by, level.getMinBuildHeight() + 1), z,
                entity.getYRot(), entity.getXRot());
    }

    /** 回收一个真身：直接 discard（不触发死亡事件），野兽表一条都不动。 */
    private static void recycle(CreatureEntity creature, String reason) {
        int creatureId = creature.getCreatureId();
        creature.discard();
        WorldBoxMod.LOGGER.debug("[worldbox] 野兽真身回收 creatureId={} reason={}", creatureId, reason);
    }

    private static double nearestPlayerDistSq(ServerLevel level, CreatureEntity creature) {
        if (level.players().isEmpty()) {
            return Double.MAX_VALUE;
        }
        double best = Double.MAX_VALUE;
        for (ServerPlayer player : level.players()) {
            if (player.level() != level) {
                continue;
            }
            best = Math.min(best, player.distanceToSqr(creature));
        }
        return best;
    }

    private static double sq(double value) {
        return value * value;
    }

    /** 诊断用：当前实体数 / 野兽表总数 / 上限 / 半径，一行给 {@code /worldbox sim creatures}。 */
    public static String describeCount(ServerLevel level, SandboxSim sim) {
        int cap = Config.SIM_CREATURE_ENTITY_CAP.getAsInt();
        int radius = Config.SIM_CREATURE_ENTITY_RADIUS.getAsInt();
        int entities = creaturesIn(level).size();
        int roster = sim == null ? 0 : sim.creatures().count();
        return "真身 " + entities + " · 同屏上限 " + cap + " · 半径 " + radius + "格 · 野兽表 " + roster + " 头";
    }

    /** 物种计数一行（读数用）：{@code 羊 22 / 狼 14 / 强盗 1}。 */
    public static String describeSpecies(CreatureLedger ledger) {
        StringBuilder sb = new StringBuilder();
        for (CreatureSpecies species : CreatureSpecies.ALL) {
            if (sb.length() > 0) {
                sb.append(" / ");
            }
            sb.append(displayName(species)).append(' ').append(ledger.countOf(species.key()));
        }
        return sb.toString();
    }

    /** 物种的中文名（读数用，不走语言文件：命令回执就是给开发看的）。 */
    public static String displayName(CreatureSpecies species) {
        return switch (species.key()) {
            case "sheep" -> "羊";
            case "wolf" -> "狼";
            case "bandit" -> "强盗";
            default -> species.key();
        };
    }
}
