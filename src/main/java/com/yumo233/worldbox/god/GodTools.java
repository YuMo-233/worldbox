package com.yumo233.worldbox.god;

import java.util.Collection;
import java.util.Locale;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.PolityPalette;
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

    /**
     * 规则卡 {@code godToolsEnabled} 开着、且执行者不是本局房主时的回话。
     *
     * <p>跟 {@link #DENY_MESSAGE} 分开的理由是：关卡（卡关着）时拒绝文案要保持老口径不动，
     * 别让老存档 / 自由模式里的玩家看到一句没听过的话。开卡后才用这条说明卡上写的是
     * 「房主一个人说了算」。</p>
     */
    public static final String HOST_ONLY_MESSAGE = "只有房主能动这个世界";

    /**
     * 规则卡开着、但不是房主、且这个动作房主没开放时的回话：跟「房主专属」分开，
     * 让非房主知道这句不是「你永远不能动」，而是「房主没把这个动作开放给你」。
     */
    public static final String NOT_SHARED_MESSAGE = "房主没把这个动作开放给你";

    /** 玩家实体上的 god 标签：带这个标签的玩家算上帝，不要求 op。 */
    public static final String GOD_TAG = "god";

    /** 允许区间没读到配置时的兜底：M1 生成地形在 40..95。 */
    public static final int FALLBACK_MIN_SURFACE_Y = 40;
    public static final int FALLBACK_MAX_SURFACE_Y = 95;

    /*
     * 王国旗色调色板的正本在 {@link com.yumo233.worldbox.sim.PolityPalette#COLORS}：
     * AI 王国与玩家新建王国读同一份，不再各抄一份（抄本漂过一次，两边都留着看不清的绿）。
     */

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
        for (int color : PolityPalette.COLORS) {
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
        int index = sim.polities().size() % PolityPalette.COLORS.length;
        return PolityPalette.COLORS[index];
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
