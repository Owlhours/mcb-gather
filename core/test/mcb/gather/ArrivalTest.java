package mcb.gather;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ArrivalTest {
    /** Something that can't be got, let through by the caller, does not keep the run going back for more. */
    @Test void whatCanNotBeGotIsNoReasonToGatherAgain() {
        WalkSlack slack = new WalkSlack();
        Plan again = new Plan(java.util.List.of(), java.util.Map.of("diamond", "no way"), java.util.Map.of("dirt", 4, "diamond", 3));
        assertFalse(Arrival.withinSlack(slack, again));
        assertEquals(java.util.Map.of("dirt", 6), Arrival.raise(slack, again, java.util.Map.of("dirt", 4)));
        assertTrue(Arrival.withinSlack(slack, again), "the next time the dirt is slack");
    }

    /** Baritone walks: our walker placed nothing, the dirt is gone all the same (seen: "gather 13 dirt" after every climb). */
    @Test void whatTheWayHomeUsedIsSeenInTheInventoryToo() {
        var took = Arrival.used(java.util.Map.of(), java.util.Map.of("dirt", 41, "oak_planks", 20), java.util.Map.of("dirt", 19, "oak_planks", 4));
        assertEquals(java.util.Map.of("dirt", 22), took, "only blocks a walker builds with");
        WalkSlack slack = new WalkSlack();
        Plan again = new Plan(java.util.List.of(), java.util.Map.of(), java.util.Map.of("dirt", 13));
        assertEquals(java.util.Map.of("dirt", 24), Arrival.raise(slack, again, took));
    }

    @Test void theMoreOfPlacedAndLostCounts() {
        assertEquals(java.util.Map.of("dirt", 9, "cobblestone", 3),
            Arrival.used(java.util.Map.of("dirt", 9), java.util.Map.of("dirt", 10, "cobblestone", 5), java.util.Map.of("dirt", 7, "cobblestone", 2)));
        assertEquals(java.util.Map.of(), Arrival.used(java.util.Map.of(), java.util.Map.of("dirt", 2), java.util.Map.of("dirt", 30)), "picked up on the way");
    }
}
