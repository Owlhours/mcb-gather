package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class StepClockTest {
    static final long MS = StepSim.MS;

    static StepClock step(int lead) { return new StepClock(true, lead, StepClock.STUCK_NANOS, 0); }

    /** Nothing lost, never more than lead + 1 behind, never more than one ahead. */
    static void inStep(StepSim s, int lead) {
        assertEquals(0, s.clock.stats().lost);
        assertEquals(0, s.clock.stats().runOnTicks);
        assertTrue(s.maxBehind <= lead + 1, "behind " + s.maxBehind);
        assertTrue(s.maxAhead <= 1, "ahead " + s.maxAhead);
        assertTrue(Math.abs(s.serverTicks - s.clientTicks) <= lead + 1);
    }

    @Test void bothFast() {
        StepSim s = new StepSim(step(8), 100, 20);
        s.run(60_000);
        inStep(s, 8);
        assertTrue(s.tps() > 98, "tps " + s.tps());
    }

    @Test void aSlowClientSlowsTheServer() {
        StepSim s = new StepSim(step(8), 100, 20);
        s.clientCost = t -> 25 * MS;
        s.run(60_000);
        inStep(s, 8);
        assertTrue(s.tps() < 41 && s.tps() > 35, "tps " + s.tps());
    }

    @Test void aSlowServerSlowsTheClient() {
        StepSim s = new StepSim(step(8), 100, 20);
        s.serverCost = t -> 25 * MS;
        s.run(60_000);
        inStep(s, 8);
        assertTrue(s.tps() > 38, "tps " + s.tps());
    }

    /** A garbage collection, or a bot that thinks: the client's thread is away for 1.5 to 8 s now and then. */
    static StepSim stalls(StepClock c) {
        StepSim s = new StepSim(c, 100, 20);
        long[] at = {5_000, 20_000, 40_000}, len = {1_500, 3_000, 8_000};
        boolean[] done = new boolean[3];
        s.clientCost = t -> {
            for (int i = 0; i < 3; i++) if (!done[i] && t >= at[i] * MS) { done[i] = true; return len[i] * MS; }
            return 2 * MS;
        };
        s.run(60_000);
        return s;
    }

    @Test void aStalledClientLosesNoGameTime() {
        StepSim s = stalls(step(8));
        inStep(s, 8);
        assertEquals(3, s.clock.stats().gap1000);
    }

    /** The rule before: the server ran on after 1 s, and the client lost what that was over 10 ticks behind (here to
     *  lead + 1). */
    @Test void afterOneSecondTheServerRanOn() {
        StepSim s = stalls(new StepClock(true, 8, 1000 * MS, 0));
        assertEquals(3, s.clock.stats().runOns);
        assertTrue(s.clock.stats().lost > 850 && s.clock.stats().lost < 1000, "lost " + s.clock.stats().lost);
    }

    @Test void aClientThatIsGoneHoldsTheServerForAMinute() {
        StepSim s = new StepSim(step(8), 100, 20);
        s.clientCost = t -> t > 5_000 * MS ? Long.MAX_VALUE / 2 : 2 * MS;
        s.run(60_000);
        assertTrue(s.serverTicks < 520, "ticks " + s.serverTicks);
        s.run(60_000);
        assertTrue(s.serverTicks > 5_000, "ticks " + s.serverTicks);
    }

    /** The client thread comes by but does not tick (paused, or its ticks are held): that is no hang. */
    @Test void aLiveClientIsWaitedFor() {
        StepClock c = step(2);
        c.join(0);
        long st = 0;
        while (!c.serverSkip(st, 0)) st++;
        assertEquals(3, st);
        for (long t = 0; t < 200_000; t += 1000) { c.alive(t * MS); assertTrue(c.serverSkip(st, t * MS)); }
    }

    @Test void anotherWorldStartsLevel() {
        StepClock c = step(2);
        c.join(1000);
        for (int i = 0; i < 50; i++) { assertTrue(c.clientTick(1000 + i, i)); assertFalse(c.serverSkip(1000 + i, i)); }
        c.join(7);
        assertTrue(c.clientTick(7, 60));
        assertFalse(c.clientTick(7, 61));
        assertFalse(c.serverSkip(7, 62));
        assertEquals(0, c.stats().lost);
    }

    /** Without step (lock) the server never waits, and a client over 10 behind is moved up. */
    @Test void lockKeepsItsRule() {
        StepClock c = new StepClock(false, 2, StepClock.STUCK_NANOS, 0);
        c.join(0);
        for (int st = 0; st < 100; st++) assertFalse(c.serverSkip(st, 0));
        assertTrue(c.clientTick(100, 0));
        assertEquals(90, c.stats().lost);
    }

    /** Whatever the order the threads come by in, and however old the server's tick count is that the client sees: one of
     *  the two can always tick. */
    @Test void neverBothWaiting() {
        Random r = new Random(1);
        for (int lead = 0; lead < 10; lead++) {
            StepClock c = step(lead);
            c.join(0);
            long st = 0, seen = 0, ct = 0;
            for (int i = 0; i < 100_000; i++) {
                if (r.nextInt(3) == 0) seen = st;
                boolean client = c.clientTick(seen, i);
                if (client) ct++;
                if (r.nextBoolean()) {
                    boolean server = !c.serverSkip(st, i);
                    if (server) st++;
                    assertTrue(client || server || seen < st, "both wait at " + ct + "/" + st);
                }
                assertTrue(st - ct <= lead + 1 && ct - st <= 1);
            }
            assertTrue(ct > 10_000);
            assertEquals(0, c.stats().lost);
        }
    }

    /** The defaults (lead 2, two ticks a frame) reach any rate, and the server acts on a position at most a tick old (99 %). */
    @Test void theDefaultsAtAnyRate() {
        for (int tps : new int[] {25, 30, 40, 60, 75, 100, 150, 200}) {
            StepSim s = new StepSim(step(2), tps, StepOpts.frames(0, tps));
            s.serverCost = t -> 2 * MS; s.clientCost = s.serverCost; s.drawCost = MS / 2;
            s.run(60_000);
            inStep(s, 2);
            assertTrue(s.tps() > .97 * tps, tps + ": " + s.tps());
            assertTrue(s.clock.stats().age.pct(.99) <= 1 && s.maxAge <= 3, tps + ": age " + s.clock.stats().age.pct(.99) + " " + s.maxAge);
        }
    }

    // ---- lockstep

    static StepSim lockstep(int lead) { StepSim s = new StepSim(step(lead), 100, 20); s.lockstep = true; return s; }

    /** At 20 frames a second the server gets the client's ticks one by one, not five at a time. */
    @Test void lockstepDeliversTickByTick() {
        StepSim burst = new StepSim(step(8), 100, 20), s = lockstep(1);
        burst.run(60_000);
        s.run(60_000);
        inStep(s, 1);
        assertTrue(burst.maxAge >= 4, "burst age " + burst.maxAge);
        assertTrue(s.maxAge <= 2, "age " + s.maxAge);
        assertTrue(s.tps() > 97, "tps " + s.tps());
    }

    @Test void lockstepAfterAStall() {
        StepSim s = lockstep(1);
        boolean[] done = new boolean[1];
        s.clientCost = t -> { if (!done[0] && t > 5_000 * MS) { done[0] = true; return 3_000 * MS; } return 2 * MS; };
        s.run(20_000);
        inStep(s, 1);
        assertTrue(s.serverTicks > 1_650, "ticks " + s.serverTicks);
    }

    /** A server that hangs costs the client ticks, not its frames, and it is level again afterwards. */
    @Test void lockstepWhenTheServerHangs() {
        StepSim s = lockstep(1);
        boolean[] done = new boolean[1];
        s.serverCost = t -> { if (!done[0] && t > 5_000 * MS) { done[0] = true; return 4_000 * MS; } return 3 * MS; };
        s.run(20_000);
        inStep(s, 1);
        assertTrue(s.clock.stats().cSkips > 0);
        assertTrue(s.serverTicks > 1_550, "ticks " + s.serverTicks);
    }

    /** What each lead costs, on the same uneven load (printed). */
    @Test void whatALeadCosts() {
        for (double load : new double[] {1, 2, 3}) for (int lead : new int[] {8, -8, 0, 1, 2}) {
            Random r = new Random(7);
            StepSim s = lead == -8 ? new StepSim(step(2), 100, 20) : lead == 8 ? new StepSim(step(8), 100, 20) : lockstep(lead);
            s.serverCost = t -> (long) (load * MS * (2 - 2 * Math.log(1 - r.nextDouble())));
            s.clientCost = t -> (long) (load * MS * (1 - 1.5 * Math.log(1 - r.nextDouble())) + (r.nextInt(200) == 0 ? 60 * MS : 0));
            s.drawCost = 4 * MS;
            s.run(120_000);
            System.out.printf(java.util.Locale.ROOT, "load x%.0f %-14s tps %5.1f  position age mean %.2f max %d%n", load,
                lead == 8 ? "stepLead 8" : lead == -8 ? "stepLead 2" : "lockstep " + lead, s.tps(), s.meanAge(), s.maxAge);
            assertEquals(0, s.clock.stats().lost);
        }
    }
}
