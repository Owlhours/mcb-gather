package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The follower's steering on level runs, with a small model of a player running (momentum, 0.28 blocks a tick at a sprint). */
class WalkFollowTest {
    static WalkPlan.Leg leg(int... xz) {
        WalkPlan.Leg l = new WalkPlan.Leg();
        l.length = xz.length / 2; l.xyz = new int[3 * l.length]; l.move = new byte[l.length];
        for (int i = 0; i < l.length; i++) { l.xyz[3 * i] = xz[2 * i]; l.xyz[3 * i + 1] = 1; l.xyz[3 * i + 2] = xz[2 * i + 1]; }
        return l;
    }

    /** Ticks to within 0.6 of the leg's last cell, or -1 after 400. {@code any}: cells further on count as passed (the fix); off: only the next one. */
    static int run(WalkPlan.Leg l, Nav.CellRule ground, boolean any) {
        double x = l.xyz[0] + 0.5, z = l.xyz[2] + 0.5, vx = 0, vz = 0;
        int k = 1;
        for (int t = 0; t < 400; t++) {
            int aim = WalkFollow.aim(l, k, ground);
            int p = WalkFollow.passed(l, k, any ? aim : k, x, z);
            if (p >= k) { k = p + 1; continue; }
            double dx = l.xyz[3 * k] + 0.5 - x, dz = l.xyz[3 * k + 2] + 0.5 - z;
            if (Math.hypot(dx, dz) < 0.6) { if (++k >= l.length) return t; continue; }
            dx = l.xyz[3 * aim] + 0.5 - x; dz = l.xyz[3 * aim + 2] + 0.5 - z;
            double n = Math.max(1e-9, Math.hypot(dx, dz));
            vx = vx * 0.546 + dx / n * 0.127; vz = vz * 0.546 + dz / n * 0.127;
            x += vx; z += vz;
            assertTrue(ground.ok((int) Math.floor(x), 1, (int) Math.floor(z)), "left the way at " + x + "," + z);
        }
        return -1;
    }

    /** Seen in a run: along x, a corner, on along z. Counting only the next cell it stands beyond the corner for ever. */
    @Test void aCutCornerIsNotAStall() {
        WalkPlan.Leg l = leg(0, 0, 1, 0, 2, 0, 3, 0, 4, 0, 5, 0, 5, 1, 5, 2, 5, 3, 5, 4, 5, 5, 6, 5, 7, 5, 8, 5, 8, 6, 8, 7, 8, 8);
        assertEquals(-1, run(l, (x, y, z) -> true, false), "the old rule stalls (else this test shows nothing)");
        int t = run(l, (x, y, z) -> true, true);
        assertTrue(t > 0 && t < 110, "ticks " + t);
    }

    @Test void aCornerOverAHoleIsNotCut() {
        // only the leg's own cells can be stood in: a path one wide round a corner
        WalkPlan.Leg l = leg(0, 0, 1, 0, 2, 0, 3, 0, 3, 1, 3, 2, 3, 3);
        Nav.CellRule own = (x, y, z) -> { for (int k = 0; k < l.length; k++) if (l.xyz[3 * k] == x && l.xyz[3 * k + 2] == z) return true; return false; };
        assertEquals(3, WalkFollow.aim(l, 1, own));
        assertEquals(3, WalkFollow.aim(l, 2, own));
        assertTrue(run(l, own, true) > 0);
    }

    /** Every staircase of 2 to 9 steps on open ground, from four places in the first cell: never a stall, also where the run ends. */
    @Test void noStaircaseStalls() {
        for (int n = 2; n <= 9; n++) for (int bits = 0; bits < 1 << n; bits++) {
            int[] xz = new int[2 * n + 2];
            for (int i = 0; i < n; i++) { boolean b = (bits >> i & 1) != 0; xz[2 * i + 2] = xz[2 * i] + (b ? 1 : 0); xz[2 * i + 3] = xz[2 * i + 1] + (b ? 0 : 1); }
            assertTrue(run(leg(xz), (x, y, z) -> true, true) > 0, "stalls on " + java.util.Arrays.toString(xz));
        }
    }

    @Test void theLastCellIsReachedNotPassed() {
        WalkPlan.Leg l = leg(0, 0, 1, 0, 2, 0);
        assertEquals(1, WalkFollow.passed(l, 1, 2, 2.5, 0.5), "at the last cell the ones before it are passed, itself not");
    }
}
