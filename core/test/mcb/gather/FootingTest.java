package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FootingTest {
    private final String[] kinds = new String[36];
    private final int[] counts = new int[36];

    private void put(int slot, String kind, int n) { kinds[slot] = kind; counts[slot] = n; }

    private int have(String kind) { int n = 0; for (int i = 0; i < 36; i++) if (kind.equals(kinds[i])) n += counts[i]; return n; }

    /** Puts n blocks down as the follower does: a pack slot is swapped onto the hotbar first. */
    private void climb(int n, Map<String, Integer> floors) {
        for (int left = n, ticks = 0; left > 0; ticks++) {
            assertTrue(ticks < 3 * n + 3, "swaps without end");
            int s = Footing.pick(kinds, counts, floors, true);
            assertTrue(s >= 0, "no footing with " + left + " to go");
            if (s >= 9) {
                int to = Footing.swapInto(kinds, 0);
                String k = kinds[to]; int c = counts[to];
                put(to, kinds[s], counts[s]); put(s, k, c);
                continue;
            }
            if (--counts[s] == 0) kinds[s] = null;
            left--;
        }
    }

    @Test void spareIsWhatLiesAboveTheFloors() {
        assertEquals(20, Footing.spare(Map.of("dirt", 30, "cobblestone", 20), Map.of("dirt", 32)));
        assertEquals(5, Footing.spare(Map.of("dirt", 37), Map.of("dirt", 32)));
        assertEquals(0, Footing.spare(Map.of(), Map.of("dirt", 32)));
    }

    @Test void spareCobblestoneBeforeTheBuildsDirt() {
        put(2, "dirt", 32); put(5, "cobblestone", 20);
        climb(9, Map.of("dirt", 32));
        assertEquals(32, have("dirt"));
        assertEquals(11, have("cobblestone"));
    }

    @Test void aSpareKindInThePackIsSwappedInForTheNeededOne() {
        put(2, "dirt", 32); put(20, "stone", 12);
        assertEquals(20, Footing.pick(kinds, counts, Map.of("dirt", 32), true));
        assertEquals(2, Footing.swapInto(kinds, 0), "not over the tool in the selected slot");
        climb(9, Map.of("dirt", 32));
        assertEquals(32, have("dirt"));
        assertEquals(2, Footing.pick(new String[] {null, null, "dirt", null, null, null, null, null, null, "stone"}, new int[] {0, 0, 32, 0, 0, 0, 0, 0, 0, 12}, Map.of("dirt", 32), false), "no swap now: what is on the hotbar");
    }

    @Test void onlyWhatIsAboveTheFloorIsSpareCountedOverAllStacks() {
        put(0, "dirt", 10); put(12, "dirt", 25); put(1, "cobblestone", 5);
        climb(6, Map.of("dirt", 32));
        assertEquals(32, have("dirt"));
        assertEquals(2, have("cobblestone"));
    }

    /** Every carried block can still be put down, wherever it lies: a hard floor would leave the bot below home. */
    @Test void neededBlocksAreTheLastResort() {
        put(2, "dirt", 32); put(20, "cobblestone", 7); put(30, "stone", 3);
        climb(42, Map.of("dirt", 32, "cobblestone", 7));
        assertEquals(-1, Footing.pick(kinds, counts, Map.of(), true));
        put(20, "cobblestone", 7);
        assertEquals(20, Footing.pick(kinds, counts, Map.of("cobblestone", 7), true));
    }

    @Test void withoutFloorsTheOldOrder() {
        put(0, "cobblestone", 5); put(1, "stone", 5); put(2, "dirt", 5);
        assertEquals(2, Footing.pick(kinds, counts, Map.of(), true));
        kinds[2] = null;
        assertEquals(1, Footing.pick(kinds, counts, Map.of(), true));
    }

    @Test void theFloorIsTheGoalAndWhatTheStepsUse() {
        Recipe furnace = Recipe.craft("furnace", false, "furnace", 1, java.util.Collections.nCopies(8, List.of("minecraft:cobblestone", "cobbled_deepslate")));
        Recipe stone = Recipe.smelt("stone", "stone", List.of("cobblestone"), 200);
        var f = Footing.floors(Map.of("minecraft:dirt", 32, "cobblestone", 4), List.of(new Step.Craft(furnace, 1), new Step.Smelt(stone, 5, "coal", 1)), k -> 0);
        assertEquals(32, f.get("dirt"));
        assertEquals(17, f.get("cobblestone"));
        assertEquals(8, f.get("cobbled_deepslate"));
        assertEquals(null, f.get("stone"));
    }

    /** What was gathered on top for the way home goes before the other needed kinds, so that the second way home is the last. */
    @Test void theSlackIsForTheWayHome() {
        WalkSlack s = new WalkSlack();
        s.note("cobblestone", 9);
        Map<String, Integer> goal = Map.of("dirt", 32, "cobblestone", 49);
        put(0, "dirt", 32); put(1, "cobblestone", 49);
        climb(9, Footing.floors(goal, List.of(), s::added));
        assertEquals(32, have("dirt"));
        assertTrue(s.covers(Map.of("cobblestone", 49 - have("cobblestone"))));
    }

    /** With a container open nothing can be swapped in: a stack in the pack is no footing then. */
    @Test void nothingFromThePackWhileAContainerIsOpen() {
        String[] kinds = new String[36]; int[] counts = new int[36];
        kinds[20] = "dirt"; counts[20] = 64;
        assertEquals(20, Footing.pick(kinds, counts, Map.of(), true));
        assertEquals(-1, Footing.pick(kinds, counts, Map.of(), false));
    }
}
