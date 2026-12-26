package mcb.gather;

import static mcb.gather.PlannerTest.m;
import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** A big smelt shared over several furnaces: off unless the executor says how many it can fill; then no furnace gets more than it holds. */
class ShareSmeltTest {
    static Planner planner(int furnaces) {
        Planner p = PlannerReviewTest.planner();
        p.maxFurnaces = furnaces;
        return p;
    }

    static List<Step.Smelt> smelts(Plan p) { return p.steps().stream().filter(s -> s instanceof Step.Smelt).map(s -> (Step.Smelt) s).toList(); }

    static GatherSim sim(int furnaces, Map<String, Integer> goal, Map<String, Integer> have) {
        return new GatherSim(planner(furnaces), PlannerReviewTest.FUEL, goal, have, Map.of());
    }

    @Test void oneFurnaceIsAsBefore() {
        Map<String, Integer> have = m("cobblestone", 160, "coal", 20);
        assertEquals(List.of("smelt 64 stone (fuel 8 coal)", "smelt 64 stone (fuel 8 coal)", "smelt 32 stone (fuel 4 coal)"),
            planner(1).plan(m("stone", 160), have, PlannerReviewTest.STATIONS, null).steps().stream().map(Object::toString).toList());
    }

    @Test void aBigSmeltIsSharedOverFour() {
        GatherSim one = sim(1, m("stone", 160), m("cobblestone", 200, "coal", 20)), four = sim(4, m("stone", 160), m("cobblestone", 200, "coal", 20));
        for (GatherSim s : List.of(one, four)) { s.near.addAll(PlannerReviewTest.STATIONS); s.rounds(null, 60); }
        assertEquals(160 * 200, one.ticks);
        assertEquals(40 * 200, four.ticks);
        assertEquals(1, four.log.stream().filter(l -> l.startsWith("smelt")).count(), four.log.toString());
        assertEquals(0, four.has("coal"), "20 coal, 5 in each: none for the rounding");
        // 24 of the cobblestone went into three more furnaces: that many less to spare, and none gathered
        assertTrue(four.log.stream().noneMatch(l -> l.startsWith("gather")), four.log.toString());
        assertEquals(3, made(four), "one stands there");
    }

    /** Furnaces crafted in a run. */
    static int made(GatherSim s) {
        int n = 0;
        for (String l : s.log) if (l.startsWith("craft furnace x")) n += Integer.parseInt(l.substring(15, l.indexOf(' ', 15)));
        return n;
    }

    /** A planner with these recipes more, without a source of cobblestone, or with coal blocks to burn. */
    static Planner planner(int furnaces, boolean cobble, boolean blocks, Recipe... more) {
        List<Recipe> r = new java.util.ArrayList<>(PlannerReviewTest.recipes());
        r.addAll(List.of(more));
        Map<String, Source> src = new LinkedHashMap<>(PlannerReviewTest.planner().sources());
        if (!cobble) src.remove("cobblestone");
        Map<String, Integer> fuel = new LinkedHashMap<>(PlannerReviewTest.FUEL);
        if (blocks) fuel.put("coal_block", 16000);
        Planner p = new Planner(r, src, fuel);
        p.maxFurnaces = furnaces;
        return p;
    }

    static final Recipe GLASS = Recipe.smelt("glass", "glass", List.of("sand", "red_sand"), 200);

    @Test void withNoFurnaceThereFourAreMadeInAll() {
        GatherSim s = sim(4, m("stone", 160), m("cobblestone", 200, "coal", 20));
        s.near.add(Planner.TABLE);
        s.rounds(null, 60);
        assertEquals(4, made(s), s.log.toString());
    }

