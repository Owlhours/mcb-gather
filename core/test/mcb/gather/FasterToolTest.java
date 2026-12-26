package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * A faster tool before a big dig: made when the ticks it saves are clearly more than what it costs. The break ticks are
 * vanilla's; the simulated runs plan again after every step from what is then carried, with tools that wear and break.
 */
class FasterToolTest {
    static final Map<String, Integer> USES = Map.of("wooden_pickaxe", 59, "wooden_axe", 59, "wooden_shovel", 59, "stone_pickaxe", 131, "stone_axe", 131,
        "stone_shovel", 131, "iron_pickaxe", 250, "iron_axe", 250, "iron_shovel", 250);

    /** Vanilla's hardnesses and tool speeds (2, 4, 6). */
    static DigSpeeds speeds() {
        Map<String, Map<String, Integer>> t = new HashMap<>();
        for (String b : List.of("oak_log", "birch_log", "spruce_log")) t.put(b, dig(2.0, false, "_axe"));
        t.put("gravel", dig(0.6, false, "_shovel"));
        t.put("grass_block", dig(0.6, false, "_shovel"));
        t.put("clay", dig(0.6, false, "_shovel"));
        for (String b : List.of("dirt", "sand")) t.put(b, dig(0.5, false, "_shovel"));
        t.put("stone", dig(1.5, true, "_pickaxe"));
        for (String b : List.of("deepslate", "coal_ore", "iron_ore")) t.put(b, dig(3.0, true, "_pickaxe"));
        return new DigSpeeds(t, USES);
    }

    static Map<String, Integer> dig(double hard, boolean needs, String kind) {
        Map<String, Integer> m = new HashMap<>();
        m.put(DigSpeeds.HAND, DigSpeeds.breakTicks((float) hard, 1, !needs));
        m.put("wooden" + kind, DigSpeeds.breakTicks((float) hard, 2, true));
        m.put("stone" + kind, DigSpeeds.breakTicks((float) hard, 4, true));
        m.put("iron" + kind, DigSpeeds.breakTicks((float) hard, 6, true));
        return m;
    }

    static Planner on() { Planner p = FasterToolOffTest.planner(); p.digSpeeds = speeds(); return p; }

    static Planner off() { return FasterToolOffTest.planner(); }

    static Map<String, Integer> m(Object... kv) { return PlannerTest.m(kv); }

    static List<String> plan(Planner p, Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> store, String... near) {
        return PlannerTest.strs(p.plan(goal, have, store, Set.of(near), null));
    }

    /** One simulated run: what is carried, each tool's uses left, and what it did. */
    static final class Run {
        final Planner p;
        final Map<String, Integer> goal, inv = new HashMap<>(), store = new HashMap<>();
        /** The carried tools, one entry each: uses left. */
        final Map<String, List<Integer>> tools = new HashMap<>();
        final Set<String> near = new HashSet<>();
        final List<String> log = new ArrayList<>();
        /** Blocks broken: "stone with wooden_pickaxe" -> how many. */
        final Map<String, Integer> dug = new HashMap<>();
        /** At most this many blocks a gather step (a real step often ends early). */
        int most = Integer.MAX_VALUE;
        /** The dig is far from the table every time: it is never near again after a gather step. */
        boolean tableLeft;
        /** The most tools carried at once. */
        int mostTools;
        /** How often it went for another kind of block than the one before. */
        int moves;
        String last;

        Run(Planner p, Map<String, Integer> goal) { this.p = p; this.goal = goal; }

        Run have(Map<String, Integer> what) {
            for (var e : what.entrySet()) {
                if (USES.containsKey(e.getKey())) for (int i = 0; i < e.getValue(); i++) tool(e.getKey(), USES.get(e.getKey()));
                else inv.merge(e.getKey(), e.getValue(), Integer::sum);
            }
            return this;
        }

        Run tool(String t, int left) { tools.computeIfAbsent(t, k -> new ArrayList<>()).add(left); return this; }

        Plan plan() {
            Map<String, Integer> have = new HashMap<>(inv), left = new HashMap<>();
            tools.forEach((t, u) -> { have.put(t, u.size()); left.put(t, u.stream().mapToInt(Integer::intValue).sum()); });
            p.usesLeft = left;
            return StockPlan.plan(p, null, () -> goal, have, Map.of(), store, near, null);   // (as the client asks)
        }

