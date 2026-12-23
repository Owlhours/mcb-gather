package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

/** {@link StepClock}, {@link StepPace} and {@link mcb.game.GameClock} together, asked in the order ClientRate.skip asks them. */
class StepHoldSimTest {
    static final long MS = StepSim.MS;

    /** Every way the client is started: plain (lead 8, 2) and lockstep (0, 1), 100 and 200 TPS, 20 and 50 frames. */
    interface Case { void run(StepSim s, int lead, String name); }

    static void each(Case c) {
        for (int tps : new int[] {100, 200}) for (int fps : new int[] {20, 50}) for (int lead : new int[] {8, 2, -1, -2}) {
            boolean lock = lead < 0;
            int l = lock ? -1 - lead : lead;
            StepSim s = new StepSim(StepClockTest.step(l), tps, fps);
            s.lockstep = lock;
            c.run(s, l, (lock ? "lockstep " : "stepLead ") + l + " tps " + tps + " fps " + fps);
        }
    }

    static void inStep(StepSim s, int lead, String name) {
        assertEquals(0, s.clock.stats().lost, name);
        assertEquals(0, s.clock.stats().runOnTicks, name);
        assertTrue(s.maxBehind <= lead + 1 && s.maxAhead <= 1, name + ": behind " + s.maxBehind + " ahead " + s.maxAhead);
        assertEquals(s.clientTicks, s.clock.ticks(), name);
        // (the first tick changes the clock over and adds nothing)
        assertEquals((s.clientTicks - 1) * 50, s.game.ms() - s.gameFrom, name + ": game clock");
    }

    /** A 5 s search is 100 client ticks at any tick rate; the server follows; right after it, full speed. */
    @Test void aSearchRunsAt1xAndFullSpeedFollows() {
        each((s, lead, name) -> {
            s.search = t -> t >= 5_000 * MS && t < 10_000 * MS;
            s.run(5_000);
            long c0 = s.clientTicks, st0 = s.serverTicks;
            double free = c0 / 5.0;
            s.run(5_000);
            long c1 = s.clientTicks, st1 = s.serverTicks;
            assertEquals(100.0, c1 - c0, 2, name + ": ticks in the search");
            assertEquals(100.0, st1 - st0, lead + 3, name + ": the server's");
            s.run(200);
            assertTrue(s.clientTicks - c1 >= free * .2 * .7, name + ": right after " + (s.clientTicks - c1) + " of " + free * .2);
            s.run(4_800);
            assertTrue((s.clientTicks - c1) / 5.0 > .97 * free, name + ": after " + (s.clientTicks - c1) / 5.0 + " before " + free);
            inStep(s, lead, name);
        });
    }

    /** Baritone's usual: many short searches, each begun by a client tick. At 1x a search costs len / 50 ticks, rounded
     *  down (the tick after that finds it done); here the same, or one less when a frame comes late. */
    @Test void manyShortSearches() {
        for (int len : new int[] {30, 120, 500, 2_000}) each((s, lead, name) -> {
            long[] at = {500, -1, 0}, sum = {0, 0};   // next begin; end of the one under way; the client's ticks at its begin
            s.search = t -> {
                if (at[1] < 0 && t >= at[0] * MS) { at[1] = t + len * MS; at[2] = s.clientTicks; at[0] += 3_000; }
                if (at[1] >= 0 && t >= at[1]) { at[1] = -1; sum[0] += s.clientTicks - at[2]; sum[1]++; }
                return at[1] >= 0;
            };
            s.run(180_000);
            assertEquals(60, sum[1], name);
            double each = sum[0] / 60.0;
            assertTrue(each <= len / 50 + .1 && each >= len / 50 - 1, name + " len " + len + ": " + each);
            inStep(s, lead, name);
        });
    }

    /** A tree scan of 95 s, over the 60 s after which the server gives a silent client up. */
    @Test void aScanLongerThanTheServersMinute() {
        each((s, lead, name) -> {
            s.search = t -> t >= 5_000 * MS && t < 100_000 * MS;
            s.run(110_000);
            assertTrue(s.leftOut > 1_000, name);
            inStep(s, lead, name);
        });
    }

    /** Uneven load, stalls of either thread inside and outside searches: nothing lost, none stuck. */
    @Test void unevenLoadAndStalls() {
        for (int seed = 0; seed < 5; seed++) {
            int sd = seed;
            each((s, lead, name) -> {
                Random r = new Random(sd);
                s.serverCost = t -> (long) (MS * (2 - 4 * Math.log(1 - r.nextDouble()))) + (r.nextInt(2000) == 0 ? 4_000 * MS : 0);
                s.clientCost = t -> (long) (MS * (1 - 3 * Math.log(1 - r.nextDouble()))) + (r.nextInt(2000) == 0 ? 8_000 * MS : 0);
                s.search = t -> t / MS / 700 % 3 == 0;
                long c = 0;
                for (int i = 0; i < 12; i++) { s.run(20_000); assertTrue(s.clientTicks > c, name + ": stuck"); c = s.clientTicks; }
                inStep(s, lead, name);
            });
        }
    }

    /** A walk into land that is made in wall time, 8 blocks a second (a loaded node): enough for 1x (4.7), not for 100 TPS
     *  (23). Without the hold the bot comes to the edge; with it the land stays ahead of it as at 1x. */
    @Test void aWalkDoesNotOutrunTheWorld() {
        for (boolean hold : new boolean[] {false, true}) each((s, lead, name) -> {
            double[] edge = {8 * 16}, least = {1e9};
            long[] last = {0};
            s.search = t -> {
                double at = s.clientTicks * .235;
                edge[0] = Math.min(at + 8 * 16, edge[0] + (t - last[0]) / 1e9 * 8);
                last[0] = t;
                least[0] = Math.min(least[0], edge[0] - at);
                int me = (int) (at / 16), end = (int) (edge[0] / 16);
                return hold && StepPace.gap((x, z) -> x < end, me, 0, StepPace.near(8));
            };
            s.run(60_000);
            if (hold) {
                assertTrue(least[0] > 64, name + ": the edge came to " + least[0]);
                assertTrue(s.clientTicks * .235 > 7.5 * 60, name + ": walked " + s.clientTicks * .235);   // (as fast as the land comes)
                inStep(s, lead, name);
            } else assertTrue(least[0] < 16, name + ": " + least[0]);
        });
    }

    /** Printed: how far behind the client is, without searches, and between them. */
    @Test void howFarBehind() {
        for (int k = 0; k < 2; k++) {
            boolean on = k == 1;
            each((s, lead, name) -> {
                if (!name.contains("tps 100")) return;
                Random r = new Random(3);
                s.serverCost = t -> (long) (MS * (1 - 2 * Math.log(1 - r.nextDouble())));
                s.search = t -> on && t / MS % 1_000 < 200;
                s.run(120_000);
                StepStats st = s.clock.stats();
                System.out.printf(java.util.Locale.ROOT, "%-28s %-9s tps %5.1f  behind p50 %d max %d  position age mean %.2f max %d%n", name,
                    on ? "searches" : "none", s.tps(), st.behind.pct(.5), st.behind.max(), s.meanAge(), s.maxAge);
            });
        }
    }
}
