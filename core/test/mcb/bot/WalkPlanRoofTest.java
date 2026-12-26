package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Goals on the way: a way back under a roof, and near as a distance only for the walk's own goal. */
class WalkPlanRoofTest {
    @BeforeAll static void tables() { WalkPlanTest.tables(); }

    /** A ledge in a cave whose floor is 3 lower all round, no way back up; stairs on the ledge lead up to the open ground (y 9). */
    @Test void theStairsOutNotTheOneWayPit() {
        WalkPlan p = WalkPlanTest.world((x, y, z, base) -> {
            boolean rock = y <= -3 || y < 9 && (Math.abs(x) <= 3 && Math.abs(z) <= 3 && y <= 0 || (z == 3 && x >= -3 && x <= 5 ? y >= 1 && y <= x + 3 : y >= 6));
            return rock ? SimplePalette.BEDROCK : SimplePalette.AIR;
        });
        WalkPlan.Leg l = p.plan(0, 1, 0, 300, 9, 0, 1);
        assertNotNull(l);
        assertEquals(9, l.endY(), "the leg ends at " + l.endX() + "," + l.endY() + "," + l.endZ());
    }

    /** A far walk of walkNear (round) over a plain, one block column 2 high at the 40 mark. */
    @Test void roundIsForTheWalksOwnGoalOnly() {
        WalkPlan p = WalkPlanTest.world((x, y, z, base) -> x == 40 && z == 0 && y >= 1 && y <= 2 ? SimplePalette.STONE : base);
        p.round = true;
        WalkPlan.Leg l = p.plan(0, 1, 0, 300, 1, 0, 1);
        assertNotNull(l);
        assertEquals(39, l.endX());
    }

    /** Home in the air over the ground (a pillar to be built), the bot on a tree top it can climb down from: down the ladder, across, up the pillar. */
    @Test void downAcrossAndUpAPillar() {
        // a platform 30 up with one ladder down its south face; home 14 up at 0,15,0
        WalkPlan p = WalkPlanTest.world((x, y, z, base) -> x >= 20 && x <= 40 && Math.abs(z) <= 20 && y >= 1 && y <= 30 ? SimplePalette.STONE : x == 30 && z == 21 && y >= 1 && y <= 30 ? SimplePalette.LADDER_SOUTH : base);
        p.blocks = 34;
        WalkPlan.Leg l = p.plan(22, 31, 0, 0, 15, 0, 1);
        assertNotNull(l);
        assertEquals(true, l.arrives);
    }

    /** The same question again, 2 s later: the long searches said no already (seen: 3 s of the game's thread, 20 times). After 30 s, or from another cell, they are made again. */
    @Test void aHopelessQuestionIsLookedAtInFullOnce() {
        // a platform 30 up with no way down (the goal farther off than the window slides down for: within 40 the first look sees the ground already)
        WalkPlan p = WalkPlanTest.world((x, y, z, base) -> Math.abs(x) <= 2 && Math.abs(z) <= 2 && y >= 1 && y <= 30 ? SimplePalette.STONE : base);
        p.now = 1000;
        assertEquals(null, p.plan(0, 31, 0, 60, 1, 0, 1));
        long n = p.longSearches;
        assertEquals(true, n > 0);
        for (int k = 1; k <= 10; k++) { p.now = 1000 + 40 * k; if (k == 5) p.invalidate(); assertEquals(null, p.plan(0, 31, 0, 60, 1, 0, 1)); }
        assertEquals(n, p.longSearches, "the long searches again");
        p.plan(1, 31, 0, 60, 1, 0, 1);
        long m = p.longSearches;
        assertEquals(true, m > n, "from another cell");
        p.plan(1, 31, 0, 60, 1, 0, 1);
        p.now = 3000;
        p.plan(1, 31, 0, 60, 1, 0, 1);
        assertEquals(true, p.longSearches > m, "after 30 s");
    }
}