        /** Runs until the goal is carried; the rounds it took (fails after {@code limit}). */
        int run(int limit) {
            for (int round = 0; round < limit; round++) {
                Plan plan = plan();
                assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
                mostTools = Math.max(mostTools, carried());
                if (plan.done()) {
                    for (var e : goal.entrySet()) assertTrue(inv.getOrDefault(e.getKey(), 0) >= e.getValue(), "short of " + e + " in " + inv);
                    return round;
                }
                if (!plan.take().isEmpty()) {
                    log.add("take " + plan.take());
                    plan.take().forEach((i, n) -> { store.merge(i, -n, Integer::sum); assertTrue(store.get(i) >= 0, i); have(m(i, n)); });
                    continue;
                }
                log.add(plan.first().toString());
                if (plan.first() instanceof Step.Gather g) gather(g);
                else if (plan.first() instanceof Step.Craft c) craft(c);
                else if (plan.first() instanceof Step.Smelt s) smelt(s);
            }
            throw new AssertionError("no end after " + limit + " rounds: " + goal + " have " + inv + " " + tools + " last " + log.subList(log.size() - 12, log.size()));
        }

        /** As the client: the fastest tool carried, until enough is had or that tool is used up. */
        void gather(Step.Gather g) {
            String with = speeds().fastest(g.source(), tools.keySet());
            assertTrue(with != null || g.source().tools().isEmpty(), "no tool for " + g + " in " + tools);
            if (!g.source().blocks().get(0).equals(last)) { last = g.source().blocks().get(0); moves++; }
            int each = g.item().equals("clay_ball") ? 4 : 1;
            for (int i = 0; i < Math.min(g.count(), most); i += each) {
                inv.merge(g.item(), each, Integer::sum);
                dug.merge(g.source().blocks().get(0) + " with " + with, 1, Integer::sum);
                if (with != null && wear(with)) break;
            }
            if (tableLeft) near.clear();
        }

        /** One use of {@code tool}; true when that was the last one of its kind. */
        boolean wear(String tool) {
            List<Integer> u = tools.get(tool);
            if (u.set(0, u.get(0) - 1) == 1) u.remove(0);
            if (u.isEmpty()) tools.remove(tool);
            return u.isEmpty();
        }

        void craft(Step.Craft c) {
            if (c.recipe().station() == Recipe.Station.TABLE) PlannerTest.station(inv, near, Planner.TABLE);
            // of the kinds the step means, as often as they are there (a first craft step may count on planks a later one makes)
            Map<String, Integer> may = new HashMap<>(c.uses());
            for (int t = 0; t < c.times(); t++) {
                Map<String, Integer> one = new HashMap<>();
                for (List<String> slot : c.recipe().slots()) {
                    String o = slot.stream().filter(x -> Math.min(may.getOrDefault(x, 0), inv.getOrDefault(x, 0)) > one.getOrDefault(x, 0)).findFirst().orElse(null);
                    if (o == null) { assertTrue(t > 0, "could not craft " + c + " from " + inv); return; }
                    one.merge(o, 1, Integer::sum);
                }
                use(one, c);
                one.forEach((i, n) -> may.merge(i, -n, Integer::sum));
                have(m(c.recipe().output(), c.recipe().count()));
            }
        }

        /** What the step says it uses up, and nothing else. */
        private void use(Map<String, Integer> uses, Step s) {
            uses.forEach((i, n) -> assertTrue(inv.merge(i, -n, Integer::sum) >= 0, "short for " + s + ": " + inv));
        }

        void smelt(Step.Smelt s) {
            PlannerTest.station(inv, near, Planner.FURNACE);
            assertTrue(s.times() <= 64 && s.fuelCount() <= 64, s.toString());
            use(s.uses(), s);
            use(m(s.fuel(), s.fuelCount()), s);
            have(m(s.recipe().output(), s.times()));
        }

        int carried() { return tools.values().stream().mapToInt(List::size).sum(); }

        /** How often the step that came most often came (its count left out: "gather # any_log"). */
        int repeats() {
            Map<String, Integer> n = new HashMap<>();
            for (String x : log) n.merge(x.replaceAll(" x?[0-9]+", " #").replaceAll(" \\(.*", ""), 1, Integer::sum);
            return n.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        }

        int dug(String what) { return dug.getOrDefault(what, 0); }

        /** Steps done whose text starts so. */
        long did(String start) { return log.stream().filter(x -> x.startsWith(start)).count(); }
    }

