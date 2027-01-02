package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.gametest.SandboxLevelFixture;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class ResidentInjuryGameTest {

    @GameTest(template = "empty", batch = "resident_injury", timeoutTicks = 120)
    public static void fractional_injury_survives_recycling_and_zero_health_never_respawns(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        helper.assertTrue(level != null, "沙盘维度已准备");
        int center = 256 + 9;
        int chunk = center >> 4;
        boolean forced = level.setChunkForced(chunk, chunk, true);
        try {
            level.getChunk(chunk, chunk);
            var sim = new SandboxSim(71, 512);
            int polity = sim.foundPolity("伤员试验国", 0xff884433);
            City city = sim.city(sim.foundCityForce(polity, center, center, 20, "伤员试验城"));
            Resident person = sim.residentsOf(city.id).getFirst();
            person.hazardHealth = SimHazardRules.RESIDENT_ENV_HEALTH * 0.31875f;
            person.duty = ResidentDuty.SOLDIER;
            city.troops = 2;

            var body = makeBody(level, city, person);
            float expectedHealth = person.hazardHealth / SimHazardRules.RESIDENT_ENV_HEALTH * body.getMaxHealth();
            try {
                helper.assertTrue(ResidentEntityService.addSpawn(level, sim, person, body), "远景伤员进入近景");
                helper.assertTrue(sim.nearby().residentEntityId(person.id) == body.getId(), "近景真身持有名册所有权");
                helper.assertTrue(Math.abs(body.getHealth() - expectedHealth) < 0.0001f, "近景继承远景剩余血量");
                helper.assertTrue(body.hurt(level.damageSources().generic(), 0.75f), "真身收到原版小数伤害");
                helper.assertTrue(body.getHealth() > 0.0f && body.getHealth() < expectedHealth, "真身受伤后仍存活");
                expectedHealth = body.getHealth();
            } finally {
                body.discard();
            }
            helper.assertTrue(body.isRemoved() && !body.hasOwner() && !sim.nearby().hasResident(person.id),
                    "伤员退场后让出近景所有权");
            helper.assertTrue(sim.resident(person.id) == person && city.troops == 2, "活伤员退场保留名册和驻军");

            for (int i = 0; i < 4; i++) {
                var returned = makeBody(level, city, person);
                boolean last = i == 3;
                try {
                    helper.assertTrue(ResidentEntityService.addSpawn(level, sim, person, returned), "伤员能再次进入近景");
                    helper.assertTrue(sim.nearby().residentEntityId(person.id) == returned.getId(), "返场真身接管近景所有权");
                    helper.assertTrue(returned.getHealth() == expectedHealth, "反复切换精确保留原版剩余血量");
                    if (last) returned.setHealth(0.0f);
                } finally {
                    returned.discard();
                }
                helper.assertTrue(returned.isRemoved() && !returned.hasOwner() && !sim.nearby().hasResident(person.id),
                        "每次退场都释放近景所有权");
                if (last) {
                    helper.assertTrue(sim.resident(person.id) == null && person.hazardHealth == 0.0f && city.troops == 1,
                            "零血真身退场清除名册并扣一份驻军");
                    returned.discard();
                    helper.assertTrue(city.troops == 1, "重复移除零血真身不会再扣驻军");
                } else {
                    helper.assertTrue(sim.resident(person.id) == person && city.troops == 2, "活伤员每次退场都保留名册和驻军");
                }
            }
            var retry = makeBody(level, city, person);
            try {
                helper.assertTrue(!ResidentEntityService.addSpawn(level, sim, person, retry) && city.troops == 1,
                        "再次切回近景也不会复活或再扣驻军");
                helper.assertTrue(!retry.hasOwner() && !sim.nearby().hasResident(person.id), "拒绝复活后近景保持空闲");
            } finally {
                retry.discard();
            }
            var zero = sim.residentsOf(city.id).getFirst();
            zero.hazardHealth = 0.0f;
            var fromZero = makeBody(level, city, zero);
            try {
                helper.assertTrue(!ResidentEntityService.addSpawn(level, sim, zero, fromZero), "名册零血也不能激活成真身");
                helper.assertTrue(!fromZero.hasOwner() && !sim.nearby().hasResident(zero.id) && city.troops == 1,
                        "拒绝零血名册后没有真身占位或扣减驻军");
            } finally {
                fromZero.discard();
            }
        } finally {
            if (forced) level.setChunkForced(chunk, chunk, false);
        }
        helper.succeed();
    }

    private static HumanResident makeBody(ServerLevel level, City city, Resident person) {
        var body = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        body.setResidentId(person.id);
        body.setCityId(city.id);
        body.setDuty(person.duty);
        body.setPos(city.x + 0.5, 155, city.z + 0.5);
        return body;
    }
}
