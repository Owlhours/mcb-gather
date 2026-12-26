package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The gathering planner on a small recipe book shaped like vanilla's (the client feeds it the game's own recipes).
 * The simulated runs play each plan's first step on a virtual inventory and plan again, as the client does.
 */
class PlannerTest {
    static final List<String> PLANKS = List.of("oak_planks", "birch_planks");
    static final List<String> PICKAXES = List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe");

    static List<List<String>> n(int k, List<String> opts) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < k; i++) out.add(opts);
        return out;
    }

    static List<List<String>> cat(List<List<String>> a, List<List<String>> b) {
        List<List<String>> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    static Planner planner() { return planner(Map.of()); }

    static Planner planner(Map<String, Integer> moreFuel) { return planner(moreFuel, false); }

    static Planner planner(Map<String, Integer> moreFuel, boolean webs) { return planner(moreFuel, webs, false); }

    static Planner planner(Map<String, Integer> moreFuel, boolean webs, boolean hay) { return planner(moreFuel, webs, hay, false); }

    static Planner planner(Map<String, Integer> moreFuel, boolean webs, boolean hay, boolean carve) {
        List<Recipe> r = new ArrayList<>();
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, n(1, List.of("oak_log"))));
        r.add(Recipe.craft("birch_planks", true, "birch_planks", 4, n(1, List.of("birch_log"))));
        r.add(Recipe.craft("stick", true, "stick", 4, n(2, PLANKS)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, PLANKS)));
        r.add(Recipe.craft("wooden_pickaxe", false, "wooden_pickaxe", 1, cat(n(3, PLANKS), n(2, List.of("stick")))));
        r.add(Recipe.craft("stone_pickaxe", false, "stone_pickaxe", 1, cat(n(3, List.of("cobblestone")), n(2, List.of("stick")))));
        r.add(Recipe.craft("iron_pickaxe", false, "iron_pickaxe", 1, cat(n(3, List.of("iron_ingot")), n(2, List.of("stick")))));
        r.add(Recipe.craft("furnace", false, "furnace", 1, n(8, List.of("cobblestone"))));
        r.add(Recipe.craft("oak_fence", false, "oak_fence", 3, cat(n(4, List.of("oak_planks")), n(2, List.of("stick")))));
        r.add(Recipe.craft("oak_door", false, "oak_door", 3, n(6, List.of("oak_planks"))));
        r.add(Recipe.craft("white_wool", true, "white_wool", 1, n(4, List.of("string"))));
        r.add(Recipe.craft("bow", false, "bow", 1, cat(n(3, List.of("stick")), n(3, List.of("string")))));
        r.add(Recipe.craft("iron_block", false, "iron_block", 1, n(9, List.of("iron_ingot"))));
        r.add(Recipe.craft("iron_ingot_from_block", true, "iron_ingot", 9, n(1, List.of("iron_block"))));
        r.add(Recipe.craft("hay_block", false, "hay_block", 1, n(9, List.of("wheat"))));
        r.add(Recipe.craft("wheat", true, "wheat", 9, n(1, List.of("hay_block"))));
        r.add(Recipe.craft("diamond_pickaxe", false, "diamond_pickaxe", 1, cat(n(3, List.of("diamond")), n(2, List.of("stick")))));
        r.add(Recipe.craft("diamond_block", false, "diamond_block", 1, n(9, List.of("diamond"))));
        r.add(Recipe.craft("redstone_block", false, "redstone_block", 1, n(9, List.of("redstone"))));
        r.add(Recipe.craft("gold_block", false, "gold_block", 1, n(9, List.of("gold_ingot"))));
        r.add(Recipe.smelt("gold_ingot", "gold_ingot", List.of("raw_gold"), 200));
        r.add(Recipe.craft("red_dye", true, "red_dye", 1, n(1, List.of("poppy"))));
        r.add(Recipe.craft("brown_dye", true, "brown_dye", 1, n(1, List.of("cocoa_beans"))));
        r.add(Recipe.craft("moss_carpet", true, "moss_carpet", 3, n(2, List.of("moss_block"))));
        r.add(Recipe.craft("bamboo_block", false, "bamboo_block", 1, n(9, List.of("bamboo"))));
        r.add(Recipe.smelt("green_dye", "green_dye", List.of("cactus"), 200));
        r.add(Recipe.craft("paper", false, "paper", 3, n(3, List.of("sugar_cane"))));
        r.add(Recipe.craft("sugar", true, "sugar", 1, n(1, List.of("sugar_cane"))));
        r.add(Recipe.craft("snow_block", true, "snow_block", 1, n(4, List.of("snowball"))));
        r.add(Recipe.craft("red_dye_from_tulip", true, "red_dye", 1, n(1, List.of("red_tulip"))));
        r.add(Recipe.craft("red_dye_from_rose", true, "red_dye", 2, n(1, List.of("rose_bush"))));
        r.add(Recipe.craft("blue_dye_from_lapis", true, "blue_dye", 1, n(1, List.of("lapis_lazuli"))));
        r.add(Recipe.craft("blue_dye_from_cornflower", true, "blue_dye", 1, n(1, List.of("cornflower"))));
        r.add(Recipe.craft("flint_and_steel", true, "flint_and_steel", 1, cat(n(1, List.of("iron_ingot")), n(1, List.of("flint")))));
        r.add(Recipe.craft("golden_apple", false, "golden_apple", 1, cat(n(8, List.of("gold_ingot")), n(1, List.of("apple")))));
        r.add(Recipe.smelt("stone", "stone", List.of("cobblestone"), 200));
        r.add(Recipe.smelt("glass", "glass", List.of("sand"), 200));
        r.add(Recipe.smelt("iron_ingot", "iron_ingot", List.of("raw_iron"), 200));
        r.add(Recipe.smelt("charcoal", "charcoal", List.of("oak_log", "birch_log"), 200));
        Map<String, List<String>> tools = new HashMap<>();
        tools.put("stone", PICKAXES);
        tools.put("iron_ore", List.of("stone_pickaxe", "iron_pickaxe"));
        for (String ore : List.of("redstone_ore", "gold_ore", "diamond_ore", "emerald_ore")) tools.put(ore, List.of("iron_pickaxe", "diamond_pickaxe"));
        tools.put("lapis_ore", List.of("stone_pickaxe", "iron_pickaxe"));
        Map<String, Integer> fuel = new LinkedHashMap<>();
        fuel.put("coal", 1600); fuel.put("charcoal", 1600); fuel.put("oak_planks", 300); fuel.put("birch_planks", 300); fuel.put("oak_log", 300);
        fuel.put("stick", 100); fuel.put("wooden_pickaxe", 200); fuel.put("crafting_table", 300);
        fuel.putAll(moreFuel);
        r.add(Recipe.craft("shears", true, "shears", 1, n(2, List.of("iron_ingot"))));
        r.add(Recipe.craft("stone_sword", false, "stone_sword", 1, cat(n(2, List.of("cobblestone")), n(1, List.of("stick")))));
        r.add(Recipe.craft("jack_o_lantern", true, "jack_o_lantern", 1, cat(n(1, List.of("carved_pumpkin")), n(1, List.of("torch")))));
        if (carve) r.add(Sources.CARVE);
        Map<String, Source> src = new LinkedHashMap<>(Sources.sources(tools, webs, hay));
        Sources.mobSwitch(src, null);   // (the client's default: nothing from mobs; WoolPlanTest has those)
        return new Planner(r, src, fuel);
    }

    static Map<String, Integer> m(Object... kv) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], (Integer) kv[i + 1]);
        return out;
    }

    /** Plays plans to the end on a virtual inventory; returns the rounds taken (fails on a step it can't do). */
    static int simulate(Planner p, Map<String, Integer> goal, Map<String, Integer> inv, Set<String> seen) {
        return simulate(p, goal, inv, new HashMap<>(), seen);
    }

    /** As above, with storage: a take moves items from {@code store} into {@code inv} (never more than is there). */
    static int simulate(Planner p, Map<String, Integer> goal, Map<String, Integer> inv, Map<String, Integer> store, Set<String> seen) {
        return simulate(p, goal, inv, store, seen, null);
    }

    /**
     * As above in a world that has only the raw items {@code world} (null: everything): a gather brings the first kind
     * of the step's {@link Step.Gather#anyOf()} the world has, and fails when it has none of them.
     */
    static int simulate(Planner p, Map<String, Integer> goal, Map<String, Integer> inv, Map<String, Integer> store, Set<String> seen, Set<String> world) {
        Set<String> near = new HashSet<>();
        for (int round = 0; round < 60; round++) {
            Plan plan = p.plan(goal, inv, store, near, seen);
            for (Step s : plan.steps()) {
                if (!(s instanceof Step.Take t)) continue;
                assertTrue(store.getOrDefault(t.item(), 0) >= t.count(), "takes more than stored: " + t + " " + store);
                store.merge(t.item(), -t.count(), Integer::sum);
                inv.merge(t.item(), t.count(), Integer::sum);
            }
            if (!plan.take().isEmpty()) plan = p.plan(goal, inv, store, near, seen);
            if (plan.done()) {
                for (var e : goal.entrySet()) {
                    if (plan.cannot().containsKey(e.getKey())) continue;
                    assertTrue(inv.getOrDefault(e.getKey(), 0) >= e.getValue(), "short of " + e + " in " + inv);
                }
                return round;
            }
            Step s = plan.first();
            if (s instanceof Step.Gather g) {
                if (!g.source().tools().isEmpty()) assertTrue(g.source().tools().stream().anyMatch(t -> inv.getOrDefault(t, 0) > 0), "no tool for " + g + " in " + inv);
                String got = world == null ? g.item() : g.anyOf().stream().filter(world::contains).findFirst().orElse(null);
                assertTrue(got != null, "hunts " + g + " (" + g.anyOf() + ") in a world of " + world);
                inv.merge(got, g.count(), Integer::sum);
            } else if (s instanceof Step.Hunt h) {
                assertTrue(inv.getOrDefault(h.tool(), 0) > 0, "no tool for " + h + " in " + inv);
                inv.merge(h.item(), h.count(), Integer::sum);
            } else if (s instanceof Step.Craft c) {
                if (c.recipe().station() == Recipe.Station.TABLE) station(inv, near, Planner.TABLE);
                int made = 0;
                for (int t = 0; t < c.times(); t++) {
                    Map<String, Integer> trial = new HashMap<>(inv);
                    boolean ok = true;
                    for (List<String> slot : c.recipe().slots()) {
                        String o = slot.stream().filter(x -> trial.getOrDefault(x, 0) > 0).findFirst().orElse(null);
                        if (o == null) { ok = false; break; }
                        trial.merge(o, -1, Integer::sum);
                    }
                    if (!ok) break;
                    inv.clear(); inv.putAll(trial);
                    inv.merge(c.recipe().output(), c.recipe().count(), Integer::sum);
                    made++;
                }
                assertTrue(made > 0, "could not craft " + c + " from " + inv);
            } else if (s instanceof Step.Smelt sm) {
                station(inv, near, Planner.FURNACE);
                String in = sm.recipe().slots().get(0).stream().filter(x -> inv.getOrDefault(x, 0) >= sm.times()).findFirst().orElseThrow();
                assertTrue(inv.getOrDefault(sm.fuel(), 0) >= sm.fuelCount(), "fuel " + sm + " " + inv);
                inv.merge(in, -sm.times(), Integer::sum);
                inv.merge(sm.fuel(), -sm.fuelCount(), Integer::sum);
                inv.merge(sm.recipe().output(), sm.times(), Integer::sum);
            }
        }
        throw new AssertionError("no end after 60 rounds: " + inv);
    }

    static void station(Map<String, Integer> inv, Set<String> near, String item) {
        if (near.contains(item)) return;
        assertTrue(inv.getOrDefault(item, 0) > 0, "no " + item + " to place: " + inv);
        inv.merge(item, -1, Integer::sum);
        near.add(item);
    }

    @Test void planksFromNothing() {
        Plan plan = planner().plan(m("oak_planks", 4), m(), Set.of(), null);
        assertEquals(2, plan.steps().size(), plan.steps().toString());
        assertEquals("gather 1 oak_log", plan.steps().get(0).toString());
        assertInstanceOf(Step.Craft.class, plan.steps().get(1));
    }

    @Test void carriedIsUsedFirst() {
        assertTrue(planner().plan(m("oak_planks", 4), m("oak_planks", 10), Set.of(), null).done());
    }

    /** A silk touch pickaxe digs stone, not cobblestone (seen: 3 minutes of it, then given up): a plain one is made; for obsidian it will do. */
    @Test void aSilkTouchPickaxeIsNoWayToCobblestone() {
        Planner p = planner();
        Map<String, Integer> goal = m("cobblestone", 4), have = m("iron_pickaxe", 1);
        assertEquals(1, p.plan(goal, have, Set.of(), Set.of()).steps().size());
        Map<String, Integer> apart = Sources.silkApart(have, m("iron_pickaxe", 1), goal.keySet());
        assertTrue(p.plan(goal, apart, Set.of(), Set.of()).steps().stream().anyMatch(s -> s instanceof Step.Craft c && c.recipe().output().equals("wooden_pickaxe")));
        assertEquals(m("iron_pickaxe", 1, Sources.SILK + "iron_pickaxe", 1), Sources.silkApart(m("iron_pickaxe", 2), m("iron_pickaxe", 1), Set.of()), "the plain one still counts");
        assertEquals(have, Sources.silkApart(have, m("iron_pickaxe", 1), Set.of("iron_pickaxe")), "wanted by the goal itself");
        assertTrue(Sources.sameWithSilk(new Source("obsidian", List.of("obsidian"), List.of("diamond_pickaxe"), 1)));
        assertFalse(Sources.sameWithSilk(new Source("cobblestone", List.of("stone", "cobblestone"), List.of("wooden_pickaxe"), 1)));
    }

    @Test void cobblestoneNeedsAPickaxeFirst() {
        Plan plan = planner().plan(m("cobblestone", 3), m(), Set.of(), null);
        List<String> s = plan.steps().stream().map(Object::toString).toList();
        int pick = -1, cobble = -1;
        for (int i = 0; i < s.size(); i++) {
            if (s.get(i).startsWith("craft wooden_pickaxe")) pick = i;
            if (s.get(i).startsWith("gather") && s.get(i).endsWith("cobblestone")) cobble = i;
        }
        assertTrue(pick >= 0 && cobble > pick, s.toString());
        // the logs for table, sticks and pickaxe are gathered once, first: 4 + 3 + 2 planks = 3 logs
        // (any kind of log will do: none of it is the build's)
        assertEquals("gather 3 any_log", s.get(0), s.toString());
    }

    @Test void stationNearbyIsNotMadeAgain() {
        Plan plan = planner().plan(m("wooden_pickaxe", 1), m("oak_planks", 3, "stick", 2), Set.of(Planner.TABLE), null);
        assertEquals(1, plan.steps().size(), plan.steps().toString());
        Plan far = planner().plan(m("wooden_pickaxe", 1), m("oak_planks", 3, "stick", 2), Set.of(), null);
        assertTrue(far.steps().stream().anyMatch(x -> x.toString().startsWith("craft crafting_table")), far.steps().toString());
    }

    @Test void goalItemsAreSetAsideFirst() {
        // the 4 planks carried are the build's; the table needs 4 more
        Plan plan = planner().plan(m("oak_planks", 4, "crafting_table", 1), m("oak_planks", 4), Set.of(), null);
        assertFalse(plan.done());
        Step.Gather g = assertInstanceOf(Step.Gather.class, plan.first());
        assertEquals(1, g.count());
        assertEquals(List.of("oak_log", "birch_log"), g.anyOf(), "the table's planks may be any kind");
    }

    @Test void cannotGetMobItemsButPlansTheRest() {
        Plan plan = planner().plan(m("bow", 1, "oak_planks", 4), m(), Set.of(), null);
        assertTrue(plan.cannot().get("bow").contains("string"), plan.cannot().toString());
        assertTrue(plan.cannot().get("bow").contains("mobs"), plan.cannot().toString());
        assertEquals(1, plan.cannot().size());
        assertFalse(plan.done());
    }

    @Test void recipeLoopsEnd() {
        Planner p = planner();
        assertTrue(p.cost("iron_ingot") < Planner.INF);
        assertTrue(p.cost("iron_block") < Planner.INF);
        assertEquals(Planner.INF, p.cost("bow"));
    }

    @Test void seenWoodIsPreferred() {
        Plan plan = planner().plan(m("stick", 4), m(), Set.of(), Set.of("birch_log"));
        Step.Gather g = assertInstanceOf(Step.Gather.class, plan.first());
        assertEquals("birch_log", g.item());
        assertEquals(List.of("birch_log", "oak_log"), g.anyOf());
    }

    @Test void ladderRunsToTheEnd() {
        Planner p = planner();
        assertTrue(simulate(p, m("oak_planks", 6), new HashMap<>(), null) <= 3);
        assertTrue(simulate(p, m("oak_planks", 8, "oak_fence", 4, "oak_door", 1), new HashMap<>(), null) <= 12);
        assertTrue(simulate(p, m("cobblestone", 10, "dirt", 32), new HashMap<>(), null) <= 12);
        assertTrue(simulate(p, m("stone", 8, "glass", 4), new HashMap<>(), null) <= 20);
        int r = simulate(p, m("oak_planks", 20, "cobblestone", 12, "glass", 2, "oak_door", 1, "oak_fence", 3, "stone", 4, "dirt", 32), new HashMap<>(), Set.of("oak_log", "stone", "sand"));
        assertTrue(r <= 30, "rounds " + r);
        // iron: a stone pickaxe, a furnace and fuel
        assertTrue(simulate(p, m("iron_ingot", 3), new HashMap<>(), null) <= 20);
    }

    @Test void noStonePickaxeForTheFirstCobblestone() {
        // wood far away (costly) used to make "a stone pickaxe from cobblestone mined with a stone pickaxe" look cheapest
        Planner p = planner();
        Plan plan = p.plan(m("cobblestone", 4), m(), Set.of(), Set.of("stone"));
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        assertTrue(plan.steps().stream().anyMatch(x -> x.toString().startsWith("craft wooden_pickaxe")), plan.steps().toString());
        assertTrue(simulate(p, m("cobblestone", 4), new HashMap<>(), Set.of("stone")) <= 12);
    }

    @Test void fuelLoopsAreFine() {
        // charcoal is smelted with fuel and is a fuel itself: costs settle, and planning stays quick
        Planner p = planner();
        long t0 = System.nanoTime();
        assertTrue(p.cost("charcoal") < Planner.INF);
        assertTrue(simulate(p, m("stone", 16, "charcoal", 2), new HashMap<>(), null) <= 20);
        assertTrue(System.nanoTime() - t0 < 2_000_000_000L);
    }

    @Test void fuelIsCarriedFuelFirst() {
        Plan plan = planner().plan(m("stone", 8), m("cobblestone", 8, "coal", 1), Set.of(Planner.FURNACE), null);
        Step.Smelt s = (Step.Smelt) plan.first();
        assertEquals("coal", s.fuel());
        assertEquals(1, s.fuelCount());
    }

    // ------------------------------------------------------------------------------------------------- storage first

    static List<String> strs(Plan p) { return p.steps().stream().map(Object::toString).toList(); }

    @Test void storedGoalItemsAreTakenNotMade() {
        Plan plan = planner().plan(m("oak_planks", 8), m(), m("oak_planks", 20, "oak_log", 5), Set.of(), null);
        assertEquals(List.of("take 8 oak_planks"), strs(plan));
        assertEquals(m("oak_planks", 8), plan.take());
    }

    @Test void carriedBeforeStored() {
        Plan plan = planner().plan(m("oak_planks", 4), m("oak_planks", 4), m("oak_planks", 20), Set.of(), null);
        assertTrue(plan.done(), strs(plan).toString());
        assertTrue(plan.take().isEmpty());
    }

    @Test void storedLogsAreCraftedNotGathered() {
        // a door (6 planks) and the crafting table for it (4 planks): 10 planks = 3 logs, all from storage
        Plan plan = planner().plan(m("oak_door", 1), m(), m("oak_log", 10), Set.of(), null);
        List<String> s = strs(plan);
        assertEquals("take 3 oak_log", s.get(0), s.toString());
        assertTrue(s.stream().noneMatch(x -> x.startsWith("gather")), s.toString());
        assertTrue(s.stream().anyMatch(x -> x.startsWith("craft oak_door")), s.toString());
    }

    @Test void storageShortThenGatherTheRest() {
        // 20 planks = 5 logs; 2 are stored, 3 are gathered
        Plan plan = planner().plan(m("oak_planks", 20), m(), m("oak_log", 2), Set.of(), null);
        List<String> s = strs(plan);
        assertEquals("take 2 oak_log", s.get(0), s.toString());
        assertTrue(s.contains("gather 3 oak_log"), s.toString());
    }

    @Test void storedToolIsUsedNotMade() {
        Plan plan = planner().plan(m("cobblestone", 3), m(), m("stone_pickaxe", 1, "iron_pickaxe", 1), Set.of(), null);
        List<String> s = strs(plan);
        assertEquals(1, plan.take().values().stream().mapToInt(Integer::intValue).sum(), s.toString());
        assertTrue(s.stream().noneMatch(x -> x.startsWith("craft")), s.toString());
        assertTrue(s.contains("gather 3 cobblestone"), s.toString());
    }

    @Test void storedStationAndFuelAreUsed() {
        Plan plan = planner().plan(m("stone", 8), m("cobblestone", 8), m("furnace", 1, "coal", 5, "oak_log", 30), Set.of(), null);
        assertEquals(m("furnace", 1, "coal", 1), plan.take(), strs(plan).toString());
        Step.Smelt sm = (Step.Smelt) plan.afterTakes().get(0);
        assertEquals("coal", sm.fuel());
    }

    @Test void onlyWhatThePlanUsesIsTaken() {
        Map<String, Integer> store = m("oak_log", 64, "cobblestone", 64, "diamond", 9, "iron_ingot", 12, "white_wool", 5, "glass", 30);
        Plan plan = planner().plan(m("oak_planks", 4, "glass", 2), m(), store, Set.of(), null);
        assertEquals(m("glass", 2, "oak_log", 1), new java.util.TreeMap<>(plan.take()), strs(plan).toString());
        assertEquals(store.get("diamond"), 9);   // the planner never changes its inputs
    }

    @Test void storedItemThatCantBeMadeStillCounts() {
        Plan plan = planner().plan(m("string", 2), m(), m("string", 2), Set.of(), null);
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        assertEquals(List.of("take 2 string"), strs(plan));
        Plan shortOf = planner().plan(m("string", 4), m(), m("string", 2), Set.of(), null);
        assertTrue(shortOf.cannot().get("string").contains("mobs"), shortOf.cannot().toString());
    }

    @Test void storageRunsReachTheGoal() {
        Planner p = planner();
        Map<String, Integer> store = m("oak_log", 3, "cobblestone", 20, "coal", 2, "diamond", 4);
        Map<String, Integer> inv = new HashMap<>();
        int r = simulate(p, m("oak_planks", 20, "cobblestone", 12, "glass", 2, "oak_door", 1, "stone", 4, "dirt", 32), inv, store, Set.of("oak_log", "stone", "sand"));
        assertTrue(r <= 30, "rounds " + r);
        assertEquals(4, store.get("diamond"));
        assertEquals(0, store.get("oak_log"));    // the stored logs went first
        assertEquals(0, store.get("cobblestone"));
    }

    @Test void aFewStoredValuablesDontLoopThePlanner() {
        // two stored diamonds once made a diamond pickaxe look cheap: diamond <- diamond block <- diamonds, "too deep"
        Plan plan = withDiamonds().plan(m("cobblestone", 14, "glass", 1), m(), m("diamond", 2, "bread", 12), Set.of(), null);
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        assertTrue(plan.take().isEmpty(), plan.take().toString());
        assertTrue(strs(plan).stream().anyMatch(x -> x.startsWith("craft wooden_pickaxe")), strs(plan).toString());
    }

    static Planner withDiamonds() {
        List<Recipe> r = new ArrayList<>();
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, n(1, List.of("oak_log"))));
        r.add(Recipe.craft("birch_planks", true, "birch_planks", 4, n(1, List.of("birch_log"))));
        r.add(Recipe.craft("stick", true, "stick", 4, n(2, PLANKS)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, PLANKS)));
        r.add(Recipe.craft("wooden_pickaxe", false, "wooden_pickaxe", 1, cat(n(3, PLANKS), n(2, List.of("stick")))));
        r.add(Recipe.craft("stone_pickaxe", false, "stone_pickaxe", 1, cat(n(3, List.of("cobblestone")), n(2, List.of("stick")))));
        r.add(Recipe.craft("diamond_pickaxe", false, "diamond_pickaxe", 1, cat(n(3, List.of("diamond")), n(2, List.of("stick")))));
        r.add(Recipe.craft("diamond_block", false, "diamond_block", 1, n(9, List.of("diamond"))));
        r.add(Recipe.craft("diamond_from_block", true, "diamond", 9, n(1, List.of("diamond_block"))));
        r.add(Recipe.craft("furnace", false, "furnace", 1, n(8, List.of("cobblestone"))));
        r.add(Recipe.smelt("glass", "glass", List.of("sand"), 200));
        Map<String, List<String>> tools = new HashMap<>();
        tools.put("stone", List.of("wooden_pickaxe", "stone_pickaxe", "diamond_pickaxe"));
        Map<String, Integer> fuel = new LinkedHashMap<>();
        fuel.put("oak_planks", 300); fuel.put("oak_log", 300);
        return new Planner(r, Sources.sources(tools), fuel);
    }

    @Test void storedLogsOfAnotherWoodAreUsedForAnyPlanks() {
        // sticks take any planks; birch logs in storage beat oak seen nearby
        Plan plan = planner().plan(m("stick", 4), m(), m("birch_log", 3), Set.of(), Set.of("oak_log"));
        assertEquals(m("birch_log", 1), plan.take(), strs(plan).toString());
        assertTrue(strs(plan).stream().noneMatch(x -> x.startsWith("gather")), strs(plan).toString());
    }

    @Test void storedThenGatheredIngredientsComeBeforeTheCraft() {
        // 4 logs stored, 5 needed (a table and 2 chests): the first craft is not folded past the gather of the 5th log
        Planner pl = plannerWithChest();
        Plan plan = pl.plan(m("chest", 2), m(), m("oak_log", 4), Set.of(), Set.of("oak_log"));
        List<String> st = strs(plan);
        int planksBeforeGather = 0;
        for (String x : st) {
            if (x.startsWith("gather")) break;
            if (x.startsWith("craft oak_planks x")) planksBeforeGather += Integer.parseInt(x.substring("craft oak_planks x".length()).split(" ")[0]);
        }
        assertTrue(st.stream().anyMatch(x -> x.startsWith("gather 1 oak_log")), st.toString());
        assertTrue(planksBeforeGather <= 4, st.toString());
        assertTrue(simulate(pl, m("chest", 2), m(), m("oak_log", 4), Set.of("oak_log")) >= 0);
    }

    static Planner plannerWithChest() {
        List<Recipe> r = new ArrayList<>();
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, n(1, List.of("oak_log"))));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, PLANKS)));
        r.add(Recipe.craft("chest", false, "chest", 1, n(8, PLANKS)));
        Map<String, Integer> fuel = new LinkedHashMap<>();
        fuel.put("oak_planks", 300);
        return new Planner(r, Sources.sources(new HashMap<>()), fuel);
    }

    // ---- the rarer ores

    static Step.Gather gatherOf(Plan plan, String item) {
        return plan.steps().stream().filter(s -> s instanceof Step.Gather g && g.item().equals(item)).map(s -> (Step.Gather) s).findFirst().orElse(null);
    }

    static int crafted(Plan plan, String item) {
        return plan.steps().stream().filter(s -> s instanceof Step.Craft c && c.recipe().output().equals(item))
            .mapToInt(s -> ((Step.Craft) s).times()).sum();
    }

    @Test void theRarerOresAreGatherable() {
        Planner p = planner();
        for (String goal : List.of("diamond_block", "redstone_block", "gold_block", "lapis_lazuli", "emerald")) {
            Plan plan = p.plan(m(goal, 1), m(), m(), Set.of(), Set.of());
            assertTrue(plan.cannot().isEmpty(), goal + " " + plan.cannot());
            simulate(p, m(goal, 1), new HashMap<>(), Set.of());
        }
    }

    @Test void aDeepOreGetsASpareIronPickaxe() {
        Plan plan = planner().plan(m("diamond", 3), m(), m(), Set.of(), Set.of());
        assertEquals(2, crafted(plan, "iron_pickaxe"), plan.steps().toString());
        assertTrue(gatherOf(plan, "diamond") != null, plan.steps().toString());
    }

    @Test void aCarriedIronPickaxeIsEnoughForADeepOre() {
        Plan plan = planner().plan(m("diamond", 3), m("iron_pickaxe", 1), m(), Set.of(), Set.of());
        assertEquals(0, crafted(plan, "iron_pickaxe"), plan.steps().toString());
    }

    @Test void ironStillGetsOnePickaxe() {
        Plan plan = planner().plan(m("raw_iron", 3), m(), m(), Set.of(), Set.of());
        assertEquals(1, crafted(plan, "stone_pickaxe"), plan.steps().toString());
    }

    @Test void diamondIsNotDugWithADiamondPickaxeFirst() {
        Plan plan = planner().plan(m("diamond", 1), m(), m(), Set.of(), Set.of());
        assertEquals(0, crafted(plan, "diamond_pickaxe"), plan.steps().toString());
    }

    @Test void wildPlantProductsAreGatherable() {
        Planner p = planner();
        for (String goal : List.of("red_dye", "brown_dye", "moss_carpet", "bamboo_block", "green_dye", "pink_petals", "sunflower")) {
            Plan plan = p.plan(m(goal, 2), m(), m(), Set.of(), Set.of());
            assertTrue(plan.cannot().isEmpty(), goal + " " + plan.cannot());
            simulate(p, m(goal, 2), new HashMap<>(), Set.of());
        }
    }

    @Test void sticksStillComeFromWoodNotBamboo() {
        Plan plan = planner().plan(m("stick", 4), m(), m(), Set.of(), Set.of());
        assertTrue(gatherOf(plan, "bamboo") == null, plan.steps().toString());
    }

    @Test void theRestOfTheFindsAreGatherable() {
        Planner p = planner();
        for (String goal : List.of("paper", "sugar", "snow_block", "lily_pad", "mud", "azalea")) {
            Plan plan = p.plan(m(goal, 2), m(), m(), Set.of(), Set.of());
            assertTrue(plan.cannot().isEmpty(), goal + " " + plan.cannot());
        }
    }

    @Test void theCommonestFlowerIsChosenForADyeWhenNoneIsSeen() {
        Planner p = planner();
        Plan plan = p.plan(m("red_dye", 2), m(), m(), Set.of(), Set.of());
        assertTrue(gatherOf(plan, "poppy") != null, plan.steps().toString());
        Plan seen = p.plan(m("red_dye", 2), m(), m(), Set.of(), Set.of("rose_bush"));
        assertTrue(gatherOf(seen, "rose_bush") != null, seen.steps().toString());
    }

    @Test void storedPickaxesGiveADeepOreItsSpare() {
        Plan plan = planner().plan(m("diamond", 3), m(), m("iron_pickaxe", 2), Set.of(), Set.of());
        assertEquals(2, plan.take().getOrDefault("iron_pickaxe", 0), plan.steps().toString());
    }

    @Test void blueDyeStaysLapisUntilACornflowerIsSeen() {
        Planner p = planner();
        Plan plan = p.plan(m("blue_dye", 64), m(), m(), Set.of(), Set.of("oak_log"));
        assertTrue(gatherOf(plan, "lapis_lazuli") != null, plan.steps().toString());
        Plan seen = p.plan(m("blue_dye", 8), m(), m(), Set.of(), Set.of("cornflower"));
        assertTrue(gatherOf(seen, "cornflower") != null, seen.steps().toString());
    }

    @Test void aCavePlantGetsAStonePickaxeToDigDownWith() {
        Plan plan = planner().plan(m("moss_block", 4), m(), m(), Set.of(), Set.of());
        assertEquals(1, crafted(plan, "stone_pickaxe"), plan.steps().toString());
    }

    @Test void chanceDropsAreGatherable() {
        Planner p = planner();
        for (String goal : List.of("flint_and_steel", "golden_apple", "oak_sapling", "wheat_seeds")) {
            Plan plan = p.plan(m(goal, 1), m(), m(), Set.of(), Set.of());
            assertTrue(plan.cannot().isEmpty(), goal + " " + plan.cannot());
            simulate(p, m(goal, 1), new HashMap<>(), Set.of());
        }
        for (String item : Sources.CHANCE) assertTrue(p.sources().containsKey(item), item);
    }

    /** (-Dmcbc.webs) A web is cut with shears; an iron pickaxe digs the way down to it and home (a stone one broke 50 below home). */
    @Test void websAreCutWithShearsAndReachedWithAnIronPickaxe() {
        Planner p = planner(Map.of(), true);
        Plan plan = p.plan(m("cobweb", 4), m(), m(), Set.of(), Set.of());
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        assertEquals(1, crafted(plan, "shears"), plan.steps().toString());
        assertEquals(1, crafted(plan, "iron_pickaxe"), plan.steps().toString());
        assertEquals(0, crafted(plan, "stone_sword"), plan.steps().toString());
        simulate(p, m("cobweb", 4), new HashMap<>(), Set.of());
    }

    /** (-Dmcbc.webs) The same web gives string when a sword cuts it: no shears then, and the wool is made from it. */
    @Test void stringIsCutFromWebsWithASword() {
        Planner p = planner(Map.of(), true);
        Plan plan = p.plan(m("string", 2, "white_wool", 1), m(), m(), Set.of(), Set.of());
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        assertEquals(1, crafted(plan, "stone_sword"), plan.steps().toString());
        assertEquals(0, crafted(plan, "shears"), plan.steps().toString());
        assertEquals(1, crafted(plan, "iron_pickaxe"), plan.steps().toString());
        simulate(p, m("string", 2, "white_wool", 1), new HashMap<>(), Set.of());
        Source web = p.sources().get("cobweb"), string = p.sources().get("string");
        assertTrue(Sources.web(web) && Sources.web(string) && !Sources.web(p.sources().get("sand")));
        for (Source s : List.of(web, string)) for (String t : s.tools()) assertFalse(Sources.wrongTools(s).contains(t), t);
        assertTrue(Sources.wrongTools(string).contains("shears") && Sources.wrongTools(web).contains("stone_sword"));
        assertTrue(Sources.wrongTools(p.sources().get("sand")).isEmpty());
    }

    @Test void withoutTheSwitchWebsAndStringCannotBeHad() {
        Plan plan = planner().plan(m("cobweb", 4, "string", 2), m(), m(), Set.of(), Set.of());
        assertEquals(Set.of("cobweb", "string"), plan.cannot().keySet());
    }

    /** (-Dmcbc.carve) Pumpkins are cut with shears, made before the pumpkins are gathered, and never used up. */
    @Test void pumpkinsAreCarvedWithShears() {
        Planner p = planner(Map.of(), false, false, true);
        Plan plan = p.plan(m("carved_pumpkin", 3), m(), m(), Set.of(), Set.of());
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        assertEquals(1, crafted(plan, "shears"), plan.steps().toString());
        assertEquals(3, crafted(plan, "carved_pumpkin"), plan.steps().toString());
        List<String> l = plan.steps().stream().map(Object::toString).toList();
        assertTrue(l.indexOf("craft shears x1 (1)") < l.indexOf("gather 3 pumpkin"), l.toString());
        simulate(p, m("carved_pumpkin", 3), new HashMap<>(), Set.of());
        // carried or stored shears do
        assertEquals(List.of("craft carved_pumpkin x2 (2)"), p.plan(m("carved_pumpkin", 2), m("pumpkin", 2, "shears", 1), m(), Set.of(), Set.of()).steps().stream().map(Object::toString).toList());
        assertEquals(0, crafted(p.plan(m("carved_pumpkin", 2), m("pumpkin", 2), m("shears", 1), Set.of(), Set.of()), "shears"));
        assertEquals(Set.of("carved_pumpkin"), planner().plan(m("carved_pumpkin", 1), m("pumpkin", 2, "shears", 1), m(), Set.of(), Set.of()).cannot().keySet());
    }

    /** (-Dmcbc.hay) Bales are taken by hand, and wheat is made from them: as few as will do. */
    @Test void wheatIsMadeFromHay() {
        Planner p = planner(Map.of(), false, true);
        Plan plan = p.plan(m("hay_block", 2, "wheat", 10), m(), m(), Set.of(), Set.of());
        assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
        int hay = 0;
        for (Step s : plan.steps()) if (s instanceof Step.Gather g && Sources.hay(g.source())) hay += g.count();
        assertEquals(4, hay, plan.steps().toString());
        assertEquals(0, crafted(plan, "wooden_pickaxe"), plan.steps().toString());
        simulate(p, m("hay_block", 2, "wheat", 10), new HashMap<>(), Set.of());
        assertEquals(Set.of("hay_block"), planner().plan(m("hay_block", 2), m(), m(), Set.of(), Set.of()).cannot().keySet());
        assertFalse(Sources.hay(p.sources().get("sand")) || Sources.web(p.sources().get("hay_block")));
    }

    @Test void storedSaplingsAreNotBurnt() {
        Planner p = planner(Map.of("oak_sapling", 100, "bamboo", 50));
        // (cobblestone and furnace carried, so no planks left over from tool making compete as fuel)
        Plan plan = p.plan(m("stone", 4), m("cobblestone", 4, "furnace", 1), m("oak_sapling", 16), Set.of(), Set.of());
        assertEquals(0, plan.take().getOrDefault("oak_sapling", 0), plan.steps().toString());
    }
}