    @Test void theNextToolComesToTheHotbar() {
        List<String> slots = new ArrayList<>(java.util.Collections.nCopies(36, "dirt"));
        assertEquals(-1, DigSpeeds.offHotbar(slots, "stone_axe"));   // none carried
        slots.set(20, "stone_axe");
        slots.set(30, "stone_axe");
        assertEquals(20, DigSpeeds.offHotbar(slots, "stone_axe"));   // the one in hand broke, or was swapped out: the next one
        slots.set(3, "stone_axe");
        assertEquals(-1, DigSpeeds.offHotbar(slots, "stone_axe"));   // one is there
    }

    @Test void theGamesBreakTicks() {
        // the recorded runs' ticks , less the 5-tick pause after each block: stone 28, 17 and 155 by hand, a log 65
        assertEquals(List.of(23, 12, 150), List.of(speeds().ticks().get("stone").get("wooden_pickaxe"), speeds().ticks().get("stone").get("stone_pickaxe"), speeds().ticks().get("stone").get(DigSpeeds.HAND)));
        assertEquals(60, speeds().ticks().get("oak_log").get(DigSpeeds.HAND));
    }

    // ------------------------------------------------------------------------------------------------------ a pickaxe

    @Test void aBigCobbleDigStartsWithAStonePickaxe() {
        List<String> s = plan(on(), m("cobblestone", 100), m("wooden_pickaxe", 1, "stick", 2), m(), Planner.TABLE);
        assertEquals(List.of("gather 3 any_cobblestone", "craft stone_pickaxe x1 (1)", "gather 100 cobblestone"), named(s));
    }

    /** The label of "cobblestone or cobbled deepslate" is a slash list: a short name for the tests. */
    static List<String> named(List<String> s) { return s.stream().map(x -> x.replace("cobblestone/cobbled_deepslate", "any_cobblestone")).toList(); }

    @Test void theToolsCobbleIsNotSwallowedByTheGoal() {
        // the goal's own cobblestone is set aside first: without care the 3 dug for the pickaxe go to the goal at the next
        // plan and are dug again, 3 a round (the step loops ofseen twice with a hall build)
        List<String> s = plan(on(), m("cobblestone", 100), m("wooden_pickaxe", 1, "stick", 2, "cobblestone", 3), m(), Planner.TABLE);
        assertEquals(List.of("craft stone_pickaxe x1 (1)", "gather 100 cobblestone"), s);
        for (int most : new int[] {Integer.MAX_VALUE, 8, 2}) for (boolean left : new boolean[] {false, true}) {
            Run r = new Run(on(), m("cobblestone", 100));
            r.most = most;
            r.tableLeft = left;
            int rounds = r.run(25 + 103 / Math.min(most, 100));
            assertEquals(1, r.did("craft stone_pickaxe"), r.log.toString());
            assertTrue(r.dug("stone with wooden_pickaxe") <= 3, rounds + " " + r.dug);
        }
    }

    @Test void cobbleThatIsOnlyAnIngredientCountsToo() {
        // stone, stone bricks and a furnace: the dig is the cobblestone under them
        Run r = new Run(on(), m("stone_bricks", 40, "stone", 20, "cobblestone", 30, "furnace", 1));
        r.run(60);
        assertEquals(1, r.did("craft stone_pickaxe"), r.log.toString());
        assertTrue(r.dug("stone with wooden_pickaxe") <= 6, r.dug.toString());
    }

    @Test void theToolsPlanksAreNotSwallowedByTheGoalEither() {
        // the goal's planks are not all there yet: what the tools need of them is used first, once
        Run r = new Run(on(), m("oak_planks", 300, "cobblestone", 200));
        r.have(m("oak_planks", 12));
        r.run(30);
        assertTrue(r.did("craft oak_planks") <= 5, r.log.toString());
        assertTrue(r.dug("stone with wooden_pickaxe") <= 9, r.dug.toString());   // two pickaxes and an axe
    }

    @Test void theGoalsFinishedItemsAreLeftAlone() {
        // all 8 planks of the build are carried: the sticks come from another log
        List<String> s = plan(on(), m("oak_planks", 8, "cobblestone", 100), m("oak_planks", 8, "wooden_pickaxe", 1), m(), Planner.TABLE);
        assertEquals(List.of("gather 3 any_cobblestone", "gather 1 any_log", "craft oak_planks x1 (4)", "craft stick x1 (4)", "craft stone_pickaxe x1 (1)", "gather 100 cobblestone"), named(s));
    }

