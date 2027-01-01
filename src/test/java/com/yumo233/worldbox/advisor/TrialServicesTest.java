package com.yumo233.worldbox.advisor;

import static com.yumo233.worldbox.advisor.AiActionService.KIND_BUILD_MINE;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_MANUAL_CIVIC;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_OPEN_FIELD;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_WAIT_HUNT;
import static com.yumo233.worldbox.advisor.AiActionService.QUERY_TRIAL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TrialServicesTest {
    private static final int ROUND = 4;
    private static final int SIZE = 256;
    private SandboxSim sim;
    private int owner;
    private int other;
    private City city;

    @BeforeEach
    void trialCity() {
        sim = new SandboxSim(7L, SIZE);
        owner = sim.foundPolity("我方", 0xFF33AA33);
        other = sim.foundPolity("别国", 0xFFAA3333);
        city = sim.city(sim.foundCityForce(owner, 40, 40, 80, "云港"));
        sim.setTrialFrontier(true);
    }

    @Test
    void rejectsStaleRoundsWrongKingdomsAndTransferredCities() {
        var request = request(QUERY_TRIAL, -1, -1, "work");
        assertSame(city, validate(request).city());
        assertThrows(IllegalArgumentException.class, () -> TrialServices.validate(sim, owner, ROUND + 1, request));
        assertThrows(IllegalArgumentException.class, () -> TrialServices.validate(sim, other, ROUND, request));
        city.polityId = other;
        assertThrows(IllegalArgumentException.class, () -> validate(request));
    }

    @Test
    void requiresTrialAndExplicitCityEvenForReadOnlyQueries() {
        var noCity = new AiActionPayload(1, QUERY_TRIAL, List.of("4", Integer.toString(owner), "0", "-1", "-1", "work"));
        assertThrows(IllegalArgumentException.class, () -> validate(noCity));
        sim.setTrialFrontier(false);
        assertThrows(IllegalArgumentException.class, () -> validate(request(QUERY_TRIAL, -1, -1, "work")));
    }

    @Test
    void checksActionTopicsAndPreservesBothKindsOfColonyTarget() {
        var unspecified = validate(request(QUERY_TRIAL, -1, -1, "auto"));
        assertEquals(-1, unspecified.x());
        assertEquals(-1, unspecified.z());
        var pointed = validate(request(QUERY_TRIAL, 80, 90, "auto"));
        assertEquals(80, pointed.x());
        assertEquals(90, pointed.z());
        assertEquals("build_mine", validate(request(QUERY_TRIAL, 80, 90, "build_mine")).topic());
        assertThrows(IllegalArgumentException.class, () -> validate(request(QUERY_TRIAL, -1, 90, "mine")));
        assertThrows(IllegalArgumentException.class, () -> validate(request(QUERY_TRIAL, 80, SIZE, "mine")));
        assertThrows(IllegalArgumentException.class, () -> validate(request(QUERY_TRIAL, -1, -1, "unrelated")));
        assertThrows(IllegalArgumentException.class, () -> validate(request(KIND_BUILD_MINE, 80, 90, "build_mine")));
        assertThrows(IllegalArgumentException.class, () -> validate(withExtra(
                request(KIND_BUILD_MINE, -1, -1, "build_mine"), "矿场建造预览")));
        assertThrows(IllegalArgumentException.class, () -> validate(request(KIND_OPEN_FIELD, 44, 44, "expand_field")));
    }

    @Test
    void requiresTheOriginalWordsAndChecksTheRequestedHuntDependency() {
        var noWords = request(KIND_WAIT_HUNT, -1, -1, "harvest");
        assertThrows(IllegalArgumentException.class, () -> validate(noWords));
        String forThisCity = "先派人打猎，等猎人回城交粮后再请收割。";
        var dispatch = validate(withExtra(noWords, forThisCity));
        assertSame(city, dispatch.city());
        assertFalse(dispatch.existingHuntOnly());
        assertThrows(IllegalArgumentException.class, () -> validate(withExtra(
                request(KIND_WAIT_HUNT, -1, -1, "farm"), forThisCity)));
        sim.foundCityForce(owner, 170, 170, 80, "北港");
        assertThrows(IllegalArgumentException.class, () -> validate(withExtra(noWords, "先派人打猎，等猎人回城交粮后再让北港收割。")));
        assertThrows(IllegalArgumentException.class, () -> validate(withExtra(noWords, "不要派人打猎。")));
        assertThrows(IllegalArgumentException.class, () -> validate(withExtra(noWords, "")));
        assertThrows(IllegalArgumentException.class, () -> validate(withExtra(
                request(KIND_WAIT_HUNT, -1, -1, "expand_field"), forThisCity)));
        assertThrows(IllegalArgumentException.class, () -> validate(withExtra(request(KIND_MANUAL_CIVIC, -1, -1, "hunt"), "confirmed")));
    }

    @Test
    void waitingForAHunterAlreadyOutCannotAuthorizeANewDispatch() {
        var noWords = request(KIND_WAIT_HUNT, -1, -1, "harvest");
        var existing = validate(withExtra(noWords, "等已经出发的猎人把猎物带回来入库，再请收割。"));
        assertSame(city, existing.city());
        assertTrue(existing.existingHuntOnly());
        assertThrows(IllegalArgumentException.class, () -> validate(withExtra(noWords, "等别城的猎人回城交粮后再收割。")));
        assertThrows(IllegalArgumentException.class, () -> validate(withExtra(noWords, "等猎人回城后再收割。")));
    }

    private TrialServices.Request validate(AiActionPayload request) {
        return TrialServices.validate(sim, owner, ROUND, request);
    }

    private AiActionPayload request(String kind, int x, int z, String topic) {
        return new AiActionPayload(1, kind, List.of(Integer.toString(ROUND), Integer.toString(owner),
                Integer.toString(city.id), Integer.toString(x), Integer.toString(z), topic));
    }

    private static AiActionPayload withExtra(AiActionPayload request, String extra) {
        var args = new ArrayList<>(request.args());
        args.add(extra);
        return new AiActionPayload(request.actionId(), request.kind(), args);
    }
}
