package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mcb.gather.BlazeRoom.Is;
import org.junit.jupiter.api.Test;

/** {@link BlazeRoom} with nobody shooting: the platform known in all four directions, the room built whole, nothing sees into the cell. Under fire: BuildRoomTest. */
class BlazeRoomTest {
    static final int[][] WAYS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** The spawner's platform by the numbers of 26.2's NetherFortressPieces.MonsterThrone, seen by a bot that looks (inX, inZ) up the steps, and a bridge. */
    static final class Site implements BlazeRoom.World {
        final BlazeFight.Room r;
        final Map<List<Integer>, Is> m = new HashMap<>();

        Site(int[] way) {
            r = new BlazeFight.Room(-20 + 0.5, 70, 33 + 0.5, way[0], way[1]);
            int[][] boxes = {{1, 0, 0, 5, 1, 7}, {1, 2, 1, 5, 2, 7}, {1, 3, 2, 5, 3, 7}, {1, 4, 3, 5, 4, 7}, {1, 2, 0, 1, 4, 2}, {5, 2, 0, 5, 4, 2}, {1, 5, 2, 1, 5, 3},
                {5, 5, 2, 5, 5, 3}, {0, 5, 3, 0, 5, 8}, {6, 5, 3, 6, 5, 8}, {1, 5, 8, 5, 5, 8}};
            for (int[] b : boxes) fill(b[2] - 5, b[1] - 5, b[0] - 3, b[5] - 5, b[4] - 5, b[3] - 3, Is.FULL);
            int[][] fences = {{1, 6, 3, 1, 6, 3}, {5, 6, 3, 5, 6, 3}, {0, 6, 3, 0, 6, 8}, {6, 6, 3, 6, 6, 8}, {1, 6, 8, 5, 6, 8}, {1, 7, 8, 5, 7, 8}, {2, 8, 8, 4, 8, 8}};
            for (int[] b : fences) fill(b[2] - 5, b[1] - 5, b[0] - 3, b[5] - 5, b[4] - 5, b[3] - 3, Is.OTHER);
            fill(0, 0, 0, 0, 0, 0, Is.FULL);
            fill(-24, -5, -2, -6, -4, 2, Is.FULL);
            for (int s = -2; s <= 2; s += 4) fill(-24, -3, s, -6, -3, s, Is.FULL);
        }

        void fill(int a, int y, int c, int a2, int y2, int c2, Is k) { for (int i = a; i <= a2; i++) for (int j = y; j <= y2; j++) for (int l = c; l <= c2; l++) { int[] b = r.block(i, j, l); m.put(List.of(b[0], b[1], b[2]), k); } }
        @Override public Is at(int x, int y, int z) { return m.getOrDefault(List.of(x, y, z), Is.AIR); }
    }

    /** Walks and builds without a blaze until it fights; the blocks put. */
    static int build(Site s, BlazeRoom b, int until) {
        double[] p = s.r.world(-18, s.r.y() - 3, 0);
        double vy = 0;
        int put = 0;
        for (int t = 0; t < 4000; t++) {
            BlazeRoom.Act a = b.tick(new BlazeFight.Me(p[0], p[1], p[2], 20, true), List.of(), List.of(), List.of(), List.of(), s);
            if ((until == 0 ? b.closedAt() : b.roofedAt()) >= 0) return put;
            boolean ground = solid(s, p[0], p[1] - 0.01, p[2]);
            double gx = a.goX(), gz = a.goZ();
            boolean walk = a.what() == BlazeRoom.Do.GO;
            if (a.what() == BlazeRoom.Do.FIGHT) { walk = a.fight().what() == BlazeFight.Do.GO; gx = a.fight().goX(); gz = a.fight().goZ(); }
            if (a.jump() && ground) vy = 0.42;
            if (walk) {
                double dx = gx - p[0], dz = gz - p[2], g = Math.hypot(dx, dz), k = g < 0.05 ? 0 : Math.min(0.21, g) / g;
                if (!solid(s, p[0] + dx * k, p[1] + 0.001, p[2] + dz * k)) { p[0] += dx * k; p[2] += dz * k; }
            }
            double ny = p[1] + vy;
            if (vy <= 0 && solid(s, p[0], ny - 0.001, p[2])) { p[1] = Math.floor(ny - 0.001) + 1; vy = 0; } else p[1] = ny;
            vy = (vy - 0.08) * 0.98;
            assertTrue(p[1] > s.r.y() - 3.5, "it fell");
            if (a.what() != BlazeRoom.Do.PLACE) continue;
            assertEquals(Is.AIR, s.at(a.cell()[0], a.cell()[1], a.cell()[2]));
            assertTrue(s.at(a.against()[0], a.against()[1], a.against()[2]) != Is.AIR, "put against nothing: " + java.util.Arrays.toString(a.cell()));
            double d = Math.sqrt(Math.pow(a.lookX() - p[0], 2) + Math.pow(a.lookY() - p[1] - 1.62, 2) + Math.pow(a.lookZ() - p[2], 2));
            assertTrue(d <= 4.5, "out of reach: " + d);
            s.m.put(List.of(a.cell()[0], a.cell()[1], a.cell()[2]), a.slab() ? Is.SLAB : Is.FULL);
            put++;
        }
        throw new AssertionError("not built: at " + (s.r.in(p[0], p[2])) + " " + (p[1] - s.r.y()) + ", missing " + java.util.Arrays.toString(BlazeRoom.missing(s, s.r)));
    }

