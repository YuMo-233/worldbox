package com.yumo233.worldbox.advisor;

import static com.yumo233.worldbox.advisor.AiActionService.CONFIRMED;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_BUILD_MINE;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_FOLLOW_CIVIC;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_MANUAL_CIVIC;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_OPEN_FIELD;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_WAIT_HUNT;
import static com.yumo233.worldbox.advisor.AiActionService.QUERY_TRIAL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import org.junit.jupiter.api.Test;

class AiActionServiceTest {
    @Test
    void settlementTicketBindsTheExactPreviewAndDispatchParameters() {
        var sandbox = new SandboxSim(7L, 256);
        int owner = sandbox.foundPolity("我方", 0xFF33AA33);
        var city = sandbox.city(sandbox.foundCityForce(owner, 40, 40, 80, "云港"));
        var landing = new ColonySurvey.Point(80, 90);
        var route = List.of(new ColonySurvey.Point(40, 40), landing);
        var candidate = new ColonySurvey.Candidate(city.id, city.name, landing, route, 0, 10, 30, 5, 6, 1);
        var survey = new AtomicReference<>(new ColonySurvey(List.of(candidate), ""));
        SimControl sim = (SimControl) Proxy.newProxyInstance(SimControl.class.getClassLoader(),
                new Class<?>[] { SimControl.class }, (proxy, method, args) -> {
                    if (method.getName().equals("surveyColonySite")) return survey.get();
                    return method.invoke(sandbox, args);
                });
        String preview = TrialFacts.query(null, sim, city, 80, 90, "auto");
        var order = List.of("80", "90", "", Integer.toString(city.id), preview);
        var current = AiActionService.settlementWitness(sim, owner, order);
        assertTrue(current.getAsBoolean());
        assertThrows(IllegalArgumentException.class, () -> AiActionService.settlementWitness(sim, owner,
                List.of("80", "90", "", "0", preview)));

        var changed = new ColonySurvey.Candidate(city.id, city.name, landing, route, 0, 11, 33, 5, 6, 1);
        survey.set(new ColonySurvey(List.of(changed), ""));
        assertFalse(current.getAsBoolean());
        assertThrows(IllegalArgumentException.class, () -> AiActionService.settlementWitness(sim, owner, order));
    }

    @Test
    void preservesAutoSurveyCoordinatesAndPreviewOnSeparateLines() {
        String preview = "80,90\n开拓预览。由云港出发。";
        assertEquals(preview, AiActionService.trialReceipt(1, true, preview).message());
    }

    @Test
    void reservesTicketsForConstruction() {
        assertTrue(AiActionService.requiresTicket(KIND_BUILD_MINE));
        assertTrue(AiActionService.requiresTicket(KIND_OPEN_FIELD));
        assertFalse(AiActionService.requiresTicket(KIND_WAIT_HUNT));
        assertFalse(AiActionService.requiresTicket(KIND_MANUAL_CIVIC));
        assertFalse(AiActionService.requiresTicket(KIND_FOLLOW_CIVIC));
        assertFalse(AiActionService.requiresTicket(QUERY_TRIAL));
    }

    @Test
    void huntProposalOnlyWorksOnceInTheIssuingScopeAndCity() {
        var sim = new SandboxSim(7L, 256);
        int owner = sim.foundPolity("我方", 0xFF33AA33);
        var city = sim.city(sim.foundCityForce(owner, 40, 40, 80, "云港"));
        var other = sim.city(sim.foundCityForce(owner, 80, 90, 80, "安城"));
        var proposals = new AiActionService.HuntProposal();
        var otherScope = new AiActionService.HuntProposal();

        String key = proposals.issue(city, 10);
        assertFalse(otherScope.consume(key, city, 11));
        assertTrue(proposals.consume(key, city, 11));
        assertFalse(proposals.consume(key, city, 12));

        String wrongCity = proposals.issue(city, 12);
        assertFalse(proposals.consume(wrongCity, other, 13));
        assertFalse(proposals.consume(wrongCity, city, 14));
    }

    @Test
    void huntProposalExpiryAndReplacementDoNotRefreshTheOriginalKey() {
        var sim = new SandboxSim(7L, 256);
        int owner = sim.foundPolity("我方", 0xFF33AA33);
        var city = sim.city(sim.foundCityForce(owner, 40, 40, 80, "云港"));
        var proposals = new AiActionService.HuntProposal();
        long lifetime = TimeUnit.MINUTES.toNanos(2);

        String expired = proposals.issue(city, 10);
        assertFalse(proposals.consume(expired, city, 10 + lifetime));

        String replaced = proposals.issue(city, 20);
        String latest = proposals.issue(city, 30);
        assertFalse(proposals.consume(replaced, city, 31));
        assertTrue(proposals.consume(latest, city, 30 + lifetime - 1));
    }

    @Test
    void huntProposalCannotRunThroughTheLegacyActionPath() {
        var sim = new SandboxSim(7L, 256);
        int owner = sim.foundPolity("我方", 0xFF33AA33);
        int city = sim.foundCityForce(owner, 40, 40, 80, "云港");
        sim.setTrialFrontier(true);
        var order = new AiActionPayload(1, KIND_FOLLOW_CIVIC, List.of("4", Integer.toString(owner),
                Integer.toString(city), "-1", "-1", "hunt", "guessed-key", "赶紧组织吧"));

        assertFalse(AiActionService.apply(sim, owner, order).ok());
    }

    @Test
    void theLegacyExecutionPathCannotUseAPayloadMarkerAsATrialConstructionTicket() {
        var sim = new SandboxSim(7L, 256);
        int owner = sim.foundPolity("我方", 0xFF33AA33);
        int city = sim.foundCityForce(owner, 40, 40, 80, "云港");
        sim.setTrialFrontier(true);
        var mine = new AiActionPayload(1, KIND_BUILD_MINE, List.of("4", Integer.toString(owner),
                Integer.toString(city), "80", "90", "build_mine", CONFIRMED));
        var field = new AiActionPayload(2, KIND_OPEN_FIELD, List.of("4", Integer.toString(owner),
                Integer.toString(city), "-1", "-1", "expand_field", CONFIRMED));

        assertFalse(AiActionService.apply(sim, owner, mine).ok());
        assertFalse(AiActionService.apply(sim, owner, field).ok());
        assertEquals(0, sim.civic().extraFields(city));
    }
}
