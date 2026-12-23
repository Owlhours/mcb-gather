package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/** What the run does when a round fails, as far as its temporary blocks go. */
class DirtShortTest {
    /** A build that uses cobblestone: dirt is its only temporary kind. */
    static final List<String> DIRT_ONLY = List.of("dirt");
    static final List<String> BOTH = List.of("dirt", "cobblestone");

    static DirtShort.After after(List<String> kinds, int sameFailures, int dirtGoal, int dirt) {
        return DirtShort.failedRound("dirt", kinds, null, sameFailures, dirtGoal, dirt, DirtShort.COUNT);
    }

    /** A dirt round of such a build that failed thrice, the builder's requirement being {@code temp} by now. */
    static DirtShort.After again(int temp, int dirtGoal, int dirt) {
        return DirtShort.failedRound("dirt", DIRT_ONLY, null, 3, dirtGoal, dirt, temp);
    }

    // ---- the switch

    @Test
    void aFailedDirtRoundSwitchesToCobblestoneWhereTheBuildAllowsIt() {
        assertEquals(DirtShort.What.COBBLESTONE, after(BOTH, 1, 32, 25).what());
        assertEquals(DirtShort.What.PLAN_AGAIN, DirtShort.failedRound("sand", BOTH, null, 1, 32, 25, 32).what(), "not a dirt round");
        assertEquals(DirtShort.What.PLAN_AGAIN, DirtShort.failedRound("dirt", BOTH, "cobblestone", 1, 32, 25, 32).what(), "already switched");
    }

    @Test
    void theSwitchDoesNotAskWhetherDirtIsATemporaryKind() {
        // a build that places dirt: cobblestone is its only temporary kind, and its failed dirt round switched too
        List<String> cobbleOnly = List.of("cobblestone");
        assertEquals(DirtShort.What.COBBLESTONE, after(cobbleOnly, 1, 40, 10).what());
        assertEquals(DirtShort.What.COBBLESTONE, after(cobbleOnly, 3, 40, 10).what(), "the count starts again");
        assertEquals(DirtShort.What.END, DirtShort.failedRound("dirt", cobbleOnly, "cobblestone", 3, 40, 10, 32).what(), "once");
    }

    // ---- the build uses cobblestone, 25 of 32 dirt carried, "found no grass_block" thrice

    @Test
    void aCobblestoneBuildMakesDoWithTheDirtItHasRatherThanEnd() {
        assertEquals(DirtShort.What.FEWER, after(DIRT_ONLY, 1, 32, 25).what(), "at once: two more rounds cost minutes");
        assertEquals(DirtShort.What.PLAN_AGAIN, after(DIRT_ONLY, 1, 32, 23).what(), "too few to build with: two more tries");
        assertEquals(DirtShort.What.PLAN_AGAIN, after(DIRT_ONLY, 2, 32, 23).what());
        assertEquals(DirtShort.What.END, after(DIRT_ONLY, 3, 32, 23).what());
        DirtShort.After a = after(DIRT_ONLY, 3, 32, 25);
        assertNotEquals(DirtShort.What.END, a.what(), "25 of 32 temporary blocks carried");
        assertEquals(25, a.dirtGoal());
    }

    @Test
    void theBuilderAsksForNoMoreThanTheDirtThereIs() {
        DirtShort.After a = after(DIRT_ONLY, 3, 32, 25);
        assertEquals(DirtShort.What.FEWER, a.what());
        assertEquals(25, a.temp());
        assertEquals(DirtShort.COUNT, after(DIRT_ONLY, 1, 32, 23).temp(), "no fewer while it still tries");
        assertEquals(DirtShort.COUNT, after(BOTH, 1, 32, 25).temp(), "cobblestone stands in for all of them");
    }

    @Test
    void underTheFloorTheRunStillEnds() {
        assertEquals(DirtShort.What.FEWER, after(DIRT_ONLY, 3, 32, DirtShort.LEAST).what());
        assertEquals(DirtShort.What.END, after(DIRT_ONLY, 3, 32, DirtShort.LEAST - 1).what());
        assertEquals(DirtShort.What.END, after(DIRT_ONLY, 3, 32, 0).what());
    }

    @Test
    void dirtTheBuildItselfNeedsIsNotGivenUp() {
        // a build that places dirt has other temporary kinds
        assertEquals(DirtShort.What.END, DirtShort.failedRound("dirt", List.of("cobblestone"), "cobblestone", 3, 40, 39, 32).what());
        assertEquals(DirtShort.What.END, after(List.of(), 3, 40, 39).what());
        // 8 for farmland (or a pillar up to the site) on top of the 32: those come first
        DirtShort.After a = after(DIRT_ONLY, 3, 40, 33);
        assertEquals(DirtShort.What.FEWER, a.what());
        assertEquals(33, a.dirtGoal());
        assertEquals(25, a.temp());
        assertEquals(DirtShort.What.END, after(DIRT_ONLY, 3, 40, 23).what(), "15 to spare");
        assertEquals(31, after(DIRT_ONLY, 3, 40, 39).temp(), "one short");
        // on cobblestone temporary blocks, a dirt round is for the build
        assertEquals(DirtShort.What.END, DirtShort.failedRound("dirt", BOTH, "cobblestone", 3, 40, 30, 32).what());
    }

