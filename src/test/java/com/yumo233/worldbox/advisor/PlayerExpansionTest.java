package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

class PlayerExpansionTest {
    @Test
    void recognizesPlainOrdersAndLeavesConsultationAndLocalWorkAlone() {
        for (String words : List.of("我要扩张城市", "军师，帮我开一座新城吧！", "占肥沃土地", "去占一块肥沃的地",
                "你帮我把最近的肥沃土弟给占了然后在上面开垦", "找块肥沃的地建座新城", "派人出去再建一座城",
                "从母城开新城，选一块肥沃的土地", "找块肥沃的地开新城", "开新城，按实际回执告诉我")) {
            assertTrue(PlayerExpansion.matches(words), words);
        }
        for (String words : List.of("能不能开新城", "要不要去占肥沃的地？", "这块地适合建城吗",
                "不要开新城", "从母城不要占肥沃土地", "先看看哪里适合建城", "明天开新城",
                "先做计划，开新城", "在这儿开垦", "就地开垦肥沃的地", "让居民砍树",
                "派人去狩猎", "攻占敌国的城", "改成扩张", "只找一块肥沃的地")) {
            assertFalse(PlayerExpansion.matches(words), words);
        }
    }

    @Test
    void defendPolicyAllowsExplicitDispatchWithoutChangingPolicy() {
        SandboxSim sim = world(SimTerrain.allLand());
        City mother = sim.cities().iterator().next();
        int population = mother.population;
        int food = mother.food;
        int troops = mother.troops;
        assertFalse(sim.orderCityExpansion(mother.id).success());

        String reply = PlayerExpansion.run(sim, mother.polityId, "军师，帮我开个新城", 0);

        assertTrue(reply.contains("开拓队已出发"), reply);
        assertEquals(CityPolicy.DEFEND, mother.policy);
        assertEquals(1, sim.cities().size());
        assertTrue(mother.population < population);
        assertTrue(mother.food < food);
        assertTrue(mother.troops < troops);
        assertEquals(1, sim.armies().size());
        var army = sim.armies().iterator().next();
        assertTrue(army.settling);
        var mission = sim.missions(mother.polityId).getFirst();
        assertEquals(Mission.Type.EXPANSION, mission.type());
        assertEquals(Mission.State.EN_ROUTE, mission.state());
        assertEquals(army.id, mission.armyId());
        var duplicate = assertThrows(IllegalArgumentException.class,
                () -> PlayerExpansion.run(sim, mother.polityId, "再开一座新城", 0));
        assertTrue(duplicate.getMessage().contains("已有开拓队在路上"));
        assertEquals(1, sim.armies().size());
    }

