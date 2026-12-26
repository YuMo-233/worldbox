package com.yumo233.worldbox.god;

import java.util.Locale;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.HitResult;

import com.yumo233.worldbox.game.GameSavedData;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;
import com.yumo233.worldbox.net.SimSyncService;

/**
 * 上帝面板按钮的<b>服务端落点</b>：把 {@link GodActionKind} 翻译成一次已有的服务调用。
 *
 * <p>三条纪律：</p>
 * <ul>
 *   <li><b>不新增世界操作</b>：捏地形走 {@link SculptService}、建城走 {@link SettleService}、
 *       下令走 {@link OrderService}、三灾走 {@link DisasterService}、旁观走
 *       {@link GodModeService#toggle(CommandSourceStack, boolean)}。面板点一下和敲一条指令
 *       落到<b>同一段代码</b>，不存在「面板有单独一套口径」。</li>
 *   <li><b>权限不在这里另判一套</b>：先过 {@link GodPermissions#allowed(CommandSourceStack)}
 *       挡一道（早失败、少干活），但每个被调用的服务<b>自己也会再判一次</b>——那道才是权威。
 *       所以就算这里被绕过，也动不了世界。</li>
*   <li><b>参数由服务端自己定</b>：落点默认取玩家视线（跟指令同一个 {@code pick} 口径）；
*       Item 299 的瞄准态会带一个光标落点上来（{@code (x,z)}），服务端复核距离 / 边界后才用，
*       越界就夹回世界里、太远就回退视线落点——客户端改不了口径。城取「当前选中」，
*       半径 / 强度取面板选的那一档（Item 313），没选就回落到 {@link GodBrush} 的自定义 / 默认档，
*       越界值由 {@link GodBrush#requested(int, int)} 夹住 —— 跟落点一样不信客户端。</li>
* </ul>
 *
 * <p>返回值一定是一句人话：沙盘里原版聊天层是关的，这行会经
 * {@link com.yumo233.worldbox.net.GodActionResultPayload} 回到面板的 {@code #god-msg}，
 * 是玩家唯一能看到的回执。</p>
 */
public final class GodActionService {

    /**
     * 面板捏地形的半径：报告 §4.2 说 WorldBox 的「抬高 / 降低」本体就是一把笔刷 + 一个量。
     * 12 是「一眼能看出地形变了、又不用点十下」的档位（沙盘 512 格时约 2.3% 边宽）——
     * 现在它只是 {@link GodBrush#RADIUS_DEFAULT} 的别名（单一事实源挪到 GodBrush），
     * 面板每一格选过档之后就不读它。
     */
    public static final int SCULPT_RADIUS = GodBrush.RADIUS_DEFAULT;
    /** 面板捏地形的升降量：{@code SculptPlan} 允许 1..32，取 4 ≈ 一屏高的 1/6（同上，别名）。 */
    public static final int SCULPT_AMOUNT = GodBrush.AMOUNT_DEFAULT;
    /** 视线落点最远看多少格（跟 {@link SandboxGodCommands} 的 {@code REACH} 同值）。 */
    private static final double REACH = 256.0d;

    /** 视线落点最远看多少格（客户端的落点指示也要读它，两边不能各写一个数）。 */
    public static double reach() {
        return REACH;
    }

    private static final Logger LOGGER = LogUtils.getLogger();

    private GodActionService() {}

    /** 一次面板动作的结果；{@code message} 一定会被显示出来。 */
    public record Result(boolean ok, String message) {}

    /**
     * 按协议值分派（{@link com.yumo233.worldbox.net.GodActionNetwork} 用这个入口）。
     * 认不出来的值不抛异常，回一行「不认识的动作」—— 客户端版本对不上时不至于把连接打崩。
     */
    public static Result apply(ServerPlayer player, String actionId) {
        return apply(player, actionId, (BlockPos) null, GodBrush.requested(0, 0));
    }

    /** 瞄准态：带一个光标落点（{@code blockX/blockZ}）的入口；落点由服务端复核后才用。 */
    public static Result apply(ServerPlayer player, String actionId, int blockX, int blockZ) {
        return apply(player, actionId, new BlockPos(blockX, 0, blockZ), GodBrush.requested(0, 0));
    }