    private static boolean solid(Site s, double x, double y, double z) {
        Is k = s.at((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        return k == Is.FULL || k == Is.OTHER;
    }

    @Test void thePlatformIsFoundFromEverySide() {
        for (int[] w : WAYS) {
            Site s = new Site(w);
            assertEquals(s.r, BlazeRoom.find(s, -20, 70, 33));
            double[] p = s.r.world(-15, 67, 0.4), beside = s.r.world(-15, 67, 5), behind = s.r.world(6, 70, 0);
            assertTrue(BlazeRoom.canStart(s, s.r, p[0], p[1], p[2]));
            assertFalse(BlazeRoom.canStart(s, s.r, beside[0], beside[1], beside[2]));
            assertFalse(BlazeRoom.canStart(s, s.r, behind[0], behind[1], behind[2]));
            s.fill(-9, -3, 0, -9, -2, 0, Is.FULL);
            assertFalse(BlazeRoom.canStart(s, s.r, p[0], p[1], p[2]), "a wall across the bridge");
        }
        Site s = new Site(WAYS[0]);
        s.fill(2, -1, 1, 2, -1, 1, Is.AIR);
        assertNull(BlazeRoom.find(s, -20, 70, 33), "a hole in the floor");
    }

    /** A line that cuts a hundredth off a corner is stopped by it. */
    @Test void aCornerStopsTheLine() {
        BlazeRoom.World corner = (x, y, z) -> x == 0 && z == 0 ? Is.FULL : Is.AIR;
        for (double from = 0; from < 0.1; from += 0.013) {   // (wherever along the line one begins)
            assertFalse(BlazeRoom.free(corner, -3.01 + from, 0.5, 5 - from, 6.99, 0.5, -5), "in at x 0.99, out at x 1");
            assertTrue(BlazeRoom.free(corner, -2.99 + from, 0.5, 5 - from, 7.01, 0.5, -5), "a hundredth beside it");
        }
        BlazeRoom.World slab = (x, y, z) -> x == 0 ? Is.SLAB : Is.AIR;
        assertTrue(BlazeRoom.free(slab, -2, 0.4, 0.5, 3, 0.4, 0.5), "under an upper slab");
        assertFalse(BlazeRoom.free(slab, -2, 0.6, 0.5, 3, 0.6, 0.5));
    }

    @Test void theWholeRoomIsBuilt() {
        for (int[] w : WAYS) for (boolean low : new boolean[] {false, true}) {
            Site s = new Site(w);
            int[] n = BlazeRoom.missing(s, s.r);
            int put = build(s, new BlazeRoom(s.r, new BlazeRoom.Tactics(true, true, 1, low, 14)), 1);
            assertArrayEquals(new int[2], BlazeRoom.missing(s, s.r));
            assertEquals(n[0] + n[1] + (low ? 3 : 0), put);
            assertNotNull(BlazeRoom.find(s, -20, 70, 33), "known again when the room stands");
        }
    }

    /** The cell alone hides the bot: no straight line from a place where a blaze's eyes can be, on the platform, over it or round it, to those of the standing bot. */
    @Test void nothingSeesIntoTheCellWithoutARoof() {
        Site s = new Site(WAYS[0]);
        build(s, new BlazeRoom(s.r), 0);
        for (double c = -1.15; c <= 1.2; c += 0.23) {
            double[] me = s.r.world(-3.9, 71.62, c);
            // (off the round numbers: a line exactly along the edge where two blocks meet goes between them, and is nothing's line of sight)
            for (double a = -9.013; a <= 9; a += 0.3) for (double y = -5.007; y <= 11; y += 0.3) for (double e = -9.019; e <= 9; e += 0.3) {
                if (Math.abs(a) < 2.6 && Math.abs(e) < 2.6 && y < 1.53 || a > -5.6 && a < -2.4 && Math.abs(e) < 2.5 && y < 2.9) continue;   // (its eyes are never lower there; in the cell itself)
                double[] b = s.r.world(a, 70 + y, e);
                assertFalse(BlazeRoom.free(s, b[0], b[1], b[2], me[0], me[1], me[2]), a + " " + y + " " + e + " sees " + c);
            }
        }
    }
}
