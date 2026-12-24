package mcb.gather;

import static mcb.gather.PlannerTest.m;
import static mcb.gather.PlannerTest.planner;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Replanning, storage and inventory room: cases from a review, on the code the client runs (StockPlan, Arrival, TempBlocks, HaulLoad, Survey). */
class ReplanTest {
    static final Set<String> FOREST = Set.of("grass_block", "dirt", "oak_log", "stone");

    // ---------------------------------------------------------------------------------------------- storage and depot

    /** The build site's chest is put down by this run: one lying in a supply container has to be fetched, not left to the build. */
    @Test void theDepotChestIsFetchedAlsoFromASupplyContainer() {
        Plan base = StockPlan.plan(planner(), m("chest", 1), Map::of, m(), m(), m("chest", 5), Set.of(), FOREST);
        assertEquals(m("chest", 1), base.take(), "(control) from a container that is no supply container it is taken");
        Plan p = StockPlan.plan(planner(), m("chest", 1), Map::of, m(), m("chest", 5), m("chest", 5), Set.of(), FOREST);
        assertEquals(m("chest", 1), p.take(), "the chest to put down at the site is taken out of storage");
    }

    /** README: "makes as many trips as it needs": after loading up, the chest at the site must still be openable. */
    @Test void aFullLoadLeavesAHandToOpenTheSitesChestWith() {
        String[] item = new String[36];
        int[] n = new int[36];
        Map<String, Integer> want = m("stone_bricks", 20 * 64, "oak_planks", 20 * 64), trip = new LinkedHashMap<>();
        java.util.function.IntSupplier empty = () -> { int f = 0; for (String s : item) if (s == null) f++; return f; };
        boolean full = HaulLoad.take(want, i -> 100 * 64, i -> HaulLoad.room(0, empty.getAsInt(), 64, 1), (it, k) -> {
            int put = 0;
            for (int s = 0; s < 36 && put < k; s++) {
                if (item[s] != null && !item[s].equals(it)) continue;
                int t = Math.min(64 - n[s], k - put);
                item[s] = it; n[s] += t; put += t;
            }
            return put;
        }, trip::put);
        assertEquals(35 * 64, trip.values().stream().mapToInt(Integer::intValue).sum(), "all but one slot are used");
        assertTrue(HaulLoad.over(full, empty.getAsInt(), 1), "(control) the load is over and goes to the site");
        int hand = HaulLoad.hand(0, true, i -> item[i] == null, i -> item[i] == null);   // (all it carries are blocks)
        assertTrue(hand >= 0, "no free hand to open the site's chest with, carrying " + trip);
    }

    /** README: "It walks to every chest": a survey the player broke off (a key press) has containers it never looked into. */
    @Test void aSurveyBrokenOffIsNotTakenForAWholeOne() {
        assertTrue(Survey.reusable(true, 60_000, 4, 0), "(control) a finished one is");
        assertFalse(Survey.reusable(true, 60_000, 4, 5), "5 containers never looked into, and the survey is used again");
    }

    /** Not looked into yet when the plan was shown (kept as an empty box), known by the time it is confirmed. */
    @Test void aSupplyContainerSeenSinceThePlanCounts() {
        assertEquals(m("oak_planks", 64), Survey.supply(m(), false, () -> m("oak_planks", 64)), "contents of the supply container");
        assertEquals(m("oak_planks", 10), Survey.supply(m("oak_planks", 10), true, () -> m("oak_planks", 64)), "(control) the bot's own look into it counts");
    }

    // ------------------------------------------------------------------------------------------------ arriving home

    /** Ways home until the build may start when each puts down {@code took}; -1: not within 50. In between everything short is got again. */
    static int waysHome(Map<String, Integer> goal0, Map<String, Integer> kept, Map<String, Integer> stored, Map<String, Integer> took) {
        Planner p = planner();
        WalkSlack slack = new WalkSlack();
        Map<String, Integer> goal = new LinkedHashMap<>(goal0), bag = new HashMap<>(kept);
        for (var e : goal.entrySet()) bag.put(e.getKey(), e.getValue());
        for (int way = 1; way <= 50; way++) {
            for (var e : took.entrySet()) bag.merge(e.getKey(), -e.getValue(), Integer::sum);
            Plan again = p.plan(goal, bag, stored, Set.of(Planner.TABLE, Planner.FURNACE), FOREST);
            if (again.done() || Arrival.withinSlack(slack, again)) return way;
            for (var e : Arrival.raise(slack, again, took).entrySet()) goal.merge(e.getKey(), e.getValue(), Integer::sum);
            for (var e : goal.entrySet()) bag.merge(e.getKey(), e.getValue(), Math::max);
        }
        return -1;
    }

