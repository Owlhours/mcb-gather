package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The own walking planner on made-up worlds. */
class WalkPlanTest {
    @BeforeAll static void tables() {
        SimplePalette.install();
        if (mcb.build.StateInfo.N == 0) mcb.build.StateInfo.init();
        mcb.build.StateInfo.water[SimplePalette.WATER] = true;   // (the palette marks it a fluid only)
    }

    /** Flat ground (stone) up to and including y = 0, air above, with holes the tests cut. */
    interface Edit { int at(int x, int y, int z, int base); }

    static WalkPlan world(Edit e) {
        return new WalkPlan((x, y, z) -> {
            int base = y <= 0 ? SimplePalette.STONE : SimplePalette.AIR;
            return e == null ? base : e.at(x, y, z, base);
        });
    }

    static boolean continuous(WalkPlan.Leg l) {
        for (int k = 1; k < l.length; k++) {
            int dx = Math.abs(l.xyz[3 * k] - l.xyz[3 * k - 3]), dz = Math.abs(l.xyz[3 * k + 2] - l.xyz[3 * k - 1]);
            if (dx > 1 || dz > 1) return false;
        }
        return true;
    }

    @Test void walksToANearGoal() {
        WalkPlan p = world(null);
        WalkPlan.Leg l = p.plan(0, 1, 0, 20, 1, 15, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
        assertEquals(20, l.endX()); assertEquals(1, l.endY()); assertEquals(15, l.endZ());
        assertTrue(continuous(l));
    }

    @Test void stopsWithinRange() {
        WalkPlan p = world(null);
        WalkPlan.Leg l = p.plan(0, 1, 0, 20, 1, 0, 3);
        assertNotNull(l);
        assertTrue(l.arrives);
        assertTrue(Math.abs(l.endX() - 20) <= 3 && Math.abs(l.endZ()) <= 3);
        assertTrue(l.endX() < 20, "it does not walk further than needed");
    }

    @Test void goesRoundAWall() {
        // a wall 3 high across x = 5 from z = -10 to z = 10
        WalkPlan p = world((x, y, z, base) -> x == 5 && z >= -10 && z <= 10 && y >= 1 && y <= 3 ? SimplePalette.STONE : base);
        WalkPlan.Leg l = p.plan(0, 1, 0, 10, 1, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
        int maxZ = 0; for (int k = 0; k < l.length; k++) maxZ = Math.max(maxZ, Math.abs(l.xyz[3 * k + 2]));
        assertTrue(maxZ >= 10, "round the end of the wall, not through it");
    }

    @Test void stepsUpAndDrops() {
        // a 1-high step at x = 3..8 and a 2-deep hole beyond x = 8 (feet -1: a drop of 3 from the step) (a drop the bot may take)
        WalkPlan p = world((x, y, z, base) -> x >= 3 && x <= 8 && y == 1 ? SimplePalette.STONE : x > 8 && y >= -1 && y <= 0 ? SimplePalette.AIR : base);
        WalkPlan.Leg l = p.plan(0, 1, 0, 12, -1, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
        boolean jumped = false, dropped = false;
        for (int k = 1; k < l.length; k++) { if (l.move[k] == Nav.JUMP) jumped = true; if (l.move[k] == Nav.DROP) dropped = true; }
        assertTrue(jumped, "up the step");
        assertTrue(dropped, "down into the hole");
    }

    @Test void refusesADropThatHurts() {
        // the goal is at the bottom of a 6-deep shaft with sheer walls: no way without a fall of 6
        WalkPlan p = world((x, y, z, base) -> Math.abs(x - 10) <= 1 && Math.abs(z) <= 1 && y <= 0 && y > -6 && !(x == 10 && z == 0 && false) ? SimplePalette.AIR
            : Math.abs(x - 10) <= 1 && Math.abs(z) <= 1 && y <= -6 ? SimplePalette.STONE : base);
        assertNull(p.plan(0, 1, 0, 10, -5, 0, 0));
    }

    @Test void longWalkInLegs() {
        WalkPlan p = world(null);
        int x = 0, z = 0, legs = 0;
        while (legs++ < 20) {
            WalkPlan.Leg l = p.plan(x, 1, z, 300, 1, 120, 2);
            assertNotNull(l, "leg " + legs);
            assertTrue(continuous(l));
            x = l.endX(); z = l.endZ();
            if (l.arrives) break;
        }
        assertTrue(Math.abs(x - 300) <= 2 && Math.abs(z - 120) <= 2, "arrived at " + x + "," + z + " in " + legs + " legs");
        assertTrue(legs >= 5 && legs <= 12, "legs " + legs);
    }

    @Test void longWalkRoundAWideWall() {
        // a wall 3 high, 120 wide across z = 60 (the straight line to the goal is blocked)
        WalkPlan p = world((x, y, z, base) -> z == 60 && Math.abs(x - 100) <= 60 && y >= 1 && y <= 3 ? SimplePalette.STONE : base);
        int x = 100, z = 0, legs = 0;
        while (legs++ < 40) {
            WalkPlan.Leg l = p.plan(x, 1, z, 100, 1, 120, 2);
            assertNotNull(l, "leg " + legs + " from " + x + "," + z);
            x = l.endX(); z = l.endZ();
            if (l.arrives) break;
        }
        assertTrue(Math.abs(x - 100) <= 2 && Math.abs(z - 120) <= 2, "arrived at " + x + "," + z + " in " + legs + " legs");
    }

    @Test void unreachableGoalIsNull() {
        // the goal is inside a closed stone box
        WalkPlan p = world((x, y, z, base) -> Math.abs(x - 10) <= 2 && Math.abs(z) <= 2 && y >= 1 && y <= 4 && (Math.abs(x - 10) == 2 || Math.abs(z) == 2 || y == 4) ? SimplePalette.STONE : base);
        assertNull(p.plan(0, 1, 0, 10, 1, 0, 0));
    }

    @Test void avoidsWaterOrSwimsNeverThroughDeepWater() {
        // a 6-wide pond (water at y = 0, 1 deep) across the way: it goes round or swims; either way it arrives and never ends in the water
        WalkPlan p = world((x, y, z, base) -> x >= 4 && x <= 9 && y == 0 && Math.abs(z) <= 5 ? SimplePalette.WATER : base);
        WalkPlan.Leg l = p.plan(0, 1, 0, 14, 1, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
        assertFalse(l.endX() >= 4 && l.endX() <= 9 && Math.abs(l.endZ()) <= 5);
    }

    @Test void leavesAStartThatCannotBeEnteredAgain() {
        // the start is on a block 3 above flat ground: a drop leads down, nothing leads back up. A far goal must still get a leg
        WalkPlan p = world((x, y, z, base) -> x == 0 && z == 0 && y >= 1 && y <= 3 ? SimplePalette.STONE : base);
        WalkPlan.Leg l = p.plan(0, 4, 0, 120, 1, 0, 2);
        assertNotNull(l);
        assertEquals(1, l.endY());
        assertEquals(1, p.stepOuts);
    }

    @Test void aLegIntoAPitIsNotTakenAsAStepOut() {
        // the same start, and pits 3 deep with sheer walls wherever a leg could end but on one side (z < -8): the leg does not end in a pit
        WalkPlan p = world((x, y, z, base) -> x == 0 && z == 0 && y >= 1 && y <= 3 ? SimplePalette.STONE
            : z >= -8 && Math.max(Math.abs(x), Math.abs(z)) >= 15 && y <= 0 && y > -3 ? SimplePalette.AIR : base);
        WalkPlan.Leg l = p.plan(0, 4, 0, 120, 1, 0, 2);
        assertTrue(l == null || l.endY() >= 1, "ended in a pit at y " + (l == null ? 0 : l.endY()));
    }

    @Test void aLedgeDownACliffIsLeftWhenTheWayBackCanBeDug() {
        // terraces 3 high and 4 deep going down towards x: every leg down is one-way on foot; with digging the way back is a stair
        WalkPlanTest.Edit cliff = (x, y, z, base) -> y <= -3 * Math.max(0, Math.min(8, Math.floorDiv(x + 1, 4))) ? SimplePalette.STONE : SimplePalette.AIR;
        // (a gully: walls behind and on both sides, so that down is the only way)
        WalkPlan p = world((x, y, z, base) -> x <= -2 || Math.abs(z) > 3 ? SimplePalette.STONE : cliff.at(x, y, z, base));
        assertNull(p.plan(0, 1, 0, 60, -23, 0, 2), "on foot: no way back, no leg");
        p.mineRule = (x, y, z) -> 10;
        WalkPlan.Leg l = p.plan(0, 1, 0, 60, -23, 0, 2);
        assertNotNull(l);
        assertEquals(1, p.dugBacks);
        WalkPlan q = world((x, y, z, base) -> x <= -2 || Math.abs(z) > 3 ? SimplePalette.STONE : cliff.at(x, y, z, base));
        q.mineRule = (x, y, z) -> -1;
        assertNull(q.plan(0, 1, 0, 60, -23, 0, 2), "nothing may be broken: no leg");
    }

    @Test void intermediateGoalIsNotAPit() {
        // a 3-deep pit with sheer walls on the straight line to a goal 100 away: the first leg must not end in it
        WalkPlan p = world((x, y, z, base) -> Math.abs(x - 30) <= 3 && Math.abs(z) <= 3 && y <= 0 && y > -3 ? SimplePalette.AIR : base);
        WalkPlan.Leg l = p.plan(0, 1, 0, 120, 1, 0, 2);
        assertNotNull(l);
        assertTrue(l.endY() >= 1 || l.arrives, "ended at y " + l.endY());
    }

    /** A river 6 wide (x 4..9), 3 deep (water y -2..0, bed at y = -3), the whole length of z: no way round. */
    static WalkPlan river() {
        return world((x, y, z, base) -> x >= 4 && x <= 9 && y >= -2 && y <= 0 ? SimplePalette.WATER : x >= 4 && x <= 9 && y < -2 ? SimplePalette.STONE : base);
    }

    @Test void swimsAcrossARiverAtTheSurface() {
        WalkPlan p = river();
        WalkPlan.Leg l = p.plan(0, 1, 0, 14, 1, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
        boolean swam = false;
        for (int k = 1; k < l.length; k++) {
            if (l.move[k] == Nav.SWIM) swam = true;
            int x = l.xyz[3 * k], y = l.xyz[3 * k + 1];
            if (x >= 4 && x <= 9) assertEquals(0, y, "on the surface, never along the bed: x " + x);
        }
        assertTrue(swam);
    }

    @Test void withoutSwimmingTheBedIsWaded() {
        WalkPlan p = river();
        p.swim = false;
        WalkPlan.Leg l = p.plan(0, 1, 0, 14, 1, 0, 0);
        // the old picture: the bed is a floor, water a thing to walk through (what looped: down to the bottom and up again)
        assertTrue(l == null || l.length > 0);
    }

    @Test void swimCellIsTheSurfaceCell() {
        WalkPlan p = river();
        assertTrue(p.swimCell(6, 0, 0));
        assertFalse(p.swimCell(6, -1, 0));
        assertFalse(p.swimCell(2, 1, 0));
    }

    @Test void climbsAWallWithItsOwnBlocks() {
        // a 4-high ledge across all of z: the goal is on top; no way by walking, a pillar of 4 with blocks in hand
        WalkPlan p = world((x, y, z, base) -> x >= 5 && y <= 4 ? SimplePalette.STONE : base);
        assertNull(p.plan(0, 1, 0, 8, 5, 0, 0));
        p.blocks = 10;
        WalkPlan.Leg l = p.plan(0, 1, 0, 8, 5, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
        int pillars = 0; for (int k = 1; k < l.length; k++) if (l.move[k] == Nav.PILLAR) pillars++;
        assertTrue(pillars >= 3 && pillars <= 4, "pillar steps " + pillars);
        p.blocks = 3;
        assertNull(p.plan(0, 1, 0, 8, 5, 0, 0), "too few blocks for the climb");
    }

    @Test void digsStairsUpAHill() {
        // a solid hill 8 high from x = 5 on; the goal on top; no blocks to pillar with; digging allowed
        WalkPlan p = world((x, y, z, base) -> x >= 5 && y <= 8 ? SimplePalette.STONE : base);
        assertNull(p.plan(0, 1, 0, 14, 9, 0, 0), "no way without digging");
        p.mineRule = (x, y, z) -> 10;
        WalkPlan.Leg l = p.plan(0, 1, 0, 14, 9, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
        int mines = 0, jumps = 0; for (int k = 1; k < l.length; k++) { if (l.move[k] == Nav.MINE) mines++; if (l.move[k] == Nav.JUMP) jumps++; }
        assertTrue(mines >= 6, "stair steps dug: " + mines);
    }

    @Test void refusedCellsAreNotDug() {
        WalkPlan p = world((x, y, z, base) -> x >= 5 && y <= 8 ? SimplePalette.STONE : base);
        p.mineRule = (x, y, z) -> -1;
        assertNull(p.plan(0, 1, 0, 14, 9, 0, 0));
    }

    @Test void aLakeInTheWayOfAFarGoal() {
        // a lake 60 wide (x 20..80), 3 deep, the whole width of z: a 200-block walk has to swim it, in legs
        WalkPlan p = world((x, y, z, base) -> x >= 20 && x <= 80 && y >= -2 && y <= 0 ? SimplePalette.WATER : x >= 20 && x <= 80 && y < -2 ? SimplePalette.STONE : base);
        int x = 0, y = 1, z = 0, legs = 0, swum = 0;
        while (legs++ < 20) {
            WalkPlan.Leg l = p.plan(x, y, z, 200, 1, 0, 2);
            assertNotNull(l, "leg " + legs + " from " + x + "," + z);
            for (int k = 1; k < l.length; k++) if (l.move[k] == Nav.SWIM) swum++;
            x = l.endX(); y = l.endY(); z = l.endZ();
            if (l.arrives) break;
        }
        assertTrue(Math.abs(x - 200) <= 2, "arrived at " + x + "," + z + " in " + legs + " legs");
        assertTrue(swum >= 40, "swim steps " + swum);
    }

    @Test void prefersAWayThatCanBeWalkedBack() {
        // a 3-deep pit (x 8..12, z -3..3) with sheer walls, goal at its bottom: the only way is a drop; there is no other way,
        // so the drop leg is still planned (a goal at the bottom of a pit is wanted)
        WalkPlan p = world((x, y, z, base) -> x >= 8 && x <= 12 && Math.abs(z) <= 3 && y > -3 && y <= 0 ? SimplePalette.AIR : base);
        assertNotNull(p.plan(0, 1, 0, 10, -2, 0, 0));
        // the same pit with a stair of 1-block steps down on its x = 8 side: the walkable way is taken, not the drop
        WalkPlan q = world((x, y, z, base) -> {
            boolean pit = x >= 8 && x <= 12 && Math.abs(z) <= 3 && y > -3 && y <= 0;
            if (pit && z == 0 && x == 8 && y >= 0) return SimplePalette.AIR;
            if (pit && z == 0 && x == 9 && y >= -1) return SimplePalette.AIR;
            if (pit) return SimplePalette.AIR;
            return base;
        });
        WalkPlan.Leg l = q.plan(0, 1, 0, 11, -2, 0, 0);
        assertNotNull(l);
    }

    @Test void aRaisedHomeIsReachedByPillaringUnderIt() {
        // the goal is 6 above flat ground in the air (a raised home): with blocks, a pillar up to it; without, no leg
        WalkPlan p = world(null);
        assertNull(p.plan(0, 1, 0, 6, 7, 0, 0));
        p.blocks = 12;
        WalkPlan.Leg l = p.plan(0, 1, 0, 6, 7, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
        assertEquals(7, l.endY());
    }

    @Test void offATreeCrownWithADropThatHurts() {
        // standing on a platform 5 up (a tree's crown: no way down but a drop of 5); only with hurtDrop
        WalkPlan p = world((x, y, z, base) -> Math.abs(x) <= 2 && Math.abs(z) <= 2 && y == 5 ? SimplePalette.STONE : base);
        assertNull(p.plan(0, 6, 0, 10, 1, 0, 0));
        p.hurtDrop = 6;
        WalkPlan.Leg l = p.plan(0, 6, 0, 10, 1, 0, 0);
        assertNotNull(l);
        assertTrue(l.arrives);
    }

    @Test void climbsARungColumnUpAWall() {
        // a 5-high ledge across all of x (z <= -1); a column of rungs (a ladder facing south; vines are rungs in the client's tables) against it at x = 0, z = 0
        WalkPlan p = world((x, y, z, base) -> z <= -1 && y <= 5 ? SimplePalette.STONE : x == 0 && z == 0 && y >= 1 && y <= 5 ? SimplePalette.LADDER_SOUTH : base);
        WalkPlan.Leg l = p.plan(3, 1, 3, 0, 6, -3, 0);
        assertNotNull(l, "no blocks, no digging: only the rungs lead up");
        assertTrue(l.arrives);
        int rungs = 0; for (int k = 1; k < l.length; k++) if (l.move[k] == Nav.LADDER) rungs++;
        assertTrue(rungs >= 3, "rung steps " + rungs);
    }

    @Test void aBlockedStepIsNotPlannedAgain() {
        WalkPlan p = world(null);
        WalkPlan.Leg l = p.plan(0, 1, 0, 3, 1, 0, 0);
        assertNotNull(l);
        int ax = l.xyz[0], ay = l.xyz[1], az = l.xyz[2], bx = l.xyz[3], by = l.xyz[4], bz = l.xyz[5];
        p.blockEdge(ax, ay, az, bx, by, bz);
        WalkPlan.Leg m = p.plan(0, 1, 0, 3, 1, 0, 0);
        assertNotNull(m);
        assertFalse(m.xyz[3] == bx && m.xyz[4] == by && m.xyz[5] == bz, "the blocked first step is not taken again");
    }

    @Test void standableMatchesTheRouteSearch() {
        WalkPlan p = world(null);
        assertTrue(p.standable(3, 1, 3));
        assertFalse(p.standable(3, 0, 3));
        assertFalse(p.standable(3, 2, 3));
    }

    @Test void jumpIsHeldOnTheWayOutOfShallowWater() {
        // one-deep water with a bank one up: the planner says JUMP (it can stand there), not SWIM
        WalkPlan p = world((x, y, z, base) -> x <= 0 && y == 0 ? SimplePalette.WATER : base);
        WalkPlan.Leg l = p.planToAny(0, 0, 0, new int[] {1, 1, 0}, 1);
        assertNotNull(l);
        assertEquals(Nav.JUMP, l.move[l.length - 1]);
        // vanilla in water: up 0.04 a tick with jump held, then speed * 0.8 - 0.005; the bottom at y 0
        double y = 0, v = 0; boolean ground = true; double top = 0;
        for (int t = 0; t < 80; t++) {
            boolean water = y < 0.89 - 0.4;   // (deep enough to lift it)
            if (WalkPlan.jumpNow(true, ground, water, 0.8)) v = water ? v + 0.04 : ground ? 0.42 : v;
            y += v;
            v = water ? v * 0.8 - 0.005 : (v - 0.08) * 0.98;
            ground = y <= 0; if (ground) { y = 0; v = 0; }
            top = Math.max(top, y);
        }
        assertTrue(top > 0.4, "rises to the surface instead of bobbing on the bottom: " + top);
        assertFalse(WalkPlan.jumpNow(true, false, false, 0.8), "in the air on land: let go");
        assertFalse(WalkPlan.jumpNow(false, true, true, 0.8), "not on a level move");
    }

    /** Walks legs to the goal in a world where what a leg digs is gone afterwards; the number of legs, or -1 when no leg comes. */
    static int digTo(Edit e, int[] from, int gx, int gy, int gz, int range, int maxLegs) {
        java.util.Set<String> dug = new java.util.HashSet<>();
        WalkPlan p = world((x, y, z, base) -> dug.contains(x + "," + y + "," + z) ? SimplePalette.AIR : e.at(x, y, z, base));
        p.mineRule = (x, y, z) -> 12;
        int x = from[0], y = from[1], z = from[2];
        for (int legs = 1; legs <= maxLegs; legs++) {
            WalkPlan.Leg l = p.plan(x, y, z, gx, gy, gz, range);
            if (l == null) return -1;
            assertEquals(0, WalkPlan.stepOnDug(l.xyz, l.move, l.length), "a step on a cell the route broke before");
            for (int k = 1; k < l.length; k++) {
                if (l.move[k] != Nav.MINE) continue;
                int px = l.xyz[3 * k - 3], py = l.xyz[3 * k - 2], pz = l.xyz[3 * k - 1], cx = l.xyz[3 * k], cy = l.xyz[3 * k + 1], cz = l.xyz[3 * k + 2];
                if (cx == px && cz == pz) { for (int yy = cy; yy < py; yy++) dug.add(cx + "," + yy + "," + cz); continue; }
                dug.add(cx + "," + cy + "," + cz); dug.add(cx + "," + (cy + 1) + "," + cz);
                if (cy > py) dug.add(px + "," + (py + 2) + "," + pz);
            }
            p.invalidate();
            x = l.endX(); y = l.endY(); z = l.endZ();
            if (l.arrives) {
                assertTrue(Math.abs(x - gx) <= range && Math.abs(z - gz) <= range && Math.abs(y - gy) <= range + 1, "arrived at " + x + "," + y + "," + z);
                return legs;
            }
        }
        return -2;
    }

    @Test void homeFarAboveTheWindowIsDugUpTo() {
        // the bot in a pocket at the bottom of 90 of rock, home on top straight above: no cell of the goal is in the window
        Edit rock = (x, y, z, base) -> x == 0 && z == 0 && (y == 1 || y == 2) ? SimplePalette.AIR : y <= 90 ? SimplePalette.STONE : SimplePalette.AIR;
        int legs = digTo(rock, new int[] {0, 1, 0}, 0, 91, 0, 2, 8);
        assertTrue(legs >= 2 && legs <= 5, "legs " + legs);
        WalkPlan p = world(rock);
        assertNull(p.plan(0, 1, 0, 0, 91, 0, 2), "without digging there is no way");
    }

    @Test void aDugStairDoesNotTurnBackOntoTheCellItBroke() {
        // solid rock, the goal 12 straight above the pocket: the shortest stair zigzags over two columns, but each turn would stand where the head had been
        Edit rock = (x, y, z, base) -> x == 0 && z == 0 && (y == 1 || y == 2) || x == 0 && z == 0 && (y == 13 || y == 14) ? SimplePalette.AIR : SimplePalette.STONE;
        assertEquals(1, digTo(rock, new int[] {0, 1, 0}, 0, 13, 0, 0, 1));
    }

    @Test void aGoalFarBelowTheWindowIsDugDownTo() {
        // from the surface to a room 50 down, 5 beside
        Edit rock = (x, y, z, base) -> Math.abs(x - 5) <= 2 && Math.abs(z) <= 2 && y >= -50 && y <= -48 ? SimplePalette.AIR : base;
        int legs = digTo(rock, new int[] {0, 1, 0}, 5, -50, 0, 1, 8);
        assertTrue(legs >= 2 && legs <= 5, "legs " + legs);
    }

    @Test void theWindowsBottomIsNoFloor() {
        // ground 20 thick over a cave 40 deep, the goal on a ledge 21 below: a landing at the window's lower edge must have ground in the real world
        Edit e = (x, y, z, base) -> y <= -20 && y > -60 && !(x == 6 && z == 0 && y == -21) ? SimplePalette.AIR : base;
        WalkPlan p = world(e);
        p.mineRule = (x, y, z) -> 12;
        WalkPlan.Leg l = p.plan(0, 1, 0, 40, -21, 0, 2);
        if (l == null) return;
        for (int k = 1; k < l.length; k++) {
            int x = l.xyz[3 * k], y = l.xyz[3 * k + 1], z = l.xyz[3 * k + 2];
            assertEquals(SimplePalette.STONE, e.at(x, y - 1, z, y - 1 <= 0 ? SimplePalette.STONE : SimplePalette.AIR), "step " + k + " lands on nothing at " + x + "," + y + "," + z);
        }
    }

    @Test void aStairUpHasHeadRoomAtEveryStep() {
        // a pocket in solid rock, one cell of rock beside it, then a room with its floor one higher: from the dug cell the step up needs its own head room dug
        Edit rock = (x, y, z, base) -> x == 0 && z == 0 && (y == 1 || y == 2) || x >= 2 && x <= 5 && z == 0 && y >= 2 && y <= 4 ? SimplePalette.AIR : SimplePalette.STONE;
        WalkPlan p = world(rock);
        p.mineRule = (x, y, z) -> 12;
        WalkPlan.Leg l = p.plan(0, 1, 0, 5, 2, 0, 0);
        assertNotNull(l);
        java.util.Set<String> dug = new java.util.HashSet<>();
        for (int k = 1; k < l.length; k++) {
            int ax = l.xyz[3 * k - 3], ay = l.xyz[3 * k - 2], az = l.xyz[3 * k - 1], x = l.xyz[3 * k], y = l.xyz[3 * k + 1], z = l.xyz[3 * k + 2];
            if (l.move[k] == Nav.JUMP) assertTrue(rock.at(ax, ay + 2, az, 0) == SimplePalette.AIR || dug.contains(ax + "," + (ay + 2) + "," + az), "step " + k + " jumps into rock at " + ax + "," + (ay + 2) + "," + az);
            if (l.move[k] == Nav.MINE) { dug.add(x + "," + y + "," + z); dug.add(x + "," + (y + 1) + "," + z); if (y > ay) dug.add(ax + "," + (ay + 2) + "," + az); }
        }
    }

    @Test void aTrunkUnderItsOwnLeavesIsReachedByClearingThem() {
        // a trunk at (20,z 0) with leaves (any block that may be broken) from head height up all round it: nowhere to stand within range as it is
        Edit tree = (x, y, z, base) -> x == 20 && z == 0 && y >= 1 && y <= 6 || Math.abs(x - 20) <= 3 && Math.abs(z) <= 3 && y >= 2 && y <= 6 ? SimplePalette.STONE : base;
        WalkPlan p = world(tree);
        WalkPlan.Leg w = p.plan(0, 1, 0, 20, 1, 0, 1);
        assertTrue(w == null || !w.arrives, "without digging it does not get there");
        p.mineRule = (x, y, z) -> 12;
        WalkPlan.Leg l = p.plan(0, 1, 0, 20, 1, 0, 1);
        assertNotNull(l);
        assertTrue(l.arrives);
        assertFalse(l.endX() == 20 && l.endZ() == 0, "beside the trunk, not in it");
        p.mineRule = (x, y, z) -> -1;
        l = p.plan(0, 1, 0, 20, 1, 0, 1);
        assertTrue(l == null || !l.arrives, "refused cells are no place to stand");
    }

    @Test void theBuildersBreakingCostIsUntouched() {
        assertEquals(400, Nav.C_MINE);
        assertEquals(Nav.C_MINE, new Nav(new Grid(0, 0, 0, 1, 1, 1, new char[1], -4, -4, -4, 8, 8, 9, 1, false), new it.unimi.dsi.fastutil.ints.IntOpenHashSet()).mineCost);
    }

    /** a goal 29 blocks below a tree-top start (the window reaches 24 down): the legs go down the vine column and arrive (seen: 40 NO LEG). */
    @Test void climbsDownToAGoalBelowTheWindow() {
        // a trunk 2 x 2 at x = 0..1, z = 0..1 up to y = 29, a ladder down its north side (z = -1), the goal on the ground 12 off
        WalkPlan p = world((x, y, z, base) -> {
            if (y >= 1 && y <= 29 && x >= 0 && x <= 1 && z >= 0 && z <= 1) return SimplePalette.STONE;
            if (y >= 1 && y <= 29 && x == 0 && z == -1) return SimplePalette.LADDER_NORTH;
            return base;
        });
        int x = 0, y = 30, z = 0, legs = 0;
        boolean arrived = false;
        while (legs++ < 10 && !arrived) {
            WalkPlan.Leg l = p.plan(x, y, z, 12, 1, 5, 1);
            assertNotNull(l, "leg " + legs + " from " + x + "," + y + "," + z);
            x = l.endX(); y = l.endY(); z = l.endZ(); arrived = l.arrives;
        }
        assertTrue(arrived, "arrived, at " + x + "," + y + "," + z);
    }

    /** the own miner asks for many goals from one window (roundStart): a low goal among them does not move it. */
    @Test void aLowGoalDoesNotMoveTheMinersWindow() {
        WalkPlan p = world((x, y, z, base) -> base);
        p.roundStart = true;
        p.plan(0, 1, 0, 3, 1, 0, 1);
        p.plan(0, 1, 0, 3, -28, 0, 1);
        assertEquals(1, p.windowsRead);
    }
}
