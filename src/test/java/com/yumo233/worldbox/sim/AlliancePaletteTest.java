package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.DiplomacyOffice;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.SimSnapshot;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 联盟色板（Item 248）：联盟的颜色由联盟编号决定，不再借创始国的王国色。
 *
 * <p>改前的毛病：{@code DiplomacyOffice} 建盟时把发起国的 {@code Polity.colorArgb} 抄给新联盟，
 * 于是「同一个国家先后拉起来的两个盟」生下来就同色 —— item 242 的云图里三个盟全是 {@code #00A693}。
 * 这几条把新口径钉死：按编号取色、异盟异色、不撞王国色与战争色、联盟色只由编号决定（换哪个创始国都不变）。</p>
 *
 * <p>纯 Java，不起 MC。{@link #twoAlliancesInOneMatchGetDifferentColors} 走
 * {@code SandboxSim#snapshot()} → {@code SimSnapshot.from}，跟服务端发包是同一条路。</p>
 */
class AlliancePaletteTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 64;

    /** 客户端战争色（{@code MapLayerColors.WAR_COLORS}）：联盟色不许看着像「在打」。 */
    private static final int[] WAR_COLORS = {0xFFFF2000, 0xFF7000FF};

    /** 图层配色与王国色之间的最小距离（{@code MapLayerColors.MIN_PALETTE_DISTANCE}）。 */
    private static final int MIN_DISTANCE = 120;

    /** 按编号取色：从 1 起，一个编号一个槽，按 {@link AlliancePalette#COLORS} 的顺序发。 */
    @Test
    void colorFollowsAllianceId() {
        for (int i = 0; i < AlliancePalette.COLORS.length; i++) {
            assertEquals(AlliancePalette.COLORS[i], AlliancePalette.colorOf(i + 1),
                    "第 " + (i + 1) + " 个盟的角度不对");
        }
        assertEquals(AlliancePalette.COLORS[0], AlliancePalette.colorOf(1),
                "色板第一个槽就是 1 号盟的颜色");
        assertEquals(AlliancePalette.COLORS[0], AlliancePalette.colorOf(1 + AlliancePalette.COLORS.length),
                "超出色板长度后循环取用（6 个槽装满再回绕，而不是越界）");
    }

    /**
     * G2：同一局里的两个联盟必须拿到不同颜色。
     *
     * <p>造的是改前必撞的那个局面：两个盟的创始国<b>王国色一模一样</b>（都用 {@code PolityPalette.COLORS[0]}）。
     * 改前 {@code foundAlliance} 把创始国的旗色抄给新联盟，两个盟就是同一个色；现在按编号取色板，两盟必异。</p>
     */
    @Test
    void twoAlliancesInOneMatchGetDifferentColors() {
        SandboxSim sim = new SandboxSim(SEED, SIZE, SimTerrain.allLand());
        int shared = PolityPalette.COLORS[0];
        // 两个创始国用同一个王国色 —— 改前这就是「两个盟同色」的直接原因。
        int founderA = sim.foundPolity("甲国", shared);
        int memberA = sim.foundPolity("乙国", PolityPalette.COLORS[1]);
        int founderB = sim.foundPolity("丙国", shared);
        int memberB = sim.foundPolity("丁国", PolityPalette.COLORS[2]);

        Alliance first = sim.diplomacy().foundAlliance(sim, founderA, memberA, "甲乙盟");
        Alliance second = sim.diplomacy().foundAlliance(sim, founderB, memberB, "丙丁盟");

        assertNotEquals(first.id, second.id, "两个盟必须有各自的编号（同编号才会同色）");
        assertNotEquals(first.colorArgb, second.colorArgb,
                "同一局里两个联盟撞色了，都是 " + Integer.toHexString(first.colorArgb));
        assertEquals(AlliancePalette.colorOf(first.id), first.colorArgb, "1 号盟的色不是色板给的");
        assertEquals(AlliancePalette.colorOf(second.id), second.colorArgb, "2 号盟的色不是色板给的");
        assertNotEquals(shared, first.colorArgb, "联盟色还在借创始国的王国色");

        List<Integer> fromSnapshot = new ArrayList<>();
        for (SimView.AllianceColor alliance : sim.snapshot().alliances()) {
            fromSnapshot.add(alliance.colorArgb());
        }
        assertEquals(2, fromSnapshot.size(), "快照里该有两个盟：" + fromSnapshot.size());
        assertNotEquals(fromSnapshot.get(0), fromSnapshot.get(1),
                "快照里的两个盟色撞在一起了：" + fromSnapshot);
    }

    /** 相邻编号必不同色：连续 12 个盟（色板走两圈）里，任意相邻两个都不撞。 */
    @Test
    void adjacentAllianceIdsNeverShareAColor() {
        int previous = AlliancePalette.colorOf(1);
        for (int id = 2; id <= 12; id++) {
            int current = AlliancePalette.colorOf(id);
            assertNotEquals(previous, current, id + " 号盟与 " + (id - 1) + " 号盟撞色了");
            previous = current;
        }
    }

    /** 色板内部两两可分：6 个槽在同一张图上要能认出来是 6 个不同的盟。 */
    @Test
    void paletteColorsAreDistinctFromEachOther() {
        for (int i = 0; i < AlliancePalette.COLORS.length; i++) {
            for (int j = i + 1; j < AlliancePalette.COLORS.length; j++) {
                assertNotEquals(AlliancePalette.COLORS[i], AlliancePalette.COLORS[j],
                        "色板第 " + (i + 1) + " 槽与第 " + (j + 1) + " 槽一模一样");
                assertTrue(distance(AlliancePalette.COLORS[i], AlliancePalette.COLORS[j]) >= MIN_DISTANCE,
                        "色板第 " + (i + 1) + " 槽与第 " + (j + 1) + " 槽太近，图上分不出两个盟");
            }
        }
    }

    /** 联盟色不借王国色、也不像战争色 —— 否则「盟友」会被看成「某个王国」或「正在交战」。 */
    @Test
    void paletteAvoidsKingdomAndWarColors() {
        for (int color : AlliancePalette.COLORS) {
            for (int kingdom : PolityPalette.COLORS) {
                assertNotEquals(kingdom, color, "联盟色与王国色重复：" + Integer.toHexString(color));
                assertTrue(distance(color, kingdom) >= MIN_DISTANCE,
                        "联盟色 " + hex(color) + " 跟王国色 " + hex(kingdom) + " 太近");
            }
            for (int war : WAR_COLORS) {
                assertNotEquals(war, color, "联盟色与战争色重复：" + Integer.toHexString(color));
                assertTrue(distance(color, war) >= MIN_DISTANCE,
                        "联盟色 " + hex(color) + " 跟战争色 " + hex(war) + " 太近");
            }
        }
    }

    /** 色板必须不透明：疆域填充再乘 alpha，底色透明会直接画没。 */
    @Test
    void paletteIsOpaque() {
        for (int color : AlliancePalette.COLORS) {
            assertEquals(0xFF, (color >>> 24) & 0xFF, "色板里出现半透明色：" + Integer.toHexString(color));
        }
    }

    /** 两色 RGB 逐通道绝对差之和（0..765），与 {@code MapLayerColorsTest} 同一把尺。 */
    private static int distance(int left, int right) {
        int sum = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            sum += Math.abs(((left >> shift) & 0xFF) - ((right >> shift) & 0xFF));
        }
        return sum;
    }

    private static String hex(int argb) {
        return String.format(java.util.Locale.ROOT, "#%06X", argb & 0xFFFFFF);
    }
}
