package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** What the sped-up client waits for, over several worlds and runs in one client. Ticks are asked for every 10 ms (100 a second). */
class StepWaitsTest {
    private final StepWaits w = new StepWaits(10_000, 95_000, 300_000);
    private long now = 1_000_000;

    /** Ticks that come in {@code ms}. */
    private int ticks(long ms, Object search, boolean gap) {
        int n = 0;
        for (long end = now + ms; now < end; now += 10) if (!w.skip(search, () -> true, gap, now)) n++;
        return n;
    }

    private static void fast(int n) { assertEquals(100, n); }
    private static void held(int n) { assertEquals(20, n, 1); }

    /** World 2 was left during a tree scan, and world 3 ran at 20 ticks a second. */
    @Test void aScanCutOffWithItsWorldDoesNotHoldTheNext() {
        w.track(new CompletableFuture<>(), now);
        held(ticks(1000, null, false));
        w.newWorld(null);
        fast(ticks(1000, null, false));
    }

    /** The chamber test plays its cases in one world, each a run of its own. */
    @Test void aScanDoesNotHoldTheNextRun() {
        w.track(new CompletableFuture<>(), now);
        held(ticks(1000, null, false));
        w.newRun();
        fast(ticks(1000, null, false));
        w.track(new CompletableFuture<>(), now);
        held(ticks(1000, null, false));   // (its own does)
    }

    /** Missing chunks are waited for in every world, also when the one before was left with chunks missing for over 5 minutes. */
    @Test void missingChunksCountAnewInEachWorld() {
        held(ticks(1000, null, true));
        ticks(300_000, null, true);
        fast(ticks(1000, null, true));
        w.newWorld(null);
        held(ticks(1000, null, true));
    }

    /** A path search of the old world that is still there is not waited for; the next one is. */
    @Test void theOldWorldsSearchIsNotWaitedFor() {
        Object old = new Object();
        held(ticks(1000, old, false));
        w.newWorld(old);
        fast(ticks(1000, old, false));
        held(ticks(1000, new Object(), false));
        fast(ticks(1000, null, false));
    }

    /** The report counts this world only, and not the time between two worlds. */
    @Test void theCountsStartAnew() {
        w.track(new CompletableFuture<>(), now);
        ticks(1000, new Object(), true);
        w.newWorld(null);
        assertEquals("waits 0, standing 0 ms, ahead 0 ms, scans 0 ms, ticks left out 0, chunks 0 ms", w.describe());
        now += 20_000;
        fast(ticks(1000, null, false));
        assertEquals("waits 0, standing 0 ms, ahead 0 ms, scans 0 ms, ticks left out 0, chunks 0 ms", w.describe());
    }

    /** As before within one world: a scan before a search before a chunk, each to its limit, and what is done is not waited for. */
    @Test void withinAWorld() {
        CompletableFuture<Object> f = new CompletableFuture<>();
        w.track(CompletableFuture.completedFuture(1), now);
        fast(ticks(1000, null, false));
        w.track(f, now);
        held(ticks(1000, null, false));
        f.complete(1);
        fast(ticks(1000, null, false));
        w.track(new CompletableFuture<>(), now);
        held(ticks(1000, new Object(), true));
        ticks(95_000, null, false);
        fast(ticks(1000, null, false));
        Object s = new Object();
        ticks(10_000, s, false);
        fast(ticks(1000, s, false));
        assertTrue(w.describe().startsWith("waits 3, standing 10000 ms, ahead 0 ms, scans "), w.describe());   // (the search under the scan was the scan's wait)
    }
}
