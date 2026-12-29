package com.yumo233.worldbox.command;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.CreatureEntityService;
import com.yumo233.worldbox.entity.ResidentDeaths;
import com.yumo233.worldbox.entity.ResidentEntityService;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameRules;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameState;
import com.yumo233.worldbox.far.FarDebugStats;
import com.yumo233.worldbox.far.OverlayRefreshQueue;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.god.DisasterCommands;
import com.yumo233.worldbox.god.GodPermissions;
import com.yumo233.worldbox.god.SandboxGodCommands;
import com.yumo233.worldbox.god.GodModeService;
import com.yumo233.worldbox.host.HostCheck;
import com.yumo233.worldbox.net.SimSyncService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureRaid;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimView;

/**
 * {@code /worldbox} 指令：进沙盘、出沙盘、切上帝视角、看状态。
 *
 * <p>权限等级 2。上帝视角就是旁观者模式（自由飞、穿墙、可加速），M1 不做自定义相机实体。</p>
 */
public final class WorldBoxCommands {
    /** 玩家持久化数据里存放「进沙盘之前在哪」的键。 */
    private static final String TAG_RETURN = "worldbox_return";

    private WorldBoxCommands() {}

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("worldbox")
                .then(gated("enter").executes(context -> enter(context.getSource())))
                .then(Commands.literal("leave").executes(context -> leave(context.getSource())))
                // ---- 玩法命令表（Item 324）：/worldbox help ----
                // 故意不设门槛：玩家看得到有哪些命令，才不会去翻源码或猜「未知命令」是什么意思。
                // 正文是纯数据（CommandHelp），不列 debug 那一支的调试旋钮。
                .then(Commands.literal("help").executes(context -> help(context.getSource())))
                // 上帝那一支（god / sculpt / settle / order / disaster）不加 requires：
                // 非房主必须先解析得到命令，进 executor 才被挡成「只有房主能动这个世界」。
                .then(Commands.literal("god")
                        .then(Commands.literal("on").executes(context -> god(context.getSource(), true)))
                        .then(Commands.literal("off").executes(context -> god(context.getSource(), false))))
                .then(gated("info").executes(context -> info(context.getSource())))
                // ---- 时间控制：速度档 0/1/2/4/8 + 按天/年跳跃 ----
                .then(gated("speed")
                        .then(Commands.literal("0").executes(context -> simSpeed(context.getSource(), 0)))
                        .then(Commands.literal("1").executes(context -> simSpeed(context.getSource(), 1)))
                        .then(Commands.literal("2").executes(context -> simSpeed(context.getSource(), 2)))
                        .then(Commands.literal("4").executes(context -> simSpeed(context.getSource(), 4)))
                        .then(Commands.literal("8").executes(context -> simSpeed(context.getSource(), 8))))
                .then(gated("time")
                        .then(Commands.literal("jump")
                                .then(Commands.argument("duration", StringArgumentType.word())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                                List.of("1d", "7d", "30d", "1y", "10y"), builder))
                                        .executes(context -> timeJump(context.getSource(),
                                                StringArgumentType.getString(context, "duration"))))))
                // ---- 模拟核心（M2）：全在服务端跑，聊天栏回一行结论 ----
                .then(gated("sim")
                        .then(Commands.literal("info").executes(context -> simInfo(context.getSource())))
                        .then(Commands.literal("tick")
                                .then(Commands.argument("days", IntegerArgumentType.integer(1, SIM_TICK_MAX))
                                        .executes(context -> simTick(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "days")))))
                        .then(Commands.literal("city")
                                .then(Commands.literal("list").executes(context -> simCityList(context.getSource())))
                                .then(cityFoundNode()))
                        .then(Commands.literal("residents")
                                .executes(context -> simResidents(context.getSource(), -1))
                                .then(Commands.argument("cityId", IntegerArgumentType.integer(1))
                                        .executes(context -> simResidents(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "cityId")))))
                        // ---- 野兽层（ADR 0024）：读数 + 调试用的 spawn / kill / raid ----
                        .then(Commands.literal("creatures")
                                .executes(context -> simCreatures(context.getSource()))
                                .then(Commands.literal("spawn")
                                        .then(Commands.argument("species", StringArgumentType.word())
                                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                                        CreatureSpecies.ALL.stream().map(CreatureSpecies::key).toList(), builder))
                                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 256))
                                                        .executes(context -> simCreaturesSpawn(context.getSource(),
                                                                StringArgumentType.getString(context, "species"),
                                                                IntegerArgumentType.getInteger(context, "count"),
                                                                null, null))
                                                        .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                                        .executes(context -> simCreaturesSpawn(
                                                                                context.getSource(),
                                                                                StringArgumentType.getString(context, "species"),
                                                                                IntegerArgumentType.getInteger(context, "count"),
                                                                                DoubleArgumentType.getDouble(context, "x"),
                                                                                DoubleArgumentType.getDouble(context, "z"))))))))
                                .then(Commands.literal("kill")
                                        .then(Commands.argument("id", IntegerArgumentType.integer(1))
                                                .executes(context -> simCreaturesKill(context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "id")))))
                                .then(Commands.literal("raid")
                                        .then(Commands.argument("cityId", IntegerArgumentType.integer(1))
                                                .executes(context -> simCreaturesRaid(context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "cityId"))))))
                        .then(Commands.literal("attack")
                                .then(Commands.argument("from", IntegerArgumentType.integer(1))
                                        .then(Commands.argument("to", IntegerArgumentType.integer(1))
                                                .executes(context -> simAttack(context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "from"),
                                                        IntegerArgumentType.getInteger(context, "to"))))))
                        // Item 220 取证：把一批 AI 王国直接拉进某个王国的盟友表。
                        // 为什么需要它：正常的结盟信要「答复方是该政体自己的执行者」，
                        // AI 王国没有玩家，控制台又没有玩家身份 ⇒ 云端造不出「一个国有 ≥6 个盟友」的牌，
                        // 名牌的「+N」就永远验不到（Item 224 的机制缺口）。这一条只走
                        // DemostrationSim.setStance(ALLIANCE)，就是既有外交最终写的那一个状态，
                        // 不改任何外交规则，也不进正常玩家路径（只有 god/op 的 gated 节点能用）。
                        .then(Commands.literal("ally")
                                .then(Commands.argument("polityId", IntegerArgumentType.integer(1))
                                        .then(Commands.argument("allyIds",
                                                        com.mojang.brigadier.arguments.StringArgumentType
                                                                .greedyString())
                                                .executes(context -> simAlly(context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "polityId"),
                                                        com.mojang.brigadier.arguments.StringArgumentType
                                                                .getString(context, "allyIds"))))))
                        .then(Commands.literal("march")
                                .executes(context -> simMarch(context.getSource(), -1))
                                .then(Commands.argument("blocksPerDay",
                                                IntegerArgumentType.integer(SimRules.MARCH_SPEED_MIN,
                                                        SimRules.MARCH_SPEED_MAX))
                                        .executes(context -> simMarch(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "blocksPerDay")))))
