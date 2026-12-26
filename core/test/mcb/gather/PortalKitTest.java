package mcb.gather;

import static mcb.gather.PlannerTest.cat;
import static mcb.gather.PlannerTest.m;
import static mcb.gather.PlannerTest.n;
import static mcb.gather.PlannerTest.strs;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * A lit nether portal's kit from nothing: obsidian made with a water bucket on lava, flint out of gravel, and the tools
 * on the way. The recipe book holds 26.2's own recipes, tool tiers and tool durabilities for it (read out of the
 * game's data generator), with three woods. The runs play each plan's first step in a small world where tools wear out,
 * stations are left behind and gravel seldom gives flint, and plan again, as the client does.
 */
class PortalKitTest {
    static final List<String> WOODS = List.of("oak", "spruce", "birch");
    static final List<String> PLANKS = WOODS.stream().map(w -> w + "_planks").toList();
    static final List<String> STONE = List.of("cobblestone", "blackstone", "cobbled_deepslate");
    static final Map<String, Integer> LASTS = m("wooden_pickaxe", 59, "stone_pickaxe", 131, "iron_pickaxe", 250, "diamond_pickaxe", 1561);
    static final Map<String, Integer> KIT = m("obsidian", 10, "flint_and_steel", 1, "cobblestone", 192, "water_bucket", 1, "diamond_pickaxe", 1);

    static Recipe pickaxe(String tier, List<String> of) {
        return Recipe.craft(tier + "_pickaxe", false, tier + "_pickaxe", 1, cat(n(3, of), n(2, List.of("stick"))));
    }

    static Planner planner() { return planner(false); }