    @Test void aFasterToolCarriedOrStoredIsUsed() {
        // carried: nothing made
        for (String t : List.of("stone_pickaxe", "iron_pickaxe"))
            assertEquals(List.of("gather 100 cobblestone"), plan(on(), m("cobblestone", 100), m("wooden_pickaxe", 1, t, 1, "stick", 9, "cobblestone", 0), m(), Planner.TABLE));
        // stored: taken, though a wooden one is carried
        assertEquals(List.of("take 1 stone_pickaxe", "gather 100 cobblestone"),
            plan(on(), m("cobblestone", 100), m("wooden_pickaxe", 1, "stick", 9), m("stone_pickaxe", 1), Planner.TABLE));
        Run r = new Run(on(), m("cobblestone", 100)).have(m("wooden_pickaxe", 1));
        r.store.put("iron_pickaxe", 1);
        assertEquals(2, r.run(5), r.log.toString());
        assertEquals(100, r.dug("stone with iron_pickaxe"));
    }

    @Test void ironIsNotMadeForSpeedAlone() {
        // the iron in the chest is the player's: only wooden and stone tools are made ahead of need
        List<String> s = plan(on(), m("cobblestone", 1000), m("wooden_pickaxe", 1, "stick", 20), m("iron_ingot", 64), Planner.TABLE);
        assertTrue(s.stream().noneMatch(x -> x.contains("iron")), s.toString());
        assertTrue(s.stream().anyMatch(x -> x.startsWith("craft stone_pickaxe")), s.toString());
    }

