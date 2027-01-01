package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sim.Mission;
import org.junit.jupiter.api.Test;

class ColonyPreviewTest {
    @Test
    void accountsForDepartureAndLatestActiveFloorAtTheFoodThreshold() {
        List<Mission> missions = List.of(
                floor(1, 1, 2, Mission.State.ACTIVE, 10),
                floor(2, 1, 2, Mission.State.ACTIVE, 7),
                floor(3, 1, 2, Mission.State.PAUSED, 20),
                floor(4, 3, 2, Mission.State.ACTIVE, 20),
                floor(5, 1, 3, Mission.State.ACTIVE, 20));
        String result = ColonyPreview.describe(snapshot(101, 247, 11, "muster", List.of()), 1, 2, missions);

        assertTrue(result.contains("当前城策为征兵"), result);
        assertTrue(result.contains("迁出 15 人，母城账面余 86 人，携粮 75，派出护卫 5 人"), result);
        assertTrue(result.contains("扣除护卫后账面最多留 6 人"), result);
        assertTrue(result.contains("粮库至少 247（含母城留粮 172），当前 247"), result);
        assertTrue(result.contains("守军下限 7 人（含生效委托），派遣前至少需 12 名驻军。驻军还差 1 人"), result);
        assertTrue(result.contains("待勘察：实际出发城、落点、陆路和供给距离"), result);
    }

    @Test
    void reportsAllKnownShortfallsAndOccupiedArmySlot() {
        ArmyInfo army = new ArmyInfo(1, 1, 2, 66, 64, 5, 0, true);
        String result = ColonyPreview.describe(snapshot(49, 118, 7, "defend", List.of(army)), 1, 2, List.of());

        assertTrue(result.contains("守军下限 3 人"), result);
        assertTrue(result.contains("可直接下令开新城"), result);
        assertTrue(result.contains("人口还差 1 人、粮食还差 1、驻军还差 1 人、母城在外军队名额已满"), result);
    }

    @Test
    void requiresAnOwnedCityAndMarksUnloadedMissionFloor() {
        SimSnapshot snapshot = snapshot(101, 247, 8, "expand", List.of());
        assertEquals("请选择本国现有城市作为预览对象。", ColonyPreview.describe(snapshot, 2, 2, List.of()));
        assertEquals("请选择本国现有城市作为预览对象。", ColonyPreview.describe(snapshot, 1, 99, List.of()));
        assertTrue(ColonyPreview.describe(snapshot, 1, 2, null).contains("委托留守下限待核"));
        assertTrue(ColonyPreview.describe(snapshot, 1, 2, List.of()).contains("快照所列门槛已满足"));
    }

    private static Mission floor(int id, int polityId, int cityId, Mission.State state, int troops) {
        return new Mission(id, polityId, Mission.Type.GARRISON_FLOOR, state, cityId, 0, 0, troops, 0, id, "");
    }

    private static SimSnapshot snapshot(int population, int food, int troops, String policy, List<ArmyInfo> armies) {
        CityInfo city = new CityInfo(2, 1, "南城", 64, 64, population, food, troops, 70, 0, 2, 0, 16, policy);
        return new SimSnapshot(1, 1, 512, 0, SimSnapshot.SELECT_CITY, city.id(),
                true, true, true, true, List.of(), List.of(city), armies);
    }
}
