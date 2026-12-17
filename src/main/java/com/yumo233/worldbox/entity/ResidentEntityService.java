package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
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
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 实体层的生成 / 回收（Item 110 B4 / G211-9、G211-10）。
 *
 * <p>模拟名册是<b>全量</b>的（几千人也算得动，纸片层照画），但世界里一次只让
 * {@link Config#RESIDENT_ENTITY_CAP} 个真身存在，且只在玩家
 * {@link Config#RESIDENT_ENTITY_RADIUS} 格内。节奏是每 {@value #SCAN_INTERVAL_TICKS} tick
 * 扫一次（1 秒），三件事：<b>回收</b>出半径的、<b>压上限</b>、<b>补生成</b>活跃集里还没有真身的人。</p>
 *
 * <p>几条定死的取舍：</p>
 * <ul>
 *   <li><b>不在没加载的区块刷人</b>：{@link ServerLevel#hasChunk} 为假就跳过。否则一趟扫描会把
 *       整片地图的区块拉起来，卡顿就变成「实体层一开就掉帧」。</li>
 *   <li><b>半径带 4 格滞回</b>：生成用 {@code radius}，回收用 {@code radius + 4}。同一条半径会让
 *       站在边界上的居民每秒生灭一次，肉眼是闪烁、日志是刷屏。</li>
 *   <li><b>回收优先远的、再压上限</b>：超上限时按「离最近玩家的距离」从远到近丢，
 *       近处的永远留下。同距离按居民编号升序，结果可复现。</li>
 *   <li><b>被回收 ≠ 死亡</b>：{@code discard()} 不触发 {@code LivingDeathEvent}，
 *       名册不变、纸片层照旧画，走回来就重新生成 —— 玩家看到的只是「远处的真身换成轮廓」。</li>
 * </ul>
 */
public final class ResidentEntityService {

    /** 扫描间隔（tick）。1 秒一次；更快没必要，玩家走 64 格要好几秒。 */
    static final int SCAN_INTERVAL_TICKS = 20;

    /** 回收半径比生成半径多出来的格数（滞回）。 */
    static final double RECYCLE_MARGIN = 4.0d;

    private ResidentEntityService() {}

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
        int cap = Config.RESIDENT_ENTITY_CAP.get();
        if (cap <= 0) {
            // cap=0 = 关掉实体层：已经在场的也回收掉，别留上一轮跑出来的孤儿。
            for (AbstractResident resident : residentsIn(level)) {
                recycle(resident, "cap0");
            }
            return;
        }

        double radius = Config.RESIDENT_ENTITY_RADIUS.get();
        double keepSq = sq(radius + RECYCLE_MARGIN);

        // ① 回收：出半径 / 没玩家 / 不在这个世界了
        for (AbstractResident resident : residentsIn(level)) {
            double distSq = nearestPlayerDistSq(level, resident);
            if (distSq > keepSq) {
                recycle(resident, "despawn");
            }
        }

        // ② 压上限（超了先丢最远的）
        enforceCap(level, cap);

        SimControl sim = SimHost.peek(level.getServer());
        if (sim == null) {
            return;
        }

        // ③ 同步已在场的人：把模拟坐标下发给真身，让它自己追过去（摆腿 / 转身）。
        //    这一步以前根本没有——居民生成时 moveTo 到一个随机朝向的点，之后就永远站着，
        //    这就是「居民站桩」的根因。现在每轮把模拟坐标推给真身，由 SimAgentEntity 负责逼近。
        syncPresent(level, sim, radius);

        // ④ 补生成：活跃集里还没有真身的人
        if (level.players().isEmpty()) {
            return;
        }
        Set<Integer> present = residentIds(level);
        int budget = cap - present.size();
        if (budget <= 0) {
            return;
        }
        List<SimControl.Point> centers = new ArrayList<>(level.players().size());
        for (ServerPlayer player : level.players()) {
            centers.add(new SimControl.Point(player.getX(), player.getZ()));
        }
        // 已经在场的人会占掉返回列表的名额，所以多要 present.size() 个。
        List<SimControl.ResidentPin> targets =
                sim.activeResidentPins(centers, radius, budget + present.size());
        int spawned = 0;
        for (SimControl.ResidentPin spot : targets) {
            if (spawned >= budget) {
                break;
            }
            if (present.contains(spot.residentId())) {
                continue;
            }
            if (spawn(level, sim, spot)) {
                spawned++;
            }
        }
    }

    /**
     * 把已在场的居民真身朝模拟坐标推一步（每轮扫描一次）。
     *
     * <p>模拟坐标仍由门面 {@link SimControl#activeResidentPins} 算，这里只是「读出来、下发」，
     * 一步都不改。真身拿到目标后由 {@link SimAgentEntity#aiStep()} 每 tick 连续逼近，
     * 于是腿会摆、朝向跟着走的方向。</p>
     *
     * <p>只同步「这一轮活跃集里还算得到」的人：算不到的（离玩家太远、城没了）保持上一次目标不动，
     * 等回收那一步把它丢掉，不会因为一次算不到就瞬移。</p>
     */
    private static void syncPresent(ServerLevel level, SimControl sim, double radius) {
        if (level.players().isEmpty()) {
            return;
        }
        List<SimControl.Point> centers = new ArrayList<>(level.players().size());
        for (ServerPlayer player : level.players()) {
            centers.add(new SimControl.Point(player.getX(), player.getZ()));
        }
        syncPresentFrom(level, sim, centers, radius);
    }

    /**
     * 扫一轮：把活跃集里算出来的放置点下发给在场真身。
     *
     * <p>圆心由调用方给（{@code syncPresent} 用真实玩家位置，用例给固定点），其余同一段逻辑。
     * 下发走 {@link AbstractResident#setFallbackTargetIfIdle}：行为层握着目标时让路，
     * 模拟层只在它闲着时兜底。</p>
     */
    public static void syncPresentFrom(ServerLevel level, SimControl ctl,
                                       Collection<?> centers, double radius) {
        List<AbstractResident> present = residentsIn(level);
        if (present.isEmpty()) {
            return;
        }
        // 活跃集按「离玩家最近的若干人」算，这里要覆盖所有在场的人，所以 limit 给足。
        List<SimControl.ResidentPin> spots =
                ctl.activeResidentPinsAny(centers, radius, present.size());
        java.util.Map<Integer, SimControl.ResidentPin> byId = new java.util.HashMap<>(spots.size());
        for (SimControl.ResidentPin spot : spots) {
            byId.put(spot.residentId(), spot);
        }
        for (AbstractResident resident : present) {
            SimControl.ResidentPin spot = byId.get(resident.getResidentId());
            if (spot != null) {
                resident.setFallbackTargetIfIdle(spot.x(), spot.z());
            }
        }
    }

    /**
     * 只留 {@code cap} 个居民真身，超出的按「离最近玩家从远到近」丢掉。返回丢掉了几个。
     *
     * <p>公开给 GameTest 直接用：不用把玩家挪来挪去，也能验证上限这条判据。</p>
     */
    public static int enforceCap(ServerLevel level, int cap) {
        if (cap < 0) {
            return 0;
        }
        List<AbstractResident> all = residentsIn(level);
        int excess = all.size() - cap;
        if (excess <= 0) {
            return 0;
        }
        // 远的先丢；同距离按居民编号升序（可复现）。
        all.sort(Comparator
                .comparingDouble((AbstractResident resident) -> nearestPlayerDistSq(level, resident))
                .reversed()
                .thenComparingInt(AbstractResident::getResidentId));
        for (int i = 0; i < excess; i++) {
            recycle(all.get(i), "cap");
        }
        return excess;
    }

    /** 这个世界里所有居民真身。{@code getAllEntities} 只看已加载的区块，正好是实体层关心的范围。 */
    public static List<AbstractResident> residentsIn(ServerLevel level) {
        List<AbstractResident> out = new ArrayList<>();
        for (var entity : level.getAllEntities()) {
            if (entity instanceof AbstractResident resident) {
                out.add(resident);
            }
        }
        return out;
    }

    /** 世界里已有的居民编号集合（给「别重复生成同一个人」用）。 */
    private static Set<Integer> residentIds(ServerLevel level) {
        Set<Integer> ids = new HashSet<>();
        for (AbstractResident resident : residentsIn(level)) {
            ids.add(resident.getResidentId());
        }
        return ids;
    }

    /** 生成一个居民真身；位置来自模拟层算好的活跃集坐标，种族 / 皮肤主人 / 名字都从王国表取。 */
    private static boolean spawn(ServerLevel level, SimControl sim, SimControl.ResidentPin spot) {
        Resident resident = sim.resident(spot.residentId());
        if (resident == null) {
            return false;
        }
        int bx = Mth.floor(spot.x());
        int bz = Mth.floor(spot.z());
        if (!level.hasChunk(bx >> 4, bz >> 4)) {
            // 不为了刷人把区块拉起来：这一轮跳过，等他走近了下一轮再说。
            return false;
        }
        int by = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
        if (by <= level.getMinBuildHeight() + 1) {
            return false;
        }

        City city = sim.city(resident.cityId);
        Polity polity = city == null ? null : sim.polity(city.polityId);
        String race = polity == null || polity.race.isEmpty() ? RaceProfile.HUMAN.key() : polity.race;

        EntityType<? extends AbstractResident> type = ResidentEntityTypes.typeFor(race);
        AbstractResident entity = type.create(level);
        if (entity == null) {
            return false;
        }
        entity.moveTo(bx + 0.5d, by, bz + 0.5d, level.getRandom().nextFloat() * 360.0f, 0.0f);
        // 生成位置就是模拟坐标，先把目标钉在脚下，下一轮 syncPresent 再按活跃集刷新。
        entity.setSimTarget(spot.x(), spot.z());
        entity.setResidentId(resident.id);
        entity.setCityId(resident.cityId);
        entity.setDuty(resident.duty);
        entity.setRaceKey(race);
        entity.setOwnerUuid(polity == null ? "" : polity.playerUuid);
        // 名牌文本用人名（死亡提示、调试读数跟着变「张三 被 Steve 杀死了」），
        // 见 ResidentDeathHandler#killerName —— 头顶牌走原版 LivingEntityRenderer#shouldShowName，
        // 1.21.1 里它不给任何非隐身活体发名字，所以这里 setCustomName 不会长出头顶名牌。
        entity.setCustomName(Component.literal(resident.name));
        if (!level.addFreshEntity(entity)) {
            return false;
        }
        // 日志只留 debug：一轮补 64 个，info 会把服务端日志刷满。
        WorldBoxMod.LOGGER.debug("[worldbox] 实体生成 residentId={} race={} city={} @{},{}",
                resident.id, race, resident.cityId, bx, bz);
        return true;
    }

    /** 回收一个真身：直接 discard（不触发死亡事件），名册和纸片层都不动。 */
    private static void recycle(AbstractResident resident, String reason) {
        int residentId = resident.getResidentId();
        resident.discard();
        WorldBoxMod.LOGGER.info("[worldbox] 实体回收 residentId={} reason={}", residentId, reason);
    }

    private static double nearestPlayerDistSq(ServerLevel level, AbstractResident resident) {
        if (level.players().isEmpty()) {
            return Double.MAX_VALUE;
        }
        double best = Double.MAX_VALUE;
        for (ServerPlayer player : level.players()) {
            if (player.level() != level) {
                continue;
            }
            best = Math.min(best, player.distanceToSqr(resident));
        }
        return best;
    }

    private static double sq(double value) {
        return value * value;
    }

    /** 诊断用：当前实体数 / 名册数 / 上限 / 半径，一行给 {@code /worldbox residents count}。 */
    public static String describeCount(ServerLevel level, SimControl sim) {
        int cap = Config.RESIDENT_ENTITY_CAP.get();
        int radius = Config.RESIDENT_ENTITY_RADIUS.get();
        int entities = residentsIn(level).size();
        int roster = sim == null ? 0 : sim.residentCount();
        return "实体 " + entities + " · 上限 " + cap + " · 半径 " + radius + "格 · 名册 " + roster + " 人";
    }
}
