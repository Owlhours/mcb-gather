package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Lava, powder snow and berry bushes for the own walker. The palette has none of them: MOSS plays lava, GLASS powder snow, TORCH a grown bush.
 * As in the game's tables all three are cells to walk through; what the walker makes of them must not stay in the tables (the builder uses them).
 */
class WalkPlanHazardTest {
    static final int A = SimplePalette.AIR, S = SimplePalette.STONE, LAVA = SimplePalette.MOSS, SNOW = SimplePalette.GLASS, BUSH = SimplePalette.TORCH;
    static String bushName, bushBlock;

    @BeforeAll static void tables() {
        WalkPlanTest.tables();
        StateInfo.lava[LAVA] = true; StateInfo.walkThrough[LAVA] = true;
        StateInfo.powder[SNOW] = true; StateInfo.walkThrough[SNOW] = true;
        bushName = StateInfo.name[BUSH]; bushBlock = StateInfo.blockName[BUSH];
        StateInfo.name[BUSH] = "sweet_berry_bush[age=2]"; StateInfo.blockName[BUSH] = "sweet_berry_bush";
    }

    @AfterAll static void restore() {
        StateInfo.lava[LAVA] = false; StateInfo.walkThrough[LAVA] = false;
        StateInfo.powder[SNOW] = false; StateInfo.walkThrough[SNOW] = false;
        StateInfo.name[BUSH] = bushName; StateInfo.blockName[BUSH] = bushBlock;
    }

    /** The cells of the leg (not its start) the gather's alarm goes off at: GatherRun.hazardNear's box. */
    static int alarms(WalkPlanTest.Edit e, WalkPlan.Leg l) {
        int n = 0;
        for (int k = 1; k < l.length; k++) {
            boolean near = false;
            for (int dy = -1; dy <= 3; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) near |= at(e, l.xyz[3 * k] + dx, l.xyz[3 * k + 1] + dy, l.xyz[3 * k + 2] + dz) == LAVA;
            if (near) n++;
        }
        return n;
    }
    static int at(WalkPlanTest.Edit e, int x, int y, int z) { return e.at(x, y, z, y <= 0 ? S : A); }
    static int in(WalkPlanTest.Edit e, WalkPlan.Leg l, int state) {
        int n = 0;
        for (int k = 1; k < l.length; k++) if (at(e, l.xyz[3 * k], l.xyz[3 * k + 1], l.xyz[3 * k + 2]) == state || at(e, l.xyz[3 * k], l.xyz[3 * k + 1] + 1, l.xyz[3 * k + 2]) == state) n++;
        return n;
    }

    // ---- lava

    @Test void keepsClearOfLavaBesideTheWay() {
        // pools of lava in the ground on one side of the straight way, one a diagonal off it, and one running down a wall 3 above the feet
        for (WalkPlanTest.Edit e : new WalkPlanTest.Edit[] {
            (x, y, z, b) -> y == 0 && x >= 8 && x <= 12 && z >= 1 && z <= 3 ? LAVA : b,
            (x, y, z, b) -> y == 1 && x == 10 && z == 1 ? LAVA : b,
            (x, y, z, b) -> y == 4 && x == 10 && z == 1 ? LAVA : b}) {
            WalkPlan.Leg l = WalkPlanTest.world(e).plan(0, 1, 0, 20, 1, 0, 0);
            assertNotNull(l);
            assertTrue(l.arrives);
            assertEquals(0, alarms(e, l), "steps in reach of the alarm");
        }
    }