    @Test void aGoalGivenUpLeavesNoFurnaceBehind() {
        // "slow" finds no fuel that fits, after a second furnace was planned for it: that one is not there for the stone
        Planner p = planner(2, true, false, Recipe.smelt("slow", "slow", List.of("cobblestone"), 40_000));
        Plan plan = p.plan(m("slow", 60, "stone", 100), m("cobblestone", 300, "coal", 30), PlannerReviewTest.STATIONS, null);
        assertEquals(java.util.Set.of("slow"), plan.cannot().keySet());
        int furnaces = 1;
        for (Step s : plan.steps()) {
            if (s instanceof Step.Craft c && c.recipe().output().equals("furnace")) furnaces += c.times();
            if (s instanceof Step.Smelt m) assertTrue(m.loads().size() <= furnaces, plan.steps().toString());
        }
        assertEquals(2, furnaces);
    }

    @Test void aFurnaceMadeForTheSmeltIsPutDown() {
        // 49 want a second furnace; with 8 sand smelted first, the 41 left would not
        GatherSim s = new GatherSim(planner(4, true, false, GLASS), PlannerReviewTest.FUEL, m("glass", 49), m("sand", 8, "red_sand", 41, "coal", 10), Map.of());
        s.near.addAll(PlannerReviewTest.STATIONS);
        s.rounds(null, 60);
        assertEquals(0, s.has("furnace"), s.log.toString());
    }

    @Test void aBlockOfCoalIsTakenApart() {
        Planner p = planner(4, true, true, Recipe.craft("coal", true, "coal", 9, List.of(List.of("coal_block"))));
        Plan plan = p.plan(m("stone", 64), m("cobblestone", 200, "coal_block", 1), PlannerReviewTest.STATIONS, null);
        assertTrue(plan.steps().stream().noneMatch(s -> s instanceof Step.Gather), plan.steps().toString());
        assertEquals(4, smelts(plan).get(0).loads().size());
    }

    @Test void furnacesInStorageAreUsedAlsoWhereNoneCanBeMade() {
        for (int stored : new int[] {3, 0}) {
            GatherSim s = new GatherSim(planner(4, false, false, GLASS), PlannerReviewTest.FUEL, m("glass", 160), m("sand", 160, "coal", 20), stored == 0 ? Map.of() : m("furnace", stored));
            s.near.addAll(PlannerReviewTest.STATIONS);
            s.rounds(null, 60);   // (and with none stored the one there does it all)
            assertEquals(stored == 0 ? 32_000 : 8_000, s.ticks, s.log.toString());
        }
    }

    @Test void everyFurnacesFuelIsRoundedUpOnItsOwn() {
        // two planks burn for three items; 5 items a furnace would take 4 planks each
        assertEquals(List.of(new Step.Smelt.Load(18, 12), new Step.Smelt.Load(15, 10), new Step.Smelt.Load(15, 10), new Step.Smelt.Load(16, 11)), Step.Smelt.share(64, 200, 300, 4));
        // a lava bucket is for 100: shared evenly, and one in each
        assertEquals(List.of(new Step.Smelt.Load(40, 1), new Step.Smelt.Load(40, 1)), Step.Smelt.share(80, 200, 20000, 2));
        assertEquals(List.of(new Step.Smelt.Load(64, 43)), Step.Smelt.share(64, 200, 300, 1));
        for (int n = 1; n <= 256; n++) for (int burn : new int[] {100, 200, 300, 1600, 4001, 16000}) for (int k = Math.max(1, (n + 63) / 64); k <= 4; k++) {
            int items = 0;
            for (Step.Smelt.Load l : Step.Smelt.share(n, 200, burn, k)) {
                items += l.items();
                assertTrue(l.items() <= 64 && l.fuel() * burn >= l.items() * 200, n + " in " + k + " with " + burn);
            }
            assertEquals(n, items);
        }
    }

    /** A furnace more is made while it saves more than it costs: 64 items are worth five, 12 two, 1 none. */
    @Test void theFurnacesWorthMaking() {
        assertEquals(List.of(1, 2, 2, 3, 4, 8), java.util.stream.IntStream.of(1, 8, 12, 24, 48, 640).mapToObj(n -> Planner.worth(n, 8)).toList());
        assertEquals(5, Planner.worth(64, 8));
        assertEquals(1, Planner.worth(640, 1));
    }

