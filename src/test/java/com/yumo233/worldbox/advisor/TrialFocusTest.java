package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CivicArea;

class TrialFocusTest {
    private final TrialFocus focus = new TrialFocus();
    private final AdvisorDispatch.Identity now = new AdvisorDispatch.Identity(
            new PlanBinding.Scope(1, new Object(), 1, 5), new Object(), 2, 7);
    private final SimSnapshot.CityInfo first = city(1, 1, 42);
    private final SimSnapshot.CityInfo second = city(2, 1, 90);

    private static SimSnapshot.CityInfo city(int id, int owner, int x) {
        return new SimSnapshot.CityInfo(id, owner, id == 1 ? "镇海" : "平原", x, 50, 80, 192, 8, 50, 0, 2, 2, 6);
    }

    private SimSnapshot board(SimSnapshot.CityInfo... cities) {
        return new SimSnapshot(7, 1, 128, 0, SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                List.of(new SimSnapshot.PolityInfo(1, "我国", 0, 1, cities.length, 8)), List.of(cities), List.of());
    }

    @Test void oneHomeDoesNotRequireANameButExplicitClicksMustExist() {
        var board = board(first, city(2, 2, 90));
        assertEquals(1, focus.resolve(now, board, 0, null, "咱们城里这八十口人过得怎么样", 0).id());
        assertEquals(1, focus.resolve(now, board, 0, null, "这座城改成守城", 0).id());
        assertEquals(0, focus.resolve(now, board, 0, null, "选中的城", 0).id());
        assertEquals(0, focus.resolve(now, board, 0, null, "另一座城呢", 0).id());
    }

    @Test void explicitEarlierReferenceSurvivesSelectionChangeButNotExpiry() {
        var b = board(first, second);
        focus.remember(now, first, 0);
        assertEquals(1, focus.resolve(now, b, 2, null, "刚才说的那座城", 1).id());
        assertEquals(2, focus.resolve(now, b, 2, null, "这座城怎么样", 1).id());
        assertEquals(2, focus.resolve(now, b, 1, null, "另一座城怎么样", 1).id());
        assertEquals(0, focus.resolve(now, b, 2, null, "刚才那座城", TimeUnit.MINUTES.toNanos(3)).id());
    }

    @Test void rejectsChangedLocationOwnerAndBoardEvenWhenTheIdMatches() {
        for (var b : List.of(board(city(1, 2, 42), second), board(city(1, 1, 60), second))) {
            focus.remember(now, first, 0);
            assertEquals(0, focus.resolve(now, b, 0, null, "刚刚那座城", 1).id());
        }
        focus.remember(now, first, 0);
        var next = new AdvisorDispatch.Identity(now.scope(), now.level(), 3, 7);
        assertEquals(0, focus.resolve(next, board(first, second), 0, null, "刚才那座城", 1).id());
    }

    @Test void multipleCandidatesRequireAChoiceAndShutterDisagreementCannotSelect() {
        var b = board(first, second);
        var ambiguous = focus.resolve(now, b, 0, null, "那座城", 0);
        assertEquals(0, ambiguous.id());
        assertTrue(ambiguous.problem().contains("镇海") && ambiguous.problem().contains("平原"));
        var photo = new CivicArea("PHOTO", 90, 50, 90, 50);
        assertEquals(2, focus.resolve(now, b, 0, photo, "图里的这座城", 0).id());
        assertEquals(0, focus.resolve(now, b, 1, photo, "图里的这座城", 0).id());
    }
}
