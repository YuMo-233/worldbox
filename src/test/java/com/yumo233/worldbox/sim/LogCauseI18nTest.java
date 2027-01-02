package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Item 372：生物死亡事件的物种和死因交给客户端翻译。 */
class LogCauseI18nTest {
    private static final Path LANG = Path.of("src/main/resources/assets/worldbox/lang");
    private static final String[] KEYS = {
        "worldbox.log.cause.eaten_by.sheep",
        "worldbox.log.cause.eaten_by.wolf",
        "worldbox.log.cause.eaten_by.bandit",
        "worldbox.log.cause.eaten_by.boar",
        "worldbox.log.cause.soldier",
        "worldbox.log.cause.garrison",
        "worldbox.log.cause.debug",
        "worldbox.log.cause.hunted",
        "worldbox.log.cause.world",
        "worldbox.log.cause.starvation",
        "worldbox.log.cause.swarm_end"
    };

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    @Test
    void 死因语言键中英两套都有() throws IOException {
        for (String file : new String[] {"zh_cn.json", "en_us.json"}) {
            JsonObject strings = JsonParser.parseString(read(LANG.resolve(file))).getAsJsonObject();
            for (String key : KEYS) {
                assertTranslation(strings, file, key);
            }
            for (SimHazardRules.Kind hazard : SimHazardRules.Kind.values()) {
                if (hazard != SimHazardRules.Kind.SAFE) {
                    assertTranslation(strings, file, "worldbox.log.cause." + hazard.id());
                }
            }
        }
    }

    private static void assertTranslation(JsonObject strings, String file, String key) {
        assertTrue(strings.has(key) && strings.get(key).isJsonPrimitive()
                && strings.getAsJsonPrimitive(key).isString() && !strings.get(key).getAsString().isBlank(),
                file + " 缺少翻译 " + key);
    }

    @Test
    void 捕食事件使用捕食者对应的死因键() {
        for (CreatureSpecies predator : List.of(CreatureSpecies.WOLF, CreatureSpecies.BOAR)) {
            SandboxSim sim = new SandboxSim(41, 512, SimTerrain.allLand());
            var ledger = sim.creatures();
            Creature hunter = ledger.add(predator, 70, 70);
            Creature sheep = ledger.add(CreatureSpecies.SHEEP, 71, 70);
            hunter.state = CreatureState.HUNT;
            hunter.targetCreatureId = sheep.id;
            ledger.setHealth(sheep, 1);

            ledger.tick(sim, 0);

            assertNull(ledger.byId(sheep.id));
            assertDeath(sim, sheep, "worldbox.log.cause.eaten_by." + predator.key());
        }
    }

    @Test
    void 城市守兵贴身击杀强盗使用士兵死因键() {
        SandboxSim sim = new SandboxSim(41, 512, SimTerrain.allLand());
        int polityId = sim.foundPolity("试验国", 0xff123456);
        int cityId = sim.foundCityForce(polityId, 100, 100, 40, "试验城");
        City city = sim.city(cityId);
        sim.syncResidentDuties();
        Resident soldier = sim.residentsOf(city.id).stream()
                .filter(resident -> resident.duty == ResidentDuty.SOLDIER).findFirst().orElseThrow();
        assertTrue(sim.nearby().moveUnobservedResident(city, soldier, 105, 64, 100, ResidentActivity.RESTING));
        var ledger = sim.creatures();
        assertNotNull(ledger.startRaid(sim, city.id, 1));
        Creature bandit = ledger.all().getFirst();
        assertEquals(CreatureSpecies.BANDIT, bandit.species);
        bandit.x = 105;
        bandit.z = 100;
        ledger.setHealth(bandit, SimRules.CREATURE_HIT_DAMAGE);

        ledger.tick(sim, 0);

        assertNull(ledger.byId(bandit.id));
        assertDeath(sim, bandit, "worldbox.log.cause.soldier");
    }

    @ParameterizedTest
    @EnumSource(value = SimHazardRules.Kind.class, names = "SAFE", mode = EnumSource.Mode.EXCLUDE)
    void 远景生物的灾害死亡使用对应的死因键(SimHazardRules.Kind hazard) {
        SandboxSim sim = new SandboxSim(41, 512, SimTerrain.allLand(), (x, z) -> hazard);
        var ledger = sim.creatures();
        Creature sheep = ledger.add(CreatureSpecies.SHEEP, 100, 100);
        ledger.setHealth(sheep, 1);

        ledger.tick(sim, 0);

        assertNull(ledger.byId(sheep.id));
        assertDeath(sim, sheep, "worldbox.log.cause." + hazard.id());
    }

    private static void assertDeath(SandboxSim sim, Creature creature, String causeKey) {
        List<SimEvent> deaths = sim.recentEvents(20).stream()
                .filter(event -> event.kind() == SimEventKind.CREATURE_KILLED).toList();
        assertEquals(1, deaths.size(), "一次击杀只应生成一条死亡事件");
        SimEvent death = deaths.getFirst();
        assertEquals(SimEvent.KEY_CREATURE_KILLED, death.messageKey());
        assertArrayEquals(new Object[] {"worldbox.species." + creature.species.key(), causeKey}, death.params());
    }

    @Test
    void 调试指令使用死因键() throws IOException {
        String commands = read(Path.of("src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java"));
        assertTrue(commands.contains("worldbox.log.cause.debug"), "调试击杀没走语言键");
    }
}
