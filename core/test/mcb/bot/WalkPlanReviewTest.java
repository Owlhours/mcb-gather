package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Cases a review of the walker found: each failed before it was mended. */
class WalkPlanReviewTest {
    @BeforeAll static void tables() { WalkPlanTest.tables(); }

    /** Stairs one down per block towards +x from x = 0 on, flat (y = 0) behind; a closed stone box at x -12..-8 (its inside cannot be reached). */
    static WalkPlan hillside() {
        return WalkPlanTest.world((x, y, z, base) -> {
            if (Math.abs(x + 10) <= 2 && Math.abs(z) <= 2 && y >= 1 && y <= 4)
                return Math.abs(x + 10) == 2 || Math.abs(z) == 2 || y == 4 ? SimplePalette.STONE : SimplePalette.AIR;
            return y <= -Math.max(0, x) ? SimplePalette.STONE : SimplePalette.AIR;
        });
    }

    /** Whether the walker, planning again at the end of every leg, gets within 2 of the goal. */
    static boolean walks(WalkPlan p, int x, int y, int z, int gx, int gy, int gz) {
        for (int legs = 0; legs < 12; legs++) {
            WalkPlan.Leg l = p.plan(x, y, z, gx, gy, gz, 2);
            if (l == null) return false;
            x = l.endX(); y = l.endY(); z = l.endZ();
            if (l.arrives) return true;
        }
        return false;
    }

    @Test void aFailedWalkDoesNotRefuseTheNextGoal() {
        // the goal is 30 down and 30 along a walkable slope, below the window (24 down): it is reached in two or three legs
        assertTrue(walks(hillside(), 0, 1, 0, 30, -29, 0), "a planner that has planned nothing before");
        // the same walk asked of a planner that has just said no to another goal, as the walker's one planner is
        WalkPlan p = hillside();
        assertNull(p.plan(0, 1, 0, -10, 1, 0, 0), "the inside of the box cannot be reached");
        p.newGoal(); p.clearBlocked(); p.invalidate();   // (what OwnWalk.start does for a new goal)
        assertTrue(walks(p, 0, 1, 0, 30, -29, 0), "the same walk after a failed one");
    }

    @Test void aDetourLongerThanTheSearchBudgetIsNotNoWay() {
        // a wall 3 high across x = 5 that ends 36 to either side; the goal 10 away behind it. Digging off (-Dmcbc.ownDig=off: no mine rule)
        WalkPlan p = WalkPlanTest.world((x, y, z, base) -> x == 5 && Math.abs(z) <= 36 && y >= 1 && y <= 3 ? SimplePalette.STONE : base);
        WalkPlan.Leg l = p.plan(0, 1, 0, 10, 1, 0, 0);
        assertNotNull(l, "the way round is inside the window, 85 steps long");
    }

    /** A tunnel 2 high along x (floor y = 0) through a hill whose top is at {@code top}. */
    static WalkPlan tunnel(int top) {
        return WalkPlanTest.world((x, y, z, base) -> z == 0 && y >= 1 && y <= 2 && x >= -30 && x <= 200 ? SimplePalette.AIR : y <= top ? SimplePalette.STONE : SimplePalette.AIR);
    }

    @Test void aLongTunnelUnderAHillIsWalked() {
        assertTrue(walks(tunnel(60), 0, 1, 0, 120, 1, 0), "the hill's top above the window");
        assertTrue(walks(tunnel(20), 0, 1, 0, 120, 1, 0), "the hill's top 20 above the tunnel");
    }
}
