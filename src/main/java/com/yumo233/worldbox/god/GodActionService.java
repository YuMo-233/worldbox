package com.yumo233.worldbox.god;

import java.util.Locale;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.HitResult;

import com.yumo233.worldbox.command.WorldBoxCommands;
import com.yumo233.worldbox.game.GameSavedData;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.net.SimSyncService;

/**
 * 上帝面板按钮的<b>服务端落点</b>：把 {@link GodActionKind} 翻译成一次已有的服务调用。
 *
 * <p>三条纪律：</p>
 * <ul>
 *   <li><b>不新增世界操作</b>：捏地形走 {@link SculptService}、建城走 {@link SettleService}、
 *       下令走 {@link OrderService}、三灾走 {@link DisasterService}、旁观走
 *       {@link WorldBoxCommands#god(CommandSourceStack, boolean)}。面板点一下和敲一条指令
 *       落到<b>同一段代码</b>，不存在「面板有单独一套口径」。</li>
 *   <li><b>权限不在这里另判一套</b>：先过 {@link GodPermissions#allowed(CommandSourceStack)}
 *       挡一道（早失败、少干活），但每个被调用的服务<b>自己也会再判一次</b>——那道才是权威。
 *       所以就算这里被绕过，也动不了世界。</li>
 *   <li><b>参数由服务端自己定</b>：落点取玩家视线（跟指令同一个 {@code pick} 口径），
 *       城取「当前选中」，半径 / 强度取各服务的默认值。包里不带坐标，客户端改不了。</li>
 * </ul>
 *
 * <p>返回值一定是一句人话：沙盘里原版聊天层是关的，这行会经
 * {@link com.yumo233.worldbox.net.GodActionResultPayload} 回到面板的 {@code #god-msg}，
 * 是玩家唯一能看到的回执。</p>
 */
public final class GodActionService {

    /**
     * 面板捏地形的半径：报告 §4.2 说 WorldBox 的「抬高 / 降低」本体就是一把笔刷 + 一个量。
     * 12 是「一眼能看出地形变了、又不用点十下」的档位（沙盘 512 格时约 2.3% 边宽）。
     */
    public static final int SCULPT_RADIUS = 12;
    /** 面板捏地形的升降量：{@code SculptPlan} 允许 1..32，取 4 ≈ 一屏高的 1/6。 */
    public static final int SCULPT_AMOUNT = 4;
    /** 视线落点最远看多少格（跟 {@link SandboxGodCommands} 的 {@code REACH} 同值）。 */
    private static final double REACH = 256.0d;

    private static final Logger LOGGER = LogUtils.getLogger();

    private GodActionService() {}

    /** 一次面板动作的结果；{@code message} 一定会被显示出来。 */
    public record Result(boolean ok, String message) {}

    /**
     * 按协议值分派（{@link com.yumo233.worldbox.net.GodActionNetwork} 用这个入口）。
     * 认不出来的值不抛异常，回一行「不认识的动作」—— 客户端版本对不上时不至于把连接打崩。
     */
    public static Result apply(ServerPlayer player, String actionId) {
        GodActionKind kind = GodActionKind.fromId(actionId);
        if (kind == null) {
            return fail("不认识的上帝动作：" + actionId);
        }
        return apply(player, kind);
    }

    /**
     * 按枚举分派（单测 / GameTest 直接调这个，不用编包）。
     *
     * <p>{@code player == null}（控制台 / 测试没给玩家）一律拒：面板动作都要「谁点的」，
     * 建城还要拿玩家名当王国名。</p>
     */
    public static Result apply(ServerPlayer player, GodActionKind kind) {
        if (player == null) {
            return fail("这条动作要玩家来点");
        }
        if (kind == null) {
            return fail("动作丢了");
        }
        // 游戏模式切换用的是真实游戏模式，不是权限：先把权限挡在前面。
        CommandSourceStack source = player.createCommandSourceStack();
        if (!GodPermissions.allowed(source)) {
            return fail(GodTools.DENY_MESSAGE);
        }
        Result result = switch (kind) {
            case SCULPT_RAISE -> sculpt(source, player, SculptPlan.Mode.RAISE);
            case SCULPT_LOWER -> sculpt(source, player, SculptPlan.Mode.LOWER);
            case SCULPT_FLATTEN -> sculpt(source, player, SculptPlan.Mode.FLATTEN);
            case SCULPT_UNDO -> undo(source);
            case SETTLE -> settle(source, player);
            case ORDER_EXPAND -> expand(source, player);
            case ORDER_ATTACK -> attack(source, player);
            case DISASTER_FIRE -> disaster(source, player, DisasterKind.FIRE);
            case DISASTER_PLAGUE -> disaster(source, player, DisasterKind.PLAGUE);
            case DISASTER_QUAKE -> disaster(source, player, DisasterKind.QUAKE);
            case VIEW_GOD_ON -> view(source, true);
            case VIEW_GOD_OFF -> view(source, false);
        };
        // 3D 快捷栏的「最近用过」在这里记：面板按钮与快捷栏格子都走这一个入口，
        // 所以两条路记出来的顺序天然一致。只记**真执行成功**的（点了个没选城的「扩张」不算用过）。
        if (result.ok()) {
            remember(player, kind);
        }
        LOGGER.info("[worldbox] god panel {} → ok={} {}", kind.id(), result.ok(), result.message());
        return result;
    }