    /**
     * 瞄准态 + 笔刷档的入口（{@link com.yumo233.worldbox.net.GodActionNetwork} 走这个）：
     * 半径 / 强度是<b>客户端选的值</b>，{@code 0} 表示那一档没选。
     */
    public static Result apply(ServerPlayer player, String actionId, int blockX, int blockZ,
                              int radius, int amount) {
        return apply(player, actionId, new BlockPos(blockX, 0, blockZ),
                GodBrush.requested(radius, amount));
    }

    /**
     * 瞄准态 + 笔刷档 + 元素的入口（{@link com.yumo233.worldbox.net.GodActionNetwork} 走这个）：
     * 元素画笔（{@link GodActionKind#ELEMENT_PAINT}）把面板选的元素 id 一起带上来，
     * 其他能力收到也忽略。
     */
    public static Result apply(ServerPlayer player, String actionId, int blockX, int blockZ,
                              int radius, int amount, String elementId) {
        return apply(player, actionId, new BlockPos(blockX, 0, blockZ),
                GodBrush.requested(radius, amount), ElementKind.requested(elementId));
    }

    /** 不带落点、只带笔刷档的入口（点-less 的能力；落点仍取视线）。 */
    public static Result apply(ServerPlayer player, String actionId, BlockPos point,
                              int radius, int amount) {
        return apply(player, actionId, point, GodBrush.requested(radius, amount), ElementKind.DEFAULT);
    }

    /** 不带落点 + 带元素的入口（{@link com.yumo233.worldbox.net.GodActionNetwork} 的点-less 分支）。 */
    public static Result apply(ServerPlayer player, String actionId, BlockPos point,
                              int radius, int amount, String elementId) {
        return apply(player, actionId, point, GodBrush.requested(radius, amount),
                ElementKind.requested(elementId));
    }

    private static Result apply(ServerPlayer player, String actionId, BlockPos point, GodBrush brush) {
        return apply(player, actionId, point, brush, ElementKind.DEFAULT);
    }

    /** 协议值入口的收口：先认动作、再认元素，认不出各回一行（不抛异常）。 */
    private static Result apply(ServerPlayer player, String actionId, BlockPos point, GodBrush brush,
                               ElementKind element) {
        GodActionKind kind = GodActionKind.fromId(actionId);
        if (kind == null) {
            return fail("不认识的上帝动作：" + actionId);
        }
        return apply(player, kind, point, brush, element);
    }

    /**
     * 按枚举分派（单测 / GameTest 直接调这个，不用编包）。
     *
     * <p>{@code player == null}（控制台 / 测试没给玩家）一律拒：面板动作都要「谁点的」，
     * 建城还要拿玩家名当王国名。</p>
     */
    public static Result apply(ServerPlayer player, GodActionKind kind) {
        return apply(player, kind, (BlockPos) null, GodBrush.requested(0, 0));
    }

    /**
     * 真正分派：{@code point == null} 时落点取玩家视线（旧口径），否则用瞄准态带上来的光标落点，
     * 并先过 {@link #target} 的复核（夹进世界边界 + 距离不得超过 {@link #REACH}）。
     */
    public static Result apply(ServerPlayer player, GodActionKind kind, BlockPos point) {
        return apply(player, kind, point, GodBrush.requested(0, 0));
    }

    /**
     * 带笔刷档的入口（GameTest / 单测直接调这个，不用编包）；{@code brush == null} 当默认档。
     */
    public static Result apply(ServerPlayer player, GodActionKind kind, BlockPos point, GodBrush brush) {
        return apply(player, kind, point, brush, ElementKind.DEFAULT);
    }

