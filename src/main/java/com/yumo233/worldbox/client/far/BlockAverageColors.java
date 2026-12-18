package com.yumo233.worldbox.client.far;

import com.mojang.blaze3d.platform.NativeImage;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.far.VoxelFarColors;
import com.yumo233.worldbox.sandbox.TerrainPalette;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.GrassColor;
import net.minecraft.world.level.FoliageColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 远景基色的<b>贴图平均色</b>来源：从方块贴图实算出平均色，再乘生物群系/染料 tint，
 * 把结果装进 {@link VoxelFarColors}。这样远景不再依赖手写的色表，换方块或资源包会自动适应。
 *
 * <p>算法：取每类地形代表方块的<b>顶面</b>贴图（水没有烘焙模型，直接取 {@code block/water_still}），
 * 对<b>不透明像素做 alpha 加权平均</b>得到贴图本色；再乘原版 tint（{@code BlockColors}）。
 * 草地/森林这两类<b>带群系 tint 的方块</b>按原版实际渲染口径逐通道乘 {@code tint / 255}：
 * 结果 = round(贴图平均色 × 群系 tint / 255)（草地顶面 147 × #91BD59/255 ≈ (84,109,51)），
 * 这样远景和近处真草方块是同一个亮度的绿色，不再是把贴图归一掉、只剩纯 tint 的亮黄绿。
 * 其余无 tint 的档照旧直接取贴图本色；水保留原来的归一算法。
 * 另外把草地/森林的贴图平均色（tint 之前的灰度）一并装进 {@link VoxelFarColors}，
 * 供逐格按群系 tint 重算颜色。</p>
 *
 * <p>只在客户端主线程调用（要摸贴图集、{@code BlockColors}、{@code Minecraft}）。结果缓存，
 * 只有资源重载（F3+T）才重建一次；每帧只是读一个 volatile 快照，不重算。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class BlockAverageColors {
    private BlockAverageColors() {}

    /**
     * 地形代表方块，下标同 {@link TerrainPalette} 的色号（SEABED..SNOW）。
     *
     * <p>雪档用<b>雪块</b>贴图，不用冰块：手写基色表 {@code VoxelBaseColors} 取冰块地图色，是为了在
     * 「地图色方向」上把雪和石头分开；换成贴图平均色后这条理由不成立 —— 冰贴图平均色是
     * (146,184,254)（冰蓝，蓝减绿 +59），远景雪顶整片跟水面同色系，pixel-bands 判据第 3 节的
     * 固定水色线（蓝减绿 25）会把雪顶判成水。雪块贴图平均色 (249,254,254) 是近白（蓝减绿 0）。</p>
     */
    private static final Block[] TOP_BLOCKS = {
            Blocks.CLAY,        // SEABED
            Blocks.SAND,        // SAND
            Blocks.GRASS_BLOCK, // GRASS
            Blocks.OAK_LEAVES,  // FOREST
            Blocks.STONE,       // ROCK
            Blocks.SNOW_BLOCK,  // SNOW
    };

    /** 原版默认水色（{@code OverworldBiomes.NORMAL_WATER_COLOR = 0x3F76E4}），水没有可用的 BlockColors 条目时用它。 */
    private static final int DEFAULT_WATER_TINT = 0x3F76E4;

    /** 算失败最多重试几次（贴图集未就绪属于可自愈的临时失败）。 */
    private static final int MAX_FAILURES = 5;

    private static final ResourceLocation WATER_SPRITE =
            ResourceLocation.withDefaultNamespace("block/water_still");

    /** 资源重载后置真，下次 {@link #ensure()} 重算。 */
    private static volatile boolean dirty = true;
    /** 是否已经成功算过一次。 */
    private static volatile boolean ready = false;
    /** 重建计数（缓存命中/重建日志用）。 */
    private static volatile int buildCount = 0;
    /** 连续失败次数：贴图集还没就绪时头几帧可能算不出来，重试几次再放弃。 */
    private static volatile int failures = 0;
    /** 最近一次重建的逐条明细，供 {@code [far-color]} 诊断日志用。 */
    private static volatile List<String> lastLog = List.of();

    /** 资源重载（F3+T / 重载资源包）时调用：标记脏并重置失败预算，下次 ensure 重算。 */
    public static void invalidate() {
        failures = 0;
        dirty = true;
    }

    /** 是否已经有贴图平均色可用（供渲染/测试查询）。 */
    public static boolean ready() {
        return ready;
    }

    /** 最近一次重建的逐条明细。 */
    public static List<String> lastLog() {
        return lastLog;
    }

    /**
     * 确保活动调色板是「贴图平均色」。只在需要时重算（dirty）；已在主线程之外或还没资源时安全跳过。
     * 必须由客户端主线程调用。
     */
    public static void ensure() {
        // dirty=false 有两种结局：建成功（ready=true）或 5 次都失败已退回默认色表（ready=false）。
        // 两种都不该再试，否则每帧都重算 + 重复打失败日志；只有 invalidate() 把 dirty 置真才重新开始。
        if (!dirty) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return;
        }
        try {
            rebuild(minecraft);
        } catch (Throwable t) {
            failures++;
            if (failures >= MAX_FAILURES) {
                WorldBoxMod.LOGGER.warn("[worldbox] [far-color] 连算 {} 次都失败，退回默认色表",
                        failures, t);
                VoxelFarColors.reset();
                dirty = false;
            } else {
                WorldBoxMod.LOGGER.warn("[worldbox] [far-color] 第 {} 次算失败，下一帧再试", failures);
            }
        }
    }

    private static void rebuild(Minecraft minecraft) {
        BlockColors blockColors = minecraft.getBlockColors();
        int[] terrain = new int[TerrainPalette.COUNT];
        int grassBase = -1;
        int forestBase = -1;
        List<String> lines = new ArrayList<>(TerrainPalette.COUNT + 1);

        for (int i = 0; i < TOP_BLOCKS.length; i++) {
            Block block = TOP_BLOCKS[i];
            BlockState state = block.defaultBlockState();
            TextureAtlasSprite sprite = topSprite(minecraft, state);
            double[] avg = averageOpaque(sprite);
            int tint = tintOf(blockColors, block, state);
            boolean renderedTint = block == Blocks.GRASS_BLOCK || block == Blocks.OAK_LEAVES;
            int finalRgb = renderedTint ? applyRenderedTint(avg, tint) : applyTint(avg, tint);
            if (block == Blocks.GRASS_BLOCK) {
                grassBase = clampRgb((int) Math.round(avg[0]), (int) Math.round(avg[1]), (int) Math.round(avg[2]));
            } else if (block == Blocks.OAK_LEAVES) {
                forestBase = clampRgb((int) Math.round(avg[0]), (int) Math.round(avg[1]), (int) Math.round(avg[2]));
            }
            terrain[i] = finalRgb;
            lines.add(String.format(Locale.ROOT,
                    "%s avg=(%d,%d,%d) tint=%s -> (%d,%d,%d)",
                    blockId(block),
                    Math.round(avg[0]), Math.round(avg[1]), Math.round(avg[2]),
                    tint < 0 ? "none" : String.format(Locale.ROOT, "#%06X", tint),
                    (finalRgb >> 16) & 0xFF, (finalRgb >> 8) & 0xFF, finalRgb & 0xFF));
        }

        // 水：没有烘焙顶面模型，直接取 water_still 贴图；tint 用原版默认水色。
        TextureAtlasSprite waterSprite = minecraft.getTextureAtlas(InventoryMenu.BLOCK_ATLAS)
                .apply(WATER_SPRITE);
        double[] waterAvg = averageOpaque(waterSprite);
        int waterTint = waterTint(blockColors);
        int waterRgb = applyTint(waterAvg, waterTint);
        lines.add(String.format(Locale.ROOT,
                "WATER avg=(%d,%d,%d) tint=#%06X -> (%d,%d,%d)",
                Math.round(waterAvg[0]), Math.round(waterAvg[1]), Math.round(waterAvg[2]),
                waterTint, (waterRgb >> 16) & 0xFF, (waterRgb >> 8) & 0xFF, waterRgb & 0xFF));

        VoxelFarColors.install(terrain, waterRgb, grassBase, forestBase);
        lastLog = List.copyOf(lines);
        ready = true;
        dirty = false;
        failures = 0;
        buildCount++;
        WorldBoxMod.LOGGER.info("[worldbox] [far-color] 贴图平均色重建 #{}（共 {} 类地形）",
                buildCount, terrain.length);
        for (String line : lines) {
            WorldBoxMod.LOGGER.info("[worldbox] [far-color] {}", line);
        }
    }

    /** 取方块某一面的顶面贴图；没有烘焙 quad 时退回粒子贴图。 */
    private static TextureAtlasSprite topSprite(Minecraft minecraft, BlockState state) {
        BakedModel model = minecraft.getBlockRenderer().getBlockModel(state);
        List<BakedQuad> quads = model.getQuads(state, Direction.UP, RandomSource.create(42L));
        if (!quads.isEmpty()) {
            return quads.get(0).getSprite();
        }
        return model.getParticleIcon();
    }

    /** 对贴图首帧的<b>不透明像素</b>做 alpha 加权平均，返回 (r,g,b)；全透明返回全 0。 */
    private static double[] averageOpaque(TextureAtlasSprite sprite) {
        SpriteContents contents = sprite.contents();
        NativeImage image = contents.getOriginalImage();
        int w = Math.min(contents.width(), image.getWidth());
        int h = Math.min(contents.height(), image.getHeight());
        long r = 0;
        long g = 0;
        long b = 0;
        long a = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int pixel = image.getPixelRGBA(x, y); // ABGR
                int alpha = (pixel >>> 24) & 0xFF;
                if (alpha == 0) {
                    continue;
                }
                r += (long) (pixel & 0xFF) * alpha;
                g += (long) ((pixel >> 8) & 0xFF) * alpha;
                b += (long) ((pixel >> 16) & 0xFF) * alpha;
                a += alpha;
            }
        }
        if (a == 0) {
            return new double[] {0, 0, 0};
        }
        return new double[] {(double) r / a, (double) g / a, (double) b / a};
    }

    /**
     * 原版 tint（0xRRGGBB），无 tint 返回 -1。
     *
     * <p>故意传 {@code null} level / pos：远景没有具体格子的生物群系信息，只看方块注册的默认色。
     * 草地走默认草色、树叶走默认叶色；沙/石这类没注册的方块返回 -1，留贴图本色。
     * 有注册的方块在 level 为 null 时可能抛（水就是一例），这里按异常兜底到该方块的默认色。</p>
     */
    private static int tintOf(BlockColors blockColors, Block block, BlockState state) {
        int color;
        try {
            color = blockColors.getColor(state, null, null, 0);
        } catch (Throwable t) {
            color = -1;
        }
        if (color == -1) {
            color = fallbackTint(block);
        }
        // 哨兵只认恰好 -1：GrassColor/FoliageColor 的默认色是带 alpha 0xFF 的负数（如 -5090811），
        // 不能按符号判断；但 -1 直接 & 0x00FFFFFF 会变成 #FFFFFF 白把贴图提亮，所以先挡住。
        return color == -1 ? -1 : (color & 0x00FFFFFF);
    }

    /** 注册色缺失或 level 为 null 时的兜底：草地/树叶给原版默认色，其余给 -1（保留贴图本色）。 */
    private static int fallbackTint(Block block) {
        if (block == Blocks.GRASS_BLOCK) {
            return GrassColor.getDefaultColor();
        }
        if (block == Blocks.OAK_LEAVES) {
            return FoliageColor.getDefaultColor();
        }
        return -1;
    }

    /** 水的 tint：原版水色依赖 level，拿不到就用原版默认水色 {@code NORMAL_WATER_COLOR}。 */
    private static int waterTint(BlockColors blockColors) {
        int color;
        try {
            color = blockColors.getColor(Blocks.WATER.defaultBlockState(), null, null, 0);
        } catch (Throwable t) {
            color = -1;
        }
        return color == -1 ? DEFAULT_WATER_TINT : (color & 0x00FFFFFF);
    }

    /**
     * 贴图本色 × tint，按贴图平均亮度归一：{@code tint × avg / meanLuma}。
     * 无 tint 时直接用贴图本色。返回 0xRRGGBB。
     */
    private static int applyTint(double[] avg, int tint) {
        double meanLuma = (avg[0] + avg[1] + avg[2]) / 3.0;
        // 无 tint 的哨兵只有 -1（见 tintOf）；tint=0 是合法颜色，资源包给纯黑 colormap 就该得到黑草/黑叶，
        // 不能当成「没染」跳过。meanLuma 保底防止全黑贴图除零。
        if (tint < 0 || meanLuma < 1.0) {
            return clampRgb((int) Math.round(avg[0]), (int) Math.round(avg[1]), (int) Math.round(avg[2]));
        }
        int tr = (tint >> 16) & 0xFF;
        int tg = (tint >> 8) & 0xFF;
        int tb = tint & 0xFF;
        int r = (int) Math.round(tr * avg[0] / meanLuma);
        int g = (int) Math.round(tg * avg[1] / meanLuma);
        int b = (int) Math.round(tb * avg[2] / meanLuma);
        return clampRgb(r, g, b);
    }

    /**
     * 草地/森林/树叶等带群系 tint 的方块：按原版实际渲染逐通道乘 {@code tint / 255}，
     * 不做亮度归一（归一会把贴图灰度抹平、只剩纯 tint，远景就会比真方块亮成黄绿色）。
     */
    private static int applyRenderedTint(double[] avg, int tint) {
        if (tint < 0) {
            return clampRgb((int) Math.round(avg[0]), (int) Math.round(avg[1]), (int) Math.round(avg[2]));
        }
        int tr = (tint >> 16) & 0xFF;
        int tg = (tint >> 8) & 0xFF;
        int tb = tint & 0xFF;
        return clampRgb((int) Math.round(avg[0] * tr / 255.0),
                (int) Math.round(avg[1] * tg / 255.0),
                (int) Math.round(avg[2] * tb / 255.0));
    }

    private static int clampRgb(int r, int g, int b) {
        int rr = Math.max(0, Math.min(255, r));
        int gg = Math.max(0, Math.min(255, g));
        int bb = Math.max(0, Math.min(255, b));
        return (rr << 16) | (gg << 8) | bb;
    }

    private static String blockId(Block block) {
        return String.valueOf(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block));
    }
}