    /** 把这次用的能力挪到快捷栏最前面（顺序落在 {@code GameSavedData}，读档 / 重开都还在）。 */
    private static void remember(ServerPlayer player, GodActionKind kind) {
        MinecraftServer server = player.getServer();
        if (server == null || kind == null) {
            return;
        }
        if (GameSavedData.get(server).touchGodRecent(kind.id())) {
            LOGGER.info("[worldbox] god panel 快捷栏顺序更新：{}", GodRecents.describe(GameSavedData.get(server).godRecents()));
        }
    }

    // ---------------------------------------------------------------- 各类动作

    private static Result sculpt(CommandSourceStack source, ServerPlayer player, SculptPlan.Mode mode) {
        BlockPos pos = pick(player);
        SculptService.Submission submission = SculptService.submit(source, pos.getX(), pos.getZ(),
                SCULPT_RADIUS, mode, SCULPT_AMOUNT);
        return new Result(submission.ok(), submission.message());
    }

    private static Result undo(CommandSourceStack source) {
        SculptService.Submission submission = SculptService.undo(source);
        return new Result(submission.ok(), submission.message());
    }

    /** 建城：落点取视线，城名留空让 {@link SettleService} 用它自己的默认名（不做面板专有命名规则）。 */
    private static Result settle(CommandSourceStack source, ServerPlayer player) {
        BlockPos pos = pick(player);
        SettleService.Outcome outcome = SettleService.settle(source, pos.getX(), pos.getZ(), "", null);
        return new Result(outcome.ok(), outcome.message());
    }

    private static Result expand(CommandSourceStack source, ServerPlayer player) {
        int cityId = selectedCityId(player);
        if (cityId <= 0) {
            return fail("先左键点选一座城，再点「扩张」");
        }
        OrderService.Outcome outcome = OrderService.expand(source, cityId);
        return new Result(outcome.ok(), outcome.message());
    }

    /**
     * 出兵：主体是选中的城，目标是<b>最近的一座别国城</b>。
     *
     * <p>为什么不让人再选一次目标：面板只有一格「进攻」，多一次目标选择就要多一套选中态，
     * 而「打最近的邻居」是这张地图上唯一不需要解释的选择。要精确指定目标仍走
     * {@code /worldbox order attack <城号> <目标城号>}（参数一个没少）。</p>
     */
    private static Result attack(CommandSourceStack source, ServerPlayer player) {
        int cityId = selectedCityId(player);
        if (cityId <= 0) {
            return fail("先左键点选一座城，再点「进攻」");
        }
        SandboxSim sim = SimHost.get(player.getServer());
        City city = sim == null ? null : sim.city(cityId);
        if (city == null) {
            return fail("没有 #" + cityId + " 这座城了，重新点选一座");
        }
        City target = GodTarget.nearestForeignCity(sim, city);
        if (target == null) {
            return fail("城 #" + cityId + " 周围没有别国的城，没人可打");
        }
        OrderService.Outcome outcome = OrderService.attack(source, cityId, target.id);
        return new Result(outcome.ok(), outcome.message());
    }

    private static Result disaster(CommandSourceStack source, ServerPlayer player, DisasterKind kind) {
        BlockPos pos = pick(player);
        DisasterService.Result result = DisasterService.start(source, kind, pos.getX(), pos.getZ(),
                DisasterService.defaultRadius(kind), DisasterService.defaultStrength(kind));
        return new Result(result.ok(), result.message());
    }

    private static Result view(CommandSourceStack source, boolean on) {
        int handled = WorldBoxCommands.god(source, on);
        if (handled == 0) {
            return fail("旁观视角切不了（这条只在沙盘里好使）");
        }
        return ok(on ? "旁观视角：开（WASD 飞 · 空格升 · Shift 降）" : "旁观视角：关（回到创造模式，已落地面）");
    }

    // ---------------------------------------------------------------- 取数

    /** 玩家视线的落点；看不出去就用玩家脚下（跟 {@code SandboxGodCommands.pick} 同一口径）。 */
    private static BlockPos pick(ServerPlayer player) {
        HitResult hit = player.pick(REACH, 0.0f, false);
        return BlockPos.containing(hit.getLocation());
    }

    /**
     * 服务端记着的「当前选中」那座城；没选中 / 选的是军队就返回 0。
     *
     * <p>读的是 {@link SimSyncService.Settings}——也就是 HUD 与 {@code SimSelectPayload} 用的同一份
     * 选中态。面板不另存一份，所以「面板认为选中谁」和「界面高亮谁」永远同一个数。</p>
     */
    public static int selectedCityId(ServerPlayer player) {
        MinecraftServer server = player == null ? null : player.getServer();
        if (server == null) {
            return 0;
        }
        SimSyncService.Settings settings = SimSyncService.settings(server, player);
        return settings.selectedKind == SimSnapshot.SELECT_CITY ? settings.selectedId : 0;
    }

    /** 一行给日志/门禁看的读数：面板这一轮各动作的常量。 */
    public static String constants() {
        return String.format(Locale.ROOT, "sculptRadius=%d sculptAmount=%d reach=%.0f actions=%d",
                SCULPT_RADIUS, SCULPT_AMOUNT, REACH, GodActionKind.values().length);
    }

    private static Result ok(String message) {
        return new Result(true, message);
    }

    private static Result fail(String message) {
        return new Result(false, message);
    }
}