// ---- 造局口子（Item 218）：直接摆关系与新建王国 ----
                        // 外交正路是「发信 → 对方答复」，云端场景脚本没法分饰两角；
                        // 这两条就是 setStance / foundPolity 的薄包装（本来就写着「调试指令」用途），
                        // 门槛跟 sim 其余节点一样是 op/god。
                        .then(Commands.literal("stance")
                                .then(Commands.argument("polityA", IntegerArgumentType.integer(1))
                                        .then(Commands.argument("polityB", IntegerArgumentType.integer(1))
                                                .then(Commands.argument("stance", StringArgumentType.word())
                                                        .suggests((context, builder) -> {
                                                            for (com.yumo233.worldbox.sim.Stance stance
                                                                    : com.yumo233.worldbox.sim.Stance.values()) {
                                                                builder.suggest(stance.name().toLowerCase(Locale.ROOT));
                                                            }
                                                            return builder.buildFuture();
                                                        })
                                                        .executes(context -> simStance(context.getSource(),
                                                                IntegerArgumentType.getInteger(context, "polityA"),
                                                                IntegerArgumentType.getInteger(context, "polityB"),
                                                                StringArgumentType.getString(context, "stance")))))))
                        .then(Commands.literal("polity")
                                .then(Commands.literal("new")
                                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                                .executes(context -> simPolityNew(context.getSource(),
                                                        StringArgumentType.getString(context, "name"))))))
                        .then(Commands.literal("colony")
                                .executes(context -> simColony(context.getSource()))
                                .then(Commands.literal("set")
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes(context -> simColonySet(context.getSource(),
                                                                IntegerArgumentType.getInteger(context, "x"),
                                                                IntegerArgumentType.getInteger(context, "z"),
                                                                -1))
                                                        .then(Commands.argument("polity",
                                                                        IntegerArgumentType.integer(1))
                                                                .executes(context -> simColonySet(context.getSource(),
                                                                        IntegerArgumentType.getInteger(context, "x"),
                                                                        IntegerArgumentType.getInteger(context, "z"),
                                                                        IntegerArgumentType.getInteger(context,
                                                                                "polity")))))))
                                .then(Commands.literal("clear")
                                        .executes(context -> simColonyClear(context.getSource()))))
                        .then(Commands.literal("speed")
                                .then(Commands.literal("0").executes(context -> simSpeed(context.getSource(), 0)))
                                .then(Commands.literal("1").executes(context -> simSpeed(context.getSource(), 1)))
                                .then(Commands.literal("2").executes(context -> simSpeed(context.getSource(), 2)))
                                .then(Commands.literal("4").executes(context -> simSpeed(context.getSource(), 4)))
                                .then(Commands.literal("8").executes(context -> simSpeed(context.getSource(), 8)))))
                // ---- 实体居民（Item 110 B1 / B4）：真实体名单、诊断、刷人。
                // 跟 sim residents（模拟名册）分开：这里报的是世界里真存在、带 residentId 的实体，
                // info 查不到真身时再翻死亡账本（B3），所以「死掉的人」也查得到死因。 ----
                .then(gated("residents")
                        .then(Commands.literal("list").executes(context -> residentsList(context.getSource())))
                        .then(Commands.literal("count").executes(context -> residentsCount(context.getSource())))
                        .then(Commands.literal("info")
                                .then(Commands.argument("residentId", IntegerArgumentType.integer(0))
                                        .executes(context -> residentsInfo(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "residentId")))))
                        .then(Commands.literal("spawn")
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 512))
                                        .executes(context -> residentsSpawn(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "count"))))))
                // ---- 画面调试开关（Item 324）：/worldbox debug pixel|sprite ----
                // 这些旋钮原先平级挂在根下（pixel / sprite），玩家敲 /worldbox 让 Brigadier 补全时
                // 第一屏候选里混着调试项，跟玩法命令分不清；现在统一收进 debug 前缀，根下只剩玩法命令。
                // 树是纯 Brigadier 建的（DebugCommands 不碰 MC 类型，单测能直接解析），执行器在这里按叶子分发。
                // 门槛沉到 debug 的 pixel / sprite 两个子树上，debug 这一层不挂 requires：
                // 客户端 ViewCommands 要往这个节点里补挂 debug skin（G211-7 读数），挂了就把 skin 一起门控掉。
                .then(DebugCommands.<CommandSourceStack>build(WorldBoxCommands::debugAction,
                        WorldBoxCommands::opOrGod))
                // ---- 体素远景（M4）：LOD 与资源报告 ----
                .then(gated("far")
                        .then(Commands.literal("lod").executes(context -> farLod(context.getSource())))
                        .then(Commands.literal("info").executes(context -> farInfo(context.getSource())))
                        .then(Commands.literal("status").executes(context -> farStatus(context.getSource()))))
                // ---- 疆域高度口径（Item 166 第 7 条）：A/B 用，只改渲染读取的高度源 ----
                .then(gated("territory")
                        .then(Commands.literal("height")
                                .then(Commands.literal("info")
                                        .executes(context -> territoryHeight(context.getSource(), null)))
                                .then(Commands.argument("mode", StringArgumentType.word())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                                List.of("raw", "rendered"), builder))
                                        .executes(context -> territoryHeight(context.getSource(),
                                                StringArgumentType.getString(context, "mode"))))))
                // ---- 城市建造器（M3）：把模拟数字变成方块 ----
                .then(gated("build")
                        .then(Commands.literal("status").executes(context -> buildStatus(context.getSource())))
                        .then(Commands.literal("flush")
                                .executes(context -> buildFlush(context.getSource(), 8))
                                .then(Commands.argument("rounds", IntegerArgumentType.integer(1, 4096))
                                        .executes(context -> buildFlush(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "rounds")))))
                        .then(Commands.literal("info")
                                .then(Commands.argument("cityId", IntegerArgumentType.integer(1))
                                        .executes(context -> buildInfo(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "cityId")))))
                        .then(Commands.literal("on").executes(context -> buildForce(context.getSource(), true)))
                        .then(Commands.literal("off").executes(context -> buildForce(context.getSource(), false)))
                        .then(Commands.literal("clear").executes(context -> buildClear(context.getSource()))))
                .then(SandboxGodCommands.node())
                .then(SandboxGodCommands.settleNode())
                .then(SandboxGodCommands.orderNode())
                .then(SandboxGodCommands.statusNode())
                // ---- 三灾（工单 B）：/worldbox disaster fire|plague|quake [半径] [强度]、at <x> <z>、status ----
                // 判定在 DisasterService 里过 GodPermissions（= GodAccess 那一条口径），
                // 权限全在 DisasterService 里判（GodPermissions = GodAccess 那条口径），解析层不挡，非房主照单回「只有房主能动这个世界」。
                .then(DisasterCommands.node())
                // ---- 城策（G140 批）：/worldbox city policy <城号> <城策> ----
                // 三选一：muster / expand / defend。挂在根链上的一行，过 opOrGod 门槛（跟 far / build 那几支一样）。
                .then(gated(CityPolicyCommands.node()))
                // ---- 开局与存档（M6）：setup start|three|go|reset|status、save info|now ----
                // setup 与 save 在 /worldbox 下是平级的两条（工单 §三 的指令表就是这么写的），
                // 所以这里一口气挂两个兄弟节点，仍然只是根链上的一行。
                .then(gated(SandboxSetupCommands.node())).then(gated(SandboxSetupCommands.saveNode()))
                // ---- 对局框架（第一批）：game start|end|next|status|rules|rule ----
                // start/end/next/rule 在 executor 里判「房主或上帝」；status/rules 人人可看。
                .then(GameCommands.node())
                // ---- 外交（第一批）：diplo inbox|send|respond|alliance|vassal ----
                // 权限在 executor 里判：任何玩家能看自己的，op/god 能看全部（工单 §1.6）。
                .then(DiplomacyCommands.node())
                // ---- 界面（M4）：hud / labels / territory / armies 开关、select、status ----
                .then(gated(SandboxUiCommands.node()))
                // ---- 事件日志（item 97）：log on|off、log latest [n]、log clear ----
                .then(gated(EventLogCommands.node()))
                // ---- 真实树表（Item 332）：取样区 / 服务端真实树读数 ----
                .then(gated(TreeCommands.node()))
                // ---- 远景群系染色取证（Item 372）：far-tint reload | probe x z r label ----
                .then(gated(FarTintCommands.node()))
                .then(gated(SandboxTravelCommands.node())));
    }

    /** 既有节点保留原来的「op 才能用」门槛，另加带 god 标签的玩家。 */
    private static boolean opOrGod(CommandSourceStack source) {
        return source.hasPermission(2) || GodPermissions.isGod(source);
    }

    private static boolean canLeave(CommandSourceStack source) {
        return opOrGod(source) || (GameService.isCompetitiveRound(source.getServer())
                && GameService.phase(source.getServer()) == GamePhase.ENDED);
    }

    /** 旧调试命令在多人局里修改棋盘时，也走对局阶段和上帝权限。 */
    private static boolean requireRoundMutation(CommandSourceStack source) {
        if (!GameService.isCompetitiveRound(source.getServer())) {
            return true;
        }
        if (!GodPermissions.allowed(source)) {
            source.sendFailure(Component.literal(GodPermissions.denyMessage(source)));
            return false;
        }
        if (GameService.phase(source.getServer()) != GamePhase.RUNNING) {
            source.sendFailure(Component.literal("多人局开跑后才能使用这条调试指令"));
            return false;
        }
        return true;
    }

    /** 瞬间造城和任意改开拓目标仅供管理员在自由沙盘或单人场景取证。 */
    private static boolean requireCreationDebug(CommandSourceStack source) {
        if (!source.hasPermission(2)) {
            source.sendFailure(Component.literal("这条调试指令需要管理员权限"));
            return false;
        }
        if (GameService.isCompetitiveRound(source.getServer())) {
            source.sendFailure(Component.literal("多人对局请通过自己的王国下令开拓"));
            return false;
        }
        return true;
    }

    /** 生成一个带 {@link #opOrGod} 门槛的字面量节点。 */
    private static LiteralArgumentBuilder<CommandSourceStack> gated(String name) {
        return Commands.literal(name).requires(WorldBoxCommands::opOrGod);
    }

    /** 给别的类返回的节点补上 {@link #opOrGod} 门槛。 */
    private static LiteralArgumentBuilder<CommandSourceStack> gated(LiteralArgumentBuilder<CommandSourceStack> node) {
        return node.requires(WorldBoxCommands::opOrGod);
    }

    // -------------------------------------------------------- 调试开关（debug 下的实现）

    private static final String PROP_OFF = "worldbox.sandboxPixelLook.off";
    private static final String PROP_DEBUG = "worldbox.sandboxPixelLook.debug";

    /**
     * 远景层像素风的运行期开关（只影响渲染，不动任何几何/数据）。
     *
     * <p>为什么用系统属性：{@code SandboxPixelRenderer} 只活在客户端，而这条指令跑在（单机里同一个 JVM 的）
     * 服务端线程上；走系统属性就不用在公共代码里引用 {@code @OnlyIn(CLIENT)} 的类，专职服务器也不会出事。</p>
     */
    private static int pixel(CommandSourceStack source, Boolean off, Integer debug) {
        if (off != null) {
            System.setProperty(PROP_OFF, Boolean.toString(off));
        }
        if (debug != null) {
            System.setProperty(PROP_DEBUG, Integer.toString(debug));
        }
        String text = String.format(Locale.ROOT, "远景像素风：%s，调试输出 %d（0 正常 / 1 原色 / 2 分类 / 3 bayer / 4 ArtSize）",
                Boolean.getBoolean(PROP_OFF) ? "关（改动前直画）" : "开", Integer.getInteger(PROP_DEBUG, 0));
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static final String PROP_SHADE_MIN = "worldbox.sandboxPixelLook.shadeMin";
    private static final String PROP_SHADE_MAX = "worldbox.sandboxPixelLook.shadeMax";

    /** 标定受光系数的映射窗口（调试用，不进最终玩法路径）。 */
    private static int shade(CommandSourceStack source, float min, float max) {
        if (min <= max) {
            System.setProperty(PROP_SHADE_MIN, Float.toString(min));
            System.setProperty(PROP_SHADE_MAX, Float.toString(max));
        }
        String text = String.format(Locale.ROOT, "受光窗口：%.3f ~ %.3f",
                Float.parseFloat(System.getProperty(PROP_SHADE_MIN, "0.62")),
                Float.parseFloat(System.getProperty(PROP_SHADE_MAX, "1.61")));
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    // ---------------------------------------------------------------- territory

    /**
     * 疆域高度口径（Item 166 第 7 条的 A/B 开关）。
     *
     * <p>同上：客户端读高度源的是 {@code TerritoryGround}（{@code @OnlyIn(CLIENT)}），
     * 这里只改系统属性，公共代码不引用客户端类。属性名与 {@code TerritoryGround.PROPERTY} 必须一致。</p>
     */
    private static final String PROP_TERRITORY_HEIGHT = "worldbox.territory.height";

    private static int territoryHeight(CommandSourceStack source, String mode) {
        if (mode == null) {
            String current = System.getProperty(PROP_TERRITORY_HEIGHT);
            String text = "疆域高度口径：" + (current == null ? "renderedTopYAt（默认）" : current)
                    + "（可取 raw / rendered，属性 " + PROP_TERRITORY_HEIGHT + "）";
            source.sendSuccess(() -> Component.literal(text), false);
            return 1;
        }
        String normalized = mode.trim().toLowerCase(Locale.ROOT);
        String value;
        if (normalized.equals("raw") || normalized.equals("surface")) {
            value = "raw";
        } else if (normalized.equals("rendered") || normalized.equals("top")) {
            value = "rendered";
        } else {
            source.sendFailure(Component.literal("不认识的取值：" + mode + "（可用 raw / rendered）"));
            return 0;
        }
        System.setProperty(PROP_TERRITORY_HEIGHT, value);
        String shown = value.equals("raw") ? "surfaceYAt（原始高度图，旧口径）" : "renderedTopYAt（渲染顶面，默认）";
        source.sendSuccess(() -> Component.literal("疆域高度口径已切到：" + shown), false);
        return 1;
    }

    // ---------------------------------------------------------------- far

    /**
     * 打印远景当前的体素格宽与 bpp（G29）。
     *
     * <p>数据来自 {@link FarDebugStats}：客户端每帧刷新一次静态字段，这里直接读，
     * 不用在公共代码里引用 {@code @OnlyIn(CLIENT)} 的渲染类。专职服务器上会打印「还没有网格」。</p>
     */
    private static int farLod(CommandSourceStack source) {
        String text = FarDebugStats.lodReport();
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** 打印远景资源的实测数字：远裁剪面、面数、建网格/每帧耗时、占用（G31/G34）。 */
    private static int farInfo(CommandSourceStack source) {
        String text = FarDebugStats.infoReport();
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /**
     * 远景装饰层的静止状态，一行严格 JSON：
     * {@code {"pending":0,"busy":false,"refreshes":12,"maxStepMillis":7,"lastStepMillis":2}}。
     *
     * <p>画面侧的场景脚本直接读它判「都 false 了才截图」，免得拍到半成品判假红；所以必须从指令
     * 通道回话，不能只在进程内可见。五个字段全对应 {@link OverlayRefreshQueue} 现成的只读访问器，
     * 抄一遍就返回，不碰世界、不干重活。</p>
     */
    private static int farStatus(CommandSourceStack source) {
        // 严格一行 JSON（画面侧场景脚本直接解析）：五个字段全部对应 OverlayRefreshQueue 现成的只读访问器。
        String json = String.format(Locale.ROOT,
                "{\"pending\":%d,\"busy\":%b,\"refreshes\":%d,\"maxStepMillis\":%d,\"lastStepMillis\":%d}",
                OverlayRefreshQueue.pending() ? 1 : 0, OverlayRefreshQueue.busy(),
                OverlayRefreshQueue.refreshes(), OverlayRefreshQueue.maxStepMillis(),
                OverlayRefreshQueue.lastStepMillis());
        source.sendSuccess(() -> Component.literal(json), false);
        WorldBoxMod.LOGGER.info("[worldbox] far status: {}", json);
        return 1;
    }

    // ---------------------------------------------------------------- sprite

    private static final String PROP_SPRITES_OFF = "worldbox.sprites.off";
    /** 渲染探针：0 正常 / 1 不剔除 + 洋红 / 2 不剔除但走贴图 / 3 无视顶点铺半屏洋红（排查用）。 */
    private static final String PROP_SPRITE_DEBUG = "worldbox.sprites.debug";
    /** 精灵抬升（格）：改完下一帧会自动重建网格。 */
    private static final String PROP_SPRITE_LIFT = "worldbox.sprites.lift";
    /** 精灵最小屏幕像素。 */
    private static final String PROP_SPRITE_MIN_PX = "worldbox.sprites.minpx";
    /** 关掉精灵层深度测试。 */
    private static final String PROP_SPRITE_NO_DEPTH = "worldbox.sprites.nodepth";

    /**
     * 像素精灵层的运行期开关（只影响渲染，不动任何几何/数据）。
     *
     * <p>跟 {@code /worldbox debug pixel} 一个理由：渲染器只活在客户端，这些指令跑在（单机里同一个 JVM 的）
     * 服务端线程上，走系统属性就不用让公共代码去引用 {@code @OnlyIn(CLIENT)} 的类，专职服务器也不会出事。
     * 拍 {@code sprites-compare-1.png} 那张对照图就是把它关掉。</p>
     *
     * <p>注意这不写配置文件：真关掉（跨重启）要改 {@code run/config/worldbox-client.toml} 的
     * {@code client.farSprites}。</p>
     */
    private static int sprite(CommandSourceStack source, boolean off) {
        System.setProperty(PROP_SPRITES_OFF, Boolean.toString(off));
        String text = String.format(Locale.ROOT,
                "像素精灵：%s（运行期开关，重启失效；要长期关掉改 worldbox-client.toml 的 client.farSprites）",
                off ? "关" : "开");
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /**
     * 精灵层的排查旋钮：清空时打印当前值，带值时改一个系统属性。
     *
     * <p>跟 {@link #sprite} 一个路子（只写系统属性、不碰客户端类）：渲染器每帧自己读，
     * 抬升一变就自动重建网格，所以这些旋钮不用重启客户端。</p>
     */
    private static int spriteKnob(CommandSourceStack source, String property, String value) {
        if (value != null) {
            System.setProperty(property, value);
        }
        String text = String.format(Locale.ROOT,
                "精灵旋钮 %s = %s（探针 0 正常 / 1 不剔剔除+洋红 / 2 不剔但走贴图 / 3 无视顶点铺半屏洋红）",
                property, System.getProperty(property, "默认"));
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** 打印精灵层这一帧的实测耗时与面数（G58）。 */
    private static int spriteInfo(CommandSourceStack source) {
        String text = FarDebugStats.spriteReport();
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    // ---------------------------------------------------------------- enter

    private static int enter(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("这条指令要玩家来执行"));
            return 0;
        }
        if (SandboxDimension.isSandbox(player.level())) {
            // 已经在沙盘里也别急着走：客户端可能是刚重启的新进程，手上没有远景网格，
            // 而这条指令是玩家唯一能主动要高度图的入口（重进存档时玩家本来就站在沙盘里）。
            SandboxHeightmapSender.SendReport again = SandboxHeightmapSender.send((ServerLevel) player.level(), player);
            if (again != null) {
                source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                        "远景网格高度图：%d×%d，原始 %d 字节 → 压缩 %d 字节（%d 片）",
                        again.size(), again.size(), again.rawBytes(), again.compressedBytes(), again.partCount())), false);
            }
            appendEnterSpeed(source, "你已经在沙盘里了，回原来世界用 /worldbox leave");
            return 1;
        }

        ServerLevel sandbox = source.getServer().getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            source.sendFailure(Component.literal("沙盘维度 worldbox:sandbox 没加载出来，服务端还没准备好，稍后重试"));
            return 0;
        }

        SandboxParams params = SandboxParams.get();
        saveReturnPoint(player);

        double targetY = params.overviewY(sandbox.getMaxBuildHeight());

        // 进沙盘用开局页选的默认游戏模式（item 364：旁观者/创造，缺省旁观者），不再写死旁观者；
        // 两种模式都不受摔伤，所以先切模式再传送仍然安全。游玩中玩家自己切模式不在这里管。
        String defaultMode = GameService.state(source.getServer()).rules().defaultGameMode();
        player.setGameMode("creative".equals(defaultMode) ? GameType.CREATIVE : GameType.SPECTATOR);
        player.teleportTo(sandbox, params.centerX(), targetY, params.centerZ(), player.getYRot(), player.getXRot());
        // 进出沙盘后第一份快照必须重发（Item 432）：别让上一轮记下的签名把首包跳掉。
        SimSyncService.forgetSentSignature(player);

        // 整块棋盘的地形高度图（zlib 压一次）发给这个玩家，客户端拿它建远景网格。
        //
        // 走不读世界的那条口径（覆盖色只抄缓存）：装饰层要逐列真读地表方块，首次进入沙盘时
        // 那些区块还没生成，等于在主线程上当场生成整块棋盘的区块 —— 1024 的棋盘会超看门狗
        // 60 秒被判 crash（Item 252）。地形高度与色号照旧算全，只有焦黑 / 病斑退让：
        // 它们由灾害发生时的 markRect / markColumns 增量补，重启前已烧过的痕迹会暂时看不到。
        SandboxHeightmap terrain = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
        SandboxHeightmapSender.SendReport report = SandboxHeightmapSender.send(sandbox, terrain, player);
        if (report != null) {
            source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                    "远景网格高度图：%d×%d，原始 %d 字节 → 压缩 %d 字节（%d 片）",
                    report.size(), report.size(), report.rawBytes(), report.compressedBytes(), report.partCount())), false);
        }

        appendEnterSpeed(source, "已进入世界盒子沙盘 " + params.size() + "×" + params.size() + "（上帝视角）");
        source.sendSuccess(() -> Component.literal(SandboxHints.GOD_KEYBINDINGS), false);
        source.sendSuccess(() -> Component.literal(SandboxHints.GOD_SPEED_HINT), false);
        return 1;
    }

    /**
     * 进沙盘时把模拟核心的速度定下来（Item 323），并把当前速度追加到回执上。
     *
     * <p>进沙盘这步本来不碰速度：模拟核心默认从暂停起步，进来就是张不动的地图。这里按
     * {@link EnterSpeedPolicy} 只给空闲沙盘补默认速度，正式局沿用当前速度，包括手动暂停。</p>
     *
     * <p>只改速度，不动取图口径（不碰 Item 252/339 那条「主线程不读世界高度图」的链路）。</p>
     */
    public static void appendEnterSpeed(CommandSourceStack source, String base) {
        MinecraftServer server = source.getServer();
        // peek 而不是 get：这里在主线程跑指令，不顺手把模拟核心建出来（建核要读地形）。
        // 服务端每个 tick 都会调 SimHost.get，所以真进得去沙盘时核一般已经在。
        SimControl sim = SimHost.peek(server);
        if (sim == null) {
            source.sendSuccess(() -> Component.literal(base), false);
            return;
        }
        int speed = EnterSpeedPolicy.resolveSpeed(sim.speed(), GameService.state(server).phase(), GameRules.GLOBAL_SPEED_DEFAULT);
        if (sim.speed() != speed) {
            sim.setSpeed(speed);
        }
        source.sendSuccess(() -> Component.literal(base + " · " + EnterSpeedPolicy.describe(speed)), false);
    }

    private static void saveReturnPoint(ServerPlayer player) {
        CompoundTag data = player.getPersistentData();
        CompoundTag tag = new CompoundTag();
        tag.putDouble("x", player.getX());
        tag.putDouble("y", player.getY());
        tag.putDouble("z", player.getZ());
        tag.putString("dim", player.level().dimension().location().toString());
        tag.putString("game_type", player.gameMode.getGameModeForPlayer().getName());
        data.put(TAG_RETURN, tag);
    }

    // ---------------------------------------------------------------- leave

    private static int leave(CommandSourceStack source) {
        if (!canLeave(source)) {
            source.sendFailure(Component.literal("普通玩家可在多人对局结算后退出沙盘"));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("这条指令要玩家来执行"));
            return 0;
        }
        if (!SandboxDimension.isSandbox(player.level())) {
            source.sendFailure(Component.literal("你现在不在沙盘里，/worldbox leave 只在沙盘里好使"));
            return 0;
        }

        MinecraftServer server = source.getServer();
        CompoundTag tag = player.getPersistentData().contains(TAG_RETURN, Tag.TAG_COMPOUND)
                ? player.getPersistentData().getCompound(TAG_RETURN)
                : null;

        ServerLevel target = null;
        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        GameType gameType = GameType.SURVIVAL;

        if (tag != null) {
            ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(tag.getString("dim")));
            target = server.getLevel(key);
            if (target != null) {
                x = tag.getDouble("x");
                y = tag.getDouble("y");
                z = tag.getDouble("z");
                gameType = GameType.byName(tag.getString("game_type"), GameType.SURVIVAL);
            }
        }

        if (target == null) {
            // 没有记录（或者那个维度没了）就回主世界出生点。
            target = server.overworld();
            BlockPos spawn = target.getSharedSpawnPos();
            x = spawn.getX() + 0.5;
            y = spawn.getY();
            z = spawn.getZ() + 0.5;
            gameType = opOrGod(source) ? GameType.SURVIVAL : player.gameMode.getGameModeForPlayer();
        }

        player.setGameMode(gameType);
        final ServerLevel targetLevel = target;
        final double targetX = x;
        final double targetY = y;
        final double targetZ = z;
        player.teleportTo(targetLevel, targetX, targetY, targetZ, player.getYRot(), player.getXRot());
        SimSyncService.forgetSentSignature(player);
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0.0F;

        String where = targetLevel.dimension().location().toString();
        source.sendSuccess(() -> Component.literal("已离开沙盘，回到 " + where + "（对局还在后台跑，/worldbox enter 可以回去）"), false);
        return 1;
    }

    // ---------------------------------------------------------------- god

    /**
     * {@code /worldbox god on|off}：上帝视角 = 旁观者模式 / 创造模式。
     *
     * <p>提成 {@code public} 只为一件事：上帝面板的「旁观」按钮走<b>同一段</b>游戏模式切换。
     * 那段业务现在在 {@code god.GodModeService#toggle}：命令层只解析 on/off、把回执和按键提示
     * 打给来源，面板直接调同一个服务（Item 235 之后 {@code god} 不再 import 命令包）。</p>
     */
    public static int god(CommandSourceStack source, boolean on) {
        // 业务在 GodModeService（面板那颗按钮调的是同一个方法），命令层只负责把回执打给来源。
        GodModeService.Result result = GodModeService.toggle(source, on);
        if (!result.ok()) {
            source.sendFailure(Component.literal(result.message()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(result.message()), false);
        if (on) {
            source.sendSuccess(() -> Component.literal(SandboxHints.GOD_KEYBINDINGS), false);
            source.sendSuccess(() -> Component.literal(SandboxHints.GOD_SPEED_HINT), false);
        }
        return 1;
    }

    // ---------------------------------------------------------------- help

    /**
     * {@code /worldbox help}：把 {@link CommandHelp#LINES} 一行一条打给敲命令的人。
     *
     * <p>为什么加这条（Item 324）：以前没有 help，Brigadier 补全里混着 pixel/sprite/shade
     * 这类画法旋钮，玩家第一屏看到的候选分不清哪些是玩法命令、哪些是排查用的。
     * 现在帮助只列玩法命令，调试旋钮统一收在 {@code /worldbox debug} 前缀下
     * （{@link DebugCommands}），帮助正文里不出现它们。</p>
     */
    private static int help(CommandSourceStack source) {
        for (String line : CommandHelp.LINES) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return CommandHelp.LINES.size();
    }

    // ---------------------------------------------------------------- debug

    /**
     * {@code /worldbox debug ...} 那一支的执行器：按 {@link DebugCommands.Leaf} 分发到原来的方法。
     *
     * <p>分发本身是个 switch（不是每个叶子再写一个 lambda），是为了让「新加一个调试旋钮」
     * 只改两处（DebugCommands 的树 + 这个 switch），不容易漏。</p>
     */
    private static int debugAction(CommandSourceStack source, DebugCommands.Leaf leaf, CommandContext<CommandSourceStack> context) {
        return switch (leaf) {
            case PIXEL_ON -> pixel(source, false, null);
            case PIXEL_OFF -> pixel(source, true, null);
            case PIXEL_DEBUG -> pixel(source, null, IntegerArgumentType.getInteger(context, "mode"));
            case PIXEL_SHADE -> shade(source, FloatArgumentType.getFloat(context, "min"),
                    FloatArgumentType.getFloat(context, "max"));
            case SPRITE_ON -> sprite(source, false);
            case SPRITE_OFF -> sprite(source, true);
            case SPRITE_INFO -> spriteInfo(source);
            case SPRITE_DEBUG -> spriteKnob(source, PROP_SPRITE_DEBUG,
                    Integer.toString(IntegerArgumentType.getInteger(context, "mode")));
            case SPRITE_LIFT -> spriteKnob(source, PROP_SPRITE_LIFT,
                    Float.toString(FloatArgumentType.getFloat(context, "blocks")));
            case SPRITE_MINPX -> spriteKnob(source, PROP_SPRITE_MIN_PX,
                    Float.toString(FloatArgumentType.getFloat(context, "pixels")));
            // nodepth 没参数，开关值直接由「敲的是 on 还是 off」定，不从 context 里取。
            case SPRITE_NODEPTH_ON -> spriteKnob(source, PROP_SPRITE_NO_DEPTH, "true");
            case SPRITE_NODEPTH_OFF -> spriteKnob(source, PROP_SPRITE_NO_DEPTH, "false");
        };
    }

    // ---------------------------------------------------------------- info

    private static int info(CommandSourceStack source) {
        SandboxParams params = SandboxParams.get();
        Vec3 position = source.getPosition();
        // 沙盘是按需加载的（不整块强制加载），所以这里没有「已加载 n/total 区块」可报。
        // peek 不触发初始化：单纯看一眼进度，不该顺手把模拟核心拉起来。
        SimView sim = SimHost.peek(source.getServer());
        String time = sim == null
                ? " · 速度 —（沙盘还没开局）"
                : String.format(Locale.ROOT, " · 第%d天 · 速度%d", sim.day(), sim.speed());
        String text = String.format(Locale.ROOT, "沙盘 %d×%d · 位置 %.1f %.1f %.1f%s",
                params.size(), params.size(),
                position.x, position.y, position.z, time);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    // ---------------------------------------------------------------- sim（M2 模拟核心）

    /** {@code /worldbox sim tick} 一次最多推多少天。 */
    private static final int SIM_TICK_MAX = 1000;

    private static SimControl sim(CommandSourceStack source) {
        SimControl sim = SimHost.get(source.getServer());
        if (sim == null) {
            source.sendFailure(Component.literal("沙盘维度没加载，模拟核心起不来（服务端还没准备好，稍后重试）"));
        }
        return sim;
    }

    /** {@code /worldbox sim info}：day / speed / 城数 / 军队数。 */
    private static int simInfo(CommandSourceStack source) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        String text = String.format(Locale.ROOT, "模拟 第%d天 · 速度%d · 城%d座 · 军%d支 · 国%d个 · 间距%d格 · 行军%d格/天",
                sim.day(), sim.speed(), sim.cities().size(), sim.armies().size(),
                sim.polities().size(), sim.settleMinDistance(), sim.marchSpeed());
        WorldBoxMod.LOGGER.info("[worldbox] sim info: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** {@code /worldbox sim tick <n>}：立刻推进 n 天，暂停状态也能推。 */
    private static int simTick(CommandSourceStack source, int days) {
        if (!requireRoundMutation(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        if (days < 1 || days > SIM_TICK_MAX) {
            source.sendFailure(Component.literal("一次最多推 " + SIM_TICK_MAX + " 天，收到 " + days));
            return 0;
        }
        long before = System.nanoTime();
        SimHost.advance(source.getServer(), days);
        long millis = (System.nanoTime() - before) / 1_000_000L;
        String text = String.format(Locale.ROOT, "推进 %d 天 → 第%d天（城%d座，军%d支，耗时 %d ms）",
                days, sim.day(), sim.cities().size(), sim.armies().size(), millis);
        WorldBoxMod.LOGGER.info("[worldbox] sim tick: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** {@code /worldbox sim city list}：所有城一行一座，同时抄一份进服务端日志。 */
    private static int simCityList(CommandSourceStack source) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        if (sim.cities().isEmpty()) {
            source.sendSuccess(() -> Component.literal("第" + sim.day() + "天：还没有城"), false);
            return 1;
        }
        WorldBoxMod.LOGGER.info("[worldbox] sim city list · 第{}天 · 共{}座", sim.day(), sim.cities().size());
        for (City city : sim.cities()) {
            String line = city.describe();
            WorldBoxMod.LOGGER.info("[worldbox] sim city: {}", line);
        }
        source.sendSuccess(() -> Component.literal("第" + sim.day() + "天 · 共" + sim.cities().size() + "座城"), false);
        for (City city : sim.cities()) {
            String line = city.describe();
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    /**
     * {@code /worldbox sim residents}：全局名册读数（总人数 / 城数 / 平均每城 / 最大编号）。
     * 带 {@code cityId} 时打该城人口和前 10 个居民。
     */
    private static int simResidents(CommandSourceStack source, int cityId) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        if (cityId <= 0) {
            int total = sim.residentCount();
            int cityCount = sim.cities().size();
            String average = cityCount == 0
                    ? "0"
                    : String.format(Locale.ROOT, "%.1f", (double) total / cityCount);
            String text = String.format(Locale.ROOT,
                    "第%d天 · 居民%d人 · 城%d座 · 平均每城%s人 · 最大编号#%d",
                    sim.day(), total, cityCount, average, sim.maxResidentId());
            WorldBoxMod.LOGGER.info("[worldbox] sim residents: {}", text);
            source.sendSuccess(() -> Component.literal(text), false);
            return 1;
        }
        City city = sim.city(cityId);
        if (city == null) {
            source.sendSuccess(() -> Component.literal(
                    "没有城 #" + cityId + "，用 /worldbox sim city list 看现有城"), false);
            return 1;
        }
        List<Resident> roster = sim.residentsOf(cityId);
        String head = String.format(Locale.ROOT, "城#%d %s · 人口%d · 居民%d人",
                city.id, city.name, city.population, roster.size());        WorldBoxMod.LOGGER.info("[worldbox] sim residents {}: {}", cityId, head);
        source.sendSuccess(() -> Component.literal(head), false);
        int shown = Math.min(10, roster.size());
        for (int i = 0; i < shown; i++) {
            String line = roster.get(i).describe();
            WorldBoxMod.LOGGER.info("[worldbox] sim resident: {}", line);
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    // ---------------------------------------------------------------- 野兽层（ADR 0024）

    /**
     * {@code /worldbox sim creatures}：野兽层读数，一行看全。
     *
     * <p>格式照工单给的样例：总数 · 上限 · 半径 · 各物种数量 · 编号范围，再补上「同屏真身几个」
     * 与「正在打的袭城」，这样「狼咬死谁」「军队打死它」这两条验收的读数入口就是这一行。</p>
     */
    private static int simCreatures(CommandSourceStack source) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        ServerLevel level = source.getLevel();
        int entities = CreatureEntityService.creaturesIn(level).size();
        String text = String.format(Locale.ROOT,
                "野兽 %d 头 · 上限 %d · 半径 %d格 · %s · id 1..%d · 真身 %d",
                sim.creatureCount(), sim.creatureRosterCap(),
                Config.SIM_CREATURE_ENTITY_RADIUS.getAsInt(),
                CreatureEntityService.describeSpecies(sim.creatures()),
                Math.max(0, sim.creatureNextId() - 1), entities);
        WorldBoxMod.LOGGER.info("[worldbox] sim creatures: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);

        CreatureRaid raid = sim.activeCreatureRaid();
        if (raid != null) {
            String raidLine = "袭城 #" + raid.id + " · 城#" + raid.targetCityId
                    + " · 第" + raid.startDay + "天开始 · 余 " + raid.remaining
                    + " · " + raid.stage.name();
            WorldBoxMod.LOGGER.info("[worldbox] sim creatures raid: {}", raidLine);
            source.sendSuccess(() -> Component.literal(raidLine), false);
        }
        // 已结束的袭城也给一行，验收要「三条事件齐全」时能对着看。
        for (CreatureRaid done : sim.creatureRaids()) {
            if (!done.over()) {
                continue;
            }
            String doneLine = "袭城 #" + done.id + " 已结束 · 城#" + done.targetCityId
                    + " · " + done.outcome.name();
            WorldBoxMod.LOGGER.info("[worldbox] sim creatures raid: {}", doneLine);
            source.sendSuccess(() -> Component.literal(doneLine), false);
        }
        return 1;
    }

    /**
     * {@code /worldbox sim creatures spawn <species> <count> [x z]}：调试用，就地放几头。
     *
     * <p>不给坐标就放在执行者脚下；物种名不认识、数量不合法一律回一行中文拒绝，**不抛异常**。</p>
     */
    private static int simCreaturesSpawn(CommandSourceStack source, String speciesKey, int count,
                                         Double x, Double z) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        CreatureSpecies species = speciesOf(speciesKey);
        if (species == null) {
            source.sendSuccess(() -> Component.literal(
                    "不认识的物种「" + speciesKey + "」，可用 "
                            + String.join(" / ", CreatureSpecies.ALL.stream().map(CreatureSpecies::key).toList())), false);
            return 1;
        }
        double px = x == null ? source.getPosition().x : x;
        double pz = z == null ? source.getPosition().z : z;
        int spawned = 0;
        for (int i = 0; i < count; i++) {
            // 稍微散开，免得一队野兽叠在同一个点上（斩获 / 观测都不方便）。
            double angle = (Math.PI * 2.0d * i) / Math.max(1, count);
            double cx = px + Math.cos(angle) * 2.0d;
            double cz = pz + Math.sin(angle) * 2.0d;
            if (sim.addCreature(species, cx, cz) != null) {
                spawned++;
            }
        }
        String text = String.format(Locale.ROOT, "放了 %s %d 头（要求 %d 头，野兽表现在 %d 头 / 上限 %d）",
                CreatureEntityService.displayName(species), spawned, count,
                sim.creatureCount(), sim.creatureRosterCap());
        WorldBoxMod.LOGGER.info("[worldbox] sim creatures spawn: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** {@code /worldbox sim creatures kill <id>}：调试用，杀掉一头。 */
    private static int simCreaturesKill(CommandSourceStack source, int id) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        Creature creature = sim.creatureById(id);
        if (creature == null) {
            source.sendSuccess(() -> Component.literal("野兽表里没有 #" + id), false);
            return 1;
        }
        sim.emitCreatureKilled(creature, "worldbox.log.cause.debug", creature.x, creature.z);
        sim.removeCreature(id, "worldbox.log.cause.debug");
        String text = "杀掉了 " + creature.describe() + " · 野兽表剩 " + sim.creatureCount() + " 头";
        WorldBoxMod.LOGGER.info("[worldbox] sim creatures kill: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** {@code /worldbox sim creatures raid <cityId>}：调试用，立刻对某城发起一次袭城。 */
    private static int simCreaturesRaid(CommandSourceStack source, int cityId) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        if (sim.city(cityId) == null) {
            source.sendSuccess(() -> Component.literal(
                    "没有城 #" + cityId + "，用 /worldbox sim city list 看现有城"), false);
            return 1;
        }
        if (sim.activeCreatureRaid() != null) {
            source.sendSuccess(() -> Component.literal("已经有一场袭城在打了，等它结束"), false);
            return 1;
        }
        CreatureRaid raid = sim.startCreatureRaid(cityId, SimRules.CREATURE_RAID_SIZE);
        if (raid == null) {
            source.sendSuccess(() -> Component.literal(
                    "袭城没发起来（野兽表满了？现在 " + sim.creatureCount() + " 头）"), false);
            return 1;
        }
        String text = "袭城 #" + raid.id + " 开始 · 目标城#" + cityId
                + " · 强盗 " + raid.remaining + " 个，从棋盘边缘行军";
        WorldBoxMod.LOGGER.info("[worldbox] sim creatures raid: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** 物种键 → 物种；不认识返回 {@code null}（命令层用它回一句中文，而不是抛异常）。 */
    private static CreatureSpecies speciesOf(String key) {
        for (CreatureSpecies species : CreatureSpecies.ALL) {
            if (species.key().equalsIgnoreCase(key)) {
                return species;
            }
        }
        return null;
    }

    /**
     * {@code /worldbox residents list}：世界里真实存在的居民实体名单（Item 110 B1）。
     * <p>和 {@code /worldbox sim residents}（模拟名册）刻意分开：B1 还没把名册和实体绑起来，
     * 这里只报「有实体、带 residentId」的那些，用于召唤后对账（G211-2）。按 residentId 升序，
     * 每行一个 {@link AbstractResident#describe()}。</p>
     */
    private static int residentsList(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        List<AbstractResident> residents = ResidentEntityService.residentsIn(level);
        residents.sort(Comparator.comparingInt(AbstractResident::getResidentId));
        String head = "实体居民 " + residents.size() + " 人 · " + level.dimension().location();
        WorldBoxMod.LOGGER.info("[worldbox] residents list: {}", head);
        source.sendSuccess(() -> Component.literal(head), false);
        for (AbstractResident resident : residents) {
            String line = resident.describe();
            WorldBoxMod.LOGGER.info("[worldbox] resident entity: {}", line);
            source.sendSuccess(() -> Component.literal(line), false);
        }
        // 死了的人在实体列表里看不到，但从名册里摘掉了 —— 这里补一段死亡账本，
        // 门禁 G211-5 就是靠这一行看到 residentId 被标成 died 的。
        MinecraftServer server = source.getServer();
        if (server != null) {
            ResidentDeaths deaths = ResidentDeaths.get(server);
            List<ResidentDeaths.Death> records = deaths.all();
            if (!records.isEmpty()) {
                String tail = "死亡居民 " + records.size() + " 人（最近一条 #"
                        + records.get(records.size() - 1).residentId() + "）";
                WorldBoxMod.LOGGER.info("[worldbox] residents list: {}", tail);
                source.sendSuccess(() -> Component.literal(tail), false);
                for (ResidentDeaths.Death death : records) {
                    String line = "#" + death.residentId() + " " + death.describe();
                    WorldBoxMod.LOGGER.info("[worldbox] resident death: {}", line);
                    source.sendSuccess(() -> Component.literal(line), false);
                }
            }
        }
        return 1;
    }

    /** {@code /worldbox residents count}：实体数 / 上限 / 半径 / 名册总数（G211-9 的读数行）。 */
    private static int residentsCount(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        String text = ResidentEntityService.describeCount(level, SimHost.peek(source.getServer()));
        WorldBoxMod.LOGGER.info("[worldbox] residents count: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /**
     * {@code /worldbox residents info <residentId>}：这个居民现在什么状态。
     *
     * <p>先看世界里有没有真身（活着），没有再翻 {@link ResidentDeaths} 死亡账本。
     * 两条来源都走「编号」这一个键，所以门禁在实体消失之后仍然查得到 {@code died=true} /
     * {@code deathCause=} / {@code killer=}。</p>
     */
    private static int residentsInfo(CommandSourceStack source, int residentId) {
        MinecraftServer server = source.getServer();
        ServerLevel level = source.getLevel();
        if (level != null) {
            for (AbstractResident resident : ResidentEntityService.residentsIn(level)) {
                if (resident.getResidentId() == residentId) {
                    // 键值齐全：门禁 G211-8 靠 duty=soldier / armorHead=iron_helmet 抠读数，
                    // residents list 里那条是给人看的短句，和这里不冲突。
                    String text = "#" + residentId
                            + " race=" + resident.getRaceKey()
                            + " city=" + resident.getCityId()
                            + " duty=" + resident.getDuty().name().toLowerCase(java.util.Locale.ROOT)
                            + " died=false @" + String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f",
                                    resident.getX(), resident.getY(), resident.getZ())
                            + " health=" + resident.getHealth()
                            + " armorHead=" + resident.getItemBySlot(EquipmentSlot.HEAD).getItem();
                    WorldBoxMod.LOGGER.info("[worldbox] residents info: {}", text);
                    source.sendSuccess(() -> Component.literal(text), false);
                    return 1;
                }
            }
        }
        ResidentDeaths.Death death = server == null ? null : ResidentDeaths.get(server).get(residentId);
        if (death != null) {
            String text = "#" + death.residentId() + " " + death.describe();
            WorldBoxMod.LOGGER.info("[worldbox] residents info: {}", text);
            source.sendSuccess(() -> Component.literal(text), false);
            return 1;
        }
        String text = "没有 #" + residentId + " 这个居民：世界里没有真身，死亡账本里也没有";
        WorldBoxMod.LOGGER.info("[worldbox] residents info: {}", text);
        source.sendFailure(Component.literal(text));
        return 0;
    }

    /**
     * {@code /worldbox residents spawn <n>}：朝玩家名下王国最近的一座城刷 n 个居民（G211-9 用）。
     *
     * <p>只动名册，真身由实体层在下一轮扫描（1 秒内）按上限补齐 —— 所以「刷 100 人、实体只到 64」
     * 是这个设计的正常结果，不是漏刷。</p>
     */
    private static int residentsSpawn(CommandSourceStack source, int count) {
        if (!requireRoundMutation(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("这条指令要玩家来执行（要知道往哪座城刷）"));
            return 0;
        }
        int polityId = sim.playerPolityId(player.getUUID().toString());
        if (polityId == 0 && !GameService.isCompetitiveRound(source.getServer())) {
            polityId = sim.playerPolityId();
        }
        if (polityId == 0) {
            source.sendFailure(Component.literal("你还没有王国，先站到自己的城里再用"));
            return 0;
        }
        City city = nearestCityOf(sim, polityId, player.getX(), player.getZ());
        if (city == null) {
            source.sendFailure(Component.literal("王国 #" + polityId + " 名下还没有城"));
            return 0;
        }
        int added = sim.spawnResidents(city.id, count);
        String text = "刷居民 " + count + " 人 → 本次 +" + added
                + " · 城#" + city.id + "「" + city.name + "」名册 " + sim.residentsOf(city.id).size() + " 人"
                + " · 名册总数 " + sim.residentCount() + " 人";
        WorldBoxMod.LOGGER.info("[worldbox] residents spawn: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        source.sendSuccess(() -> Component.literal("实体层会在 1 秒内补齐到 residentEntityCap 上限"
                + "（/worldbox residents count 可复查）"), false);
        return 1;
    }

    /** 这个王国名下离 (x,z) 最近的一座城；名下一座城都没有返回 null。 */
    private static City nearestCityOf(SimView sim, int polityId, double x, double z) {
        City best = null;
        double bestSq = Double.MAX_VALUE;
        for (City city : sim.cities()) {
            if (city.polityId != polityId) {
                continue;
            }
            double dx = city.x - x;
            double dz = city.z - z;
            double distSq = dx * dx + dz * dz;
            if (distSq < bestSq) {
                bestSq = distSq;
                best = city;
            }
        }
        return best;
    }

    /** {@code sim city found} 的参数树：{@code <x> <z> [polity] [population]}。 */
    private static LiteralArgumentBuilder<CommandSourceStack> cityFoundNode() {
        return Commands.literal("found")
                .then(Commands.argument("x", IntegerArgumentType.integer())
                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                .executes(context -> simCityFound(context.getSource(),
                                        IntegerArgumentType.getInteger(context, "x"),
                                        IntegerArgumentType.getInteger(context, "z"),
                                        -1))
                                .then(Commands.argument("polity", IntegerArgumentType.integer(1))
                                        .executes(context -> simCityFound(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "x"),
                                                IntegerArgumentType.getInteger(context, "z"),
                                                IntegerArgumentType.getInteger(context, "polity")))
                                        .then(Commands.argument("population",
                                                        IntegerArgumentType.integer(1, 1000))
                                                .executes(context -> simCityFound(context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "x"),
                                                        IntegerArgumentType.getInteger(context, "z"),
                                                        IntegerArgumentType.getInteger(context, "polity"),
                                                        IntegerArgumentType.getInteger(context,
                                                                "population")))))));
    }

    /** {@code /worldbox sim city found <x> <z>}：建城到玩家/第一个王国（两参兼容旧调用）。 */
    private static int simCityFound(CommandSourceStack source, int x, int z) {
        return simCityFound(source, x, z, -1);
    }

    /**
     * {@code /worldbox sim city found <x> <z> [polity]}：在指定位置建一座新城（走 foundCity，间距不合会拒）。
     *
     * <p>第三个参数是<b>可选</b>的王国号，场景脚本靠它把新城建到指定国家（默认仍走玩家/第一个王国，
     * 行为不变）。</p>
     */
    private static int simCityFound(CommandSourceStack source, int x, int z, int requestedPolity) {
        return simCityFound(source, x, z, requestedPolity, 20);
    }

    /**
     * 同上，另带<b>建城人口</b>：人口决定初始等级（{@code SimRules.tierForPopulation}，≥50 为 2 级城、
     * 疆域半径 60），场景脚本靠它把双色近邻城造成 2 级，两个疆域圆才够挨上。
     * {@code requestedPopulation <= 0} 退回 20（1 级城），旧行为不变。
     */
    private static int simCityFound(CommandSourceStack source, int x, int z, int requestedPolity,
                                    int requestedPopulation) {
        if (!requireCreationDebug(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        int polityId = resolveDebugPolity(sim, source, requestedPolity);
        if (polityId == 0) {
            return 0;
        }
        try {
            int population = requestedPopulation > 0 ? requestedPopulation : 20;
            int cityId = sim.foundCity(polityId, x, z, population, null);
            City city = sim.city(cityId);
            String text = "建城成功：" + city.describe();
            WorldBoxMod.LOGGER.info("[worldbox] sim city found: {}", text);
            source.sendSuccess(() -> Component.literal(text), false);
            return 1;
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("建不了城：" + e.getMessage()));
            return 0;
        }
    }

    /**
     * {@code /worldbox sim ally <polityId> <allyId,allyId,…>}：把一批王国直接拉进某个王国的盟友表。
     *
     * <p><b>只给取证用</b>（god/op 的 {@code gated} 节点，正常玩家路径到不了）。理由：
     * 正规的结盟信要求「答复方是该政体自己的执行者」，AI 王国没有玩家、控制台又没有玩家身份，
     * 所以云端造不出「一个国有 ≥6 个盟友」的名牌，{@code +N} 就永远验不到（Item 224 的机制缺口）。
     * 这一条只调 {@link SimControl#setStance(int, int, Stance)} 写 {@code ALLIANCE} ——
     * 那正是正规外交最终落下的同一个状态，不改任何外交规则。</p>
     *
     * @param ids 逗号分隔的王国 id（顺序即盟友表顺序，名牌与名单都按它列）；
     *            也接受 {@code new:<n>} —— 先新开 n 个 AI 王国（各一座城），再把它们全拉进来。
     */
    private static int simAlly(CommandSourceStack source, int polityId, String ids) {
        if (!requireCreationDebug(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        if (sim.polity(polityId) == null) {
            source.sendFailure(Component.literal("没有 #" + polityId + " 这个王国"));
            return 0;
        }
        List<Integer> wanted = new ArrayList<>();
        StringBuilder bad = new StringBuilder();
        for (String raw : ids.split(",")) {
            String token = raw.trim();
            if (token.isEmpty()) {
                continue;
            }
            if (token.startsWith("new:")) {
                // 「新开 n 个 AI 王国」：控制台没有玩家实体 ⇒ playerUuid 为空 ⇒ 名牌画王国色纹章格。
                // 落点按盘面网格散开（棋盘 1024、边距 100 ⇒ 合法区约 24..1000），
                // 让服务端的 settleMinDistance 自己筛；被拒的点跳过，不硬塞。
                int count;
                try {
                    count = Integer.parseInt(token.substring(4).trim());
                } catch (NumberFormatException e) {
                    bad.append(' ').append(token).append("(不是数)");
                    continue;
                }
                int[][] seats = {{896, 128}, {128, 896}, {896, 896}, {128, 128}, {896, 512},
                        {512, 896}, {256, 768}, {768, 256}, {256, 256}, {768, 768}};
                int made = 0;
                for (int[] seat : seats) {
                    if (made >= count) {
                        break;
                    }
                    int fresh = sim.foundPolity("AI国" + (nextAiIndex++),
                            com.yumo233.worldbox.god.GodTools.nextPolityColor(sim));
                    try {
                        sim.foundCity(fresh, seat[0], seat[1], 40, null);
                    } catch (IllegalArgumentException e) {
                        // 间距不合：这个王国没城，快照里不出现，也就不当盟友（不硬塞，不谎报）
                        bad.append(" @").append(seat[0]).append(',').append(seat[1])
                                .append('(').append(e.getMessage()).append(')');
                        continue;
                    }
                    wanted.add(fresh);
                    made++;
                }
                if (made < count) {
                    bad.append(" new:").append(count).append("(只建成 ").append(made).append(" 个)");
                }
                continue;
            }
            int ally;
            try {
                ally = Integer.parseInt(token);
            } catch (NumberFormatException e) {
                bad.append(' ').append(token).append("(不是数)");
                continue;
            }
            if (sim.polity(ally) == null) {
                bad.append(" #").append(ally).append("(不存在)");
                continue;
            }
            if (ally != polityId && !wanted.contains(ally)) {
                wanted.add(ally);
            }
        }
        int linked = 0;
        for (int ally : wanted) {
            sim.setStance(polityId, ally, Stance.ALLIANCE);
            linked++;
        }
        String text = "#" + polityId + " 的盟友表补了 " + linked + " 个：" + wanted
                + (bad.length() > 0 ? "；跳过：" + bad : "");
        WorldBoxMod.LOGGER.info("[worldbox] sim ally: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return linked > 0 ? 1 : 0;
    }

    /** {@code sim ally new:n} 造的 AI 王国编号（只影响名字，不影响 id）。 */
    private static int nextAiIndex = 1;

    /** {@code /worldbox sim attack <from> <to>}：下攻击指令。 */
    private static int simAttack(CommandSourceStack source, int from, int to) {
        if (!requireRoundMutation(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        try {
            sim.orderAttack(from, to);
            Army army = null;
            for (Army a : sim.armies()) {
                if (a.homeCityId == from && a.targetCityId == to) {
                    army = a;
                }
            }
            String text = army == null
                    ? "出兵指令已下：城#" + from + " → 城#" + to
                    : "出兵：" + army.describe();
            WorldBoxMod.LOGGER.info("[worldbox] sim attack: {}", text);
            source.sendSuccess(() -> Component.literal(text), false);
            return 1;
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("出不了兵：" + e.getMessage()));
            return 0;
        }
    }

    /**
     * {@code /worldbox sim stance <a> <b> <stance>}：直接把两国关系摆成指定值（Item 218 造局用）。
     *
     * <p>正路是 {@code /worldbox diplo send ...} 等对方答复，云端场景脚本没法分饰两角，
     * 所以给一个薄包装落到 {@link SimControl#setStance(int, int, com.yumo233.worldbox.sim.Stance)}
     * （该方法本来就是「调试指令 / 测试」用途，见其注释）。门槛与 {@code sim} 其余节点一致：op / god。</p>
     *
     * <p>{@code alliance} 会顺带建联盟实体（并记 ALLIANCE_FORMED 事件），{@code war} 记 WAR_DECLARED，
     * 和外交正路走的是同一段逻辑，不是另开一条。</p>
     */
    private static int simStance(CommandSourceStack source, int polityA, int polityB, String stanceRaw) {
        if (!requireRoundMutation(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        com.yumo233.worldbox.sim.Stance stance = null;
        for (com.yumo233.worldbox.sim.Stance candidate : com.yumo233.worldbox.sim.Stance.values()) {
            if (candidate.name().equalsIgnoreCase(stanceRaw.trim())) {
                stance = candidate;
            }
        }
        if (stance == null) {
            source.sendFailure(Component.literal("没有这种关系：" + stanceRaw
                    + "（可用 peace / truce / alliance / tension / war / vassal）"));
            return 0;
        }
        try {
            sim.setStance(polityA, polityB, stance);
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("改不了关系：" + e.getMessage()));
            return 0;
        }
        String text = String.format(Locale.ROOT, "#%d 与 #%d 的关系：%s", polityA, polityB,
                stance.name().toLowerCase(Locale.ROOT));
        WorldBoxMod.LOGGER.info("[worldbox] sim stance: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /**
     * {@code /worldbox sim polity new <name>}：新建一个王国（Item 218 造局用）。
     *
     * <p>旗色走 {@code GodTools.nextPolityColor}，和玩家新建王国同一条取色规则，不另起一套。
     * 新王国没有城，要再 {@code /worldbox sim city found <x> <z> <新国号> <人口>} 才会有疆域 ——
     * 疆域是按城宣称的，没城就没地。</p>
     */
    private static int simPolityNew(CommandSourceStack source, String name) {
        if (!requireCreationDebug(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            source.sendFailure(Component.literal("新王国得起个名字"));
            return 0;
        }
        int polityId = sim.foundPolity(trimmed, com.yumo233.worldbox.god.GodTools.nextPolityColor(sim));
        String text = String.format(Locale.ROOT, "新建王国 #%d %s（旗色 #%06X）",
                polityId, trimmed, sim.polity(polityId).colorArgb & 0xFFFFFF);
        WorldBoxMod.LOGGER.info("[worldbox] sim polity new: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /**
     * {@code /worldbox sim march [blocksPerDay]}：查 / 设军队每天走几格（格/天）。
     * 不带参数只查；带参数走 {@link SimControl#setMarchSpeed(int)} 的校验。
     */
    private static int simMarch(CommandSourceStack source, int blocksPerDay) {
        if (blocksPerDay >= 0 && !requireRoundMutation(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        if (blocksPerDay >= 0) {
            try {
                sim.setMarchSpeed(blocksPerDay);
            } catch (IllegalArgumentException e) {
                source.sendFailure(Component.literal(e.getMessage()));
                return 0;
            }
        }
        String text = "行军速度 " + sim.marchSpeed() + " 格/天（可用 /worldbox sim march <"
                + SimRules.MARCH_SPEED_MIN + "~" + SimRules.MARCH_SPEED_MAX + "> 改）";
        WorldBoxMod.LOGGER.info("[worldbox] sim march: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    // ---------------------------------------------------------------- 殖民落点（item 210）

    /**
     * {@code /worldbox sim colony}：落点诊断读数 —— 当前落点、上次分城是自动还是按落点、被拒原因。
     *
     * <p>只读，不动任何状态；没有落点时也说清楚「维持自动选点」，免得玩家以为指过点了。</p>
     */
    private static int simColony(CommandSourceStack source) {
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        String text = colonyDiagText(sim);
        WorldBoxMod.LOGGER.info("[worldbox] sim colony: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** 落点读数的一行字。抽出来给指令与测试共用，省得两处各写一套格式。 */
    static String colonyDiagText(SimControl sim) {
        var target = sim.colonyTarget();
        StringBuilder text = new StringBuilder();
        if (target == null) {
            text.append("落点：无（维持自动选点）");
        } else {
            text.append("落点：").append(target.x()).append(",").append(target.z())
                    .append("（国#").append(target.polityId())
                    .append("，第").append(target.setDay()).append("天设）");
        }
        text.append(" · 上次分城：").append(sim.lastExpansionChoice().displayName());
        String reject = sim.lastColonyReject();
        if (reject.isEmpty()) {
            text.append(" · 落点拒绝原因：无");
        } else {
            text.append(" · 落点拒绝原因：").append(reject)
                    .append("（第").append(sim.lastColonyRejectDay()).append("天，已退回自动选点）");
        }
        return text.toString();
    }

    /**
     * {@code /worldbox sim colony set <x> <z> [polity]}：指定下一座新城的落点。
     *
     * <p>只校验棋盘范围与王国是否存在；地形 / 间距 / 分城半径留到真的分城那一步判 ——
     * 判不过就退回自动选点，指令这一层不预先拦（见模拟核心内部的 {@code chooseExpansionSite}）。
     * 不传王国号时沿用旧的默认王国。</p>
     */
    private static int simColonySet(CommandSourceStack source, int x, int z, int requestedPolity) {
        if (!requireCreationDebug(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        int polityId = resolveDebugPolity(sim, source, requestedPolity);
        if (polityId == 0) {
            return 0;
        }
        try {
            sim.setColonyTarget(polityId, x, z);
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("记不下落点：" + e.getMessage()));
            return 0;
        }
        String text = "下一座新城落点：" + x + "," + z + "（国#" + polityId + "）"
                + " · 分城按原来的条件照旧触发，只改往哪长 · 用掉一次即清空";
        WorldBoxMod.LOGGER.info("[worldbox] sim colony set: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** {@code /worldbox sim colony clear}：取消落点，恢复纯自动选点。 */
    private static int simColonyClear(CommandSourceStack source) {
        if (!requireCreationDebug(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        boolean had = sim.colonyTarget() != null;
        sim.clearColonyTarget();
        String text = had ? "落点已清空（恢复自动选点）" : "本来就没有落点";
        WorldBoxMod.LOGGER.info("[worldbox] sim colony clear: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int resolveDebugPolity(SimControl sim, CommandSourceStack source, int requestedPolity) {
        if (requestedPolity > 0) {
            if (sim.polity(requestedPolity) != null) {
                return requestedPolity;
            }
            source.sendFailure(Component.literal("王国 #" + requestedPolity + " 不存在"));
            return 0;
        }
        if (sim.playerPolityId() > 0) {
            return sim.playerPolityId();
        }
        if (!sim.polities().isEmpty()) {
            return sim.polities().iterator().next().id;
        }
        source.sendFailure(Component.literal("还没有任何王国，先等开局生成"));
        return 0;
    }

    /** {@code /worldbox speed <0|1|2|4|8>}（也兼容 {@code /worldbox sim speed}）：只有房主能改时间。 */
    private static int simSpeed(CommandSourceStack source, int speed) {
        if (!HostCheck.requireHost(source) || !requireRoundMutation(source)) {
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        try {
            sim.setSpeed(speed);
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
        String text = speed == 0
                ? "速度 0：时间暂停（用 /worldbox time jump <n>d 或 /worldbox sim tick <n> 手动推）"
                : "速度 " + speed + "：每 " + SimControl.speedPeriodMillis(speed) + " ms 过一天（每 "
                        + (SimControl.TICKS_PER_DAY_AT_1X / speed) + " tick 一天）";
        WorldBoxMod.LOGGER.info("[worldbox] speed: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /**
     * {@code /worldbox time jump <n>d|ny}：按当前进度批量推进若干天/年。
     *
     * <p>先同步推一小段（玩家立刻看到结果），剩下的由 {@link SimHost#jump} 排队，在之后的 tick 里补完 ——
     * 跳一年也不会卡住服务端主线程。</p>
     */
    private static int timeJump(CommandSourceStack source, String raw) {
        if (!HostCheck.requireHost(source) || !requireRoundMutation(source)) {
            return 0;
        }
        int days;
        try {
            days = TimeJump.parseDays(raw);
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
        SimControl sim = sim(source);
        if (sim == null) {
            return 0;
        }
        long started = System.nanoTime();
        SimHost.jump(source.getServer(), days);
        long millis = (System.nanoTime() - started) / 1_000_000L;
        int queued = sim.pendingJumpDays();
        String tail = queued > 0 ? "，余下 " + queued + " 天在接下来几秒内推完" : "";
        String text = String.format(Locale.ROOT, "跳过 %s → 第%d天（城%d座，军%d支，同步耗时 %d ms%s）",
                TimeJump.describe(days), sim.day(), sim.cities().size(), sim.armies().size(), millis, tail);
        WorldBoxMod.LOGGER.info("[worldbox] time jump: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    // ---------------------------------------------------------------- build（M3 城市建造器）

    /** {@code /worldbox build status}：建造器这一 tick 的账。 */
    private static int buildStatus(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        CityBuilder.Stats st = CityBuilder.stats(server);
        double[] slow = st.slowestThreeMillis();
        String text = String.format(Locale.ROOT,
                "建造器：跟踪 %d 座城 · 排队 %d 格 · 已铺 %d 格 · 上一 tick 铺 %d 格（%d ms）· 已规划 %d 格 · "
                        + "单 tick 上限 %d 格 · 最长三帧 %.2f/%.2f/%.2f ms · 最慢重规划 %.2f ms",
                st.trackedCities(), st.queued(), st.totalApplied(), st.lastTickApplied(),
                st.lastTickNanos() / 1_000_000L, st.plannedBlocks(), CityBuilder.MAX_BLOCKS_PER_TICK,
                slow[0], slow[1], slow[2], st.maxReplanNanos() / 1_000_000.0);
        WorldBoxMod.LOGGER.info("[worldbox] build status: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** {@code /worldbox build flush [rounds]}：把排队的方块一次铺完（调试/截图用）。 */
    private static int buildFlush(CommandSourceStack source, int rounds) {
        int applied = CityBuilder.flush(source.getServer(), rounds);
        String text = "建造器：铺完排队方块 " + applied + " 格（最多 " + rounds + " 轮）";
        WorldBoxMod.LOGGER.info("[worldbox] build flush: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** {@code /worldbox build info <cityId>}：看某座城算出来的布局规模。 */
    private static int buildInfo(CommandSourceStack source, int cityId) {
        CityLayout.Plan plan = CityBuilder.planOf(source.getServer(), cityId);
        if (plan == null) {
            source.sendFailure(Component.literal("城#" + cityId + " 还没排上建造（城里得有人，或者等一 tick）"));
            return 0;
        }
        CityLayout.House first = plan.house(0);
        String house = first == null
                ? "还没排房"
                : String.format(Locale.ROOT, "首栋房 %d×%d 在 (%d,%d)，屋心 (%d,%d) 地面 y=%d，门朝 %s",
                first.size(), first.size(), first.minX(), first.minZ(),
                first.centerX(), first.centerZ(), first.floorY(), first.doorFacing());
        String text = String.format(Locale.ROOT,
                "城#%d · tier%d · 人口%d · 房 %d/%d 栋 · 门%d · 塔%d · 田%d 块 · 方块 %d（越界丢弃 %d） · %s",
                plan.cityId(), plan.tier(), plan.population(), plan.housesPlaced(), plan.housesRequested(),
                plan.gates(), plan.towers(), plan.farms(), plan.blockCount(), plan.clippedBlocks(), house);
        WorldBoxMod.LOGGER.info("[worldbox] build info: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** {@code /worldbox build on|off}：沙盘里没人时也强制建造（GameTest / 截图用）。 */
    private static int buildForce(CommandSourceStack source, boolean on) {
        CityBuilder.forceActive(source.getServer(), on);
        String text = "建造器：强制运行 " + (on ? "开" : "关");
        WorldBoxMod.LOGGER.info("[worldbox] build force: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** {@code /worldbox build clear}：把铺过的方块全部还原（等同于 leave 时的清理）。 */
    private static int buildClear(CommandSourceStack source) {
        CityBuilder.clearAll(source.getServer());
        String text = "建造器：已把所有城按原样还原";
        WorldBoxMod.LOGGER.info("[worldbox] build clear: {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }
}
