package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class WalkSlackTest {
    /** Rounds until the build may start, when every way home puts down {@code climb} dirt of a build that needs 32; -1 = never. */
    private static int rounds(int climb, boolean slackOn) {
        WalkSlack s = new WalkSlack();
        int goal = 32, carried = 32;
        for (int round = 1; round <= 50; round++) {
            carried -= climb;                                   // the way home
            int shortBy = goal - carried;
            if (shortBy <= 0) return round;
            Map<String, Integer> sh = Map.of("dirt", shortBy);
            if (slackOn && s.covers(sh)) { assertTrue(carried >= 32, "the build starts with what it needs"); return round; }
            if (slackOn) goal += s.raise(sh, Map.of("dirt", climb)).getOrDefault("dirt", 0);
            carried = goal;                                     // gathered up to the goal
        }
        return -1;
    }

    @Test void theLoopEndsOnTheSecondWayHome() {
        assertEquals(-1, rounds(2, false), "without the slack it never ends");
        assertEquals(2, rounds(2, true));
        assertEquals(2, rounds(9, true));
    }

    @Test void slackIsPerKind() {
        WalkSlack s = new WalkSlack();
        s.note("minecraft:dirt", 5);
        assertTrue(s.covers(Map.of("dirt", 5)));
        assertFalse(s.covers(Map.of("dirt", 6)));
        assertFalse(s.covers(Map.of("dirt", 1, "cobblestone", 1)));
        assertFalse(s.covers(Map.of()));
    }

    @Test void onlyWhatTheWayHomeTookIsAddedAndNotWithoutEnd() {
        WalkSlack s = new WalkSlack();
        assertTrue(s.raise(Map.of("glass", 2), Map.of("dirt", 4)).isEmpty(), "a real shortage is not slack");
        assertEquals(6, s.raise(Map.of("dirt", 2), Map.of("dirt", 4)).get("dirt"));
        assertEquals(58, s.raise(Map.of("dirt", 2), Map.of("dirt", 500)).get("dirt"));
        assertTrue(s.raise(Map.of("dirt", 2), Map.of("dirt", 500)).isEmpty());
    }
}
