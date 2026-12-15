package com.yumo233.worldbox.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxTreeIndex;
import com.yumo233.worldbox.sandbox.TreeRegions;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;

/**
 * {@code /worldbox trees ...}（Item 332）：真实树表的取证口。
 *
 * <p>门禁只需要两行读数：服务端直接数方块得到的树干列（{@code [trees-real]}），
 * 客户端精灵层按同一张表数出的树点（{@code [trees-sprite]}，在客户端指令里）。</p>
 */
public final class TreeCommands {
    private TreeCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("trees")
                .then(Commands.literal("total")
                        .then(Commands.argument("tag", StringArgumentType.word())
                                .executes(context -> total(context.getSource(),
                                        StringArgumentType.getString(context, "tag")))))
                .then(Commands.literal("region")
                        .then(Commands.argument("kind", StringArgumentType.word())
                                .suggests((context, builder) -> builder
                                        .suggest("forest").suggest("open").suggest("city").buildFuture())
                                .executes(context -> region(context.getSource(),
                                        StringArgumentType.getString(context, "kind")))))
                .then(Commands.literal("count")
                        .then(Commands.argument("tag", StringArgumentType.word())
                                .then(Commands.argument("x0", IntegerArgumentType.integer())
                                        .then(Commands.argument("z0", IntegerArgumentType.integer())
                                                .then(Commands.argument("x1", IntegerArgumentType.integer())
                                                        .then(Commands.argument("z1", IntegerArgumentType.integer())
                                                                .executes(context -> count(context.getSource(),
                                                                        StringArgumentType.getString(context, "tag"),
                                                                        IntegerArgumentType.getInteger(context, "x0"),
                                                                        IntegerArgumentType.getInteger(context, "z0"),
                                                                        IntegerArgumentType.getInteger(context, "x1"),
                                                                        IntegerArgumentType.getInteger(context, "z1")))))))));
    }

    private static int region(CommandSourceStack source, String kind) {
        ServerLevel sandbox = source.getServer().getLevel(SandboxDimension.KEY);
        if (sandbox == null || !SandboxDimension.isSandbox(sandbox)) {
            source.sendFailure(Component.literal("这条指令要在沙盘维度里执行"));
            return 0;
        }
        List<int[]> cities = new ArrayList<>();
        SandboxSim sim = SimHost.get(source.getServer());
        if (sim != null) {
            for (City city : sim.cities()) {
                cities.add(new int[]{city.x, city.z, city.territoryRadius()});
            }
        }
        TreeRegions.Region picked = TreeRegions.pick(kind,
                SandboxHeightmapSender.mapWithoutWorldReads(sandbox), cities);
        String line = String.format(Locale.ROOT,
                "[worldbox] [trees-region] kind=%s x0=%d z0=%d x1=%d z1=%d window=%d",
                picked.kind(), picked.x0(), picked.z0(), picked.x1(), picked.z1(), picked.width());
        WorldBoxMod.LOGGER.info(line);
        source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /** 单次 count 最多扫的列数：256×256。门禁取样窗 160×160 在内；更大的读数要跨 tick 分批，别在服务器线程上一把梭。 */
    private static final long MAX_SCAN_COLUMNS = 65536L;

    private static int count(CommandSourceStack source, String tag, int x0, int z0, int x1, int z1) {
        ServerLevel sandbox = source.getServer().getLevel(SandboxDimension.KEY);
        if (sandbox == null || !SandboxDimension.isSandbox(sandbox)) {
            source.sendFailure(Component.literal("这条指令要在沙盘维度里执行"));
            return 0;
        }
        // 先限界再扫：矩形越出沙盘、或面积超上限，直接拒掉，别拿未限界的矩形去扫服务器线程
        int minX = Math.min(x0, x1);
        int maxX = Math.max(x0, x1);
        int minZ = Math.min(z0, z1);
        int maxZ = Math.max(z0, z1);
        int size = com.yumo233.worldbox.sandbox.SandboxParams.get().size();
        if (minX < 0 || minZ < 0 || maxX >= size || maxZ >= size) {
            source.sendFailure(Component.literal("扫描矩形越出沙盘（0.." + (size - 1) + "）："
                    + minX + "," + minZ + ".." + maxX + "," + maxZ));
            return 0;
        }
        long columns = (long) (maxX - minX + 1) * (maxZ - minZ + 1);
        if (columns > MAX_SCAN_COLUMNS) {
            source.sendFailure(Component.literal("扫描范围过大：" + columns + " 列 > 上限 " + MAX_SCAN_COLUMNS
                    + " 列（" + Math.sqrt(MAX_SCAN_COLUMNS) + "×" + Math.sqrt(MAX_SCAN_COLUMNS) + "），请分块数"));
            return 0;
        }
        SandboxTreeIndex.Counts counts = SandboxTreeIndex.countIn(sandbox, minX, minZ, maxX, maxZ);
        String line = String.format(Locale.ROOT,
                "[worldbox] [trees-real] tag=%s x0=%d z0=%d x1=%d z1=%d trunks=%d logs=%d leaves=%d",
                tag, minX, minZ, maxX, maxZ,
                counts.trunks(), counts.logs(), counts.leaves());
        WorldBoxMod.LOGGER.info(line);
        source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /** 已扫描区块的整表读数（不读方块、不加载区块；给报告和排障用）。 */
    private static int total(CommandSourceStack source, String tag) {
        String line = String.format(Locale.ROOT,
                "[worldbox] [trees-index] tag=%s sites=%d chunks=%d",
                tag, SandboxTreeIndex.totalSites(), SandboxTreeIndex.loadedChunks());
        WorldBoxMod.LOGGER.info(line);
        source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }
}
