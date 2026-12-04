package com.yumo233.worldbox.command;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TravelTargets;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimSyncService;
import com.yumo233.worldbox.sim.SimView;

/**
 * {@code /worldbox travel ...}：沙盘里几座城之间瞬移（M3b 之后人走远了太费腿）。
 *
 * <p>只在沙盘维度里好用；不在沙盘就礼貌拒绝、一个人都不动。落点规则固定：
 * 落在城所在列的最高实体阻挡方块顶上，旁观者再往上 30 格俯瞰。不切游戏模式、
 * 不动重力、不写回程点（回程点 {@code /worldbox leave} 早就存好了）。</p>
 *
 * <p>选城规则全部在 {@link TravelTargets}（纯逻辑、可单测），这里只负责把
 * {@link City} 翻译成 {@link TravelTargets.CityRef}、再照结果 teleport 一次。</p>
 */
public final class SandboxTravelCommands {

    /** 城的名字一般一两个词，连空格一起收，省得玩家为了空格加引号。 */
    private static final SuggestionProvider<CommandSourceStack> CITY_SUGGESTIONS =
            (context, builder) -> {
                List<String> options = new ArrayList<>();
                for (TravelTargets.CityRef city : cityRefs(context.getSource())) {
                    options.add(Integer.toString(city.id()));
                    String name = city.name() == null ? "" : city.name().trim();
                    if (!name.isEmpty() && !name.contains(" ")) {
                        options.add(name);
                    }
                }
                return SharedSuggestionProvider.suggest(options, builder);
            };

    private SandboxTravelCommands() {}