    /** @param nether whether it may go to the Nether */
    static Planner planner(boolean nether) {
        List<Recipe> r = new ArrayList<>();
        for (String w : WOODS) r.add(Recipe.craft(w + "_planks", true, w + "_planks", 4, n(1, List.of(w + "_log"))));
        r.add(Recipe.craft("stick", true, "stick", 4, n(2, PLANKS)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, PLANKS)));
        r.add(pickaxe("wooden", PLANKS));
        r.add(pickaxe("stone", STONE));
        r.add(pickaxe("iron", List.of("iron_ingot")));
        r.add(pickaxe("diamond", List.of("diamond")));
        r.add(Recipe.craft("furnace", false, "furnace", 1, n(8, STONE)));
        r.add(Recipe.craft("jukebox", false, "jukebox", 1, cat(n(8, PLANKS), n(1, List.of("diamond")))));
        r.add(Recipe.craft("fletching_table", false, "fletching_table", 1, cat(n(2, List.of("flint")), n(4, PLANKS))));
        r.add(Recipe.craft("bucket", false, "bucket", 1, n(3, List.of("iron_ingot"))));
        r.add(Recipe.craft("flint_and_steel", true, "flint_and_steel", 1, List.of(List.of("iron_ingot"), List.of("flint"))));
        r.add(Recipe.craft("diamond_block", false, "diamond_block", 1, n(9, List.of("diamond"))));
        r.add(Recipe.craft("diamond", true, "diamond", 9, n(1, List.of("diamond_block"))));
        r.add(Recipe.craft("coarse_dirt", true, "coarse_dirt", 4, List.of(List.of("dirt"), List.of("gravel"), List.of("gravel"), List.of("dirt"))));
        r.add(Recipe.smelt("iron_ingot", "iron_ingot", List.of("raw_iron"), 200));
        r.add(Recipe.smelt("stone", "stone", List.of("cobblestone"), 200));
        r.add(Recipe.smelt("glass", "glass", List.of("sand", "red_sand"), 200));
        r.add(Recipe.smelt("quartz", "quartz", List.of("nether_quartz_ore"), 200));
        r.add(Recipe.craft("quartz_block", true, "quartz_block", 1, n(4, List.of("quartz"))));
        r.add(Recipe.craft("glowstone", true, "glowstone", 1, n(4, List.of("glowstone_dust"))));
        r.add(Recipe.smelt("nether_brick", "nether_brick", List.of("netherrack"), 200));
        r.add(Recipe.craft("nether_bricks", true, "nether_bricks", 1, n(4, List.of("nether_brick"))));
        r.add(Recipe.craft("crimson_planks", true, "crimson_planks", 4, n(1, List.of("crimson_stem"))));
        r.add(Recipe.smelt("charcoal", "charcoal", WOODS.stream().map(w -> w + "_log").toList(), 200));
        Map<String, List<String>> tools = new HashMap<>();
        List<String> all = List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe", "diamond_pickaxe", "netherite_pickaxe");
        for (String b : List.of("stone", "deepslate", "coal_ore", "deepslate_coal_ore")) tools.put(b, all);
        for (String b : List.of("iron_ore", "deepslate_iron_ore")) tools.put(b, all.subList(1, 5));
        for (String b : List.of("diamond_ore", "deepslate_diamond_ore")) tools.put(b, all.subList(2, 5));
        tools.put("obsidian", all.subList(3, 5));
        for (String b : List.of("netherrack", "nether_quartz_ore", "basalt", "blackstone", "magma_block")) tools.put(b, all);
        Map<String, Integer> fuel = new LinkedHashMap<>();
        for (String w : WOODS) fuel.put(w + "_log", 300);
        for (String w : List.of("birch", "oak", "spruce")) fuel.put(w + "_planks", 300);
        fuel.put("coal", 1600); fuel.put("charcoal", 1600); fuel.put("crafting_table", 300); fuel.put("stick", 100); fuel.put("wooden_pickaxe", 200); fuel.put("jukebox", 300); fuel.put("fletching_table", 300);
        return new Planner(r, Sources.sources(tools), nether ? Sources.nether(tools) : Map.of(), fuel);
    }

    /** A world to play plans in. */
    static final class World {
        Planner p = planner();
        /** The most a trip brings of one item; the trips made. */
        int tripMax = 9999, trips;
        final Map<String, Integer> inv = new HashMap<>(), store = new HashMap<>(), used = new HashMap<>();
        final Set<String> near = new HashSet<>();
        final List<String> log = new ArrayList<>();
        /** Gravel rounds that end with gravel and no flint; the most obsidian a round brings; stations left behind after every gather. */
        int noFlint, obsidianPerRound = 64;
        boolean wander, emptyAfterPour;
        /** Blocks dug on the way to each block of an ore (they wear the tool too). */
        int digPerOre;

        World(Object... carried) { inv.putAll(m(carried)); }

        int has(String i) { return inv.getOrDefault(i, 0); }

        void use(String i, int n) {
            assertTrue(has(i) >= n, "no " + n + " " + i + " in " + inv + "\n" + String.join("\n", log));
            inv.merge(i, -n, Integer::sum);
        }

        void station(String s) { if (near.add(s)) use(s, 1); }

        /** One block dug with the best of {@code tools}; false when that broke it. */
        boolean wear(List<String> tools) {
            String t = null;
            for (String x : tools) if (has(x) > 0) t = x;
            assertTrue(t != null, "none of " + tools + " in " + inv + "\n" + String.join("\n", log));
            if (used.merge(t, 1, Integer::sum) < LASTS.get(t)) return true;
            used.remove(t);
            use(t, 1);
            return false;
        }

        /** Plays to the end; returns the rounds. No round may leave everything as it was, but a gravel round without flint. */
        int run(Map<String, Integer> goal, int max) {
            for (int round = 0; round < max; round++) {
                Plan plan = p.plan(goal, inv, store, near, null);
                assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
                if (plan.done()) {
                    for (var e : goal.entrySet()) assertTrue(has(e.getKey()) >= e.getValue(), "short of " + e + " in " + inv);
                    return round;
                }
                Map<String, Integer> before = new HashMap<>(inv);
                log.add(plan.first().toString());
                play(plan.first());
                assertFalse(before.equals(inv), "nothing came of " + plan.first() + " in " + inv);
            }
            throw new AssertionError("no end after " + max + " rounds: " + inv + "\n" + String.join("\n", log));
        }

        void play(Step s) {
            switch (s) {
                case Step.Take t -> {
                    store.merge(t.item(), -t.count(), Integer::sum);
                    assertTrue(store.get(t.item()) >= 0, "took more than stored: " + t);
                    inv.merge(t.item(), t.count(), Integer::sum);
                }
                case Step.Hunt h -> throw new AssertionError("no hunt in a portal kit: " + h);
                case Step.Strip sp -> throw new AssertionError("no stripping in a portal kit: " + sp);
                case Step.Gather g -> {
                    if (wander) near.clear();
                    if (g.item().equals("flint") && noFlint-- > 0) { inv.merge("gravel", 5, Integer::sum); return; }
                    List<String> tools = g.source().tools();
                    int dig = g.item().equals("diamond") || g.item().equals("raw_iron") ? 1 + digPerOre : 1;
                    for (int i = 0; i < g.count(); i++) {
                        boolean broke = false;
                        for (int k = 0; k < dig && !broke && !tools.isEmpty(); k++) broke = !wear(tools);
                        if (broke && dig > 1) return;   // (on the way to the ore: this one is not got; what it dug is)
                        inv.merge(g.item(), 1, Integer::sum);
                        if (dig > 1) inv.merge("cobblestone", 1, Integer::sum);
                        if (broke) return;
                    }
                }
                case Step.Craft c -> {
                    if (c.recipe().station() == Recipe.Station.TABLE) station(Planner.TABLE);
                    for (int t = 0; t < c.times(); t++) {
                        for (List<String> slot : c.recipe().slots()) use(slot.stream().filter(x -> has(x) > 0).findFirst().orElse(slot.get(0)), 1);
                        inv.merge(c.recipe().output(), c.recipe().count(), Integer::sum);
                    }
                }
                case Step.Harden h -> throw new AssertionError("concrete in a portal's kit: " + h);
                case Step.Smelt sm -> {
                    station(Planner.FURNACE);
                    use(sm.fuel(), sm.fuelCount());
                    use(sm.recipe().slots().get(0).stream().filter(x -> has(x) >= sm.times()).findFirst().orElseThrow(), sm.times());
                    inv.merge(sm.recipe().output(), sm.times(), Integer::sum);
                }
                case Step.Fill f -> {
                    assertEquals("water_bucket", f.item());
                    use("bucket", f.count());
                    inv.merge(f.item(), f.count(), Integer::sum);
                }
                case Step.Trip t -> {
                    assertEquals(!near.contains(Planner.PORTAL), t.build());
                    assertTrue(has("flint_and_steel") > 0, "no flint and steel");
                    if (t.build()) use("obsidian", 10);
                    use("cobblestone", t.build() ? 224 : 64);
                    near.add(Planner.PORTAL);
                    trips++;
                    for (var e : t.items().entrySet()) {
                        List<String> tools = t.sources().get(e.getKey()).tools();
                        for (int i = 0; i < Math.min(tripMax, e.getValue()); i++) {
                            boolean broke = !tools.isEmpty() && !wear(tools);
                            inv.merge(e.getKey(), 1, Integer::sum);
                            if (broke) return;
                        }
                    }
                }
                case Step.Obsidian o -> {
                    if (wander) near.clear();
                    use("water_bucket", 1);
                    inv.merge(emptyAfterPour ? "bucket" : "water_bucket", 1, Integer::sum);
                    for (int i = 0; i < Math.min(o.count(), obsidianPerRound); i++) {
                        boolean broke = !wear(List.of("diamond_pickaxe", "netherite_pickaxe"));
                        inv.merge("obsidian", 1, Integer::sum);
                        if (broke) return;
                    }
                }
            }
        }

        long times(String start) { return log.stream().filter(x -> x.startsWith(start)).count(); }
    }

    static List<String> plan(Map<String, Integer> goal, Object... carried) {
        Plan p = planner().plan(goal, m(carried), Set.of(), null);
        assertTrue(p.cannot().isEmpty(), p.cannot().toString());
        return strs(p);
    }

    /** The steps of the plan that start with these, in this order (other steps may stand between). */
    static void inOrder(List<String> plan, String... starts) {
        int at = 0;
        for (String s : starts) {
            while (at < plan.size() && !plan.get(at).startsWith(s)) at++;
            assertTrue(at++ < plan.size(), "no \"" + s + "\" in its place in " + plan);
        }
    }

    // --------------------------------------------------------------------------------------------------- the plan

    @Test void theKitFromNothing() {
        List<String> s = plan(KIT);
        inOrder(s, "gather 5 any_log", "craft crafting_table", "craft wooden_pickaxe", "gather 11 ", "craft stone_pickaxe", "gather 10 raw_iron",
            "smelt", "craft bucket", "craft iron_pickaxe", "gather 1 flint", "craft flint_and_steel", "gather 3 diamond", "craft diamond_pickaxe",
            "fill 1 water_bucket", "make and mine 10 obsidian", "gather 192 cobblestone");
        // (10 iron: two pickaxes for the diamonds, as for every deep ore)
        // everything once: the goal's water bucket and pickaxe are the ones the obsidian is made with, one trip to the trees
        for (String once : List.of("craft bucket", "craft iron_pickaxe", "craft diamond_pickaxe", "craft furnace", "fill", "gather 5 any_log"))
            assertEquals(1, s.stream().filter(x -> x.startsWith(once)).count(), once + " in " + s);
        assertEquals(6, s.stream().filter(x -> x.startsWith("gather")).count(), s.toString());
        // the iron is all smelted before the bot leaves the furnace for gravel
        assertTrue(s.subList(s.indexOf("gather 1 flint"), s.size()).stream().noneMatch(x -> x.startsWith("smelt")), s.toString());
        assertEquals("gather 192 cobblestone", s.get(s.size() - 1));
    }

    @Test void theGoalsOrderAndPickaxeDoNotMatter() {
        assertEquals(plan(KIT), plan(m("cobblestone", 192, "diamond_pickaxe", 1, "water_bucket", 1, "flint_and_steel", 1, "obsidian", 10)));
        assertEquals(plan(KIT), plan(m("obsidian", 10, "flint_and_steel", 1, "cobblestone", 192, "water_bucket", 1, "iron_pickaxe", 1)));
    }

    @Test void carriedPartsAreUsed() {
        // the last leg: all tools had
        assertEquals(List.of("fill 1 water_bucket", "make and mine 10 obsidian"),
            plan(KIT, "bucket", 1, "diamond_pickaxe", 1, "flint_and_steel", 1, "cobblestone", 192));
        assertEquals(List.of("make and mine 4 obsidian", "gather 92 cobblestone"),
            plan(KIT, "water_bucket", 1, "diamond_pickaxe", 1, "flint_and_steel", 1, "cobblestone", 100, "obsidian", 6));
        // diamonds had: no iron pickaxe for them
        List<String> s = plan(KIT, "diamond", 3, "water_bucket", 1, "flint_and_steel", 1);
        assertTrue(s.stream().noneMatch(x -> x.contains("iron") || x.contains("bucket")), s.toString());
        // the bucket goes back to being a water bucket when the obsidian is done
        assertEquals(List.of("fill 1 water_bucket"), plan(KIT, "bucket", 1, "diamond_pickaxe", 1, "flint_and_steel", 1, "cobblestone", 192, "obsidian", 10));
        assertTrue(plan(KIT, "water_bucket", 1, "diamond_pickaxe", 1, "flint_and_steel", 1, "cobblestone", 192, "obsidian", 10).isEmpty());
    }

    @Test void jukeboxesAreNoFuel() {
        for (String b : List.of("jukebox", "fletching_table")) {
            assertTrue(plan(m("iron_ingot", 3), "raw_iron", 3, "furnace", 1, b, 6).stream().noneMatch(x -> x.contains(b)), b);
            assertTrue(planner().plan(m("iron_ingot", 3), m("raw_iron", 3, "furnace", 1), m(b, 6), Set.of(), null).take().isEmpty(), b);
        }
    }

    @Test void oneKindOfPlanksIntoTheFurnace() {
        // (it named 2 oak planks as the fuel with one oak and one spruce carried)
        List<String> s = plan(m("iron_ingot", 3), "raw_iron", 3, "furnace", 1, "oak_planks", 1, "spruce_planks", 1);
        assertTrue(s.size() > 1 && s.get(s.size() - 2).startsWith("craft "), s.toString());
    }

    @Test void storedPartsAreTaken() {
        Plan p = planner().plan(KIT, m(), m("bucket", 2, "diamond", 9, "iron_ingot", 1, "cobblestone", 300, "stick", 8, "crafting_table", 1), Set.of(), null);
        assertEquals(m("iron_ingot", 1, "crafting_table", 1, "diamond", 3, "stick", 2, "bucket", 1, "cobblestone", 192), new HashMap<>(p.take()), strs(p).toString());
        assertEquals(List.of("gather 1 flint", "craft flint_and_steel x1 (1)", "craft diamond_pickaxe x1 (1)", "fill 1 water_bucket", "make and mine 10 obsidian"),
            p.afterTakes().stream().map(Object::toString).toList());
    }

    @Test void aToolIsNotTheWayToItsOwnParts() {
        // copper near and stone far: the copper pickaxe looks cheapest for the copper it is made of
        List<Recipe> r = new ArrayList<>(List.of(pickaxe("wooden", PLANKS), pickaxe("copper", List.of("copper_ingot")), pickaxe("stone", STONE)));
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, n(1, List.of("oak_log"))));
        r.add(Recipe.craft("stick", true, "stick", 4, n(2, PLANKS)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, PLANKS)));
        r.add(Recipe.craft("furnace", false, "furnace", 1, n(8, STONE)));
        r.add(Recipe.smelt("copper_ingot", "copper_ingot", List.of("raw_copper"), 200));
        List<String> all = List.of("wooden_pickaxe", "copper_pickaxe", "stone_pickaxe");
        Map<String, List<String>> tools = new HashMap<>();
        for (String b : List.of("stone", "deepslate")) tools.put(b, all);
        for (String b : List.of("copper_ore", "deepslate_copper_ore", "iron_ore", "deepslate_iron_ore")) tools.put(b, all.subList(1, 3));
        Plan p = new Planner(r, Sources.sources(tools), m("oak_planks", 300)).plan(m("raw_iron", 3), m(), Set.of(), Set.of("copper_ore", "oak_log", "iron_ore"));
        assertTrue(p.cannot().isEmpty(), p.cannot().toString());
        inOrder(strs(p), "craft wooden_pickaxe", "craft stone_pickaxe", "gather 3 raw_iron");
    }

    @Test void withoutABucketRecipeObsidianSaysWhy() {
        Plan p = PlannerTest.planner().plan(m("obsidian", 10, "oak_planks", 4), m(), Set.of(), null);
        assertTrue(p.cannot().get("obsidian").contains("water_bucket"), p.cannot().toString());
        assertEquals(2, p.steps().size(), strs(p).toString());
    }

    // ---------------------------------------------------------------------------------------------- step, plan again

    @Test void kitRunsToTheEnd() {
        World w = new World();
        int r = w.run(KIT, 40);
        // no more rounds than the plan had steps: nothing is done twice
        assertTrue(r <= plan(KIT).size(), r + " rounds: " + w.log);
        assertEquals(1, w.times("craft wooden_pickaxe"), w.log.toString());
    }

    @Test void kitWithStationsLeftBehind() {
        World w = new World();
        w.wander = true;
        w.run(KIT, 60);
        assertEquals(1, w.times("craft bucket"));
        assertEquals(1, w.times("craft diamond_pickaxe"));
    }

    @Test void gravelWithoutFlint() {
        World w = new World();
        w.noFlint = 30;
        w.wander = true;
        w.run(KIT, 90);
        assertEquals(31, w.times("gather 1 flint"));
        assertEquals(150, w.has("gravel"), "gravel is not taken for flint, nor used up");
    }

    @Test void bucketCarriedEmptyOrFilled() {
        for (String b : List.of("bucket", "water_bucket")) for (boolean empty : new boolean[] {false, true}) {
            World w = new World(b, 1);
            w.emptyAfterPour = empty;
            w.obsidianPerRound = 4;
            w.run(KIT, 60);
            assertEquals(0, w.times("craft bucket"), w.log.toString());
            assertEquals(1, w.has("water_bucket"));
            assertEquals((b.equals("bucket") ? 1 : 0) + (empty ? 3 : 0), w.times("fill"), w.log.toString());
        }
    }

    @Test void obsidianOneAtATime() {
        World w = new World();
        w.obsidianPerRound = 1;
        w.run(KIT, 60);
        assertEquals(10, w.times("make and mine"), w.log.toString());
        assertEquals(1, w.times("make and mine 1 obsidian"));
        assertEquals(1, w.times("fill"));
    }

    @Test void toolsWearOut() {
        // 60 blocks dug to each ore: a stone pickaxe is good for 2 iron, an iron one for 4 diamonds
        World w = new World();
        w.digPerOre = 60;
        w.wander = true;
        w.run(KIT, 150);
        assertTrue(w.times("craft stone_pickaxe") > 1, w.log.toString());
        // the last blocks of an iron and of a diamond pickaxe
        World v = new World("iron_pickaxe", 1, "water_bucket", 1, "flint_and_steel", 1);
        v.used.put("iron_pickaxe", 248);
        v.used.put("diamond_pickaxe", 1558);
        v.run(KIT, 60);
        assertEquals(1, v.times("craft iron_pickaxe"), v.log.toString());
        assertEquals(2, v.times("craft diamond_pickaxe"), v.log.toString());
        // the obsidian had and the pickaxe lost: the goal's new one is made of the cobblestone carried, which is topped up
        // after (set aside first, the 3 for the pickaxe would be gathered again every round)
        World c = new World("obsidian", 10, "cobblestone", 20);
        int r = c.run(m("cobblestone", 192, "stone_pickaxe", 1, "obsidian", 10), 40);
        assertTrue(r <= 15, r + " rounds: " + c.log);
    }

    // ---------------------------------------------------------------------------------------------- ordinary goals

    /** Plans as the planner made them before it knew diamonds, flint and obsidian (the same recipe book). */
    @Test void ordinaryPlansAreAsBefore() {
        same(m("cobblestone", 192), m(), null,
            "gather 3 any_log", "craft oak_planks x1 (4)", "craft crafting_table x1 (1)", "craft oak_planks x2 (8)",
            "craft stick x1 (4)", "craft wooden_pickaxe x2 (2)", "gather 192 cobblestone");
        same(m("iron_ingot", 9, "cobblestone", 40), m(), null,
            "gather 3 any_log", "craft oak_planks x1 (4)", "craft crafting_table x1 (1)", "craft oak_planks x1 (4)",
            "craft oak_planks x1 (4)", "craft stick x1 (4)", "craft wooden_pickaxe x1 (1)",
            "gather 11 cobblestone/cobbled_deepslate", "craft furnace x1 (1)", "craft stone_pickaxe x1 (1)", "gather 9 raw_iron",
            "gather 1 any_log", "craft oak_planks x1 (4)", "smelt 9 iron_ingot (fuel 6 oak_planks)", "gather 40 cobblestone");
        same(m("glass", 8, "stone", 12, "dirt", 32), m("spruce_log", 2), Set.of("sand", "stone", "dirt"),
            "craft spruce_planks x2 (8)", "craft crafting_table x1 (1)", "craft spruce_planks x1 (4)", "gather 1 any_log",
            "craft oak_planks x1 (4)", "craft stick x1 (4)", "craft wooden_pickaxe x1 (1)",
            "gather 8 cobblestone/cobbled_deepslate", "craft furnace x1 (1)", "gather 8 sand/red_sand", "gather 3 any_log",
            "craft oak_planks x1 (4)", "smelt 8 glass (fuel 6 oak_planks)", "gather 12 cobblestone",
            "craft oak_planks x2 (8)", "smelt 12 stone (fuel 8 oak_planks)", "gather 32 dirt");
        same(m("gravel", 20, "coarse_dirt", 8), m("gravel", 3), Set.of("gravel"),
            "gather 21 gravel", "gather 4 dirt", "craft coarse_dirt x2 (8)");
        same(m("charcoal", 4, "furnace", 1), m("wooden_pickaxe", 1, "cobblestone", 9), null,
            "gather 5 any_log", "craft oak_planks x1 (4)", "craft crafting_table x1 (1)", "craft furnace x1 (1)",
            "gather 1 any_log", "craft birch_planks x1 (4)", "smelt 4 charcoal (fuel 3 birch_planks)",
            "gather 7 cobblestone/cobbled_deepslate", "craft furnace x1 (1)");
    }

    static void same(Map<String, Integer> goal, Map<String, Integer> have, Set<String> seen, String... steps) {
        assertEquals(List.of(steps), strs(planner().plan(goal, have, Set.of(), seen)));
    }
}
