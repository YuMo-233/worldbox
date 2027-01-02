package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("living_nature")
@PrefixGameTestTemplate(false)
public final class LivingHerdGameTest {
    private static final int SIZE = 512;
    private static final int CENTER = SIZE / 2;
    private static final double YARD = CENTER + 4.5;
    private static final long YEAR = SimRules.DAYS_PER_YEAR;

    private LivingHerdGameTest() {}

    @GameTest(template = "empty", batch = "living_nature_herd")
    public static void winter_feed_uses_city_food_and_prevents_starvation(GameTestHelper helper) {
        Pasture stocked = winterPen(100);
        Pasture empty = winterPen(0);
        float fullHealth = CreatureSpecies.SHEEP.maxHealth();
        for (long day = YEAR - 3; day < YEAR; day++) {
            settle(stocked.sim(), day);
            settle(empty.sim(), day);
        }
        helper.assertTrue(stocked.sim().creatures().count() == 2 && empty.sim().creatures().count() == 2,
                "三天后两组都应保留原来的两只羊");
        helper.assertTrue(stocked.city().food == 94 && stocked.first().health == fullHealth
                        && stocked.second().health == fullHealth, "冬季饲喂两只羊三天应实际消耗六份储粮");
        helper.assertTrue(empty.city().food == 0 && empty.first().health == fullHealth - 3
                        && empty.second().health == fullHealth - 3, "缺草且缺粮时，两只羊冬季都应逐日失去健康");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "living_nature_herd")
    public static void a_fed_herd_breeds_in_spring_after_winter(GameTestHelper helper) {
        SandboxSim sim = new SandboxSim(28, SIZE);
        City city = village(sim, 100);
        addSheep(sim, city, 0);
        addSheep(sim, city, 1);

        settle(sim, YEAR - 8);
        helper.assertTrue(sim.creatures().count() == 2 && city.food == 100, "冬季草场可维持亲本，牧群不产羔");
        settle(sim, YEAR);
        helper.assertTrue(sim.creatures().count() == 3, "次年开春应实际产羔");
        helper.assertTrue(sim.creatures().all().stream().anyMatch(sheep -> sheep.species == CreatureSpecies.SHEEP
                        && sheep.bornDay == YEAR && sheep.herdCityId == city.id), "新羔羊应加入原城牧群");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "living_nature_herd")
    public static void autumn_harvest_preserves_breeding_stock(GameTestHelper helper) {
        SandboxSim sim = new SandboxSim(28, SIZE);
        City city = village(sim, 100);
        for (int index = 0; index < 4; index++) addSheep(sim, city, index);

        long autumn = YEAR / 2;
        settle(sim, autumn - 1);
        helper.assertTrue(sim.creatures().count() == 4 && city.food == 100, "上个季节的最后一天应维持四只羊和库存");
        settle(sim, autumn);
        helper.assertTrue(sim.creatures().count() == 3 && city.food == 101, "秋季日结应实际减一只羊并入库一份粮");
        settle(sim, autumn + 3);
        helper.assertTrue(sim.creatures().count() == 3 && city.food == 101, "下一次秋收应保留三只种羊，无新增产出");
        helper.succeed();
    }

    private static Pasture winterPen(int food) {
        SimTerrain barren = new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return true; }
            @Override public double pastureYield(int x, int z) { return 0; }
        };
        SandboxSim sim = new SandboxSim(28, SIZE, barren);
        City city = village(sim, food);
        return new Pasture(sim, city, addSheep(sim, city, 0), addSheep(sim, city, 1));
    }

    private static City village(SandboxSim sim, int food) {
        sim.creatures().configure(64, 1, 0, false, 30, 60);
        int owner = sim.foundPolity("河谷", 0xFF00BB22);
        City city = sim.city(sim.foundCityForce(owner, CENTER, CENTER, 20, "羊场"));
        city.food = food;
        var keeper = sim.residentsOf(city.id).stream()
                .filter(resident -> resident.duty == ResidentDuty.CITIZEN && !resident.childAt(sim.day()))
                .findFirst().orElseThrow();
        if (!sim.nearby().moveUnobservedResident(city, keeper, YARD, 65, YARD, ResidentActivity.RESTING)) {
            throw new IllegalStateException("牧人应在牧场就位");
        }
        return city;
    }

    private static Creature addSheep(SandboxSim sim, City city, int offset) {
        Creature sheep = sim.creatures().add(CreatureSpecies.SHEEP, YARD + offset, YARD);
        sheep.herdCityId = city.id;
        return sheep;
    }

    private static void settle(SandboxSim sim, long day) {
        sim.state.day = day;
        sim.creatures().tick(sim, day);
    }

    private record Pasture(SandboxSim sim, City city, Creature first, Creature second) {}
}
