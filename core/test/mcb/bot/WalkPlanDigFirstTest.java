package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Digging comes before a long pillar: the blocks are for the build. */
class WalkPlanDigFirstTest {
    @BeforeAll static void tables() { WalkPlanTest.tables(); }

    private static int count(WalkPlan.Leg l, byte move) { int n = 0; for (int k = 1; k < l.length; k++) if (l.move[k] == move) n++; return n; }

    /** Home on a cliff 16 up: stairs are dug up to it, the build's blocks stay in the pack. */
    @Test void stairsUpACliffNotThePackIntoAPillar() {
        WalkPlan p = WalkPlanTest.world((x, y, z, base) -> x >= 8 && y <= 16 ? SimplePalette.STONE : base);
        p.blocks = 32; p.mineRule = (x, y, z) -> 20;
        WalkPlan.Leg l = p.plan(0, 1, 0, 12, 17, 0, 0);
        assertNotNull(l);
        assertEquals(0, count(l, Nav.PILLAR), "blocks put into pillars");
    }

    /** A wall one thick, 36 to either side: through it (one step dug), not 84 steps round. */
    @Test void throughAThinWallNotTheLongWayRound() {
        WalkPlan p = WalkPlanTest.world((x, y, z, base) -> x == 5 && Math.abs(z) <= 36 && y <= 8 ? SimplePalette.STONE : base);
        p.blocks = 32; p.mineRule = (x, y, z) -> 20;
        WalkPlan.Leg l = p.plan(0, 1, 0, 10, 1, 0, 0);
        assertNotNull(l);
        assertEquals(11, l.length);
    }
}
