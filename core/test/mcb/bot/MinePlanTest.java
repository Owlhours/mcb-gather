package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The own mining planner on made-up worlds: ground is stone up to y = 0, the wanted kind is dirt. */
class MinePlanTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    interface Edit { int at(int x, int y, int z, int base); }

    static MinePlan world(Edit e) {
        WalkPlan.World w = (x, y, z) -> {
            int base = y <= 0 ? SimplePalette.STONE : SimplePalette.AIR;
            return e == null ? base : e.at(x, y, z, base);
        };
        return new MinePlan(w, new WalkPlan(w));
    }

    static final java.util.function.IntPredicate DIRT = s -> s == SimplePalette.DIRT;

    @Test void picksTheNearestBlockAndStandsNextToIt() {
        MinePlan m = world((x, y, z, b) -> y == 1 && ((x == 6 && z == 0) || (x == 15 && z == 3)) ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertEquals(6, t.bx); assertEquals(1, t.by); assertEquals(0, t.bz);
        assertTrue(Math.abs(t.sx - 6) <= 1 && Math.abs(t.sz) <= 1 && !(t.sx == 6 && t.sz == 0), "next to the block, not on it");
        assertEquals(t.sx, t.leg.endX()); assertEquals(t.sz, t.leg.endZ());
    }

    @Test void alreadyNextToItIsALegOfLengthOne() {
        MinePlan m = world((x, y, z, b) -> x == 1 && y == 1 && z == 0 ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertEquals(1, t.leg.length);
        assertEquals(1, t.bx);
    }

    @Test void leavesTheSkippedOnesAlone() {
        MinePlan m = world((x, y, z, b) -> y == 1 && (x == 4 || x == 9) && z == 0 ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(0, 1, 0, DIRT, (x, y, z) -> x == 4);
        assertNotNull(t);
        assertEquals(9, t.bx);
        assertNull(m.find(0, 1, 0, DIRT, (x, y, z) -> true));
    }

    @Test void passesBlocksWithWaterBesideThem() {
        // water above the near block: breaking it is fine for the block but the hole fills; the far one is dry
        MinePlan m = world((x, y, z, b) -> y == 1 && x == 5 && z == 0 ? SimplePalette.DIRT : y == 2 && x == 5 && z == 0 ? SimplePalette.WATER : y == 1 && x == 12 && z == 0 ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertEquals(12, t.bx);
        assertTrue(m.liquidSkipped >= 1);
    }

    @Test void noBlockInTheBoxIsNull() {
        assertNull(world(null).find(0, 1, 0, DIRT, null));
    }

    @Test void aBlockSealedInStoneHasNoStance() {
        // dirt inside solid stone (y -3): no cell beside it to stand in
        MinePlan m = world((x, y, z, b) -> x == 5 && y == -3 && z == 0 ? SimplePalette.DIRT : b);
        assertNull(m.find(0, 1, 0, DIRT, null));
    }

    @Test void reachesABlockOnAStep() {
        // a 2-high pillar of stone at x = 8 with dirt on top of the step beside it
        MinePlan m = world((x, y, z, b) -> x == 8 && y == 1 ? SimplePalette.STONE : x == 9 && y == 2 ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertEquals(9, t.bx); assertEquals(2, t.by);
    }

    @Test void doesNotStandOnTheBlockItself() {
        MinePlan m = world((x, y, z, b) -> x == 3 && z == 0 && y == 1 ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertTrue(!(t.sx == t.bx && t.sz == t.bz), "never above or below the block");
    }

    @Test void findsABuriedBlockToTunnelTo() {
        MinePlan m = world((x, y, z, b) -> x == 6 && y == -4 && z == 2 ? SimplePalette.DIRT : b);
        assertNull(m.find(0, 1, 0, DIRT, null), "no way to stand beside it without digging");
        int[] t = m.findBuried(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertEquals(6, t[0]); assertEquals(-4, t[1]); assertEquals(2, t[2]);
    }

    @Test void buriedBlockBesideWaterIsNotATunnelTarget() {
        MinePlan m = world((x, y, z, b) -> x == 6 && y == -4 && z == 2 ? SimplePalette.DIRT : x == 6 && y == -4 && z == 3 ? SimplePalette.WATER : b);
        assertNull(m.findBuried(0, 1, 0, DIRT, null));
    }

    @Test void insideATunnelTheWallsAreCandidates() {
        // a solid stone mass up to y = 10 with a 1 x 2 tunnel along x at y 5..6 (z = 0): the player stands in it
        MinePlan m = world((x, y, z, b) -> y <= 10 ? (z == 0 && y >= 5 && y <= 6 && x >= 0 && x <= 8 ? SimplePalette.AIR : SimplePalette.STONE) : SimplePalette.AIR);
        MinePlan.Target t = m.find(3, 5, 0, s -> s == SimplePalette.STONE, null);
        assertNotNull(t, m.lastWhy);
    }

    @Test void theTunnelsStairsAreAWayBackOut() {
        // the own miner's staircase: from feet cell (i, 11 - i, 0) it clears the head room and the cell ahead at its level and the step below
        WalkPlan.World w = (x, y, z) -> {
            if (y > 10) return SimplePalette.AIR;
            for (int i = 0; i < 9; i++) {
                int fy = 11 - i;
                if (z == 0 && x == i + 1 && (y == fy + 1 || y == fy || y == fy - 1)) return SimplePalette.AIR;
            }
            if (z == 0 && x == 0 && y == 11) return SimplePalette.AIR;
            return SimplePalette.STONE;
        };
        WalkPlan wp = new WalkPlan(w);
        WalkPlan.Leg down = wp.plan(0, 11, 0, 9, 11 - 8, 0, 0);
        assertNotNull(down, "down the stairs");
        WalkPlan.Leg up = wp.plan(9, 3, 0, 0, 11, 0, 1);
        assertNotNull(up, "and back up");
        assertTrue(up.arrives);
    }

    // ---- tunnelPath: dirt down to y = -3, stone below; the target is a stone block under the dirt
    static final java.util.function.IntPredicate NATURAL = sid -> sid == SimplePalette.DIRT || sid == SimplePalette.STONE || sid == SimplePalette.GRASS;

    static MinePlan soil(Edit e) {
        return world((x, y, z, b) -> {
            int base = y > 0 ? SimplePalette.AIR : y >= -3 ? SimplePalette.DIRT : SimplePalette.STONE;
            return e == null ? base : e.at(x, y, z, base);
        });
    }

    @Test void tunnelsDownToAStanceBesideABuriedBlock() {
        MinePlan m = soil(null);
        MinePlan.Tunnel t = m.tunnelPath(0, 1, 0, 6, -6, 0, NATURAL, null);
        assertNotNull(t);
        assertTrue(t.steps >= 5 && t.steps <= 8, "steps " + t.steps);
        assertTrue(MinePlan.tunnelStance(t.endX(), t.endY(), t.endZ(), 6, -6, 0), "ends beside the block, with it at the feet or the head");
        for (int k = 1; k <= t.steps; k++) {
            int dx = Math.abs(t.feet[3 * k] - t.feet[3 * k - 3]), dz = Math.abs(t.feet[3 * k + 2] - t.feet[3 * k - 1]), dy = t.feet[3 * k + 1] - t.feet[3 * k - 2];
            assertEquals(1, dx + dz, "one cell sideways");
            assertTrue(dy == 0 || dy == -1, "at most one down");
        }
        assertTrue(t.digCount >= 2 * t.steps);
    }

    @Test void theTunnelStairsAreWalkableBothWays() {
        // dig the planned cells in a copy of the world and ask the walker for the way down and back
        MinePlan m0 = soil(null);
        MinePlan.Tunnel t = m0.tunnelPath(0, 1, 0, 6, -6, 0, NATURAL, null);
        assertNotNull(t);
        java.util.Set<Long> dug = new java.util.HashSet<>();
        for (int k = 0; k < t.digCount; k++) dug.add(((long) t.dig[3 * k] << 40) ^ ((long) t.dig[3 * k + 1] << 20) ^ (t.dig[3 * k + 2] & 0xFFFFF));
        WalkPlan.World w = (x, y, z) -> dug.contains(((long) x << 40) ^ ((long) y << 20) ^ (z & 0xFFFFF)) ? SimplePalette.AIR : (y > 0 ? SimplePalette.AIR : y >= -3 ? SimplePalette.DIRT : SimplePalette.STONE);
        WalkPlan wp = new WalkPlan(w);
        assertNotNull(wp.plan(0, 1, 0, t.endX(), t.endY(), t.endZ(), 0), "down");
        assertNotNull(wp.plan(t.endX(), t.endY(), t.endZ(), 0, 1, 0, 0), "and back up");
    }

    @Test void aTunnelAvoidsWaterAndHangingSand() {
        // water in the dirt right on the straight way: the path goes round it or is refused, never through
        MinePlan m = soil((x, y, z, b) -> x == 3 && y == -1 && z == 0 ? SimplePalette.WATER : b);
        MinePlan.Tunnel t = m.tunnelPath(0, 1, 0, 6, -6, 0, NATURAL, null);
        if (t != null) for (int k = 0; k < t.digCount; k++) {
            int x = t.dig[3 * k], y = t.dig[3 * k + 1], z = t.dig[3 * k + 2];
            assertTrue(Math.abs(x - 3) + Math.abs(y + 1) + Math.abs(z) > 1, "no dug cell touches the water");
        }
    }

    @Test void aTunnelNeverDigsWhatIsNotNatural() {
        // a wall of planks across the straight way (z = 0): the stairs go round it, and none of the cells dug is planks
        MinePlan m = soil((x, y, z, b) -> y >= -3 && y <= 0 && x >= 1 && x <= 5 && z == 0 ? SimplePalette.PLANKS : b);
        MinePlan.Tunnel t = m.tunnelPath(0, 1, 0, 6, -6, 0, NATURAL, null);
        if (t != null) for (int k = 0; k < t.digCount; k++) {
            int x = t.dig[3 * k], y = t.dig[3 * k + 1], z = t.dig[3 * k + 2];
            assertTrue(!(y >= -3 && y <= 0 && x >= 1 && x <= 5 && z == 0), "dug a plank at " + x + "," + y + "," + z);
        }
    }

    @Test void aTrunkIsTakenFromTheBottom() {
        // a 5-high column of dirt (a trunk) beside the player: the lowest block is the one picked
        MinePlan m = world((x, y, z, b) -> x == 3 && z == 0 && y >= 1 && y <= 5 ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertEquals(1, t.by, "the bottom of the column");
    }

    @Test void buriedStoneStraightDownBeatsStoneFarSideways() {
        // stone 3 below the player under its own feet column's neighbour, and stone at the player's level 6 blocks away in the dirt
        MinePlan m = soil((x, y, z, b) -> x == 6 && y == 0 && z == 0 ? SimplePalette.STONE : b);
        int[] t = m.findBuried(0, 1, 0, sid -> sid == SimplePalette.STONE, null);
        assertNotNull(t);
        assertTrue(t[1] < 0, "one of the layer below, not the one 6 away at the player's level: " + t[0] + "," + t[1] + "," + t[2]);
        assertTrue(t[0] == 0 || t[2] == 0, "in a straight line, so the stairs do not turn back under themselves");
    }

    @Test void aStoneGroundIsMinedFromItsTopNotSkippedAsNotLowest() {
        // flat stone ground (the default world): the top layer has stone under it but no free side lower down
        MinePlan m = world(null);
        MinePlan.Target t = m.find(0, 1, 0, s -> s == SimplePalette.STONE, null);
        assertNotNull(t, m.lastWhy);
        assertEquals(0, t.by);
    }

    @Test void onFlatGroundItStandsOnTheBlockWhenAllowed() {
        // flat dirt ground: every block is under the feet; with minFeetY one below the feet the bot may stand on a block and drop onto it
        MinePlan m = world((x, y, z, b) -> y == 0 ? SimplePalette.DIRT : b);
        m.minFeetY = 0;
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertEquals(t.bx, t.sx); assertEquals(t.bz, t.sz); assertEquals(t.by + 1, t.sy);
        MinePlan never = world((x, y, z, b) -> y == 0 ? SimplePalette.DIRT : b);
        MinePlan.Target u = never.find(0, 1, 0, DIRT, null);
        assertNotNull(u);
        assertTrue(!(u.sx == u.bx && u.sz == u.bz), "not on it by default");
    }

    @Test void aBlockAtFeetHeightIsPreferredOverOneUnderTheFeet() {
        // a dirt ground (under the feet) and a dirt block standing on it 2 away (at feet height): the standing one is taken
        MinePlan m = world((x, y, z, b) -> y == 0 ? SimplePalette.DIRT : x == 2 && y == 1 && z == 0 ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertEquals(1, t.by, "the one at feet height");
    }

    @Test void underATrunkWhoseBottomIsGoneItStandsInTheTrunk() {
        // a dirt column (the trunk) from y 3 to 6 over an empty cell at y 1..2 (the bottom logs already taken): the player may stand in the trunk's column
        MinePlan m = world((x, y, z, b) -> x == 4 && z == 0 && y >= 3 && y <= 6 ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(4, 1, 0, DIRT, null);
        assertNotNull(t);
        assertEquals(3, t.by, "the lowest left");
        assertEquals(1, t.leg.length, "already standing under it");
    }

    @Test void aShallowStoneBesideTheColumnGetsAShaftWhenAllowed() {
        // dirt down to y = -1, stone from y = -2: the stone beside the player's column is 3 below the feet
        MinePlan m = world((x, y, z, b) -> y > 0 ? SimplePalette.AIR : y >= -1 ? SimplePalette.DIRT : SimplePalette.STONE);
        java.util.function.IntPredicate stone = sid -> sid == SimplePalette.STONE;
        MinePlan.Tunnel stairs = m.tunnelPath(0, 1, 0, 4, -2, 0, NATURAL, null);   // (as deep, but far enough to the side for stairs that can be walked back up)
        assertNotNull(stairs);
        m.shaftMax = 3;
        MinePlan.Tunnel shaft = m.tunnelPath(0, 1, 0, 1, -2, 0, NATURAL, null);
        assertNotNull(shaft);
        assertEquals(3, shaft.steps);
        for (int k = 0; k <= shaft.steps; k++) { assertEquals(0, shaft.feet[3 * k]); assertEquals(0, shaft.feet[3 * k + 2]); }
        assertEquals(-2, shaft.endY(), "down to the stone's level, the stone beside the feet");
        assertTrue(shaft.digCount < stairs.digCount, "fewer cells than the stairs: " + shaft.digCount + " vs " + stairs.digCount);
    }

    @Test void aTrunkOnASlopeIsTakenFromTheFeetUpwards() {
        // the player stands on a 2-high step (feet y 3); the trunk beside the step rises from y 1 (below the feet) to y 6
        MinePlan m = world((x, y, z, b) -> x <= 2 && y >= 1 && y <= 2 ? SimplePalette.STONE : x == 3 && z == 0 && y >= 1 && y <= 6 ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(1, 3, 0, DIRT, null);
        assertNotNull(t);
        assertTrue(t.by >= 3, "a log at the feet or higher, not the ones under the feet: y " + t.by);
    }

    @Test void aShaftTargetIsTheShallowestStoneBesideTheFeet() {
        MinePlan m = soil(null);   // dirt to y -3, stone from -4: 5 below the feet at y 1
        java.util.function.IntPredicate stone = sid -> sid == SimplePalette.STONE;
        assertNull(m.findShaft(0, 1, 0, stone, null), "off by default");
        m.shaftMax = 5;
        int[] t = m.findShaft(0, 1, 0, stone, null);
        assertNotNull(t);
        assertEquals(-4, t[1]);
        MinePlan.Tunnel sh = m.tunnelPath(0, 1, 0, t[0], t[1], t[2], NATURAL, null);
        assertNotNull(sh);
        assertEquals(5, sh.steps, "a shaft of 5");
    }

    @Test void minYKeepsTheMinerFromGoingDownhill() {
        // a 3-high step: the player on top (feet y 4), dirt only in the ground at the foot of the step (y 0, 4 below the feet)
        MinePlan m = world((x, y, z, b) -> x <= 3 && y >= 1 && y <= 3 ? SimplePalette.STONE : x == 6 && y == 0 && z == 0 ? SimplePalette.DIRT : b);
        assertNotNull(m.find(1, 4, 0, DIRT, null), "found below the step: " + m.lastWhy);
        m.minY = 4 - 3;
        assertNull(m.find(1, 4, 0, DIRT, null), "not more than 3 below the start");
    }

    @Test void aDepthLimitLeavesTheStoneSidewaysNotNone() {
        // the player at the bottom of its hole (feet y -7, solid stone round it), 8 below the start: stone below is too deep, stone sideways is not
        MinePlan m = world((x, y, z, b) -> x == 0 && z == 0 && y >= -7 ? SimplePalette.AIR : b);
        java.util.function.IntPredicate stone = sid -> sid == SimplePalette.STONE;
        m.minY = -7;
        int[] t = m.findBuried(0, -7, 0, stone, null);
        assertNotNull(t, "stone at the allowed depth beside the hole");
        assertTrue(t[1] >= -7, "not below the limit: y " + t[1]);
        m.shaftMax = 3;
        assertNull(m.findShaft(0, -7, 0, stone, null), "no shaft below the limit");
    }

    @Test void buriedOnesNearbyDoNotHideTheReachableOneFurtherOff() {
        // more than maxCandidates dirt blocks sealed in the ground near the player, one in the open 12 away
        MinePlan m = world((x, y, z, b) -> y <= -2 && y >= -4 && Math.abs(x) <= 3 && Math.abs(z) <= 3 ? SimplePalette.DIRT : x == 12 && y == 1 && z == 0 ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t, "the one in the open: " + m.lastWhy);
        assertEquals(12, t.bx);
    }

    @Test void aNearBlockToStandOnStillBeatsAFarOneFromTheSide() {
        // the ground beside the player is dirt (only reachable from above), a dirt step stands 15 away behind more than maxCandidates of them: stay near
        MinePlan m = world((x, y, z, b) -> y == 0 && Math.abs(x) <= 5 && Math.abs(z) <= 5 ? SimplePalette.DIRT : x == 15 && y == 1 && z == 0 ? SimplePalette.DIRT : b);
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertTrue(Math.abs(t.bx) <= 5, "near: " + t.bx);
    }

    @Test void doesNotBreakABlockThatHoldsUpSand() {
        // the stone broken at the feet let the two sand blocks on it drop into the cell the player's head leaned into (suffocation)
        int sand = SimplePalette.PLANKS;   // (the test palette has no falling block: planks play it here)
        boolean was = mcb.build.StateInfo.gravity[sand];
        mcb.build.StateInfo.gravity[sand] = true;
        try {
            java.util.function.IntPredicate stone = sid -> sid == SimplePalette.STONE;
            // exposed: the near dirt carries sand, the far one does not
            MinePlan m = world((x, y, z, b) -> x == 4 && z == 0 && y == 1 ? SimplePalette.DIRT : x == 4 && z == 0 && y == 2 ? sand : x == 9 && z == 0 && y == 1 ? SimplePalette.DIRT : b);
            MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
            assertNotNull(t);
            assertEquals(9, t.bx);
            // buried: stone only directly under the sand (y 0), or one deeper
            MinePlan g = world((x, y, z, b) -> y == 1 && (x != 0 || z != 0) ? sand : b);
            g.shaftMax = 3;
            int[] u = g.findBuried(0, 1, 0, stone, (x, y, z) -> x == 0 && z == 0), v = g.findShaft(0, 1, 0, stone, null);
            assertNotNull(u); assertNotNull(v);
            assertTrue(u[1] < 0, "not the one under the sand: y " + u[1]);
            assertTrue(v[1] < 0, "shaft: y " + v[1]);
            // a step that wants the falling block itself still takes it, also from a pile
            MinePlan p = world((x, y, z, b) -> x == 4 && z == 0 && (y == 1 || y == 2) ? sand : b);
            assertNotNull(p.find(0, 1, 0, sid -> sid == sand, null));
        } finally { mcb.build.StateInfo.gravity[sand] = was; }
    }

    static final java.util.function.IntPredicate STONE = s -> s == SimplePalette.STONE;

    @Test void doesNotWalkDownAHillForAnExposedBlock() {
        // dirt terraces, 3 down at x = 4 and 6 down at x = 6, one stone on the lowest: two ledges of 3 that cannot be walked back up
        MinePlan m = world((x, y, z, b) -> x == 8 && y == -5 && z == 0 ? SimplePalette.STONE : y <= (x <= 3 ? 0 : x <= 5 ? -3 : -6) ? SimplePalette.DIRT : SimplePalette.AIR);
        m.minY = -7; m.farMinY = -2;
        assertNull(m.find(0, 1, 0, STONE, null), "too far down for a block that is not in our own hole");
        m.farMinY = Integer.MIN_VALUE;
        assertNotNull(m.find(0, 1, 0, STONE, null), "(the world does have a way there)");
    }

    @Test void theWallsOfItsOwnHoleCountBelowTheFarLimit() {
        MinePlan m = world((x, y, z, b) -> x == 0 && z == 0 && y >= -5 ? SimplePalette.AIR : b);
        m.minY = -7; m.farMinY = -2; m.ownCell = (x, y, z) -> true;
        MinePlan.Target t = m.find(0, -5, 0, STONE, null);
        assertNotNull(t);
        assertTrue(Math.abs(t.bx) <= 1 && Math.abs(t.bz) <= 1, "a wall of the hole");
    }

    @Test void aSealedPocketDoesNotHideTheReachableOneFurtherOff() {
        // stone from y -3 down with a closed air pocket in it (a "stance" nobody can get to), and one stone in the open 12 away
        MinePlan m = world((x, y, z, b) -> x == 12 && y == 1 && z == 0 ? SimplePalette.STONE : y >= 1 ? SimplePalette.AIR : x == 0 && z == 0 && (y == -4 || y == -5) ? SimplePalette.AIR : y >= -2 ? SimplePalette.DIRT : SimplePalette.STONE);
        MinePlan.Target t = m.find(0, 1, 0, STONE, null);
        assertNotNull(t, "the one in the open: " + m.lastWhy);
        assertEquals(12, t.bx);
    }

    @Test void aLargeBuriedMassHasNoStance() {
        MinePlan m = world((x, y, z, b) -> y >= 1 ? SimplePalette.AIR : y == 0 ? SimplePalette.DIRT : SimplePalette.STONE);
        assertNull(m.find(0, 1, 0, STONE, null));
        assertTrue(m.lastWhy.startsWith("no stance"), m.lastWhy);
    }

    /** Digs the tunnel's cells and its target in a copy of the world, then asks for a plain walk from its end back to its start. */
    private static void walkableBack(Edit e, int[] start, int[] target) {
        java.util.HashSet<Long> gone = new java.util.HashSet<>();
        WalkPlan.World w = (x, y, z) -> gone.contains(((long) x + 512) << 40 | ((long) y + 512) << 20 | (z + 512)) ? SimplePalette.AIR : e.at(x, y, z, y <= 0 ? SimplePalette.STONE : SimplePalette.AIR);
        MinePlan m = new MinePlan(w, new WalkPlan(w));
        MinePlan.Tunnel t = m.tunnelPath(start[0], start[1], start[2], target[0], target[1], target[2], id -> id == SimplePalette.STONE || id == SimplePalette.DIRT, null);
        assertNotNull(t, "a staircase");
        for (int k = 0; k < t.digCount; k++) gone.add(((long) t.dig[3 * k] + 512) << 40 | ((long) t.dig[3 * k + 1] + 512) << 20 | (t.dig[3 * k + 2] + 512));
        gone.add(((long) target[0] + 512) << 40 | ((long) target[1] + 512) << 20 | (target[2] + 512));
        StringBuilder feet = new StringBuilder();
        for (int k = 0; k <= t.steps; k++) feet.append(" (" + t.feet[3 * k] + "," + t.feet[3 * k + 1] + "," + t.feet[3 * k + 2] + ")");
        assertNotNull(new WalkPlan(w).planToAny(t.endX(), t.endY(), t.endZ(), start, 1), "a way back up:" + feet);
    }

    @Test void theStairsToABlockStraightBelowCanBeWalkedBackUp() {
        Edit dirtOverStone = (x, y, z, b) -> y >= 1 ? SimplePalette.AIR : y >= -3 ? SimplePalette.DIRT : SimplePalette.STONE;
        MinePlan m = world(dirtOverStone);
        int[] t = m.findBuried(0, 1, 0, STONE, null);
        assertNotNull(t);
        walkableBack(dirtOverStone, new int[] {0, 1, 0}, t);
    }

    @Test void theStairsStillHoldOnceTheirBlockIsTaken() {
        walkableBack((x, y, z, b) -> b, new int[] {0, 1, 0}, new int[] {6, -6, 0});
    }

    /** Dirt y -3..0 with stone below. */
    static int soilAt(int y) { return y >= 1 ? SimplePalette.AIR : y >= -3 ? SimplePalette.DIRT : SimplePalette.STONE; }

    @Test void betweenWaterAndTheBuildItStartsItsStairsACellFurther() {
        // water to the west, the build's surroundings (not dug) to the east; no staircase from (0,1,0), one from (0,1,1)
        MinePlan m = world((x, y, z, b) -> x <= -1 && y >= -1 && y <= 0 ? SimplePalette.WATER : soilAt(y));
        MinePlan.Skip build = (x, y, z) -> x >= 1 && x <= 5 && z >= -5 && z <= 0 && y >= -2;
        for (int y = -8; y <= 0; y++) for (int z = -6; z <= 6; z++) for (int x = -6; x <= 6; x++)
            if (soilAt(y) == SimplePalette.STONE) assertNull(m.tunnelPath(0, 1, 0, x, y, z, NATURAL, build), "none from where it stands: " + x + "," + y + "," + z);
        MinePlan.Start st = m.tunnelStart(0, 1, 0, STONE, NATURAL, NATURAL, build, 8, 8, Integer.MIN_VALUE);
        assertNotNull(st);
        assertNotNull(st.leg, "it can walk there");
        assertTrue(st.z >= 1 && st.steps <= 8, st.x + "," + st.y + "," + st.z);
        assertEquals(Integer.MIN_VALUE, m.minY, "the depth limit is put back");
    }

    @Test void onABranchItStartsItsStairsFromTheGround() {
        MinePlan m = world((x, y, z, b) -> x == 0 && y == 3 && z == 0 ? SimplePalette.PLANKS : soilAt(y));
        int[] t = m.findBuried(0, 4, 0, STONE, null);
        assertNull(t == null ? null : m.tunnelPath(0, 4, 0, t[0], t[1], t[2], NATURAL, null), "none from the branch");
        MinePlan.Start st = m.tunnelStart(0, 4, 0, STONE, NATURAL, NATURAL, null, 8, 8, Integer.MIN_VALUE);
        assertNotNull(st);
        assertEquals(1, st.y);
        assertNotNull(st.leg);
    }

    @Test void withoutStoneNearThereIsNoPlaceForStairs() {
        assertNull(world((x, y, z, b) -> y >= 1 ? SimplePalette.AIR : SimplePalette.DIRT).tunnelStart(0, 1, 0, STONE, NATURAL, NATURAL, null, 8, 8, Integer.MIN_VALUE));
    }

    /** Mines 25 stones as OwnMine does (an exposed one, else stairs to a buried one), the stairs' floors left alone or not; whether it can walk back to the start. */
    private static boolean wayUpAfterMining(boolean keepFloors) {
        java.util.HashSet<Long> gone = new java.util.HashSet<>(), floors = new java.util.HashSet<>();
        WalkPlan.World w = (x, y, z) -> gone.contains(at(x, y, z)) ? SimplePalette.AIR : soilAt(y);
        MinePlan m = new MinePlan(w, new WalkPlan(w));
        m.minY = -7; m.farMinY = -2;   // (ownCell: the cells it opened, as OwnMine does)
        MinePlan.Skip keep = (x, y, z) -> keepFloors && floors.contains(at(x, y, z));
        int px = 0, py = 1, pz = 0;
        for (int k = 0; k < 25; k++) {
            MinePlan.Target n = m.find(px, py, pz, STONE, keep);
            if (n != null) { gone.add(at(n.bx, n.by, n.bz)); px = n.sx; py = n.sy; pz = n.sz; continue; }
            int[] b = m.findBuried(px, py, pz, STONE, keep);
            assertNotNull(b, "stone " + k);
            MinePlan.Tunnel t = m.tunnelPath(px, py, pz, b[0], b[1], b[2], NATURAL, keep);
            assertNotNull(t, "stairs to stone " + k + " from " + px + "," + py + "," + pz + " to " + b[0] + "," + b[1] + "," + b[2]);
            m.ownCell = (x, y, z) -> true;
            for (int[] c : t.floors()) floors.add(at(c[0], c[1], c[2]));
            for (int d = 0; d < t.digCount; d++) gone.add(at(t.dig[3 * d], t.dig[3 * d + 1], t.dig[3 * d + 2]));
            gone.add(at(b[0], b[1], b[2]));
            px = t.endX(); py = t.endY(); pz = t.endZ();
        }
        return new WalkPlan(w).planToAny(px, py, pz, new int[] {0, 1, 0}, 1) != null;
    }

    @Test void miningOnFromTheStairsLeavesTheWayUp() {
        // the stairs were fine, then the stones mined from them were their floors
        assertTrue(wayUpAfterMining(true));
        assertTrue(!wayUpAfterMining(false), "(the test world does show the trap)");
    }

    private static long at(int x, int y, int z) { return ((long) x + 512) << 40 | ((long) y + 512) << 20 | (z + 512); }

    @Test void logsAboveThePitAreTakenFromWhereItStands() {
        // in a pit with leaves over its rim, the lowest log taken, the next ones 3 and 4 above the feet beside the player
        Edit tree = (x, y, z, b) -> {
            if (x == 0 && z == 0 && (y == 1 || y == 2)) return SimplePalette.AIR;
            if (x == -1 && z == 1 && y >= 3 && y <= 6) return y == 3 ? SimplePalette.AIR : SimplePalette.DIRT;   // (dirt plays the log)
            if (y <= 2) return SimplePalette.STONE;
            return (y == 4 || y == 5) && Math.abs(x + 1) <= 2 && Math.abs(z - 1) <= 2 && !(x == 0 && z == 0) ? SimplePalette.PLANKS : SimplePalette.AIR;
        };
        MinePlan m = world(tree);
        assertNull(m.find(0, 1, 0, DIRT, null), "without reachUp");
        m.reachUp = 4;
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertEquals(4, t.by); assertEquals(1, t.leg.length);
        MinePlan n = world((x, y, z, b) -> x == -1 && y == 4 && z == 1 ? SimplePalette.AIR : tree.at(x, y, z, b));
        n.reachUp = 4;
        assertEquals(5, n.find(0, 1, 0, DIRT, null).by, "then the next one");
        assertNull(n.find(0, 1, 0, DIRT, (x, y, z) -> y == 5), "not the one 5 above");
    }

    @Test void stairsToABlockStraightBelowWindDownAndCanBeWalkedBackUp() {
        // a vein right under the player: a straight staircase walks past it, a zigzag digs its own floors; one that winds round does neither
        for (int[] ore : new int[][] {{0, -4, 0}, {1, -4, 0}, {0, -4, 1}}) {
            walkableBack((x, y, z, b) -> b, new int[] {0, 1, 0}, ore);
            MinePlan.Tunnel t = world(null).tunnelPath(0, 1, 0, ore[0], ore[1], ore[2], NATURAL, null);
            assertTrue(t.steps <= 8, "steps " + t.steps);
        }
    }

    @Test void theNearbyStartKeepsTheDepthLimitAndNamesItsBlock() {
        MinePlan m = world((x, y, z, b) -> soilAt(y));
        MinePlan.Start st = m.tunnelStart(0, 1, 0, STONE, NATURAL, NATURAL, null, 8, 8, -4);
        assertNotNull(st);
        assertEquals(-4, st.by, "the only stone layer not below the limit");
        assertEquals(SimplePalette.STONE, soilAt(st.by));
        assertNotNull(m.tunnelPath(st.x, st.y, st.z, st.bx, st.by, st.bz, NATURAL, null), "and its stairs hold");
        assertNull(m.tunnelStart(0, 1, 0, STONE, NATURAL, NATURAL, null, 8, 8, -3), "none above the limit");
    }

    @Test void aCellBesideTheStartIsNotTheStart() {
        // (the better cell was the next one; one cell short counted as there, so nobody moved)
        MinePlan.Start st = new MinePlan.Start(); st.x = 0; st.y = 1; st.z = 1;
        assertTrue(!st.at(0, 1, 0)); assertTrue(!st.at(1, 1, 1)); assertTrue(st.at(0, 1, 1));
    }

    @Test void doesNotHopDownACaveFromStoneToStone() {
        // exposed stones going down a cave, each within 3 of the last; 8 down it stood in water with nothing left in range
        Edit cave = (x, y, z, b) -> x >= 1 && y == 1 - x && z == 0 ? SimplePalette.STONE : y <= -x ? SimplePalette.DIRT : SimplePalette.AIR;
        java.util.HashSet<Long> gone = new java.util.HashSet<>();
        WalkPlan.World w = (x, y, z) -> gone.contains(at(x, y, z)) ? SimplePalette.AIR : cave.at(x, y, z, 0);
        MinePlan m = new MinePlan(w, new WalkPlan(w));
        m.minY = -7; m.farMinY = -2;
        int px = 0, py = 1, pz = 0, lowest = 1;
        for (int k = 0; k < 12; k++) {
            MinePlan.Target t = m.find(px, py, pz, STONE, null);
            if (t == null) break;
            gone.add(at(t.bx, t.by, t.bz)); lowest = Math.min(lowest, t.by); px = t.sx; py = t.sy; pz = t.sz;
        }
        assertEquals(-2, lowest, "takes them down to 3 below the start, no further without stairs of its own");
    }

    /** The walker keeps its picture of the world for a while; what the miner has broken since must be seen all the same. */
    @Test void whatItBrokeItselfIsOpenAtOnce() {
        java.util.Set<String> dug = new java.util.HashSet<>();
        // a wall of rock with one block in its face and one 3 further in: that one can be reached once the cells before it are broken
        Edit e = (x, y, z, b) -> dug.contains(x + "," + y + "," + z) ? SimplePalette.AIR : (x == 7 || x == 4) && y == 1 && z == 0 ? SimplePalette.DIRT : x >= 4 && y >= 1 ? SimplePalette.STONE : b;
        MinePlan m = world(e);
        MinePlan.Target t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t);
        assertEquals(4, t.bx);
        for (int x = 4; x <= 6; x++) { dug.add(x + ",1,0"); dug.add(x + ",2,0"); }
        t = m.find(0, 1, 0, DIRT, null);
        assertNotNull(t, m.lastWhy);
        assertEquals(7, t.bx);
    }

    @Test void aOneStepStaircaseDoesNotLetItFollowStonesDownARavine() {
        // Seen: two staircases of one step, then exposed stones 5 down a ravine from cells it had not dug, into water
        Edit ravine = (x, y, z, b) -> x <= 1 ? (y <= 0 ? SimplePalette.DIRT : SimplePalette.AIR)   // (no stone but the ravine's: it has to choose)
            : y == 1 - x && z == 0 ? SimplePalette.STONE : y <= -x ? SimplePalette.DIRT : SimplePalette.AIR;
        java.util.HashSet<Long> gone = new java.util.HashSet<>();
        WalkPlan.World w = (x, y, z) -> gone.contains(at(x, y, z)) ? SimplePalette.AIR : ravine.at(x, y, z, 0);
        MinePlan m = new MinePlan(w, new WalkPlan(w));
        MineStep ms = new MineStep();
        ms.newRun(); ms.begin(1);
        MinePlan.Tunnel one = new MinePlan.Tunnel();
        one.steps = 1; one.feet = new int[] {0, 1, 0, 1, 0, 0}; one.dig = new int[] {1, 0, 0};
        ms.stairs(one, 0, 1, 0); ms.broke(1, 0, 0); ms.stepDone(); gone.add(at(1, 0, 0));
        assertTrue(ms.isOwn(1, 0, 0));
        m.minY = ms.lowest(true); m.farMinY = ms.lowestFar(); m.ownCell = ms::isOwn;
        int px = 1, py = 0, pz = 0, lowestNatural = 1, taken = 0;
        for (int k = 0; k < 25; k++) {
            MinePlan.Target t = m.find(px, py, pz, STONE, null);
            if (t == null) break;
            taken++;
            if (!ms.isOwn(t.sx, t.sy, t.sz)) lowestNatural = Math.min(lowestNatural, t.by);
            gone.add(at(t.bx, t.by, t.bz)); ms.broke(t.bx, t.by, t.bz); px = t.sx; py = t.sy; pz = t.sz;
        }
        assertTrue(lowestNatural >= -2, "from a cell it did not dig it takes nothing more than 3 below the start: " + lowestNatural);
        assertTrue(taken > 0, "it does take the stones near the top");
    }

    @Test void doesNotLeaveItsHoleForADeepBlockFurtherOff() {
        Edit hall = (x, y, z, b) -> y <= -6 ? SimplePalette.DIRT : y >= 1 ? SimplePalette.AIR : x == 6 && z == 0 && y == -5 ? SimplePalette.STONE : SimplePalette.AIR;
        WalkPlan.World w = (x, y, z) -> hall.at(x, y, z, 0);
        MinePlan m = new MinePlan(w, new WalkPlan(w));
        m.minY = -7; m.farMinY = -2; m.ownCell = (x, y, z) -> true;
        assertNull(m.find(0, -5, 0, STONE, null), "6 off, 4 below the limit");
        assertNotNull(m.find(3, -5, 0, STONE, null), "3 off: a wall of its hole");
    }
}
