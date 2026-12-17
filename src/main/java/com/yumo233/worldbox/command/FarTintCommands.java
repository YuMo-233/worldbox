package com.yumo233.worldbox.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.far.VoxelBiomeTint;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/**
 * 远景群系染色取证口（Item 372）。
 *
 * <p>{@code reload}：在服务端线程重采沙盘维度当前各群系的草/叶 tint，清掉装饰层缓存后重发高度图，
 * 让 {@code /fillbiome} 之后的远景网格拿到新群系色。</p>
 * <p>{@code probe}：打印当前高度图一块矩形区域的地形色号组成、高度范围、中心格群系 tint 和
 * 期望渲染草色，供云端视觉场景判据核对「采样区是不是纯草格」。</p>
 */
public final class FarTintCommands {
    private FarTintCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("far-tint")
                .then(Commands.literal("reload").executes(context -> reload(context.getSource())))
                .then(Commands.literal("probe")
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                        .then(Commands.argument("r", IntegerArgumentType.integer(0, 256))
                                                .then(Commands.argument("label", StringArgumentType.word())
                                                        .executes(context -> probe(
                                                                context.getSource(),
                                                                IntegerArgumentType.getInteger(context, "x"),
                                                                IntegerArgumentType.getInteger(context, "z"),
                                                                IntegerArgumentType.getInteger(context, "r"),
                                                                StringArgumentType.getString(
                                                                        context, "label")))))))));
    }

    private static int reload(CommandSourceStack source) {
        ServerLevel sandbox = source.getServer().getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            source.sendFailure(Component.literal("[far-tint] 沙盘维度未加载"));
            return 0;
        }
        SandboxHeightmapSender.SendReport report = SandboxHeightmapSender.resampleBiomes(sandbox);
        if (report == null) {
            source.sendFailure(Component.literal("[far-tint] 群系 tint 重采失败"));
            return 0;
        }
        String text = String.format(java.util.Locale.ROOT,
                "[far-tint] reload size=%d rawBytes=%d compressedBytes=%d parts=%d",
                report.size(), report.rawBytes(), report.compressedBytes(), report.partCount());
        WorldBoxMod.LOGGER.info("[worldbox] {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int probe(CommandSourceStack source, int cx, int cz, int r, String label) {
        ServerLevel sandbox = source.getServer().getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            source.sendFailure(Component.literal("[far-tint] 沙盘维度未加载"));
            return 0;
        }
        SandboxHeightmap map = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
        int size = map.size();
        int x0 = Math.max(0, cx - r);
        int x1 = Math.min(size - 1, cx + r);
        int z0 = Math.max(0, cz - r);
        int z1 = Math.min(size - 1, cz + r);
        int[] counts = new int[TerrainPalette.COUNT];
        int cells = 0;
        int minTop = Integer.MAX_VALUE;
        int maxTop = Integer.MIN_VALUE;
        for (int z = z0; z <= z1; z++) {
            for (int x = x0; x <= x1; x++) {
                int color = map.colorAt(x, z) & 0xFF;
                if (color >= 0 && color < counts.length) {
                    counts[color]++;
                }
                cells++;
                int top = map.topSolidAt(x, z);
                if (top < minTop) {
                    minTop = top;
                }
                if (top > maxTop) {
                    maxTop = top;
                }
            }
        }
        int grassTint = map.biomeGrassAt(cx, cz);
        int foliageTint = map.biomeFoliageAt(cx, cz);
        int expectedRgb = VoxelBiomeTint.shade(VoxelBiomeTint.GRASS_TEXTURE_AVG,
                grassTint > 0 ? grassTint : VoxelBiomeTint.DEFAULT_GRASS_TINT);
        String text = String.format(java.util.Locale.ROOT,
                "[far-tint] probe label=%s x=%d z=%d r=%d cells=%d grass=%d forest=%d other=%d"
                        + " minTop=%d maxTop=%d centerTop=%d centerColor=%d palette=%d"
                        + " grassTint=#%06X foliageTint=#%06X expectedGrass=(%d,%d,%d) grassBase=(%d,%d,%d)",
                label, cx, cz, r, cells, counts[TerrainPalette.GRASS], counts[TerrainPalette.FOREST],
                cells - counts[TerrainPalette.GRASS] - counts[TerrainPalette.FOREST],
                minTop, maxTop, map.topSolidAt(cx, cz), map.colorAt(cx, cz),
                map.biomePaletteSize(), grassTint, foliageTint,
                (expectedRgb >> 16) & 0xFF, (expectedRgb >> 8) & 0xFF, expectedRgb & 0xFF,
                (VoxelBiomeTint.GRASS_TEXTURE_AVG >> 16) & 0xFF,
                (VoxelBiomeTint.GRASS_TEXTURE_AVG >> 8) & 0xFF,
                VoxelBiomeTint.GRASS_TEXTURE_AVG & 0xFF);
        WorldBoxMod.LOGGER.info("[worldbox] {}", text);
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }
}
