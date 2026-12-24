package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/** The walk back's climb rules. */
class WalkHomeTest {
    static final int HOME = 80;
    static final int STUCK = 20 * 20 + 1;

    /** {@link WalkHome#climbBelowStart} for a stuck, not yet climbing bot: {@code below} the start, {@code dx, dz} off. */
    static boolean belowStart(int below, int dx, int dz) {
        return WalkHome.climbBelowStart(false, false, HOME - below, HOME, dx, dz, STUCK);
    }

    /** What GoHome asks before {@link WalkHome#climbBelowHome}: a repath is due, then the rule. */
    static boolean belowHome(boolean raised, int below, int sinceGain) {
        return WalkHome.repathDue(false, sinceGain, STUCK) && WalkHome.climbBelowHome(false, raised, HOME - below, HOME);
    }

    // ---- stuck below the start point, climb with the build's own blocks

    @Test
    void stuckOnTheWayUpToATreeTopMayClimb() {
        assertTrue(belowStart(6, 1, 1), "1.5 out, 6 below");
        assertTrue(belowStart(2, 0, 0), "more than 1 below");
        assertFalse(belowStart(1, 0, 0), "1 below is a step up");
        assertFalse(belowStart(-3, 0, 0), "above the start");
    }

    @Test
    void onlyAfter20SecondsWithoutGettingCloser() {
        assertFalse(WalkHome.climbBelowStart(false, false, HOME - 6, HOME, 1, 1, 20 * 20));
        assertTrue(WalkHome.climbBelowStart(false, false, HOME - 6, HOME, 1, 1, 20 * 20 + 1));
        assertFalse(WalkHome.climbBelowStart(true, false, HOME - 6, HOME, 1, 1, STUCK), "already home");
        assertFalse(WalkHome.climbBelowStart(false, true, HOME - 6, HOME, 1, 1, STUCK), "once per walk");
    }

    // ---- that rule only right below the start point

    @Test
    void startPointRuleStopsAt12Below() {
        assertTrue(belowStart(12, 0, 0));
        assertFalse(belowStart(13, 0, 0));
        assertFalse(belowStart(42, 0, 0), "42 below a mountain-top start");
    }

    @Test
    void startPointRuleStopsAt6Sideways() {
        assertTrue(belowStart(6, 6, 0));
        assertTrue(belowStart(6, 0, -6));
        assertFalse(belowStart(6, 7, 0));
        assertFalse(belowStart(6, -5, 4), "6.4 away in a straight line, though neither axis is over 6");
    }

    /**
     * What that limit is for, over both rules: back from a far forest, far below a mountain-top start, the walk must not
     * put the build's blocks down (it pillared with the build's dirt, ran short, gathered and pillared again until out
     * of time). Fails on today's code: the second rule allows it 3 or more below home at any distance.
     */
    @Disabled("known bug: climbBelowHome allows the climb at any distance and depth, so the limit of 6 sideways and 12 below does not hold")
    @Test
    void farBelowAndFarOutNoRuleClimbsWithTheBuildsBlocks() {
        assertFalse(belowStart(42, 30, 30));
        assertFalse(belowHome(false, 42, STUCK), "climbBelowHome lets it pillar with the build's dirt");
    }

    // ---- well below a home that is not a raised one

    @Test
    void wellBelowAnUnraisedHomeMayClimbAtAnyDistance() {
        // neither is within the start-point rule's reach sideways
        assertFalse(belowStart(8, 8, 0));
        assertTrue(belowHome(false, 8, STUCK), "8 away, y 67 vs 75");
        assertFalse(belowStart(18, 18, 0));
        assertTrue(belowHome(false, 18, STUCK), "18 away, y 88 vs 106");
    }

    @Test
    void belowHomeRuleNeeds3Below() {
        assertTrue(belowHome(false, 3, STUCK));
        assertFalse(belowHome(false, 2, STUCK));
    }

    @Test
    void belowHomeRuleLeavesARaisedHomeToItsPillarAndFiresOnce() {
        assertFalse(belowHome(true, 8, STUCK), "a raised home");
        assertFalse(WalkHome.climbBelowHome(true, false, HOME - 8, HOME), "already climbing");
    }

    @Test
    void belowHomeRuleWaitsForNoProgress() {
        assertFalse(belowHome(false, 8, 20 * 20));
        assertFalse(WalkHome.repathDue(false, STUCK, 20 * 20), "the path was asked for again 20 s ago or less");
        assertFalse(WalkHome.repathDue(true, STUCK, STUCK), "already home");
    }

    @Test
    void climbKindsAreTheTemporaryKindsThenTheOthersOnceEach() {
        String[] scaffold = {"dirt", "cobblestone", "netherrack"};
        assertEquals(List.of("cobblestone", "dirt", "netherrack"),
                new ArrayList<>(WalkHome.climbKinds(List.of("cobblestone"), scaffold)));
        assertEquals(List.of("dirt", "cobblestone", "netherrack"),
                new ArrayList<>(WalkHome.climbKinds(List.of(), scaffold)));
    }

    /** On a detour far from home the build's blocks wait for the second re-path. */
    @Test void farFromHomeItWaitsLonger() {
        assertTrue(WalkHome.climbBelowHome(false, false, 60, 75, 20, 401));
        assertFalse(WalkHome.climbBelowHome(false, false, 60, 112, 105, 401));
        assertTrue(WalkHome.climbBelowHome(false, false, 60, 112, 105, 701));
        assertFalse(WalkHome.climbBelowHome(true, false, 60, 112, 105, 701), "once a walk");
    }

    // ---- the pillar to a raised home is sized by the climb too

    @Test
    void thePillarIsSizedByTheClimbFromWhereTheBotStands() {
        assertEquals(20, WalkHome.pillarSlack(6, 52, 69), "6 measured under home, 17 to climb");
        assertEquals(9, WalkHome.pillarSlack(6, 66, 69), "the height under home where that is more");
        assertEquals(9, WalkHome.pillarSlack(6, 90, 69), "from above: nothing to climb");
        assertEquals(43, WalkHome.pillarSlack(6, -60, 69), "a climb out of a mine counts as 40 at most");
    }
}
