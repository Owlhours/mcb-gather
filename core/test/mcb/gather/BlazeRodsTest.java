package mcb.gather;

import static mcb.gather.PlannerTest.m;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BlazeRodsTest {
    /** The game's recipes round blaze rods (26.2), and the way to redstone and copper. */
    static final List<Recipe> BOOK = List.of(
        Recipe.craft("planks", true, "oak_planks", 4, List.of(List.of("oak_log"))),
        Recipe.craft("stick", true, "stick", 4, List.of(List.of("oak_planks"), List.of("oak_planks"))),
        Recipe.craft("table", true, "crafting_table", 1, slots(4, "oak_planks")),
        Recipe.craft("furnace", false, "furnace", 1, slots(8, "cobblestone")),
        pick("wooden_pickaxe", "oak_planks"), pick("stone_pickaxe", "cobblestone"), pick("iron_pickaxe", "iron_ingot"),
        Recipe.smelt("iron", "iron_ingot", List.of("raw_iron"), 200),
        Recipe.smelt("copper", "copper_ingot", List.of("raw_copper"), 200),
        Recipe.craft("copper_block", false, "copper_block", 1, slots(9, "copper_ingot")),
        Recipe.craft("bulb", false, "copper_bulb", 4, List.of(List.of("copper_block"), List.of("copper_block"), List.of("copper_block"), List.of("blaze_rod"), List.of("redstone"))),
        Recipe.craft("brewing", false, "brewing_stand", 1, List.of(List.of("blaze_rod"), List.of("cobblestone"), List.of("cobblestone"), List.of("cobblestone"))),
        Recipe.craft("powder", true, "blaze_powder", 2, List.of(List.of("blaze_rod"))),
        Recipe.craft("eye", true, "ender_eye", 1, List.of(List.of("ender_pearl"), List.of("blaze_powder"))));
    static final Map<String, Integer> FUEL = Map.of("coal", 1600, "oak_planks", 300, "blaze_rod", 2400);
    static final Map<String, List<String>> TOOLS = Map.of("stone", List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe"), "coal_ore", List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe"),
        "iron_ore", List.of("stone_pickaxe", "iron_pickaxe"), "copper_ore", List.of("stone_pickaxe", "iron_pickaxe"), "redstone_ore", List.of("iron_pickaxe"));

    static List<List<String>> slots(int n, String what) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(List.of(what));
        return out;
    }

    static Recipe pick(String name, String of) {
        List<List<String>> s = slots(3, of);
        s.addAll(slots(2, "stick"));
        return Recipe.craft(name, false, name, 1, s);
    }

    static Map<String, Integer> need(Map<String, Integer> goal, Map<String, Integer> have, Map<String, Integer> stored) {
        Map<String, Source> src = Sources.sources(TOOLS);
        Plan plain = new Planner(BOOK, src, FUEL).plan(goal, have, stored, java.util.Set.of(), null);
        return BlazeRods.need(new Planner(BOOK, BlazeRods.with(src), FUEL), goal, plain.cannot().keySet(), have, stored);
    }

    @Test void oneRodMakesFourBulbs() {
        assertEquals(m("copper_bulb", 50), need(m("copper_bulb", 200), m(), m()));
        assertEquals(m("copper_bulb", 1), need(m("copper_bulb", 1), m(), m()));
        assertEquals(m("copper_bulb", 2), need(m("copper_bulb", 5), m(), m()));
    }

    @Test void brewingStandsPowderAndRodsThemselves() {
        assertEquals(m("copper_bulb", 2, "brewing_stand", 3, "blaze_powder", 3, "blaze_rod", 5), need(m("copper_bulb", 8, "brewing_stand", 3, "blaze_powder", 5, "blaze_rod", 5), m(), m()));
    }

    @Test void rodsThatAreThereCountOnce() {
        // (3 are there: the 2 stands are made of them, and the bulbs lack 3 of their 4)
        assertEquals(m("copper_bulb", 3), need(m("copper_bulb", 16, "brewing_stand", 2), m("blaze_rod", 1), m("blaze_rod", 2)));
        assertEquals(m("copper_bulb", 3, "brewing_stand", 5), need(m("copper_bulb", 16, "brewing_stand", 5), m("blaze_rod", 1), m()));
        // enough for all of it: nothing to say
        assertEquals(m(), need(m("copper_bulb", 16), m("blaze_rod", 4), m()));
        // bulbs carried need none
        assertEquals(m("copper_bulb", 1), need(m("copper_bulb", 8), m("copper_bulb", 4), m()));
    }

    @Test void whatLacksSomethingElseTooIsNotPutDownToRods() {
        assertEquals(m("brewing_stand", 1), need(m("ender_eye", 4, "brewing_stand", 1, "cobblestone", 20), m(), m()));
    }

    /** With the game's own recipes (skipped without them, see VanillaBook): everything there that rods are for. */
    @Test void theGamesRecipes() {
        VanillaBook vb = VanillaBook.load();
        org.junit.jupiter.api.Assumptions.assumeTrue(vb != null);
        Map<String, Source> src = Sources.sources(vb.tools);
        Planner plain = new Planner(vb.recipes, src, vb.fuel), rods = new Planner(vb.recipes, BlazeRods.with(src), vb.fuel);
        Map<String, Integer> got = new java.util.TreeMap<>();
        for (String o : vb.recipes.stream().map(Recipe::output).distinct().toList()) {
            Map<String, Integer> goal = m(o, 8);
            got.putAll(BlazeRods.need(rods, goal, plain.plan(goal, m(), m(), java.util.Set.of(), null).cannot().keySet(), m(), m()));
        }
        assertEquals(new java.util.TreeMap<>(m("blaze_powder", 4, "brewing_stand", 8, "copper_bulb", 2)), got);   // (a fire charge lacks gunpowder too, an ender chest the pearl, a waxed bulb the honeycomb)
    }

    @Test void theReason() {
        assertEquals("needs 50 blaze rods, which can't be had at peaceful", BlazeRods.why(50, true));
        assertTrue(BlazeRods.why(1, false).startsWith("needs 1 blaze rod, and"));
    }
}