    /** A furnace takes at least 8 of a shared smelt, so none is made for what it would not get. */
    @Test void noFurnaceIsMadeThatWouldStayEmpty() {
        for (int n = 1; n <= 40; n++) {
            GatherSim s = sim(8, m("stone", n), m("cobblestone", n, "coal", 40));
            s.near.addAll(PlannerReviewTest.STATIONS);
            s.rounds(null, 40);
            assertTrue(made(s) <= (n + 7) / 8 - 1, n + ": " + s.log);
        }
    }

    @Test void aSmallSmeltMakesNoFurnaceMore() {
        GatherSim s = sim(4, m("stone", 5), m("cobblestone", 5, "coal", 2));
        s.near.addAll(PlannerReviewTest.STATIONS);
        s.rounds(null, 20);
        assertEquals(0, made(s), s.log.toString());
        // but those that stand there are used
        Planner p = planner(4);
        p.furnacesNear = 3;
        assertEquals(3, smelts(p.plan(m("stone", 24), m("cobblestone", 24, "coal", 3), PlannerReviewTest.STATIONS, null)).get(0).loads().size());
        assertEquals(1, smelts(p.plan(m("stone", 5), m("cobblestone", 5, "oak_planks", 10), PlannerReviewTest.STATIONS, null)).get(0).loads().size());
    }

    @Test void theGoalsOwnFurnacesAreNotPutDown() {
        GatherSim s = sim(4, m("furnace", 2, "stone", 160), m("furnace", 2, "cobblestone", 200, "coal", 20));
        s.near.addAll(PlannerReviewTest.STATIONS);
        s.rounds(null, 60);
        assertTrue(s.has("furnace") >= 2);
        assertEquals(3, made(s), "three more for the stone, none again for the goal: " + s.log);
    }

    @Test void twoKindsOfFuelAreTwoSteps() {
        GatherSim s = sim(4, m("stone", 190), m("cobblestone", 250, "coal", 8, "oak_planks", 90));
        s.near.addAll(PlannerReviewTest.STATIONS);
        s.furnaces = 4;
        s.rounds(null, 20);
        assertTrue(s.log.stream().allMatch(l -> l.startsWith("smelt")), s.log.toString());
    }

    static void random(PlannerPropertyTest.Book b) {
        b.p().maxFurnaces = 4;
        for (int seed = 0; seed < PlannerPropertyTest.RUNS; seed++) for (boolean whole : new boolean[] {true, false}) {
            Random r = new Random(seed);
            Map<String, Integer> goal = new LinkedHashMap<>(PlannerPropertyTest.some(r, b.can(), 4, 200));
            Map<String, Integer> have = r.nextBoolean() ? PlannerPropertyTest.some(r, b.stuff(), 8, 64) : Map.of(), store = r.nextBoolean() ? PlannerPropertyTest.some(r, b.stuff(), 8, 100) : Map.of();
            GatherSim s = new GatherSim(b.p(), b.fuel(), goal, have, store);
            if (r.nextBoolean()) { s.near.add(Planner.FURNACE); s.furnaces = 1 + r.nextInt(5); }
            try {
                if (whole) s.whole(null);
                else { s.rnd = r; s.rounds(null, 3000); }
            } catch (GatherSim.Broken e) { throw new AssertionError("seed " + seed + (whole ? " whole" : " rounds") + ": goal " + goal + ", carried " + have + ", stored " + store + ": " + e.getMessage(), e); }
        }
    }

    @Test void randomGoals() { random(PlannerPropertyTest.few()); }

    @Test void randomGoalsWithTheGamesRecipes() { random(PlannerPropertyTest.game()); }
}
