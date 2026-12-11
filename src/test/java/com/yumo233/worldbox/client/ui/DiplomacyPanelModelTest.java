package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.DiplomacyPanelModel;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.Stance;

/**
 * 外交面板的数据模型（Item 216）。
 *
 * <p>造一个世界：<b>甲</b>是宗主，<b>乙</b>、<b>丙</b>是甲的附庸，<b>丁</b>与甲交战，<b>戊</b>中立
 * 且已是<b>己</b>的附庸；甲另有 4 个联盟与 4 段停战期。然后按甲 / 乙两个视角断言面板要画的东西：</p>
 * <ol>
 *   <li>甲视角：{@code vassals} 含乙、丙且带城数，{@code suzerain} 为空（独立）；</li>
 *   <li>乙视角：{@code suzerain} 就是甲；</li>
 *   <li>目标行立场：丁 = 宣战、戊 = 中立且标了「已被己附庸」、乙 / 丙 = 我是其宗主；</li>
 *   <li>4 个联盟 + 4 段停战 → 列表行数 &gt; 3（证明不再被 3 行硬上限卡死）。</li>
 * </ol>
 *
 * <p>为什么不直接测 {@code DiplomacyViewPayload}：那个 record 实现了 {@code CustomPacketPayload}，
 * 单测源集看不见 {@code net.minecraft}（见 {@code DiplomacyPayloadTest} 的头注释）。所以判定逻辑
 * 落在 {@link DiplomacyPanelModel} 里，这里直接 {@code new SandboxSim} 跑，不起客户端、不起服务端。</p>
 */
class DiplomacyPanelModelTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;

    /** 世界坐标：六座城互相隔开，{@code foundCityForce} 不校验间距，这里只求互不重叠。 */
    private static final int[][] SITES = {
            {60, 60}, {60, 180}, {180, 60}, {180, 180}, {120, 120}, {20, 20},
    };

    /** 一次造好的世界：六个王国 id 与 {@link #SITES} 一一对应。 */
    private record World(SandboxSim sim, int jia, int yi, int bing, int ding, int wu, int ji) {
    }

    private static World world() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        sim.setSettleMinDistance(1);
        String[] names = {"甲国", "乙国", "丙国", "丁国", "戊国", "己国"};
        int[] colors = {0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFF00, 0xFFFF00FF, 0xFF00FFFF};
        int[] ids = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            ids[i] = sim.foundPolity(names[i], colors[i]);
            sim.foundCityForce(ids[i], SITES[i][0], SITES[i][1], 200, names[i] + "城");
        }
        World world = new World(sim, ids[0], ids[1], ids[2], ids[3], ids[4], ids[5]);

        // 附庸关系：乙、丙 归甲；戊 归己（不是甲的附庸，所以对甲只能是「中立 + 已被己附庸」）。
        vassal(sim, world.jia(), world.yi());
        vassal(sim, world.jia(), world.bing());
        vassal(sim, world.ji(), world.wu());

        // 甲与丁交战。
        sim.setStance(world.jia(), world.ding(), Stance.WAR);

        // 全服 4 个联盟（两两一盟，和正式入盟后建出来的结构一致）。故意都不带甲：
        // 「我的联盟」一栏早就改成全服视图（见 DiplomacyPanelModel.alliances 的注释），
        // 而甲与这些国家的立场另有断言，别让结盟把它们改成「盟友」。
        sim.diplomacy().foundAlliance(sim, world.yi(), world.bing(), "乙丙盟");
        sim.diplomacy().foundAlliance(sim, world.yi(), world.ji(), "乙己盟");
        sim.diplomacy().foundAlliance(sim, world.bing(), world.ji(), "丙己盟");
        sim.diplomacy().foundAlliance(sim, world.ding(), world.ji(), "丁己盟");

        // 甲身上的 4 段停战期（到第 30 天，晚于当前天数）。
        long until = sim.day() + 30L;
        for (int other : new int[] {world.yi(), world.bing(), world.wu(), world.ji()}) {
            sim.diplomacy().startTruce(world.jia(), other, until);
        }
        return world;
    }

    /** 立附庸：正式路径是「VASSAL 信被接受」，等价状态就是 {@code vassalOf} + {@code Stance.VASSAL}。 */
    private static void vassal(SandboxSim sim, int overlordId, int vassalId) {
        sim.polity(vassalId).vassalOf = overlordId;
        sim.setStance(overlordId, vassalId, Stance.VASSAL);
    }

    // ---------------------------------------------------------------- 1 / 2 附庸与宗主

    @Test
    void overlordSeesItsVassalsWithCityCounts() {
        World world = world();
        DiplomacyPanelModel.Snapshot snapshot = DiplomacyPanelModel.of(world.sim(), world.jia());

        List<DiplomacyPanelModel.VassalRow> vassals = snapshot.vassals();
        assertEquals(2, vassals.size(), "甲应该有 2 个附庸（乙、丙），实际：" + vassals);
        assertEquals(world.yi(), vassals.get(0).polityId(), "附庸按王国号升序，第一个是乙");
        assertEquals(world.bing(), vassals.get(1).polityId(), "第二个是丙");
        for (DiplomacyPanelModel.VassalRow row : vassals) {
            assertTrue(row.name().contains("国"), "附庸行要带名字，实际：" + row);
            assertEquals(1, row.cities(), "每个附庸各一座城，实际：" + row);
            Polity polity = world.sim().polity(row.polityId());
            assertEquals(polity.totalTroops(), row.troops(), "附庸行要带兵力，实际：" + row);
        }
        assertNull(snapshot.suzerain(), "甲自己是宗主，不该有宗主");
        assertTrue(snapshot.independent(), "甲应该是独立国");
    }

    @Test
    void vassalSeesItsSuzerain() {
        World world = world();
        DiplomacyPanelModel.Snapshot snapshot = DiplomacyPanelModel.of(world.sim(), world.yi());

        DiplomacyPanelModel.SuzerainRow suzerain = snapshot.suzerain();
        assertNotNull(suzerain, "乙是甲的附庸，必须看得到宗主");
        assertEquals(world.jia(), suzerain.polityId(), "乙的宗主是甲，实际：" + suzerain);
        assertTrue(suzerain.name().contains("甲国"), "宗主行要带名字，实际：" + suzerain);
        assertFalse(snapshot.independent(), "乙不是独立国");
        assertTrue(snapshot.vassals().isEmpty(), "乙自己没有附庸");
    }

    // ---------------------------------------------------------------- 3 目标行立场

    @Test
    void targetRowsCarryStanceTroopsCitiesAndBlockedMarker() {
        World world = world();
        DiplomacyPanelModel.Snapshot snapshot = DiplomacyPanelModel.of(world.sim(), world.jia());

        // 6 个王国里除自己外都是目标 → 5 行（云端判据也是按 5 行对账）。
        assertEquals(5, snapshot.targets().size(), "甲的目标行应该是 5 行，实际：" + snapshot.targets());
        assertEquals(5, snapshot.visibleTargets(), "可见目标行数要与 targets 一致");

        assertEquals(DiplomacyPanelModel.StanceLabel.WAR, row(snapshot, world.ding()).stance(),
                "丁与甲交战，立场应是宣战");
        assertEquals(DiplomacyPanelModel.StanceLabel.MY_VASSAL, row(snapshot, world.yi()).stance(),
                "乙是甲的附庸，立场应是「我是其宗主」");
        assertEquals(DiplomacyPanelModel.StanceLabel.MY_VASSAL, row(snapshot, world.bing()).stance(),
                "丙是甲的附庸，立场应是「我是其宗主」");

        DiplomacyPanelModel.TargetRow wu = row(snapshot, world.wu());
        assertEquals(DiplomacyPanelModel.StanceLabel.NEUTRAL, wu.stance(),
                "戊与甲不战不和，立场应是中立");
        assertTrue(wu.blocked(), "戊已是己的附庸，行上要标出来");
        assertEquals(world.ji(), wu.blockedByPolityId(), "标记里的宗主应该是己");
        assertTrue(wu.blockedByName().contains("己国"), "标记要带宗主名字，实际：" + wu.blockedByName());

        // 己自己是独立国、且是别人的宗主 —— 对甲是中立，但没「已被附庸」标记。
        DiplomacyPanelModel.TargetRow ji = row(snapshot, world.ji());
        assertEquals(DiplomacyPanelModel.StanceLabel.NEUTRAL, ji.stance(), "己与甲不战不和，立场应是中立");
        assertFalse(ji.blocked(), "己不是任何国的附庸，不该有「已被附庸」标记");

        // 每行都要带兵力与城数，玩家不用点进去才知道对方多大。
        for (DiplomacyPanelModel.TargetRow target : snapshot.targets()) {
            assertEquals(1, target.cities(), "每个目标各一座城，实际：" + target);
            assertEquals(world.sim().polity(target.polityId()).totalTroops(), target.troops(),
                    "目标行要带兵力，实际：" + target);
        }
    }

    // ---------------------------------------------------------------- 4 联盟 / 停战不再被 3 行卡死

    @Test
    void allianceAndTruceRowsGoPastThree() {
        World world = world();
        DiplomacyPanelModel.Snapshot snapshot = DiplomacyPanelModel.of(world.sim(), world.jia());

        assertEquals(4, snapshot.alliances().size(), "甲身上应该有 4 个联盟，实际：" + snapshot.alliances());
        assertEquals(4, snapshot.truces().size(), "甲身上应该有 4 段停战，实际：" + snapshot.truces());
        assertTrue(snapshot.visibleAlliances() > 3,
                "联盟行数必须 > 3（改前是 3 行硬上限），实际：" + snapshot.visibleAlliances());
        assertTrue(snapshot.truces().size() > 3,
                "停战行数必须 > 3（改前是 3 行硬上限），实际：" + snapshot.truces().size());

        for (DiplomacyPanelModel.AllianceRow alliance : snapshot.alliances()) {
            assertTrue(alliance.members().size() >= 2, "联盟至少两个成员，实际：" + alliance);
            assertTrue(alliance.members().get(0).contains("国"), "成员名是人话，实际：" + alliance.members());
        }
        for (DiplomacyPanelModel.TruceRow truce : snapshot.truces()) {
            assertTrue(truce.untilDay() > world.sim().day(), "停战到期日要晚于当前天数，实际：" + truce);
        }
    }

    /** 甲还没王国 / 没进对局时，模型给全空快照，界面照常显示「暂无 / 独立」。 */
    @Test
    void noPolityGivesEmptySnapshot() {
        World world = world();
        DiplomacyPanelModel.Snapshot snapshot = DiplomacyPanelModel.of(world.sim(), 0);
        assertTrue(snapshot.vassals().isEmpty(), "没有王国就没有附庸");
        assertTrue(snapshot.targets().isEmpty(), "没有王国就没有目标行");
        assertTrue(snapshot.independent(), "没有王国按独立处理");
    }

    private static DiplomacyPanelModel.TargetRow row(DiplomacyPanelModel.Snapshot snapshot, int polityId) {
        for (DiplomacyPanelModel.TargetRow row : snapshot.targets()) {
            if (row.polityId() == polityId) {
                return row;
            }
        }
        throw new AssertionError("目标列表里没有王国 #" + polityId + "，实际：" + snapshot.targets());
    }
}