    /** 带笔刷档 + 元素的入口（元素画笔用）；{@code brush == null} 当默认档。 */
    private static Result apply(ServerPlayer player, GodActionKind kind, BlockPos point, GodBrush brush,
                                ElementKind element) {
        if (player == null) {
            return fail("这条动作要玩家来点");
        }
        if (kind == null) {
            return fail("动作丢了");
        }
        // 游戏模式切换用的是真实游戏模式，不是权限：先把权限挡在前面。
        CommandSourceStack source = player.createCommandSourceStack();
        if (!GodPermissions.allowed(source, kind)) {
            return fail(GodPermissions.denyMessage(source, kind));
        }
        Target target = target(player, point);
        Result result = switch (kind) {
            case SCULPT_RAISE -> sculpt(source, target, SculptPlan.Mode.RAISE, brush);
            case SCULPT_LOWER -> sculpt(source, target, SculptPlan.Mode.LOWER, brush);
            case SCULPT_FLATTEN -> sculpt(source, target, SculptPlan.Mode.FLATTEN, brush);
            case SCULPT_UNDO -> undo(source);
            case SETTLE -> settle(source, target);
            case ORDER_EXPAND -> expand(source, player);
            case ORDER_ATTACK -> attack(source, player);
            case DISASTER_FIRE -> disaster(source, player, DisasterKind.FIRE, target);
            case DISASTER_PLAGUE -> disaster(source, player, DisasterKind.PLAGUE, target);
            case DISASTER_QUAKE -> disaster(source, player, DisasterKind.QUAKE, target);
            case VIEW_GOD_ON -> view(source, true);
            case VIEW_GOD_OFF -> view(source, false);
            case ELEMENT_PAINT -> paintElement(source, target, brush, element);
        };
        // 3D 快捷栏的「最近用过」在这里记：面板按钮与快捷栏格子都走这一个入口，
        // 所以两条路记出来的顺序天然一致。只记**真执行成功**的（点了个没选城的「扩张」不算用过）。
        if (result.ok()) {
            remember(player, kind);
        }
        LOGGER.info("[worldbox] god panel {} → ok={} {}", kind.id(), result.ok(), result.message());
        if (point != null) {
            // 判据读这一行：带落点的动作最后实际用了哪个格、是从哪来的（光标 / 视线回退）
            LOGGER.info("[worldbox] god panel {} 落点=({},{}) 来源={}",
                    kind.id(), target.pos().getX(), target.pos().getZ(), target.source());
        }
        return result;
    }

    /** 把这次用的能力挪到快捷栏最前面（顺序落在 {@code GameSavedData}，读档 / 重开都还在）。 */
    private static void remember(ServerPlayer player, GodActionKind kind) {
        MinecraftServer server = player.getServer();
        if (server == null || kind == null) {
            return;
        }
        boolean changed = GameSavedData.get(server).touchGodRecent(kind.id());
        // Item 261：槽位位置固定之后，这里每次都用「格子号=能力」把当前映射打全 ——
        // 门禁要证明「连用三个能力后每格位置没变」，读的就是这行，不能只在变化时打。
        LOGGER.info("[worldbox] god panel 快捷栏槽位 变化={} {} 槽位映射={}",
                changed, GodRecents.describe(GameSavedData.get(server).godRecents()),
                GodRecents.slots(GameSavedData.get(server).godRecents()));
    }

    // ---------------------------------------------------------------- 各类动作

    /**
     * 捏地形：半径 / 强度取面板选的笔刷（{@code null} = 默认档）。
     *
     * <p>{@link GodBrush#requested(int, int)} 已经把越界值收口过了，所以这里拿到的
     * {@code used} 一定在 {@code 1..256} / {@code 1..32} 里，再往下交给
     * {@link SculptService}（它自己还会按世界边界复核一遍）。</p>
     */
    private static Result sculpt(CommandSourceStack source, Target target, SculptPlan.Mode mode,
                                 GodBrush brush) {
        BlockPos pos = target.pos();
        GodBrush used = brush == null ? GodBrush.DEFAULT : brush;
        // 判据读这一行：这一笔到底用了哪一档（面板选的是否真的生效，一眼看得出来）
        LOGGER.info("[worldbox] god panel 笔刷 {} 能力={} 落点=({},{})",
                used.describe(), mode.id(), pos.getX(), pos.getZ());
        SculptService.Submission submission = SculptService.submit(source, pos.getX(), pos.getZ(),
                used.radius(), mode, used.amount());
        return new Result(submission.ok(), submission.message());
    }

    private static Result undo(CommandSourceStack source) {
        SculptService.Submission submission = SculptService.undo(source);
        return new Result(submission.ok(), submission.message());
    }

