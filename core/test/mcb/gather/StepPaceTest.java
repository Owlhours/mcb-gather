package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class StepPaceTest {
    /** Ticks in {@code ms} of waiting, with frames every {@code frame} ms of {@code tries} tick attempts each. */
    private static int ticks(StepPace p, long from, long ms, long frame, int tries) {
        int n = 0;
        for (long t = from; t <= from + ms; t += frame) for (int i = 0; i < tries; i++) if (p.mayTick(true, t)) n++;
        return n;
    }

    @Test void fullSpeedWithoutAWait() {
        StepPace p = new StepPace();
        for (int i = 0; i < 100; i++) assertTrue(p.mayTick(false, 1000));
    }

    /** Baritone's 500 ms search: 10 ticks, not the 50 of /tick rate 100 or the 100 of 200. */
    @Test void aSearchCostsItsTicksAt1x() {
        assertEquals(10, ticks(new StepPace(), 1000, 500, 50, 5));
        assertEquals(10, ticks(new StepPace(), 1000, 500, 25, 5));
        assertEquals(10, ticks(new StepPace(), 1000, 500, 10, 1));
    }

    /** Frames that miss the 50 ms by a little lose no ticks. */
    @Test void unevenFramesLoseNothing() {
        assertEquals(100, ticks(new StepPace(), 0, 5031, 39, 5), 1);
        assertEquals(100, ticks(new StepPace(), 0, 5044, 97, 5), 1);
    }

    @Test void theFirstTickComesAfter50Ms() {
        StepPace p = new StepPace();
        assertFalse(p.mayTick(true, 1000));
        assertFalse(p.mayTick(true, 1049));
        assertTrue(p.mayTick(true, 1050));
        assertFalse(p.mayTick(true, 1050));
    }

    @Test void aHangIsMadeUpByTenTicksAtMost() {
        StepPace p = new StepPace();
        p.mayTick(true, 0);
        int n = 0;
        for (int i = 0; i < 100; i++) if (p.mayTick(true, 60_000)) n++;
        assertEquals(10, n);
        assertTrue(p.mayTick(true, 60_050));
    }

    /** The next wait starts afresh: nothing saved up or owed. */
    @Test void eachWaitStartsAnew() {
        StepPace p = new StepPace();
        ticks(p, 0, 500, 50, 5);
        assertTrue(p.mayTick(false, 510));
        assertFalse(p.mayTick(true, 5000));
        assertFalse(p.mayTick(true, 5049));
        assertTrue(p.mayTick(true, 5050));
    }

    /** Never stops, however long the wait lasts. */
    @Test void neverStops() { assertEquals(20 * 3600, ticks(new StepPace(), 0, 3_600_000, 50, 5)); }

    @Test void aJobWithoutAnEndStopsCounting() {
        StepPace p = new StepPace();
        Object a = new Object(), b = new Object();
        assertFalse(p.counts(null, 0, 10_000));
        assertTrue(p.counts(a, 100, 10_000));
        assertTrue(p.counts(a, 10_099, 10_000));
        assertFalse(p.counts(a, 10_100, 10_000));
        assertFalse(p.counts(a, 99_999, 10_000));
        assertTrue(p.counts(b, 100_000, 10_000));   // the next one counts again
        assertFalse(p.counts(null, 100_001, 10_000));
        assertTrue(p.counts(b, 200_000, 10_000));
    }

    @Test void aMissingChunkNearby() {
        assertFalse(StepPace.gap((x, z) -> true, 10, -4, 5));
        for (int[] m : new int[][] {{10, -4}, {15, 1}, {5, -9}, {15, -9}, {5, 1}}) assertTrue(StepPace.gap((x, z) -> x != m[0] || z != m[1], 10, -4, 5));
        for (int[] m : new int[][] {{16, -4}, {4, -4}, {10, 2}, {10, -10}}) assertFalse(StepPace.gap((x, z) -> x != m[0] || z != m[1], 10, -4, 5));
    }

    /** Always inside what the server sends for that view distance (vanilla's rounded square), or it would never end. */
    @Test void nearIsInsideTheView() {
        assertEquals(5, StepPace.near(8));
        assertEquals(5, StepPace.near(32));
        for (int v = 2; v <= 32; v++) {
            int r = StepPace.near(v), d = Math.max(0, r - 1);
            assertTrue(r >= 1 && r < v && 2 * d * d < v * v, "view " + v + ": " + r);
        }
    }
}
