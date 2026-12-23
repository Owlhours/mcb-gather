package mcb.gather;

import static mcb.gather.PlannerTest.m;
import static mcb.gather.PlannerTest.n;
import static mcb.gather.PlannerTest.cat;
import static mcb.gather.PlannerTest.strs;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Cases from a review of the planner, each one a plan that could not be carried out or that gathered what was there. */
class PlannerReviewTest {
    static final List<String> PLANKS = List.of("oak_planks", "birch_planks", "crimson_planks");
    static final List<String> PICKAXES = List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe");
    static final Set<String> STATIONS = Set.of(Planner.TABLE, Planner.FURNACE);
    static final Map<String, Integer> FUEL = new LinkedHashMap<>();
    static {
        for (String f : List.of("oak_log", "birch_log", "oak_planks", "birch_planks", "crafting_table", "chest")) FUEL.put(f, 300);
        FUEL.put("coal", 1600);
        FUEL.put("stick", 100);
        FUEL.put("wooden_axe", 200);
        FUEL.put("wooden_pickaxe", 200);
    }

    /** Vanilla's recipes for a few items, among them some whose raw item v1 can't get (crimson planks, quartz, gold). */
    static List<Recipe> recipes() {
        List<Recipe> r = new ArrayList<>();
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, n(1, List.of("oak_log"))));
        r.add(Recipe.craft("birch_planks", true, "birch_planks", 4, n(1, List.of("birch_log"))));
        r.add(Recipe.craft("crimson_planks", true, "crimson_planks", 4, n(1, List.of("crimson_stem"))));
        r.add(Recipe.craft("stick", true, "stick", 4, n(2, PLANKS)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, PLANKS)));
        r.add(Recipe.craft("chest", false, "chest", 1, n(8, PLANKS)));
        r.add(Recipe.craft("wooden_pickaxe", false, "wooden_pickaxe", 1, cat(n(3, PLANKS), n(2, List.of("stick")))));
        r.add(Recipe.craft("wooden_axe", false, "wooden_axe", 1, cat(n(3, PLANKS), n(2, List.of("stick")))));
        r.add(Recipe.craft("stone_pickaxe", false, "stone_pickaxe", 1, cat(n(3, List.of("cobblestone")), n(2, List.of("stick")))));
        r.add(Recipe.craft("furnace", false, "furnace", 1, n(8, List.of("cobblestone"))));
        r.add(Recipe.craft("oak_door", false, "oak_door", 3, n(6, List.of("oak_planks"))));
        r.add(Recipe.craft("crimson_door", false, "crimson_door", 3, n(6, List.of("crimson_planks"))));
        r.add(Recipe.craft("crimson_sign", false, "crimson_sign", 3, cat(n(6, List.of("crimson_planks")), n(1, List.of("stick")))));
        r.add(Recipe.craft("quartz_block", true, "quartz_block", 1, n(4, List.of("quartz"))));
        r.add(Recipe.craft("quartz_stairs", false, "quartz_stairs", 4, n(6, List.of("quartz_block"))));
        r.add(Recipe.craft("gold_block", false, "gold_block", 1, n(9, List.of("gold_ingot"))));
        r.add(Recipe.craft("gold_ingot_from_block", true, "gold_ingot", 9, n(1, List.of("gold_block"))));
        r.add(Recipe.smelt("gold_ingot", "gold_ingot", List.of("raw_gold"), 200));
        r.add(Recipe.smelt("stone", "stone", List.of("cobblestone"), 200));
        return r;
    }

    static Planner planner(Recipe... more) {
        List<Recipe> r = recipes();
        r.addAll(List.of(more));
        Map<String, List<String>> tools = new HashMap<>();
        tools.put("stone", PICKAXES);
        tools.put("granite", PICKAXES);
        return new Planner(r, Sources.sources(tools), FUEL);
    }

    static GatherSim sim(Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored, Set<String> near) {
        GatherSim s = new GatherSim(planner(), FUEL, goal, have, stored);
        s.near.addAll(near);
        return s;
    }

    @Test void theFuelOfASmeltIsAllThere() {
        // 9 stone burn 6 planks; carried are 4 oak and 3 birch: the furnace takes one kind at a time
        sim(m("stone", 9), m("cobblestone", 9, "oak_planks", 4, "birch_planks", 3), m(), STATIONS).rounds(null, 40);
    }

    @Test void coalPartlyCarriedPartlyStoredIsUsed() {
        // 64 stone burn 8 coal: 4 are carried, 4 are stored
        Plan plan = planner().plan(m("stone", 64), m("cobblestone", 64, "coal", 4), m("coal", 4), STATIONS, null);
        assertEquals(List.of("take 4 coal", "smelt 64 stone (fuel 8 coal)"), strs(plan));
    }

    @Test void toolsAreNeverBurnt() {
        Plan plan = planner().plan(m("stone", 1), m("cobblestone", 1, "wooden_axe", 1), STATIONS, null);
        for (Step s : plan.steps()) if (s instanceof Step.Smelt sm) assertTrue(!sm.fuel().equals("wooden_axe"), strs(plan).toString());
    }

    @Test void aStoredStonePickaxeMinesTheCobblestone() {
        Plan plan = planner().plan(m("cobblestone", 20), m(), m("stone_pickaxe", 1), Set.of(), null);
        assertEquals(List.of("take 1 stone_pickaxe", "gather 20 cobblestone"), strs(plan));
    }

    @Test void theTableIsNotMadeOfTheDoorsOwnPlanks() {
        // 6 crimson planks are what the doors take, and no more can be got; the table for them comes from the oak
        Plan plan = planner().plan(m("crimson_door", 3), m("crimson_planks", 6, "oak_log", 10), Set.of(), null);
        assertEquals(Map.of(), plan.cannot());
        sim(m("crimson_door", 3), m("crimson_planks", 6, "oak_log", 10), m(), Set.of()).rounds(null, 40);
    }

    @Test void anotherGoalItemDoesNotUseUpWhatCantBeGot() {
        Plan plan = planner().plan(m("chest", 1, "crimson_door", 3), m("crimson_planks", 6, "oak_log", 10), STATIONS, null);
        assertEquals(Map.of(), plan.cannot());
    }

    @Test void anItemGivenUpLeavesNoStationBehind() {
        // whatever becomes of the crimson doors (the table for them once took their planks): the oak doors after them need a table
        // too, and the plan makes one before the first craft at it
        Plan plan = planner().plan(m("crimson_door", 3, "oak_door", 3), m("crimson_planks", 6), Set.of(), null);
        boolean table = false;
        for (Step s : plan.steps()) {
            if (!(s instanceof Step.Craft c)) continue;
            if (c.recipe().output().equals(Planner.TABLE)) table = true;
            if (c.recipe().station() == Recipe.Station.TABLE) assertTrue(table, "no table for " + s + " in " + strs(plan));
        }
    }

    @Test void whatIsCarriedIsMadeInMoreThanOneStep() {
        Plan q = planner().plan(m("quartz_stairs", 4), m(), m("quartz", 24), STATIONS, null);
        assertEquals(Map.of(), q.cannot());
        assertEquals(List.of("take 24 quartz", "craft quartz_block x6 (6)", "craft quartz_stairs x1 (4)"), strs(q));
        Plan g = planner().plan(m("gold_block", 1), m("raw_gold", 9, "coal", 2), STATIONS, null);
        assertEquals(Map.of(), g.cannot());
        assertEquals(List.of("smelt 9 gold_ingot (fuel 2 coal)", "craft gold_block x1 (1)"), strs(g));
        // what is carried and what can be got go together: the planks are there, the stick is made of oak
        Plan s = planner().plan(m("crimson_sign", 3), m("crimson_planks", 6), STATIONS, null);
        assertEquals(Map.of(), s.cannot());
    }

    @Test void aLongGatherCarriesASecondWoodenPickaxeWhateverItIsFor() {
        // 40 cobblestone for the goal and 24 more to smelt: 64 blocks, and a wooden pickaxe lasts 59
        Plan plan = planner().plan(m("cobblestone", 40, "stone", 24), m("coal", 8), STATIONS, null);
        int picks = 0, stone = 0;
        for (Step s : plan.steps()) {
            if (s instanceof Step.Craft c && c.recipe().output().equals("wooden_pickaxe") && stone == 0) picks += c.times();
            if (s instanceof Step.Gather g && g.item().equals("cobblestone")) stone += g.count();
        }
        assertEquals(64, stone, strs(plan).toString());
        assertEquals(2, picks, strs(plan).toString());
    }

    @Test void aSmeltIsNoMoreThanAFurnaceTakes() {
        // 128 to smelt: 64 go in, and the coal for the other 64 with them; what is left of it stays in the furnace
        for (Step s : planner().plan(m("stone", 128), m("cobblestone", 128, "coal", 16), STATIONS, null).steps())
            if (s instanceof Step.Smelt sm) assertTrue(sm.times() <= 64 && sm.fuelCount() <= 64, s.toString());
        // 64 on sticks would take 128 of them, and the fuel slot 64 too
        for (Step s : planner().plan(m("stone", 64), m("cobblestone", 64, "stick", 200), STATIONS, null).steps())
            if (s instanceof Step.Smelt sm) assertTrue(sm.fuelCount() <= 64, s.toString());
        GatherSim s = sim(m("stone", 128), m("cobblestone", 128, "coal", 16), m(), STATIONS);
        s.rounds(null, 40);
        assertTrue(s.log.stream().noneMatch(x -> x.startsWith("gather")), s.log.toString());
    }

    @Test void logsOfTwoKindsAreEightPlanks() {
        Plan plan = planner().plan(m("chest", 1), m("oak_log", 1, "birch_log", 1), STATIONS, null);
        assertEquals(List.of("craft oak_planks x1 (4)", "craft birch_planks x1 (4)", "craft chest x1 (1)"), strs(plan));
    }

    @Test void whatCantBeGotIsSetAsideFirst() {
        // the sticks for the hangers may be of any planks, those of the sign's own stripped logs too
        Planner p = planner(Recipe.craft("crimson_planks_stripped", true, "crimson_planks", 4, n(1, List.of("stripped_crimson_stem"))),
            Recipe.craft("ladder", false, "ladder", 3, n(7, List.of("stick"))),
            Recipe.craft("hanging_sign", false, "hanging_sign", 6, cat(n(2, List.of("ladder")), n(6, List.of("stripped_crimson_stem")))));
        Plan plan = p.plan(m("hanging_sign", 6), m("stripped_crimson_stem", 6), STATIONS, null);
        assertEquals(Map.of(), plan.cannot());
        assertEquals("craft hanging_sign x1 (6)", strs(plan).getLast());
        assertTrue(strs(plan).stream().noneMatch(x -> x.contains("crimson_planks")), strs(plan).toString());
    }

    @Test void aWayThatGoesInACircleIsNotTaken() {
        // a chiseled block is made of slabs, and slabs of any of the blocks, chiseled ones too
        List<String> blocks = List.of("chiseled_quartz_block", "quartz_block");
        Planner p = planner(Recipe.craft("quartz_slab", false, "quartz_slab", 6, n(3, blocks)),
            Recipe.craft("chiseled_quartz_block", true, "chiseled_quartz_block", 1, n(2, List.of("quartz_slab"))),
            Recipe.smelt("quartz", "quartz", List.of("nether_quartz_ore"), 200),
            Recipe.craft("quartz_stairs_2", false, "quartz_stairs_2", 4, n(6, blocks)));
        Plan plan = p.plan(m("quartz_stairs_2", 4), m("nether_quartz_ore", 24, "coal", 8), STATIONS, null);
        assertEquals(Map.of(), plan.cannot());
        assertEquals("craft quartz_stairs_2 x1 (4)", strs(plan).getLast());
    }

    static int gathers(Plan p) {
        int n = 0;
        for (Step s : p.steps()) if (s instanceof Step.Gather g) n += g.count();
        return n;
    }

    @Test void logsAreSawnUpBeforeTheyAreBurnt() {
        // 17 of the 43 logs are planks enough for both loads
        Plan plan = planner().plan(m("stone", 100), m("cobblestone", 100, "birch_log", 43), STATIONS, null);
        assertEquals(0, gathers(plan), strs(plan).toString());
        // (control) one that is enough by itself, with nothing better made of it
        assertEquals(List.of("smelt 8 stone (fuel 1 coal)"), strs(planner().plan(m("stone", 8), m("cobblestone", 8, "coal", 1, "birch_log", 9), STATIONS, null)));
    }

    @Test void theLogsCarriedCountTowardsTheFuel() {
        // 43 planks burn; 10 birch logs are 40 of them
        Plan plan = planner().plan(m("stone", 64), m("cobblestone", 64, "birch_log", 10), STATIONS, Set.of("oak_log", "birch_log"));
        assertEquals(1, gathers(plan), strs(plan).toString());
    }

    @Test void bothItemsOfTheSameScarcePlanks() {
        // 6 crimson planks each; the sign's stick is made of the oak
        for (Map<String, Integer> goal : List.of(m("crimson_sign", 3, "crimson_door", 3), m("crimson_door", 3, "crimson_sign", 3))) {
            Plan plan = planner().plan(goal, m("crimson_planks", 12, "oak_planks", 1, "oak_log", 3), STATIONS, null);
            assertEquals(Map.of(), plan.cannot(), goal.toString());
            assertEquals(0, gathers(plan), strs(plan).toString());
        }
    }

    @Test void digsWithTheStonePickaxeNeedNoSecondWoodenOne() {
        List<String> stone = List.of("stone_pickaxe");
        Planner p = new Planner(recipes(), Sources.sources(Map.of("stone", PICKAXES, "deepslate", PICKAXES, "iron_ore", stone, "deepslate_iron_ore", stone)), FUEL);
        Plan plan = p.plan(m("raw_iron", 1, "cobbled_deepslate", 50), m(), Set.of(Planner.TABLE), null);
        int picks = 0;
        for (Step s : plan.steps()) if (s instanceof Step.Craft c && c.recipe().output().equals("wooden_pickaxe")) picks += c.times();
        assertEquals(1, picks, strs(plan).toString());
    }

    @Test void theLogsCarriedAreEnoughForSlabsToo() {
        // jungle costs a little more to get than oak, but 40 logs of it are there; each new plan went for the cheapest kind again, for ever
        List<String> slabs = List.of("oak_slab", "jungle_slab");
        Planner p = planner(Recipe.craft("jungle_planks", true, "jungle_planks", 4, n(1, List.of("jungle_log"))),
            Recipe.craft("oak_slab", false, "oak_slab", 6, n(3, List.of("oak_planks"))),
            Recipe.craft("jungle_slab", false, "jungle_slab", 6, n(3, List.of("jungle_planks"))),
            Recipe.craft("composter", false, "composter", 1, n(7, slabs)));
        Plan plan = p.plan(m("composter", 10), m("jungle_log", 40), STATIONS, null);
        assertEquals(List.of("craft jungle_planks x9 (36)", "craft jungle_slab x12 (72)", "craft composter x10 (10)"), strs(plan));
    }

    @Test void whatIsLeftOfABlockCounts() {
        // 2 dust loose, 9 in the block: 6 for the crafters and 3 for their droppers
        Planner p = planner(Recipe.craft("redstone", true, "redstone", 9, n(1, List.of("redstone_block"))),
            Recipe.craft("dropper", false, "dropper", 1, cat(n(7, List.of("cobblestone")), n(1, List.of("redstone")))),
            Recipe.craft("crafter", false, "crafter", 1, cat(n(2, List.of("redstone")), n(1, List.of("dropper")))));
        Plan plan = p.plan(m("crafter", 3), m("redstone", 2, "redstone_block", 1, "cobblestone", 21), STATIONS, null);
        assertEquals(Map.of(), plan.cannot());
        assertEquals("craft crafter x3 (3)", strs(plan).getLast());
    }

    @Test void oneLogIsNotEnoughForTwoCraftsOfSlabs() {
        // 7 slabs are 2 crafts, 6 planks, 2 logs; with 1 oak log "enough", any log was gathered for the other, birch came, and so for ever
        Planner p = planner(Recipe.craft("oak_slab", false, "oak_slab", 6, n(3, List.of("oak_planks"))),
            Recipe.craft("birch_slab", false, "birch_slab", 6, n(3, List.of("birch_planks"))),
            Recipe.craft("composter", false, "composter", 1, n(7, List.of("oak_slab", "birch_slab"))));
        GatherSim s = new GatherSim(p, FUEL, m("composter", 1), m("oak_log", 1), m());
        s.near.addAll(STATIONS);
        s.rnd = new java.util.Random(1) { @Override public int nextInt(int n) { return n - 1; } };   // (the stations stay near)
        s.woods = Set.of("birch_log");
        s.rounds(Set.of("birch_log", "stone", "dirt"), 40);
    }
}
