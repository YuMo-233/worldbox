package com.yumo233.worldbox.command;

import java.util.Locale;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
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
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;

/**
 * {@code /worldbox} 指令：进沙盘、出沙盘、切上帝视角、看状态。
 *
 * <p>权限等级 2。上帝视角就是旁观者模式（自由飞、穿墙、可加速），M1 不做自定义相机实体。</p>
 */
public final class WorldBoxCommands {
    /** 玩家持久化数据里存放「进沙盘之前在哪」的键。 */
    private static final String TAG_RETURN = "worldbox_return";
    private static final String GOD_HINT = "WASD 移动 · 空格上升 · Shift 下降 · 滚轮调速";

    private WorldBoxCommands() {}

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("worldbox")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("enter").executes(context -> enter(context.getSource())))
                .then(Commands.literal("leave").executes(context -> leave(context.getSource())))
                .then(Commands.literal("god")
                        .then(Commands.literal("on").executes(context -> god(context.getSource(), true)))
                        .then(Commands.literal("off").executes(context -> god(context.getSource(), false))))
                .then(Commands.literal("info").executes(context -> info(context.getSource())))
                // 下面这条只管「画法」，不碰沙盘的任何数据，纯给拍对照图和排查用。
                .then(Commands.literal("pixel")
                        .then(Commands.literal("on").executes(context -> pixel(context.getSource(), false, null)))
                        .then(Commands.literal("off").executes(context -> pixel(context.getSource(), true, null)))
                        .then(Commands.literal("debug")
                                .then(Commands.argument("mode", IntegerArgumentType.integer(0, 4))
                                        .executes(context -> pixel(context.getSource(), null,
                                                IntegerArgumentType.getInteger(context, "mode")))))
                        .then(Commands.literal("shade")
                                .then(Commands.argument("min", FloatArgumentType.floatArg(0.0F, 4.0F))
                                        .then(Commands.argument("max", FloatArgumentType.floatArg(0.0F, 4.0F))
                                                .executes(context -> shade(context.getSource(),
                                                        FloatArgumentType.getFloat(context, "min"),
                                                        FloatArgumentType.getFloat(context, "max"))))))));
    }

    // ---------------------------------------------------------------- pixel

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
            source.sendSuccess(() -> Component.literal("你已经在沙盘里了，回原来世界用 /worldbox leave"), false);
            return 1;
        }

        ServerLevel sandbox = source.getServer().getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            source.sendFailure(Component.literal("沙盘维度 worldbox:sandbox 没加载出来，看服务端日志"));
            return 0;
        }

        SandboxParams params = SandboxParams.get();
        saveReturnPoint(player);

        int blockX = params.centerBlockX();
        int blockZ = params.centerBlockZ();
        int surface = sandbox.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
        double targetY = Math.min(surface + 40.0, sandbox.getMaxBuildHeight() - 2.0);

        // 先切旁观者再传送：40 格高掉下去也不会摔（旁观者无碰撞、无摔伤）。
        player.setGameMode(GameType.SPECTATOR);
        player.teleportTo(sandbox, params.centerX(), targetY, params.centerZ(), player.getYRot(), player.getXRot());

        // 整块棋盘的地形高度图（zlib 压一次）发给这个玩家，客户端拿它建远景网格。
        SandboxHeightmapSender.SendReport report = SandboxHeightmapSender.send(sandbox, player);
        if (report != null) {
            source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                    "远景网格高度图：%d×%d，原始 %d 字节 → 压缩 %d 字节（%d 片）",
                    report.size(), report.size(), report.rawBytes(), report.compressedBytes(), report.partCount())), false);
        }

        source.sendSuccess(() -> Component.literal(
                "已进入世界盒子沙盘 " + params.size() + "×" + params.size() + "（上帝视角）\n" + GOD_HINT), false);
        return 1;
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
            gameType = GameType.SURVIVAL;
        }

        player.setGameMode(gameType);
        final ServerLevel targetLevel = target;
        final double targetX = x;
        final double targetY = y;
        final double targetZ = z;
        player.teleportTo(targetLevel, targetX, targetY, targetZ, player.getYRot(), player.getXRot());
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0.0F;

        String where = targetLevel.dimension().location().toString();
        source.sendSuccess(() -> Component.literal("已离开沙盘，回到 " + where), false);
        return 1;
    }

    // ---------------------------------------------------------------- god

    private static int god(CommandSourceStack source, boolean on) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("这条指令要玩家来执行"));
            return 0;
        }
        if (!SandboxDimension.isSandbox(player.level())) {
            source.sendFailure(Component.literal("你现在不在沙盘里，/worldbox god 只在沙盘里好使"));
            return 0;
        }

        if (on) {
            player.setGameMode(GameType.SPECTATOR);
            source.sendSuccess(() -> Component.literal("上帝视角：开（旁观者模式）\n" + GOD_HINT), false);
            return 1;
        }

        ServerLevel level = (ServerLevel) player.level();
        BlockPos pos = player.blockPosition();
        int surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ());
        player.setGameMode(GameType.CREATIVE);
        // 直接落到脚下这一列的地面上，不从高空自由落体，摔不着。
        player.teleportTo(level, pos.getX() + 0.5, surface, pos.getZ() + 0.5, player.getYRot(), player.getXRot());
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0.0F;
        player.getAbilities().mayfly = true;
        player.getAbilities().flying = false;
        player.onUpdateAbilities();
        source.sendSuccess(() -> Component.literal("上帝视角：关（创造模式，已落到地面上）"), false);
        return 1;
    }

    // ---------------------------------------------------------------- info

    private static int info(CommandSourceStack source) {
        SandboxParams params = SandboxParams.get();
        Vec3 position = source.getPosition();
        // 沙盘是按需加载的（不整块强制加载），所以这里没有「已加载 n/total 区块」可报。
        String text = String.format(Locale.ROOT, "沙盘 %d×%d · 位置 %.1f %.1f %.1f",
                params.size(), params.size(),
                position.x, position.y, position.z);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }
}
