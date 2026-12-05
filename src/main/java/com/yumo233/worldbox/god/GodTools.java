package com.yumo233.worldbox.god;

import java.util.Collection;
import java.util.Locale;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimView;

/**
 * 上帝工具的门槛、边界和一行状态文本。
 *
 * <p>权限：{@code /worldbox} 根已经要求 permission 2，这里再加一层<b>显式判定</b>，方便单测、
 * 也方便 GameTest 用低权限假 source 直接打服务层。v1 普通玩家没有上帝工具，只能跟 AI 对话
 * 干预自己的队伍（工单 §3）。</p>
 */
public final class GodTools {

    /** 上帝工具要求的最低权限等级（管理员 / 裁判）。 */
    public static final int REQUIRED_PERMISSION = 2;
    /** 非管理员执行上帝工具时的统一回话。 */
    public static final String DENY_MESSAGE = "只有裁判能动这个世界";

    /** 玩家实体上的 god 标签：带这个标签的玩家算上帝，不要求 op。 */
    public static final String GOD_TAG = "god";

    /** 允许区间没读到配置时的兜底：M1 生成地形在 40..95。 */
    public static final int FALLBACK_MIN_SURFACE_Y = 40;
    public static final int FALLBACK_MAX_SURFACE_Y = 95;

    /**
     * 王国旗色调色板，和 {@code SimHost.AI_COLORS} 同一套（那边是 private，这里抄一份给
     * 「玩家新开王国」挑颜色用）。
     */
    private static final int[] POLITY_COLORS = {
            0xFFFF6B4A, 0xFF59C36A, 0xFFB06BFF, 0xFFFFC94A,
            0xFF4AD9E0, 0xFFE04A8F, 0xFF8FD34A, 0xFFB0B0B0
    };

    private GodTools() {}

    /** 纯判定：权限等级 ≥ 2 才许动这个世界。 */
    public static boolean allowed(int permissionLevel) {
        return permissionLevel >= REQUIRED_PERMISSION;
    }

    /** 实体标签里有没有 {@code god}。 */
    public static boolean hasGodTag(Collection<String> tags) {
        return tags != null && tags.contains(GOD_TAG);
    }

    /**
     * 带实体的来源用标签判定；没有实体（控制台 / 命令方块）时退回权限判定。
     *
     * @param tags             实体标签集合；{@code null} 表示没有实体
     * @param permissionAtLeastTwo 没有实体时，权限是否 ≥ 2
     */
    public static boolean allowed(Collection<String> tags, boolean permissionAtLeastTwo) {
        return tags != null ? hasGodTag(tags) : permissionAtLeastTwo;
    }

    /** 捏地形允许的最低地表高度（读配置，配置没加载时用兜底值）。 */
    public static int minSurfaceY() {
        try {
            return clampInt(Config.SANDBOX_MIN_SURFACE_Y.get());
        } catch (RuntimeException e) {
            return FALLBACK_MIN_SURFACE_Y;
        }
    }

    /** 捏地形允许的最高地表高度（读配置，配置没加载时用兜底值）。 */
    public static int maxSurfaceY() {
        try {
            return clampInt(Config.SANDBOX_MAX_SURFACE_Y.get());
        } catch (RuntimeException e) {
            return FALLBACK_MAX_SURFACE_Y;
        }
    }

    /** 给新王国挑一个还没被占用的旗色（全占了就按王国数量循环）。 */
    public static int nextPolityColor(SimView sim) {
        for (int color : POLITY_COLORS) {
            boolean used = false;
            for (Polity polity : sim.polities()) {
                if (polity.colorArgb == color) {
                    used = true;
                    break;
                }
            }
            if (!used) {
                return color;
            }
        }
        int index = sim.polities().size() % POLITY_COLORS.length;
        return POLITY_COLORS[index];
    }

    /** {@code /worldbox god status} 的一行文本。 */
    public static String status(boolean allowed, int undoDepth, SculptPlan.Result last, long resendSeq) {
        String sculpt = last == null
                ? "none"
                : String.format(Locale.ROOT, "%s@%d,%d r=%d cols=%d clamped=%d skipped=%d",
                last.mode().id(), last.centerX(), last.centerZ(), last.radius(),
                last.columns().size(), last.clamped(), last.skipped());
        return String.format(Locale.ROOT,
                "allowed=%s  undoDepth=%d  lastSculpt=%s  heightmapSeq=%d",
                allowed, undoDepth, sculpt, resendSeq);
    }

    private static int clampInt(int value) {
        if (value < 1) {
            return 1;
        }
        return Math.min(value, 250);
    }
}