    @Test void goesPastLavaWhenThereIsNoOtherWay() {
        // a corridor 1 wide with lava behind an opening in its side
        WalkPlanTest.Edit e = (x, y, z, b) -> x == 10 && z == 1 && y == 1 ? LAVA : z != 0 && y >= 1 && y <= 4 ? S : b;
        WalkPlan.Leg l = WalkPlanTest.world(e).plan(0, 1, 0, 20, 1, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
        assertEquals(3, alarms(e, l));
    }

    @Test void aStartBesideLavaFindsItsWayOut() {
        // on a strip 1 wide with lava on both sides: every cell of it is in reach
        WalkPlanTest.Edit e = (x, y, z, b) -> y == 0 && z != 0 && Math.abs(z) <= 4 && Math.abs(x) <= 8 ? LAVA : b;
        WalkPlan.Leg l = WalkPlanTest.world(e).plan(0, 1, 0, 20, 1, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
        assertEquals(0, in(e, l, LAVA));
    }

    @Test void aWayPastLavaIsFoundWhenTheSearchForAnotherRunsOutOfBudget() {
        // a wall right across with one gap, lava beside the gap; plenty of ground to look through before it is paid for
        WalkPlanTest.Edit e = (x, y, z, b) -> x == 6 && y >= 1 && y <= 4 ? (z == 0 ? b : S) : x >= 7 && x <= 26 && y == 1 && (z == 1 || z == -1) ? LAVA : x >= 7 && x <= 26 && y >= 1 && y <= 4 && z != 0 ? S : b;
        WalkPlan p = WalkPlanTest.world(e);
        p.budget = 1000;
        WalkPlan.Leg l = p.plan(0, 1, 0, 30, 1, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
        assertEquals(1, p.harmTaken);
    }

    @Test void theFollowerDoesNotCutACornerBesideLava() {
        WalkPlanTest.Edit e = (x, y, z, b) -> y == 0 && x == 4 && z == 0 ? LAVA : b;
        WalkPlan p = WalkPlanTest.world(e);
        assertTrue(p.standable(3, 1, 1));
        assertFalse(p.cuttable(3, 1, 1));
        assertTrue(p.cuttable(2, 1, 1));
        // round the corner (2,2) of the way 1,0 -> 2,0 -> 2,1 -> 2,2 -> 3,2: steering from (2,0) at (3,2) would sweep (3,0) and (3,1)
        WalkPlan.Leg l = new WalkPlan.Leg();
        l.xyz = new int[] {1, 1, 0, 2, 1, 0, 2, 1, 1, 2, 1, 2, 3, 1, 2}; l.length = 5;
        l.move = new byte[] {Nav.WALK, Nav.WALK, Nav.WALK, Nav.WALK, Nav.WALK};
        assertEquals(4, WalkFollow.aim(l, 2, p::standable));
        assertEquals(3, WalkFollow.aim(l, 2, p::cuttable));
    }

    /** (a portal in the Nether) */
    @Test void aStateMarkedShutIsNoWayThrough() {
        // two of it one over the other across a corridor 1 wide
        WalkPlanTest.Edit e = (x, y, z, b) -> x == 10 && z == 0 && (y == 1 || y == 2) ? BUSH : (z != 0 || y > 2) && y >= 1 && y <= 6 ? S : b;
        WalkPlan p = WalkPlanTest.world(e);
        p.blocks = 0;
        assertTrue(p.plan(0, 1, 0, 20, 1, 0, 0).arrives);
        p.shut(BUSH);
        WalkPlan.Leg l = p.plan(0, 1, 0, 20, 1, 0, 0);
        assertTrue(l == null || !l.arrives);
        assertTrue(StateInfo.walkThrough[BUSH], "the builder's table is as it was");
    }

    // ---- powder snow

    /** Powder snow {@code deep} deep under the ground's surface (y = 0), within r of the middle. */
    static WalkPlanTest.Edit drift(int r, int deep) { return (x, y, z, b) -> Math.abs(x) <= r && Math.abs(z) <= r && y <= 0 && y > -deep ? SNOW : b; }

    @Test void neverIntoPowderSnow() {
        WalkPlanTest.Edit e = (x, y, z, b) -> y == 0 && x >= 6 && x <= 9 && Math.abs(z) <= 6 ? SNOW : b;
        WalkPlan.Leg l = WalkPlanTest.world(e).plan(0, 1, 0, 16, 1, 0, 0);
        assertNotNull(l);
        for (int k = 1; k < l.length; k++) assertTrue(at(e, l.xyz[3 * k], l.xyz[3 * k + 1] - 1, l.xyz[3 * k + 2]) != SNOW && at(e, l.xyz[3 * k], l.xyz[3 * k + 1], l.xyz[3 * k + 2]) != SNOW);
    }

    /** Sunk to the floor of a drift: breaks what snowAt says until nothing is left round the body, then walks and digs legs to the goal. */
    static int legsOut(int r, int deep, int goal, boolean digAlways) {
        java.util.Set<String> gone = new java.util.HashSet<>();
        WalkPlanTest.Edit d = drift(r, deep);
        WalkPlan p = WalkPlanTest.world((x, y, z, b) -> gone.contains(x + "," + y + "," + z) ? A : d.at(x, y, z, b));
        int x = 0, y = 1 - deep, z = 0;
        p.mineRule = (a, b, c) -> 8;
        int[] hole = null;
        for (int[] c; (c = p.snowAt(x, y, z)) != null; hole = c) {
            if (hole != null) assertTrue(c[1] < hole[1], "head first");
            assertTrue(gone.add(c[0] + "," + c[1] + "," + c[2]));
        }
        assertNotNull(hole);
        p.invalidate();
        p.mineRule = digAlways ? (a, b, c) -> 8 : p.outOfSnow((a, b, c) -> 8, hole[0], hole[1], hole[2]);
        for (int legs = 1; legs < 12; legs++) {
            WalkPlan.Leg l = p.plan(x, y, z, goal, 1, 0, 1);
            if (l == null) return -1;
            for (int k = 1; k < l.length; k++) if (l.move[k] == Nav.MINE) {
                int px = l.xyz[3 * k - 3], py = l.xyz[3 * k - 2], pz = l.xyz[3 * k - 1], cx = l.xyz[3 * k], cy = l.xyz[3 * k + 1], cz = l.xyz[3 * k + 2];
                for (int yy = py + 2; yy > -9; yy--) for (int[] c : new int[][] {{px, pz}, {cx, cz}}) if (WalkStairs.breaks(px, py, pz, cx, cy, cz, c[0], yy, c[1])) gone.add(c[0] + "," + yy + "," + c[1]);
            }
            p.invalidate();
            x = l.endX(); y = l.endY(); z = l.endZ();
            if (l.arrives) return legs;
        }
        return -1;
    }

    @Test void outOfADrift() {
        assertTrue(legsOut(2, 1, 20, true) > 0, "1 deep");
        assertTrue(legsOut(2, 2, 20, true) > 0, "2 deep");
        assertTrue(legsOut(3, 4, 20, true) > 0, "4 deep");
        // the goal too far for the walk to dig: the hole itself may still be dug out of
        assertTrue(legsOut(2, 2, 150, false) > 0, "2 deep, far goal");
        assertTrue(legsOut(6, 3, 150, false) > 0, "a wide one, far goal");
    }

    @Test void snowAtIsTheBodysOwnColumn() {
        WalkPlan p = WalkPlanTest.world(drift(2, 3));
        assertArrayEquals(new int[] {0, 0, 0}, p.snowAt(0, -1.5, 0), "sinking: the feet in the cell at -2, the head in the one at 0");
        assertArrayEquals(new int[] {0, 0, 0}, p.snowAt(0, 0.4, 0));
        assertNull(p.snowAt(0, 1, 0), "over it");
        assertNull(p.snowAt(5, 1, 0));
    }

    @Test void wadesOutOnTheLevelWhereTheSnowMayNotBeBroken() {
        // snow lying on the ground, head high: the floor under it is the ground outside
        WalkPlanTest.Edit e = (x, y, z, b) -> x == 0 && z == 0 && (y == 1 || y == 2) ? SNOW : b;
        WalkPlan.Leg l = WalkPlanTest.world(e).plan(0, 1, 0, 20, 1, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
    }

    // ---- berry bushes

    @Test void roundABerryPatchAndOutOfOne() {
        WalkPlanTest.Edit e = (x, y, z, b) -> y == 1 && x >= 6 && x <= 9 && Math.abs(z) <= 3 ? BUSH : b;
        WalkPlan p = WalkPlanTest.world(e);
        WalkPlan.Leg l = p.plan(0, 1, 0, 16, 1, 0, 0);
        assertNotNull(l);
        assertEquals(0, in(e, l, BUSH));
        l = p.plan(7, 1, 0, 16, 1, 0, 0);   // a start inside
        assertNotNull(l);
        assertTrue(l.arrives);
        WalkPlan q = WalkPlanTest.world((x, y, z, b) -> y >= 1 && y <= 4 && z != 0 ? S : y == 1 && x == 5 ? BUSH : b);
        l = q.plan(0, 1, 0, 10, 1, 0, 0);
        assertNotNull(l, "through it where there is no other way");
        assertTrue(l.arrives);
    }

    // ---- the builder's tables

    @Test void theTablesAreTheBuildersAgainAfterEveryQuestion() {
        boolean[] hazard = StateInfo.hazard.clone(), walk = StateInfo.walkThrough.clone();
        byte[] rung = StateInfo.rung.clone();
        boolean[] seen = new boolean[3];
        WalkPlan p = new WalkPlan((x, y, z) -> {
            seen[0] |= StateInfo.hazard[LAVA] && !StateInfo.walkThrough[LAVA]; seen[1] |= StateInfo.hazard[SNOW] && !StateInfo.walkThrough[SNOW]; seen[2] |= StateInfo.rung[BUSH] == 1;
            return y <= 0 ? S : A;
        });
        p.rung(BUSH);
        for (int q = 0; q < 5; q++) {
            Arrays.fill(seen, false);
            p.invalidate();
            switch (q) {
                case 0 -> p.plan(0, 1, 0, 20, 1, 0, 0);
                case 1 -> p.plan(0, 1, 0, 20, 30, 0, 0);
                case 2 -> p.standable(0, 1, 0);
                case 3 -> p.swimCell(0, 1, 0);
                default -> { p.mineRule = (x, y, z) -> { throw new IllegalStateException("the game went away"); }; try { p.plan(0, 1, 0, 9, -5, 0, 1); } catch (IllegalStateException x) { /* as it should */ } }
            }
            assertTrue(seen[0] && seen[1] && seen[2], "marked while question " + q + " runs");
            assertArrayEquals(hazard, StateInfo.hazard, "question " + q);
            assertArrayEquals(walk, StateInfo.walkThrough);
            assertArrayEquals(rung, StateInfo.rung);
        }
    }

    /** The own miner asks planToAny: it must not walk through lava or powder snow either, though the tables call both air. */
    @Test void theMinersRoutesKeepOutToo() {
        for (int what : new int[] {LAVA, SNOW}) {
            WalkPlanTest.Edit e = (x, y, z, base) -> x >= 4 && x <= 6 && Math.abs(z) <= 6 && y == 1 ? what : base;
            WalkPlan.Leg l = WalkPlanTest.world(e).planToAny(0, 1, 0, new int[] {10, 1, 0}, 1);
            assertNotNull(l);
            assertEquals(0, in(e, l, what), StateInfo.name[what]);
        }
    }
}
