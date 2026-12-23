package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Places where other bots got stuck (Baritone B#, mineflayer-pathfinder MP# issues), as made-up
 * worlds for the own walking planner. The palette has no lava: MOSS plays it here.
 */
class WalkPlanPriorArtTest {
    static final int A = SimplePalette.AIR, S = SimplePalette.STONE, W = SimplePalette.WATER, LAVA = SimplePalette.MOSS;

    @BeforeAll static void tables() {
        WalkPlanTest.tables();
        StateInfo.hazard[LAVA] = true;
    }

    @AfterAll static void restore() {
        StateInfo.hazard[LAVA] = false;
    }

    static WalkPlan world(WalkPlanTest.Edit e) { return WalkPlanTest.world(e); }

    /** B#1560: a diagonal step whose corner cell is lava burns. Lava at every other cell of a diagonal band, walkable ground between. */
    @Test void aDiagonalStepDoesNotClipLava() {
        WalkPlan p = world((x, y, z, base) -> y == 1 && (x == 5 && z <= 0 || x == 6 && z >= 1) && Math.abs(z) <= 12 ? LAVA : base);
        WalkPlan.Leg l = p.plan(0, 1, 0, 12, 1, 0, 0);
        assertNotNull(l);
        for (int k = 1; k < l.length; k++) {
            int ax = l.xyz[3 * k - 3], az = l.xyz[3 * k - 1], bx = l.xyz[3 * k], bz = l.xyz[3 * k + 2];
            if (ax != bx && az != bz) for (int[] c : new int[][] {{ax, bz}, {bx, az}})
                assertFalse((c[0] == 5 && c[1] <= 0 || c[0] == 6 && c[1] >= 1) && Math.abs(c[1]) <= 12, "clips lava at " + c[0] + "," + c[1]);
        }
    }

    /** Bank freeze: banks 2 above the water all round: not left with a jump; with digging allowed a step is cut and it gets out. */
    @Test void aHighBankIsDugNotJumped() {
        WalkPlan p = world((x, y, z, base) -> Math.abs(x) <= 6 && Math.abs(z) <= 6 && y > -8 && y <= 0 ? (y <= -1 ? W : A) : base);
        WalkPlan.Leg l = p.plan(0, -1, 0, 14, 1, 0, 0);
        if (l != null) assertFalse(l.arrives, "no way out without digging or blocks");
        p.mineRule = (x, y, z) -> 10;
        l = p.plan(0, -1, 0, 14, 1, 0, 0);
        assertNotNull(l, "cut a step into the bank");
        assertTrue(l.arrives);
    }

    /** MP#54: a jump in water is too low to put a block under itself: no pillar starts in a water cell. */
    @Test void noPillarFromWater() {
        WalkPlan p = world((x, y, z, base) -> Math.abs(x) <= 6 && Math.abs(z) <= 6 && y > -8 && y <= 0 ? (y <= -1 ? W : A) : base);
        p.blocks = 30;
        WalkPlan.Leg l = p.plan(0, -1, 0, 14, 1, 0, 0);
        if (l == null) return;
        for (int k = 1; k < l.length; k++) if (l.move[k] == Nav.PILLAR) {
            int ax = l.xyz[3 * k - 3], ay = l.xyz[3 * k - 2], az = l.xyz[3 * k - 1];
            assertFalse(Math.abs(ax) <= 6 && Math.abs(az) <= 6 && ay <= -1, "pillar out of water at " + ax + "," + ay + "," + az);
        }
    }

    /** B#1200: a pillar needs its head room: under a ceiling 3 up the pillar starts beside it, not below. */
    @Test void noPillarUnderALowCeiling() {
        // a ledge 4 up from x = 8 on; a roof over x 0..6 at y = 4: only column 7 is open
        WalkPlan p = world((x, y, z, base) -> x >= 8 && y <= 4 ? S : x >= -12 && x <= 6 && Math.abs(z) <= 12 && y == 4 ? S : base);
        p.blocks = 12;
        WalkPlan.Leg l = p.plan(0, 1, 0, 11, 5, 0, 0);
        assertNotNull(l);
        for (int k = 1; k < l.length; k++) if (l.move[k] == Nav.PILLAR)
            assertFalse(l.xyz[3 * k] >= -12 && l.xyz[3 * k] <= 6 && Math.abs(l.xyz[3 * k + 2]) <= 12 && l.xyz[3 * k + 1] >= 3 && l.xyz[3 * k + 1] <= 5, "into the roof");
    }

    /** B#3995: digging the block under its own feet over a deep hole: a shaft down never opens into a fall that hurts. */
    @Test void aShaftDownDoesNotOpenIntoACave() {
        // ground 3 thick (y -2..0), below it a cave 20 high; the goal is on the cave's floor
        WalkPlan p = world((x, y, z, base) -> y < -2 && y > -22 ? A : base);
        p.mineRule = (x, y, z) -> 10;
        WalkPlan.Leg l = p.plan(0, 1, 0, 6, -21, 0, 0);
        if (l == null) return;
        for (int k = 1; k < l.length; k++) assertTrue(l.xyz[3 * k - 2] - l.xyz[3 * k + 1] <= 3, "falls " + (l.xyz[3 * k - 2] - l.xyz[3 * k + 1]) + " at step " + k);
    }

    /** B#5182, B#209: asked while in mid-air (a jump, a fall): the start cell has nothing under it. The leg must not begin with a walk through the air. */
    @Test void aStartInMidAirGetsALegFromTheGround() {
        WalkPlan p = world(null);
        WalkPlan.Leg l = p.plan(0, 2, 0, 10, 1, 0, 0);
        assertNotNull(l, "one block above flat ground is not a dead end");
        assertTrue(l.arrives);
    }

    /** B#4921, B#3926: the client has loaded only up to x = 70 and the goal is 300 away: legs reach the loaded edge and then hold, they do not turn back. */
    @Test void atTheLoadedEdgeItDoesNotTurnBack() {
        WalkPlan p = world((x, y, z, base) -> x > 70 ? S : base);
        int x = 0, y = 1, z = 0, best = 0;
        for (int n = 0; n < 8; n++) {
            WalkPlan.Leg l = p.plan(x, y, z, 300, 1, 0, 2);
            if (l == null) break;
            x = l.endX(); y = l.endY(); z = l.endZ(); best = Math.max(best, x);
            assertTrue(x >= best - 10, "leg " + n + " turned back from x " + best + " to " + x + "," + z);
        }
        assertTrue(best >= 60, "got to x " + best);
    }

    /** A leg that was cut short (a stall, a push) does not count as walked: the next one goes straight on, however often. */
    @Test void aLegCutShortDoesNotTurnTheNextOneAway() {
        WalkPlan p = world(null);
        for (int n = 0; n < 10; n++) {
            WalkPlan.Leg l = p.plan(n % 2, 1, 0, 300, 1, 0, 1);
            assertNotNull(l);
            assertTrue(l.endX() >= 35, "replan " + n + " went to " + l.endX() + "," + l.endZ());
        }
    }

    /** B#114, B#4653: a wall 240 wide on the way, the same both ways round: it picks a side and keeps to it. */
    @Test void aTieRoundAWallDoesNotBounce() {
        WalkPlan p = world((x, y, z, base) -> x >= 30 && x <= 32 && Math.abs(z) <= 120 && y >= 1 && y <= 30 ? S : base);
        int x = 0, y = 1, z = 0, n = 0;
        java.util.List<String> ends = new java.util.ArrayList<>();
        while (n++ < 24) {
            WalkPlan.Leg l = p.plan(x, y, z, 200, 1, 0, 2);
            assertNotNull(l, "leg " + n);
            x = l.endX(); y = l.endY(); z = l.endZ(); ends.add(x + "," + z);
            if (l.arrives) break;
        }
        assertEquals(200, x, 2.0, "arrived; leg ends " + ends);
    }
}
