package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

class FieldOrdersTest {
    @Test
    void explicitDispatchAndInquiryShareAPlanButOnlyTheOrderIsDirect() {
        var fixture = fixture();
        var direct = FieldOrders.resolve("从南城派两个人去 (68,64) 巡逻", fixture.snapshot(), fixture.self(), 0);
        assertTrue(direct.direct());
        assertEquals(AiActionService.KIND_FIELD_DISPATCH, direct.kind());
        assertEquals(List.of(Integer.toString(fixture.home()), "PATROL", "68", "64", "2"), direct.args());
        var question = FieldOrders.resolve("能不能从南城派两个人去 (68,64) 巡逻？", fixture.snapshot(), fixture.self(), 0);
        assertNull(FieldOrders.resolve("汇报林地城址的实际坐标和陆路", fixture.snapshot(), fixture.self(), 0));
        assertFalse(question.direct());
        assertEquals(direct.args(), question.args());
    }

    @Test
    void mapPointUsesSafeDefaultAndMineOccupationHasNoPlan() {
        var fixture = fixture();
        String build = "那就让南城派一批人去地图上（150，132）那儿建座新城吧。";
        assertNull(FieldOrders.resolve(build, fixture.snapshot(), fixture.self(), 0));
        assertNull(FieldOrders.at(build, fixture.snapshot(), fixture.self(), 0, 150, 132));
        assertFalse(FieldOrders.wantsPoint("派人去这里建一座新城"));
        assertTrue(FieldOrders.wantsPoint("派几个人去这片空地驻守"));
        var draft = FieldOrders.at("派几个人去这片空地驻守", fixture.snapshot(), fixture.self(), fixture.home(), 67, 64);
        assertEquals(List.of(Integer.toString(fixture.home()), "GARRISON", "67", "64", "3"), draft.args());
        assertNull(FieldOrders.resolve("派兵去 (68,64) 占领矿点", fixture.snapshot(), fixture.self(), 0));
        assertNull(FieldOrders.resolve("不要派兵去 (68,64) 巡逻", fixture.snapshot(), fixture.self(), 0));
    }

    @Test
    void onlyConfirmedMutationDispatchesAndReportIsReadOnly() {
        var world = fixture();
        var draft = FieldOrders.resolve("从南城派两个人去 (68,64) 侦察", world.snapshot(), world.self(), 0);
        var refused = AiActionService.apply(world.sim(), world.self(), new AiActionPayload(1, draft.kind(), draft.args()));
        assertFalse(refused.ok());
        assertTrue(world.sim().armies().isEmpty());

        var confirmed = new java.util.ArrayList<>(draft.args());
        confirmed.add(AiActionService.CONFIRMED);
        var dispatched = AiActionService.apply(world.sim(), world.self(), new AiActionPayload(2, draft.kind(), confirmed));
        assertTrue(dispatched.ok(), dispatched.message());
        int id = world.sim().armies().iterator().next().id;
        var report = AiActionService.apply(world.sim(), world.self(),
                new AiActionPayload(3, AiActionService.KIND_FIELD_REPORT, List.of(Integer.toString(id))));
        assertTrue(report.ok(), report.message());
        assertTrue(report.message().contains("正在前往"));
        assertEquals(6, world.sim().city(world.home()).troops);
    }

    private static Fixture fixture() {
        SandboxSim sim = new SandboxSim(42, 512);
        int self = sim.foundPolity("南国", 0xFF11CC11);
        int home = sim.foundCityForce(self, 64, 64, 240, "南城");
        sim.city(home).troops = 8;
        var snapshot = SimSnapshot.from(sim, SimSnapshot.SELECT_CITY, home, true, true, true, true,
                true, true, true, true, SimSnapshot.PHASE_RUNNING, List.of());
        return new Fixture(sim, snapshot, self, home);
    }

    private record Fixture(SandboxSim sim, SimSnapshot snapshot, int self, int home) {}
}
