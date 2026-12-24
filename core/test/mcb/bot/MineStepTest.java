package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The own miner's memory between ticks, staircases, steps and runs; each test is a fault that was in OwnMine. */
class MineStepTest {
    /** Stairs from (0,y,0) along +x, one down a step. */
    private static MinePlan.Tunnel stairs(int y, int steps) {
        MinePlan.Tunnel t = new MinePlan.Tunnel();
        t.steps = steps; t.feet = new int[3 * (steps + 1)]; t.dig = new int[0];
        for (int k = 0; k <= steps; k++) { t.feet[3 * k] = k; t.feet[3 * k + 1] = y - k; }
        return t;
    }

    private static MinePlan.Tunnel shaft(int y, int steps) {
        MinePlan.Tunnel t = stairs(y, steps);
        for (int k = 0; k <= steps; k++) t.feet[3 * k] = 0;
        return t;
    }

    @Test void aSlowWalkDoesNotUseUpTheNextStaircasesTime() {
        // seen: a walk of about 160 ticks that did not get into its step, then a staircase given up after 4 ticks: 58 stone went to Baritone
        MineStep m = new MineStep();
        m.begin(1);
        m.stairs(stairs(1, 4), 0, 1, 0);
        m.walking = true; m.ticks = 160; m.dug = 2;
        m.stairs(stairs(1, 3), 0, 1, 0);
        assertEquals(0, m.ticks); assertEquals(0, m.dug); assertEquals(0, m.step); assertFalse(m.walking);
    }

    @Test void movingFromTheBottomOfItsOwnHoleDoesNotGoDeeper() {
        MineStep m = new MineStep();
        m.begin(1);
        assertEquals(-7, m.lowest(true));
        m.stairs(stairs(1, 8), 0, 1, 0);
        assertEquals(-7, m.lowestAfterMove());
        m.movedTo(-7);
        assertEquals(-7, m.lowest(true), "still 8 below where the step started");
    }

    @Test void movingDownFromATreeCountsFromTheGround() {
        // started in a tree at y 77, ground at 72, the stone 9 below the tree
        MineStep m = new MineStep();
        m.begin(77);
        assertEquals(Integer.MIN_VALUE, m.lowestAfterMove());
        m.movedTo(72);
        assertEquals(64, m.lowest(true)); assertEquals(69, m.lowestFar());
    }

    @Test void aNewRunRemembersNothingOfTheLast() {
        MineStep m = new MineStep();
        m.begin(1);
        m.stairs(stairs(1, 4), 0, 1, 0);
        for (int k = 0; k < 4; k++) m.stepDone();
        m.handed = true; m.moved = true;
        assertTrue(m.belowStairs(4, -3, 0)); assertTrue(m.isFloor(4, -4, 0));
        m.newRun();
        assertFalse(m.handed); assertFalse(m.moved); assertFalse(m.belowStairs(4, -3, 0)); assertFalse(m.isFloor(4, -4, 0));
    }

    @Test void aStepStartedAgainHasAllItsTries() {
        MineStep m = new MineStep();
        m.begin(1); m.fails = 2;
        m.begin(1);
        assertEquals(0, m.fails);
    }

    @Test void aStaircaseGivenUpForbidsOnlyTheFloorsItReached() {
        MineStep m = new MineStep();
        m.begin(1);
        m.stairs(stairs(1, 4), 0, 1, 0);
        m.stepDone();
        assertTrue(m.isFloor(0, 0, 0)); assertTrue(m.isFloor(1, -1, 0));
        assertFalse(m.isFloor(2, -2, 0), "not reached");
    }

    @Test void aShaftIsNoWayBackUp() {
        MineStep m = new MineStep();
        m.begin(1);
        m.stairs(stairs(1, 4), 0, 1, 0);
        m.stairs(shaft(-3, 2), 4, -3, 0);
        assertFalse(m.belowStairs(4, -5, 0));
    }

    @Test void afterBaritoneDugOnTheStairsAreNoWayBack() {
        // seen: Baritone dug 19 below the miner's stairs; the next step then tried to walk back to them for 30 s and ended 12 deeper
        MineStep m = new MineStep();
        m.begin(1);
        m.stairs(stairs(1, 4), 0, 1, 0);
        assertTrue(m.belowStairs(4, -3, 0));
        m.toBaritone();
        assertTrue(m.handed);
        m.newKind(); m.begin(-18);
        assertFalse(m.belowStairs(4, -18, 0));
    }

    @Test void onlyTheCellsItOpenedInThisStepAreItsOwnHole() {
        MineStep m = new MineStep();
        m.begin(1);
        assertFalse(m.isOwn(1, 0, 0));
        m.stairs(stairs(1, 4), 0, 1, 0);
        m.stepDone();
        assertTrue(m.isOwn(1, 0, 0)); assertFalse(m.isOwn(2, -1, 0), "not reached yet");
        m.broke(5, 0, 5);
        assertTrue(m.isOwn(5, 0, 5));
        m.begin(1);
        assertFalse(m.isOwn(1, 0, 0)); assertFalse(m.isOwn(5, 0, 5));
    }
}