    /** WalkSlack: "what a way home took is added to the goal on top"; here a chest of the base holds the dirt. */
    @Test void theWayHomesDirtFromStorageEndsTheLoopToo() {
        assertEquals(2, waysHome(m("dirt", 32), m(), m(), m("dirt", 3)), "(control) dug from the ground");
        assertEquals(2, waysHome(m("dirt", 32), m(), m("dirt", 1000), m("dirt", 3)), "taken from a chest (-1: never ends)");
    }

    /** The same with a kind that is smelted: stone, which the walker puts down as well (OwnWalk.footing). */
    @Test void theWayHomesStoneEndsTheLoopToo() {
        assertEquals(2, waysHome(m("dirt", 32, "stone", 8), m("stone_pickaxe", 1, "coal", 8), m(), m("stone", 1)), "smelted again (-1: never ends)");
    }

    /** WalkSlack: "Per kind: spare dirt does not make up for missing cobblestone"; the raised home's rule builds with the build's own blocks missing. */
    @Test void aRaisedHomeDoesNotBuildShortOfTheBuildsOwnBlocks() {
        Plan again = planner().plan(m("cobblestone", 64, "dirt", 32 + 8), m("cobblestone", 60, "dirt", 40, "stone_pickaxe", 1), Set.of(), FOREST);
        assertEquals("[gather 4 cobblestone]", again.steps().toString(), "(control) only the build's cobblestone is short");
        WalkSlack slack = new WalkSlack();
        slack.note("dirt", 8);
        assertFalse(Arrival.withinSlack(slack, again), "8 dirt gathered on top for the pillar; 4 of the build's 64 cobblestone missing: not to be built");
    }

    // -------------------------------------------------------------------------------------------- temporary blocks

