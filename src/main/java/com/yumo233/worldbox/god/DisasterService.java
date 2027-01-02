package com.yumo233.worldbox.god;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.ResidentDeaths;
import com.yumo233.worldbox.entity.ResidentEntityService;
import com.yumo233.worldbox.far.OverlayRefreshQueue;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.game.GameSavedData;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.AutoDisaster;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 上帝工具三灾（工单 B）的服务端权威实现：<b>火 / 瘟疫 / 地震</b>。
 *
 * <p>三条纪律，跟捏地形（{@link SculptService}）一致：</p>
 * <ul>
 *   <li><b>服务端权威</b>：状态只在服务端推进；客户端看到的火、烟、喷嚏都是原版粒子 / 方块，不新增协议。</li>
 *   <li><b>有上限有预算</b>：火格 ≤ {@value #MAX_FIRE_CELLS}、每 tick 最多动 {@value #MAX_FIRE_OPS_PER_TICK}
 *       格、感染 ≤ {@value #MAX_INFECTED} 人、地震每 tick 最多改 {@code SculptPlan.MAX_BLOCKS_PER_CALL}
 *       格方块，超了自动下一 tick 接着干。</li>
 *   <li><b>能存档</b>：火格集合与感染名单落在 {@link GameSavedData#disasters()}，重进不丢；
 *       地震是一次性动作（跟捏地形一样即时队列，不进存档）。</li>
 * </ul>
 *
 * <p><b>入口只有两个</b>：{@link #start(CommandSourceStack, DisasterKind, int, int, int, int)}
 * （指令 / 面板 payload 共用）和 {@link #start(MinecraftServer, DisasterKind, int, int, int, int)}
 * （服务端 API）。<b>不接 AI 工具</b>：AI 参谋那条链（{@code AiActionService}）够不着这里。</p>
 *
 * <p><b>死亡一律走既有入口</b>：有真身时按原版伤害链打死（{@code LivingDeathEvent} →
 * {@code ResidentDeathHandler} 记账）；没真身时做同一件事（名册 {@code removeResident} + 死亡账本
 * {@code ResidentDeaths}），不另造一套死亡管线。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID)
public final class DisasterService {

    /** 同时烧着的格子上限；到顶就不再扩散（已有的照常烧完）。 */
    public static final int MAX_FIRE_CELLS = 2048;
    /** 每 tick 最多处理多少格（处理 = 寿命 -1 / 查一次邻居）。 */
    public static final int MAX_FIRE_OPS_PER_TICK = 256;
    /** 每多少 tick 向外扩散一圈（工单：20 tick）。 */
    public static final int FIRE_SPREAD_TICKS = 20;
    /** 一格烧多少 tick 之后烧尽变空气（两圈扩散：20 tick 一次，烧 40 tick）。 */
    public static final int FIRE_BURN_TICKS = 40;
    /** 每 tick 最多给多少格发烟（纯视觉，别把包塞爆）。 */
    public static final int MAX_FIRE_PUFFS_PER_TICK = 24;

    /** {@link #igniteColumn} 的三档结果：没点着 / 只在空地上铺了火 / 烧掉了真方块。 */
    private static final int IGNITE_NONE = 0;
    private static final int IGNITE_AIR = 1;
    private static final int IGNITE_FUEL = 2;

    /** 最多同时感染多少人。 */
    public static final int MAX_INFECTED = 512;
    /** 潜伏几天转重病（按模拟日算）。 */
    public static final int INCUBATING_DAYS = 1;
    /** 重病几天之后见分晓（死 / 康复）。 */
    public static final int SICK_DAYS = 2;
    /** 见分晓时死亡的概率。 */
    public static final double PLAGUE_DEATH_CHANCE = 0.5d;
    /** 每 tick 最多给多少个病人打喷嚏粒子。 */
    public static final int MAX_PLAGUE_PUFFS_PER_TICK = 48;

    /** 灾害半径上限（跟捏地形同口径 1..256）。 */
    public static final int RADIUS_MAX = 256;
    /** 地震强度 1..5（工单）。 */
    public static final int STRENGTH_MIN = 1;
    public static final int STRENGTH_MAX = 5;
    /** 地震每 tick 最多改多少格方块（跟捏地形同一个上限）。 */
    public static final int QUAKE_BLOCKS_PER_TICK = SculptPlan.MAX_BLOCKS_PER_CALL;

    /** 火种 / 病人的默认半径 —— 只影响「一开始烧多大」，之后火自己长。 */
    private static final int DEFAULT_FIRE_RADIUS = 6;
    private static final int DEFAULT_PLAGUE_RADIUS = 64;
    private static final int DEFAULT_QUAKE_RADIUS = 16;
    private static final int DEFAULT_QUAKE_STRENGTH = 3;
    private static final int DEFAULT_DROUGHT_RADIUS = 8;
    private static final int DEFAULT_FLOOD_RADIUS = 8;
    private static final int DEFAULT_SWARM_RADIUS = 10;

    // ---------------------------------------------------------------- 伤亡折算（Item 317）

    /**
     * 火：受灾城当场死掉的人口份额。
     *
     * <p>为什么在点火那一刻一次结清，而不是等火一格一格烧过去：火是方块层的东西，
     * 名册是模拟层的东西，两边没有一一对应（一格木头可能对应 0 个人，也可能对应半条街）。
     * 一次结清既确定（同 seed 同数字）又不会让「火烧完了人还没死」。建筑损失另算，
     * 由点火时真正被吃掉的可燃方块数给出。</p>
     */
    public static final double FIRE_DEATH_RATE = 0.15d;

    /** 地震：每 1 级强度对应的人口死亡份额（强度 1..5 → 5%..25%）。 */
    public static final double QUAKE_DEATH_RATE_PER_POWER = 0.05d;

    /** 旱灾：受灾城当场死掉的人口份额（旱是「粮没了、人渴死」，比火温和）。 */
    public static final double DROUGHT_DEATH_RATE = 0.08d;

    /** 涝灾：受灾城当场死掉的人口份额。 */
    public static final double FLOOD_DEATH_RATE = 0.10d;

    /** 虫灾：受灾城当场死掉的人口份额（蝗虫主要啃粮，直接咬死的人不多）。 */
    public static final double SWARM_DEATH_RATE = 0.04d;

    /** 虫灾落地时在受灾中心周围撒多少只蝗虫。 */
    public static final int SWARM_LOCUSTS = 6;

    /** 旱灾每座受灾城啃掉多少粮。 */
    public static final int DROUGHT_FOOD_LOSS = 20;

    /** 涝灾每座受灾城冲毁多少段城墙。 */
    public static final int FLOOD_WALL_LOSS = 2;

    /** 一次灾害最多死多少人：天灾是灾难，不是灭国按钮。 */
    public static final int MAX_DEATHS_PER_DISASTER = 240;

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 火烧完的地表料（Item 217）：暗到一眼看出「这片烧过」，又不是纯灰黑（纯灰会跟岩石糊在一起）。 */
    private static final BlockState BURNT_BLOCK = Blocks.COAL_BLOCK.defaultBlockState();
    /**
     * 瘟疫染过的地表料（Item 217）：幽匿块的暗青灰。
     *
     * <p>为什么不用菌丝体（mycelium）：它顶面和草地绿只差一档亮度，俯拍缩到像素级就糊成同一片。
     * 第一次云端跑用的就是菌丝体，受灾区 changed_ratio 只有 0.2971（阈值 0.35）、mean_abs 7.82
     * （阈值 8.0），两条都差一点。<b>没有降阈值</b>，改成压得更暗、带冷色的幽匿块重跑。</p>
     */
    private static final BlockState BLIGHT_BLOCK = Blocks.SCULK.defaultBlockState();
    /** 瘟疫枯死的植被（Item 217）：枯灌木。 */
    private static final BlockState DEAD_PLANT_BLOCK = Blocks.DEAD_BUSH.defaultBlockState();

    /**
     * 一次灾害最多给多少列换料（Item 217）。
     *
     * <p>默认半径（火 6 / 瘟疫 64 / 地震 16）全部落在预算内，一整块圆盘都盖得到；只有玩家手动把半径
     * 开到几百格时才按「离圆心由近到远」切到这么多列 —— 半径 256 的圆盘有二十万列，一次性铺满会把
     * 服务端卡住十几秒，那是比「外圈少染一点」严重得多的问题。</p>
     */
    public static final int MAX_PAINT_COLUMNS = 20000;

    /** 地震的排队状态（瞬时，不进存档）。 */
    private static final Map<MinecraftServer, QuakeQueue> QUAKES = new IdentityHashMap<>();

    private DisasterService() {}

    // ---------------------------------------------------------------- 入口

    /**
     * 一次灾害的回执。{@code ok=false} 时 {@code message} 就是给玩家看的原因。
     */
    public record Result(boolean ok, String message) {
    }

    /**
     * 指令 / 面板入口：先过 {@link GodPermissions}（规则卡口径），再交给服务端实现。
     */
    public static Result start(CommandSourceStack source, DisasterKind kind,
                               int centerX, int centerZ, int radius, int strength) {
        if (!GodPermissions.allowed(source, GodActionKind.disasterKind(kind))) {
            return fail(GodPermissions.denyMessage(source, GodActionKind.disasterKind(kind)));
        }
        if (source == null) {
            return fail("指令来源丢了");
        }
        return start(source.getServer(), kind, centerX, centerZ, radius, strength);
    }

    /**
     * 服务端 API：{@code kind} 的灾害落在 ({@code centerX}, {@code centerZ})，{@code radius} 是初始范围，
     * {@code strength} 只有地震用（火 / 瘟疫忽略）。
     *
     * <p>不在这里做权限判定 —— 调用方（指令层 / 面板 payload）已经过 {@link GodAccess}。</p>
     */
    public static Result start(MinecraftServer server, DisasterKind kind,
                               int centerX, int centerZ, int radius, int strength) {
        if (server == null) {
            return fail("服务端没了");
        }
        if (kind == null) {
            return fail("灾害种类丢了");
        }
        if (GameService.preparingReplacement(server)) return fail("准备大厅中不能释放灾害");
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return fail("沙盘维度没加载，放不了灾（服务端还没准备好，稍后重试）");
        }
        SimControl sim = SimHost.get(server);
        if (sim == null) {
            return fail("模拟核心没起来，放不了灾（服务端还没准备好，稍后重试）");
        }
        int size = SandboxParams.get().size();
        int r = Math.max(1, Math.min(RADIUS_MAX, radius));
        if (centerX < 0 || centerZ < 0 || centerX >= size || centerZ >= size) {
            return fail(String.format(Locale.ROOT,
                    "落点 (%d,%d) 不在沙盘 %d×%d 里，挪一下再放", centerX, centerZ, size, size));
        }
        // 记下这一轮灾害的落点 / 半径（只读快照，给客户端投影成屏幕矩形用；不改任何行为）。
        LAST_DISASTER = new LastDisaster(kind, centerX, centerZ, r);
        return switch (kind) {
            case FIRE -> startFire(server, sandbox, sim, centerX, centerZ, r);
            case PLAGUE -> startPlague(server, sandbox, sim, centerX, centerZ, r);
            case QUAKE -> startQuake(server, sandbox, sim, centerX, centerZ, r, strength);
            case DROUGHT -> startDrought(server, sim, centerX, centerZ, r);
            case FLOOD -> startFlood(server, sim, centerX, centerZ, r);
            case SWARM -> startSwarm(server, sim, centerX, centerZ, r);
        };
    }

    /**
     * 最近一次灾害的落点快照（只读）。客户端拍图时拿它把灾害圆盘投影成屏幕矩形，
     * 让判据读「程序算出来的采样区」而不是写死坐标。
     *
     * @param kind    灾害种类
     * @param centerX 圆心世界 X（格）
     * @param centerZ 圆心世界 Z（格）
     * @param radius  半径（格）
     */
    public record LastDisaster(DisasterKind kind, int centerX, int centerZ, int radius) {}

    private static volatile LastDisaster LAST_DISASTER;

    /** 最近一次灾害的落点快照；还没放过灾返回 {@code null}。只读，不改行为。 */
    public static LastDisaster lastDisaster() {
        return LAST_DISASTER;
    }

    // ---------------------------------------------------------------- 火

    /**
     * 点火：把半径内的地表 / 可燃块点着。
     *
     * <p>点着的每一格都进 {@link DisasterState#fireCells()}，之后由 {@link #tickFire} 按
     * {@value #FIRE_SPREAD_TICKS} tick 一圈向外扩散、{@value #FIRE_BURN_TICKS} tick 后烧尽变空气。</p>
     */
    private static Result startFire(MinecraftServer server, ServerLevel sandbox, SimControl sim,
                                    int centerX, int centerZ, int radius) {
        DisasterState state = state(server);
        int ignited = 0;
        int fuel = 0;
        int full = 0;
        for (int z = centerZ - radius; z <= centerZ + radius; z++) {
            for (int x = centerX - radius; x <= centerX + radius; x++) {
                if (!insideSandbox(sandbox, x, z)) {
                    continue;
                }
                int dx = x - centerX;
                int dz = z - centerZ;
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                if (state.fireCells().size() >= MAX_FIRE_CELLS) {
                    full++;
                    continue;
                }
                int kind = igniteColumn(sandbox, state, x, z);
                if (kind > 0) {
                    ignited++;
                    if (kind == IGNITE_FUEL) {
                        fuel++;
                    }
                }
            }
        }
        boolean farView = fuel > 0;
        if (farView) {
            // 烧掉的木料让地表矮了一格：远景装饰层跟着刷（只刷这一片，不整图重算）
            OverlayRefreshQueue.markRect(centerX - radius, centerZ - radius, centerX + radius, centerZ + radius);
        }
        GameSavedData.get(server).markDisastersDirty();
        if (ignited == 0) {
            return fail(String.format(Locale.ROOT,
                    "落点 (%d,%d) 半径 %d 里没有能烧的地表（整片是水 / 悬空 / 已被水隔开）",
                    centerX, centerZ, radius));
        }
        // 画面：受影响区域的地表成片换成焦黑料（Item 217）。放在 ignited 判空之后 ——
        // 一把没点着的火不该在画面上留下痕迹。
        DisasterVisuals.Result paint = paintFire(sandbox, centerX, centerZ, radius);
        // Item 225：焦黑料换上去之后刷远景装饰层，远景（沙盒俯视）才跟着变焦黑。
        // 这里换的是地表料、不改高度，但覆盖色变了，必须让客户端拿到新的覆盖 id。
        if (paint.burnt() > 0) {
            OverlayRefreshQueue.markRect(centerX - radius, centerZ - radius, centerX + radius, centerZ + radius);
            farView = true;
        }
        if (farView) {
            // 地表已经改了，序号当场记：队列要等节拍、送包又是异步的，序号不能跟着一起拖
            SculptService.noteFarViewRefresh(server);
        }
        // Item 317：火灾要真的算进人与日志 —— 受灾城按人口份额落名册（人口 / 驻军 / 死亡账本），
        // 再把这一场火记进事件日志（半径 / 死亡人数 / 烧掉的可燃方块数）。
        List<City> hitCities = citiesWithin(sim, centerX, centerZ, radius);
        int deaths = applyCasualties(server, sim, hitCities, FIRE_DEATH_RATE, "fire");
        sim.emitDisasterFire(polityOf(hitCities), centerX, centerZ, radius, deaths, fuel);
        String text = String.format(Locale.ROOT,
                "火放起来了：圆心(%d,%d) 半径%d → 点着 %d 格（上限 %d，现有 %d 格在烧%s），"
                        + "死 %d 人，烧掉可燃方块 %d 格，地表焦黑 %d 格（%s）",
                centerX, centerZ, radius, ignited, MAX_FIRE_CELLS, state.fireCells().size(),
                full > 0 ? "，到上限后剩下的点不着" : "", deaths, fuel, paint.burnt(), paint.text());
        LOGGER.info("[worldbox] disaster fire: {}", text);
        return new Result(true, text);
    }

    /**
     * 点着一列：地表火（顶上空气、底下实心）或可燃块火（木头 / 木板 / 树叶 / 羊毛）。
     *
     * @return {@link #IGNITE_NONE} 没点着（水里 / 悬空 / 重复点）；{@link #IGNITE_AIR} 只在空地上铺了火；
     *         {@link #IGNITE_FUEL} 烧掉了真方块（地形高度会变）
     */
    private static int igniteColumn(ServerLevel sandbox, DisasterState state, int x, int z) {
        int top = topSolid(sandbox, x, z);
        if (top < 0) {
            return IGNITE_NONE;
        }
        BlockPos base = new BlockPos(x, top, z);
        BlockState surface = sandbox.getBlockState(base);
        if (isSoaked(surface)) {
            return IGNITE_NONE;
        }
        if (isFlammable(surface)) {
            return ignite(sandbox, state, base) ? IGNITE_FUEL : IGNITE_NONE;
        }
        return ignite(sandbox, state, base.above()) ? IGNITE_AIR : IGNITE_NONE;
    }

    /** 放一个火方块并登记。位置必须已经是空气或是可燃块。 */
    private static boolean ignite(ServerLevel sandbox, DisasterState state, BlockPos pos) {
        long key = DisasterState.cellKey(pos.getX(), pos.getY(), pos.getZ());
        if (state.fireCells().containsKey(key)) {
            return false;
        }
        BlockState here = sandbox.getBlockState(pos);
        if (!isFlammable(here)) {
            if (!here.isAir()) {
                return false;
            }
            BlockState below = sandbox.getBlockState(pos.below());
            if (below.isAir() || below.liquid()) {
                return false; // 悬空 / 水面上点不着
            }
        }
        sandbox.setBlock(pos, Blocks.FIRE.defaultBlockState(), 2);
        state.fireCells().put(key, FIRE_BURN_TICKS);
        return true;
    }

    /**
     * 火每秒（20 tick）扩散一圈，每 tick 扣寿命；每 tick 最多动 {@value #MAX_FIRE_OPS_PER_TICK} 格。
     */
    private static void tickFire(MinecraftServer server, ServerLevel sandbox, DisasterState state) {
        Map<Long, Integer> cells = state.fireCells();
        if (cells.isEmpty()) {
            return;
        }
        state.bumpFireTick();
        if (state.fireTick() % 200 == 0) {
            // 火跑得慢的时候要能从日志看出「还在烧、还剩几格」，别只看到最后一句「没烧完」
            LOGGER.info("[worldbox] fire tick={}，火格 {} 格", state.fireTick(), cells.size());
        }
        boolean spreadRound = state.fireTick() % FIRE_SPREAD_TICKS == 0;

        int ops = 0;
        List<Long> burntOut = new ArrayList<>();
        List<long[]> pending = new ArrayList<>();

        for (Map.Entry<Long, Integer> entry : cells.entrySet()) {
            if (ops >= MAX_FIRE_OPS_PER_TICK) {
                break;
            }
            ops++;
            int left = entry.getValue() - 1;
            if (left <= 0) {
                burntOut.add(entry.getKey());
                continue;
            }
            entry.setValue(left);
            if (!spreadRound) {
                continue;
            }
            long key = entry.getKey();
            int x = DisasterState.cellX(key);
            int y = DisasterState.cellY(key);
            int z = DisasterState.cellZ(key);
            int[][] neighbours = {
                    {x + 1, y, z}, {x - 1, y, z}, {x, y + 1, z}, {x, y - 1, z}, {x, y, z + 1}, {x, y, z - 1}
            };
            for (int[] n : neighbours) {
                if (ops >= MAX_FIRE_OPS_PER_TICK) {
                    break;
                }
                if (cells.size() + pending.size() >= MAX_FIRE_CELLS) {
                    break; // 上限：不再往外长
                }
                ops++;
                if (!insideSandbox(sandbox, n[0], n[2]) || n[1] < -64 || n[1] > 320) {
                    continue;
                }
                long nKey = DisasterState.cellKey(n[0], n[1], n[2]);
                if (state.wasBurnt(nKey)) {
                    continue; // 这块已经烧过了：别在原地反复复燃，否则平地上的火永远不灭
                }
                BlockPos pos = new BlockPos(n[0], n[1], n[2]);
                BlockState here = sandbox.getBlockState(pos);
                if (isSoaked(here)) {
                    continue; // 遇水停
                }
                boolean ok = isFlammable(here)
                        ? !cells.containsKey(nKey)
                        : here.isAir() && !sandbox.getBlockState(pos.below()).isAir()
                        && !sandbox.getBlockState(pos.below()).liquid()
                        && !sandbox.getBlockState(pos.below()).is(Blocks.FIRE);
                if (ok) {
                    pending.add(new long[]{n[0], n[1], n[2]});
                }
            }
        }

        boolean changed = false;
        for (long key : burntOut) {
            cells.remove(key);
            state.markBurnt(key);
            BlockPos pos = new BlockPos(DisasterState.cellX(key), DisasterState.cellY(key), DisasterState.cellZ(key));
            BlockState was = sandbox.getBlockState(pos);
            if (!was.is(Blocks.FIRE)) {
                continue; // 这格早被别人改了：别动它
            }
            sandbox.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            // 地表被吃掉一格：让高度图按真实方块重算这一列，并通知沙盘重发
            SculptService.recordColumnOverride(server, pos.getX(), pos.getZ(),
                    Math.max(GodTools.minSurfaceY(), topSolid(sandbox, pos.getX(), pos.getZ())));
            changed = true;
        }
        for (long[] cell : pending) {
            BlockPos pos = new BlockPos((int) cell[0], (int) cell[1], (int) cell[2]);
            // 烧的是木头这类真方块才改到了地形，要重发高度图；只在空气上铺的火不碰地形
            boolean fuel = isFlammable(sandbox.getBlockState(pos));
            if (ignite(sandbox, state, pos) && fuel) {
                changed = true;
                SculptService.recordColumnOverride(server, pos.getX(), pos.getZ(),
                        Math.max(GodTools.minSurfaceY(), topSolid(sandbox, pos.getX(), pos.getZ())));
                OverlayRefreshQueue.markColumns(pos.getX(), pos.getZ());
            }
        }
        if (changed) {
            // 这一 tick 真的吃掉了地表：远景该刷了
            SculptService.noteFarViewRefresh(server);
        }
        if (!burntOut.isEmpty() || !pending.isEmpty()) {
            GameSavedData.get(server).markDisastersDirty();
        }
        if (cells.isEmpty()) {
            // 这一场火烧完了：清掉「烧过的地方」标记，下次点还能着
            state.clearBurntCells();
            state.resetFireTick();
            GameSavedData.get(server).markDisastersDirty();
        }
        puffs(sandbox, cells);
    }

    /** 烧着的格子冒烟：每 tick 最多 {@value #MAX_FIRE_PUFFS_PER_TICK} 格，一格 1~2 个烟粒子。 */
    private static void puffs(ServerLevel sandbox, Map<Long, Integer> cells) {
        int budget = MAX_FIRE_PUFFS_PER_TICK;
        for (long key : cells.keySet()) {
            if (budget-- <= 0) {
                return;
            }
            sandbox.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE,
                    DisasterState.cellX(key) + 0.5d, DisasterState.cellY(key) + 0.4d, DisasterState.cellZ(key) + 0.5d,
                    1, 0.2d, 0.1d, 0.2d, 0.0d);
        }
    }

    // ---------------------------------------------------------------- 画面表现（Item 217）

    /**
     * 火放完的痕迹（Item 217）：半径内地表成片换成焦黑方块。
     *
     * <p>跟火本身是两件事：火会自己烧、自己灭；这里换上去的焦黑料<b>留着</b>，一格不还原
     * ——玩家回头看到的就是「这片烧过」。烟照旧由 {@link #puffs} 冒。</p>
     */
    private static DisasterVisuals.Result paintFire(ServerLevel sandbox, int centerX, int centerZ, int radius) {
        return DisasterVisuals.burn(grid(sandbox), centerX, centerZ, radius, MAX_PAINT_COLUMNS);
    }

    /** 瘟疫放完的痕迹（Item 217）：半径内地表换病斑、地表之上的植被换枯死。 */
    private static DisasterVisuals.Result paintPlague(ServerLevel sandbox, int centerX, int centerZ, int radius) {
        return DisasterVisuals.blight(grid(sandbox), centerX, centerZ, radius, MAX_PAINT_COLUMNS);
    }

    /** 地震的画面（Item 217）：半径内的建筑方块整片移除（不是变废墟），地形升降另算。 */
    private static DisasterVisuals.Result paintQuake(ServerLevel sandbox, int centerX, int centerZ, int radius) {
        return DisasterVisuals.quake(grid(sandbox), centerX, centerZ, radius, MAX_PAINT_COLUMNS);
    }

    /**
     * 把沙盘世界包成 {@link DisasterVisuals.Grid}。
     *
     * <p>「地表」取<b>高度图</b>的 {@code topSolidAt}（生成器地形 + 雕塑/城市地坪补丁），
     * 不是逐列扫方块：一来高度图本来就有缓存，二来它天然不含房子/树 —— 拿「最高固体方块」
     * 当表的话，城里那列的地表会变成屋顶，瘟疫就去染屋顶了。</p>
     *
     * <p>地表之上的分类只有三条：空气 / 植被（{@code BushBlock} 与树叶）/ 建筑（其余非空气）。
     * 液体一律当「没地表」跳过（火点不着、瘟疫染不上）。</p>
     */
    private static DisasterVisuals.Grid grid(ServerLevel sandbox) {
        return new LevelGrid(sandbox, SandboxHeightmapSender.map(sandbox), SandboxParams.get().size());
    }

    /** {@link #grid} 的实现：只碰 {@code worldbox:sandbox} 里的真方块。 */
    private static final class LevelGrid implements DisasterVisuals.Grid {
        private final ServerLevel level;
        private final SandboxHeightmap map;
        private final int size;
        private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        LevelGrid(ServerLevel level, SandboxHeightmap map, int size) {
            this.level = level;
            this.map = map;
            this.size = size;
        }

        @Override
        public int size() {
            return this.size;
        }

        @Override
        public int surfaceY(int x, int z) {
            if (x < 0 || z < 0 || x >= this.size || z >= this.size) {
                return -1;
            }
            return this.map.topSolidAt(x, z);
        }

        @Override
        public DisasterVisuals.DisasterTile surfaceTile(int x, int z) {
            int y = surfaceY(x, z);
            if (y < 0) {
                return DisasterVisuals.DisasterTile.LIQUID;
            }
            BlockState state = this.level.getBlockState(this.cursor.set(x, y, z));
            return state.liquid() ? DisasterVisuals.DisasterTile.LIQUID : DisasterVisuals.DisasterTile.GROUND;
        }

        @Override
        public DisasterVisuals.DisasterTile aboveTile(int x, int z, int y) {
            BlockState state = this.level.getBlockState(this.cursor.set(x, y, z));
            if (state.isAir()) {
                return DisasterVisuals.DisasterTile.AIR;
            }
            if (state.liquid()) {
                return DisasterVisuals.DisasterTile.LIQUID;
            }
            if (isPlant(state)) {
                return DisasterVisuals.DisasterTile.PLANT;
            }
            return DisasterVisuals.DisasterTile.BUILDING;
        }

        @Override
        public void set(int x, int z, int y, DisasterVisuals.DisasterTile tile) {
            BlockState state = switch (tile) {
                case AIR -> Blocks.AIR.defaultBlockState();
                case BURNT -> BURNT_BLOCK;
                case BLIGHT -> BLIGHT_BLOCK;
                case DEAD_PLANT -> DEAD_PLANT_BLOCK;
                default -> null;
            };
            if (state == null) {
                return;
            }
            this.level.setBlock(this.cursor.set(x, y, z), state, 2);
        }

        /** 植被层：花草树苗这类（{@code BushBlock}）与树叶。 */
        private static boolean isPlant(BlockState state) {
            return state.getBlock() instanceof net.minecraft.world.level.block.BushBlock
                    || state.is(BlockTags.LEAVES);
        }
    }

    // ---------------------------------------------------------------- 瘟疫

    /**
     * 播种瘟疫：半径内的城各感染几个人，之后每天按密度传播（见 {@link #tickPlague}）。
     */
    private static Result startPlague(MinecraftServer server, ServerLevel sandbox, SimControl sim,
                                      int centerX, int centerZ, int radius) {
        DisasterState state = state(server);
        int seeded = 0;
        List<City> hitCities = new ArrayList<>();
        for (City city : sim.cities()) {
            if (distance(city.x, city.z, centerX, centerZ) > radius) {
                continue;
            }
            hitCities.add(city);
            seeded += infectCity(sim, state, city, Math.min(4, Math.max(1, city.population / 8)));
        }
        GameSavedData.get(server).markDisastersDirty();
        if (seeded == 0) {
            return fail(String.format(Locale.ROOT,
                    "圆心(%d,%d) 半径%d 里没有城 / 城里没人，瘟疫播不下去", centerX, centerZ, radius));
        }
        // 画面：地表与植被层成片换成病斑 / 枯死（Item 217）
        DisasterVisuals.Result paint = paintPlague(sandbox, centerX, centerZ, radius);
        // Item 225：病斑料换上去之后刷远景装饰层，远景（沙盒俯视）才跟着变病色。
        if (paint.blighted() > 0) {
            OverlayRefreshQueue.markRect(centerX - radius, centerZ - radius, centerX + radius, centerZ + radius);
            SculptService.noteFarViewRefresh(server);
        }
        String text = String.format(Locale.ROOT,
                "瘟疫播下去了：圆心(%d,%d) 半径%d → %d 座城、%d 人感染（上限 %d，现有 %d 人），"
                        + "地表病斑 %d 格 / 植被枯死 %d 格",
                centerX, centerZ, radius, hitCities.size(), seeded, MAX_INFECTED, state.infected().size(),
                paint.blighted(), paint.plantsKilled());
        LOGGER.info("[worldbox] disaster plague: {}", text);
        return new Result(true, text);
    }

    /** 在一座城里随机挑 {@code count} 个还没感染的人。返回真正新增的感染数。 */
    private static int infectCity(SimControl sim, DisasterState state, City city, int count) {
        List<Resident> residents = sim.residentsOf(city.id);
        if (residents.isEmpty() || count <= 0) {
            return 0;
        }
        int added = 0;
        for (int attempt = 0; attempt < count * 4 && added < count; attempt++) {
            if (state.infected().size() >= MAX_INFECTED) {
                break;
            }
            Resident resident = residents.get(rng(sim, city.id, attempt, added).nextInt(residents.size()));
            if (state.infected().containsKey(resident.id)) {
                continue;
            }
            state.infected().put(resident.id, 0);
            added++;
        }
        return added;
    }

    /**
     * 瘟疫每天结算一次（按 {@link SimControl#day()}）：传播 → 潜伏满转重病 → 重病满见分晓。
     *
     * <p>天数口径：{@code value} 是「感染了几天」。0 = 潜伏中，≥ {@value #INCUBATING_DAYS} = 重病，
     * ≥ {@value #INCUBATING_DAYS} + {@value #SICK_DAYS} = 掷骰子（死 / 康复）。</p>
     */
    private static void tickPlague(MinecraftServer server, ServerLevel sandbox, SimControl sim, DisasterState state) {
        Map<Integer, Integer> infected = state.infected();
        if (infected.isEmpty()) {
            return;
        }
        long today = sim.day();
        if (state.plagueDay() == today) {
            return; // 这一天已经结算过
        }
        state.setPlagueDay(today);

        // ① 传播：每个病人每天试一次，成不成看城里多挤
        List<Integer> carriers = new ArrayList<>(infected.keySet());
        List<Integer> newInfections = new ArrayList<>();
        for (int residentId : carriers) {
            if (infected.size() + newInfections.size() >= MAX_INFECTED) {
                break;
            }
            Resident resident = sim.resident(residentId);
            if (resident == null) {
                continue;
            }
            City city = sim.city(resident.cityId);
            if (city == null || city.population <= 0) {
                continue;
            }
            double chance = Math.min(0.9d, Math.max(0.05d, city.population / 64.0d));
            if (rng(sim, residentId, (int) today, city.id).nextDouble() >= chance) {
                continue;
            }
            List<Resident> neighbours = sim.residentsOf(city.id);
            if (neighbours.isEmpty()) {
                continue;
            }
            Resident target = neighbours.get(rng(sim, residentId, (int) today + 1, neighbours.size()).nextInt(neighbours.size()));
            if (!infected.containsKey(target.id) && !newInfections.contains(target.id)) {
                newInfections.add(target.id);
            }
        }
        for (int residentId : newInfections) {
            if (infected.size() >= MAX_INFECTED) {
                break;
            }
            infected.put(residentId, 0);
        }

        // ② 病程推进：潜伏 → 重病 → 死 / 康复
        List<Integer> resolved = new ArrayList<>();
        for (Map.Entry<Integer, Integer> entry : infected.entrySet()) {
            int days = entry.getValue() + 1;
            entry.setValue(days);
            if (days < INCUBATING_DAYS + SICK_DAYS) {
                continue;
            }
            resolved.add(entry.getKey());
        }
        int died = 0;
        int recovered = 0;
        for (int residentId : resolved) {
            infected.remove(residentId);
            double roll = rng(sim, residentId, (int) today + 2, resolved.size()).nextDouble();
            if (roll < PLAGUE_DEATH_CHANCE && killResident(server, sandbox, sim, residentId)) {
                died++;
            } else {
                recovered++;
            }
        }
        GameSavedData.get(server).markDisastersDirty();
        if (died > 0 || recovered > 0 || !newInfections.isEmpty()) {
            LOGGER.info("[worldbox] plague day {}: 新感染 {}，死亡 {}，康复 {}，在病 {}",
                    today, newInfections.size(), died, recovered, infected.size());
        }
        // Item 317：这一天真的死了人，就记一条事件（跨城合计，没有坐标）——
        // 事件日志里要能看见「瘟疫正在收人」，而不是只有服务端日志里那几个数字。
        if (died > 0) {
            sim.emitDisasterPlague(died, infected.size());
        }
        // ③ 病人挂个喷嚏粒子当标记（客户端可见）
        plaguePuffs(sandbox, infected.keySet());
    }

    private static void plaguePuffs(ServerLevel sandbox, java.util.Set<Integer> infected) {
        if (infected.isEmpty()) {
            return;
        }
        int budget = MAX_PLAGUE_PUFFS_PER_TICK;
        for (AbstractResident resident : ResidentEntityService.residentsIn(sandbox)) {
            if (budget <= 0) {
                return;
            }
            if (!infected.contains(resident.getResidentId())) {
                continue;
            }
            budget--;
            sandbox.sendParticles(ParticleTypes.SNEEZE,
                    resident.getX(), resident.getY() + 1.2d, resident.getZ(),
                    2, 0.3d, 0.2d, 0.3d, 0.0d);
        }
    }

    /**
     * 让一个居民死于瘟疫。
     *
     * <p>有真身 → 走原版伤害链（{@code hurt} → {@code LivingDeathEvent} → {@code ResidentDeathHandler}
     * 摘名册 + 记死亡账本）；没真身 → 做<b>同一件事</b>：名册摘人 + 账本记一条，死因写 {@code plague}。
     * 两条路最后落在同一本账上，别处读死亡记录的口径不变。</p>
     */
    private static boolean killResident(MinecraftServer server, ServerLevel sandbox, SimControl sim, int residentId) {
        for (AbstractResident resident : ResidentEntityService.residentsIn(sandbox)) {
            if (resident.getResidentId() == residentId) {
                resident.hurt(sandbox.damageSources().generic(), Float.MAX_VALUE);
                return resident.isDeadOrDying() || (resident.getHealth() <= 0.0f);
            }
        }
        Resident removed = sim.removeResident(residentId);
        if (removed == null) {
            return false;
        }
        ResidentDeaths.get(server).record(new ResidentDeaths.Death(
                removed.id, removed.cityId, raceOf(sim, removed.cityId), removed.duty.name(),
                sim.day(), "plague", ""));
        return true;
    }

    private static String raceOf(SimControl sim, int cityId) {
        City city = sim.city(cityId);
        if (city == null) {
            return "";
        }
        Polity polity = sim.polity(city.polityId);
        return polity == null ? "" : polity.race;
    }

    // ---------------------------------------------------------------- 地震

    /**
     * 地震：把半径内的地形按环形波抬 / 压（<b>允许进城</b>，只动地形，不削平城），
     * 每 tick 最多 {@value #QUAKE_BLOCKS_PER_TICK} 格，改完作废城市地形缓存 + 重发高度图，
     * 建筑层下一 tick 按新地形重算（{@link CityBuilder#invalidateTerrain}）。抬起来的地面会吃掉
     * 压在下面的建筑块，落下去的地面会把上面的建筑块挖掉 —— 这就是「震落部分建筑方块」。
     */
    private static Result startQuake(MinecraftServer server, ServerLevel sandbox, SimControl sim,
                                     int centerX, int centerZ, int radius, int strength) {
        int power = Math.max(STRENGTH_MIN, Math.min(STRENGTH_MAX, strength));
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        List<int[]> columns = new ArrayList<>();
        for (int z = centerZ - radius; z <= centerZ + radius; z++) {
            for (int x = centerX - radius; x <= centerX + radius; x++) {
                if (!insideSandbox(sandbox, x, z)) {
                    continue;
                }
                double dx = x - centerX;
                double dz = z - centerZ;
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist > radius) {
                    continue;
                }
                int oldTop = map.topSolidAt(x, z);
                // 环形波：中心抬得最多，往外一正一负交替（震感是圈状的）
                double wave = Math.cos(dist * Math.PI / 4.0d);
                int delta = (int) Math.round(wave * power * 1.4d);
                if (delta == 0) {
                    continue;
                }
                int newTop = Math.max(GodTools.minSurfaceY(), Math.min(GodTools.maxSurfaceY(), oldTop + delta));
                if (newTop == oldTop) {
                    continue;
                }
                columns.add(new int[]{x, z, oldTop, newTop});
            }
        }
        if (columns.isEmpty()) {
            return fail(String.format(Locale.ROOT,
                    "圆心(%d,%d) 半径%d 强度%d 震不起来：高度都到夹紧边界了",
                    centerX, centerZ, radius, power));
        }
        QuakeQueue queue = QUAKES.computeIfAbsent(server, s -> new QuakeQueue());
        for (int[] column : columns) {
            queue.pending.add(column);
        }
        // 画面：受影响区域内的建筑方块直接移除（不是变废墟），地形升降照旧往下走（Item 217）
        DisasterVisuals.Result paint = paintQuake(sandbox, centerX, centerZ, radius);
        int applied = drainQuake(server, sandbox, queue);
        // Item 317：地震同样要算进人与日志（强度越高死得越多），建筑损失用实际移除的方块数。
        List<City> hitCities = citiesWithin(sim, centerX, centerZ, radius);
        int deaths = applyCasualties(server, sim, hitCities,
                QUAKE_DEATH_RATE_PER_POWER * power, "quake");
        sim.emitDisasterQuake(polityOf(hitCities), centerX, centerZ, radius, power, deaths, paint.cleared());
        String text = String.format(Locale.ROOT,
                "地震了：圆心(%d,%d) 半径%d 强度%d → 计划 %d 列，本 tick 改了 %d 列，还剩 %d 列分帧继续；"
                        + "死 %d 人，建筑移除 %d 格（扫过 %d 列）",
                centerX, centerZ, radius, power, columns.size(), applied, queue.pending.size(),
                deaths, paint.cleared(), paint.columns());
        LOGGER.info("[worldbox] disaster quake: {}", text);
        return new Result(true, text);
    }

    /**
     * 每 tick 排空地震队列：上限 {@value #QUAKE_BLOCKS_PER_TICK} 格 + 建造器的 tick 时间预算。
     *
     * @return 本 tick 真正改了多少列
     */
    private static int drainQuake(MinecraftServer server, ServerLevel sandbox, QuakeQueue queue) {
        if (queue.pending.isEmpty()) {
            return 0;
        }
        long deadline = System.nanoTime() + CityBuilder.tickBudgetMillis() * 1_000_000L;
        int blocks = 0;
        int columns = 0;
        while (!queue.pending.isEmpty() && blocks < QUAKE_BLOCKS_PER_TICK) {
            int[] column = queue.pending.poll();
            if (column == null) {
                break;
            }
            blocks += applyQuakeColumn(server, sandbox, column[0], column[1], column[2], column[3]);
            columns++;
            OverlayRefreshQueue.markColumns(column[0], column[1]);
            if (System.nanoTime() >= deadline) {
                break;
            }
        }
        if (queue.pending.isEmpty()) {
            CityBuilder.invalidateTerrain(server);
            // 地抬完了：远景装饰层一次刷到底，序号当场记一次
            SculptService.noteFarViewRefresh(server);
            LOGGER.info("[worldbox] quake done: 共 {} 列，建筑层下一 tick 重算", queue.applied + columns);
            queue.applied = 0;
        } else {
            queue.applied += columns;
        }
        return columns;
    }

    /**
     * 改一列地形：抬起来就整列往上搬、底下用同色地表料填；落下去就把多出来的挖成空气。
     *
     * <p>跟 {@link SculptService} 的落方块逻辑同口径（{@code setBlock flag=2}），
     * 改完把这一列的新高度登记成高度图表补丁，远处网格才跟着变。</p>
     *
     * @return 这一列动了多少格方块
     */
    private static int applyQuakeColumn(MinecraftServer server, ServerLevel sandbox,
                                        int x, int z, int oldTop, int newTop) {
        int blocks = 0;
        if (newTop > oldTop) {
            // 抬：地表以上整段用同色地表料填上去（跟捏地形「抬高」同一套算法）。
            BlockState material = surfaceState(sandbox, x, z, oldTop);
            for (int y = oldTop + 1; y <= newTop; y++) {
                sandbox.setBlock(new BlockPos(x, y, z), material, 2);
                blocks++;
            }
        } else {
            // 压：多出来的整段挖成空气（压在地表上的建筑块就跟着掉没了）。
            for (int y = newTop + 1; y <= oldTop; y++) {
                sandbox.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                blocks++;
            }
        }
        SculptService.recordColumnOverride(server, x, z, newTop);
        return blocks;
    }

    // ---------------------------------------------------------------- 每 tick / 生命周期

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        tick(event.getServer());
    }

    /**
     * 推进一 tick 的灾害逻辑（火扩散、瘟疫按天结算、地震排队列）。
     *
     * <p>从 {@link #onServerTick} 里抽出来的：GameTest 里没有真 tick 事件总线可用，
     * 直接调这个就能把几百 tick 一次跑完，不用等 20 tps 的墙钟。</p>
     */
    public static void tick(MinecraftServer server) {
        if (GameService.preparingReplacement(server)) return;
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        SimControl sim = SimHost.peek(server);
        if (sandbox == null || sim == null) {
            return;
        }
        // 天灾自动调度（Item 493）：模拟层排好的待执行天灾，用玩家放灾的同一条入口落地。
        // 放在灾害状态之前，落地后 state 会带上当天的灾害记录。
        applyAutoDisasters(server, sandbox, sim);
        DisasterState state = state(server);
        tickFire(server, sandbox, state);
        tickPlague(server, sandbox, sim, state);
        // 病人标记粒子：每 tick 都挂一点，别只在结算那天挂
        plaguePuffs(sandbox, state.infected().keySet());
        QuakeQueue queue = QUAKES.get(server);
        if (queue != null && !queue.pending.isEmpty()) {
            drainQuake(server, sandbox, queue);
        }
        // 本 tick 改过的地表列，按节拍增量刷远景装饰层（只碰变过的矩形，不整图重算）
        OverlayRefreshQueue.tick(sandbox);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        QUAKES.remove(event.getServer());
        OverlayRefreshQueue.reset();
    }

    // ---------------------------------------------------------------- 读数入口（指令 / GameTest）

    /** 现在有多少格在烧。 */
    public static int fireCells(MinecraftServer server) {
        return state(server).fireCells().size();
    }

    /** 现在有多少人感染。 */
    public static int infected(MinecraftServer server) {
        return state(server).infected().size();
    }

    /** 地震还剩多少列没改。 */
    public static int quakePending(MinecraftServer server) {
        QuakeQueue queue = QUAKES.get(server);
        return queue == null ? 0 : queue.pending.size();
    }

    /**
     * 一行诊断，{@code /worldbox disaster status} 直接用：
     * {@code fire=<格> plague=<人> plagueDay=<天> quakePending=<列>}。
     */
    public static String status(MinecraftServer server) {
        DisasterState state = state(server);
        return String.format(Locale.ROOT, "fire=%d plague=%d plagueDay=%d quakePending=%d",
                state.fireCells().size(), state.infected().size(), state.plagueDay(), quakePending(server));
    }

    /** 新棋盘开跑后丢弃只属于旧层的地震队列。 */
    public static void finishReplacement(MinecraftServer server) {
        QUAKES.remove(server);
        LAST_DISASTER = null;
    }

    /** 清空三灾状态（测试 / 重开一局用）。 */
    public static void reset(MinecraftServer server) {
        if (GameService.preparingReplacement(server)) return;
        DisasterState state = state(server);
        state.fireCells().clear();
        state.clearBurntCells();
        state.infected().clear();
        state.setPlagueDay(-1L);
        state.resetFireTick();
        QUAKES.remove(server);
        GameSavedData.get(server).markDisastersDirty();
    }

    /** 默认半径（指令不写半径时用）。 */
    public static int defaultRadius(DisasterKind kind) {
        return switch (kind) {
            case FIRE -> DEFAULT_FIRE_RADIUS;
            case PLAGUE -> DEFAULT_PLAGUE_RADIUS;
            case QUAKE -> DEFAULT_QUAKE_RADIUS;
            case DROUGHT -> DEFAULT_DROUGHT_RADIUS;
            case FLOOD -> DEFAULT_FLOOD_RADIUS;
            case SWARM -> DEFAULT_SWARM_RADIUS;
        };
    }

    /** 默认强度（只有地震用得上）。 */
    public static int defaultStrength(DisasterKind kind) {
        return kind == DisasterKind.QUAKE ? DEFAULT_QUAKE_STRENGTH : 0;
    }

    // ---------------------------------------------------------------- 旱 / 涝 / 虫（Item 493）

    /**
     * 旱灾（Item 493）：受灾城粮库受损、按旱死率收人、记事件。不动方块（旱不改地形）。
     */
    private static Result startDrought(MinecraftServer server, SimControl sim,
                                       int centerX, int centerZ, int radius) {
        List<City> hitCities = citiesWithin(sim, centerX, centerZ, radius);
        int foodLost = 0;
        for (City city : hitCities) {
            int lost = Math.min(city.food, DROUGHT_FOOD_LOSS);
            city.food -= lost;
            foodLost += lost;
        }
        int deaths = applyCasualties(server, sim, hitCities, DROUGHT_DEATH_RATE, "drought");
        sim.emitDisasterDrought(polityOf(hitCities), centerX, centerZ, radius, deaths, foodLost);
        return new Result(true, String.format(Locale.ROOT,
                "旱灾落在 (%d,%d) 半径%d：受灾 %d 座城，死 %d 人，粮库损失 %d 粮",
                centerX, centerZ, radius, hitCities.size(), deaths, foodLost));
    }

    /**
     * 涝灾（Item 493）：受灾城冲毁城墙、按涝死率收人、记事件。不动方块。
     */
    private static Result startFlood(MinecraftServer server, SimControl sim,
                                     int centerX, int centerZ, int radius) {
        List<City> hitCities = citiesWithin(sim, centerX, centerZ, radius);
        int wallsLost = 0;
        for (City city : hitCities) {
            city.walls = Math.max(0, city.walls - FLOOD_WALL_LOSS);
            wallsLost += FLOOD_WALL_LOSS;
        }
        int deaths = applyCasualties(server, sim, hitCities, FLOOD_DEATH_RATE, "flood");
        sim.emitDisasterFlood(polityOf(hitCities), centerX, centerZ, radius, deaths, wallsLost);
        return new Result(true, String.format(Locale.ROOT,
                "涝灾落在 (%d,%d) 半径%d：受灾 %d 座城，死 %d 人，冲毁城墙 %d 段",
                centerX, centerZ, radius, hitCities.size(), deaths, wallsLost));
    }

    /**
     * 虫灾（Item 493）：受灾中心周围撒一批蝗虫、按虫灾死率收人、记事件。不动方块。
     */
    private static Result startSwarm(MinecraftServer server, SimControl sim,
                                     int centerX, int centerZ, int radius) {
        List<City> hitCities = citiesWithin(sim, centerX, centerZ, radius);
        int spawned = 0;
        for (int i = 0; i < SWARM_LOCUSTS; i++) {
            double angle = Math.PI * 2.0d * i / SWARM_LOCUSTS;
            int lx = (int) Math.round(centerX + Math.cos(angle) * radius * 0.5d);
            int lz = (int) Math.round(centerZ + Math.sin(angle) * radius * 0.5d);
            if (sim.creatures().add(CreatureSpecies.LOCUST, lx, lz, 0L) != null) {
                spawned++;
            }
        }
        int deaths = applyCasualties(server, sim, hitCities, SWARM_DEATH_RATE, "swarm");
        sim.emitDisasterSwarm(polityOf(hitCities), centerX, centerZ, radius, deaths, spawned);
        return new Result(true, String.format(Locale.ROOT,
                "虫灾落在 (%d,%d) 半径%d：受灾 %d 座城，死 %d 人，落地蝗群 %d 只",
                centerX, centerZ, radius, hitCities.size(), deaths, spawned));
    }

    /**
     * 天灾自动调度落地（Item 493）：把模拟层排好的待执行天灾用 {@link #start} 落地。
     *
     * <p>模拟层只决定「哪天、哪种、落在哪座城」；这里走玩家放灾的同一条入口，收人 / 记事件 /
     * 撒蝗虫全复用既有逻辑。落点超出沙盘的条目会被 {@link #start} 拒掉。</p>
     */
    private static void applyAutoDisasters(MinecraftServer server, ServerLevel sandbox, SimControl sim) {
        for (AutoDisaster auto : sim.drainAutoDisasters()) {
            DisasterKind kind = DisasterKind.parse(auto.kindId());
            if (kind == null) {
                continue;
            }
            start(server, kind, auto.x(), auto.z(), auto.radius(), auto.strength());
        }
    }

    // ---------------------------------------------------------------- 内部

    /** 灾害状态住在对局存档里，指令 / tick / 读档看到的是同一个对象。 */
    private static DisasterState state(MinecraftServer server) {
        return GameSavedData.get(server).disasters();
    }

    private static boolean insideSandbox(ServerLevel sandbox, int x, int z) {
        int size = SandboxParams.get().size();
        return x >= 0 && z >= 0 && x < size && z < size;
    }

    /** 地表最高一层实心方块；整列是空气 / 水时返回 -1。 */
    private static int topSolid(ServerLevel sandbox, int x, int z) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int from = Math.min(320, GodTools.maxSurfaceY() + 24);
        for (int y = from; y >= GodTools.minSurfaceY() - 8; y--) {
            BlockState state = sandbox.getBlockState(pos.set(x, y, z));
            if (!state.isAir() && !state.liquid() && !state.canBeReplaced()) {
                return y;
            }
        }
        return -1;
    }

    /** 这一格是不是「水 / 岩浆」这类能把火隔断的东西。 */
    private static boolean isSoaked(BlockState state) {
        return state.liquid();
    }

    /** 可燃：木头 / 木板 / 树叶 / 羊毛，外加原版的 {@code #minecraft:fire} 可燃集合。 */
    private static boolean isFlammable(BlockState state) {
        return state.is(BlockTags.FIRE)
                || state.is(BlockTags.LOGS)
                || state.is(BlockTags.PLANKS)
                || state.is(BlockTags.LEAVES)
                || state.is(BlockTags.WOOL);
    }

    /** 地表材质：跟捏地形同一条规则（沿用这一列原来的地表方块，没有就用泥土）。 */
    private static BlockState surfaceState(ServerLevel sandbox, int x, int z, int top) {
        BlockState original = sandbox.getBlockState(new BlockPos(x, top, z));
        return original.isAir() ? Blocks.DIRT.defaultBlockState() : original;
    }

    private static double distance(int ax, int az, int bx, int bz) {
        double dx = ax - bx;
        double dz = az - bz;
        return Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * 灾害圆盘里有哪些城（Item 317）：城中心落进圆盘才算受灾。
     *
     * <p>按城 id 排序 —— 事件坐标、「第一个受灾城的王国」都取这份表的顺序，
     * 排序之后同 seed 的结算才逐条可复现。</p>
     */
    private static List<City> citiesWithin(SimControl sim, int centerX, int centerZ, int radius) {
        List<City> hit = new ArrayList<>();
        for (City city : sim.cities()) {
            if (distance(city.x, city.z, centerX, centerZ) <= radius) {
                hit.add(city);
            }
        }
        hit.sort(java.util.Comparator.comparingInt(c -> c.id));
        return hit;
    }

    /** 事件里填哪个王国：第一个受灾城的归属；一座城都没受灾填 0（不适用）。 */
    private static int polityOf(List<City> hit) {
        return hit.isEmpty() ? 0 : hit.get(0).polityId;
    }

    /**
     * 把一次灾害的伤亡落进名册（Item 317）。
     *
     * <p>死亡数按<b>受灾城人口 × 份额</b>折算（向上取整靠 {@code Math.round}），一次灾害合计不超过
     * {@value #MAX_DEATHS_PER_DISASTER} 人。人从 {@link SimControl#disasterDeaths} 走 ——
     * 那条路会同步城人口、扣士兵驻军、至少留一个人；每死一个再按既有的死亡账本口径记一条，
     * 死因写 {@code fire} / {@code quake}，跟瘟疫那条 {@code plague} 对齐。</p>
     *
     * @param rate  每个受灾城的人口死亡份额（0..1）
     * @param cause 死亡账本里的死因
     * @return 真正的死亡总数（名册底线截断之后实际死掉的人数）
     */
    private static int applyCasualties(MinecraftServer server, SimControl sim, List<City> hit,
                                       double rate, String cause) {
        if (hit.isEmpty() || rate <= 0.0d) {
            return 0;
        }
        int total = 0;
        for (City city : hit) {
            if (total >= MAX_DEATHS_PER_DISASTER) {
                break;
            }
            int want = Math.min((int) Math.round(city.population * rate),
                    MAX_DEATHS_PER_DISASTER - total);
            if (want <= 0) {
                continue;
            }
            String race = raceOf(sim, city.id);
            for (Resident dead : sim.disasterDeaths(city.id, want)) {
                ResidentDeaths.get(server).record(new ResidentDeaths.Death(
                        dead.id, city.id, race, dead.duty.name(), sim.day(), cause, ""));
                total++;
            }
        }
        return total;
    }

    /** 确定性随机源：同一局同一件事，每次算出来的结果一样（好复现、好测试）。 */
    private static Random rng(SimControl sim, int a, int b, int c) {
        long seed = sim.seed() * 0x9E3779B97F4A7C15L;
        seed ^= (long) a * 0xBF58476D1CE4E5B9L;
        seed ^= (long) b * 0x94D049BB133111EBL;
        seed ^= (long) c * 0x2545F4914F6CDD1DL;
        return new Random(seed);
    }

    private static Result fail(String message) {
        return new Result(false, message);
    }

    /** 地震排队：{@code [x, z, oldTop, newTop]}。瞬时状态，不进存档。 */
    private static final class QuakeQueue {
        final ArrayDeque<int[]> pending = new ArrayDeque<>();
        int applied;
    }
}