    /** 挂到 {@code /worldbox} 主链上的那个节点。 */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("travel")
                .executes(context -> list(context.getSource()))
                .then(Commands.literal("city")
                        .then(Commands.argument("query", StringArgumentType.greedyString())
                                .suggests(CITY_SUGGESTIONS)
                                .executes(context -> city(context.getSource(), StringArgumentType.getString(context, "query")))))
                .then(Commands.literal("nearest").executes(context -> nearest(context.getSource())))
                .then(Commands.literal("next").executes(context -> step(context.getSource(), true)))
                .then(Commands.literal("prev").executes(context -> step(context.getSource(), false)))
                .then(Commands.literal("selected").executes(context -> selected(context.getSource())))
                .then(Commands.literal("board").executes(context -> board(context.getSource())));
    }

    // ---------------------------------------------------------------- 城的来源

    /** 城表的纯逻辑快照（按 id 升序），拿 {@link SimHost#view} 的深拷贝，不会动到模拟核心。 */
    private static List<TravelTargets.CityRef> cityRefs(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        SimView view = SimHost.view(server);
        List<TravelTargets.CityRef> refs = new ArrayList<>();
        if (view == null) {
            return refs;
        }
        for (City city : view.cities()) {
            refs.add(new TravelTargets.CityRef(city.id, city.name, city.x, city.z, city.tier, city.population));
        }
        refs.sort(Comparator.comparingInt(TravelTargets.CityRef::id));
        return refs;
    }

    /** 玩家脚下踩着哪座城（按各自的平台半径算），没有就 -1。 */
    private static int standingCityId(List<TravelTargets.CityRef> cities, double x, double z) {
        int best = -1;
        double bestDist = Double.MAX_VALUE;
        for (TravelTargets.CityRef city : cities) {
            double dx = city.x() + 0.5 - x;
            double dz = city.z() + 0.5 - z;
            double dist = dx * dx + dz * dz;
            double radius = CityPlots.platformRadius(city.tier());
            if (dist <= radius * radius && dist < bestDist) {
                best = city.id();
                bestDist = dist;
            }
        }
        return best;
    }

    /** HUD 当前选中的城 id，没选城就 -1。 */
    private static int hudSelectedCityId(MinecraftServer server) {
        SimSyncService.Settings settings = SimSyncService.settings(server);
        return settings.selectedKind == SimSnapshot.SELECT_CITY ? settings.selectedId : -1;
    }

    // ---------------------------------------------------------------- 子指令

    /** {@code /worldbox travel}：列出全部城 {@code id 名字 等级 人口 距离}。 */
    private static int list(CommandSourceStack source) {
        List<TravelTargets.CityRef> cities = cityRefs(source);
        if (cities.isEmpty()) {
            source.sendFailure(Component.literal("沙盘里还没有城（模拟还没跑起来？等等再来）"));
            return 0;
        }
        Vec3 at = source.getPosition();
        source.sendSuccess(() -> Component.literal("沙盘里的城（" + cities.size() + " 座）："), false);
        for (TravelTargets.CityRef city : cities) {
            double dx = city.x() + 0.5 - at.x;
            double dz = city.z() + 0.5 - at.z;
            long dist = Math.round(Math.sqrt(dx * dx + dz * dz));
            String line = String.format(Locale.ROOT, "%d %s 等级%d 人口%d 距离%d",
                    city.id(), city.name() == null ? "" : city.name(), city.tier(), city.population(), dist);
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return cities.size();
    }

    /** {@code /worldbox travel city <id|名字前缀>}。 */
    private static int city(CommandSourceStack source, String query) {
        ServerPlayer player = sandboxPlayer(source);
        if (player == null) {
            return 0;
        }
        TravelTargets.Resolution resolution = TravelTargets.resolveCity(query, cityRefs(source));
        if (!resolution.ok()) {
            source.sendFailure(Component.literal(resolution.error()));
            return 0;
        }
        return teleport(source, player, resolution.city(), "city " + query);
    }

    /** {@code /worldbox travel nearest}：最近的城，排除脚下这座。 */
    private static int nearest(CommandSourceStack source) {
        ServerPlayer player = sandboxPlayer(source);
        if (player == null) {
            return 0;
        }
        List<TravelTargets.CityRef> cities = cityRefs(source);
        int current = standingCityId(cities, player.getX(), player.getZ());
        TravelTargets.CityRef target = TravelTargets.nearest(cities, player.getX(), player.getZ(), current);
        if (target == null) {
            source.sendFailure(Component.literal("附近没有别的城可去（沙盘里只有你脚下这一座）"));
            return 0;
        }
        return teleport(source, player, target, "nearest");
    }

    /** {@code /worldbox travel next|prev}：按 id 顺序环状切。 */
    private static int step(CommandSourceStack source, boolean forward) {
        ServerPlayer player = sandboxPlayer(source);
        if (player == null) {
            return 0;
        }
        List<TravelTargets.CityRef> cities = cityRefs(source);
        if (cities.isEmpty()) {
            source.sendFailure(Component.literal("沙盘里还没有城（模拟还没跑起来？等等再来）"));
            return 0;
        }
        // 脚下有城就以脚下为准；不然拿 HUD 选中当锚点；再不然就从最小/最大的 id 起跳。
        int current = standingCityId(cities, player.getX(), player.getZ());
        if (current < 0) {
            current = hudSelectedCityId(source.getServer());
        }
        List<Integer> ids = TravelTargets.sortedIds(cities);
        int targetId = forward ? TravelTargets.next(ids, current) : TravelTargets.prev(ids, current);
        TravelTargets.CityRef target = null;
        for (TravelTargets.CityRef city : cities) {
            if (city.id() == targetId) {
                target = city;
                break;
            }
        }
        if (target == null) {
            source.sendFailure(Component.literal("城表对不上（id " + targetId + " 不存在），可能要 /worldbox travel 看一眼"));
            return 0;
        }
        return teleport(source, player, target, forward ? "next" : "prev");
    }

    /** {@code /worldbox travel selected}：去 HUD 选中的城。 */
    private static int selected(CommandSourceStack source) {
        ServerPlayer player = sandboxPlayer(source);
        if (player == null) {
            return 0;
        }
        int selectedId = hudSelectedCityId(source.getServer());
        if (selectedId < 0) {
            source.sendFailure(Component.literal("HUD 里没选中城（先点一座城，或者 /worldbox ui select city:<号>）"));
            return 0;
        }
        TravelTargets.CityRef target = null;
        for (TravelTargets.CityRef city : cityRefs(source)) {
            if (city.id() == selectedId) {
                target = city;
                break;
            }
        }
        if (target == null) {
            source.sendFailure(Component.literal("HUD 选中的城 #" + selectedId + " 已经不在了"));
            return 0;
        }
        return teleport(source, player, target, "selected");
    }

    /** {@code /worldbox travel board}：回棋盘中心上空，落点与 {@code /worldbox enter} 完全一致。 */
    private static int board(CommandSourceStack source) {
        ServerPlayer player = sandboxPlayer(source);
        if (player == null) {
            return 0;
        }
        ServerLevel sandbox = (ServerLevel) player.level();
        SandboxParams params = SandboxParams.get();
        sandbox.getChunk(params.centerBlockX() >> 4, params.centerBlockZ() >> 4);
        int surface = sandbox.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                params.centerBlockX(), params.centerBlockZ());
        double targetY = Math.min(surface + 40.0, sandbox.getMaxBuildHeight() - 2.0);

        player.teleportTo(sandbox, params.centerX(), targetY, params.centerZ(),
                player.getYRot(), player.getXRot());
        settle(player);

        String text = String.format(Locale.ROOT, "回棋盘中心上空（%.1f %.1f %.1f）", params.centerX(), targetY, params.centerZ());
        source.sendSuccess(() -> Component.literal(text), false);
        WorldBoxMod.LOGGER.info("[worldbox] travel board → ({}, {}, {})", params.centerX(), targetY, params.centerZ());
        return 1;
    }

    // ---------------------------------------------------------------- 传送本体

    /**
     * 把玩家送到某座城的正上方一列。
     *
     * <p>列取 {@code (City.x, City.z)}；Y 取该列最高实体阻挡方块顶，旁观者 +30 俯瞰、否则 +1 站地，
     * 再夹进可建高度。传完清速度与下落距离。</p>
     */
    private static int teleport(CommandSourceStack source, ServerPlayer player, TravelTargets.CityRef city, String reason) {
        ServerLevel sandbox = (ServerLevel) player.level();
        SandboxParams params = SandboxParams.get();
        if (!params.containsBlock(city.x(), city.z())) {
            source.sendFailure(Component.literal("这座城在棋盘外面（棋盘缩过？），不敢传"));
            return 0;
        }

        double x = city.x() + 0.5;
        double z = city.z() + 0.5;
        // getHeight 只读「已经加载」的区块：没加载的列它会直接返回本维度最低点（沙盘是 0），
        // 那样人就被埋进地底了。先把城所在的区块同步要出来，再读高度图。
        sandbox.getChunk(city.x() >> 4, city.z() >> 4);
        // getHeight 给的是「最高实体阻挡方块 + 1」，所以顶面 y 先减一。
        int topY = sandbox.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, city.x(), city.z()) - 1;
        double y = Math.min(TravelTargets.landingY(topY, player.isSpectator()), sandbox.getMaxBuildHeight() - 2.0);

        player.teleportTo(sandbox, x, y, z, player.getYRot(), player.getXRot());
        settle(player);

        String text = String.format(Locale.ROOT, "已传到 %s（%.1f %.1f %.1f）%s",
                city.label(), x, y, z, player.isSpectator() ? "，俯瞰视角" : "");
        source.sendSuccess(() -> Component.literal(text), false);
        WorldBoxMod.LOGGER.info("[worldbox] travel {} → #{} {} ({}, {}, {})", reason, city.id(), city.name(), x, y, z);
        return 1;
    }

    /** 传完别让人带着旧速度飞出去、也别把高度差记成下落。 */
    private static void settle(ServerPlayer player) {
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0.0F;
    }

    /** 取玩家并确认他在沙盘里；不满足就发失败提示并返回 {@code null}。 */
    private static ServerPlayer sandboxPlayer(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("这条指令要玩家来执行"));
            return null;
        }
        if (!SandboxDimension.isSandbox(player.level())) {
            source.sendFailure(Component.literal("你现在不在沙盘里，/worldbox travel 只在沙盘里好使（进沙盘用 /worldbox enter）"));
            return null;
        }
        return player;
    }
}
