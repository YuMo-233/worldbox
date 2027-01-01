package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class PolicyReceiptTest {
    private final SandboxSim sim = new SandboxSim(7L, 256);
    private final UUID player = new UUID(0, 71);
    private final int owner = sim.foundPolity("我方", 0xFF33AA33);
    private final int cityId = sim.foundCityForce(owner, 40, 40, 600, "王城");

    @Test
    void confirmedOrderReceiptsReadTheNewPolicyAndActualGarrison() {
        sim.bindPlayerPolity(player.toString(), owner);
        var muster = confirm(prepare(CityPolicy.MUSTER));
        assertEquals(new PolicyReceipt(cityId, CityPolicy.MUSTER, 90), PolicyReceipt.parse(muster.message()));
        assertEquals(CityPolicy.MUSTER, sim.city(cityId).policy);
        assertEquals(90, sim.city(cityId).troops);

        var defend = prepare(CityPolicy.DEFEND);
        int destination = sim.foundCityForce(owner, 90, 90, 100, "关城");
        int army = sim.spawnArmy(cityId, 20);
        sim.orderArmy(army, destination);
        assertEquals(70, sim.city(cityId).troops);

        var result = confirm(defend);
        assertEquals(new PolicyReceipt(cityId, CityPolicy.DEFEND, 52), PolicyReceipt.parse(result.message()));
        assertEquals(CityPolicy.DEFEND, sim.city(cityId).policy);
        assertEquals(52, sim.city(cityId).troops);
        assertEquals(20, sim.army(army).strength);
        assertTrue(sim.army(army).marching);
    }

    @Test
    void staleConfirmationChecksPolicyOwnerPositionAndCityIdentity() {
        var city = sim.city(cityId);
        int other = sim.foundPolity("他国", 0xFFAA3333);

        var changedPolicy = prepare(CityPolicy.DEFEND);
        sim.setCityPolicy(cityId, CityPolicy.MUSTER);
        reject(changedPolicy);

        var changedOwner = prepare(CityPolicy.DEFEND);
        city.polityId = other;
        reject(changedOwner);
        city.polityId = owner;

        var changedPosition = prepare(CityPolicy.DEFEND);
        city.z++;
        reject(changedPosition);
        city.z--;

        var replacedCity = prepare(CityPolicy.DEFEND);
        sim.resetToEmpty();
        assertEquals(owner, sim.foundPolity("我方", 0xFF33AA33));
        assertEquals(cityId, sim.foundCityForce(owner, 40, 40, 600, "王城"));
        sim.setCityPolicy(cityId, CityPolicy.MUSTER);
        reject(replacedCity);
    }

    @Test
    void legacyImmediateConditionsWorkAndDeferredAndBatchKeepTheirMessages() {
        var immediate = AiActionService.apply(sim, owner, new AiActionPayload(1, AiActionService.KIND_SET_CITY_POLICY,
                List.of("muster", Integer.toString(cityId), "when:0:0", AiActionService.CONFIRMED)));
        assertTrue(immediate.ok(), immediate.message());
        assertEquals(new PolicyReceipt(cityId, CityPolicy.MUSTER, 90), PolicyReceipt.parse(immediate.message()));

        sim.bindPlayerPolity(player.toString(), owner);
        var deferred = new PendingOrders.Order(player, owner, AiActionService.KIND_SET_CITY_POLICY,
                List.of("defend", Integer.toString(cityId)), 2, 0, 0, 62, "守城", true, null, null);
        var result = AiActionService.executePending(sim, deferred);
        assertTrue(result.ok(), result.message());
        assertEquals("已把 1 座城改成守城：#" + cityId, result.message());
        assertNull(PolicyReceipt.parse(result.message()));
        assertEquals(CityPolicy.DEFEND, sim.city(cityId).policy);

        int second = sim.foundCityForce(owner, 80, 80, 600, "分城");
        var batch = AiActionService.apply(sim, owner, new AiActionPayload(2, AiActionService.KIND_SET_CITY_POLICY,
                List.of("expand", Integer.toString(cityId), Integer.toString(second), AiActionService.CONFIRMED)));
        assertTrue(batch.ok(), batch.message());
        assertEquals("已把 2 座城改成扩张：#" + cityId + " #" + second, batch.message());
        assertNull(PolicyReceipt.parse(batch.message()));
    }

    @Test
    void onlyCompleteRawMessagesWithOneCityNumberParse() {
        String valid = "已将城 #21 的城策改为守城，当前驻军 0 人。";
        assertEquals(new PolicyReceipt(21, CityPolicy.DEFEND, 0), PolicyReceipt.parse(valid));
        assertNull(PolicyReceipt.parse(null));
        for (String malformed : List.of("回执 #21，" + valid, valid + "\n", valid + " 城 #2",
                valid.replace("#21", "#2 #1"), valid.replace("#21", "#0"), valid.replace("#21", "#2147483648"),
                valid.replace("守城", "DEFEND"), valid.replace("守城", ""), valid.replace(" 0 ", " -1 "),
                valid.replace(" 0 ", " 2147483648 "), "已将城 #21 的城策改为守城。", "当前驻军 0 人。")) {
            assertNull(PolicyReceipt.parse(malformed), malformed);
        }
    }

    private record Prepared(OrderGuard guard, String token) {}

    private Prepared prepare(CityPolicy newPolicy) {
        var guard = new OrderGuard();
        var order = new AiActionPayload(1, AiActionService.KIND_SET_CITY_POLICY,
                List.of(newPolicy.id(), Integer.toString(cityId)));
        var ticket = guard.prepare(order, 10, AiActionService.orderWitness(sim, owner, 1, order));
        assertTrue(ticket.ok(), ticket.message());
        return new Prepared(guard, ticket.message());
    }

    private AiActionResultPayload confirm(Prepared prepared) {
        var result = prepared.guard().confirm(2, prepared.token(), 11, order -> {
            var args = new ArrayList<>(order.args());
            args.add(AiActionService.CONFIRMED);
            return AiActionService.apply(sim, owner, player, new AiActionPayload(order.actionId(), order.kind(), args));
        });
        assertTrue(result.ok(), result.message());
        assertEquals(2, result.actionId());
        return result;
    }

    private static void reject(Prepared prepared) {
        var result = prepared.guard().confirm(2, prepared.token(), 11, order -> fail("目标变化后不得执行"));
        assertFalse(result.ok());
        assertTrue(result.message().contains("目标已有变化"), result.message());
    }
}
