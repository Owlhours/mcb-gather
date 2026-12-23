package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CraftWaitTest {
    /** Ticks until the step ends when the server's answer (with or without the result) comes at tick {@code at}. */
    private static int end(int at, boolean result) {
        for (int t = 1; ; t++) if (CraftWait.over(t, result && t >= at, t >= at)) return t;
    }

    @Test void endsWithTheResult() {
        assertEquals(6, end(1, true));
        assertEquals(17, end(17, true));
    }

    /** A server that hangs 4 s (80 ticks): the step used to end at 60 and the recipe was crafted again. */
    @Test void aLagSpikeDoesNotEndTheStep() {
        assertEquals(80, end(80, true));
        assertFalse(CraftWait.over(60, false, false));
    }

    @Test void aRefusedCraftEndsAsBefore() { assertEquals(60, end(3, false)); }

    @Test void neverForEver() { assertTrue(CraftWait.over(600, false, false)); }
}