    /** 建城：落点取视线，城名留空让 {@link SettleService} 用它自己的默认名（不做面板专有命名规则）。 */
    private static Result settle(CommandSourceStack source, Target target) {
        BlockPos pos = target.pos();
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
        SimView sim = SimHost.get(player.getServer());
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

    private static Result disaster(CommandSourceStack source, ServerPlayer player, DisasterKind kind,
            Target target) {
        BlockPos pos = target.pos();
        DisasterService.Result result = DisasterService.start(source, kind, pos.getX(), pos.getZ(),
                DisasterService.defaultRadius(kind), DisasterService.defaultStrength(kind));
        return new Result(result.ok(), result.message());
    }

    /** 元素画笔：目标落点 + 面板选的元素，交给 {@link ElementService} 画到地表。 */
    private static Result paintElement(CommandSourceStack source, Target target, GodBrush brush,
                                         ElementKind element) {
        BlockPos pos = target.pos();
        GodBrush used = brush == null ? GodBrush.DEFAULT : brush;
        ElementService.Result result = ElementService.paint(source, element, pos.getX(), pos.getZ(),
                used.radius(), used.amount());
        return new Result(result.ok(), result.message());
    }

    private static Result view(CommandSourceStack source, boolean on) {
        // 落点跟 /worldbox god on|off 是同一个（Item 235：业务从命令树搬到 GodModeService）。
        GodModeService.Result toggled = GodModeService.toggle(source, on);
        if (!toggled.ok()) {
            return fail("旁观视角切不了（这条只在沙盘里好使）");
        }
        return ok(on ? "旁观视角：开（WASD 飞 · 空格升 · Shift 降）" : "旁观视角：关（回到创造模式，已落地面）");
    }

    // ---------------------------------------------------------------- 取数

    /** 复核后的落点：坐标 + 它的来源（{@code 光标} / {@code 光标(夹紧)} / {@code 视线}），日志判据读它。 */
    private record Target(BlockPos pos, String source) {}

    /**
     * 落点复核（Item 299）：没带坐标就用视线；带了坐标也<b>不照单全收</b>——
     * 先夹进沙盘世界里（{@link SandboxParams#size()}），再看距离有没有超过 {@link #REACH}，
     * 超了回退视线落点。所以客户端发什么坐标都改不了「能打到多远、能打到哪」这两条。
     */
    private static Target target(ServerPlayer player, BlockPos point) {
        BlockPos sight = pick(player);
        if (point == null) {
            return new Target(sight, "视线");
        }
        int size = SandboxParams.get().size();
        int clampedX = Math.max(0, Math.min(size - 1, point.getX()));
        int clampedZ = Math.max(0, Math.min(size - 1, point.getZ()));
        boolean clamped = clampedX != point.getX() || clampedZ != point.getZ();
        double dx = (clampedX + 0.5D) - player.getX();
        double dz = (clampedZ + 0.5D) - player.getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        if (distance > REACH) {
            LOGGER.info("[worldbox] god panel 光标落点=({},{}) 距离={} 超 {}，回退视线落点",
                    point.getX(), point.getZ(), String.format(Locale.ROOT, "%.1f", distance),
                    String.format(Locale.ROOT, "%.0f", REACH));
            return new Target(sight, "视线");
        }
        return new Target(new BlockPos(clampedX, sight.getY(), clampedZ), clamped ? "光标(夹紧)" : "光标");
    }

    /**
     * 玩家视线的原始命中（含「没打到方块」这个结果）。
     *
     * <p>Item 261 起客户端俯瞰段的落点指示也要用同一口径，所以这里是 {@code public}：
     * 画面里画的格 = 服务端会用的格，只有一条实现。{@code MISS} 表示看到的是空气
     * （够不到 / 指空），调用方据此「不画指示」。</p>
     */
    public static HitResult pickResult(net.minecraft.world.entity.Entity viewer) {
        if (viewer == null) {
            return null;
        }
        return viewer.pick(REACH, 0.0f, false);
    }

    /** 玩家视线的落点；看不出去就用玩家脚下（跟 {@code SandboxGodCommands.pick} 同一口径）。 */
    public static BlockPos pick(net.minecraft.world.entity.Entity viewer) {
        HitResult hit = pickResult(viewer);
        if (hit == null) {
            return BlockPos.containing(0.0D, 0.0D, 0.0D);
        }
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
        return String.format(Locale.ROOT,
                "sculptRadius=%d sculptAmount=%d brush=%s custom=%s presets=%s reach=%.0f actions=%d",
                SCULPT_RADIUS, SCULPT_AMOUNT, GodBrush.DEFAULT.describe(), GodBrush.custom().describe(),
                GodBrush.presets(), REACH, GodActionKind.values().length);
    }

    private static Result ok(String message) {
        return new Result(true, message);
    }

    private static Result fail(String message) {
        return new Result(false, message);
    }
}