    @Test void diamondsAreNotDugForSpeed() {
        // since diamonds are gathered too, a diamond pickaxe is made of nothing but what is dug: not for speed all the same
        DigSpeeds d = speeds();
        d.ticks().get("stone").put("diamond_pickaxe", 6);
        Map<String, Integer> uses = new HashMap<>(USES);
        uses.put("diamond_pickaxe", 1561);
        List<Recipe> r = new ArrayList<>();
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, PlannerTest.n(1, List.of("oak_log"))));
        r.add(Recipe.craft("stick", true, "stick", 4, PlannerTest.n(2, List.of("oak_planks"))));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, PlannerTest.n(4, List.of("oak_planks"))));
        for (var e : Map.of("wooden", "oak_planks", "stone", "cobblestone", "iron", "iron_ingot", "diamond", "diamond").entrySet())
            r.add(Recipe.craft(e.getKey() + "_pickaxe", false, e.getKey() + "_pickaxe", 1, PlannerTest.cat(PlannerTest.n(3, List.of(e.getValue())), PlannerTest.n(2, List.of("stick")))));
        r.add(Recipe.craft("furnace", false, "furnace", 1, PlannerTest.n(8, List.of("cobblestone"))));
        r.add(Recipe.smelt("iron_ingot", "iron_ingot", List.of("raw_iron"), 200));
        Map<String, List<String>> tools = Map.of("iron_ore", List.of("stone_pickaxe", "iron_pickaxe", "diamond_pickaxe"), "stone", List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe", "diamond_pickaxe"), "diamond_ore", List.of("iron_pickaxe", "diamond_pickaxe"), "deepslate_diamond_ore", List.of("iron_pickaxe", "diamond_pickaxe"));
        Planner p = new Planner(r, Sources.sources(tools), Map.of("oak_planks", 300));
        p.digSpeeds = new DigSpeeds(d.ticks(), uses);
        p.usesLeft = m("iron_pickaxe", 9);
        String s = p.plan(m("cobblestone", 9000), m("iron_pickaxe", 1, "wooden_pickaxe", 1), Set.of(Planner.TABLE), null).steps().toString();
        assertTrue(!s.contains("diamond"), s);
    }

    @Test void whatTheSupplyContainersHoldIsPlannedWithToo() {
        // 60 of the 160 are in the supply container and a stone pickaxe in a chest: it is taken for the 100 that are left
        Planner p = on();
        assertEquals(List.of("take 1 stone_pickaxe", "gather 100 cobblestone"), PlannerTest.strs(
            StockPlan.plan(p, null, () -> m("cobblestone", 160), m("wooden_pickaxe", 1), m("cobblestone", 60), m("cobblestone", 60, "stone_pickaxe", 1), Set.of(Planner.TABLE), null)));
        // and the uses left count there: with a whole one carried it stays in the chest, with 5 uses left it is taken
        p.usesLeft = m("stone_pickaxe", 131);
        assertEquals(List.of("gather 100 cobblestone"), PlannerTest.strs(
            StockPlan.plan(p, m("cobblestone", 100), Map::of, m("stone_pickaxe", 1), m(), m("stone_pickaxe", 1), Set.of(Planner.TABLE), null)));
        p.usesLeft = m("stone_pickaxe", 5);
        assertEquals(List.of("take 1 stone_pickaxe", "gather 100 cobblestone"), PlannerTest.strs(
            StockPlan.plan(p, m("cobblestone", 100), Map::of, m("stone_pickaxe", 1), m(), m("stone_pickaxe", 1), Set.of(Planner.TABLE), null)));
    }

    @Test void aRareDropCountsItsBlocks() {
        // one flint in ten gravel: 10 flint are 100 blocks, 10 gravel are 10
        assertTrue(plan(on(), m("flint", 10), m("stick", 8, "cobblestone", 8), m(), Planner.TABLE).toString().contains("stone_shovel"));
        assertEquals(List.of("gather 10 gravel"), plan(on(), m("gravel", 10), m("stick", 8, "cobblestone", 8), m(), Planner.TABLE));
    }

    @Test void aVeryLargeDigGetsSeveral() {
        Run r = new Run(on(), m("cobblestone", 900));
        r.run(40);
        assertEquals(900, r.inv.get("cobblestone"));
        // 900 blocks wear out 7 stone pickaxes, at most 4 carried at a time; the wooden ones only dig cobblestone for them
        assertTrue(r.dug("stone with wooden_pickaxe") <= 59, r.dug.toString());
        assertTrue(r.dug("stone with stone_pickaxe") >= 860, r.dug.toString());
        assertTrue(r.tools.getOrDefault("stone_pickaxe", List.of()).size() <= 1, "tools left over: " + r.tools);
    }

    @Test void aNearlyWornOutToolIsNoWholeOne() {
        // 5 uses left on the stone pickaxe: another one; 120 left: that will do
        for (int left : new int[] {5, 120}) {
            Run r = new Run(on(), m("cobblestone", 100)).have(m("stick", 4)).tool("stone_pickaxe", left).tool("wooden_pickaxe", 50);
            r.near.add(Planner.TABLE);
            r.run(10);
            assertEquals(left == 5 ? 1 : 0, r.did("craft stone_pickaxe"), r.log.toString());
            assertEquals(0, r.dug("stone with wooden_pickaxe"), r.log.toString());
        }
    }

    @Test void usesLeftArePlannedWith() {
        // the same stone pickaxe carried: nearly worn out it does not count for the 100 blocks, else it does
        Planner p = on();
        p.usesLeft = m("stone_pickaxe", 5);
        assertEquals(List.of("craft stone_pickaxe x1 (1)", "gather 100 cobblestone"), plan(p, m("cobblestone", 100), m("stone_pickaxe", 1, "stick", 2, "cobblestone", 3), m(), Planner.TABLE));
        p.usesLeft = m("stone_pickaxe", 120);
        assertEquals(List.of("gather 97 cobblestone"), plan(p, m("cobblestone", 100), m("stone_pickaxe", 1, "stick", 2, "cobblestone", 3), m(), Planner.TABLE));
    }

    @Test void aToolMustSaveHalfAsMuchAgainAsItCosts() {
        // no tree in sight: the sticks make a stone pickaxe dear (about 900 ticks); on 110 cobblestone it saves 300 more than
        // that, which is not clearly more; on 130 it is
        for (int n : new int[] {110, 130}) {
            List<String> s = PlannerTest.strs(on().plan(m("cobblestone", n), m("wooden_pickaxe", 2), Set.of(Planner.TABLE), Set.of("stone")));
            assertEquals(n == 130, s.toString().contains("stone_pickaxe"), n + ": " + s);
        }
    }

    @Test void onlySoManyToolsAreCarried() {
        // big digs of everything: one tool for each, the wooden pickaxe for the first cobblestone, one spare; one more where the
        // spares were there before the first shovel (it is made whatever is carried)
        for (var goal : List.of(m("cobblestone", 900, "oak_log", 600, "dirt", 500), m("oak_planks", 2400, "stone", 300, "sand", 400, "dirt", 300, "birch_log", 300), m("dirt", 900, "oak_log", 300))) {
            Run r = new Run(on(), goal), f = new Run(off(), goal);
            r.run(400);
            f.run(400);
            assertTrue(r.mostTools <= 6, r.mostTools + " tools carried at once (" + f.mostTools + " with the switch off) for " + goal);
            assertTrue(r.carried() <= 4, "left over: " + r.tools);
        }
    }

    @Test void theLimitNeverShutsOutThePickaxe() {
        // the axes for 1184 planks and two wooden pickaxes are five already; and so may the player's own tools be
        for (var have : List.of(m(), m("wooden_pickaxe", 1, "stone_axe", 1, "stone_shovel", 1, "iron_shovel", 1), m("wooden_pickaxe", 2, "wooden_axe", 2, "wooden_shovel", 2))) {
            Map<String, Integer> goal = new java.util.LinkedHashMap<>();
            goal.put("cobblestone", 974); goal.put("oak_planks", 1184); goal.put("stone", 100); goal.put("dirt", 32);
            Run r = new Run(on(), goal).have(have);
            r.run(200);
            // (and the last 55 of a dig do not pay for one more stone pickaxe: 11 ticks each, 30 s at least)
            assertTrue(r.dug("stone with wooden_pickaxe") <= 59 + 55, have + ": " + r.dug + " " + r.log);
        }
    }

    @Test void theGoalsLogsAreNotBurntWhileOthersAreThere() {
        Map<String, Integer> goal = new java.util.LinkedHashMap<>();
        goal.put("glass", 280); goal.put("oak_log", 365);
        Run[] r = {new Run(off(), goal), new Run(on(), goal)};
        int[] logs = new int[2];
        for (int k = 0; k < 2; k++) {
            r[k].have(m("oak_log", 304, "birch_log", 71)).run(100);
            for (var e : r[k].dug.entrySet()) if (e.getKey().contains("_log")) logs[k] += e.getValue();
        }
        assertTrue(logs[1] <= logs[0] + 5, logs[0] + " logs off, " + logs[1] + " on " + r[1].log);
    }

    @Test void theLimitLeavesTheBetterToolFewer() {
        // four stone axes and the two wooden pickaxes still to come would be one too many: three, not four wooden ones
        Plan plan = withBricks(true).plan(m("cobblestone", 29, "furnace", 8, "oak_log", 575), m("oak_planks", 3, "cobblestone", 59), Set.of(Planner.TABLE), null);
        List<String> s = PlannerTest.strs(plan);
        assertEquals("craft stone_axe x3 (3)", s.stream().filter(x -> x.contains("_axe")).findFirst().orElse(""), s.toString());
    }

    @Test void toolsAreNotBurnt() {
        // wooden tools are fuel in the game: not the axes made for the logs
        Plan plan = withBricks(true).plan(m("bricks", 1, "oak_log", 40), m("wooden_axe", 4, "clay_ball", 4), Set.of(Planner.TABLE, Planner.FURNACE), null);
        List<String> s = PlannerTest.strs(plan);
        assertTrue(s.stream().anyMatch(x -> x.startsWith("smelt 4 brick")) && s.stream().noneMatch(x -> x.contains("wooden_axe")), s.toString());
    }

    // ---------------------------------------------------------------------------------------------------- step loops

    /** A book with what the found goals need besides: bricks and torches. */
    static Planner withBricks(boolean on) {
        List<Recipe> r = new ArrayList<>();
        List<String> planks = FasterToolOffTest.PLANKS, cobble = FasterToolOffTest.COBBLE, stick = List.of("stick");
        for (String w : List.of("oak", "birch", "spruce")) r.add(Recipe.craft(w + "_planks", true, w + "_planks", 4, PlannerTest.n(1, List.of(w + "_log"))));
        r.add(Recipe.craft("stick", true, "stick", 4, PlannerTest.n(2, planks)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, PlannerTest.n(4, planks)));
        for (String t : List.of("pickaxe", "axe", "shovel")) for (String k : List.of("wooden_", "stone_"))
            r.add(Recipe.craft(k + t, false, k + t, 1, PlannerTest.cat(PlannerTest.n(t.equals("shovel") ? 1 : 3, k.equals("stone_") ? cobble : planks), PlannerTest.n(2, stick))));
        r.add(Recipe.craft("furnace", false, "furnace", 1, PlannerTest.n(8, cobble)));
        r.add(Recipe.craft("oak_fence", false, "oak_fence", 3, PlannerTest.cat(PlannerTest.n(4, List.of("oak_planks")), PlannerTest.n(2, stick))));
        r.add(Recipe.craft("torch", true, "torch", 4, PlannerTest.cat(PlannerTest.n(1, List.of("coal", "charcoal")), PlannerTest.n(1, stick))));
        r.add(Recipe.craft("bricks", true, "bricks", 1, PlannerTest.n(4, List.of("brick"))));
        r.add(Recipe.smelt("brick", "brick", List.of("clay_ball"), 200));
        r.add(Recipe.smelt("charcoal", "charcoal", List.of("oak_log", "birch_log", "spruce_log"), 200));
        Map<String, List<String>> tools = new HashMap<>();
        for (String b : List.of("stone", "deepslate", "coal_ore")) tools.put(b, List.of("wooden_pickaxe", "stone_pickaxe"));
        Map<String, Integer> fuel = new java.util.LinkedHashMap<>();
        fuel.put("coal", 1600); fuel.put("charcoal", 1600);
        for (String w : List.of("oak", "birch", "spruce")) { fuel.put(w + "_planks", 300); fuel.put(w + "_log", 300); }
        fuel.put("wooden_axe", 200); fuel.put("wooden_shovel", 200);
        Planner p = new Planner(r, Sources.sources(tools), fuel);
        if (on) p.digSpeeds = speeds();
        return p;
    }

    @Test void noStepComesBackRoundAfterRound() {
        // wood for a table, sticks or fuel, a log or two at a time, that the goal's own logs or planks took at the next plan
        List<String> all = new ArrayList<>();
        boolean ok = true;
        for (var goal : List.of(m("iron_ingot", 5, "oak_planks", 288), m("iron_ingot", 5, "oak_planks", 600),
                m("cobblestone", 29, "torch", 4, "furnace", 8, "oak_fence", 32, "oak_log", 575, "bricks", 148, "dirt", 32))) {
            boolean b = goal.containsKey("bricks");
            Run f = new Run(b ? withBricks(false) : off(), goal), r = new Run(b ? withBricks(true) : on(), goal);
            int off = f.run(1500), on = r.run(1500);
            all.add(goal + ": rounds " + off + " off, " + on + " on; the same step " + f.repeats() + " times off, " + r.repeats() + " on");
            // (the brick goal's are its 11 furnace loads and the planks sawn for each; its loop is 6 times the same 106 logs)
            ok &= r.repeats() <= (b ? 16 : 5) && on <= (b ? 70 : 20);
        }
        assertTrue(ok, String.join("\n", all));
    }

    // --------------------------------------------------------------------------------------------- no tool, axe, shovel

    @Test void aSmallDigIsAsBefore() {
        for (var goal : List.of(m("cobblestone", 10), m("oak_log", 8), m("dirt", 16), m("sand", 16), m("oak_planks", 24, "cobblestone", 8, "dirt", 16), m("oak_door", 1)))
            for (var have : List.of(m(), m("wooden_pickaxe", 1), m("oak_log", 2, "cobblestone", 2)))
                assertEquals(PlannerTest.strs(off().plan(goal, have, Set.of(), null)), PlannerTest.strs(on().plan(goal, have, Set.of(), null)));
    }

    @Test void whatTheToolCostsDecides() {
        // the same 59 cobblestone: worth a stone pickaxe with table and sticks at hand, not with the wood still to be
        // found (no tree in sight)
        assertTrue(plan(on(), m("cobblestone", 59), m("wooden_pickaxe", 1, "stick", 2), m(), Planner.TABLE).toString().contains("stone_pickaxe"));
        assertTrue(!PlannerTest.strs(on().plan(m("cobblestone", 59), m("wooden_pickaxe", 1), Set.of(), Set.of("stone"))).toString().contains("stone_pickaxe"));
    }

    @Test void anAxeForManyLogs() {
        // the axe is made of the wood it is for: its few logs are chopped by hand and must not go to the goal's planks
        for (int most : new int[] {Integer.MAX_VALUE, 2}) for (var goal : List.of(m("oak_planks", 240), m("oak_log", 60), m("oak_planks", 200, "chest", 4, "oak_fence", 12))) {
            Run r = new Run(on(), goal);
            r.most = most;
            r.run(60);
            assertTrue(r.did("craft wooden_axe") + r.did("craft stone_axe") >= 1, r.log.toString());
            assertTrue(r.dug("oak_log with null") + r.dug("birch_log with null") <= 5, r.dug + " " + r.log);
        }
    }

    @Test void aShovelForDirtAndSand() {
        for (String what : List.of("dirt", "sand")) {
            Run r = new Run(on(), m(what, 200));
            r.run(20);
            assertTrue(r.log.stream().anyMatch(x -> x.contains("_shovel")), r.log.toString());
            assertEquals(0, r.dug((what.equals("dirt") ? "grass_block" : what) + " with null"), r.dug.toString());
        }
    }

    // --------------------------------------------------------------------------------------------------- everything

    /** The run's ticks as the planner reckons them: breaking, reaching (20 a cost unit), 40 a step and 200 where it goes for another kind of block. */
    static double reckoned(Run r) {
        double t = 40 * r.log.size() + 160 * r.moves;
        Map<String, String> item = Map.of("grass_block", "dirt", "stone", "cobblestone", "deepslate", "cobbled_deepslate", "iron_ore", "raw_iron", "coal_ore", "coal", "clay", "clay_ball");
        for (var e : r.dug.entrySet()) {
            String[] w = e.getKey().split(" with ");
            Source s = r.p.sources().get(item.getOrDefault(w[0], w[0]));
            t += e.getValue() * (speeds().ticks(s, w[1].equals("null") ? DigSpeeds.HAND : w[1]) + 20 * s.cost());
        }
        return t;
    }

    @Test void nothingIsKeptFromOnePlanToTheNext() {
        // one planner for changing surroundings (another kind of wood is the nearest each time) plans as a fresh one does
        Random rnd = new Random(5);
        for (Planner p : List.of(off(), on())) for (int i = 0; i < 200; i++) {
            Map<String, Integer> goal = FasterToolOffTest.some(rnd, FasterToolOffTest.GOALS, 5, 300), have = FasterToolOffTest.some(rnd, FasterToolOffTest.HAVE, 3, 60);
            Set<String> seen = Set.of(List.of("oak_log", "birch_log", "spruce_log").get(rnd.nextInt(3)), "stone");
            Planner fresh = p.digSpeeds == null ? off() : on();
            assertEquals(PlannerTest.strs(fresh.plan(goal, have, Set.of(), seen)), PlannerTest.strs(p.plan(goal, have, Set.of(), seen)), goal + " " + have + " " + seen);
        }
    }

    @Test void madeUpGoalsEndAndCostNoMore() {
        Random rnd = new Random(1711);
        int fewer = 0;
        for (int i = 0; i < 400; i++) {
            Map<String, Integer> goal = FasterToolOffTest.some(rnd, FasterToolOffTest.GOALS, 5, 300), have = FasterToolOffTest.some(rnd, FasterToolOffTest.HAVE, 5, 60);
            goal.remove("white_wool");
            for (String s : List.of("furnace", "crafting_table", "chest")) goal.computeIfPresent(s, (k, n) -> 1 + n % 3);
            Map<String, Integer> store = rnd.nextBoolean() ? m() : FasterToolOffTest.some(rnd, FasterToolOffTest.HAVE, 5, 60);
            boolean left = rnd.nextInt(3) == 0;
            Run[] r = {new Run(off(), goal).have(have), new Run(on(), goal).have(have)};
            int[] rounds = new int[2];
            for (int k = 0; k < 2; k++) { r[k].store.putAll(store); r[k].tableLeft = left; rounds[k] = r[k].run(300); }
            assertTrue(r[1].repeats() <= Math.max(10, r[0].repeats() + 3), goal + " " + have + " " + store + ": the same step " + r[0].repeats() + " times off, " + r[1].repeats() + " on " + r[1].log);
            assertTrue(rounds[1] <= 2 * rounds[0] + 20, goal + " " + have + ": " + rounds[0] + " rounds, with tools " + rounds[1] + " " + r[1].log);
            // (where every table and furnace is left behind, steps in another order may need one more: a furnace is about 900)
            assertTrue(reckoned(r[1]) <= reckoned(r[0]) + (left ? 1000 : 400), goal + " " + have + " " + store + ": " + reckoned(r[0]) + " ticks " + r[0].log + "\n with tools " + reckoned(r[1]) + " " + r[1].log);
            if (reckoned(r[1]) < reckoned(r[0]) - 400) fewer++;
        }
        assertTrue(fewer > 50, "only " + fewer + " of 400 did better with tools");
    }
}
