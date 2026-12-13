package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 快照里的联盟名必须是服务端 {@link Alliance#name} 的原文（v11）。
 *
 * <p>为什么不拿政体名拼：联盟名可以单独改（{@code DiplomacyOffice#renameAlliance}），改完之后
 * 政体名和联盟名就是两回事。这两条用例钉死它 —— 名字从快照原样出来，改完名下一份快照立刻是新名字。</p>
 *
 * <p>全部不碰 Minecraft：直接 {@code new SandboxSim} 跑，跟 {@link AllianceBonusCombatTest} 一个姿势。</p>
 */
class AllianceNameSnapshotTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 64;
    private static final int ALLY_COLOR = 0xFF2A6BFF;

    private static SandboxSim newSim() {
        return new SandboxSim(SEED, SIZE, SimTerrain.allLand());
    }

    /** 快照里的联盟名册（走 {@code SimSnapshot.from}，跟服务端发包是同一条路）。 */
    private static List<SimSnapshot.AllianceInfo> allianceTableOf(SandboxSim sim) {
        return SimSnapshot.from(sim.snapshot(), 0, 0, true, true, true, true).alliances();
    }

    @Test
    void allianceNameAndColorComeFromTheServerAlliance() {
        SandboxSim sim = newSim();
        Alliance alliance = sim.diplomacy().formAlliance(1, 2, 3L, "甲乙同盟", ALLY_COLOR);

        List<SimSnapshot.AllianceInfo> table = allianceTableOf(sim);
        assertEquals(1, table.size(), "结了一个盟，快照里就该正好一条");
        assertEquals(new SimSnapshot.AllianceInfo(alliance.id, "甲乙同盟", ALLY_COLOR), table.get(0),
                "联盟名与盟色都要取服务端 Alliance 的原值");
    }

    @Test
    void renamedAllianceShowsUpInTheNextSnapshot() {
        SandboxSim sim = newSim();
        Alliance alliance = sim.diplomacy().formAlliance(1, 2, 3L, "甲乙同盟", ALLY_COLOR);

        assertTrue(sim.diplomacy().renameAlliance(1, "改名后的联盟").ok(), "联盟成员改名应该成功");

        assertEquals(new SimSnapshot.AllianceInfo(alliance.id, "改名后的联盟", ALLY_COLOR),
                allianceTableOf(sim).get(0),
                "下一份快照必须带新名字（客户端拿政体名重算不出来，也不该一直挂旧名）");
    }
}
