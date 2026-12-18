package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.god.GodTools;

/**
 * 王国旗色调色板（Item 166 P3/P4）：{@link PolityPalette#COLORS} 是唯一正本，
 * AI 王国（{@code SimHost.AI_COLORS}）与玩家新建王国（{@link GodTools#nextPolityColor}）都读它。
 *
 * <p>为什么成立这个测试：调色板以前有两份抄本，Item 166 改青绿时差点只改一份——玩家建出来的
 * 国就会拿到已经因为看不清被删掉的绿（{@code #59C36A} 在草地亮槽上 dE76 只有 10.9，
 * {@code #8FD34A} 是 11.0）。这里钉的是「正本内容」+「发色顺序不跑偏」。</p>
 *
 * <p>纯 JUnit：{@code SimHost} 带 MC 依赖（{@code NoClassDefFoundError:
 * net/minecraft/network/chat/Component}），测不动，所以断言落在 {@link PolityPalette} 上。</p>
 */
class TerritoryPaletteTest {

    private static final int RETIRED_GREEN_A = 0xFF59C36A;
    private static final int RETIRED_GREEN_B = 0xFF8FD34A;
    private static final int TEAL = 0xFF00A693;

    /** 已退役的两个绿不能再出现在调色板里；青绿在第 2 槽（三国场景按位置取色）。 */
    @Test
    void retiredGreensAreGoneAndTealTakesTheSecondSlot() {
        for (int color : PolityPalette.COLORS) {
            assertFalse(color == RETIRED_GREEN_A, "旧绿 #59C36A 已退役（草地 dE76 10.9）");
            assertFalse(color == RETIRED_GREEN_B, "重复的黄绿 #8FD34A 已删（草地 dE76 11.0）");
        }
        assertEquals(TEAL, PolityPalette.COLORS[1], "第 2 槽必须是青绿 #00A693（SetupService 三国场景引用）");
        assertEquals(16, PolityPalette.COLORS.length, "Item 256 扩到 16 槽：第 8 个国家不用回头抢别人的色");
    }

    /** 玩家新建王国按调色板顺序取色，不跳槽、不重排（存档与三国场景按位置认色）。 */
    @Test
    void newlyFoundedPolitiesTakeColorsInPaletteOrder() {
        SandboxSim sim = new SandboxSim(166L, 128);
        int[] got = new int[PolityPalette.COLORS.length];
        for (int i = 0; i < got.length; i++) {
            got[i] = GodTools.nextPolityColor(sim);
            int polityId = sim.foundPolity("国" + i, got[i]);
            assertEquals(i + 1, polityId, "第 " + (i + 1) + " 个王国应拿到调色板第 " + (i + 1) + " 槽");
        }
        assertArrayEquals(PolityPalette.COLORS, got, "发色顺序必须与调色板逐位一致");
    }
}
