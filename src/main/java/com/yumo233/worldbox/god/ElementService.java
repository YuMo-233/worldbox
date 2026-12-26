package com.yumo233.worldbox.god;

import java.util.Locale;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 元素画笔（Item 684）：在上帝面板上选一种元素，把圆盘范围内的地表涂成它。
 *
 * <p><b>只做「画上去」这一步</b>：元素落世界之后会不会烧 / 冻 / 长草 / 毒死人，是后续元素链
 * （审查报告 A2–A5）的事，这里不铺。火 / 水这些已经有下游读数的方块（{@code SimHost.hazardAt}
 * 读的就是世界里的方块）画上去自然会参与现有判定。</p>
 *
 * <p><b>权限</b>：跟捏地形 / 灾害同一条闸（{@link GodPermissions}），面板与命令都不绕过；
 * <b>范围</b>：半径 / 厚度是客户端带的档，服务端仍由 {@link GodBrush} 夹上限；
 * <b>落点</b>：必须在沙盘里，圆盘按整数列扫，地表最高一层实心方块起往上涂 {@code layers} 层。</p>
 */
public final class ElementService {

    private static final Logger LOGGER = LogUtils.getLogger();

    private ElementService() {}

    /**
     * 一次画元素的结果；{@code columns} 是实际画到的列数（判据 / 日志读它，不用数方块）。
     */
    public record Result(boolean ok, String message, int columns) {}

    private static Result fail(String message) {
        return new Result(false, message, 0);
    }

    /**
     * 画元素：圆心 {@code (centerX, centerZ)}、半径 {@code radius}、厚度 {@code layers} 层。
     *
     * <p>落点由调用方（{@link GodActionService} 的目标复核）保证在沙盘里；这里再按
     * {@link SandboxParams} 复核一次，越界回一行「挪一下再画」，不抛异常。</p>
     */
    public static Result paint(CommandSourceStack source, ElementKind kind, int centerX, int centerZ,
                               int radius, int layers) {
        if (source == null) {
            return fail("指令来源丢了");
        }
        ElementKind element = ElementKind.requested(kind == null ? null : kind.id());
        if (!GodPermissions.allowed(source, GodActionKind.ELEMENT_PAINT)) {
            return fail(GodPermissions.denyMessage(source, GodActionKind.ELEMENT_PAINT));
        }
        MinecraftServer server = source.getServer();
        if (server == null) {
            return fail("服务端没了");
        }
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return fail("沙盘维度没加载，画不了元素（服务端还没准备好，稍后重试）");
        }
        int size = SandboxParams.get().size();
        if (centerX < 0 || centerZ < 0 || centerX >= size || centerZ >= size) {
            return fail(String.format(Locale.ROOT,
                    "落点 (%d,%d) 不在沙盘 %d×%d 里，挪一下再画", centerX, centerZ, size, size));
        }
        GodBrush used = GodBrush.requested(radius, layers);
        int r = used.radius();
        int t = Math.max(1, Math.min(GodBrush.AMOUNT_MAX, used.amount()));
        BlockState state = blockState(element);
        int painted = 0;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int dz = -r; dz <= r; dz++) {
            for (int dx = -r; dx <= r; dx++) {
                if (dx * dx + dz * dz > r * r) {
                    continue;
                }
                int x = centerX + dx;
                int z = centerZ + dz;
                if (x < 0 || z < 0 || x >= size || z >= size) {
                    continue;
                }
                int top = topSolid(sandbox, x, z);
                if (top < 0) {
                    continue;
                }
                for (int i = 0; i < t; i++) {
                    sandbox.setBlock(pos.set(x, top + i, z), state, 2);
                }
                painted++;
                minY = Math.min(minY, top);
                maxY = Math.max(maxY, top);
            }
        }
        if (painted <= 0) {
            return fail("这一圈里没找到能画的地表（整圈都是空气 / 悬空）");
        }
        String text = String.format(Locale.ROOT,
                "画了%s：%d 列（y=%d..%d）", element.label(), painted, minY, maxY);
        // 判据读这一行：画了哪种元素、落在哪、多少列（跟 god panel 其他动作同一套前缀）。
        LOGGER.info("[worldbox] god panel 元素 {} 落点=({},{}) 半径={} 厚度={} 列数={} y={}..{}",
                element.id(), centerX, centerZ, r, t, painted, minY, maxY);
        return new Result(true, text, painted);
    }

    /**
     * 元素 → 原版方块状态。原版没有「毒」方块：用黏液块当视觉替代（绿色、有辨识度），
     * 等后续元素链把毒的语义补上再换口径。
     */
    private static BlockState blockState(ElementKind element) {
        return switch (element) {
            case WATER -> Blocks.WATER.defaultBlockState();
            case LAVA -> Blocks.LAVA.defaultBlockState();
            case SAND -> Blocks.SAND.defaultBlockState();
            case ICE -> Blocks.ICE.defaultBlockState();
            case POISON -> Blocks.SLIME_BLOCK.defaultBlockState();
        };
    }

    /** 地表最高一层实心方块；整列是空气 / 液体时返回 -1（口径与 {@link DisasterService} 一致）。 */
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
}