    @Test
    void onlyADirtGatherIsMadeDoWith() {
        assertEquals(DirtShort.What.END, DirtShort.failedRound("cobblestone", DIRT_ONLY, null, 3, 32, 25, 32).what());
        assertEquals(DirtShort.What.END, DirtShort.failedRound(null, DIRT_ONLY, null, 3, 32, 25, 32).what(), "a craft or a smelt");
        assertEquals(DirtShort.What.END, DirtShort.failedRound("sand", null, null, 3, 0, 0, 32).what());
        assertEquals(DirtShort.What.END, after(DIRT_ONLY, 3, 32, 32).what(), "nothing short");
    }

    @Test
    void usedUpOnTheWayBackItIsLoweredAgainDownToTheFloor() {
        DirtShort.After a = again(30, 30, 26);
        assertEquals(DirtShort.What.FEWER, a.what());
        assertEquals(26, a.temp());
        assertEquals(DirtShort.What.END, again(26, 26, 23).what());
        assertEquals(26, DirtShort.failedRound("dirt", DIRT_ONLY, null, 1, 30, 26, 30).temp(), "one failure is enough");
        assertEquals(30, DirtShort.failedRound("dirt", DIRT_ONLY, null, 1, 30, 23, 30).temp(), "below the floor one failure lowers nothing");
    }

    @Test
    void theFloorIs24() {
        assertEquals(DirtShort.What.FEWER, after(DIRT_ONLY, 3, 32, 24).what());
        assertEquals(DirtShort.What.END, after(DIRT_ONLY, 3, 32, 23).what());
    }

    // ---- once lowered, the goal's dirt beyond the builder's requirement is still spoken for

    @Test
    void aPillarAddedAfterLoweringIsReserved() {
        // lowered to 25, then the walk back adds 6 for a pillar: 25 carried leave the builder 19
        assertEquals(DirtShort.What.END, again(25, 31, 25).what());
        // lowered to 30, the same 6: 30 carried leave 24
        DirtShort.After a = again(30, 36, 30);
        assertEquals(DirtShort.What.FEWER, a.what());
        assertEquals(30, a.dirtGoal());
        assertEquals(24, a.temp());
    }

    @Test
    void farmlandDirtIsStillReservedTheSecondTime() {
        DirtShort.After first = after(DIRT_ONLY, 3, 40, 32);   // 8 for farmland
        assertEquals(32, first.dirtGoal());
        assertEquals(24, first.temp());
        // 4 used: 28 carried are 8 for farmland and 20 to spare
        assertEquals(DirtShort.What.END, again(first.temp(), first.dirtGoal(), 28).what());
    }

    /** 32 dirt, 5 used on the way up, so 7 more in the goal: none to be had. It still starts with 27. */
    @Test
    void whatTheWayHomeAddedIsNotKeptBack() {
        WalkSlack slack = new WalkSlack();
        int goal = 32 + slack.raise(java.util.Map.of("dirt", 5), java.util.Map.of("dirt", 5)).get("dirt");
        assertEquals(39, goal);
        assertEquals(DirtShort.What.END, DirtShort.failedRound("dirt", DIRT_ONLY, null, 3, goal, 27, 32).what(), "with the slack kept back it would end");
        goal -= slack.giveUp("dirt");
        DirtShort.After a = DirtShort.failedRound("dirt", DIRT_ONLY, null, 3, goal, 27, 32);
        assertEquals(DirtShort.What.FEWER, a.what());
        assertEquals(27, a.temp());
        assertEquals(0, slack.added("dirt"));
    }

    /** A build that itself uses dirt has cobblestone as its only temporary kind: its first failed search for dirt must not end the run. */
    @Test
    void onlyTheBuildWithLessDirtActsBeforeTheThirdFailure() {
        DirtShort.After a = DirtShort.failedRound("dirt", List.of("cobblestone"), null, 1, 40, 10, 32);
        assertEquals(DirtShort.What.COBBLESTONE, a.what());
        assertEquals(true, DirtShort.waits(a, 1));
        assertEquals(false, DirtShort.waits(a, 3));
        assertEquals(false, DirtShort.waits(new DirtShort.After(DirtShort.What.FEWER, 31, 31), 1));
    }
}
