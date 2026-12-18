package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.DiplomacyOffice;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.SimSnapshot;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 快照里的联盟名必须是服务端 {@link Alliance#name} 的原文（v11）。
 * <p>为什么不拿政体名拼：联盟名可以单独改（{@code DiplomacyOffice#renameAlliance}），改完之后
 * 政体名和联盟名就是两回事。这几条用例钉死它 —— 名字从快照原样出来，改完名下一份快照立刻是新名字；
 * 盟色按联盟编号从 {@link AlliancePalette} 取，不跟着调用方传进来的值走。</p>
 *
 * <p>全部不碰 Minecraft：直接 {@code new SandboxSim} 跑，跟 {@link AllianceBonusCombatTest} 一个姿势。</p>
 */
class AllianceNameSnapshotTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 64;
    /**
     * 旧口径的盟色（改前直接抄发起国的王国色，这里是草绿）。
     *
     * <p>取值要点：**不能取联盟色板里的任何一个色** —— 取 {@code #2A6BFF} 的话，1 号盟的盟色
     * 正好也是它，「传进来的颜色没生效」这条断言就永远分不清是真的没生效，还是恰巧相等。</p>
     */
    private static final int REQUESTED_COLOR = 0xFF00A693;

    private static SandboxSim newSim() {
        return new SandboxSim(SEED, SIZE, SimTerrain.allLand());
    }

    /** 快照里的联盟名册（走 {@code SimSnapshot.from}，跟服务端发包是同一条路）。 */
    private static List<SimSnapshot.AllianceInfo> allianceTableOf(SandboxSim sim) {
        return SimSnapshot.from(sim.snapshot(), 0, 0, true, true, true, true).alliances();
    }

    /**
     * 快照里的盟色必须是 {@link AlliancePalette} 按联盟编号给的那个，不是调用时传进来的值。
     *
     * <p>改前这里直接抄发起国的王国色，所以「同一个国家拉起来的两个盟」生下来就同色（item 242 实测
     * 三个盟全是 {@code #00A693}）。现在颜色只由编号决定，传进来的 {@code REQUESTED_COLOR} 不生效。</p>
     */
    @Test
    void allianceNameAndColorComeFromTheServerAlliance() {
        SandboxSim sim = newSim();
        Alliance alliance = sim.diplomacy().formAlliance(1, 2, 3L, "甲乙同盟", REQUESTED_COLOR);

        List<SimSnapshot.AllianceInfo> table = allianceTableOf(sim);
        assertEquals(1, table.size(), "结了一个盟，快照里就该正好一条");
        assertEquals(new SimSnapshot.AllianceInfo(alliance.id, "甲乙同盟", AlliancePalette.colorOf(alliance.id)),
                table.get(0), "联盟名取服务端 Alliance 的真名，盟色按联盟编号取色板");
        assertEquals(AlliancePalette.colorOf(alliance.id), table.get(0).colorArgb(),
                "传进来的颜色不该再影响盟色（改前是抄某个王国的旗色）");
        assertNotEquals(REQUESTED_COLOR, table.get(0).colorArgb(),
                "调用方传的旧颜色值不该再被当成盟色用");
    }

    @Test
    void renamedAllianceShowsUpInTheNextSnapshot() {
        SandboxSim sim = newSim();
        Alliance alliance = sim.diplomacy().formAlliance(1, 2, 3L, "甲乙同盟", REQUESTED_COLOR);

        assertTrue(sim.diplomacy().renameAlliance(1, "改名后的联盟").ok(), "联盟成员改名应该成功");

        assertEquals(new SimSnapshot.AllianceInfo(alliance.id, "改名后的联盟", AlliancePalette.colorOf(alliance.id)),
                allianceTableOf(sim).get(0),
                "下一份快照必须带新名字（客户端拿政体名重算不出来，也不该一直挂旧名）");
}
}