    static Map<String, Integer> gathered(Plan p) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Step s : p.steps()) if (s instanceof Step.Gather g) out.merge(g.item(), g.count(), Integer::sum);
        return out;
    }

    /** "a dirt round that fails: the temporary blocks are cobblestone from now on": also with dirt on top for the way home. */
    @Test void afterAFailedDirtRoundNoMoreDirtIsGathered() {
        for (int[] c : new int[][] {{0, 12}, {22, 12}, {22, 34}}) {
            int slack = c[0];
            TempBlocks t = new TempBlocks(List.of("dirt", "cobblestone"), 32, s -> { });
            Map<String, Integer> goal = m("dirt", 32 + slack), have = m("dirt", c[1], "wooden_pickaxe", 1);
            assertTrue(gathered(planner().plan(t.goal(goal, have, FOREST, false), have, Set.of(), FOREST)).containsKey("dirt"), "(control) dirt first");
            assertTrue(t.dirtFailed());
            Map<String, Integer> g = gathered(planner().plan(t.goal(goal, have, FOREST, false), have, Set.of(), FOREST));
            assertFalse(g.containsKey("dirt"), "still to gather after the dirt round failed, with " + slack + " dirt on top and " + c[1] + " carried: " + g);
            assertEquals(32 + slack - (c[1] >= 32 ? c[1] : 0), g.get("cobblestone"), "cobblestone instead");
        }
    }

    /** "the build's temporary kind beyond its need": in a desert that is cobblestone, not dirt that is not there. */
    @Test void aRaisedHomesPillarIsOfTheTemporaryKindInUse() {
        TempBlocks t = new TempBlocks(List.of("dirt", "cobblestone"), 32, s -> { });
        Map<String, Integer> goal = m("dirt", 32), have = m("cobblestone", 32);
        assertEquals(m("cobblestone", 32), t.goal(goal, have, Set.of("sand", "stone"), false), "(control) no dirt near");
        assertEquals("cobblestone", t.pillarKind(goal, have, 13), "the kind gathered for the pillar");
        // the 32 carried are the build's temporary blocks, none of them spare
        goal.merge("cobblestone", TempBlocks.pillarExtra("cobblestone", t.goal(goal, have, Set.of(), false), have, 13), Integer::sum);
        assertEquals(m("cobblestone", 45), t.goal(goal, have, Set.of(), false));
    }

    /** "as many as the pillar is tall, plus 2, are gathered first": 6 spare dirt must not be counted twice. */
    @Test void theRaisedHomesPillarIsGatheredWhole() {
        int tall = 10, build = 32;
        for (int spare : new int[] {0, 6}) {
            Map<String, Integer> goal = m("dirt", build), have = m("dirt", build + spare);
            goal.merge("dirt", TempBlocks.pillarExtra("dirt", goal, have, tall + 3), Integer::sum);
            int carried = have.get("dirt") + gathered(planner().plan(goal, have, Set.of(), FOREST)).getOrDefault("dirt", 0);
            assertTrue(carried - tall >= build, "with " + spare + " spare, " + carried + " dirt for a pillar of " + tall + " and the build's " + build + ": " + (carried - tall) + " left");
        }
    }

    @Test void aToolOnTheHotbarOpensTheChestToo() {
        assertEquals(0, HaulLoad.keep(true, true, 1, 0), "a pickaxe on the hotbar: the last free slot is loaded as well");
        assertEquals(1, HaulLoad.keep(true, false, 5, 0), "blocks everywhere: an empty hand is needed");
        assertEquals(0, HaulLoad.keep(true, false, 1, 0), "or nothing at all could be taken");
        assertEquals(1, HaulLoad.keep(true, false, 1, 54), "54 go on the stacks carried: the slot stays empty");
        assertEquals(0, HaulLoad.keep(false, false, 5, 0), "(control) not for the site chests");
    }

    @Test void dirtCarriedAgainIsTheTemporaryKindAgain() {
        TempBlocks t = new TempBlocks(List.of("dirt", "cobblestone"), 32, s -> { });
        Map<String, Integer> goal = m("dirt", 32);
        t.goal(goal, m("cobblestone", 1), Set.of("stone"), false);
        assertEquals("cobblestone", t.pillarKind(goal, m("cobblestone", 1), 13), "(control) no dirt near");
        Map<String, Integer> have = m("dirt", 50, "cobblestone", 1);
        assertEquals("dirt", t.pillarKind(goal, have, 13));
        assertEquals(0, TempBlocks.pillarExtra("dirt", t.goal(goal, have, Set.of("stone"), false), have, 13), "18 spare are enough");
    }

    @Test void dirtCarriedCountsAfterAFailedRoundToo() {
        TempBlocks t = new TempBlocks(List.of("dirt", "cobblestone"), 32, s -> { });
        Map<String, Integer> goal = m("dirt", 54), have = m("dirt", 54, "wooden_pickaxe", 1);
        assertTrue(t.dirtFailed());
        assertEquals(Map.of(), gathered(planner().plan(t.goal(goal, have, FOREST, false), have, Set.of(), FOREST)));
    }

    @Test void whatIsSpareIsThePillar() {
        TempBlocks t = new TempBlocks(List.of("dirt", "cobblestone"), 32, s -> { });
        Map<String, Integer> goal = m("dirt", 32);
        t.goal(goal, m("cobblestone", 60), Set.of("sand"), false);
        assertEquals("cobblestone", t.pillarKind(goal, m("dirt", 32, "cobblestone", 60), 13), "no dirt near, 60 cobblestone spare");
        assertTrue(t.dirtFailed());
        assertEquals("dirt", t.pillarKind(m("dirt", 54), m("dirt", 80), 13), "26 dirt spare");
    }

    @Test void aFewSpareBlocksOfTheOtherKindAreNoPillar() {
        // the way up puts down the dirt first, whatever the list says: the other kind will do only when the build can have it instead
        TempBlocks t = new TempBlocks(List.of("dirt", "cobblestone"), 32, s -> { });
        Map<String, Integer> goal = m("dirt", 32), have = m("dirt", 32, "cobblestone", 20);
        t.goal(goal, have, FOREST, false);
        assertEquals("dirt", t.pillarKind(goal, have, 13));
        t.goal(goal, m("cobblestone", 20), Set.of("sand"), false);
        assertEquals("cobblestone", t.pillarKind(goal, m("dirt", 28, "cobblestone", 20), 13), "28 dirt are not the build's 32");
    }

    @Test void asManyTemporaryBlocksAsTheBuildNeeds() {
        // a big build that needs 200: with 40 dirt carried they are not all there yet, and in a desert all 200 become cobblestone
        TempBlocks t = new TempBlocks(List.of("dirt", "cobblestone"), 200, s -> { });
        Map<String, Integer> goal = m("oak_planks", 9, "dirt", 200 + 7);   // (7 for farmland)
        assertEquals(m("oak_planks", 9, "dirt", 7, "cobblestone", 200), t.goal(goal, m("dirt", 40), Set.of("sand"), false));
        assertEquals(goal, t.goal(goal, m("dirt", 200), Set.of("sand"), false), "enough dirt is there");
        assertTrue(t.dirtFailed());
        assertEquals(m("oak_planks", 9, "cobblestone", 207), t.goal(goal, m("dirt", 40), Set.of("dirt"), false), "40 dirt are not enough for the build");
    }

    @Test void twiceTheDryRunsCountAndTwoButNeverFewerThanBefore() {
        assertEquals(32, TempBlocks.toBring(0));
        assertEquals(32, TempBlocks.toBring(6));
        assertEquals(42, TempBlocks.toBring(20));
        // b2parity's six builds, loose blocks only: {dry run, real need}
        for (int[] b : new int[][] {{6, 6}, {1, 1}, {52, 42}, {18, 15}, {0, 0}, {20, 38}}) assertTrue(TempBlocks.toBring(b[0]) >= b[1], b[1] + " needed");
    }
}
