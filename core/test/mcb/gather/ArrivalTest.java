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
}
