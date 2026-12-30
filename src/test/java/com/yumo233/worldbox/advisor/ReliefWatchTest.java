package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class ReliefWatchTest {
    private static final UUID PLAYER = new UUID(0, 27);
    private static final int ROUND = 7;

    private static final class Front {
        final SandboxSim sim = new SandboxSim(20261206L, 256);
        final int self = sim.foundPolity("北原", 0xFF33AA33);
        final int foe = sim.foundPolity("河西", 0xFFAA3333);
        final int border = sim.foundCityForce(self, 40, 40, 100, "云港");
        final int home = sim.foundCityForce(self, 40, 56, 590, "新都");
        final int target = sim.foundCityForce(foe, 120, 56, 590, "松关");
        final int origin = sim.foundCityForce(foe, 16, 40, 590, "山口");
        final int own = sim.spawnArmy(home, 40);
        final int enemy = sim.spawnArmy(origin, 18);
        final ReliefWatch watch = new ReliefWatch();
        final RealmAlert.Tracker tracker = new RealmAlert.Tracker(self);

        Front() {
            sim.setPlayerPolity(self);
            sim.bindPlayerPolity(PLAYER.toString(), self);
            sim.setMarchSpeed(4);
            sim.setStance(self, foe, Stance.WAR);
            sim.orderArmy(own, target);
            sim.orderArmy(enemy, border);
            observe();
        }

        SimSnapshot observe() {
            SimSnapshot view = SimSnapshot.from(sim, 0, 0, false, false, false, false, false, false,
                    false, false, SimSnapshot.PHASE_RUNNING, List.of());
            watch.observe(view, self, ROUND, tracker.observe(view).active());
            return view;
        }

        PlanConfirm.Relief card() { return watch.report().route().prepare(observe(), self); }

        PendingOrders.Outcome issue(PlanConfirm.Relief card, int round) {
            var order = PlanConfirm.commands(card).getFirst();
            assertTrue(order.args().contains(AiActionService.CONFIRMED));
            try {
                var args = ReliefWatch.verify(Plans.withoutConfirmation(order.args()), sim, self, round);
                return ArmyDirective.parse(sim, self, args).execute(sim, self, PLAYER);
            } catch (IllegalArgumentException ex) {
                return PendingOrders.Outcome.fail(ex.getMessage());
            }
        }

        void advance() {
            sim.tick();
            observe();
        }
    }

    @Test void interveneOrWatchFromSameDay() {
        var recall = new Front();
        var keep = new Front();
        assertEquals(keep.watch.report(), recall.watch.report());
        var original = keep.card();
        for (int i = 0; i < 5; i++) {
            assertTrue(keep.tracker.observe(keep.observe()).newlyRaised().isEmpty());
            assertSame(original.route(), keep.watch.report().route());
        }
        assertEquals(keep.target, keep.sim.army(keep.own).targetCityId);
        var order = recall.card();
        var receipt = recall.issue(order, ROUND);
        assertTrue(receipt.ok(), receipt::message);
        assertEquals(recall.border, recall.sim.army(recall.own).targetCityId);
        recall.observe();
        assertTrue(recall.watch.report().unit().contains("接回援令"));
        assertFalse(recall.issue(order, ROUND).ok());
        for (int day = 1; day <= 6; day++) {
            recall.advance();
            keep.advance();
            assertEquals(day, keep.sim.day());
            assertEquals(keep.sim.day(), recall.sim.day());
            assertEquals(40 + day * 4, keep.sim.army(keep.own).x);
            if (day < 6) assertEquals(keep.target, keep.sim.army(keep.own).targetCityId);
            else {
                assertEquals(keep.foe, keep.sim.city(keep.border).polityId);
                assertEquals(Stance.TRUCE, keep.sim.stance(keep.self, keep.foe));
                assertEquals(0, keep.sim.army(keep.own).targetCityId);
                assertEquals(recall.self, recall.sim.city(recall.border).polityId);
                assertEquals(35, recall.sim.army(recall.own).strength);
            }
            if (day == 1) assertTrue(recall.watch.report().unit().contains("回援途中"));
            if (day == 4) {
                assertEquals(40, recall.sim.army(recall.own).z);
                assertFalse(recall.sim.army(recall.own).marching);
                assertTrue(recall.watch.report().unit().contains("到城驻防"));
            }
        }
        assertTrue(recall.watch.report().news().contains("野战"), () -> recall.watch.report().toString());
        assertFalse(keep.watch.report().news().contains("野战"));
        assertFalse(keep.issue(original, ROUND).ok());
    }

    @Test void guardChecksBothOrdersAndTheRoundButNotOrdinaryLosses() {
        var f = new Front();
        var card = f.card();
        f.sim.army(f.own).strength--;
        assertNull(PlanConfirm.confirmationProblem(card, f.observe(), f.self));
        assertFalse(f.issue(card, ROUND + 1).ok());
        f.sim.orderArmy(f.enemy, 0);
        assertNotNull(PlanConfirm.confirmationProblem(card, f.observe(), f.self));
        assertFalse(f.watch.report().canReturn());
        assertFalse(f.issue(card, ROUND).ok());
        assertEquals(f.target, f.sim.army(f.own).targetCityId);
        f.sim.orderArmy(f.enemy, f.border);
        f.observe();
        var renewed = f.card();
        assertNotSame(card.route(), renewed.route());
        f.sim.orderArmy(f.own, f.origin);
        f.observe();
        assertFalse(f.issue(card, ROUND).ok());
        assertEquals(f.origin, f.sim.army(f.own).targetCityId);
        f.sim.orderArmy(f.own, f.target);
        f.observe();
        assertNotSame(renewed.route(), f.card().route());
        f.watch.observe(f.observe(), f.self, ROUND + 1, List.of());
        assertNull(f.watch.report());
    }

    @Test void changingOwnershipOrAnExpiredOrderNeverRedirectsTroops() {
        var f = new Front();
        var card = f.card();
        for (int i = 0; i < 4; i++) f.advance();
        assertFalse(f.issue(card, ROUND).ok());
        var fresh = f.card();
        f.sim.city(f.border).polityId = f.foe;
        assertFalse(f.issue(fresh, ROUND).ok());
        assertNotNull(PlanConfirm.confirmationProblem(fresh, f.observe(), f.self));
        assertTrue(f.watch.report().headline().contains("河西"));
        assertEquals(f.target, f.sim.army(f.own).targetCityId);
    }
}