    @Test
    void fertileGoalChecksPhysicalFarmlandAndAvoidsProtectedSites() {
        SandboxSim sim = world(new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return true; }
            @Override public double foodYield(int x, int z) {
                if (x == 208 && z == 128) return 4;
                if (x == 128 && z == 208) return 3;
                if (x == 128 && z == 48) return 2;
                return 1;
            }
        });
        City mother = sim.cities().iterator().next();
        int rival = sim.foundPolity("邻国", 0xFFFF0000);
        sim.foundCityForce(rival, 208, 128, 50, "邻城");
        sim.setHomesteadCheck((x, z, population) -> x == 128 && z == 48 && population > 0);

        String reply = PlayerExpansion.run(sim, mother.polityId, "占一块肥沃的土地", mother.id);

        var mission = sim.missions(mother.polityId).getFirst();
        assertEquals(128, mission.x());
        assertEquals(48, mission.z());
        assertTrue(reply.contains("（128，48）"), reply);
    }

    @Test
    void choosesTheNearestReachableFertileSite() {
        SandboxSim sim = world(new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return true; }
            @Override public double foodYield(int x, int z) {
                if (x == 188 && z == 128) return 1.2;
                if (x == 208 && z == 128) return 1.5;
                return 1;
            }
        });
        City mother = sim.cities().iterator().next();

        PlayerExpansion.run(sim, mother.polityId, "你帮我把最近的肥沃土弟给占了然后在上面开垦", 0);

        var mission = sim.missions(mother.polityId).getFirst();
        assertEquals(188, mission.x());
        assertEquals(128, mission.z());
    }

    @Test
    void rejectsUnreachableFarmlandWithoutFallingBackToOrdinaryLand() {
        SandboxSim sim = world(new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return x != 160; }
            @Override public double foodYield(int x, int z) { return x > 160 ? 2 : 1; }
        });
        City mother = sim.cities().iterator().next();
        int food = mother.food;

        var failure = assertThrows(IllegalArgumentException.class,
                () -> PlayerExpansion.run(sim, mother.polityId, "占肥沃土地", 0));

        assertTrue(failure.getMessage().contains("肥沃土地"));
        assertEquals(food, mother.food);
        assertTrue(sim.armies().isEmpty());
        assertTrue(sim.missions(mother.polityId).isEmpty());
    }

    @Test
    void preservesOwnershipFoodAndGarrisonRequirements() {
        SandboxSim sim = world(SimTerrain.allLand());
        City mother = sim.cities().iterator().next();
        int rival = sim.foundPolity("邻国", 0xFFFF0000);
        int foreignCity = sim.foundCityForce(rival, 208, 128, 50, "邻城");

        var ownership = assertThrows(IllegalArgumentException.class,
                () -> PlayerExpansion.run(sim, mother.polityId, "从邻城开新城", 0));
        assertTrue(ownership.getMessage().contains("本国城市"));
        assertFalse(sim.orderPlayerExpansion(mother.polityId, foreignCity, false).success());

        mother.food = -5;
        var food = assertThrows(IllegalArgumentException.class,
                () -> PlayerExpansion.run(sim, mother.polityId, "开新城", 0));
        assertTrue(food.getMessage().contains("库存 0，还差 "));
        assertFalse(food.getMessage().contains("-5"));

        mother.food = 1000;
        mother.troops = 0;
        var garrison = assertThrows(IllegalArgumentException.class,
                () -> PlayerExpansion.run(sim, mother.polityId, "开新城", 0));
        assertTrue(garrison.getMessage().contains("留守"));
        assertTrue(sim.armies().isEmpty());
        assertTrue(sim.missions(mother.polityId).isEmpty());
    }

    @Test void everydayWordsDoNotBecomePartOfTheCityName() {
        for (String order : List.of("从咱们首都挑一批人出去建座新城吧。", "就从「Dev的城」派一批人出去建新城吧。",
                "我选Dev的城，让那里的居民出去建一座新城。")) {
            var sim = world(SimTerrain.allLand());
            var home = sim.cities().iterator().next();
            home.name = "Dev的城";
            assertEquals(PlayerGoals.EXPAND, PlayerGoals.parse(order), order);
            assertTrue(PlayerExpansion.run(sim, home.polityId, order, 0).contains("开拓队已出发"), order);
            assertEquals(CityPolicy.DEFEND, home.policy);
        }
    }

    @Test void locationOrdersUseColonistsAndNeverSendGuardsInstead() {
        for (String words : List.of("让母城派一批人去地图上（200，128）那儿建座新城吧。",
                "我选母城，让那里的居民到地图上横着二百、竖着一百二十八的地方建一座新城。")) {
            var sim = world(SimTerrain.allLand());
            var mother = sim.cities().iterator().next();
            assertEquals(PlayerGoals.EXPAND, PlayerGoals.parse(words), words);
            int pop = mother.population;
            String report = PlayerExpansion.run(sim, mother.polityId, words, 0);
            assertTrue(report.contains("开拓队已出发"), report);
            assertTrue(mother.population < pop);
            assertEquals(1, sim.armies().size());
            for (int i = 0; i < 30 && sim.cities().size() == 1; i++) sim.tick();
            assertEquals(2, sim.cities().size());
            assertEquals(CityPolicy.DEFEND, mother.policy);
        }
        var sim = world(SimTerrain.allLand());
        var home = sim.cities().iterator().next();
        var failed = assertThrows(IllegalArgumentException.class, () -> PlayerExpansion.run(sim, home.polityId,
                "那就让母城派一批人去地图上（135，128）那儿建座新城吧。", 0));
        assertTrue(failed.getMessage().contains("可改在"), failed.getMessage());
        assertTrue(sim.armies().isEmpty());
        assertEquals(20, home.troops);
        assertEquals(200, home.population);
        assertEquals(1000, home.food);
    }

    private static SandboxSim world(SimTerrain terrain) {
        SandboxSim sim = new SandboxSim(20261206L, 256, terrain);
        int polity = sim.foundPolity("本国", 0xFF00FF00);
        int id = sim.foundCityForce(polity, 128, 128, 200, "母城");
        sim.setSettleMinDistance(60);
        sim.setCityPolicy(id, CityPolicy.DEFEND);
        City mother = sim.city(id);
        mother.troops = 20;
        mother.food = 1000;
        return sim;
    }
}
