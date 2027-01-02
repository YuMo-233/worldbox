package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.gametest.SandboxLevelFixture;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimHost;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class ResidentDefenseGameTest {
    @GameTest(template = "empty", batch = "resident_defense_death", timeoutTicks = 120)
    public static void native_hit_books_only_the_claimed_guard_once(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        ServerLevel level = SandboxLevelFixture.get(server);
        helper.assertTrue(level != null, "沙盘维度已准备");
        var sim = SimHost.startEmpty(server);
        helper.assertTrue(sim != null, "模拟名册已准备");
        int center = 256 + 5;
        int chunk = center >> 4;
        boolean forced = level.setChunkForced(chunk, chunk, true);

        try {
            level.getChunk(chunk, chunk);
            int polity = sim.foundPolity("守军试验国", 0xff884433);
            City city = sim.city(sim.foundCityForce(polity, center, center, 20, "守军试验城"));
            Resident person = sim.residentsOf(city.id).getFirst();
            person.duty = ResidentDuty.SOLDIER;
            city.troops = 2;
            int before = sim.residentCount();
            var book = ResidentDeaths.get(server);
            var earlier = book.get(person.id);

            var guard = makeGuard(level, city, person, center + 0.5);
            var duplicate = makeGuard(level, city, person, center + 2.5);
            var attacker = EntityType.HUSK.create(level);
            helper.assertTrue(attacker != null, "尸壳已创建");
            attacker.setPos(center + 1.5, 155, center + 0.5);
            try {
                helper.assertTrue(level.addFreshEntity(guard) && level.addFreshEntity(duplicate)
                        && level.addFreshEntity(attacker), "对战真身均在场");
                var nearby = sim.nearby();
                int entityId = guard.getId();
                helper.assertTrue(nearby.trackResident(person, city, entityId, guard.getX(), guard.getY(), guard.getZ(), 0),
                        "守兵认领当前名册居民");
                guard.bindPosition(person, () -> true, () -> nearby.releaseResident(person.id, entityId));

                helper.assertTrue(attacker.doHurtTarget(duplicate) && duplicate.isDeadOrDying(), "尸壳真实打死同号副本");
                helper.assertTrue(sim.resident(person.id) == person && sim.residentCount() == before
                        && city.troops == 2 && book.get(person.id) == earlier, "同号副本不能改动名册、驻军或死因");

                helper.assertTrue(attacker.doHurtTarget(guard) && guard.isDeadOrDying(), "尸壳真实打死认领的守兵");
                helper.assertTrue(sim.resident(person.id) == null && sim.residentCount() == before - 1 && city.troops == 1,
                        "认领守兵只扣本人和一份驻军");
                var death = book.get(person.id);
                helper.assertTrue(death != null && "mob_attack".equals(death.cause())
                        && attacker.getName().getString().equals(death.killer()) && "SOLDIER".equals(death.duty()),
                        "从原版命中写入死因、凶手和驻军身份");
            } finally {
                guard.discard();
                duplicate.discard();
                attacker.discard();
            }
        } finally {
            if (forced) level.setChunkForced(chunk, chunk, false);
            SimHost.startEmpty(server);
        }
        helper.succeed();
    }

    private static HumanResident makeGuard(ServerLevel level, City city, Resident person, double x) {
        var body = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        body.setResidentId(person.id);
        body.setCityId(city.id);
        body.setDuty(person.duty);
        body.setPos(x, 155, city.z + 0.5);
        body.setHealth(1.0f);
        return body;
    }
}
